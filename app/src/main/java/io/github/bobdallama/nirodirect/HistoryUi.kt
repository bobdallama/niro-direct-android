package io.github.bobdallama.nirodirect

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private fun at(pattern: String, t: Long) = DateTimeFormatter.ofPattern(pattern, Locale.US).withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(t))

// ---------- The car picture ----------

@Composable
internal fun CarPicture(look: CarLook, slot: Int, modifier: Modifier) {
    val context = LocalContext.current
    val own = remember(look.photo, slot) { if (look.photo > 0) CarPhoto.read(context, slot)?.asImageBitmap() else null }
    if (own != null) Box(modifier, Alignment.Center) { Image(own, null, Modifier.padding(vertical = 6.dp).clip(RoundedCornerShape(16.dp))) }
    else BuiltIn(look.picture, look.color.dark, modifier)
}

@Composable
private fun BuiltIn(picture: Int, dark: Boolean, modifier: Modifier) {
    val glow = if (dark && LocalPalette.current === Dark) Modifier.drawBehind {
        // Flattened to the shape of the car.
        scale(1f, 0.6f) { drawCircle(Brush.radialGradient(0f to Color.White.copy(alpha = 0.6f), 0.7f to Color.White.copy(alpha = 0.28f), 1f to Color.Transparent, center = center, radius = size.width * 0.54f), size.width * 0.54f) }
    } else Modifier
    Image(painterResource(picture), null, modifier.then(glow))
}

@Composable
internal fun PicturePicker(s: UiState, a: Actions) {
    var open by rememberSaveable { mutableStateOf(false) }
    val look = s.look
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Close" else "Open") { open = !open }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Car picture", color = P.cyan, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Note(if (look.photo > 0) "Your own photo" else if (look.model != Model.NIRO) "${look.model.label}, white" else "${(if (look.newer) CarYears.NEW else CarYears.OLD).label} · ${look.label}")
        }
        Text(if (open) "▾" else "▸", Modifier.clearAndSetSemantics { }, color = P.dim, fontSize = 26.sp)
    }
    if (!open) return
    Row(Modifier.padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp)) {
        OutlinedButton(a.pickPhoto) { Text(if (look.photo > 0) "Change photo" else "Use my own photo") }
        if (look.photo > 0) OutlinedButton(a.removePhoto) { Text("Remove photo") }
    }
    Box(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) { Note(if (look.photo > 0) "Remove your photo to use one of the pictures again." else "Your photo stays on this phone.") }
    if (look.photo > 0) return
    if (look.model != Model.NIRO) { Box(Modifier.padding(horizontal = 12.dp)) { Note("The ${look.model.label} comes in white only here.") }; return }
    Pick("Car years", CarYears.entries, look.years, { if (it == CarYears.NEW) "2023+" else it.label }, a.setYears)
    Column(Modifier.selectableGroup()) {
        ColorRow("Automatic", if (s.region == Region.US) "The nearest to the color Kia has" else "The nearest to the color Kia has, or white", null, look.chosen == null) { a.setColor(null) }
        CarColor.entries.forEach { c -> c.label(look.newer)?.let { name -> ColorRow(name, null, { BuiltIn(c.picture(look.newer), c.dark, Modifier.size(110.dp, 56.dp)) }, look.chosen != null && look.color == c) { a.setColor(c) } } }
    }
}

@Composable
private fun ColorRow(label: String, sub: String?, picture: (@Composable () -> Unit)?, on: Boolean, pick: () -> Unit) =
    Row(Modifier.fillMaxWidth().selectable(on, role = Role.RadioButton, onClick = pick).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        picture?.invoke()
        Column(Modifier.weight(1f).padding(start = if (picture == null) 0.dp else 14.dp)) {
            Text(label, color = P.text, fontSize = 15.sp)
            if (sub != null) Note(sub)
        }
        if (on) Text("✓", Modifier.clearAndSetSemantics { }, color = P.green, fontSize = 20.sp)
    }

