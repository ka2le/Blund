package dev.kalle.bedtime

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun SleepTimerReadout(remainingMs: Long, onClick: () -> Unit, label: String? = null) {
    val seconds = (remainingMs + 999) / 1000
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = uiText("Adjust sleep timer", "Justera insomningstimern"), onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label ?: "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}",
            modifier = Modifier.heightIn(min = 40.dp), fontSize = 28.sp, lineHeight = 32.sp,
            fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
        TimerSticks(remainingMs)
    }
}

/** Fixed-height marks keep the progress bar in place; very long timers scroll horizontally. */
@Composable
private fun TimerSticks(remainingMs: Long) {
    val units = remainingMs.coerceAtLeast(0) / 600_000f
    val count = kotlin.math.ceil(units).toInt()
    val color = MaterialTheme.colorScheme.primary
    BoxWithConstraints(Modifier.fillMaxWidth().height(18.dp), contentAlignment = Alignment.Center) {
        val width = maxOf(maxWidth, (count * 12).dp)
        Box(Modifier.horizontalScroll(rememberScrollState())) {
            Canvas(Modifier.width(width).height(18.dp).semantics { contentDescription = uiText("Each mark is 10 minutes", "Varje markering motsvarar 10 minuter") }) {
                val pitch = 12.dp.toPx()
                val barWidth = 5.dp.toPx()
                val fullHeight = 16.dp.toPx()
                repeat(count) { index ->
                    val height = fullHeight * (units - index).coerceIn(0f, 1f)
                    val x = (size.width - (count - 1) * pitch - barWidth) / 2 + index * pitch
                    drawRoundRect(color, Offset(x, fullHeight - height), Size(barWidth, height),
                        CornerRadius(minOf(1.5.dp.toPx(), height / 2)))
                }
            }
        }
    }
}
