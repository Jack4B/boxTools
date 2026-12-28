package io.github.jack4b.leelboxpilot.design

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Jedna linia na wykresie. `null` to przerwa w pomiarach: linia się urywa zamiast zmyślać dane. */
class Series(val values: List<Float?>, val color: Color, val filled: Boolean = false)

/** Przebieg w czasie. Najnowszy pomiar jest przy prawej krawędzi, [capacity] pomiarów wypełnia szerokość. */
@Composable
fun TimeChart(series: List<Series>, max: Float, capacity: Int, description: String, modifier: Modifier = Modifier, height: Dp = 96.dp) {
    val grid = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier.fillMaxWidth().height(height).semantics { contentDescription = description }) {
        listOf(0f, 0.5f, 1f).forEach { y -> drawLine(grid.copy(alpha = 0.6f), Offset(0f, size.height * y), Offset(size.width, size.height * y), 1.dp.toPx() / 2) }
        series.forEach { drawSeries(it, max, capacity) }
    }
}

private fun DrawScope.drawSeries(series: Series, max: Float, capacity: Int) {
    val stroke = 2.5.dp.toPx()
    val usable = size.height - stroke
    val step = size.width / (capacity - 1).coerceAtLeast(1)
    val values = series.values.takeLast(capacity)
    val offset = capacity - values.size
    fun point(index: Int, value: Float) = Offset((offset + index) * step, stroke / 2 + usable * (1 - (value / max.coerceAtLeast(0.0001f)).coerceIn(0f, 1f)))

    var run = mutableListOf<Offset>()
    fun flush() {
        if (run.size == 1) drawCircle(series.color, stroke, run[0])
        if (run.size > 1) {
            val line = Path().apply { run.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }
            if (series.filled) {
                val area = Path().apply { addPath(line); lineTo(run.last().x, size.height); lineTo(run.first().x, size.height); close() }
                drawPath(area, series.color.copy(alpha = 0.16f))
            }
            drawPath(line, series.color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        run = mutableListOf()
    }
    values.forEachIndexed { index, value -> if (value == null) flush() else run += point(index, value) }
    flush()
}

@Composable
fun Meter(fraction: Float, color: Color, modifier: Modifier = Modifier, height: Dp = 8.dp) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val shown by animateFloatAsState(fraction.coerceIn(0f, 1f), label = "wskaźnik")
    Canvas(modifier.fillMaxWidth().height(height)) {
        val radius = CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = radius)
        if (shown > 0) drawRoundRect(color, size = Size((size.width * shown).coerceAtLeast(size.height), size.height), cornerRadius = radius)
    }
}

/** Obciążenie rdzeni obok siebie. */
@Composable
fun CoreBars(loads: List<Float>, description: String, modifier: Modifier = Modifier) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val color = MaterialTheme.colorScheme.primary
    Canvas(modifier.fillMaxWidth().height(40.dp).semantics { contentDescription = description }) {
        val gap = 6.dp.toPx()
        val width = (size.width - gap * (loads.size - 1)) / loads.size.coerceAtLeast(1)
        val radius = CornerRadius(6.dp.toPx())
        loads.forEachIndexed { index, load ->
            val x = index * (width + gap)
            drawRoundRect(track, Offset(x, 0f), Size(width, size.height), radius)
            val h = (size.height * load.coerceIn(0f, 1f)).coerceAtLeast(3.dp.toPx())
            drawRoundRect(color, Offset(x, size.height - h), Size(width, h), radius)
        }
    }
}
