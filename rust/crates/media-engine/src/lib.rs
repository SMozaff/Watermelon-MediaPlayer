//! Phase 2 Rust media runtime.
//!
//! This crate provides the native runtime for the Watermelon Adaptive Media Engine:
//! - a session state machine with one terminal outcome per session,
//! - cooperative cancellation that is idempotent and distinguishable from failure,
//! - structured errors with stable codes and a mapping onto the Phase 1 failure vocabulary,
//! - bounded-chunk stream operations (test operation) with throttled progress events,
//! - SHA-256 digests computed incrementally (no full-file buffering),
//! - a small versioned `extern "C"` ABI so the Kotlin bridge can drive native sessions.
//!
//! The crate is host-testable: it has no Android dependencies. Android-specific source
//! handling (content:// descriptors) is supplied by the bridge, which opens the descriptor
//! and passes a file descriptor; the runtime borrows it for the duration of the operation.

pub mod abi;
pub mod compress;
pub mod error;
pub mod events;
pub mod ffi;
pub mod mp3;
pub mod operation;
pub mod playback;
pub mod session;
pub mod sha256;
pub mod source;
pub mod trim;

pub use error::NativeError;
pub use operation::{StreamOperationConfig, StreamOperationReport};
pub use session::{Operation, OperationContext, Session, SessionState};
pub use sha256::Sha256;

/// Version of the native ABI exported by this crate. The Kotlin bridge must reject
/// libraries with a different ABI version.
pub const ABI_VERSION: i32 = abi::ABI_VERSION;

/// The runtime exports a single, versioned entry point used by the bridge for
/// version negotiation and by tests.
pub fn abi_version() -> i32 {
    abi::abi_version()
}
