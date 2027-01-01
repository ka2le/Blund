package dev.kalle.bedtime

/** Leave enough time for Android's filename marquee; explicit changes are still immediate. */
internal class NotificationTitleCadence {
    private var previousKey: List<Any?>? = null
    private var updatedAt = 0L
    private var previousListenedMs = 0L

    fun shouldUpdate(state: PlaybackState, nowMs: Long): Boolean {
        val key = listOf(state.showId, state.trackUri, state.sourceTitle, state.timerSettings, state.completedFiles,
            state.timeAdjustmentMs, state.playing, state.pausedForSleep, AppLanguage.swedish)
        val reset = state.listenedMs < previousListenedMs
        previousListenedMs = state.listenedMs
        if (!reset && key == previousKey && nowMs - updatedAt < 10_000) return false
        previousKey = key
        updatedAt = nowMs
        return true
    }
}
