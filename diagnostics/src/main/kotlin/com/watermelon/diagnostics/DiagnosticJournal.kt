package com.watermelon.diagnostics

internal data class DiagnosticEvent(
    val time: Long, val level: String, val component: String, val code: String,
    val value: Long? = null, val errorType: String? = null
) {
    fun line() = listOfNotNull(time.toString(), level, component, code,
        value?.let { "value=$it" }, errorType?.let { "error=$it" }).joinToString(" ")
}
internal class DiagnosticJournal(private val limit: Int = 400) {
    init { require(limit > 0) }
    private val events = java.util.ArrayDeque<DiagnosticEvent>()
    @Synchronized fun add(event: DiagnosticEvent) {
        if (events.size == limit) events.removeFirst()
        events.addLast(event)
    }
    @Synchronized fun snapshot() = events.toList()
    @Synchronized fun clear() = events.clear()
}

/** Discard arbitrary message bodies, URLs, media identifiers and exception messages. */
internal object DiagnosticLogPolicy {
    private val structured = Regex("@diag:([A-Za-z][A-Za-z0-9_.-]{0,63})(?: (-?[0-9]{1,19}))?")
    private val identifier = Regex("[A-Za-z][A-Za-z0-9_.-]{0,100}")
    private val components = setOf("App", "Service", "Connection", "Playback", "Indexer",
        "MediaRepository", "MediaRepo", "FolderRepository", "FolderRepo", "MediaJobManager",
        "MediaJob", "MediaJobService", "Subtitle", "SubtitleSync", "Rust", "PiP", "Permissions",
        "Diagnostics", "Database", "Navigation", "Log")
    private val prefixes = listOf(
        "onCreate" to "create", "onDestroy" to "destroy", "onTaskRemoved" to "task_removed",
        "connecting to playback service" to "connect_start", "controller connected" to "connected",
        "controller connect failed" to "connect_failed", "releasing controller" to "release_start",
        "MediaSession ready" to "session_ready", "playbackController ready" to "controller_ready",
        "onPlaybackStateChanged" to "playback_state", "pause()" to "pause", "resume()" to "resume",
        "job registered" to "job_registered", "coroutine job registered" to "job_registered",
        "job completed" to "job_completed", "job failed" to "job_failed",
        "coroutine job failed" to "job_failed", "coroutine job cancelled" to "job_cancelled",
        "job cancelled" to "job_cancelled", "refresh failed" to "index_failed",
        "initial library index failed" to "index_failed"
    )
    fun fromLog(time: Long, level: String, tag: String, message: String, error: Throwable?): DiagnosticEvent {
        val match = structured.matchEntire(message)
        return DiagnosticEvent(time, if (level in setOf("INFO","WARN","ERROR")) level else "INFO",
            if (tag in components) tag else "Other",
            match?.groupValues?.get(1) ?: prefixes.firstOrNull { message.startsWith(it.first) }?.second ?: "log_event",
            match?.groupValues?.get(2)?.toLongOrNull(), error?.javaClass?.name?.takeIf { identifier.matches(it) })
    }
}
internal fun safeStack(error: Throwable): String = buildString {
    val visited = java.util.IdentityHashMap<Throwable, Boolean>()
    var current: Throwable? = error
    repeat(8) {
        val item = current ?: return@buildString
        if (visited.put(item, true) != null) return@buildString
        appendLine(item.javaClass.name)
        item.stackTrace.take(100).forEach {
            appendLine("  at ${it.className}.${it.methodName}:${it.lineNumber}")
        }
        item.suppressed.take(4).forEach { appendLine("  suppressed: ${it.javaClass.name}") }
        current = item.cause
    }
}.take(48_000)
