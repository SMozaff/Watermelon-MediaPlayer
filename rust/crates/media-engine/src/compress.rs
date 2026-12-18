//! Native video compression (Phase 5, experimental).
//!
//! Android target: real transcode via the NDK MediaCodec/MediaExtractor/MediaMuxer
//! C shim (`third_party/ndk_compress.c`). Hardware codecs are selected by the
//! platform when available; software codecs are used only when the platform
//! selects them, and the result reports the observed codec names/path.
//! Non-Android targets: returns a clear unsupported error (NDK media APIs unavailable).
//!
//! Conservative/safe scope:
//! - MP4 inputs with H.264/AVC video and optional AAC audio.
//! - Bitrate/encoder transcoding at source dimensions (no scaling, no cropping).
//! - Rejects requests that would require scaling, unknown orientation, or
//!   unsupported codecs/containers. No multi-pass and no false target-size success.
//! - Writes only to the manager-owned staging path; never publishes or mutates source.

use std::sync::atomic::{AtomicBool, Ordering};

use crate::error::NativeError;
use crate::events::{progress_event, EventSink, ProgressPhase};
use crate::source::InputSource;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum NativeCompressionMode {
    Preset,
    TargetSize,
}

#[derive(Debug, Clone, Copy)]
pub struct CompressionRequest {
    pub mode: NativeCompressionMode,
    pub video_bitrate_bps: i32,
    pub audio_bitrate_bps: i32,
    pub target_size_mb: i32,
    pub source_duration_ms: i64,
    pub source_size_bytes: i64,
    pub source_rotation_degrees: i32,
}

#[derive(Debug, Clone)]
pub struct CompressionReport {
    pub input_bytes: u64,
    pub output_bytes: u64,
    pub duration_ms: Option<u64>,
    pub width: Option<i32>,
    pub height: Option<i32>,
    pub video_bitrate_bps: i32,
    pub audio_bitrate_bps: i32,
    pub used_hardware: bool,
    pub video_encoder_name: Option<String>,
    pub audio_encoder_name: Option<String>,
}

pub fn run_compress(
    source: InputSource,
    staging_path: &str,
    req: CompressionRequest,
    cancel: &AtomicBool,
    sink: &dyn EventSink,
) -> Result<CompressionReport, NativeError> {
    if cancel.load(Ordering::SeqCst) {
        return Err(NativeError::Cancelled);
    }
    if staging_path.is_empty() {
        return Err(NativeError::InvalidRequest(
            "staging path required".to_string(),
        ));
    }
    if req.video_bitrate_bps <= 0 || req.audio_bitrate_bps <= 0 {
        return Err(NativeError::InvalidRequest(
            "compression bitrates must be positive".to_string(),
        ));
    }
    if req.mode == NativeCompressionMode::TargetSize && req.target_size_mb <= 0 {
        return Err(NativeError::InvalidRequest(
            "targetSizeMb must be positive".to_string(),
        ));
    }
    match req.source_rotation_degrees {
        0 | 90 | 180 | 270 => {}
        _ => {
            return Err(NativeError::InvalidRequest(
                "unsupported source rotation".to_string(),
            ))
        }
    }
    crate::operation::validate_source_staging(&source, Some(staging_path))?;
    sink.emit(&progress_event(ProgressPhase::Preparing, Some(0)));

    #[cfg(target_os = "android")]
    {
        android_impl::run_android_compress(source, staging_path, req, cancel, sink)
    }

    #[cfg(not(target_os = "android"))]
    {
        let _ = (source, req, cancel);
        Err(NativeError::UnsupportedInput)
    }
}

#[cfg(target_os = "android")]
mod android_impl {
    use super::*;
    use std::ffi::{CStr, CString};
    use std::io::Seek;
    use std::os::fd::AsRawFd;
    use std::os::raw::{c_char, c_int, c_void};
    use std::ptr;

    const NAME_LEN: usize = 128;

    #[repr(C)]
    struct NativeCompressConfig {
        input_fd: c_int,
        input_len: i64,
        output_path: *const c_char,
        video_bitrate_bps: c_int,
        audio_bitrate_bps: c_int,
        rotation_degrees: c_int,
    }

    #[repr(C)]
    struct NativeCompressResult {
        status: c_int,
        error_code: c_int,
        output_bytes: i64,
        duration_ms: i64,
        out_width: c_int,
        out_height: c_int,
        used_hardware: c_int,
        video_encoder_name: [c_char; NAME_LEN],
        audio_encoder_name: [c_char; NAME_LEN],
    }

    impl Default for NativeCompressResult {
        fn default() -> Self {
            Self {
                status: -1,
                error_code: -1,
                output_bytes: 0,
                duration_ms: -1,
                out_width: 0,
                out_height: 0,
                used_hardware: 0,
                video_encoder_name: [0; NAME_LEN],
                audio_encoder_name: [0; NAME_LEN],
            }
        }
    }

    #[repr(C)]
    struct CallbackContext<'a> {
        sink: *const (dyn EventSink + 'a),
    }

