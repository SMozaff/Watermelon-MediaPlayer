package com.watermelon.storage.indexer

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.watermelon.storage.db.WatermelonDatabase
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Phase 2 — bulk MediaStore metadata extraction. Replaces per-file MediaMetadataRetriever
 * with a single MediaStore cursor query, which is orders of magnitude faster and makes
 * folder contents appear near-instantly after Phase 1 completes.
 *
 * MediaStore on API 29+ reliably provides: DURATION, WIDTH, HEIGHT, MIME_TYPE, SIZE.
 * For exotic codecs, a future Phase 3 can enrich specific rows with MediaMetadataRetriever.
 *
 * Two-query upsert preserves [firstSeenAt] and [lastPlayedAt] across re-extractions.
 *
 * [extract] is scoped to the given [uris] (the URIs Phase 1 just swept) via a `_ID IN (...)`
 * filter, batched to stay under SQLite's per-statement bound-parameter limit.
 */
class Phase2Extractor(
    private val context: Context,
    private val database: WatermelonDatabase,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    suspend fun extract(uris: List<String>) = withContext(dispatcher) {
        if (uris.isEmpty()) return@withContext

        val db = database.writableDatabase
        val now = System.currentTimeMillis()

        data class VolumeIds(val volumeUri: Uri, val ids: List<Long>)

        val volumeIds = uris
            .mapNotNull { raw ->
                runCatching {
                    val uri = Uri.parse(raw)
                    val id = ContentUris.parseId(uri)
                    val volumeName = uri.pathSegments.firstOrNull()
                    val volumeUri =
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !volumeName.isNullOrBlank()) {
                            if (volumeName == "external") {
                                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                            } else {
                                MediaStore.Video.Media.getContentUri(volumeName)
                            }
                        } else {
                            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                        }
                    volumeUri to id
                }.getOrNull()
            }
            .groupBy({ it.first }, { it.second })
            .map { (volumeUri, ids) -> VolumeIds(volumeUri, ids.distinct()) }

        if (volumeIds.isEmpty()) return@withContext

        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.MIME_TYPE,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.DATE_MODIFIED
        )

        // Batch the `_ID IN (...)` filter so a large library doesn't exceed SQLite's
        // per-statement bound-parameter limit (999 on older SQLite builds).
        volumeIds.forEach { (volumeUri, ids) ->
            ids.chunked(BATCH_SIZE).forEach { batch ->
                val selection =
                    "${MediaStore.Video.Media._ID} IN (${batch.joinToString(",") { "?" }})"
                val selectionArgs = batch.map { it.toString() }.toTypedArray()

                context.contentResolver.query(
                    volumeUri,
                    projection,
                    selection,
                    selectionArgs,
                    null
                )?.use { cursor ->
                    val idxId = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                    val idxName = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                    val idxSize = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                    val idxBucket =
                        cursor.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                    val idxDuration =
                        cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                    val idxWidth = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
                    val idxHeight = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)
                    val idxMime = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE)
                    val idxDateAdded =
                        cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
                    val idxDateModified =
                        cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_MODIFIED)

                    // One transaction per batch: without it each of the two statements per
                    // row auto-commits (~1800 transactions, each with its own fsync and
                    // potentially a WAL checkpoint) and an interrupted scan can leave the
                    // insert/update pair half-applied. A batch is small enough that holding
                    // the write lock for it is fine.
                    db.beginTransaction()
                    try {
                        while (cursor.moveToNext()) {
                            val id = cursor.getLong(idxId)
                            val uriString = ContentUris.withAppendedId(volumeUri, id).toString()
                            val displayName = cursor.getString(idxName) ?: ""
                            val size = cursor.getLong(idxSize)
                            val bucket = cursor.getString(idxBucket) ?: ""
                            val duration = cursor.getLong(idxDuration)
                            val width = cursor.getInt(idxWidth)
                            val height = cursor.getInt(idxHeight)
                            val mime = cursor.getString(idxMime) ?: ""
                            val dateAdded = cursor.getLong(idxDateAdded) * 1000L
                            val dateModified = cursor.getLong(idxDateModified) * 1000L

                            // 1. INSERT OR IGNORE — sets firstSeenAt only for new rows.
                            db.execSQL(
                                """
                                INSERT OR IGNORE INTO MediaItems
                                   (mediaId,fileSize,displayName,parentFolder,
                                    durationMs,width,height,mimeType,firstSeenAt,dateAdded,dateModified)
                                   VALUES (?,?,?,?,?,?,?,?,?,?,?)
                                """.trimIndent(),
                                arrayOf<Any?>(
                                    uriString,
                                    size,
                                    displayName,
                                    bucket,
                                    duration,
                                    width,
                                    height,
                                    mime,
                                    now,
                                    dateAdded,
                                    dateModified
                                )
                            )

                            // 2. UPDATE — refreshes metadata; never touches firstSeenAt or lastPlayedAt.
                            db.execSQL(
                                """
                                UPDATE MediaItems SET
                                   fileSize=?,displayName=?,parentFolder=?,
                                   durationMs=?,width=?,height=?,mimeType=?,dateAdded=?,dateModified=?
                                   WHERE mediaId=?
                                """.trimIndent(),
                                arrayOf<Any?>(
                                    size,
                                    displayName,
                                    bucket,
                                    duration,
                                    width,
                                    height,
                                    mime,
                                    dateAdded,
                                    dateModified,
                                    uriString
                                )
                            )
                        }
                        db.setTransactionSuccessful()
                    } finally {
                        db.endTransaction()
                    }
                }
            }
        }
    }

    private companion object {
        const val BATCH_SIZE = 900
    }
}
