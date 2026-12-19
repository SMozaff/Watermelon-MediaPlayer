//! Versioned C ABI used by the Kotlin/JNA bridge.
//!
//! Handles are opaque integer tokens backed by a process-local Arc registry.
//! No exported function dereferences caller-provided pointers. Removing a
//! handle from the registry makes it stale immediately while in-flight calls
//! retain an Arc until they return, preventing close-vs-run use-after-free.

use std::collections::HashMap;
use std::ffi::CString;
use std::os::raw::{c_char, c_int, c_void};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::ptr;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex, OnceLock};

use crate::abi;
use crate::compress::{CompressionReport, NativeCompressionMode};
use crate::error::NativeError;
use crate::operation::{run_stream_operation, StreamOperationConfig, StreamOperationReport};
use crate::session::{Session, SessionState};
use crate::source::InputSource;

#[repr(C)]
#[derive(Clone, Copy)]
pub struct Phase2Result {
    pub status: c_int,
    pub error_code: c_int,
    pub input_bytes: u64,
    pub output_bytes: u64,
    pub input_digest: [u8; 32],
    pub output_digest: [u8; 32],
    pub cancelled: c_int,
}

#[repr(C)]
#[derive(Clone, Copy)]
pub struct Phase3Mp3Result {
    pub status: c_int,
    pub error_code: c_int,
    pub input_bytes: u64,
    pub output_bytes: u64,
    pub duration_ms: i64, // -1 when unknown
    pub cancelled: c_int,
}

#[repr(C)]
#[derive(Clone, Copy)]
pub struct Phase5CompressResult {
    pub status: c_int,
    pub error_code: c_int,
    pub input_bytes: u64,
    pub output_bytes: u64,
    pub duration_ms: i64,
    pub width: c_int,
    pub height: c_int,
    pub video_bitrate_bps: c_int,
    pub audio_bitrate_bps: c_int,
    pub used_hardware: c_int,
    pub cancelled: c_int,
    pub video_encoder_name: [c_char; 128],
    pub audio_encoder_name: [c_char; 128],
}

#[repr(C)]
#[derive(Clone, Copy)]
pub struct Phase4TrimResult {
    pub status: c_int,
    pub error_code: c_int,
    pub input_bytes: u64,
    pub output_bytes: u64,
    pub requested_start_ms: i64,
    pub requested_end_ms: i64,
    pub actual_start_ms: i64,
    pub actual_end_ms: i64,
    pub cancelled: c_int,
}

impl Phase5CompressResult {
    fn success(report: &CompressionReport) -> Self {
        let mut video_encoder_name = [0 as c_char; 128];
        if let Some(name) = &report.video_encoder_name {
            let bytes = name.as_bytes();
            let count = bytes.len().min(127);
            for (index, value) in bytes[..count].iter().enumerate() {
                video_encoder_name[index] = *value as c_char;
            }
        }
        let mut audio_encoder_name = [0 as c_char; 128];
        if let Some(name) = &report.audio_encoder_name {
            let bytes = name.as_bytes();
            let count = bytes.len().min(127);
            for (index, value) in bytes[..count].iter().enumerate() {
                audio_encoder_name[index] = *value as c_char;
            }
        }
        Self {
            status: 0,
            error_code: 0,
            input_bytes: report.input_bytes,
            output_bytes: report.output_bytes,
            duration_ms: report.duration_ms.map(|value| value as i64).unwrap_or(-1),
            width: report.width.unwrap_or(0),
            height: report.height.unwrap_or(0),
            video_bitrate_bps: report.video_bitrate_bps,
            audio_bitrate_bps: report.audio_bitrate_bps,
            used_hardware: i32::from(report.used_hardware),
            cancelled: 0,
            video_encoder_name,
            audio_encoder_name,
        }
    }

    fn failure(error: &NativeError) -> Self {
        Self {
            status: if error.is_cancellation() { 2 } else { 1 },
            error_code: if error.is_cancellation() {
                0
            } else {
                error.code()
            },
            input_bytes: 0,
            output_bytes: 0,
            duration_ms: -1,
            width: 0,
            height: 0,
            video_bitrate_bps: 0,
            audio_bitrate_bps: 0,
            used_hardware: 0,
            cancelled: i32::from(error.is_cancellation()),
            video_encoder_name: [0; 128],
            audio_encoder_name: [0; 128],
        }
    }
}

impl Phase2Result {
    fn success(report: &StreamOperationReport) -> Self {
        Self {
            status: 0,
            error_code: 0,
            input_bytes: report.input_bytes,
            output_bytes: report.output_bytes,
            input_digest: report.input_digest,
            output_digest: report.output_digest,
            cancelled: 0,
        }
    }

    fn failure(error: NativeError) -> Self {
        if error.is_cancellation() {
            Self {
                status: 2,
                error_code: 0,
                input_bytes: 0,
                output_bytes: 0,
                input_digest: [0; 32],
                output_digest: [0; 32],
                cancelled: 1,
            }
        } else {
            Self {
                status: 1,
                error_code: error.code(),
                input_bytes: 0,
                output_bytes: 0,
                input_digest: [0; 32],
                output_digest: [0; 32],
                cancelled: 0,
            }
        }
    }
}

