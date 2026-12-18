//! Input source handles.
//!
//! The bridge (Kotlin) owns Android URI permissions and ContentResolver access.
//! For a `content://` input the bridge opens a readable descriptor, duplicates it
//! (so the Rust side can own its own copy and close it), and passes the integer
//! descriptor. The Rust side never assumes a `content://` URI is a filesystem
//! path. For host tests and `file://`/plain-path inputs the source is a path.

use std::fs::File;
use std::io::{self, Read, Seek, SeekFrom};
use std::os::fd::{AsRawFd, FromRawFd, OwnedFd, RawFd};
use std::os::unix::fs::MetadataExt;
use std::path::Path;

use crate::error::NativeError;

/// A readable, chunk-oriented input source.
pub trait SourceHandle: Send {
    /// Reads up to `buf.len()` bytes. Returns Ok(0) at end of stream.
    fn read_chunk(&mut self, buf: &mut [u8]) -> io::Result<usize>;
    /// Seeks if supported. Returns current position.
    fn seek(&mut self, _pos: SeekFrom) -> io::Result<u64> {
        Err(io::Error::new(
            io::ErrorKind::Unsupported,
            "seek unsupported",
        ))
    }
    fn is_seekable(&self) -> bool {
        false
    }
    fn byte_len(&self) -> Option<u64> {
        None
    }
}

/// Source reference as received from the bridge: either a filesystem path
/// (`file://`, plain path) or a duplicated file descriptor.
#[derive(Debug)]
pub enum InputSource {
    Path(String),
    Fd(OwnedFd),
}

impl InputSource {
    /// Takes ownership of a raw descriptor transferred by the Android bridge.
    ///
    /// # Safety
    /// `fd` must be a valid, open file descriptor whose ownership is transferred.
    pub unsafe fn from_owned_fd(fd: RawFd) -> Self {
        Self::Fd(OwnedFd::from_raw_fd(fd))
    }

    /// Opens as a seekable file (needed for MP4 trim/remux). Returns file and length.
    pub fn into_seekable_file(self) -> Result<(File, u64), NativeError> {
        let file = match self {
            InputSource::Path(path) => {
                File::open(Path::new(&path)).map_err(|e| match e.kind() {
                    io::ErrorKind::NotFound | io::ErrorKind::IsADirectory => {
                        NativeError::InputUnreadable
                    }
                    io::ErrorKind::PermissionDenied => NativeError::PermissionDenied,
                    _ => NativeError::ReadFailed,
                })?
            }
            InputSource::Fd(fd) => File::from(fd),
        };
        let len = file.metadata().map(|m| m.len()).unwrap_or(0);
        Ok((file, len))
    }

    /// Opens the source. The returned source is owned by the caller and must be
    /// closed (dropped) by it.
    pub fn open(self) -> Result<Box<dyn SourceHandle>, NativeError> {
        match self {
            InputSource::Path(path) => match File::open(Path::new(&path)) {
                Ok(file) => Ok(Box::new(FileSource { file })),
                Err(error) => Err(Self::open_error(&error)),
            },
            InputSource::Fd(fd) => Ok(Box::new(FileSource {
                file: File::from(fd),
            })),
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
    fn seek(&mut self, pos: SeekFrom) -> io::Result<u64> {
        self.file.seek(pos)
    }
    fn is_seekable(&self) -> bool {
        true
    }
    fn byte_len(&self) -> Option<u64> {
        self.file.metadata().ok().map(|m| m.len())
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
    fn seek(&mut self, pos: SeekFrom) -> io::Result<u64> {
        self.file.seek(pos)
    }
    fn is_seekable(&self) -> bool {
        true
    }
    fn byte_len(&self) -> Option<u64> {
        self.file.metadata().ok().map(|m| m.len())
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
/// Existing path aliases and descriptor-vs-path aliases are compared by
/// device/inode before the staging file is opened or truncated.
pub fn check_source_staging_alias(
    source: &InputSource,
    staging: Option<&str>,
) -> Result<(), NativeError> {
    let Some(staging) = staging else {
        return Ok(());
    };
    let staging_path = Path::new(staging);

    if let InputSource::Path(path) = source {
        if Path::new(path) == staging_path {
            return Err(NativeError::InvalidRequest(
                "staging destination aliases the source".to_string(),
            ));
        }
    }

    // If staging does not yet exist there cannot be an existing-file alias.
    let Ok(staging_meta) = std::fs::metadata(staging_path) else {
        return Ok(());
    };
    let source_meta = match source {
        InputSource::Path(path) => std::fs::metadata(Path::new(path)).ok(),
        // /proc/self/fd follows the descriptor to the underlying object on
        // Linux/Android without taking ownership of the descriptor.
        InputSource::Fd(fd) => std::fs::metadata(format!("/proc/self/fd/{}", fd.as_raw_fd())).ok(),
    };
    if let Some(source_meta) = source_meta {
        if source_meta.dev() == staging_meta.dev() && source_meta.ino() == staging_meta.ino() {
            return Err(NativeError::InvalidRequest(
                "staging destination aliases the source".to_string(),
            ));
        }
    }
    Ok(())
}

#[cfg(test)]
mod alias_tests {
    use super::*;
    use std::os::fd::IntoRawFd;

    fn temp(name: &str) -> std::path::PathBuf {
        std::env::temp_dir().join(format!("watermelon-alias-{name}-{}", std::process::id()))
    }

    #[test]
    fn symlink_or_hardlink_alias_is_rejected() {
        let source = temp("source");
        let alias = temp("alias");
        std::fs::write(&source, b"source").unwrap();
        std::fs::hard_link(&source, &alias).unwrap();
        let result = check_source_staging_alias(
            &InputSource::Path(source.to_string_lossy().to_string()),
            Some(alias.to_string_lossy().as_ref()),
        );
        assert!(result.is_err());
        let _ = std::fs::remove_file(source);
        let _ = std::fs::remove_file(alias);
    }

    #[test]
    fn fd_to_staging_alias_is_rejected_without_consuming_fd() {
        let path = temp("fd");
        std::fs::write(&path, b"source").unwrap();
        let fd = File::open(&path).unwrap().into_raw_fd();
        let result = check_source_staging_alias(
            &unsafe { InputSource::from_owned_fd(fd) },
            Some(path.to_string_lossy().as_ref()),
        );
        assert!(result.is_err());
        let _ = std::fs::remove_file(path);
    }
}