    unsafe extern "C" fn check_cancelled(ctx: *mut c_void) -> c_int {
        if ctx.is_null() {
            return 1;
        }
        let flag = &*(ctx as *const AtomicBool);
        i32::from(flag.load(Ordering::SeqCst))
    }

    unsafe extern "C" fn report_progress(percent: c_int, ctx: *mut c_void) {
        if ctx.is_null() {
            return;
        }
        let callback = &*(ctx as *const CallbackContext<'_>);
        if callback.sink.is_null() {
            return;
        }
        let sink = &*callback.sink;
        let clamped = percent.clamp(0, 100) as u8;
        sink.emit(&progress_event(ProgressPhase::Processing, Some(clamped)));
    }

    extern "C" {
        fn watermelon_compress_video_ndk(
            cfg: *const NativeCompressConfig,
            out: *mut NativeCompressResult,
            is_cancelled: Option<unsafe extern "C" fn(*mut c_void) -> c_int>,
            cancel_ctx: *mut c_void,
            report_progress: Option<unsafe extern "C" fn(c_int, *mut c_void)>,
            progress_ctx: *mut c_void,
        ) -> c_int;
    }

    fn name(bytes: &[c_char]) -> Option<String> {
        let value = unsafe { CStr::from_ptr(bytes.as_ptr()) };
        let text = value.to_string_lossy().to_string();
        (!text.is_empty()).then_some(text)
    }

    pub fn run_android_compress(
        source: InputSource,
        staging_path: &str,
        req: CompressionRequest,
        cancel: &AtomicBool,
        sink: &dyn EventSink,
    ) -> Result<CompressionReport, NativeError> {
        let (mut file, input_bytes) = source.into_seekable_file()?;
        file.seek(std::io::SeekFrom::Start(0))
            .map_err(|_| NativeError::ReadFailed)?;
        let fd = file.as_raw_fd();
        let path = CString::new(staging_path)
            .map_err(|_| NativeError::InvalidRequest("invalid staging path".to_string()))?;
        let cfg = NativeCompressConfig {
            input_fd: fd,
            input_len: input_bytes as i64,
            output_path: path.as_ptr(),
            video_bitrate_bps: req.video_bitrate_bps,
            audio_bitrate_bps: req.audio_bitrate_bps,
            rotation_degrees: req.source_rotation_degrees,
        };
        let mut out = NativeCompressResult::default();
        let callbacks = CallbackContext {
            sink: sink as *const dyn EventSink,
        };
        let rc = unsafe {
            watermelon_compress_video_ndk(
                &cfg,
                &mut out,
                Some(check_cancelled),
                cancel as *const AtomicBool as *mut c_void,
                Some(report_progress),
                &callbacks as *const CallbackContext<'_> as *mut c_void,
            )
        };
        drop(file);

        if cancel.load(Ordering::SeqCst) || out.status == 2 {
            let _ = std::fs::remove_file(staging_path);
            return Err(NativeError::Cancelled);
        }
        if rc != 0 || out.status != 0 {
            let _ = std::fs::remove_file(staging_path);
            return Err(match out.error_code {
                1 => NativeError::InvalidRequest("native compression invalid request".to_string()),
                4 => NativeError::InputUnreadable,
                5 => NativeError::PermissionDenied,
                6 => NativeError::UnsupportedInput,
                7 => NativeError::ReadFailed,
                8 => NativeError::WriteFailed,
                9 => NativeError::Io("native compression I/O failed".to_string()),
                10 => NativeError::InitFailed,
                12 => NativeError::Internal,
                _ => NativeError::UnsupportedInput,
            });
        }

        let output_bytes = std::fs::metadata(staging_path)
            .map(|metadata| metadata.len())
            .unwrap_or(0);
        if output_bytes == 0 {
            let _ = std::fs::remove_file(staging_path);
            return Err(NativeError::WriteFailed);
        }
        if req.source_size_bytes > 0 && output_bytes as i64 >= req.source_size_bytes {
            let _ = std::fs::remove_file(staging_path);
            return Err(NativeError::InvalidRequest(
                "compressed output was not smaller than source".to_string(),
            ));
        }
        if req.mode == NativeCompressionMode::TargetSize && req.target_size_mb > 0 {
            let target_bytes = (req.target_size_mb as u128) * 1024u128 * 1024u128;
            let limit = (target_bytes * 105u128) / 100u128;
            if output_bytes as u128 > limit {
                let _ = std::fs::remove_file(staging_path);
                return Err(NativeError::InvalidRequest(
                    "compressed output exceeded target size".to_string(),
                ));
            }
        }

        sink.emit(&progress_event(ProgressPhase::Finalizing, Some(100)));
        Ok(CompressionReport {
            input_bytes,
            output_bytes,
            duration_ms: (out.duration_ms > 0).then_some(out.duration_ms as u64),
            width: (out.out_width > 0).then_some(out.out_width),
            height: (out.out_height > 0).then_some(out.out_height),
            video_bitrate_bps: req.video_bitrate_bps,
            audio_bitrate_bps: req.audio_bitrate_bps,
            used_hardware: out.used_hardware != 0,
            video_encoder_name: name(&out.video_encoder_name),
            audio_encoder_name: name(&out.audio_encoder_name),
        })
    }
}