struct SessionBox {
    session: Mutex<Session>,
    last_result: Mutex<Option<Phase2Result>>,
    last_mp3_result: Mutex<Option<Phase3Mp3Result>>,
    last_trim_result: Mutex<Option<Phase4TrimResult>>,
    last_compress_result: Mutex<Option<Phase5CompressResult>>,
    last_error: Mutex<Option<CString>>,
}

type Registry = HashMap<usize, Arc<SessionBox>>;

static REGISTRY: OnceLock<Mutex<Registry>> = OnceLock::new();
static NEXT_HANDLE: AtomicUsize = AtomicUsize::new(1);

fn registry() -> &'static Mutex<Registry> {
    REGISTRY.get_or_init(|| Mutex::new(HashMap::new()))
}

fn token(session: *mut c_void) -> Option<usize> {
    let value = session as usize;
    (value != 0).then_some(value)
}

fn lookup(session: *mut c_void) -> Option<Arc<SessionBox>> {
    let id = token(session)?;
    registry().lock().ok()?.get(&id).cloned()
}

fn allocate_handle(handle: Arc<SessionBox>) -> *mut c_void {
    loop {
        let id = NEXT_HANDLE.fetch_add(1, Ordering::Relaxed);
        if id == 0 {
            continue;
        }
        if let Ok(mut entries) = registry().lock() {
            if let std::collections::hash_map::Entry::Vacant(slot) = entries.entry(id) {
                slot.insert(handle);
                return id as *mut c_void;
            }
        } else {
            return ptr::null_mut();
        }
    }
}

fn c_string_to_string(s: *const c_char) -> Option<String> {
    if s.is_null() {
        return None;
    }
    unsafe { std::ffi::CStr::from_ptr(s) }
        .to_str()
        .ok()
        .filter(|value| !value.is_empty())
        .map(ToOwned::to_owned)
}

fn store_failure(handle: &SessionBox, error: NativeError) {
    let message = CString::new(error.description())
        .unwrap_or_else(|_| CString::new("internal error").expect("literal has no NUL"));
    let mp3 = Phase3Mp3Result {
        status: if error.is_cancellation() { 2 } else { 1 },
        error_code: if error.is_cancellation() {
            0
        } else {
            error.code()
        },
        input_bytes: 0,
        output_bytes: 0,
        duration_ms: -1,
        cancelled: if error.is_cancellation() { 1 } else { 0 },
    };

    let trim = Phase4TrimResult {
        status: if error.is_cancellation() { 2 } else { 1 },
        error_code: if error.is_cancellation() {
            0
        } else {
            error.code()
        },
        input_bytes: 0,
        output_bytes: 0,
        requested_start_ms: -1,
        requested_end_ms: -1,
        actual_start_ms: -1,
        actual_end_ms: -1,
        cancelled: if error.is_cancellation() { 1 } else { 0 },
    };
    let compress = Phase5CompressResult::failure(&error);
    if let Ok(mut result) = handle.last_result.lock() {
        *result = Some(Phase2Result::failure(error));
    }
    if let Ok(mut last_mp3) = handle.last_mp3_result.lock() {
        *last_mp3 = Some(mp3);
    }
    if let Ok(mut last_trim) = handle.last_trim_result.lock() {
        *last_trim = Some(trim);
    }
    if let Ok(mut last_compress) = handle.last_compress_result.lock() {
        *last_compress = Some(compress);
    }
    if let Ok(mut last_error) = handle.last_error.lock() {
        *last_error = Some(message);
    }
}

fn state_code(state: SessionState) -> c_int {
    match state {
        SessionState::Created => 0,
        SessionState::Running => 1,
        SessionState::Succeeded => 2,
        SessionState::Failed => 3,
        SessionState::Cancelled => 4,
        SessionState::Closed => 5,
    }
}

#[no_mangle]
pub extern "C" fn phase2_abi_version() -> c_int {
    abi::abi_version()
}

#[no_mangle]
pub extern "C" fn phase2_create_session() -> *mut c_void {
    catch_unwind(AssertUnwindSafe(|| {
        allocate_handle(Arc::new(SessionBox {
            session: Mutex::new(Session::new()),
            last_result: Mutex::new(None),
            last_mp3_result: Mutex::new(None),
            last_trim_result: Mutex::new(None),
            last_compress_result: Mutex::new(None),
            last_error: Mutex::new(None),
        }))
    }))
    .unwrap_or(ptr::null_mut())
}

/// Removes the handle from the registry immediately. In-flight calls keep an
/// Arc and therefore remain memory-safe. Close also signals cancellation so a
/// synchronous operation can finish promptly.
#[no_mangle]
pub extern "C" fn phase2_close_session(session: *mut c_void) -> c_int {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(id) = token(session) else {
            return -1;
        };
        let handle = match registry().lock() {
            Ok(mut entries) => entries.remove(&id),
            Err(_) => None,
        };
        let Some(handle) = handle else {
            return -1;
        };
        let result = match handle.session.lock() {
            Ok(mut guard) => {
                guard.cancel();
                guard.close().map(|_| 0).unwrap_or(-1)
            }
            Err(_) => -1,
        };
        result
    }))
    .unwrap_or(-1)
}

#[no_mangle]
pub extern "C" fn phase2_session_state(session: *mut c_void) -> c_int {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(handle) = lookup(session) else {
            return -1;
        };
        let result = match handle.session.lock() {
            Ok(guard) => state_code(guard.state()),
            Err(_) => -1,
        };
        result
    }))
    .unwrap_or(-1)
}

