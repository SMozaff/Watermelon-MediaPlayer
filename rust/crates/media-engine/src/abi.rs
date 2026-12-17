//! Native ABI versioning.

use crate::error::NativeError;

/// ABI 2 replaces borrowed result/error pointers with caller-owned copy APIs,
/// removes release fault injection, and uses registry-backed opaque handles.
pub const ABI_VERSION: i32 = 2;

pub fn abi_version() -> i32 {
    ABI_VERSION
}

pub fn check_abi_version(actual: i32) -> Result<(), NativeError> {
    if actual == ABI_VERSION {
        Ok(())
    } else {
        Err(NativeError::VersionMismatch {
            expected: ABI_VERSION,
            actual,
        })
    }
}
