package com.watermelon.app

import android.Manifest
import android.os.Build

/**
 * Runtime media permissions the library needs on [sdkInt].
 *
 * - API 34+: asking for READ_MEDIA_VISUAL_USER_SELECTED together with READ_MEDIA_VIDEO is
 *   what opts into Android 14's "Select photos and videos" partial access; without it the
 *   system denies the whole request when the user picks items.
 * - API 33: READ_MEDIA_VIDEO.
 * - API 29-32: READ_EXTERNAL_STORAGE.
 * - API 24-28: the legacy model also needs WRITE_EXTERNAL_STORAGE for the MediaStore
 *   inserts and screenshot writes the app performs (manifest caps it at API 28).
 *
 * Kept as a pure function of [sdkInt] (rather than reading `Build.VERSION.SDK_INT` inline)
 * so every OS branch can be unit-tested on the JVM; [PermissionGate] passes the real value.
 */
internal fun requiredMediaPermissions(sdkInt: Int): Array<String> = when {
    sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
    )
    sdkInt >= Build.VERSION_CODES.TIRAMISU ->
        arrayOf(Manifest.permission.READ_MEDIA_VIDEO)
    sdkInt <= Build.VERSION_CODES.P -> arrayOf(
        Manifest.permission.READ_EXTERNAL_STORAGE,
        Manifest.permission.WRITE_EXTERNAL_STORAGE,
    )
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

/**
 * True when the library can be shown on [sdkInt] given [isGranted].
 *
 * On Android 14+ partial access counts: the user picked specific videos, so
 * READ_MEDIA_VIDEO comes back denied while READ_MEDIA_VISUAL_USER_SELECTED is granted.
 * Treating that as a denial would lock the user out of the very selection they just made.
 * Full access satisfies the plain `all` check.
 */
internal fun hasUsableMediaAccess(sdkInt: Int, isGranted: (String) -> Boolean): Boolean {
    if (sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
        isGranted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    ) {
        return true
    }
    return requiredMediaPermissions(sdkInt).all(isGranted)
}