#[no_mangle]
pub extern "C" fn phase2_run_stream_operation(
    session: *mut c_void,
    input: *const c_char,
    fd: c_int,
    staging: *const c_char,
    chunk_size: c_int,
    progress_every: c_int,
) -> c_int {
    // Adopt a transferred fd before session lookup. From this point Rust owns
    // it on every return path, including a stale/closed session token.
    let source = match c_string_to_string(input) {
        Some(path) => Some(InputSource::Path(path)),
        None if fd >= 0 => Some(unsafe { InputSource::from_owned_fd(fd) }),
        None => None,
    };
    let Some(handle) = lookup(session) else {
        drop(source);
        return -1;
    };
    let Some(source) = source else {
        let error = NativeError::InvalidRequest("input path or owned fd required".to_string());
        let code = error.code();
        store_failure(&handle, error);
        return code;
    };
    let staging = c_string_to_string(staging);
    let result = catch_unwind(AssertUnwindSafe(|| {
        run_operation(&handle, source, staging, chunk_size, progress_every)
    }));
    match result {
        Ok(Ok(())) => 0,
        Ok(Err(code)) => code,
        Err(_) => {
            if let Ok(session_guard) = handle.session.lock() {
                session_guard.record_terminal(SessionState::Failed);
            }
            store_failure(&handle, NativeError::Internal);
            NativeError::Internal.code()
        }
    }
}

fn run_operation(
    handle: &SessionBox,
    source: InputSource,
    staging: Option<String>,
    chunk_size: c_int,
    progress_every: c_int,
) -> Result<(), c_int> {
    if chunk_size <= 0 || progress_every <= 0 {
        let error =
            NativeError::InvalidRequest("chunk_size and progress_every must be > 0".to_string());
        let code = error.code();
        store_failure(handle, error);
        return Err(code);
    }
    if let Err(error) = crate::operation::validate_source_staging(&source, staging.as_deref()) {
        let code = error.code();
        store_failure(handle, error);
        return Err(code);
    }
    {
        let session_guard = match handle.session.lock() {
            Ok(guard) => guard,
            Err(_) => return Err(NativeError::Internal.code()),
        };
        if let Err(error) = session_guard.begin_run() {
            let code = error.code();
            drop(session_guard);
            store_failure(handle, error);
            return Err(code);
        }
    }

    let input_source = match source.open() {
        Ok(input) => input,
        Err(error) => {
            let code = error.code();
            if let Ok(session_guard) = handle.session.lock() {
                session_guard.record_terminal(SessionState::Failed);
            }
            store_failure(handle, error);
            return Err(code);
        }
    };
    let cancel = match handle.session.lock() {
        Ok(session_guard) => session_guard.cancel_flag(),
        Err(_) => return Err(NativeError::Internal.code()),
    };
    let config = StreamOperationConfig {
        chunk_size: chunk_size as usize,
        progress_every_chunks: progress_every as usize,
        injection: None,
    };
    let sink = crate::events::BoundedEventSink::new(64);
    let result = run_stream_operation(input_source, staging.as_deref(), config, &cancel, &sink);
    match result {
        Ok(report) => {
            if let Ok(session_guard) = handle.session.lock() {
                session_guard.record_terminal(SessionState::Succeeded);
            }
            if let Ok(mut last_result) = handle.last_result.lock() {
                *last_result = Some(Phase2Result::success(&report));
            }
            if let Ok(mut last_error) = handle.last_error.lock() {
                *last_error = None;
            }
            Ok(())
        }
        Err(error) => {
            let terminal = if error.is_cancellation() {
                SessionState::Cancelled
            } else {
                SessionState::Failed
            };
            if let Ok(session_guard) = handle.session.lock() {
                session_guard.record_terminal(terminal);
            }
            let code = error.code();
            store_failure(handle, error);
            Err(code)
        }
    }
}

/// Copies the result into caller-owned storage. This avoids returning a pointer
/// into session-owned memory that could be invalidated by a concurrent close.
#[allow(clippy::not_unsafe_ptr_arg_deref)]
#[no_mangle]
pub extern "C" fn phase2_copy_last_result(session: *mut c_void, out: *mut Phase2Result) -> c_int {
    catch_unwind(AssertUnwindSafe(|| {
        if out.is_null() {
            return -1;
        }
        let Some(handle) = lookup(session) else {
            return -1;
        };
        let value = match handle.last_result.lock() {
            Ok(guard) => *guard,
            Err(_) => return -1,
        };
        let Some(value) = value else {
            return 1;
        };
        unsafe { ptr::write(out, value) };
        0
    }))
    .unwrap_or(-1)
}

/// Copies the last error as UTF-8 into caller-owned storage. Returns the number
/// of bytes written excluding NUL, 0 when no error, and -1 for invalid input.
#[allow(clippy::not_unsafe_ptr_arg_deref)]
#[no_mangle]
pub extern "C" fn phase2_copy_last_error(
    session: *mut c_void,
    out: *mut c_char,
    capacity: c_int,
) -> c_int {
    catch_unwind(AssertUnwindSafe(|| {
        if out.is_null() || capacity <= 0 {
            return -1;
        }
        let Some(handle) = lookup(session) else {
            return -1;
        };
        let guard = match handle.last_error.lock() {
            Ok(guard) => guard,
            Err(_) => return -1,
        };
        let Some(message) = guard.as_ref() else {
            unsafe { *out = 0 };
            return 0;
        };
        let bytes = message.as_bytes();
        let capacity = capacity as usize;
        let count = bytes.len().min(capacity.saturating_sub(1));
        unsafe {
            ptr::copy_nonoverlapping(bytes.as_ptr(), out.cast::<u8>(), count);
            *out.add(count) = 0;
        }
        count as c_int
    }))
    .unwrap_or(-1)
}

