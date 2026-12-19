package com.watermelon.playback.nativebackend

import android.content.Context
import com.watermelon.common.playback.PlaybackBackendId
import com.watermelon.common.playback.PlaybackBackendPreference

object PlaybackBackendRuntime {
    @Volatile var preference: PlaybackBackendPreference = PlaybackBackendPreference.AUTOMATIC
    @Volatile var experimentalRustEnabled: Boolean = false

    @Volatile private var nativeBackend: RustNativePlaybackBackend? = null

    fun resolve(): PlaybackBackendId {
        val pref = preference
        val rustAllowed = experimentalRustEnabled
        return when (pref) {
            PlaybackBackendPreference.RUST_NATIVE -> if (rustAllowed) PlaybackBackendId.RUST_NATIVE else PlaybackBackendId.MEDIA3
            PlaybackBackendPreference.MEDIA3 -> PlaybackBackendId.MEDIA3
            PlaybackBackendPreference.AUTOMATIC -> PlaybackBackendId.MEDIA3 // production default
        }
    }

    @Synchronized
    fun getOrCreateNativeBackend(context: Context): RustNativePlaybackBackend {
        val existing = nativeBackend
        if (existing != null) return existing
        val created = RustNativePlaybackBackend(context.applicationContext)
        nativeBackend = created
        return created
    }

    @Synchronized
    fun peekNativeBackend(): RustNativePlaybackBackend? = nativeBackend

    @Synchronized
    fun clearNativeBackend() {
        nativeBackend = null
    }
}
