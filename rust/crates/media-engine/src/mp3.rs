//! Native MP3 extraction: demux/decode audio from a media container, convert to
//! interleaved PCM16, encode to MP3 (Shine, vendored C), and write to staging.
//!
//! Phase 3 real processing path. Demux/decode uses Symphonia (pure Rust, MPL-2.0;
//! vendored snapshot under rust/third_party, see docs/adaptive-media-engine/phase-3/DEPENDENCIES.md).
//! MP3 encoding uses Shine (C, LGPL-2.0-or-later; vendored under third_party/shine).

use std::fs::File;
use std::io::Write;
use std::os::raw::{c_int, c_uchar, c_void};
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};

use symphonia_core::audio::{AudioBufferRef, SampleBuffer};
use symphonia_core::codecs::{DecoderOptions, CODEC_TYPE_NULL};
use symphonia_core::errors::Error as SymphoniaError;
use symphonia_core::formats::FormatOptions;
use symphonia_core::io::{MediaSource, MediaSourceStream};
use symphonia_core::meta::MetadataOptions;
use symphonia_core::probe::{Hint, Probe};

use crate::error::NativeError;
use crate::events::{progress_event, EventSink, ProgressPhase};
use crate::source::SourceHandle;

#[repr(C)]
#[derive(Clone, Copy)]
struct ShineConfig {
    pub wave: ShineWaveConfig,
    pub mpeg: ShineMpegConfig,
}
#[repr(C)]
#[derive(Clone, Copy)]
struct ShineWaveConfig {
    pub samplerate: c_int,
    pub channels: c_int,
}
#[repr(C)]
#[derive(Clone, Copy)]
struct ShineMpegConfig {
    pub mode: c_int,
    pub bitr: c_int,
    pub emph: c_int,
    pub copyright: c_int,
    pub original: c_int,
}

extern "C" {
    fn shine_initialise(config: *const ShineConfig) -> *mut c_void;
    fn shine_samples_per_pass(enc: *mut c_void) -> c_int;
    fn shine_encode_buffer_interleaved(
        enc: *mut c_void,
        data: *mut *mut i16,
        written: *mut c_int,
    ) -> *mut c_uchar;
    fn shine_flush(enc: *mut c_void, written: *mut c_int) -> *mut c_uchar;
    fn shine_close(enc: *mut c_void);
}

const SHINE_STEREO: c_int = 0;
const SHINE_MONO: c_int = 3;

pub struct Mp3EncodeConfig {
    pub bitrate_kbps: u32,
}

impl Default for Mp3EncodeConfig {
    fn default() -> Self {
        Self { bitrate_kbps: 128 }
    }
}

pub struct Mp3ExtractReport {
    pub input_bytes: u64,
    pub output_bytes: u64,
    pub duration_ms: Option<u64>,
}

struct SourceReader {
    inner: std::sync::Mutex<Box<dyn SourceHandle + Send>>,
    bytes_read: std::sync::atomic::AtomicU64,
    seekable: bool,
    len: Option<u64>,
}
impl std::io::Read for SourceReader {
    fn read(&mut self, buf: &mut [u8]) -> std::io::Result<usize> {
        let mut inner = self
            .inner
            .lock()
            .map_err(|_| std::io::Error::new(std::io::ErrorKind::Other, "poisoned"))?;
        let n = inner.read_chunk(buf)?;
        self.bytes_read.fetch_add(n as u64, Ordering::Relaxed);
        Ok(n)
    }
}
impl std::io::Seek for SourceReader {
    fn seek(&mut self, pos: std::io::SeekFrom) -> std::io::Result<u64> {
        let mut inner = self
            .inner
            .lock()
            .map_err(|_| std::io::Error::new(std::io::ErrorKind::Other, "poisoned"))?;
        inner.seek(pos)
    }
}
impl MediaSource for SourceReader {
    fn is_seekable(&self) -> bool {
        self.seekable
    }
    fn byte_len(&self) -> Option<u64> {
        self.len
    }
}

