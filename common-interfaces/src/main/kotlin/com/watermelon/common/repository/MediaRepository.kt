package com.watermelon.common.repository

import com.watermelon.common.model.MediaItem
import com.watermelon.common.model.IndexingState
import kotlinx.coroutines.flow.Flow

interface MediaRepository {
    /** Full list of all indexed media, emitted on every change. */
    fun observeAllMedia(): Flow<List<MediaItem>>

    /** Single media item by its content URI. Returns null if not indexed. */
    suspend fun getByUri(uri: String): MediaItem?

    /**
     * Current index lifecycle. Consumers should combine this with their collection flow rather
     * than treating an empty collection as proof that indexing is still in progress.
     */
    fun observeIndexingState(): Flow<IndexingState>

    /** Trigger a re-index. Phase-1 immediate; Phase-2 background. */
    suspend fun refreshIndex()

    /** Reconcile explicitly confirmed deletions. The platform operation must already have succeeded. */
    suspend fun removeDeletedMedia(uris: Collection<String>) { refreshIndex() }

    /**
     * Record that playback started for [uri]. Sets [MediaItem.lastPlayedAt] to now,
     * clearing the ⭐ new-file badge. Also updates the in-memory flow immediately so the
     * UI reflects the change without waiting for the next full reloadCache.
     */
    suspend fun markAsPlayed(uri: String)
}
