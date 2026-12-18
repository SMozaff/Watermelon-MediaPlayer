//! Host tests for the versioned `extern "C"` ABI.
//!
//! The ABI is declared here so the tests link against the crate's exported
//! symbols.

use std::ffi::CString;
use std::os::raw::{c_char, c_int, c_void};

extern "C" {
    fn phase2_abi_version() -> c_int;
    fn phase2_create_session() -> *mut c_void;
    fn phase2_close_session(session: *mut c_void) -> c_int;
    fn phase2_session_state(session: *mut c_void) -> c_int;
    fn phase2_cancel_session(session: *mut c_void) -> c_int;
    fn phase2_run_stream_operation(
        session: *mut c_void,
        input: *const c_char,
        fd: c_int,
        staging: *const c_char,
        chunk_size: c_int,
        progress_every: c_int,
    ) -> c_int;
    fn phase2_copy_last_result(session: *mut c_void, out: *mut Phase2Result) -> c_int;
    fn phase2_copy_last_error(session: *mut c_void, out: *mut c_char, capacity: usize) -> c_int;
}

#[repr(C)]
struct Phase2Result {
    status: c_int,
    error_code: c_int,
    input_bytes: u64,
    output_bytes: u64,
    input_digest: [u8; 32],
    output_digest: [u8; 32],
    cancelled: c_int,
}

// Force the media-engine rlib (and therefore the #[no_mangle] ABI symbols)
// to be linked into this test binary.
#[allow(dead_code)]
fn force_abi_link() {
    let _ = watermelon_media_engine::abi_version;
}

fn cstr(value: &str) -> CString {
    CString::new(value).unwrap()
}

fn temp_path(name: &str) -> String {
    let mut path = std::env::temp_dir();
    path.push(format!("watermelon-ffi-{}-{}", name, std::process::id()));
    path.to_string_lossy().to_string()
}

#[test]
fn abi_version_is_exported_and_stable() {
    assert_eq!(unsafe { phase2_abi_version() }, 3);
}

#[test]
fn session_create_and_close() {
    let handle = unsafe { phase2_create_session() };
    assert!(!handle.is_null());
    let state = unsafe { phase2_session_state(handle) };
    assert_eq!(state, 0); // Created
    unsafe { phase2_close_session(handle) };
}

#[test]
fn run_stream_operation_copies_input_to_staging() {
    let input_path = temp_path("ffi-input");
    let staging_path = temp_path("ffi-staging");
    std::fs::write(&input_path, b"phase-two payload").unwrap();
    let input = cstr(&input_path);
    let staging = cstr(&staging_path);
    let handle = unsafe { phase2_create_session() };
    let status =
        unsafe { phase2_run_stream_operation(handle, input.as_ptr(), -1, staging.as_ptr(), 16, 1) };
    assert_eq!(status, 0);
    // Session reached Succeeded (state 2).
    assert_eq!(unsafe { phase2_session_state(handle) }, 2);
    let mut result = Phase2Result {
        status: -1,
        error_code: -1,
        input_bytes: 0,
        output_bytes: 0,
        input_digest: [0; 32],
        output_digest: [0; 32],
        cancelled: 0,
    };
    assert_eq!(unsafe { phase2_copy_last_result(handle, &mut result) }, 0);
    assert_eq!(result.status, 0);
    assert_eq!(result.input_bytes, 17);
    assert_eq!(result.output_bytes, 17);
    let written = std::fs::read(&staging_path).unwrap();
    assert_eq!(written, b"phase-two payload");
    unsafe { phase2_close_session(handle) };
    let _ = std::fs::remove_file(&input_path);
    let _ = std::fs::remove_file(&staging_path);
}

#[test]
fn run_stream_operation_with_missing_input_reports_error() {
    let input = cstr("/nonexistent/watermelon-missing-input");
    let handle = unsafe { phase2_create_session() };
    let status =
        unsafe { phase2_run_stream_operation(handle, input.as_ptr(), -1, std::ptr::null(), 16, 1) };
    assert_ne!(status, 0);
    assert_eq!(unsafe { phase2_session_state(handle) }, 3); // Failed
    let mut error = [0i8; 256];
    assert!(unsafe { phase2_copy_last_error(handle, error.as_mut_ptr(), error.len()) } > 0);
    let message = unsafe { std::ffi::CStr::from_ptr(error.as_ptr()) }
        .to_string_lossy()
        .to_string();
    assert!(message.contains("unreadable"), "message: {message}");
    unsafe { phase2_close_session(handle) };
}

