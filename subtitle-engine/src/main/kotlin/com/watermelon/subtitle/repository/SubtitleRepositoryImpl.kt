package com.watermelon.subtitle.repository

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.ParcelFileDescriptor
import com.watermelon.common.model.MediaItem
import com.watermelon.common.model.ParsedSubtitle
import com.watermelon.common.model.SubtitleTrack
import com.watermelon.common.model.VideoQuery
import com.watermelon.common.repository.DownloadedSubtitle
import com.watermelon.common.repository.OnlineSubtitleSearchResult
import com.watermelon.common.repository.SubtitleRepository
import com.watermelon.common.subtitle.SrtParserPort
import com.watermelon.common.subtitle.SubtitleHasherPort
import com.watermelon.common.util.FileLogger
import com.watermelon.subtitle.cache.SubtitleCacheStore
import com.watermelon.subtitle.provider.AuthenticationRequiredException
import com.watermelon.subtitle.provider.PermissionDeniedException
import com.watermelon.subtitle.provider.ProviderException
import com.watermelon.subtitle.provider.ProviderResponseException
import com.watermelon.subtitle.provider.ProviderUnavailableException
import com.watermelon.subtitle.provider.QuotaExceededException
import com.watermelon.subtitle.provider.SubtitleProviderQuery
import com.watermelon.subtitle.provider.registry.SubtitleProviderRegistry
import com.watermelon.subtitle.source.LocalSidecarSourceImpl
import com.watermelon.subtitle.source.SidecarSource
import com.watermelon.subtitle.text.SubtitleTextDecoder
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.android.Android
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