fn select_output_sample_rate(in_rate: c_int) -> Option<c_int> {
    // Shine supports standard MPEG1/2 sample rates. Pick exact or nearest lower supported rate.
    const RATES: [c_int; 9] = [48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000];
    if let Some(r) = RATES.iter().copied().find(|r| *r == in_rate) {
        return Some(r);
    }
    if let Some(r) = RATES.iter().copied().find(|r| *r < in_rate) {
        return Some(r);
    }
    if in_rate > 0 {
        return Some(8000);
    }
    None
}

fn build_probe() -> Probe {
    let mut probe = Probe::default();
    probe.register_all::<symphonia_bundle_mp3::MpaReader>();
    probe.register_all::<symphonia_format_isomp4::IsoMp4Reader>();
    probe
}

fn build_codecs() -> symphonia_core::codecs::CodecRegistry {
    let mut registry = symphonia_core::codecs::CodecRegistry::new();
    registry.register_all::<symphonia_bundle_mp3::MpaDecoder>();
    registry.register_all::<symphonia_codec_aac::AacDecoder>();
    registry.register_all::<symphonia_codec_pcm::PcmDecoder>();
    registry
}

pub fn run_mp3_extract(
    input: Box<dyn SourceHandle>,
    staging: &str,
    config: Mp3EncodeConfig,
    cancel: &AtomicBool,
    sink: &dyn EventSink,
) -> Result<Mp3ExtractReport, NativeError> {
    if !(32..=320).contains(&config.bitrate_kbps) {
        return Err(NativeError::InvalidRequest(
            "bitrate must be 32..=320 kbps".to_string(),
        ));
    }
    if cancel.load(Ordering::SeqCst) {
        return Err(NativeError::Cancelled);
    }

    let seekable = input.is_seekable();
    let len = input.byte_len();
    let reader = SourceReader {
        inner: std::sync::Mutex::new(input),
        bytes_read: std::sync::atomic::AtomicU64::new(0),
        seekable,
        len,
    };
    let mss = MediaSourceStream::new(Box::new(reader), Default::default());
    let mut hint = Hint::new();
    hint.with_extension("mp4");
    let probed = build_probe()
        .format(
            &hint,
            mss,
            &FormatOptions::default(),
            &MetadataOptions::default(),
        )
        .map_err(map_probe_err)?;
    let mut format = probed.format;

    let track = format
        .tracks()
        .iter()
        .find(|t| t.codec_params.codec != CODEC_TYPE_NULL && t.codec_params.sample_rate.is_some())
        .ok_or(NativeError::NoAudioTrack)?;
    let track_id = track.id;
    let in_sample_rate = track
        .codec_params
        .sample_rate
        .ok_or(NativeError::UnsupportedInput)? as c_int;
    let out_sample_rate =
        select_output_sample_rate(in_sample_rate).ok_or(NativeError::UnsupportedInput)?;
    let channels_count = track.codec_params.channels.map(|c| c.count()).unwrap_or(2);
    if channels_count != 1 && channels_count != 2 {
        return Err(NativeError::UnsupportedChannelLayout);
    }
    let channels = channels_count as c_int;
    let codec_params = track.codec_params.clone();

    let mut decoder = build_codecs()
        .make(&codec_params, &DecoderOptions::default())
        .map_err(map_decode_err)?;

    let mut out = File::create(Path::new(staging)).map_err(|_| NativeError::WriteFailed)?;
    sink.emit(&progress_event(ProgressPhase::Preparing, Some(0)));

    let cfg = ShineConfig {
        wave: ShineWaveConfig {
            samplerate: out_sample_rate,
            channels,
        },
        mpeg: ShineMpegConfig {
            mode: if channels == 1 {
                SHINE_MONO
            } else {
                SHINE_STEREO
            },
            bitr: config.bitrate_kbps as c_int,
            emph: 0,
            copyright: 0,
            original: 0,
        },
    };
    let enc = unsafe { shine_initialise(&cfg as *const ShineConfig) };
    if enc.is_null() {
        return Err(NativeError::InitFailed);
    }
    struct ShineGuard(*mut c_void);
    impl Drop for ShineGuard {
        fn drop(&mut self) {
            unsafe {
                if !self.0.is_null() {
                    shine_close(self.0);
                }
            }
        }
    }
    let _guard = ShineGuard(enc);

    let samples_per_pass = unsafe { shine_samples_per_pass(enc) } as usize;
    let frame_samples = samples_per_pass; // per channel
    let mut pcm_channels: Vec<Vec<i16>> = (0..channels_count)
        .map(|_| Vec::with_capacity(frame_samples * 2))
        .collect();
    let mut output_bytes: u64 = 0;
    let mut input_bytes: u64 = 0;
    let mut decoded_frames: u64 = 0;

    sink.emit(&progress_event(ProgressPhase::Processing, None));

    loop {
        if cancel.load(Ordering::SeqCst) {
            return Err(NativeError::Cancelled);
        }
        let packet = match format.next_packet() {
            Ok(p) => p,
            Err(SymphoniaError::IoError(e)) if e.kind() == std::io::ErrorKind::UnexpectedEof => {
                break
            }
            Err(SymphoniaError::ResetRequired) => break,
            Err(SymphoniaError::DecodeError(_)) => continue,
            Err(e) => return Err(map_decode_err(e)),
        };
        if packet.track_id() != track_id {
            continue;
        }
        input_bytes = input_bytes.saturating_add(packet.data.len() as u64);
        let decoded = match decoder.decode(&packet) {
            Ok(d) => d,
            Err(SymphoniaError::DecodeError(_)) => continue,
            Err(SymphoniaError::IoError(_)) => continue,
            Err(e) => return Err(map_decode_err(e)),
        };
        decoded_frames += decoded.frames() as u64;
        append_pcm_i16_planar(
            decoded,
            channels_count,
            &mut pcm_channels,
            in_sample_rate as u32,
            out_sample_rate as u32,
        )?;

        while pcm_channels[0].len() >= frame_samples {
            if cancel.load(Ordering::SeqCst) {
                return Err(NativeError::Cancelled);
            }
            let mut ch_ptrs: Vec<*mut i16> =
                pcm_channels.iter_mut().map(|c| c.as_mut_ptr()).collect();
            let mut written: c_int = 0;
            let ptr = unsafe {
                shine_encode_buffer_interleaved(
                    enc,
                    ch_ptrs.as_mut_ptr(),
                    &mut written as *mut c_int,
                )
            };
            if ptr.is_null() || written < 0 {
                return Err(NativeError::EncodeFailed);
            }
            if written > 0 {
                let slice =
                    unsafe { std::slice::from_raw_parts(ptr as *const u8, written as usize) };
                out.write_all(slice).map_err(|_| NativeError::WriteFailed)?;
                output_bytes += written as u64;
            }
            for c in &mut pcm_channels {
                c.drain(0..frame_samples);
            }
        }
    }

    if !pcm_channels[0].is_empty() {
        for c in &mut pcm_channels {
            c.resize(frame_samples, 0);
        }
        let mut ch_ptrs: Vec<*mut i16> = pcm_channels.iter_mut().map(|c| c.as_mut_ptr()).collect();
        let mut written: c_int = 0;
        let ptr = unsafe {
            shine_encode_buffer_interleaved(enc, ch_ptrs.as_mut_ptr(), &mut written as *mut c_int)
        };
        if ptr.is_null() || written < 0 {
            return Err(NativeError::EncodeFailed);
        }
        if written > 0 {
            let slice = unsafe { std::slice::from_raw_parts(ptr as *const u8, written as usize) };
            out.write_all(slice).map_err(|_| NativeError::WriteFailed)?;
            output_bytes += written as u64;
        }
    }

    let mut written: c_int = 0;
    let ptr = unsafe { shine_flush(enc, &mut written as *mut c_int) };
    if !ptr.is_null() && written > 0 {
        let slice = unsafe { std::slice::from_raw_parts(ptr as *const u8, written as usize) };
        out.write_all(slice).map_err(|_| NativeError::WriteFailed)?;
        output_bytes += written as u64;
    }
    out.flush().map_err(|_| NativeError::WriteFailed)?;
    sink.emit(&progress_event(ProgressPhase::Finalizing, Some(100)));

    let duration_ms = if in_sample_rate > 0 {
        Some(((decoded_frames as u128 * 1000u128) / (in_sample_rate as u128)) as u64)
    } else {
        None
    };

    Ok(Mp3ExtractReport {
        input_bytes,
        output_bytes,
        duration_ms,
    })
}

