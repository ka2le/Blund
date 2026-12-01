package dev.kalle.bedtime

import java.time.LocalTime
import java.util.Locale

/** Local wall-clock hours, including windows crossing midnight. Equal endpoints mean all day. */
data class MotionHours(val start: Int = 22 * 60, val end: Int = 8 * 60) {
    fun contains(minute: Int): Boolean = when {
        start == end -> true
        start < end -> minute in start until end
        else -> minute >= start || minute < end
    }
    fun containsNow(): Boolean = LocalTime.now().let { contains(it.hour * 60 + it.minute) }
}

fun clockTimeLabel(minute: Int): String = String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60)
