package com.watermelon.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.watermelon.ui.R
import com.watermelon.ui.theme.WatermelonSpacing
import com.watermelon.ui.theme.WatermelonTypography

@Composable
internal fun EngineSection(
    state: SettingsState,
    onStateChange: (SettingsState) -> Unit,
    availabilitySummary: String,
    capabilityReport: String,
    onResetEngineHealth: () -> Unit,
    onRestoreEngineDefaults: () -> Unit,
) {
    val showReport = remember { mutableStateOf(false) }
    val showAdvanced = remember { mutableStateOf(false) }
    val showResetHealthConfirm = remember { mutableStateOf(false) }
    val showRestoreDefaultsConfirm = remember { mutableStateOf(false) }
    val globalMap = linkedMapOf(
        stringResource(R.string.settings_engine_option_auto_recommended) to "auto",
        stringResource(R.string.settings_engine_option_android) to "android",
        stringResource(R.string.settings_engine_option_rust) to "rust",
    )
    val overrideMap = linkedMapOf(
        stringResource(R.string.settings_engine_option_inherit) to "inherit",
        stringResource(R.string.settings_engine_option_auto) to "auto",
        stringResource(R.string.settings_engine_option_android) to "android",
        stringResource(R.string.settings_engine_option_rust) to "rust",
    )

    SettingsGroup(
        title = stringResource(R.string.settings_engine_title),
        summary = stringResource(R.string.settings_engine_summary),
    ) {
        DropdownNavRow(
            label = stringResource(R.string.settings_engine_default),
            value = globalMap.entries.firstOrNull { it.value == state.engineGlobalPreference }?.key
                ?: stringResource(R.string.settings_engine_option_auto_recommended),
            options = globalMap.keys.toList(),
            onSelect = { selected ->
                onStateChange(state.copy(engineGlobalPreference = globalMap[selected] ?: "auto"))
            },
        )

        ToggleRow(
            label = stringResource(R.string.settings_engine_auto_fallback),
            checked = state.engineAutoFallbackEnabled,
            onChange = { onStateChange(state.copy(engineAutoFallbackEnabled = it)) },
        )
        Text(
            text = stringResource(R.string.settings_engine_auto_fallback_summary),
            style = WatermelonTypography.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = WatermelonSpacing.sm),
        )

        NavRow(
            label = stringResource(R.string.settings_engine_advanced),
            value = if (showAdvanced.value) stringResource(R.string.settings_engine_hide) else stringResource(R.string.settings_engine_show),
            onClick = { showAdvanced.value = !showAdvanced.value },
        )

        if (showAdvanced.value) {
            DropdownNavRow(
                label = stringResource(R.string.settings_engine_mp3),
                value = overrideMap.entries.firstOrNull { it.value == state.engineMp3Override }?.key ?: stringResource(R.string.settings_engine_option_inherit),
                options = overrideMap.keys.toList(),
                onSelect = { selected ->
                    onStateChange(state.copy(engineMp3Override = overrideMap[selected] ?: "inherit"))
                },
            )
            DropdownNavRow(
                label = stringResource(R.string.settings_engine_trim),
                value = overrideMap.entries.firstOrNull { it.value == state.engineTrimOverride }?.key ?: stringResource(R.string.settings_engine_option_inherit),
                options = overrideMap.keys.toList(),
                onSelect = { selected ->
                    onStateChange(state.copy(engineTrimOverride = overrideMap[selected] ?: "inherit"))
                },
            )
            DropdownNavRow(
                label = stringResource(R.string.settings_engine_compress),
                value = overrideMap.entries.firstOrNull { it.value == state.engineCompressOverride }?.key ?: stringResource(R.string.settings_engine_option_inherit),
                options = overrideMap.keys.toList(),
                onSelect = { selected ->
                    onStateChange(state.copy(engineCompressOverride = overrideMap[selected] ?: "inherit"))
                },
            )

            if (availabilitySummary.isNotBlank()) {
                Text(
                    text = availabilitySummary,
                    style = WatermelonTypography.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = WatermelonSpacing.xs),
                )
            }

            NavRow(
                label = stringResource(R.string.settings_engine_report),
                value = if (showReport.value) stringResource(R.string.settings_engine_hide) else stringResource(R.string.settings_engine_show),
                onClick = { showReport.value = !showReport.value },
            )
            if (showReport.value && capabilityReport.isNotBlank()) {
                Text(
                    text = capabilityReport,
                    style = WatermelonTypography.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = WatermelonSpacing.sm),
                )
            }

            NavRow(
                label = stringResource(R.string.settings_engine_reset_health),
                value = stringResource(R.string.tv_settings_manage),
                onClick = { showResetHealthConfirm.value = true },
            )
            NavRow(
                label = stringResource(R.string.settings_engine_restore_defaults),
                value = stringResource(R.string.tv_settings_manage),
                onClick = { showRestoreDefaultsConfirm.value = true },
            )
        }

        Text(
            text = stringResource(R.string.settings_engine_rust_disabled),
            style = WatermelonTypography.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = WatermelonSpacing.sm),
        )

        Text(
            text = stringResource(R.string.settings_playback_backend_summary),
            style = WatermelonTypography.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = WatermelonSpacing.md, bottom = WatermelonSpacing.sm),
        )
        val playbackMap = linkedMapOf(
            stringResource(R.string.settings_playback_backend_auto_recommended) to "auto",
            stringResource(R.string.settings_playback_backend_media3) to "media3",
            stringResource(R.string.settings_playback_backend_rust) to "rust_native",
        )
        DropdownNavRow(
            label = stringResource(R.string.settings_playback_backend_title),
            value = playbackMap.entries.firstOrNull { it.value == state.playbackBackendPreference }?.key
                ?: stringResource(R.string.settings_playback_backend_auto_recommended),
            options = playbackMap.keys.toList(),
            onSelect = { selected ->
                onStateChange(state.copy(playbackBackendPreference = playbackMap[selected] ?: "auto"))
            },
        )
        ToggleRow(
            label = stringResource(R.string.settings_playback_rust_experimental),
            checked = state.experimentalRustPlaybackEnabled,
            onChange = { onStateChange(state.copy(experimentalRustPlaybackEnabled = it)) },
        )
        Text(
            text = stringResource(R.string.settings_playback_rust_experimental_summary),
            style = WatermelonTypography.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = WatermelonSpacing.sm),
        )
    }

    if (showResetHealthConfirm.value) {
        AlertDialog(
            onDismissRequest = { showResetHealthConfirm.value = false },
            title = { Text(stringResource(R.string.settings_engine_reset_health)) },
            text = { Text(stringResource(R.string.settings_engine_reset_health_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    showResetHealthConfirm.value = false
                    onResetEngineHealth()
                }) { Text(stringResource(R.string.settings_engine_reset_health)) }
            },
            dismissButton = {
                TextButton(onClick = { showResetHealthConfirm.value = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }

    if (showRestoreDefaultsConfirm.value) {
        AlertDialog(
            onDismissRequest = { showRestoreDefaultsConfirm.value = false },
            title = { Text(stringResource(R.string.settings_engine_restore_defaults)) },
            text = { Text(stringResource(R.string.settings_engine_restore_defaults_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    showRestoreDefaultsConfirm.value = false
                    onRestoreEngineDefaults()
                }) { Text(stringResource(R.string.settings_engine_restore_defaults)) }
            },
            dismissButton = {
                TextButton(onClick = { showRestoreDefaultsConfirm.value = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}
