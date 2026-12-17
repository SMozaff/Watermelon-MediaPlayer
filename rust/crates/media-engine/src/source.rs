//! Input source handles.
//!
//! The bridge (Kotlin) owns Android URI permissions and ContentResolver access.
//! For a `content://` input the bridge opens a readable descriptor, duplicates it
//! (so the Rust side can own its own copy and close it), and passes the integer
//! descriptor. The Rust side never assumes a `content://` URI is a filesystem
//! path. For host tests and `file://`/plain-path inputs the source is a path.

use std::fs::File;
use std::io::{self, Read};
use std::os::unix::io::{FromRawFd, RawFd};
use std::path::Path;

use crate::error::NativeError;

/// A readable, chunk-oriented input source.
pub trait SourceHandle: Send {
    /// Reads up to `buf.len()` bytes. Returns Ok(0) at end of stream.
    fn read_chunk(&mut self, buf: &mut [u8]) -> io::Result<usize>;
}

/// Source reference as received from the bridge: either a filesystem path
/// (`file://`, plain path) or a duplicated file descriptor.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum InputSource {
    Path(String),
    Fd(i32),
}

impl InputSource {
    /// Opens the source. The returned source is owned by the caller and must be
    /// closed (dropped) by it.
    pub fn open(&self) -> Result<Box<dyn SourceHandle>, NativeError> {
        match self {
            InputSource::Path(path) => match File::open(Path::new(path)) {
                Ok(file) => Ok(Box::new(FileSource { file })),
                Err(error) => Err(Self::open_error(&error)),
            },
            InputSource::Fd(fd) => {
                let file = unsafe { File::from_raw_fd(*fd) };
                Ok(Box::new(FileSource { file }))
            }
        }
    }

    fn open_error(error: &io::Error) -> NativeError {
        match error.kind() {
            io::ErrorKind::NotFound | io::ErrorKind::IsADirectory => NativeError::InputUnreadable,
            io::ErrorKind::PermissionDenied => NativeError::PermissionDenied,
            _ => NativeError::ReadFailed,
        }
    }
}

/// A filesystem-backed source.
pub struct FileSource {
    file: File,
}

impl FileSource {
    pub fn open(path: &str) -> io::Result<FileSource> {
        Ok(FileSource {
            file: File::open(Path::new(path))?,
        })
    }
}

impl SourceHandle for FileSource {
    fn read_chunk(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        self.file.read(buf)
    }
}

/// A descriptor-backed source. The runtime owns the descriptor: the bridge
/// duplicates it before passing it, so Rust closing it here is safe.
pub struct FdSource {
    file: File,
}

impl FdSource {
    /// # Safety
    ///
    /// `fd` must be a valid, open file descriptor that the caller
    /// relinquishes; the returned `FdSource` takes ownership and closes it
    /// when dropped.
    pub unsafe fn from_raw_fd(fd: RawFd) -> FdSource {
        FdSource {
            file: File::from_raw_fd(fd),
        }
    }
}

impl SourceHandle for FdSource {
    fn read_chunk(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        self.file.read(buf)
    }
}

/// Opens a source from a host filesystem path.
pub fn open_path_source(path: &str) -> Result<Box<dyn SourceHandle>, NativeError> {
    InputSource::Path(path.to_string()).open()
}

/// Opens a source from a raw file descriptor.
///
/// # Safety
///
/// `fd` must be a valid, open file descriptor that the caller
/// relinquishes; the returned source takes ownership and closes it when
/// dropped.
pub unsafe fn open_fd_source(fd: RawFd) -> Result<Box<dyn SourceHandle>, NativeError> {
    let file = File::from_raw_fd(fd);
    Ok(Box::new(FileSource { file }))
}

/// Guards against the runtime writing the staging output over the source.
pub fn check_source_staging_alias(
    source: &InputSource,
    staging: Option<&str>,
) -> Result<(), NativeError> {
    if let (InputSource::Path(path), Some(staging)) = (source, staging) {
        if path == staging {
            return Err(NativeError::InvalidRequest(
                "staging destination must not equal the source path".to_string(),
            ));
        }
    }
    Ok(())
}