#[no_mangle]
pub extern "C" fn phase2_cancel_session(session: *mut c_void) -> c_int {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(handle) = lookup(session) else {
            return -1;
        };
        let result = match handle.session.lock() {
            Ok(guard) => {
                guard.cancel();
                0
            }
            Err(_) => -1,
        };
        result
    }))
    .unwrap_or(-1)
}

#[no_mangle]
pub extern "C" fn phase3_run_mp3_extract(
    session: *mut c_void,
    input: *const c_char,
    fd: c_int,
    staging: *const c_char,
    bitrate_kbps: c_int,
) -> c_int {
    // Adopt a transferred fd before session lookup. From this point Rust owns
    // it on every return path, including a stale/closed session token.
    let source = match c_string_to_string(input) {
        Some(path) => Some(InputSource::Path(path)),
        None if fd >= 0 => Some(unsafe { InputSource::from_owned_fd(fd) }),
        None => None,
    };
    let Some(handle) = lookup(session) else {
        drop(source);
        return -1;
    };
    let Some(source) = source else {
        let error = NativeError::InvalidRequest("input path or owned fd required".to_string());
        let code = error.code();
        store_failure(&handle, error);
        return code;
    };
    let staging = match c_string_to_string(staging) {
        Some(s) if !s.is_empty() => s,
        _ => {
            let error = NativeError::InvalidRequest("staging path required".to_string());
            let code = error.code();
            store_failure(&handle, error);
            return code;
        }
    };

    let result = catch_unwind(AssertUnwindSafe(|| {
        run_mp3(&handle, source, staging, bitrate_kbps)
    }));
    match result {
        Ok(Ok(())) => 0,
        Ok(Err(code)) => code,
        Err(_) => {
            if let Ok(session_guard) = handle.session.lock() {
                session_guard.record_terminal(SessionState::Failed);
            }
            store_failure(&handle, NativeError::Internal);
            NativeError::Internal.code()
        }
    }
}

fn run_mp3(
    handle: &SessionBox,
    source: InputSource,
    staging: String,
    bitrate_kbps: c_int,
) -> Result<(), c_int> {
    if !(32..=320).contains(&bitrate_kbps) {
        let error = NativeError::InvalidRequest("bitrate must be 32..=320 kbps".to_string());
        let code = error.code();
        store_failure(handle, error);
        return Err(code);
    }
    // Reuse Phase 2 alias check (path-based; fd sources cannot be alias-checked by path).
    if let Err(error) = crate::operation::validate_source_staging(&source, Some(&staging)) {
        let code = error.code();
        store_failure(handle, error);
        return Err(code);
    }

    let cancel_flag = {
        let session_guard = match handle.session.lock() {
            Ok(g) => g,
            Err(_) => return Err(NativeError::Internal.code()),
        };
        if let Err(error) = session_guard.begin_run() {
            let code = error.code();
            drop(session_guard);
            store_failure(handle, error);
            return Err(code);
        }
        session_guard.cancel_flag()
    };

    let input_source = match source.open() {
        Ok(i) => i,
        Err(error) => {
            let code = error.code();
            if let Ok(session_guard) = handle.session.lock() {
                session_guard.record_terminal(SessionState::Failed);
            }
            store_failure(handle, error);
            return Err(code);
        }
    };

    let config = crate::mp3::Mp3EncodeConfig {
        bitrate_kbps: bitrate_kbps as u32,
    };
    let sink = crate::events::BoundedEventSink::new(64);
    match crate::mp3::run_mp3_extract(input_source, &staging, config, &cancel_flag, &sink) {
        Ok(report) => {
            if let Ok(session_guard) = handle.session.lock() {
                session_guard.record_terminal(SessionState::Succeeded);
            }
            if let Ok(mut last) = handle.last_mp3_result.lock() {
                *last = Some(Phase3Mp3Result {
                    status: 0,
                    error_code: 0,
                    input_bytes: report.input_bytes,
                    output_bytes: report.output_bytes,
                    duration_ms: report.duration_ms.map(|v| v as i64).unwrap_or(-1),
                    cancelled: 0,
                });
            }
            if let Ok(mut last_error) = handle.last_error.lock() {
                *last_error = None;
            }
            Ok(())
        }
        Err(error) => {
            let terminal = if error.is_cancellation() {
                SessionState::Cancelled
            } else {
                SessionState::Failed
            };
            if let Ok(session_guard) = handle.session.lock() {
                session_guard.record_terminal(terminal);
            }
            let code = error.code();
            store_failure(handle, error);
            Err(code)
        }
    }
}