fn append_pcm_i16_planar(
    decoded: AudioBufferRef<'_>,
    out_channels: usize,
    out: &mut [Vec<i16>],
    in_rate: u32,
    out_rate: u32,
) -> Result<(), NativeError> {
    let spec = *decoded.spec();
    let frames = decoded.frames();
    let ch_count = spec.channels.count();
    if ch_count == 0 || frames == 0 {
        return Ok(());
    }
    let mut sample_buf = SampleBuffer::<i16>::new(frames as u64, spec);
    sample_buf.copy_interleaved_ref(decoded);
    let samples = sample_buf.samples();

    // Convert to target channel layout first (planar).
    let mut planar: Vec<Vec<i16>> = (0..out_channels)
        .map(|_| Vec::with_capacity(frames))
        .collect();
    if out_channels == 1 {
        for frame in samples.chunks(ch_count) {
            let l = frame.get(0).copied().unwrap_or(0) as i32;
            let r = frame.get(1).copied().unwrap_or(l as i16) as i32;
            let mixed = if ch_count == 1 { l } else { (l + r) / 2 };
            planar[0].push(mixed as i16);
        }
    } else {
        for frame in samples.chunks(ch_count) {
            let l = frame.get(0).copied().unwrap_or(0);
            let r = if ch_count == 1 {
                l
            } else {
                frame.get(1).copied().unwrap_or(l)
            };
            planar[0].push(l);
            planar[1].push(r);
        }
    }

    // Explicit resample when source rate differs from encoder rate (linear interpolation, bounded per buffer).
    if in_rate == out_rate {
        for (dst, src) in out.iter_mut().zip(planar.iter()) {
            dst.extend_from_slice(src);
        }
        return Ok(());
    }
    if in_rate == 0 || out_rate == 0 {
        return Err(NativeError::UnsupportedInput);
    }
    let in_len = planar[0].len();
    let out_len = ((in_len as u64 * out_rate as u64) / in_rate as u64).max(1) as usize;
    for ch in 0..out_channels {
        let src = &planar[ch];
        let dst = &mut out[ch];
        dst.reserve(out_len);
        for i in 0..out_len {
            let src_pos = (i as u64 * in_rate as u64) as f64 / out_rate as f64;
            let idx = src_pos.floor() as usize;
            let frac = src_pos - (idx as f64);
            let s0 = *src.get(idx).unwrap_or_else(|| src.last().unwrap_or(&0)) as f64;
            let s1 = *src.get(idx + 1).unwrap_or_else(|| src.last().unwrap_or(&0)) as f64;
            let v = s0 + (s1 - s0) * frac;
            dst.push(v.round().clamp(i16::MIN as f64, i16::MAX as f64) as i16);
        }
    }
    Ok(())
}

fn map_probe_err(e: SymphoniaError) -> NativeError {
    match e {
        SymphoniaError::IoError(ioe) => match ioe.kind() {
            std::io::ErrorKind::NotFound => NativeError::InputUnreadable,
            std::io::ErrorKind::PermissionDenied => NativeError::PermissionDenied,
            _ => NativeError::UnsupportedInput,
        },
        SymphoniaError::Unsupported(_) => NativeError::UnsupportedInput,
        _ => NativeError::UnsupportedInput,
    }
}

fn map_decode_err(e: SymphoniaError) -> NativeError {
    match e {
        SymphoniaError::IoError(ioe) => match ioe.kind() {
            std::io::ErrorKind::UnexpectedEof => NativeError::ReadFailed,
            std::io::ErrorKind::PermissionDenied => NativeError::PermissionDenied,
            _ => NativeError::ReadFailed,
        },
        SymphoniaError::DecodeError(_) => NativeError::DecodeFailed,
        SymphoniaError::Unsupported(_) => NativeError::UnsupportedInput,
        SymphoniaError::ResetRequired => NativeError::DecodeFailed,
        _ => NativeError::Internal,
    }
}
