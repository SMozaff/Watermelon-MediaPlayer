package com.watermelon.mediatools.benchmark

/**
 * Compile-time Phase 0 benchmark execution switch.
 *
 * The checked source is deliberately disabled so normal connectedAndroidTest remains a
 * deterministic functional smoke suite. The dedicated evidence workflow rewrites this file
 * in its ephemeral checkout before compiling the androidTest APK, pinning the exact commit
 * and repetition count into the executed test code.
 */
internal object Phase0BenchmarkExecutionConfig {
    const val enabled: Boolean = false
    const val repetitions: Int = 3
    const val commit: String = ""
}