#[allow(clippy::not_unsafe_ptr_arg_deref)]
#[no_mangle]
pub extern "C" fn phase3_copy_last_mp3_result(
    session: *mut c_void,
    out: *mut Phase3Mp3Result,
) -> c_int {
    catch_unwind(AssertUnwindSafe(|| {
        if out.is_null() {
            return -1;
        }
        let Some(handle) = lookup(session) else {
            return -1;
        };
        let value = match handle.last_mp3_result.lock() {
            Ok(guard) => *guard,
            Err(_) => return -1,
        };
        let Some(value) = value else {
            return 1;
        };
        unsafe { ptr::write(out, value) };
        0
    }))
    .unwrap_or(-1)
}

#[no_mangle]
pub extern "C" fn phase4_run_trim(
    session: *mut c_void,
    input: *const c_char,
    fd: c_int,
    staging: *const c_char,
    start_ms: i64,
    end_ms: i64,
    start_is_verified_keyframe: c_int,
) -> c_int {
    let source = match c_string_to_string(input) {
        Some(path) => Some(InputSource::Path(path)),
        None if fd >= 0 => Some(unsafe { InputSource::from_owned_fd(fd) }),
        None => None,
    };
    let Some(handle) = lookup(session) else {
        drop(source);
        return -1;
    };
    let Some(source) = source else {
        let error = NativeError::InvalidRequest("input path or owned fd required".to_string());
        let code = error.code();
        store_failure(&handle, error);
        return code;
    };
    let staging = match c_string_to_string(staging) {
        Some(s) if !s.is_empty() => s,
        _ => {
            let error = NativeError::InvalidRequest("staging path required".to_string());
            let code = error.code();
            store_failure(&handle, error);
            return code;
        }
    };

    let result = catch_unwind(AssertUnwindSafe(|| {
        run_trim(
            &handle,
            source,
            staging,
            start_ms,
            end_ms,
            start_is_verified_keyframe != 0,
        )
    }));
    match result {
        Ok(Ok(())) => 0,
        Ok(Err(code)) => code,
        Err(_) => {
            if let Ok(session_guard) = handle.session.lock() {
                session_guard.record_terminal(SessionState::Failed);
            }
            store_failure(&handle, NativeError::Internal);
            NativeError::Internal.code()
        }
    }
}

fn run_trim(
    handle: &SessionBox,
    source: InputSource,
    staging: String,
    start_ms: i64,
    end_ms: i64,
    start_is_verified_keyframe: bool,
) -> Result<(), c_int> {
    if start_ms < 0 || end_ms <= start_ms {
        let error = NativeError::InvalidRequest("invalid trim range".to_string());
        let code = error.code();
        store_failure(handle, error);
        return Err(code);
    }
    if let Err(error) = crate::operation::validate_source_staging(&source, Some(&staging)) {
        let code = error.code();
        store_failure(handle, error);
        return Err(code);
    }
    let cancel_flag = {
        let session_guard = match handle.session.lock() {
            Ok(g) => g,
            Err(_) => return Err(NativeError::Internal.code()),
        };
        if let Err(error) = session_guard.begin_run() {
            let code = error.code();
            drop(session_guard);
            store_failure(handle, error);
            return Err(code);
        }
        session_guard.cancel_flag()
    };

    let (file, input_len) = match source.into_seekable_file() {
        Ok(v) => v,
        Err(error) => {
            let code = error.code();
            if let Ok(session_guard) = handle.session.lock() {
                session_guard.record_terminal(SessionState::Failed);
            }
            store_failure(handle, error);
            return Err(code);
        }
    };

    let req = crate::trim::TrimRequest {
        start_ms: start_ms as u64,
        end_ms: end_ms as u64,
        start_is_verified_keyframe,
    };
    let sink = crate::events::BoundedEventSink::new(64);
    match crate::trim::run_trim_stream_copy(file, input_len, &staging, req, &cancel_flag, &sink) {
        Ok(report) => {
            if let Ok(session_guard) = handle.session.lock() {
                session_guard.record_terminal(SessionState::Succeeded);
            }
            if let Ok(mut last) = handle.last_trim_result.lock() {
                *last = Some(Phase4TrimResult {
                    status: 0,
                    error_code: 0,
                    input_bytes: report.input_bytes,
                    output_bytes: report.output_bytes,
                    requested_start_ms: report.requested_start_ms as i64,
                    requested_end_ms: report.requested_end_ms as i64,
                    actual_start_ms: report.actual_start_ms as i64,
                    actual_end_ms: report.actual_end_ms as i64,
                    cancelled: 0,
                });
            }
            if let Ok(mut last_error) = handle.last_error.lock() {
                *last_error = None;
            }
            Ok(())
        }
        Err(error) => {
            let terminal = if error.is_cancellation() {
                SessionState::Cancelled
            } else {
                SessionState::Failed
            };
            if let Ok(session_guard) = handle.session.lock() {
                session_guard.record_terminal(terminal);
            }
            let code = error.code();
            store_failure(handle, error);
            Err(code)
        }
    }
}

