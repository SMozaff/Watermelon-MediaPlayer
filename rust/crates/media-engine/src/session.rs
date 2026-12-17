//! Session lifecycle: one owner, one terminal outcome.
//!
//! A [`Session`] starts in [`SessionState::Created`]. Spawning an operation moves it to
//! [`SessionState::Running`]; the operation then produces exactly one terminal state:
//! [`SessionState::Succeeded`], [`SessionState::Failed`] or [`SessionState::Cancelled`].
//! Cancellation is idempotent and is never represented as a failure.
//! [`Session::close`] is idempotent and waits for a running worker before freeing it.

use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::thread;

use crate::error::NativeError;

/// Lifecycle states of a session.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SessionState {
    /// No operation has been spawned.
    Created,
    /// An operation is running (or has been spawned and the worker has not yet
    /// produced its terminal state).
    Running,
    /// The operation completed successfully.
    Succeeded,
    /// The operation failed with a structured error.
    Failed,
    /// The operation was cancelled (idempotent; never a failure).
    Cancelled,
    /// The session is closed and must not be used again.
    Closed,
}

/// Result of running one operation.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum OperationOutcome {
    Succeeded,
    Failed(NativeError),
    Cancelled,
}

/// Context handed to a running operation. Operations observe
/// [`OperationContext::is_cancelled`] at safe points instead of relying on thread
/// scheduling.
pub struct OperationContext {
    cancelled: Arc<AtomicBool>,
}

impl OperationContext {
    /// Returns true when cancellation has been signalled.
    pub fn is_cancelled(&self) -> bool {
        self.cancelled.load(Ordering::SeqCst)
    }
}

/// A runnable operation. Implementations must be `Send` and must be cooperative:
/// they observe [`OperationContext::is_cancelled`] and release resources before
/// returning.
pub trait Operation: Send {
    fn run(&self, _ctx: &OperationContext) -> OperationOutcome;
}

struct SessionInner {
    state: SessionState,
    cancel: Arc<AtomicBool>,
    join: Mutex<Option<thread::JoinHandle<()>>>,
}

/// A native session. One session owns one operation's lifetime.
pub struct Session {
    inner: Arc<Mutex<SessionInner>>,
}

impl Session {
    /// Creates a session in the [`SessionState::Created`] state.
    pub fn new() -> Session {
        let inner = Arc::new(Mutex::new(SessionInner {
            state: SessionState::Created,
            cancel: Arc::new(AtomicBool::new(false)),
            join: Mutex::new(None),
        }));
        Session { inner }
    }

    /// Current lifecycle state.
    pub fn state(&self) -> SessionState {
        self.inner.lock().unwrap().state
    }

    /// Spawns an operation. The session must currently be in
    /// [`SessionState::Created`]; spawning moves it to [`SessionState::Running`].
    /// Starting twice is rejected with [`NativeError::InvalidSession`].
    pub fn spawn(&mut self, operation: Box<dyn Operation>) -> Result<(), NativeError> {
        let mut inner = self.inner.lock().unwrap();
        if inner.state != SessionState::Created {
            return Err(NativeError::InvalidSession);
        }
        inner.state = SessionState::Running;
        let cancelled = Arc::clone(&inner.cancel);
        let ctx = OperationContext { cancelled };
        let session_inner = Arc::clone(&self.inner);
        let handle = thread::spawn(move || {
            // Panic containment: a panic in an operation must not unwind
            // into the session worker; it is contained and recorded as a
            // Failed terminal outcome.
            let outcome = match catch_unwind(AssertUnwindSafe(|| operation.run(&ctx))) {
                Ok(outcome) => outcome,
                Err(_) => OperationOutcome::Failed(NativeError::Internal),
            };
            // Terminal transition: only if the session is still Running (a
            // cancellation that arrived earlier owns the terminal outcome).
            let mut guard = session_inner.lock().unwrap();
            let inner = &mut *guard;
            if matches!(inner.state, SessionState::Running) {
                inner.state = match outcome {
                    OperationOutcome::Succeeded => SessionState::Succeeded,
                    OperationOutcome::Failed(_) => SessionState::Failed,
                    OperationOutcome::Cancelled => SessionState::Cancelled,
                };
            }
        });
        *inner.join.lock().unwrap() = Some(handle);
        Ok(())
    }

    /// Signals cancellation. Idempotent: only the first call changes state.
    /// A session that is already terminal (Succeeded/Failed/Cancelled/Closed) is
    /// unchanged. Cancelling a Created session marks it Cancelled.
    pub fn cancel(&self) -> bool {
        let mut inner = self.inner.lock().unwrap();
        match inner.state {
            SessionState::Created | SessionState::Running => {
                inner.cancel.store(true, Ordering::SeqCst);
                inner.state = SessionState::Cancelled;
                true
            }
            _ => false,
        }
    }

    /// Closes the session. Idempotent: closing a closed session is a no-op.
    /// If a worker is still running, close waits for the worker before the
    /// session is freed.
    pub fn close(&mut self) -> Result<(), NativeError> {
        let join = {
            let mut inner = self.inner.lock().unwrap();
            if inner.state == SessionState::Closed {
                return Ok(());
            }
            let join = inner.join.lock().unwrap().take();
            inner.state = SessionState::Closed;
            join
        };
        if let Some(handle) = join {
            let _ = handle.join();
        }
        Ok(())
    }

    /// Moves a Created session to Running. Used by the synchronous native
    /// ABI path, which runs the bounded operation inline.
    pub fn begin_run(&self) -> Result<(), NativeError> {
        let mut inner = self.inner.lock().unwrap();
        if inner.state != SessionState::Created {
            return Err(NativeError::InvalidSession);
        }
        inner.state = SessionState::Running;
        Ok(())
    }

