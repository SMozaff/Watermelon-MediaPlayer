package com.watermelon.ui.components

import kotlin.math.roundToLong

/** Relative dial movement in physical tick units, independent of total video duration. */
internal fun relativeTunerTarget(startMs: Long, deltaPx: Float, tickPx: Float, stepMs: Long, durationMs: Long): Long {
    if (durationMs <= 0L) return 0L
    if (!deltaPx.isFinite() || !tickPx.isFinite() || tickPx <= 0f || stepMs <= 0L)
        return startMs.coerceIn(0L, durationMs)
    return (startMs.toDouble() + deltaPx.toDouble() / tickPx * stepMs)
        .coerceIn(0.0, durationMs.toDouble()).roundToLong()
}
