package com.watermelon.rustnativebridge

/**
 * Production bridge to the Phase 2 native library (`watermelon_media_engine`).
 *
 * The native library is loaded with `System.loadLibrary`; version
 * negotiation happens in [abiVersion] and a mismatch must be treated as a
 * bridge failure (the caller must not use the library).
 */
class RustMediaBridge {
    companion object {
        const val NATIVE_LIBRARY: String = "watermelon_media_engine"
    }

    init {
        System.loadLibrary(NATIVE_LIBRARY)
    }

    @JvmName("phase2_abi_version")
    external fun abiVersion(): Int

    @JvmName("phase2_create_session")
    external fun createSession(): Long

    @JvmName("phase2_run_stream_operation")
    external fun runStreamOperation(
        session: Long,
        input: String?,
        fd: Int,
        staging: String?,
        chunkSize: Int,
        progressEvery: Int,
    ): Int

    @JvmName("phase2_close_session")
    external fun closeSession(session: Long)
}
