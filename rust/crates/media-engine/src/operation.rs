//! The Phase 2 test operation: a bounded stream inspection/copy.
//!
//! The operation reads the input source in bounded chunks, optionally writes the
//! same bytes to the authorized staging destination, computes SHA-256 digests of
//! the input and the output, and emits throttled progress events. It never
//! buffers the whole file: memory is bounded by `chunk_size`.

use std::fs::File;
use std::io::{self, Write};
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};

use crate::error::NativeError;
use crate::events::{EventSink, NativeEvent, ProgressPhase};
use crate::sha256::Sha256;
use crate::source::SourceHandle;

/// Configuration for the stream operation.
#[derive(Debug)]
pub struct StreamOperationConfig {
    /// Bounded chunk size in bytes. Must be > 0.
    pub chunk_size: usize,
    /// Emit a progress event every N chunks (1 = every chunk).
    pub progress_every_chunks: usize,
    /// Optional failure injection (tests only).
    pub injection: Option<OperationInjection>,
}

impl Default for StreamOperationConfig {
    fn default() -> StreamOperationConfig {
        StreamOperationConfig {
            chunk_size: 64 * 1024,
            progress_every_chunks: 100,
            injection: None,
        }
    }
}

/// Test-only failure injection.
#[derive(Debug)]
pub enum OperationInjection {
    /// The next read call returns this I/O error.
    ReadError(io::Error),
    /// The next read call panics (used to prove panic containment).
    Panic,
}

/// Deterministic report of a completed (or cancelled) stream operation.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct StreamOperationReport {
    pub input_bytes: u64,
    pub output_bytes: u64,
    pub input_digest: [u8; 32],
    pub output_digest: [u8; 32],
    pub cancelled: bool,
}

impl StreamOperationConfig {
    pub fn validate(&self) -> Result<(), NativeError> {
        if self.chunk_size == 0 {
            return Err(NativeError::InvalidRequest(
                "chunk_size must be > 0".to_string(),
            ));
        }
        if self.progress_every_chunks == 0 {
            return Err(NativeError::InvalidRequest(
                "progress_every_chunks must be > 0".to_string(),
            ));
        }
        Ok(())
    }
}

fn io_error_to_native(error: io::Error) -> NativeError {
    match error.kind() {
        io::ErrorKind::PermissionDenied => NativeError::PermissionDenied,
        _ => NativeError::ReadFailed,
    }
}

/// Runs the bounded stream operation.
///
/// `cancel` is polled before each chunk; when cancellation is observed the
/// operation returns `Err(NativeError::Cancelled)`. `staging` is the only
/// authorized output destination; when it is `None` the input is only
/// inspected. The input source is consumed by the operation and dropped when
/// the operation returns.
pub fn run_stream_operation(
    input: Box<dyn SourceHandle>,
    staging: Option<&str>,
    config: StreamOperationConfig,
    cancel: &AtomicBool,
    sink: &dyn EventSink,
) -> Result<StreamOperationReport, NativeError> {
    config.validate()?;
    let mut input = input;
    let mut staging_file: Option<File> = match staging {
        Some(path) => match File::create(Path::new(path)) {
            Ok(file) => Some(file),
            Err(_) => return Err(NativeError::WriteFailed),
        },
        None => None,
    };
    let chunk_size = config.chunk_size;
    let progress_every = config.progress_every_chunks;
    let mut injection = config.injection;
    let mut chunk = vec![0u8; chunk_size];
    let mut input_bytes: u64 = 0;
    let mut output_bytes: u64 = 0;
    let mut chunk_index: usize = 0;
    let mut input_hash = Sha256::new();
    let mut output_hash = Sha256::new();

    loop {
        if cancel.load(Ordering::SeqCst) {
            return Err(NativeError::Cancelled);
        }
        if let Some(injection) = injection.take() {
            match injection {
                OperationInjection::ReadError(error) => return Err(io_error_to_native(error)),
                OperationInjection::Panic => panic!("injected operation panic"),
            }
        }
        let n = match input.read_chunk(&mut chunk) {
            Ok(n) => n,
            Err(error) => return Err(io_error_to_native(error)),
        };
        if n == 0 {
            break;
        }
        input_hash.update(&chunk[..n]);
        input_bytes = input_bytes.wrapping_add(n as u64);
        if let Some(file) = staging_file.as_mut() {
            if file.write_all(&chunk[..n]).is_err() {
                return Err(NativeError::WriteFailed);
            }
            output_bytes = output_bytes.wrapping_add(n as u64);
            output_hash.update(&chunk[..n]);
        }
        chunk_index += 1;
        if chunk_index.is_multiple_of(progress_every) {
            sink.emit(&NativeEvent::Progress {
                phase: ProgressPhase::Processing,
                percent: None,
            });
        }
    }

    if let Some(file) = staging_file.as_mut() {
        if file.flush().is_err() {
            return Err(NativeError::WriteFailed);
        }
    }
    sink.emit(&NativeEvent::Progress {
        phase: ProgressPhase::Finalizing,
        percent: Some(100),
    });

    let report = StreamOperationReport {
        input_bytes,
        output_bytes,
        input_digest: input_hash.finalize(),
        output_digest: output_hash.finalize(),
        cancelled: false,
    };
    Ok(report)
}