#[no_mangle]
pub extern "C" fn phase5_run_compress(
    session: *mut c_void,
    input: *const c_char,
    fd: c_int,
    staging: *const c_char,
    mode: c_int,
    video_bitrate_bps: c_int,
    audio_bitrate_bps: c_int,
    target_size_mb: c_int,
    source_duration_ms: i64,
    source_size_bytes: i64,
    rotation_degrees: c_int,
) -> c_int {
    let source = match c_string_to_string(input) {
        Some(path) => Some(InputSource::Path(path)),
        None if fd >= 0 => Some(unsafe { InputSource::from_owned_fd(fd) }),
        None => None,
    };
    let Some(handle) = lookup(session) else {
        drop(source);
        return -1;
    };
    let Some(source) = source else {
        let error = NativeError::InvalidRequest("input path or owned fd required".to_string());
        let code = error.code();
        store_failure(&handle, error);
        return code;
    };
    let staging = match c_string_to_string(staging) {
        Some(value) if !value.is_empty() => value,
        _ => {
            let error = NativeError::InvalidRequest("staging path required".to_string());
            let code = error.code();
            store_failure(&handle, error);
            return code;
        }
    };

    let result = catch_unwind(AssertUnwindSafe(|| {
        run_compress(
            &handle,
            source,
            staging,
            mode,
            video_bitrate_bps,
            audio_bitrate_bps,
            target_size_mb,
            source_duration_ms,
            source_size_bytes,
            rotation_degrees,
        )
    }));
    match result {
        Ok(Ok(())) => 0,
        Ok(Err(code)) => code,
        Err(_) => {
            if let Ok(session_guard) = handle.session.lock() {
                session_guard.record_terminal(SessionState::Failed);
            }
            store_failure(&handle, NativeError::Internal);
            NativeError::Internal.code()
        }
    }
}

#[allow(clippy::too_many_arguments)]
fn run_compress(
    handle: &SessionBox,
    source: InputSource,
    staging: String,
    mode: c_int,
    video_bitrate_bps: c_int,
    audio_bitrate_bps: c_int,
    target_size_mb: c_int,
    source_duration_ms: i64,
    source_size_bytes: i64,
    rotation_degrees: c_int,
) -> Result<(), c_int> {
    let native_mode = match mode {
        0 => NativeCompressionMode::Preset,
        1 => NativeCompressionMode::TargetSize,
        _ => {
            let error = NativeError::InvalidRequest("unknown compression mode".to_string());
            let code = error.code();
            store_failure(handle, error);
            return Err(code);
        }
    };
    let cancel_flag = {
        let session_guard = match handle.session.lock() {
            Ok(guard) => guard,
            Err(_) => return Err(NativeError::Internal.code()),
        };
        if let Err(error) = session_guard.begin_run() {
            let code = error.code();
            drop(session_guard);
            store_failure(handle, error);
            return Err(code);
        }
        session_guard.cancel_flag()
    };

    let request = crate::compress::CompressionRequest {
        mode: native_mode,
        video_bitrate_bps,
        audio_bitrate_bps,
        target_size_mb,
        source_duration_ms,
        source_size_bytes,
        source_rotation_degrees: rotation_degrees,
    };
    let sink = crate::events::BoundedEventSink::new(64);
    match crate::compress::run_compress(source, &staging, request, &cancel_flag, &sink) {
        Ok(report) => {
            if let Ok(session_guard) = handle.session.lock() {
                session_guard.record_terminal(SessionState::Succeeded);
            }
            if let Ok(mut last) = handle.last_compress_result.lock() {
                *last = Some(Phase5CompressResult::success(&report));
            }
            if let Ok(mut last_error) = handle.last_error.lock() {
                *last_error = None;
            }
            Ok(())
        }
        Err(error) => {
            let terminal = if error.is_cancellation() {
                SessionState::Cancelled
            } else {
                SessionState::Failed
            };
            if let Ok(session_guard) = handle.session.lock() {
                session_guard.record_terminal(terminal);
            }
            let code = error.code();
            store_failure(handle, error);
            Err(code)
        }
    }
}

#[allow(clippy::not_unsafe_ptr_arg_deref)]
#[no_mangle]
pub extern "C" fn phase5_copy_last_compress_result(
    session: *mut c_void,
    out: *mut Phase5CompressResult,
) -> c_int {
    catch_unwind(AssertUnwindSafe(|| {
        if out.is_null() {
            return -1;
        }
        let Some(handle) = lookup(session) else {
            return -1;
        };
        let value = match handle.last_compress_result.lock() {
            Ok(guard) => *guard,
            Err(_) => return -1,
        };
        let Some(value) = value else {
            return 1;
        };
        unsafe { ptr::write(out, value) };
        0
    }))
    .unwrap_or(-1)
}

#[allow(clippy::not_unsafe_ptr_arg_deref)]
#[no_mangle]
pub extern "C" fn phase4_copy_last_trim_result(
    session: *mut c_void,
    out: *mut Phase4TrimResult,
) -> c_int {
    catch_unwind(AssertUnwindSafe(|| {
        if out.is_null() {
            return -1;
        }
        let Some(handle) = lookup(session) else {
            return -1;
        };
        let value = match handle.last_trim_result.lock() {
            Ok(guard) => *guard,
            Err(_) => return -1,
        };
        let Some(value) = value else {
            return 1;
        };
        unsafe { ptr::write(out, value) };
        0
    }))
    .unwrap_or(-1)
}

// -----------------------------------------------------------------------------
// Phase 7 native playback ABI (experimental). Separate handle registry.
// -----------------------------------------------------------------------------

