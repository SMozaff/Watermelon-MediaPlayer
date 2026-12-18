package com.watermelon.rustnativebridge

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File

/**
 * Android ownership adapter for content:// input.
 *
 * ContentResolver owns the original ParcelFileDescriptor. We duplicate it,
 * detach the duplicate, and transfer that raw fd to Rust. Rust then owns and
 * closes only the duplicate. The original PFD is always closed by Kotlin.
 */
class AndroidContentSourceBridge(
    private val resolver: ContentResolver,
    private val bridge: RustNativeBridge,
) {
    fun run(
        session: Long,
        source: Uri,
        staging: File?,
        chunkSize: Int = 64 * 1024,
        progressEvery: Int = 100,
    ): BridgeOutcome {
        require(source.scheme == ContentResolver.SCHEME_CONTENT || source.scheme == ContentResolver.SCHEME_FILE)
        resolver.openFileDescriptor(source, "r").use { original ->
            requireNotNull(original) { "content provider returned no file descriptor" }
            val duplicate = ParcelFileDescriptor.dup(original.fileDescriptor)
            val ownedFd = duplicate.detachFd()
            // detachFd transfers ownership. Do not close ownedFd in Kotlin:
            // the Rust InputSource::Fd consumes and closes it.
            return bridge.runStreamOperation(
                session = session,
                input = null,
                fd = ownedFd,
                staging = staging?.absolutePath,
                chunkSize = chunkSize,
                progressEvery = progressEvery,
            )
        }
    }

    fun runMp3(
        session: Long,
        source: Uri,
        staging: File,
        bitrateKbps: Int,
    ): BridgeOutcome {
        require(source.scheme == ContentResolver.SCHEME_CONTENT || source.scheme == ContentResolver.SCHEME_FILE)
        resolver.openFileDescriptor(source, "r").use { original ->
            requireNotNull(original) { "content provider returned no file descriptor" }
            val duplicate = ParcelFileDescriptor.dup(original.fileDescriptor)
            val ownedFd = duplicate.detachFd()
            return bridge.runMp3Extract(
                session = session,
                input = null,
                fd = ownedFd,
                staging = staging.absolutePath,
                bitrateKbps = bitrateKbps,
            )
        }
    }

    fun runTrim(
        session: Long,
        source: Uri,
        staging: File,
        startMs: Long,
        endMs: Long,
        startIsVerifiedKeyframe: Boolean,
    ): BridgeOutcome {
        require(source.scheme == ContentResolver.SCHEME_CONTENT || source.scheme == ContentResolver.SCHEME_FILE)
        resolver.openFileDescriptor(source, "r").use { original ->
            requireNotNull(original) { "content provider returned no file descriptor" }
            val duplicate = ParcelFileDescriptor.dup(original.fileDescriptor)
            val ownedFd = duplicate.detachFd()
            return bridge.runTrim(
                session = session,
                input = null,
                fd = ownedFd,
                staging = staging.absolutePath,
                startMs = startMs,
                endMs = endMs,
                startIsVerifiedKeyframe = startIsVerifiedKeyframe,
            )
        }
    }
}