#[test]
fn run_stream_operation_rejects_bad_chunk_size() {
    let handle = unsafe { phase2_create_session() };
    let input = cstr("/tmp/anything");
    let status =
        unsafe { phase2_run_stream_operation(handle, input.as_ptr(), -1, std::ptr::null(), 0, 1) };
    assert_ne!(status, 0);
    unsafe { phase2_close_session(handle) };
}

#[test]
fn run_stream_operation_rejects_source_staging_alias() {
    let path = temp_path("ffi-alias");
    let input = cstr(&path);
    let staging = cstr(&path);
    let handle = unsafe { phase2_create_session() };
    let status =
        unsafe { phase2_run_stream_operation(handle, input.as_ptr(), -1, staging.as_ptr(), 16, 1) };
    assert_ne!(status, 0);
    unsafe { phase2_close_session(handle) };
}

#[test]
fn null_session_is_rejected() {
    let status = unsafe {
        phase2_run_stream_operation(
            std::ptr::null_mut(),
            std::ptr::null(),
            -1,
            std::ptr::null(),
            16,
            1,
        )
    };
    assert_eq!(status, -1);
}

#[test]
fn cancel_on_null_returns_error() {
    let rc = unsafe { phase2_cancel_session(std::ptr::null_mut()) };
    assert_eq!(rc, -1);
}

#[test]
fn session_state_on_null_returns_error() {
    let rc = unsafe { phase2_session_state(std::ptr::null_mut()) };
    assert_eq!(rc, -1);
}

#[test]
fn stale_handle_is_rejected_after_close() {
    let handle = unsafe { phase2_create_session() };
    assert_eq!(unsafe { phase2_close_session(handle) }, 0);
    assert_eq!(unsafe { phase2_session_state(handle) }, -1);
    assert_eq!(unsafe { phase2_cancel_session(handle) }, -1);
    assert_eq!(unsafe { phase2_close_session(handle) }, -1);
}

#[test]
fn close_racing_readers_never_dereferences_freed_memory() {
    let handle = unsafe { phase2_create_session() } as usize;
    let reader = std::thread::spawn(move || {
        for _ in 0..10_000 {
            let rc = unsafe { phase2_session_state(handle as *mut c_void) };
            if rc == -1 {
                break;
            }
            assert!((0..=5).contains(&rc));
        }
    });
    assert_eq!(unsafe { phase2_close_session(handle as *mut c_void) }, 0);
    reader.join().unwrap();
    assert_eq!(unsafe { phase2_session_state(handle as *mut c_void) }, -1);
}

#[test]
fn error_code_mapping_matches_phase1_categories() {
    use watermelon_media_engine::NativeError;
    assert_eq!(
        NativeError::InvalidRequest("x".into()).phase1_category(),
        "INVALID_REQUEST"
    );
    assert_eq!(
        NativeError::InvalidSession.phase1_category(),
        "INVALID_REQUEST"
    );
    assert_eq!(
        NativeError::InputUnreadable.phase1_category(),
        "SOURCE_UNREADABLE"
    );
    assert_eq!(
        NativeError::PermissionDenied.phase1_category(),
        "PERMISSION_DENIED"
    );
    assert_eq!(
        NativeError::UnsupportedInput.phase1_category(),
        "SOURCE_UNSUPPORTED"
    );
    assert_eq!(
        NativeError::ReadFailed.phase1_category(),
        "SOURCE_UNREADABLE"
    );
    assert_eq!(NativeError::WriteFailed.phase1_category(), "STORAGE_FULL");
    assert_eq!(NativeError::Cancelled.phase1_category(), "CANCELLED");
    assert_eq!(NativeError::Internal.phase1_category(), "UNKNOWN");
}

#[test]
fn abi_version_mismatch_is_reported() {
    let err = watermelon_media_engine::abi::check_abi_version(99).unwrap_err();
    assert_eq!(err.code(), 11);
    assert_eq!(err.phase1_category(), "UNKNOWN");
}

#[test]
fn stale_session_still_consumes_transferred_fd() {
    use std::os::fd::IntoRawFd;
    let input_path = temp_path("stale-fd");
    std::fs::write(&input_path, b"owned").unwrap();
    let fd = std::fs::File::open(&input_path).unwrap().into_raw_fd();
    assert!(std::fs::metadata(format!("/proc/self/fd/{fd}")).is_ok());
    let handle = unsafe { phase2_create_session() };
    assert_eq!(unsafe { phase2_close_session(handle) }, 0);
    let status = unsafe {
        phase2_run_stream_operation(handle, std::ptr::null(), fd, std::ptr::null(), 16, 1)
    };
    assert_eq!(status, -1);
    assert!(std::fs::metadata(format!("/proc/self/fd/{fd}")).is_err());
    let _ = std::fs::remove_file(input_path);
}
