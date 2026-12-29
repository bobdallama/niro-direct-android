package io.github.bobdallama.nirodirect

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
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
    var help by remember { mutableStateOf(false) }
    TextButton({ help = true }) { Text("How to read these graphs") }
    val samples = c.graphSamples(history)
    val battery = samples.mapNotNull { point -> point.soc?.let { point.t to it.toDouble() } }
    val power = samples.mapNotNull { point -> point.kw?.let { point.t to it } }
    val energy = c.energyPoints(history)
    if (battery.isEmpty() && power.isEmpty()) Note("No graph data available for this session. Earlier summaries cannot recreate a charging curve.")
    if (battery.isNotEmpty()) SessionGraph("Battery level", battery, 100.0, "%", c.t0, c.t1)
    if (power.isNotEmpty()) SessionGraph("Reported charging power", power, (ceil(power.maxOf { it.second } / 5) * 5).coerceAtLeast(5.0), "kW", c.t0, c.t1)
    else Note("Charging power graph unavailable: Kia did not supply power readings. A reported zero is treated as unknown.")
    if (energy.isNotEmpty()) SessionGraph("Calculated battery energy", energy, (ceil(energy.maxOf { it.second } / 5) * 5).coerceAtLeast(5.0), "kWh", c.t0, c.t1, calculated = true)
    else Note("Calculated energy graph unavailable: no saved session battery size or retained battery observations. The current car battery size is never substituted for an older session.")
    Note("Filled dots and solid lines: Kia-reported readings. Hollow dots and dotted lines: calculated net battery energy. Gaps over 20 minutes stay open. Tap a graph to inspect a point.")
    if (help) AlertDialog({ help = false }, confirmButton = { TextButton({ help = false }) { Text("Done") } }, title = { Text("How to read these graphs") }, text = {
        Column {
            Note("Reported: filled dots are battery percentage or charging power supplied by Kia. They have not been independently verified against the charger. Solid lines connect nearby readings; they do not imply continuous monitoring.")
            Note("Calculated: hollow dots estimate net energy added from the observed battery percentage rise and the battery size saved for this session. Dotted lines connect those calculation times. This is not charger-meter or billed energy and does not include charging losses.")
            Note("A single reading appears as one dot. Missing readings and gaps over 20 minutes are left blank. Old summaries cannot reconstruct missing curves. Costs and receipt totals are separate from these graphs.")
        }
    })
}

@Composable
private fun SessionGraph(title: String, points: List<Pair<Long, Double>>, maximum: Double, unit: String, start: Long, end: Long, calculated: Boolean = false) {
    var touched by remember(points) { mutableStateOf<Int?>(null) }
    val span = (end - start).coerceAtLeast(1L)
    fun value(v: Double) = if (unit == "%") "${v.roundToInt()}%" else String.format(Locale.US, "%.1f $unit", v)
    Text(title, Modifier.padding(top = 12.dp), color = P.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    Note(touched?.let { i ->
        val point = points[i]
        val time = DateTimeFormatter.ofPattern("h:mm:ss a", Locale.US).withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(point.first))
        "$time · ${value(point.second)}"
    } ?: "${points.size} ${if (calculated) "calculated points" else "reported observations"} · tap a point")
    val measure = rememberTextMeasurer()
    val style = TextStyle(P.dim, 11.sp)
    val ink = if (calculated) P.amber else if (unit == "kW") P.green else P.cyan
    val grid = P.line
    Canvas(Modifier.fillMaxWidth().height(165.dp).padding(vertical = 4.dp)
        .semantics { contentDescription = "$title chart: ${points.size} ${if (calculated) "calculated points" else "recorded observations"}, ${value(points.minOf { it.second })} to ${value(points.maxOf { it.second })}" }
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
            if (b.first - a.first <= CHARGE_GRAPH_GAP_MILLIS) drawLine(ink, Offset(x(a.first),y(a.second)), Offset(x(b.first),y(b.second)), 2.dp.toPx(), StrokeCap.Round, pathEffect = if (calculated) PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 5.dp.toPx())) else null)
        }
        points.forEachIndexed { i, point -> drawCircle(ink, if (i == touched) 6.dp.toPx() else 4.dp.toPx(), Offset(x(point.first), y(point.second)), style = if (calculated) Stroke(2.dp.toPx()) else androidx.compose.ui.graphics.drawscope.Fill) }
        drawText(measure.measure("0 min",style),topLeft = Offset(left,bottom + 5.dp.toPx()))
        val last = measure.measure("${(span / 60_000.0).roundToInt()} min",style)
        drawText(last,topLeft = Offset(right - last.size.width,bottom + 5.dp.toPx()))
    }
}
