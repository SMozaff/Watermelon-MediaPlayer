//! Versioned `extern "C"` ABI used by the Kotlin bridge.
//!
//! Design decision (recorded in the Phase 2 docs): a small, handwritten,
//! handle-based ABI is used instead of extending the UniFFI 0.29 surface.
//! Rationale: the subtitle runtime's UniFFI bindings are already generated and
//! versioned; the Phase 2 hot path is a bounded chunk stream operation, and the
//! contract forbids serializing bulk data across the bridge. Commands, events
//! and status (small) cross the bridge; bulk data stays in native memory.
//!
//! Every exported function is panic-contained: a Rust panic is caught and
//! reported as a structured error; no panic unwinds across the FFI boundary.

use std::os::raw::{c_char, c_int, c_void};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::Mutex;

use crate::abi;
use crate::error::NativeError;
use crate::operation::{run_stream_operation, StreamOperationConfig, StreamOperationReport};
use crate::session::{Session, SessionState};
use crate::source::InputSource;

/// Opaque C struct returned by `phase2_last_result`.
#[repr(C)]
pub struct Phase2Result {
    pub status: c_int,
    pub error_code: c_int,
    pub input_bytes: u64,
    pub output_bytes: u64,
    pub input_digest: [u8; 32],
    pub output_digest: [u8; 32],
    pub cancelled: c_int,
}

impl Phase2Result {
    pub fn success(report: &StreamOperationReport) -> Phase2Result {
        Phase2Result {
            status: 0,
            error_code: 0,
            input_bytes: report.input_bytes,
            output_bytes: report.output_bytes,
            input_digest: report.input_digest,
            output_digest: report.output_digest,
            cancelled: 0,
        }
    }