#[repr(C)]
#[derive(Clone, Copy)]
pub struct Phase7PlaybackSnapshot {
    pub state: c_int,
    pub error_code: c_int,
    pub position_ms: i64,
    pub duration_ms: i64,
    pub buffered_ms: i64,
    pub has_video: c_int,
    pub has_audio: c_int,
    pub width: c_int,
    pub height: c_int,
    pub rotation_degrees: c_int,
    pub sample_rate: c_int,
    pub channel_count: c_int,
    pub audio_tracks: c_int,
    pub selected_audio_track: c_int,
    pub ended: c_int,
    pub video_codec: [c_char; 64],
    pub audio_codec: [c_char; 64],
    pub message: [c_char; 256],
}

impl Default for Phase7PlaybackSnapshot {
    fn default() -> Self {
        Self {
            state: 0,
            error_code: 0,
            position_ms: 0,
            duration_ms: 0,
            buffered_ms: 0,
            has_video: 0,
            has_audio: 0,
            width: 0,
            height: 0,
            rotation_degrees: 0,
            sample_rate: 0,
            channel_count: 0,
            audio_tracks: 0,
            selected_audio_track: -1,
            ended: 0,
            video_codec: [0; 64],
            audio_codec: [0; 64],
            message: [0; 256],
        }
    }
}

#[allow(improper_ctypes)]
extern "C" {
    fn wm_playback_create() -> *mut c_void;
    fn wm_playback_prepare_fd(session: *mut c_void, fd: c_int, offset: i64, length: i64) -> c_int;
    fn wm_playback_prepare_path(session: *mut c_void, path: *const c_char) -> c_int;
    fn wm_playback_attach_surface(session: *mut c_void, window: *mut c_void) -> c_int;
    fn wm_playback_detach_surface(session: *mut c_void) -> c_int;
    fn wm_playback_play(session: *mut c_void) -> c_int;
    fn wm_playback_pause(session: *mut c_void) -> c_int;
    fn wm_playback_seek(session: *mut c_void, position_ms: i64) -> c_int;
    fn wm_playback_set_speed(session: *mut c_void, speed: f32) -> c_int;
    fn wm_playback_select_audio_track(session: *mut c_void, index: c_int) -> c_int;
    fn wm_playback_get_snapshot(session: *mut c_void, out: *mut Phase7PlaybackSnapshot) -> c_int;
    fn wm_playback_read_audio(
        session: *mut c_void,
        out: *mut u8,
        cap: c_int,
        pts_us: *mut i64,
    ) -> c_int;
    fn wm_playback_release(session: *mut c_void) -> c_int;
}

struct PlaybackHandle {
    inner: Mutex<*mut c_void>,
}
unsafe impl Send for PlaybackHandle {}
unsafe impl Sync for PlaybackHandle {}

static PLAYBACK_REGISTRY: OnceLock<Mutex<HashMap<usize, Arc<PlaybackHandle>>>> = OnceLock::new();
static NEXT_PLAYBACK_HANDLE: AtomicUsize = AtomicUsize::new(1);
fn playback_registry() -> &'static Mutex<HashMap<usize, Arc<PlaybackHandle>>> {
    PLAYBACK_REGISTRY.get_or_init(|| Mutex::new(HashMap::new()))
}
fn playback_lookup(session: *mut c_void) -> Option<Arc<PlaybackHandle>> {
    let id = session as usize;
    if id == 0 {
        return None;
    }
    playback_registry().lock().ok()?.get(&id).cloned()
}

#[no_mangle]
pub extern "C" fn phase7_playback_create() -> *mut c_void {
    catch_unwind(AssertUnwindSafe(|| {
        let inner = unsafe { wm_playback_create() };
        if inner.is_null() {
            return ptr::null_mut();
        }
        let handle = Arc::new(PlaybackHandle {
            inner: Mutex::new(inner),
        });
        loop {
            let id = NEXT_PLAYBACK_HANDLE.fetch_add(1, Ordering::Relaxed);
            if id == 0 {
                continue;
            }
            if let Ok(mut entries) = playback_registry().lock() {
                if let std::collections::hash_map::Entry::Vacant(slot) = entries.entry(id) {
                    slot.insert(handle);
                    return id as *mut c_void;
                }
            } else {
                return ptr::null_mut();
            }
        }
    }))
    .unwrap_or(ptr::null_mut())
}

#[no_mangle]
pub extern "C" fn phase7_playback_prepare_fd(
    session: *mut c_void,
    fd: c_int,
    offset: i64,
    length: i64,
) -> c_int {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(handle) = playback_lookup(session) else {
            return -1;
        };
        let inner = *handle.inner.lock().unwrap_or_else(|e| e.into_inner());
        if inner.is_null() {
            return -1;
        }
        unsafe { wm_playback_prepare_fd(inner, fd, offset, length) }
    }))
    .unwrap_or(-1)
}

#[allow(clippy::not_unsafe_ptr_arg_deref)]
#[no_mangle]
pub extern "C" fn phase7_playback_prepare_path(session: *mut c_void, path: *const c_char) -> c_int {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(handle) = playback_lookup(session) else {
            return -1;
        };
        let inner = *handle.inner.lock().unwrap_or_else(|e| e.into_inner());
        if inner.is_null() {
            return -1;
        }
        unsafe { wm_playback_prepare_path(inner, path) }
    }))
    .unwrap_or(-1)
}

