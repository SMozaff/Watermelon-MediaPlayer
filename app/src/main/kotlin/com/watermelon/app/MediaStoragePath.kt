package com.watermelon.app

import android.content.ContentResolver
import android.net.Uri
import android.os.Build
import android.provider.MediaStore

/** Display the provider's actual relative directory and volume; never invent an absolute path. */
internal fun resolveMediaStoragePath(resolver: ContentResolver, rawUri: String): String {
    val uri = Uri.parse(rawUri)
    if (uri.scheme == "file") return uri.path.orEmpty().substringBeforeLast('/', "")
    if (uri.authority != MediaStore.AUTHORITY) return ""
    return runCatching {
        if (Build.VERSION.SDK_INT >= 29) {
            resolver.query(uri, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.VOLUME_NAME),
                null, null, null)?.use { c ->
                if (!c.moveToFirst()) "" else {
                    val path = c.getString(0).orEmpty().trim('/')
                    val volume = c.getString(1).orEmpty()
                    val root = if (volume == "external_primary") "/storage/emulated/0"
                        else if (volume.isNotBlank()) volume else ""
                    listOf(root, path).filter { it.isNotBlank() }.joinToString("/")
                }
            }.orEmpty()
        } else {
            @Suppress("DEPRECATION")
            resolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0).orEmpty().substringBeforeLast('/', "") else ""
            }.orEmpty()
        }
    }.getOrDefault("")
}
