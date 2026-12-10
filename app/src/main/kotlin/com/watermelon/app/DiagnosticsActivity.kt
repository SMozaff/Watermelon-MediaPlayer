package com.watermelon.app

import android.content.Intent
import android.content.ClipData
import androidx.core.content.FileProvider
import java.io.File
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.watermelon.diagnostics.DiagnosticDashboard
import com.watermelon.diagnostics.DiagnosticMonitor
import com.watermelon.ui.theme.WatermelonTheme
import com.watermelon.ui.screens.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun ComponentActivity.openDiagnostics() {
    startActivity(Intent(this, DiagnosticsActivity::class.java))
}

/** Separate surface: no media permission, navigation graph, database or player required. */
class DiagnosticsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val monitor = (application as WatermelonApplication).diagnostics
        val prefs = getSharedPreferences("watermelon_prefs", MODE_PRIVATE)
        val theme = readThemeMode(prefs)
        setContent {
            val dark = when (theme) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
            }
            WatermelonTheme(dark, prefs.getBoolean("forced_rtl", false)) {
                DiagnosticScreen(monitor)
            }
        }
    }

    @Composable
    private fun DiagnosticScreen(monitor: DiagnosticMonitor) {
        var dashboard by remember { mutableStateOf<DiagnosticDashboard?>(null) }
        var sensitive by remember { mutableStateOf(false) }
        var exportSensitive by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        var confirmClear by remember { mutableStateOf(false) }
        var busy by remember { mutableStateOf(false) }
        var result by remember { mutableIntStateOf(0) }
        val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            if (uri != null) {
                val includeSensitive = exportSensitive
                busy = true
                lifecycleScope.launch {
                    result = try {
                        withContext(Dispatchers.IO) {
                            val prepared = prepareReport(monitor, includeSensitive)
                            try {
                                val stream = contentResolver.openOutputStream(uri, "w") ?: error("No output stream")
                                stream.use { out -> prepared.inputStream().use { it.copyTo(out) } }
                            } finally { prepared.delete() }
                        }
                        R.string.diagnostics_export_ok
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        R.string.diagnostics_export_failed
                    } finally { busy = false }
                }
            }
        }
        LaunchedEffect(monitor) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    dashboard = withContext(Dispatchers.IO) { monitor.dashboard() }
                    delay(3_000)
                }
            }
        }
        val data = dashboard
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text(stringResource(R.string.diagnostics_title), style = MaterialTheme.typography.headlineMedium)
                Text(stringResource(R.string.diagnostics_intro), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { finish() }) { Text(stringResource(R.string.diagnostics_back)) }
            }
            if (data != null) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = sensitive, onCheckedChange = { sensitive = it })
                        Text(stringResource(R.string.diagnostics_sensitive))
                    }
                    Button(enabled = !busy, onClick = {
                        exportSensitive = sensitive
                        try { export.launch("watermelon-diagnostics-${System.currentTimeMillis()}.zip") }
                        catch (_: Exception) { result = R.string.diagnostics_export_failed }
                    }) { Text(stringResource(R.string.diagnostics_export)) }
                    Button(enabled = !busy, onClick = {
                        busy = true
                        lifecycleScope.launch {
                            result = try {
                                val file = withContext(Dispatchers.IO) { prepareReport(monitor, sensitive) }
                                val uri = FileProvider.getUriForFile(this@DiagnosticsActivity,
                                    "$packageName.diagnostics.files", file)
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "application/zip"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    clipData = ClipData.newRawUri(getString(R.string.diagnostics_title), uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                startActivity(Intent.createChooser(send, getString(R.string.diagnostics_share)))
                                0
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                R.string.diagnostics_export_failed
                            } finally { busy = false }
                        }
                    }) { Text(stringResource(R.string.diagnostics_share)) }
                    TextButton(enabled = !busy, onClick = { confirmClear = true }) {
                        Text(stringResource(R.string.diagnostics_clear))
                    }
                    if (result != 0) Text(stringResource(result))
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = data.enabled, onCheckedChange = {
                            monitor.setEnabled(it)
                            dashboard = data.copy(enabled = it)
                        })
                        Text(stringResource(R.string.diagnostics_enabled))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = data.detailedCrashes, onCheckedChange = {
                            monitor.setDetailedCrashes(it)
                            dashboard = data.copy(detailedCrashes = it)
                        })
                        Text(stringResource(R.string.diagnostics_detailed))
                    }
                }
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(stringResource(R.string.diagnostics_health), style = MaterialTheme.typography.titleLarge)
                            val h = data.health
                            if (h == null) Text(stringResource(R.string.diagnostics_waiting))
                            else {
                                Text(stringResource(R.string.diagnostics_heap, mib(h.javaUsedBytes), mib(h.javaMaxBytes)))
                                Text(stringResource(R.string.diagnostics_native, mib(h.nativeBytes), h.pssKiB / 1024))
                                h.cpuPercentOneCore?.let { Text(stringResource(R.string.diagnostics_cpu, it)) }
                                Text(stringResource(R.string.diagnostics_storage, mib(h.freeStorageBytes)))
                                Text(stringResource(R.string.diagnostics_delay, h.mainDelayMs))
                                Text(stringResource(if (h.lowMemory) R.string.diagnostics_memory_low else R.string.diagnostics_memory_normal))
                            }
                            Text(stringResource(R.string.diagnostics_counts, data.crashCount, data.sessionCount, data.storageBytes / 1024))
                        }
                    }
                }
                item {
                    Text(stringResource(R.string.diagnostics_exits), style = MaterialTheme.typography.titleLarge)
                    if (data.exits.isEmpty()) Text(stringResource(R.string.diagnostics_no_exits))
                    else SelectionContainer { Text(data.exits.joinToString("\n"), style = MaterialTheme.typography.bodySmall) }
                }
                item {
                    Text(stringResource(R.string.diagnostics_last_crash), style = MaterialTheme.typography.titleLarge)
                    val crash = data.lastCrash
                    if (crash == null) Text(stringResource(R.string.diagnostics_no_crash))
                    else SelectionContainer { Text(crash, style = MaterialTheme.typography.bodySmall) }
                }
                item {
                    Text(stringResource(R.string.diagnostics_events), style = MaterialTheme.typography.titleLarge)
                    SelectionContainer { Text(data.events.joinToString("\n"), style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        if (confirmClear) {
            AlertDialog(onDismissRequest = { confirmClear = false },
                title = { Text(stringResource(R.string.diagnostics_clear)) },
                text = { Text(stringResource(R.string.diagnostics_clear_confirm)) },
                confirmButton = {
                    TextButton(onClick = {
                        confirmClear = false
                        lifecycleScope.launch {
                            dashboard = withContext(Dispatchers.IO) {
                                monitor.clearHistory()
                                File(cacheDir, "diagnostic-exports").listFiles().orEmpty().forEach { it.delete() }
                                monitor.dashboard()
                            }
                        }
                    }) { Text(stringResource(R.string.diagnostics_clear)) }
                },
                dismissButton = { TextButton(onClick = { confirmClear = false }) {
                    Text(stringResource(android.R.string.cancel))
                } }
            )
        }
    }
    private fun prepareReport(monitor: DiagnosticMonitor, sensitive: Boolean): File {
        val dir = File(cacheDir, "diagnostic-exports").apply { mkdirs() }
        val file = File.createTempFile("watermelon-diagnostics-", ".zip", dir)
        try {
            file.outputStream().use { monitor.export(it, sensitive) }
        } catch (error: Throwable) {
            file.delete()
            throw error
        }
        // Keep only a few recent share exports; SAF exports delete their temp copy.
        dir.listFiles().orEmpty().filter { it.isFile && it != file }
            .sortedByDescending { it.lastModified() }.drop(2).forEach { it.delete() }
        return file
    }
    private fun mib(bytes: Long): Long = bytes / (1024 * 1024)
}
