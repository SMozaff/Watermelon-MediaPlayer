//! Structured runtime errors.
//!
//! Every error crossing the native boundary is a [`NativeError`]: it carries a stable
//! integer code (so the bridge can map it without parsing messages) and a Phase 1
//! failure-category name (so the same error can be recorded in job history).

/// Stable numeric code for each [`NativeError`].
pub mod error_code {
    pub const INVALID_REQUEST: i32 = 1;
    pub const INVALID_SESSION: i32 = 2;
    pub const CLOSED_SESSION: i32 = 3;
    pub const INPUT_UNREADABLE: i32 = 4;
    pub const PERMISSION_DENIED: i32 = 5;
    pub const UNSUPPORTED_INPUT: i32 = 6;
    pub const READ_FAILED: i32 = 7;
    pub const WRITE_FAILED: i32 = 8;
    pub const IO: i32 = 9;
    pub const INIT_FAILED: i32 = 10;
    pub const VERSION_MISMATCH: i32 = 11;
    pub const INTERNAL: i32 = 12;
    pub const CANCELLED: i32 = 13;
}

/// Stable Phase 1 failure-category name for each [`NativeError`].
pub mod phase1_category {
    pub const INVALID_REQUEST: &str = "INVALID_REQUEST";
    pub const INVALID_SESSION: &str = "INVALID_REQUEST";
    pub const CLOSED_SESSION: &str = "INVALID_REQUEST";
    pub const INPUT_UNREADABLE: &str = "SOURCE_UNREADABLE";
    pub const PERMISSION_DENIED: &str = "PERMISSION_DENIED";
    pub const UNSUPPORTED_INPUT: &str = "SOURCE_UNSUPPORTED";
    pub const READ_FAILED: &str = "SOURCE_UNREADABLE";
    pub const WRITE_FAILED: &str = "STORAGE_FULL";
    pub const NO_AUDIO_TRACK: &str = "NO_AUDIO_TRACK";
    pub const UNSUPPORTED_AUDIO_FORMAT: &str = "UNSUPPORTED_AUDIO_FORMAT";
    pub const ENCODER_FAILED: &str = "ENCODER_FAILED";
    pub const IO: &str = "UNKNOWN";
    pub const UNKNOWN: &str = "UNKNOWN";
    pub const INIT_FAILED: &str = "ENGINE_UNAVAILABLE";
    pub const INTERNAL: &str = "UNKNOWN";
    pub const CANCELLED: &str = "CANCELLED";
}

/// A structured native error.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum NativeError {
    /// The request is malformed (bad arguments, wrong operation/parameter pair).
    InvalidRequest(String),
    /// The session is in a state that cannot accept the operation.
    InvalidSession,
    /// The session is already closed; the handle must not be reused.
    ClosedSession,
    /// The input source could not be opened (missing or unreadable).
    InputUnreadable,
    /// The input source exists but access is denied.
    PermissionDenied,
    /// The input source kind is not supported by the runtime.
    UnsupportedInput,
    /// A read from the input source failed.
    ReadFailed,
    /// A write to the staging output failed.
    WriteFailed,
    /// No decodable audio track was found.
    NoAudioTrack,
    /// Audio channel layout is unsupported by the encoder path.
    UnsupportedChannelLayout,
    /// Decoding failed.
    DecodeFailed,
    /// Encoding failed.
    EncodeFailed,
    /// A generic I/O error that has no better category.
    Io(String),
    /// Native runtime initialization failed.
    InitFailed,
    /// A bridge/library version mismatch.
    VersionMismatch { expected: i32, actual: i32 },
    /// Unexpected internal failure.
    Internal,
    /// The operation was cancelled before it could complete.
    Cancelled,
}