    pub fn failure(error: NativeError) -> Phase2Result {
        if error.is_cancellation() {
            // Cancellation is terminal, not a failure.
            Phase2Result {
                status: 2,
                error_code: 0,
                input_bytes: 0,
                output_bytes: 0,
                input_digest: [0; 32],
                output_digest: [0; 32],
                cancelled: 1,
            }
        } else {
            Phase2Result {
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

/// A session handle plus the last operation result.
use std::ffi::CString;

pub struct SessionBox {
    pub(crate) session: Mutex<Session>,
    pub(crate) last_result: Mutex<Option<Phase2Result>>,
    pub(crate) last_error: Mutex<Option<CString>>,
}

unsafe impl Send for SessionBox {}
unsafe impl Sync for SessionBox {}

fn c_string_to_string(s: *const c_char) -> Option<String> {
    if s.is_null() {
        return None;
    }
    let mut len = 0;
    while unsafe { *s.add(len) } != 0 {
        len += 1;
    }
    if len == 0 {
        return None;
    }
    let mut buf = Vec::with_capacity(len);
    for i in 0..len {
        buf.push(unsafe { *s.add(i) } as u8);
    }
    String::from_utf8(buf).ok()
}

fn store_failure(handle: &SessionBox, error: NativeError) {
    let message = error.description();
    let cmsg = CString::new(message).unwrap_or_else(|_| CString::new("internal error").unwrap());
    *handle.last_result.lock().unwrap() = Some(Phase2Result::failure(error));
    *handle.last_error.lock().unwrap() = Some(cmsg);
}

#[no_mangle]
pub extern "C" fn phase2_abi_version() -> c_int {
    abi::abi_version()
}

#[no_mangle]
pub extern "C" fn phase2_create_session() -> *mut c_void {
    catch_unwind(AssertUnwindSafe(|| {
        let session = Session::new();
        let handle = Box::new(SessionBox {
            session: Mutex::new(session),
            last_result: Mutex::new(None),
            last_error: Mutex::new(None),
        });
        Box::into_raw(handle) as *mut c_void
    }))
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "C" fn phase2_close_session(session: *mut c_void) {
    if session.is_null() {
        return;
    }
    unsafe {
        let handle = &mut *(session as *mut SessionBox);
        if let Ok(mut guard) = handle.session.lock() {
            let session_ref = &mut *guard;
            let _ = session_ref.close();
        }
        let handle = Box::from_raw(session as *mut SessionBox);
        drop(handle);
    }
}

#[no_mangle]
pub extern "C" fn phase2_session_state(session: *mut c_void) -> c_int {
    if session.is_null() {
        return -1;
    }
    unsafe {
        let handle = &*(session as *mut SessionBox);
        match handle.session.lock() {
            Ok(guard) => match guard.state() {
                SessionState::Created => 0,
                SessionState::Running => 1,
                SessionState::Succeeded => 2,
                SessionState::Failed => 3,
                SessionState::Cancelled => 4,
                SessionState::Closed => 5,
            },
            Err(_) => -1,
        }
    }
}

#[no_mangle]
pub extern "C" fn phase2_run_stream_operation(
    session: *mut c_void,
    input: *const c_char,
    fd: c_int,
    staging: *const c_char,
    chunk_size: c_int,
    progress_every: c_int,
    injection_mode: c_int,
) -> c_int {
    if session.is_null() {
        return -1;
    }
    let input = c_string_to_string(input);
    let staging = c_string_to_string(staging);
    let result = catch_unwind(AssertUnwindSafe(|| unsafe {
        let handle = &mut *(session as *mut SessionBox);
        run_operation(
            handle,
            input,
            fd,
            staging,
            chunk_size,
            progress_every,
            injection_mode,
        )
    }));
    match result {
        Ok(Ok(())) => 0,
        Ok(Err(code)) => code,
        Err(_) => {
            if !session.is_null() {
                unsafe {
                    let handle = &mut *(session as *mut SessionBox);
                    {
                        let session_guard = handle.session.lock().unwrap();
                        if session_guard.state() == SessionState::Running {
                            session_guard.record_terminal(SessionState::Failed);
                        }
                    }
                    store_failure(handle, NativeError::Internal);
                }
            }
            NativeError::Internal.code()
        }
    }
}

fn run_operation(
    handle: &mut SessionBox,
    input: Option<String>,
    fd: i32,
    staging: Option<String>,
    chunk_size: c_int,
    progress_every: c_int,
    injection_mode: i32,
) -> Result<(), c_int> {
    if chunk_size <= 0 || progress_every <= 0 {
        let error =
            NativeError::InvalidRequest("chunk_size and progress_every must be > 0".to_string());
        let code = error.code();
        store_failure(handle, error);
        return Err(code);
    }
    let source = match input {
        Some(path) => InputSource::Path(path),
        None => InputSource::Fd(fd),
    };
    if let Some(staging) = &staging {
        if let Err(error) = crate::operation::validate_source_staging(&source, Some(staging)) {
            store_failure(handle, error.clone());
            return Err(error.code());
        }
    }
    // The session must be Created to run an operation.
    {
        let session_guard = handle.session.lock().unwrap();
        if session_guard.state() != SessionState::Created {
            let error = NativeError::InvalidSession;
            let code = error.code();
            store_failure(handle, error);
            return Err(code);
        }
        if let Err(error) = session_guard.begin_run() {
            store_failure(handle, error.clone());
            return Err(error.code());
        }
    }
    // Open the input source (owned by the operation) and run the bounded
    // stream operation inline on the calling thread; the bridge drives this
    // from a background thread so the Android main thread is not blocked.
    let input_source = match source.open() {
        Ok(input) => input,
        Err(error) => {
            let code = error.code();
            {
                let session_guard = handle.session.lock().unwrap();
                session_guard.record_terminal(SessionState::Failed);
            }
            store_failure(handle, error.clone());
            return Err(code);
        }
    };
    let injection = match injection_mode {
        1 => Some(crate::operation::OperationInjection::Panic),
        2 => Some(crate::operation::OperationInjection::ReadError(
            std::io::Error::other("injected read error"),
        )),
        _ => None,
    };
    let config = StreamOperationConfig {
        chunk_size: chunk_size as usize,
        progress_every_chunks: progress_every as usize,
        injection,
    };
    let cancel = {
        let session_guard = handle.session.lock().unwrap();
        session_guard.cancel_flag()
    };
    let sink = crate::events::BoundedEventSink::new(64);
    let result = run_stream_operation(input_source, staging.as_deref(), config, &cancel, &sink);
    // Record the terminal state of the session: the operation's outcome
    // decides Succeeded / Failed / Cancelled.
    match result {
        Ok(report) => {
            {
                let session_guard = handle.session.lock().unwrap();
                session_guard.record_terminal(SessionState::Succeeded);
            }
            let phase2_result = Phase2Result::success(&report);
            *handle.last_result.lock().unwrap() = Some(phase2_result);
            *handle.last_error.lock().unwrap() = None;
            Ok(())
        }
        Err(error) => {
            let terminal = if error.is_cancellation() {
                SessionState::Cancelled
            } else {
                SessionState::Failed
            };
            {
                let session_guard = handle.session.lock().unwrap();
                session_guard.record_terminal(terminal);
            }
            let code = error.code();
            store_failure(handle, error);
            Err(code)
        }
    }
}

#[no_mangle]
pub extern "C" fn phase2_last_result(session: *mut c_void) -> *const Phase2Result {
    if session.is_null() {
        return std::ptr::null();
    }
    unsafe {
        let handle = &*(session as *mut SessionBox);
        match handle.last_result.lock() {
            Ok(guard) => match &*guard {
                Some(result) => result as *const Phase2Result,
                None => std::ptr::null(),
            },
            Err(_) => std::ptr::null(),
        }
    }
}

#[no_mangle]
pub extern "C" fn phase2_cancel_session(session: *mut c_void) -> c_int {
    if session.is_null() {
        return -1;
    }
    catch_unwind(AssertUnwindSafe(|| unsafe {
        let handle = &*(session as *mut SessionBox);
        if let Ok(guard) = handle.session.lock() {
            guard.cancel();
            0
        } else {
            -1
        }
    }))
    .unwrap_or(-1)
}

#[no_mangle]
pub extern "C" fn phase2_last_error(session: *mut c_void) -> *const c_char {
    if session.is_null() {
        return std::ptr::null();
    }
    unsafe {
        let handle = &*(session as *mut SessionBox);
        if let Ok(guard) = handle.last_error.lock() {
            if let Some(message) = &*guard {
                // Owned by the session; valid until next operation or close.
                return message.as_ptr();
            }
        }
    }
    std::ptr::null()
}
