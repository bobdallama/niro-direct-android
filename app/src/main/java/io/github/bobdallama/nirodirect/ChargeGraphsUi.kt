package io.github.bobdallama.nirodirect

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

@Composable
internal fun SessionGraphs(history: History, c: Charge) {
    Section("Recorded charging graphs")
    val samples = c.graphSamples(history)
    val battery = samples.mapNotNull { point -> point.soc?.let { point.t to it.toDouble() } }
    val power = samples.mapNotNull { point -> point.kw?.let { point.t to it } }
    if (battery.size < 2 && power.size < 2) {
        Note("No graph data available for this session. At least two recorded battery or power observations are needed. Earlier summaries cannot recreate a charging curve.")
        return
    }
    if (battery.size >= 2) SessionGraph("Battery level", battery, 100.0, "%", c.t0, c.t1)
    if (power.size >= 2) SessionGraph("Reported charging power", power, (ceil(power.maxOf { it.second } / 5) * 5).coerceAtLeast(5.0), "kW", c.t0, c.t1)
    else Note("Charging power graph unavailable: Kia did not supply enough power readings. A reported zero is treated as unknown.")
    Note("Each dot is an actual Kia observation. Lines join nearby observations; gaps over 20 minutes stay open. Readings can be sparse or delayed, so this is not a continuous charger-meter curve. Tap a graph to inspect a reading.")
}

@Composable
private fun SessionGraph(title: String, points: List<Pair<Long, Double>>, maximum: Double, unit: String, start: Long, end: Long) {
    var touched by remember(points) { mutableStateOf<Int?>(null) }
    val span = (end - start).coerceAtLeast(1L)
    fun value(v: Double) = if (unit == "%") "${v.roundToInt()}%" else String.format(Locale.US, "%.1f kW", v)
    Text(title, Modifier.padding(top = 12.dp), color = P.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    Note(touched?.let { i ->
        val point = points[i]
        val time = DateTimeFormatter.ofPattern("h:mm:ss a", Locale.US).withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(point.first))
        "$time · ${value(point.second)}"
    } ?: "${points.size} recorded observations · tap a point")
    val measure = rememberTextMeasurer()
    val style = TextStyle(P.dim, 11.sp)
    val ink = if (unit == "kW") P.green else P.cyan
    val grid = P.line
    Canvas(Modifier.fillMaxWidth().height(165.dp).padding(vertical = 4.dp)
        .semantics { contentDescription = "$title chart: ${points.size} recorded observations, ${value(points.minOf { it.second })} to ${value(points.maxOf { it.second })}" }
        .pointerInput(points) { detectTapGestures { touch ->
            val left = 64.dp.toPx(); val width = (size.width - left - 10.dp.toPx()).coerceAtLeast(1f)
            val time = start + ((touch.x - left) / width).coerceIn(0f,1f).toDouble() * span
            touched = points.indices.minBy { abs(points[it].first - time) }
        } }) {
        val left = 64.dp.toPx(); val right = size.width - 10.dp.toPx()
        val top = 10.dp.toPx(); val bottom = size.height - 24.dp.toPx()
        fun x(t: Long) = left + (right - left) * (t - start).toDouble().div(span).toFloat()
        fun y(v: Double) = bottom - (bottom - top) * (v / maximum).coerceIn(0.0,1.0).toFloat()
        for (level in listOf(0.0, maximum / 2, maximum)) {
            drawLine(grid, Offset(left, y(level)), Offset(right, y(level)), 1.dp.toPx())
            val label = measure.measure(value(level), style)
            drawText(label, topLeft = Offset(left - label.size.width - 6.dp.toPx(), y(level) - label.size.height / 2))
        }
        points.zipWithNext().forEach { (a,b) ->
            if (b.first - a.first <= CHARGE_GRAPH_GAP_MILLIS) drawLine(ink, Offset(x(a.first),y(a.second)), Offset(x(b.first),y(b.second)), 2.dp.toPx(), StrokeCap.Round)
        }
        points.forEachIndexed { i, point -> drawCircle(ink, if (i == touched) 5.dp.toPx() else 3.dp.toPx(), Offset(x(point.first), y(point.second))) }
        drawText(measure.measure("0 min",style),topLeft = Offset(left,bottom + 5.dp.toPx()))
        val last = measure.measure("${(span / 60_000.0).roundToInt()} min",style)
        drawText(last,topLeft = Offset(right - last.size.width,bottom + 5.dp.toPx()))
    }
}
