package com.watermelon.app

/**
 * Action contract for Picture-in-Picture mini controls (play/pause, next, previous, mute,
 * rewind, forward). Each button in the PiP window sends a [android.app.PendingIntent]
 * broadcast with one of the `ACTION_*` strings.
 *
 * There is deliberately no manifest `<receiver>` for this contract: [MainActivity]
 * registers `pipActionReceiver()` at runtime with `RECEIVER_NOT_EXPORTED`, and
 * `makePiPAction` broadcasts with `setPackage(packageName)`, so only this app's registered
 * receiver can see the actions. A manifest receiver with no intent-filter could never
 * receive those implicit broadcasts anyway — it was dead weight that only widened the
 * component surface. This object exists so the sender and receiver share one definition.
 *
 * Usage in MainActivity:
 * ```
 * private val pipReceiver = object : BroadcastReceiver() {
 *     override fun onReceive(context: Context, intent: Intent) {
 *         when (intent.action) {
 *             PiPReceiver.ACTION_PLAY_PAUSE -> { if (isPlaying) controller.pause() else controller.resume() }
 *             PiPReceiver.ACTION_PREV       -> { /* seek to previous video in queue */ }
 *             PiPReceiver.ACTION_NEXT       -> { /* seek to next video in queue */ }
 *             PiPReceiver.ACTION_MUTE       -> { /* toggle mute */ }
 *         }
 *     }
 * }
 * ```
 * Register in onStart, unregister in onStop.
 */
object PiPReceiver {
    const val ACTION_PLAY_PAUSE = "com.watermelon.pip.PLAY_PAUSE"
    const val ACTION_PREV       = "com.watermelon.pip.PREV"
    const val ACTION_NEXT       = "com.watermelon.pip.NEXT"
    const val ACTION_MUTE       = "com.watermelon.pip.MUTE"
    const val ACTION_REWIND     = "com.watermelon.pip.REWIND"
    const val ACTION_FORWARD    = "com.watermelon.pip.FORWARD"
}