/// Attaches a caller-owned Android native window to the playback session.
///
/// # Safety
/// `window` must identify a live ANativeWindow for the duration of this call.
#[no_mangle]
pub unsafe extern "C" fn phase7_playback_attach_window(
    session: *mut c_void,
    window: *mut c_void,
) -> c_int {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(handle) = playback_lookup(session) else {
            return -1;
        };
        let inner = *handle.inner.lock().unwrap_or_else(|e| e.into_inner());
        if inner.is_null() {
            return -1;
        }
        unsafe { wm_playback_attach_surface(inner, window) }
    }))
    .unwrap_or(-1)
}

#[no_mangle]
pub extern "C" fn phase7_playback_detach_window(session: *mut c_void) -> c_int {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(handle) = playback_lookup(session) else {
            return -1;
        };
        let inner = *handle.inner.lock().unwrap_or_else(|e| e.into_inner());
        if inner.is_null() {
            return -1;
        }
        unsafe { wm_playback_detach_surface(inner) }
    }))
    .unwrap_or(-1)
}

#[no_mangle]
pub extern "C" fn phase7_playback_play(session: *mut c_void) -> c_int {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(handle) = playback_lookup(session) else {
            return -1;
        };
        let inner = *handle.inner.lock().unwrap_or_else(|e| e.into_inner());
        if inner.is_null() {
            return -1;
        }
        unsafe { wm_playback_play(inner) }
    }))
    .unwrap_or(-1)
}

#[no_mangle]
pub extern "C" fn phase7_playback_pause(session: *mut c_void) -> c_int {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(handle) = playback_lookup(session) else {
            return -1;
        };
        let inner = *handle.inner.lock().unwrap_or_else(|e| e.into_inner());
        if inner.is_null() {
            return -1;
        }
        unsafe { wm_playback_pause(inner) }
    }))
    .unwrap_or(-1)
}

#[no_mangle]
pub extern "C" fn phase7_playback_seek(session: *mut c_void, position_ms: i64) -> c_int {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(handle) = playback_lookup(session) else {
            return -1;
        };
        let inner = *handle.inner.lock().unwrap_or_else(|e| e.into_inner());
        if inner.is_null() {
            return -1;
        }
        unsafe { wm_playback_seek(inner, position_ms) }
    }))
    .unwrap_or(-1)
}

#[no_mangle]
pub extern "C" fn phase7_playback_set_speed(session: *mut c_void, speed_milli: c_int) -> c_int {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(handle) = playback_lookup(session) else {
            return -1;
        };
        let inner = *handle.inner.lock().unwrap_or_else(|e| e.into_inner());
        if inner.is_null() {
            return -1;
        }
        unsafe { wm_playback_set_speed(inner, speed_milli as f32 / 1000.0) }
    }))
    .unwrap_or(-1)
}

#[no_mangle]
pub extern "C" fn phase7_playback_select_audio_track(session: *mut c_void, index: c_int) -> c_int {
    catch_unwind(AssertUnwindSafe(|| {
        let Some(handle) = playback_lookup(session) else {
            return -1;
        };
        let inner = *handle.inner.lock().unwrap_or_else(|e| e.into_inner());
        if inner.is_null() {
            return -1;
        }
        unsafe { wm_playback_select_audio_track(inner, index) }
    }))
    .unwrap_or(-1)
}

#[allow(clippy::not_unsafe_ptr_arg_deref)]
#[no_mangle]
pub extern "C" fn phase7_playback_get_snapshot(
    session: *mut c_void,
    out: *mut Phase7PlaybackSnapshot,
) -> c_int {
    catch_unwind(AssertUnwindSafe(|| {
        if out.is_null() {
            return -1;
        }
        let Some(handle) = playback_lookup(session) else {
            return -1;
        };
        let inner = *handle.inner.lock().unwrap_or_else(|e| e.into_inner());
        if inner.is_null() {
            return -1;
        }
        unsafe { wm_playback_get_snapshot(inner, out) }
    }))
    .unwrap_or(-1)
}

#[allow(clippy::not_unsafe_ptr_arg_deref)]
#[no_mangle]
pub extern "C" fn phase7_playback_read_audio(
    session: *mut c_void,
    out: *mut u8,
    cap: c_int,
    pts_us: *mut i64,
) -> c_int {
    catch_unwind(AssertUnwindSafe(|| {
        if out.is_null() || cap <= 0 {
            return 0;
        }
        let Some(handle) = playback_lookup(session) else {
            return -1;
        };
        let inner = *handle.inner.lock().unwrap_or_else(|e| e.into_inner());
        if inner.is_null() {
            return -1;
        }
        unsafe { wm_playback_read_audio(inner, out, cap, pts_us) }
    }))
    .unwrap_or(-1)
}

#[no_mangle]
pub extern "C" fn phase7_playback_release(session: *mut c_void) -> c_int {
    catch_unwind(AssertUnwindSafe(|| {
        let id = session as usize;
        if id == 0 {
            return -1;
        }
        let removed = playback_registry()
            .lock()
            .ok()
            .and_then(|mut m| m.remove(&id));
        let Some(handle) = removed else {
            return -1;
        };
        let mut guard = handle.inner.lock().unwrap_or_else(|e| e.into_inner());
        let inner = *guard;
        *guard = ptr::null_mut();
        if inner.is_null() {
            return 0;
        }
        unsafe { wm_playback_release(inner) }
    }))
    .unwrap_or(-1)
}
