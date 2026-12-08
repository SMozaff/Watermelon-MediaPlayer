package com.watermelon.mediatools.output

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Coverage for the two path-safety rules that stand between user input and the filesystem:
 * the Settings RELATIVE_PATH (typed by the user) and the staging file name (comes from
 * MediaStore). Both previously lived as private methods inside the Android-backed
 * [OutputFileStore] and had no unit tests because a JVM test cannot construct a Context.
 */
class OutputPathPolicyTest {

    private fun relative(raw: String): String? = OutputPathPolicy.sanitizeRelativePath(raw)

    private fun staging(name: String): String = OutputPathPolicy.stagingFileName(name)

    // ── sanitizeRelativePath ─────────────────────────────────────────────────────────────

    @Test
    fun `a normal settings path gains the trailing separator MediaStore expects`() {
        assertEquals("Music/Watermelon/", relative("Music/Watermelon"))
    }

    @Test
    fun `leading trailing and duplicate separators are collapsed`() {
        assertEquals("Movies/Watermelon/trimmed/", relative(" /Movies//Watermelon/trimmed/ "))
    }

    @Test
    fun `backslashes are treated as separators`() {
        assertEquals("Movies/Watermelon/", relative("Movies\\Watermelon"))
    }

    @Test
    fun `an empty or separator-only value is rejected`() {
        assertNull(relative(""))
        assertNull(relative("   "))
        assertNull(relative("///"))
    }

    @Test
    fun `traversal segments are rejected instead of normalised`() {
        assertNull(relative(".."))
        assertNull(relative("../Music"))
        assertNull(relative("Music/../Videos"))
        assertNull(relative("."))
        assertNull(relative("./Music"))
    }

    @Test
    fun `a NUL character is rejected`() {
        assertNull(relative("Music\u0000Videos"))
    }

    // ── stagingFileName ──────────────────────────────────────────────────────────────────

    @Test
    fun `staging names cannot carry a directory component`() {
        assertEquals("video.mp4", staging("DCIM/Camera/video.mp4"))
        assertEquals("video.mp4", staging("DCIM\\Camera\\video.mp4"))
    }

    @Test
    fun `staging names cannot traverse out of the per-job directory`() {
        assertEquals("_", staging(".."))
        assertEquals("a_b", staging("a..b"))
        assertEquals("evil", staging("../../etc/evil"))
    }

    @Test
    fun `blank or empty names fall back to a usable file name`() {
        assertEquals("output", staging(""))
        assertEquals("output", staging("   "))
    }

    @Test
    fun `a NUL character cannot reach the filesystem`() {
        assertEquals("video_.mp4", staging("video\u0000.mp4"))
    }
}
