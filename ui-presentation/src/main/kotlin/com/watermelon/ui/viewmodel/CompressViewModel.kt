package com.watermelon.ui.viewmodel

import androidx.annotation.OptIn
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.media3.common.util.UnstableApi
import com.watermelon.mediatools.engine.CompressionPreset
import com.watermelon.mediatools.job.MediaJobManager

@OptIn(UnstableApi::class)
class CompressViewModel(
    private val jobManager: MediaJobManager,
) : ViewModel() {

    fun startCompress(
        inputUri: Uri,
        originalDisplayName: String,
        preset: CompressionPreset,
        durationMs: Long? = null,
    ): String = jobManager.compress(
        inputUri = inputUri.toString(),
        originalDisplayName = originalDisplayName,
        preset = preset,
        durationMs = durationMs,
    )

    fun startTargetSizeCompress(
        inputUri: Uri,
        originalDisplayName: String,
        targetSizeMb: Int,
        durationMs: Long? = null,
    ): String = jobManager.compressToTargetSize(
        inputUri = inputUri.toString(),
        originalDisplayName = originalDisplayName,
        targetSizeMb = targetSizeMb,
        durationMs = durationMs,
    )
}
