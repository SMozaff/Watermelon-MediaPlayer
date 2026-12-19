package com.watermelon.mediatools.engine

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.math.min

@Serializable
data class EngineHealthKey(
    val engineId: String,
    val operation: String,
    val codecKey: String? = null,
)

@Serializable
data class EngineHealthRecord(
    val key: EngineHealthKey,
    val failureCount: Int = 0,
    val lastFailureEpochMs: Long = 0L,
    val lastSuccessEpochMs: Long = 0L,
    val lastFailureCategory: String? = null,
    val degradedUntilEpochMs: Long = 0L,
)

@Serializable
data class EngineHealthState(
    val schemaVersion: Int = 1,
    val nativeEngineVersion: String? = null,
    val records: List<EngineHealthRecord> = emptyList(),
)

interface EngineHealthStore {
    fun isDegraded(engineId: MediaEngineId, operation: MediaOperation, nowMs: Long = System.currentTimeMillis()): Boolean
    fun recordSuccess(engineId: MediaEngineId, operation: MediaOperation, codecKey: String? = null, nowMs: Long = System.currentTimeMillis())
    fun recordFailure(
        engineId: MediaEngineId,
        operation: MediaOperation,
        category: MediaFailureCategory,
        codecKey: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    )
    fun reset()
    fun snapshot(): EngineHealthState
}

open class InMemoryEngineHealthStore(
    private val recoveryWindowMs: Long = 10 * 60 * 1000L,
    private val maxFailures: Int = 3,
) : EngineHealthStore {
    protected val lock = Any()
    protected val records = linkedMapOf<EngineHealthKey, EngineHealthRecord>()

    override fun isDegraded(engineId: MediaEngineId, operation: MediaOperation, nowMs: Long): Boolean = synchronized(lock) {
        val key = EngineHealthKey(engineId.storageId, operation.name)
        val record = records[key] ?: return false
        if (record.degradedUntilEpochMs <= nowMs) return false
        true
    }

    override fun recordSuccess(engineId: MediaEngineId, operation: MediaOperation, codecKey: String?, nowMs: Long) {
        synchronized(lock) {
            val key = EngineHealthKey(engineId.storageId, operation.name, codecKey)
            val existing = records[key]
            records[key] = (existing ?: EngineHealthRecord(key)).copy(
                failureCount = 0,
                lastSuccessEpochMs = nowMs,
                degradedUntilEpochMs = 0L,
                lastFailureCategory = null,
            )
            trim()
        }
    }

    override fun recordFailure(
        engineId: MediaEngineId,
        operation: MediaOperation,
        category: MediaFailureCategory,
        codecKey: String?,
        nowMs: Long,
    ) {
        if (!category.isHealthRelevant()) return
        synchronized(lock) {
            val key = EngineHealthKey(engineId.storageId, operation.name, codecKey)
            val existing = records[key] ?: EngineHealthRecord(key)
            val failures = min(maxFailures, existing.failureCount + 1)
            val degradedUntil = if (failures >= maxFailures) nowMs + recoveryWindowMs else 0L
            records[key] = existing.copy(
                failureCount = failures,
                lastFailureEpochMs = nowMs,
                lastFailureCategory = category.name,
                degradedUntilEpochMs = degradedUntil,
            )
            trim()
        }
    }

    override fun reset() {
        synchronized(lock) { records.clear() }
    }

    override fun snapshot(): EngineHealthState = synchronized(lock) {
        EngineHealthState(records = records.values.toList())
    }

    protected fun trim() {
        while (records.size > 64) {
            val firstKey = records.entries.firstOrNull()?.key ?: return
            records.remove(firstKey)
        }
    }
}

class JsonEngineHealthStore(
    private val file: File,
    private val nativeEngineVersion: String? = null,
    private val recoveryWindowMs: Long = 10 * 60 * 1000L,
    private val maxFailures: Int = 3,
) : InMemoryEngineHealthStore(recoveryWindowMs, maxFailures) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    init {
        load()
    }

    private fun load() {
        synchronized(lock) {
            runCatching {
                if (!file.exists()) return
                val state = json.decodeFromString<EngineHealthState>(file.readText())
                if (state.nativeEngineVersion != nativeEngineVersion) {
                    // Invalidate when native engine/library version changes.
                    records.clear()
                    persistLocked()
                    return
                }
                records.clear()
                state.records.forEach { records[it.key] = it }
            }.onFailure {
                records.clear()
            }
        }
    }

    override fun recordSuccess(engineId: MediaEngineId, operation: MediaOperation, codecKey: String?, nowMs: Long) {
        super.recordSuccess(engineId, operation, codecKey, nowMs)
        persist()
    }

    override fun recordFailure(engineId: MediaEngineId, operation: MediaOperation, category: MediaFailureCategory, codecKey: String?, nowMs: Long) {
        super.recordFailure(engineId, operation, category, codecKey, nowMs)
        persist()
    }

    override fun reset() {
        super.reset()
        persist()
    }

    override fun snapshot(): EngineHealthState = synchronized(lock) {
        EngineHealthState(nativeEngineVersion = nativeEngineVersion, records = records.values.toList())
    }

    private fun persist() {
        synchronized(lock) { persistLocked() }
    }

    private fun persistLocked() {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(snapshot()))
            if (!tmp.renameTo(file)) {
                file.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }
}

fun MediaFailureCategory.isHealthRelevant(): Boolean = when (this) {
    MediaFailureCategory.CANCELLED,
    MediaFailureCategory.PERMISSION_DENIED,
    MediaFailureCategory.STORAGE_FULL,
    MediaFailureCategory.SOURCE_CORRUPT,
    MediaFailureCategory.INVALID_REQUEST,
    MediaFailureCategory.SOURCE_NOT_FOUND,
    MediaFailureCategory.SOURCE_UNREADABLE,
    -> false
    else -> true
}