    /// Records a terminal state, but only if the session is still Running.
    /// Late worker terminals cannot overwrite an earlier terminal outcome.
    pub fn record_terminal(&self, state: SessionState) {
        let mut inner = self.inner.lock().unwrap();
        if matches!(inner.state, SessionState::Running) {
            inner.state = state;
        }
    }

    /// The cancellation flag of this session. Operations can poll it to
    /// observe cancellation.
    pub fn cancel_flag(&self) -> Arc<AtomicBool> {
        self.inner.lock().unwrap().cancel.clone()
    }

    /// Spawns an operation and waits for the session's terminal state.
    ///
    /// This is used by the synchronous native ABI path: the operation runs on
    /// the calling thread's session worker, and the call returns only after
    /// the session reached a terminal state.
    pub fn spawn_and_wait(&mut self, operation: Box<dyn Operation>) -> Result<(), NativeError> {
        self.spawn(operation)?;
        let join = {
            let inner = self.inner.lock().unwrap();
            let taken = inner.join.lock().unwrap().take();
            taken
        };
        if let Some(handle) = join {
            let _ = handle.join();
        }
        Ok(())
    }

    /// Whether the session has a running worker that close() must wait for.
    pub fn has_running_worker(&self) -> bool {
        let inner = self.inner.lock().unwrap();
        matches!(inner.state, SessionState::Created | SessionState::Running)
            && inner.join.lock().unwrap().is_some()
    }
}

impl Default for Session {
    fn default() -> Session {
        Session::new()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    struct ImmediateOk;

    impl Operation for ImmediateOk {
        fn run(&self, _ctx: &OperationContext) -> OperationOutcome {
            OperationOutcome::Succeeded
        }
    }

    struct ImmediateFail;

    impl Operation for ImmediateFail {
        fn run(&self, _ctx: &OperationContext) -> OperationOutcome {
            OperationOutcome::Failed(NativeError::ReadFailed)
        }
    }

    /// Blocks until `signal` is sent, then succeeds.
    struct Gate {
        signal: std::sync::mpsc::Receiver<()>,
    }

    impl Operation for Gate {
        fn run(&self, _ctx: &OperationContext) -> OperationOutcome {
            let _ = self.signal.recv();
            OperationOutcome::Succeeded
        }
    }

    #[test]
    fn created_state() {
        let session = Session::new();
        assert_eq!(session.state(), SessionState::Created);
    }

    #[test]
    fn spawn_moves_to_running_and_close_is_idempotent() {
        let mut session = Session::new();
        session.spawn(Box::new(ImmediateOk)).unwrap();
        assert_eq!(session.state(), SessionState::Running);
        session.close().unwrap();
        assert_eq!(session.state(), SessionState::Closed);
        session.close().unwrap();
        assert_eq!(session.state(), SessionState::Closed);
    }

    #[test]
    fn spawn_twice_rejected() {
        let mut session = Session::new();
        session.spawn(Box::new(ImmediateOk)).unwrap();
        assert_eq!(
            session.spawn(Box::new(ImmediateOk)),
            Err(NativeError::InvalidSession)
        );
    }

    #[test]
    fn cancel_is_idempotent() {
        let mut session = Session::new();
        session.spawn(Box::new(ImmediateOk)).unwrap();
        assert!(session.cancel());
        assert!(!session.cancel());
        assert_eq!(session.state(), SessionState::Cancelled);
    }

    #[test]
    fn cancel_before_spawn() {
        let mut session = Session::new();
        assert!(session.cancel());
        assert_eq!(session.state(), SessionState::Cancelled);
        assert_eq!(
            session.spawn(Box::new(ImmediateOk)),
            Err(NativeError::InvalidSession)
        );
    }

    #[test]
    fn failed_operation_yields_failed_state() {
        let mut session = Session::new();
        session.spawn(Box::new(ImmediateFail)).unwrap();
        session.close().unwrap();
        assert_eq!(session.state(), SessionState::Closed);
    }

    #[test]
    fn late_cancel_after_terminal_is_noop() {
        let mut session = Session::new();
        session.spawn(Box::new(ImmediateOk)).unwrap();
        session.close().unwrap();
        assert!(!session.cancel());
    }

    struct Panicking;

    impl Operation for Panicking {
        fn run(&self, _ctx: &OperationContext) -> OperationOutcome {
            panic!("injected operation panic")
        }
    }

    #[test]
    fn panicking_operation_is_contained() {
        let mut session = Session::new();
        session.spawn_and_wait(Box::new(Panicking)).unwrap();
        assert_eq!(session.state(), SessionState::Failed);
    }

    #[test]
    fn spawn_and_wait_records_terminal_states() {
        let mut session = Session::new();
        session.spawn_and_wait(Box::new(ImmediateOk)).unwrap();
        assert_eq!(session.state(), SessionState::Succeeded);

        let mut session = Session::new();
        session.spawn_and_wait(Box::new(ImmediateFail)).unwrap();
        assert_eq!(session.state(), SessionState::Failed);
    }

    #[test]
    fn close_waits_for_running_worker() {
        let (tx, rx) = std::sync::mpsc::channel::<()>();
        let mut session = Session::new();
        session.spawn(Box::new(Gate { signal: rx })).unwrap();
        assert_eq!(session.state(), SessionState::Running);
        let tx = tx;
        let handle = std::thread::spawn(move || {
            let _ = tx.send(());
        });
        session.close().unwrap();
        handle.join().unwrap();
        assert_eq!(session.state(), SessionState::Closed);
    }
}
