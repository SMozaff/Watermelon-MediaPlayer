package com.watermelon.app

import android.Manifest
import android.os.Build
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers the permission matrix that decides whether the library opens. This logic caused a
 * real lockout risk on Android 14 (partial access reported READ_MEDIA_VIDEO as denied), and
 * it is pure, so every OS branch is verified here without an emulator.
 */
class MediaPermissionsTest {

    private fun granted(vararg permissions: String): (String) -> Boolean {
        val set = permissions.toSet()
        return { it in set }
    }

    // ── requiredMediaPermissions ────────────────────────────────────────────────────────

    @Test
    fun `API 24-28 also asks for write access`() {
        val expected = arrayOf(
            Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
        )
        assertArrayEquals(expected, requiredMediaPermissions(Build.VERSION_CODES.N))
        assertArrayEquals(expected, requiredMediaPermissions(Build.VERSION_CODES.P))
    }

    @Test
    fun `API 29-32 asks only for read external storage`() {
        val expected = arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        assertArrayEquals(expected, requiredMediaPermissions(Build.VERSION_CODES.Q))
        assertArrayEquals(expected, requiredMediaPermissions(Build.VERSION_CODES.S_V2))
    }

    @Test
    fun `API 33 asks for read media video`() {
        assertArrayEquals(
            arrayOf(Manifest.permission.READ_MEDIA_VIDEO),
            requiredMediaPermissions(Build.VERSION_CODES.TIRAMISU),
        )
    }

    @Test
    fun `API 34+ opts into partial access by asking for both media permissions`() {
        val expected = arrayOf(
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        )
        assertArrayEquals(expected, requiredMediaPermissions(Build.VERSION_CODES.UPSIDE_DOWN_CAKE))
        assertArrayEquals(expected, requiredMediaPermissions(35))
        assertArrayEquals(expected, requiredMediaPermissions(37))
    }

    // ── hasUsableMediaAccess ────────────────────────────────────────────────────────────

    @Test
    fun `full access is usable on every supported API`() {
        assertTrue(
            hasUsableMediaAccess(
                Build.VERSION_CODES.N,
                granted(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE),
            )
        )
        assertTrue(
            hasUsableMediaAccess(
                Build.VERSION_CODES.Q,
                granted(Manifest.permission.READ_EXTERNAL_STORAGE),
            )
        )
        assertTrue(
            hasUsableMediaAccess(
                Build.VERSION_CODES.TIRAMISU,
                granted(Manifest.permission.READ_MEDIA_VIDEO),
            )
        )
        assertTrue(
            hasUsableMediaAccess(
                Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
                granted(
                    Manifest.permission.READ_MEDIA_VIDEO,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
                ),
            )
        )
    }

    @Test
    fun `Android 14 partial access counts as usable`() {
        assertTrue(
            hasUsableMediaAccess(
                Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
                granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED),
            )
        )
    }

    @Test
    fun `partial access marker is not usable below Android 14`() {
        assertFalse(
            hasUsableMediaAccess(
                Build.VERSION_CODES.TIRAMISU,
                granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED),
            )
        )
        assertFalse(
            hasUsableMediaAccess(
                Build.VERSION_CODES.Q,
                granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED),
            )
        )
    }

    @Test
    fun `a missing required permission is not usable`() {
        assertFalse(hasUsableMediaAccess(Build.VERSION_CODES.UPSIDE_DOWN_CAKE) { false })
        // Legacy write was needed for the app's MediaStore inserts; read alone is not enough.
        assertFalse(
            hasUsableMediaAccess(
                Build.VERSION_CODES.P,
                granted(Manifest.permission.READ_EXTERNAL_STORAGE),
            )
        )
        assertFalse(hasUsableMediaAccess(Build.VERSION_CODES.TIRAMISU) { false })
    }
}