impl NativeError {
    /// Stable numeric code used by the native ABI.
    pub fn code(&self) -> i32 {
        match self {
            NativeError::InvalidRequest(_) => error_code::INVALID_REQUEST,
            NativeError::InvalidSession => error_code::INVALID_SESSION,
            NativeError::ClosedSession => error_code::CLOSED_SESSION,
            NativeError::InputUnreadable => error_code::INPUT_UNREADABLE,
            NativeError::PermissionDenied => error_code::PERMISSION_DENIED,
            NativeError::UnsupportedInput => error_code::UNSUPPORTED_INPUT,
            NativeError::ReadFailed => error_code::READ_FAILED,
            NativeError::WriteFailed => error_code::WRITE_FAILED,
            NativeError::NoAudioTrack => error_code::UNSUPPORTED_INPUT,
            NativeError::UnsupportedChannelLayout => error_code::UNSUPPORTED_INPUT,
            NativeError::DecodeFailed => error_code::READ_FAILED,
            NativeError::EncodeFailed => error_code::INTERNAL,
            NativeError::Io(_) => error_code::IO,
            NativeError::InitFailed => error_code::INIT_FAILED,
            NativeError::VersionMismatch { .. } => error_code::VERSION_MISMATCH,
            NativeError::Internal => error_code::INTERNAL,
            NativeError::Cancelled => error_code::CANCELLED,
        }
    }

    /// Phase 1 failure-category name for this error.
    pub fn phase1_category(&self) -> &'static str {
        match self {
            NativeError::InvalidRequest(_) => phase1_category::INVALID_REQUEST,
            NativeError::InvalidSession => phase1_category::INVALID_SESSION,
            NativeError::ClosedSession => phase1_category::CLOSED_SESSION,
            NativeError::InputUnreadable => phase1_category::INPUT_UNREADABLE,
            NativeError::PermissionDenied => phase1_category::PERMISSION_DENIED,
            NativeError::UnsupportedInput => phase1_category::UNSUPPORTED_INPUT,
            NativeError::ReadFailed => phase1_category::READ_FAILED,
            NativeError::WriteFailed => phase1_category::WRITE_FAILED,
            NativeError::NoAudioTrack => phase1_category::NO_AUDIO_TRACK,
            NativeError::UnsupportedChannelLayout => phase1_category::UNSUPPORTED_AUDIO_FORMAT,
            NativeError::DecodeFailed => phase1_category::UNSUPPORTED_INPUT,
            NativeError::EncodeFailed => phase1_category::ENCODER_FAILED,
            NativeError::Io(_) => phase1_category::IO,
            NativeError::InitFailed => phase1_category::INIT_FAILED,
            NativeError::VersionMismatch { .. } => phase1_category::UNKNOWN,
            NativeError::Internal => phase1_category::INTERNAL,
            NativeError::Cancelled => phase1_category::CANCELLED,
        }
    }

    /// A safe, non-sensitive human-readable description. Never includes paths,
    /// URIs or credentials.
    pub fn description(&self) -> String {
        match self {
            NativeError::InvalidRequest(detail) => format!("invalid request: {detail}"),
            NativeError::InvalidSession => "invalid session state".to_string(),
            NativeError::ClosedSession => "session is closed".to_string(),
            NativeError::InputUnreadable => "input source is unreadable".to_string(),
            NativeError::PermissionDenied => "input source permission denied".to_string(),
            NativeError::UnsupportedInput => "input source is unsupported".to_string(),
            NativeError::ReadFailed => "input source read failed".to_string(),
            NativeError::WriteFailed => "staging output write failed".to_string(),
            NativeError::NoAudioTrack => "no audio track found".to_string(),
            NativeError::UnsupportedChannelLayout => "unsupported audio channel layout".to_string(),
            NativeError::DecodeFailed => "audio decode failed".to_string(),
            NativeError::EncodeFailed => "mp3 encode failed".to_string(),
            NativeError::Io(detail) => format!("I/O error: {detail}"),
            NativeError::InitFailed => "native runtime initialization failed".to_string(),
            NativeError::VersionMismatch { expected, actual } => {
                format!("native ABI version mismatch: expected {expected}, found {actual}")
            }
            NativeError::Internal => "unexpected internal failure".to_string(),
            NativeError::Cancelled => "operation cancelled".to_string(),
        }
    }

    /// Whether this error represents cancellation (never a failure).
    pub fn is_cancellation(&self) -> bool {
        matches!(self, NativeError::Cancelled)
    }
}
