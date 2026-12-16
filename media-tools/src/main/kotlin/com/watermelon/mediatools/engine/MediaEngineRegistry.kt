package com.watermelon.mediatools.engine

/**
 * Immutable set of engines available to the application.
 *
 * Phase 1 constructs it once in the composition root: there is no runtime mutation, no global
 * service locator, and callers never build engine instances themselves. The production
 * registry contains only the Android adapter; the reserved [MediaEngineId.RUST_NATIVE]
 * identity has no production registration until Phase 2.
 *
 * @throws DuplicateMediaEngineIdException when two engines claim the same identity. Silently
 * keeping one would make routing non-deterministic.
 */
class MediaEngineRegistry(engines: List<MediaEngine>) {

    /** Registration order, which is also the deterministic tie-break order for AUTO selection. */
    val engines: List<MediaEngine> = engines.toList()

    private val enginesById: Map<MediaEngineId, MediaEngine>

    init {
        val byId = LinkedHashMap<MediaEngineId, MediaEngine>(engines.size)
        engines.forEach { engine ->
            if (byId.put(engine.id, engine) != null) {
                throw DuplicateMediaEngineIdException(engine.id)
            }
        }
        enginesById = byId
    }

    fun engine(id: MediaEngineId): MediaEngine? = enginesById[id]

    fun contains(id: MediaEngineId): Boolean = enginesById.containsKey(id)

    val isEmpty: Boolean get() = enginesById.isEmpty()
}

class DuplicateMediaEngineIdException(id: MediaEngineId) :
    IllegalArgumentException("Duplicate media engine identity: ${id.storageId}")