// ---------- Charging history and battery use ----------

@Composable
internal fun HistoryLinks(s: UiState, show: (Page) -> Unit) {
    Link("Charging history", "This month: " + (s.history.month(YearMonth.now(), s.prefs)?.let { "about $it" } ?: "none recorded")) { show(Page.CHARGES) }
    Link("Batteries and efficiency", s.history.efficiency(System.currentTimeMillis())?.let { "About " + s.history.text(it) } ?: "Efficiency shows after some driving") { show(Page.BATTERY) }
}

@Composable
internal fun Link(title: String, sub: String, tap: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = tap).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) { Text(title, color = P.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold); Note(sub) }
    Text("▸", Modifier.padding(horizontal = 12.dp).clearAndSetSemantics { }, color = P.dim, fontSize = 26.sp)
}

@Composable
internal fun Head(title: String, s: UiState, back: () -> Unit) {
    TextButton(back) { Text("‹ Back") }
    Text(title, Modifier.padding(vertical = 4.dp).semantics { heading() }, color = P.text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
    if (s.demo) Text("MADE-UP CAR", color = P.amber, fontSize = 12.sp, fontWeight = FontWeight.Bold) else if (s.cars.size > 1) Note(s.carName)
}

@Composable
internal fun ChargesScreen(s: UiState, a: Actions, show: (Page) -> Unit, back: () -> Unit) {
    val h = s.history
    var selected by rememberSaveable(s.slot) { mutableStateOf<Long?>(null) }
    val charge = h.charges.firstOrNull { it.t0 == selected }
    BackHandler(charge != null) { selected = null }
    if (charge != null) { key(s.slot, charge.t0) { ChargeDetails(s, a, charge) { selected = null } }; return }
    val r = s.prefs.rates()
    val now = YearMonth.now()
    Head("Charging history", s, back)
    listOf("This month" to now, "Last month" to now.minusMonths(1)).forEach { (label, m) -> Fact(label, h.month(m, s.prefs)?.let { "About $it" } ?: "None recorded", null) }

    Section("Last charges")
    if (h.charges.isEmpty()) Note("Nothing yet. The app writes down a charge when it sees the battery level go up.")
    var shown by rememberSaveable(s.slot) { mutableIntStateOf(10) }
    h.charges.takeLast(shown).asReversed().forEach { c ->
        Link("${at("MMM d", c.t1)} · ${c.from} to ${c.to}%",
            "${c.kwh.roundToInt()} kWh" + (if (c.fast) " · fast" else "") + (c.estimate(s.prefs)?.let { " · " + money(it) } ?: " · no price")) { selected = c.t0 }
    }
    if (h.charges.size > shown) TextButton({ shown += 10 }) { Text("Show older sessions") }
    if (h.charges.any { it.estimate(s.prefs) == null }) Note("Monthly costs include only sessions with a known price. Unpriced sessions are not counted as free.")

    Section("Electricity price")
    PriceFields(s, a)
    Note("It's on your power bill. The cost is for charging at home, and adds 12% for charging losses.")
    LowRateLink(s, show)

    Section("How this works")
    Note("These are estimates, based on a ${Pack(h.pack, true).text} battery. The app only sees the battery level when Kia has new data, so a charge can come out low if you drove in between. Fast charging uses the rate you enter for that session, or its receipt total. Tap a record for details and to edit its cost.${if (r.on) " A charge counts as low rate if it could have fit in those hours." else ""}\n\nTurn on a widget or a car alert to record more often. Nothing leaves this phone.")
    Clear("Clear charging history", h.charges.isNotEmpty(), a.clearCharges)
}

@Composable
internal fun BatteryScreen(s: UiState, a: Actions, back: () -> Unit) {
    val h = s.history
    var days by rememberSaveable { mutableIntStateOf(7) }
    val now = remember(h) { System.currentTimeMillis() }
    val from = now - days * 86_400_000L
    val unit = if (h.km) "km" else "mi"
    Head("Batteries and efficiency", s, back)
    Fact("Efficiency", h.efficiency(now)?.let { "About " + h.text(it) } ?: "Needs more driving", null)
    val (mi, pct) = h.used(from)
    Fact("Driven in $days days", "${(mi * (if (h.km) 1.609344 else 1.0)).roundToInt()} $unit · about ${maxOf(0, (pct / 100.0 * h.pack).roundToInt())} kWh", null)
    Row(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(8.dp)) {
        listOf(7, 30).forEach { d -> FilterChip(days == d, { days = d }, { Text("$d days") }, colors = FilterChipDefaults.filterChipColors(labelColor = P.text, selectedContainerColor = P.cyan, selectedLabelColor = P.bg)) }
    }
    // In the first days the charts start at the first reading, or six hours ago if that is newer.
    val start = maxOf(from, minOf(h.log.firstOrNull()?.t ?: from, now - 6 * 3_600_000L))
    PercentChart("Main battery", h.log.filter { it.t >= from }.map { it.t to it.soc }, start, now)
    PercentChart("12V battery", h.log.filter { it.t >= from }.mapNotNull { r -> r.v12?.let { r.t to it } }, start, now)

    Section("The log")
    Note("${h.log.size} ${if (h.log.size == 1) "reading" else "readings"}, with both battery levels, the odometer and the range. No position, name or vehicle ID.")
    OutlinedButton(a.saveLog, Modifier.padding(vertical = 8.dp), enabled = h.log.isNotEmpty() && !s.demo) { Text("Save as a text file") }

    Section("How this works")
    Note("Efficiency is the distance driven divided by the battery used, over about the last ${if (h.km) "160 km" else "100 miles"}. It assumes a ${Pack(h.pack, true).text} battery and includes climate and energy lost while parked, so it can look worse than the car's own number. Stretches where the car may have charged are left out.\n\nThe 12V figure is the charge level the car reports, not volts. While the car is on it charges the 12V battery, so a meter in the 12V socket then shows about 14 volts at any level.\n\nReadings only come when the car reports to Kia, so there can be gaps. Nothing leaves this phone unless you save the file.")
    Clear("Clear battery log", h.log.isNotEmpty(), a.clearLog)
}

@Composable
private fun Clear(label: String, can: Boolean, clear: () -> Unit) {
    var ask by remember { mutableStateOf(false) }
    if (can) TextButton({ ask = true }, Modifier.padding(top = 8.dp)) { Text(label, color = P.red) }
    if (ask) AlertDialog({ ask = false }, { TextButton({ ask = false; clear() }) { Text("Clear") } }, dismissButton = { TextButton({ ask = false }) { Text("Cancel") } },
        title = { Text("$label?") }, text = { Text("This cannot be undone.") })
}

/** One line from 0 to 100%. Touch it, or slide along it, to read a point. */
@Composable
private fun PercentChart(title: String, points: List<Pair<Long, Int>>, from: Long, to: Long) {
    Row(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        Text(title, Modifier.weight(1f), color = P.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        if (points.isNotEmpty()) Text("${points.last().second}% now · low ${points.minOf { it.second }}%", color = P.dim, fontSize = 13.sp)
    }
    if (points.size < 2) { Note("Needs more readings"); return }
    var touched by remember(points) { mutableStateOf<Int?>(null) }
    Text(touched?.let { points[it].let { (t, v) -> "${at("MMM d, h:mm a", t)}: $v%" } } ?: "Touch the chart to read a point", color = if (touched == null) P.dim else P.text, fontSize = 12.sp)
    val measure = rememberTextMeasurer()
    val first = at(if (to - from < 2 * 86_400_000L) "MMM d, h:mm a" else "MMM d", from)
    val style = TextStyle(P.dim, 11.sp)
    val line = P.cyan; val grid = P.line; val back = P.bg; val ink = P.dim
    fun nearest(x: Float, left: Float, width: Float) = (from + ((x - left) / width).coerceIn(0f, 1f) * (to - from)).toLong().let { t -> points.indices.minBy { abs(points[it].first - t) } }
    Canvas(Modifier.fillMaxWidth().height(130.dp).padding(top = 6.dp)
        .semantics { contentDescription = "$title chart, $first to ${at("MMM d", to)}, from ${points.minOf { it.second }} to ${points.maxOf { it.second }} percent" }
        .pointerInput(points) { detectTapGestures { touched = nearest(it.x, 40.dp.toPx(), size.width - 48.dp.toPx()) } }
        .pointerInput(points) { detectHorizontalDragGestures { c, _ -> touched = nearest(c.position.x, 40.dp.toPx(), size.width - 48.dp.toPx()) } }) {
        val x0 = 40.dp.toPx(); val x1 = size.width - 8.dp.toPx(); val y0 = 8.dp.toPx(); val y1 = size.height - 22.dp.toPx()
        fun x(t: Long) = x0 + (x1 - x0) * (t - from) / (to - from)
        fun y(p: Int) = y1 - (y1 - y0) * p.coerceIn(0, 100) / 100
        for (p in listOf(0, 50, 100)) {
            drawLine(grid, Offset(x0, y(p)), Offset(x1, y(p)), 1.dp.toPx())
            val m = measure.measure("$p%", style); drawText(m, topLeft = Offset(x0 - m.size.width - 6.dp.toPx(), y(p) - m.size.height / 2))
        }
        val a = measure.measure(first, style); drawText(a, topLeft = Offset(x0, y1 + 4.dp.toPx()))
        val b = measure.measure("Now", style); drawText(b, topLeft = Offset(x1 - b.size.width, y1 + 4.dp.toPx()))
        val path = Path().apply { points.forEachIndexed { i, (t, v) -> if (i == 0) moveTo(x(t), y(v)) else lineTo(x(t), y(v)) } }
        drawPath(path, line, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        touched?.let { i ->
            val (t, v) = points[i]
            drawLine(ink, Offset(x(t), y0), Offset(x(t), y1), 1.dp.toPx())
            drawCircle(back, 6.dp.toPx(), Offset(x(t), y(v))); drawCircle(line, 4.dp.toPx(), Offset(x(t), y(v)))
        }
    }
}

/** Only for cars that come with more than one size. */
@Composable
internal fun BatteryPick(s: UiState, a: Actions) {
    if (s.kind.model == Model.NIRO) return
    Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
        Text("Battery size", color = P.cyan, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        BatteryChips(s, a)
        Note(if (s.kind.picked == null) "The app's guess from the year and trim. " + PACK_NOTE else PACK_NOTE)
    }
}
private const val PACK_NOTE = "Used for charging time, energy and efficiency. The window sticker says which one you have."

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BatteryChips(s: UiState, a: Actions) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    s.kind.packs.forEach { x -> FilterChip(x == s.kind.pack, { a.pickPack(x.kwh) }, { Text(x.label) }, Modifier.semantics { contentDescription = "Battery: ${x.label}" }, colors = FilterChipDefaults.filterChipColors(labelColor = P.text, selectedContainerColor = P.cyan, selectedLabelColor = P.bg)) }
}

/** Asked once for each car with more than one size. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BatteryCard(s: UiState, a: Actions) {
    if (!s.kind.ask || s.demo || s.car == null) return
    Card("${s.who}Which battery does your ${s.kind.model.label} have?", "Kia doesn't say. The app uses ${s.kind.guess.label}, for charging time and efficiency. You can change it later under More.") {
        FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.End)) {
            TextButton({ a.pickPack(null) }) { Text("Not sure") }
            s.kind.packs.forEach { x -> OutlinedButton({ a.pickPack(x.kwh) }) { Text(x.text) } }
        }
    }
}