class SubtitleRepositoryImpl internal constructor(
    private val providerRegistry: SubtitleProviderRegistry,
    private val sidecarSource: SidecarSource,
    private val downloadClient: HttpClient,
    private val cacheStore: SubtitleCacheStore,
    private val parser: SrtParserPort,
    private val hasher: SubtitleHasherPort,
    private val isNetworkAvailable: () -> Boolean,
    private val hashFor: (MediaItem) -> String,
) : SubtitleRepository {

    constructor(
        context: Context,
        providerRegistry: SubtitleProviderRegistry,
        parser: SrtParserPort,
        hasher: SubtitleHasherPort,
    ) : this(
        providerRegistry = providerRegistry,
        sidecarSource = LocalSidecarSourceImpl(context, parser),
        downloadClient = HttpClient(Android),
        cacheStore = SubtitleCacheStore(
            File(context.cacheDir, "subtitles").apply { mkdirs() }
        ),
        parser = parser,
        hasher = hasher,
        isNetworkAvailable = { defaultNetworkAvailable(context) },
        hashFor = { mediaItem -> defaultHashFor(context, mediaItem, hasher) },
    )

    override suspend fun findSubtitles(
        mediaItem: MediaItem,
        preferredLanguages: List<String>
    ): List<SubtitleTrack> = withContext(Dispatchers.IO) {
        return@withContext cachedTracks(mediaItem, preferredLanguages)
    }

    private fun cachedTracks(mediaItem: MediaItem, preferredLanguages: List<String>): List<SubtitleTrack> {
        // Cache-only: previously downloaded subtitles. Sidecar discovery lives in
        // parsedFor() which returns the render-ready ParsedSubtitle directly.
        return cacheStore.list(mediaItem, preferredLanguages)
    }

    override suspend fun searchOnlineSubtitles(
        mediaItem: MediaItem,
        preferredLanguages: List<String>
    ): OnlineSubtitleSearchResult = withContext(Dispatchers.IO) {
        val configuredProviders = providerRegistry.configuredProviders()
        if (configuredProviders.isEmpty()) {
            return@withContext OnlineSubtitleSearchResult.ProviderNotConfigured
        }

        if (!isNetworkAvailable()) {
            return@withContext OnlineSubtitleSearchResult.Offline
        }

        val hash = runCatching { hashFor(mediaItem) }.getOrNull()
            ?: return@withContext OnlineSubtitleSearchResult.Failure("Failed to compute media hash")

        val query = SubtitleProviderQuery(
            movieHash = hash,
            fileSize = mediaItem.fileSize,
            displayName = mediaItem.displayName,
            preferredLanguages = preferredLanguages
        )

        try {
            val tracks = providerRegistry.search(query)
            if (tracks.isEmpty()) {
                return@withContext OnlineSubtitleSearchResult.NoResults
            }
            return@withContext OnlineSubtitleSearchResult.Success(tracks)
        } catch (e: AuthenticationRequiredException) {
            return@withContext OnlineSubtitleSearchResult.AuthenticationRequired
        } catch (e: PermissionDeniedException) {
            return@withContext OnlineSubtitleSearchResult.PermissionDenied
        } catch (e: QuotaExceededException) {
            return@withContext OnlineSubtitleSearchResult.QuotaExceeded
        } catch (e: ProviderUnavailableException) {
            return@withContext OnlineSubtitleSearchResult.Failure(e.message ?: "Provider unavailable")
        } catch (e: ProviderResponseException) {
            return@withContext OnlineSubtitleSearchResult.Failure(e.message ?: "Provider response error")
        } catch (e: ProviderException) {
            return@withContext OnlineSubtitleSearchResult.Failure(e.message ?: "Provider error")
        } catch (e: Exception) {
            return@withContext OnlineSubtitleSearchResult.Failure(e.message ?: "Unknown error")
        }
    }

    override suspend fun downloadSubtitle(
        mediaItem: MediaItem,
        track: SubtitleTrack
    ): DownloadedSubtitle = withContext(Dispatchers.IO) {
        // Resolve the download URL through the provider registry
        val downloadLink = providerRegistry.resolveDownload(track)

        // Validate the resolved URL
        require(isAllowedDownloadUrl(downloadLink.url)) {
            "Refusing to download subtitle from untrusted URL: ${downloadLink.url}"
        }

        val response = downloadClient.get(downloadLink.url)
        if (!response.status.isSuccess()) {
            throw RuntimeException("Subtitle download failed: HTTP ${response.status.value}")
        }

        val contentLength = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
        checkContentLength(contentLength)

        val bytes: ByteArray = response.body()
        if (bytes.size > MAX_SUBTITLE_SIZE_BYTES) {
            throw RuntimeException("Subtitle file too large: ${bytes.size} bytes (max: $MAX_SUBTITLE_SIZE_BYTES)")
        }

        // Validate the final redirected URL (member access — no extension import needed)
        val finalUrl = response.call.request.url.toString()
        require(isAllowedDownloadUrl(finalUrl)) {
            "Final redirect URL not allowed: $finalUrl"
        }

        // Validate BEFORE committing to cache: a download with no valid cues must
        // never be finalized, or the next reopen would keep surfacing it. Decoding goes
        // through the shared decoder so a legacy Windows-1256 file isn't rejected as empty.
        val content = SubtitleTextDecoder.decode(bytes)
        val parsed = parser.parse(content, track.language)
        require(parsed.cues.isNotEmpty()) {
            "Downloaded SRT contains no valid cues"
        }

        val cachedFile = cacheStore.write(
            mediaItem = mediaItem,
            track = track,
            providerId = track.providerId ?: "opensubtitles.com",
            bytes = bytes
        )

        DownloadedSubtitle(
            localPath = cachedFile.absolutePath,
            subtitle = parsed
        )
    }

    internal fun checkContentLength(contentLength: Long?) {
        if (contentLength != null && contentLength > MAX_SUBTITLE_SIZE_BYTES) {
            throw RuntimeException("Subtitle file too large: $contentLength bytes (max: $MAX_SUBTITLE_SIZE_BYTES)")
        }
    }

    private fun isAllowedDownloadUrl(url: String): Boolean {
        val parsed = runCatching { java.net.URI(url) }.getOrNull()
        val host = parsed?.host?.lowercase()
        return parsed?.scheme?.equals("https", ignoreCase = true) == true &&
            (host == "opensubtitles.com" || host?.endsWith(".opensubtitles.com") == true)
    }

    // ── S1 extension: parsed render-ready subtitle (offline only) ───────────────

    suspend fun parsedFor(mediaItem: MediaItem, preferredLanguages: List<String>): ParsedSubtitle? =
        withContext(Dispatchers.IO) {
            // Step 0: local sidecar (no network)
            val query = VideoQuery(
                displayName = mediaItem.displayName,
                parentFolder = mediaItem.parentFolder,
                sizeBytes = mediaItem.fileSize,
                durationMs = mediaItem.durationMs,
                languages = preferredLanguages
            )
            val sidecar = sidecarSource.findAndParse(query)
            if (sidecar != null) {
                return@withContext sidecar
            }

            // Step 1: cached download
            val cachedFile = cacheStore.first(mediaItem, preferredLanguages)
            if (cachedFile != null) {
                return@withContext parseCachedFile(cachedFile)
            }

            null
        }

    private fun parseCachedFile(file: File): ParsedSubtitle? {
        // Cache entries are written by this app under the same limit, but the directory is
        // ordinary app storage -- a corrupt or foreign oversized file must not be read whole.
        if (file.length() > MAX_SUBTITLE_SIZE_BYTES) {
            FileLogger.e("Subtitle", "cached subtitle too large (${file.length()} bytes): ${file.name}")
            return null
        }
        val content = runCatching { SubtitleTextDecoder.decode(file.readBytes()) }.getOrNull()
            ?: return null
        // Hierarchical layout is <mediaSha>/<language>/<provider>/<remoteId>.srt,
        // so the language is the grandparent directory name. Fall back to the old
        // flat-layout heuristic for any legacy file still on disk.
        val lang = file.parentFile?.parentFile
            ?.takeIf { it.name.isNotEmpty() }
            ?.name
            ?: file.nameWithoutExtension.substringAfterLast('.', "").ifEmpty { null }
        return when (file.extension.lowercase()) {
            "srt" -> runCatching { parser.parse(content, lang) }.getOrNull()
            else -> null
        }
    }

    companion object {
        private const val HASH_CHUNK_SIZE = 64 * 1024

        @Suppress("MissingPermission")
        internal fun defaultNetworkAvailable(context: Context): Boolean {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val capabilities = cm?.getNetworkCapabilities(cm.activeNetwork)
            return capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        }

        internal fun defaultHashFor(
            context: Context,
            mediaItem: MediaItem,
            hasher: SubtitleHasherPort,
        ): String {
            val uri = android.net.Uri.parse(mediaItem.uri)
            val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            requireNotNull(pfd) { "Unable to open file descriptor for ${mediaItem.uri}" }
            // AutoCloseInputStream owns the descriptor, so availability/null handling stays
            // identical to the previous hashing path: a null or unopenable descriptor throws
            // and the caller's runCatching maps that to a hash failure.
            return ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
                val channel = input.channel
                val head = ByteArray(HASH_CHUNK_SIZE)
                readChunk(channel, 0L, head)
                val tail = ByteArray(HASH_CHUNK_SIZE)
                readChunk(channel, (mediaItem.fileSize - HASH_CHUNK_SIZE).coerceAtLeast(0L), tail)
                hasher.hash(mediaItem.fileSize, head, tail)
            }
        }

        /** Fills [target] from [position]; short reads leave the remaining bytes zeroed. */
        private fun readChunk(channel: FileChannel, position: Long, target: ByteArray) {
            val buffer = ByteBuffer.wrap(target)
            channel.position(position)
            while (buffer.hasRemaining() && channel.read(buffer) >= 0) { /* drain up to 64 KiB */ }
        }
    }
}

const val MAX_SUBTITLE_SIZE_BYTES = 5 * 1024 * 1024 // 5 MiB
