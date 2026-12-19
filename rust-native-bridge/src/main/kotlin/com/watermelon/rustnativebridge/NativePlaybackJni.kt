package com.watermelon.rustnativebridge

import android.view.Surface

/**
 * JNI helpers for Phase 7 native playback surface attachment.
 * The actual playback control goes through JNA; these helpers only convert a
 * Java Surface to/from an ANativeWindow* pointer.
 */
object NativePlaybackJni {
    @Volatile private var loaded = false

    private fun ensureLoaded() {
        if (!loaded) {
            synchronized(this) {
                if (!loaded) {
                    System.loadLibrary("watermelon_media_engine")
                    loaded = true
                }
            }
        }
    }

    fun acquireWindow(surface: Surface): Long {
        ensureLoaded()
        return nativeWindowFromSurface(surface)
    }

    fun releaseWindow(windowPtr: Long) {
        if (windowPtr == 0L) return
        ensureLoaded()
        releaseNativeWindow(windowPtr)
    }

    @JvmStatic private external fun nativeWindowFromSurface(surface: Surface): Long
    @JvmStatic private external fun releaseNativeWindow(windowPtr: Long)
}
