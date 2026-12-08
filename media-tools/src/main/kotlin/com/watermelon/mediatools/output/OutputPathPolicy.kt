package com.watermelon.mediatools.output

/**
 * Pure path-safety rules used by [OutputFileStore].
 *
 * Split out of the Android-backed store so the rules that keep user-supplied display names
 * and Settings values from escaping their intended directories can be tested on a plain JVM
 * (see `OutputPathPolicyTest`); the store itself needs a Context and a real ContentResolver.
 */
internal object OutputPathPolicy {

    /**
     * Reduces a display name to a single safe path segment. Separators and traversal
     * segments are stripped/replaced rather than trusted, so `File(jobDir, name)` can never
     * point outside the per-job staging directory.
     */
    fun stagingFileName(displayName: String): String =
        displayName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace("..", "_")
            // A NUL cannot appear in a real file name; replacing it keeps a malformed
            // MediaStore value from turning into an unopenable staging path.
            .replace('\u0000', '_')
            .ifBlank { "output" }

    /**
     * Normalises a user-supplied MediaStore RELATIVE_PATH to the "Dir/Sub/" shape MediaStore
     * expects, or returns null when it cannot be used. Rejects empty values, NUL characters,
     * and "."/".." segments; strips leading/trailing separators and collapses duplicates.
     * Returning null (rather than throwing) keeps an invalid Settings value a failed job
     * instead of a process crash.
     */
    fun sanitizeRelativePath(raw: String): String? {
        val segments = raw.trim()
            .split('/', '\\')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (segments.isEmpty()) return null
        if (segments.any { it == "." || it == ".." || it.any { c -> c == '\u0000' } }) return null
        return segments.joinToString("/") + "/"
    }
}