/// Convenience for tests: validates a source/staging pair.
pub fn validate_source_staging(
    source: &crate::source::InputSource,
    staging: Option<&str>,
) -> Result<(), NativeError> {
    if let (crate::source::InputSource::Path(path), Some(staging)) = (source, staging) {
        if path == staging {
            return Err(NativeError::InvalidRequest(
                "staging destination must not equal the source path".to_string(),
            ));
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::events::BoundedEventSink;

    struct VecSource {
        data: Vec<u8>,
    }

    impl SourceHandle for VecSource {
        fn read_chunk(&mut self, buf: &mut [u8]) -> io::Result<usize> {
            let n = buf.len().min(self.data.len());
            buf[..n].copy_from_slice(&self.data[..n]);
            self.data.drain(..n);
            Ok(n)
        }
    }

    fn temp_path(name: &str) -> String {
        let mut path = std::env::temp_dir();
        path.push(format!("watermelon-phase2-{}-{}", name, std::process::id()));
        path.to_string_lossy().to_string()
    }

    #[test]
    fn config_validation() {
        assert!(StreamOperationConfig {
            chunk_size: 0,
            progress_every_chunks: 1,
            injection: None
        }
        .validate()
        .is_err());
        assert!(StreamOperationConfig {
            chunk_size: 1,
            progress_every_chunks: 0,
            injection: None
        }
        .validate()
        .is_err());
        assert!(StreamOperationConfig::default().validate().is_ok());
    }

    #[test]
    fn cancellation_is_observed_before_processing() {
        let data = b"hello world".to_vec();
        let source = VecSource { data };
        let cancel = std::sync::atomic::AtomicBool::new(true);
        let sink = BoundedEventSink::new(8);
        let config = StreamOperationConfig {
            chunk_size: 4,
            progress_every_chunks: 1,
            injection: None,
        };
        let err = run_stream_operation(Box::new(source), None, config, &cancel, &sink).unwrap_err();
        assert!(err.is_cancellation());
    }

    #[test]
    fn injected_read_error_maps_to_read_failed() {
        let source = VecSource {
            data: b"x".to_vec(),
        };
        let cancel = std::sync::atomic::AtomicBool::new(false);
        let sink = BoundedEventSink::new(8);
        let config = StreamOperationConfig {
            chunk_size: 4,
            progress_every_chunks: 1,
            injection: Some(OperationInjection::ReadError(std::io::Error::new(
                std::io::ErrorKind::UnexpectedEof,
                "boom",
            ))),
        };
        let err = run_stream_operation(Box::new(source), None, config, &cancel, &sink).unwrap_err();
        assert_eq!(format!("{:?}", err), "ReadFailed");
    }

    #[test]
    fn source_equals_staging_is_rejected() {
        let source = crate::source::InputSource::Path("/tmp/a.bin".to_string());
        let err = validate_source_staging(&source, Some("/tmp/a.bin")).unwrap_err();
        match err {
            NativeError::InvalidRequest(_) => {}
            other => panic!("unexpected: {:?}", other),
        }
    }

    #[test]
    fn copies_input_to_staging_in_bounded_chunks() {
        let data: Vec<u8> = (0..1000u32).map(|i| (i % 251) as u8).collect();
        let staging = temp_path("copy-dst");
        let config = StreamOperationConfig {
            chunk_size: 128,
            progress_every_chunks: 1,
            injection: None,
        };
        let cancel = AtomicBool::new(false);
        let sink = BoundedEventSink::new(64);
        let input: Box<dyn SourceHandle> = Box::new(VecSource { data });
        let report = run_stream_operation(input, Some(&staging), config, &cancel, &sink).unwrap();
        assert_eq!(report.input_bytes, 1000);
        assert_eq!(report.output_bytes, 1000);
        assert!(!report.cancelled);
        let written = std::fs::read(&staging).unwrap();
        assert_eq!(written.len(), 1000);
        // Independent oracle: digest of the source bytes.
        assert_eq!(report.input_digest, crate::sha256::Sha256::digest(&written));
        assert_eq!(
            report.output_digest,
            crate::sha256::Sha256::digest(&written)
        );
        let _ = std::fs::remove_file(&staging);
    }

    #[test]
    fn no_staging_inspects_only() {
        let data: Vec<u8> = b"hello".to_vec();
        let config = StreamOperationConfig::default();
        let cancel = AtomicBool::new(false);
        let sink = BoundedEventSink::new(64);
        let input: Box<dyn SourceHandle> = Box::new(VecSource { data });
        let report = run_stream_operation(input, None, config, &cancel, &sink).unwrap();
        assert_eq!(report.input_bytes, 5);
        assert_eq!(report.output_bytes, 0);
    }

    #[test]
    fn cancellation_before_start_is_detected() {
        let config = StreamOperationConfig::default();
        let cancel = AtomicBool::new(true);
        let sink = BoundedEventSink::new(64);
        let input: Box<dyn SourceHandle> = Box::new(VecSource {
            data: vec![1u8; 10],
        });
        assert!(matches!(
            run_stream_operation(input, None, config, &cancel, &sink),
            Err(NativeError::Cancelled)
        ));
    }

    #[test]
    fn injected_read_error_is_structured() {
        let config = StreamOperationConfig {
            chunk_size: 4,
            progress_every_chunks: 1,
            injection: Some(OperationInjection::ReadError(io::Error::new(
                io::ErrorKind::PermissionDenied,
                "denied",
            ))),
        };
        let cancel = AtomicBool::new(false);
        let sink = BoundedEventSink::new(64);
        let input: Box<dyn SourceHandle> = Box::new(VecSource {
            data: vec![1u8; 10],
        });
        assert_eq!(
            run_stream_operation(input, None, config, &cancel, &sink),
            Err(NativeError::PermissionDenied)
        );
    }
}
