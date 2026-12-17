//! Native ABI version negotiation.
//!
//! The Kotlin bridge and any other consumer must check the ABI version before
//! using a library handle.

/// ABI version exported by this crate. Bump on any breaking change to the
/// exported surface.
pub const ABI_VERSION: i32 = 1;

/// The runtime's ABI version. Exposed for host-side checks.
pub fn abi_version() -> i32 {
    ABI_VERSION
}

/// Validates that a reported library ABI version matches the expected one.
pub fn check_abi_version(reported: i32) -> Result<(), crate::error::NativeError> {
    if reported == ABI_VERSION {
        Ok(())
    } else {
        Err(crate::error::NativeError::VersionMismatch {
            expected: ABI_VERSION,
            actual: reported,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn version_is_stable() {
        assert_eq!(abi_version(), 1);
        assert!(check_abi_version(1).is_ok());
        assert!(check_abi_version(2).is_err());
    }
}
