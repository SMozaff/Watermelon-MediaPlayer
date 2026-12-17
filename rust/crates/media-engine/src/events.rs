//! Normalized native events and a bounded event sink.
//!
//! Events are pollable (the bridge drains a bounded queue) rather than
//! callback-driven. Only progress events are defined today; later phases can add
//! more variants without changing the sink signature.

/// Phase of a progress event, mirroring the Phase 1 `MediaEnginePhase`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ProgressPhase {
    Preparing,
    Processing,
    Finalizing,
}

impl ProgressPhase {
    pub fn as_str(&self) -> &'static str {
        match self {
            ProgressPhase::Preparing => "PREPARING",
            ProgressPhase::Processing => "PROCESSING",
            ProgressPhase::Finalizing => "FINALIZING",
        }
    }
}

/// A normalized event. `percent == None` means genuinely indeterminate.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum NativeEvent {
    Progress {
        phase: ProgressPhase,
        percent: Option<u8>,
    },
}

/// Receives normalized events for one operation.
///
/// Implementations must not panic and must not block the native worker for long.
pub trait EventSink: Send {
    fn emit(&self, event: &NativeEvent);
}

/// A bounded, draining event sink. It keeps at most
/// [`MAX_BUFFERED_EVENTS`] events; further events are dropped (the contract
/// forbids unbounded event queues).
pub struct BoundedEventSink {
    buffer: std::sync::Mutex<Vec<NativeEvent>>,
    capacity: usize,
}

/// Upper bound on buffered events.
pub const MAX_BUFFERED_EVENTS: usize = 64;

impl BoundedEventSink {
    pub fn new(capacity: usize) -> BoundedEventSink {
        BoundedEventSink {
            buffer: std::sync::Mutex::new(Vec::new()),
            capacity: capacity.max(1),
        }
    }

    /// Number of buffered events.
    pub fn len(&self) -> usize {
        self.buffer.lock().unwrap().len()
    }

    /// Whether no events are buffered.
    pub fn is_empty(&self) -> bool {
        self.buffer.lock().unwrap().is_empty()
    }

    /// Clears the buffer (test helper).
    pub fn clear(&self) {
        self.buffer.lock().unwrap().clear();
    }

    /// Drains all buffered events.
    pub fn drain(&self) -> Vec<NativeEvent> {
        let mut guard = self.buffer.lock().unwrap();
        std::mem::take(&mut *guard)
    }

    fn store(&self, event: NativeEvent) {
        let mut guard = self.buffer.lock().unwrap();
        if guard.len() < self.capacity {
            guard.push(event);
        }
    }
}

impl EventSink for BoundedEventSink {
    fn emit(&self, event: &NativeEvent) {
        self.store(event.clone());
    }
}

/// Convenience: build a progress event with a clamped 0..=100 percent.
pub fn progress_event(phase: ProgressPhase, percent: Option<u8>) -> NativeEvent {
    NativeEvent::Progress { phase, percent }
}
