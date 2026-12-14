package com.watermelon.app

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.watermelon.diagnostics.DiagnosticMonitor
import java.io.File
import java.io.FileNotFoundException

/** Read-only, same-signature bridge. Runs in recovery process, never starts the player. */
class DiagnosticReportProvider : ContentProvider() {
    override fun onCreate() = true
    private fun allowed(uri: Uri): Boolean =
        uri.authority == "com.watermelon.mediaplayer.diagnostic-reports" &&
            uri.path in listOf("/report", "/report-sensitive") && uri.query == null

    override fun getType(uri: Uri): String? = if (allowed(uri)) "application/zip" else null
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val ctx = context ?: throw FileNotFoundException()
        val caller = callingPackage
        if (caller != "com.watermelon.diagnostics.companion" ||
            ctx.packageManager.checkSignatures(ctx.packageName, caller) != PackageManager.SIGNATURE_MATCH) {
            throw SecurityException("Only the signed Watermelon Diagnostics companion may read reports")
        }
        if (!allowed(uri) || mode != "r") throw FileNotFoundException()
        val app = ctx.applicationContext as Application
        val version = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) ${BuildConfig.BUILD_TYPE} ${BuildConfig.DIAGNOSTICS_REVISION}"
        val tmp = File.createTempFile("diagnostics-bridge-", ".zip", ctx.cacheDir)
        try {
            tmp.outputStream().use { DiagnosticMonitor(app, version, recoveryOnly = true).export(it, uri.path == "/report-sensitive") }
            return ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY)
        } catch (_: Exception) {
            throw FileNotFoundException("Diagnostic export unavailable")
        } finally {
            // Linux keeps the opened descriptor readable after unlink.
            tmp.delete()
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
}
