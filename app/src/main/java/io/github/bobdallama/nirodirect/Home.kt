package io.github.bobdallama.nirodirect

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max

/** Tapping a pill does the same as its button, or opens Car status when there is nothing to do. */
enum class PillKind { HOOD, BATTERY_12V, TRUNK, DOORS, LOCK, TIRES, PLUG, TIME }

/** [spot] is what the line points at, as a part of the picture's width and height. [says] is for screen readers. Pills with nothing to report are faded. [sends] is for those that send a command. */
internal class Pill(val kind: PillKind, val text: String, val says: String, val color: Color, val shown: Boolean, val spot: Offset?, val sends: Boolean = false)

/** In an order in which no two lines cross. */
internal fun pills(car: CarStatus, look: CarLook, p: Palette): List<Pill> {
    val hood = "Hood" in car.open
    val trunk = "Trunk" in car.open
    val doors = car.open.filter { it != "Hood" && it != "Trunk" }
    val v = car.battery12v?.takeIf { it > 0 }
    val low = v != null && v < V12_AMBER
    val newer = look.newer
    val at = look.model.spots
    // Only the left side of the car is in the picture.
    val door = if (at != null) (if (doors.isNotEmpty() && "left" in doors[0]) at.farDoor else at.door) else if (doors.isNotEmpty() && "left" !in doors[0]) Offset(0.52f, 0.20f) else Offset(0.21f, 0.47f)
    val left = car.timeLeft()
    return listOfNotNull(
        Pill(PillKind.HOOD, if (hood) "Hood open" else "Hood closed", if (hood) "Hood open" else "Hood closed", if (hood) p.red else p.dim, hood, at?.hood ?: Offset(0.72f, 0.26f)),
        Pill(PillKind.BATTERY_12V, "12V ${v?.let { "$it%" } ?: "?"}", "12 volt battery ${if (low) "low, " else ""}${v?.let { "$it percent" } ?: "unknown"}", if (!low) p.dim else if (v!! < V12_RED) p.red else p.amber, low, at?.v12 ?: Offset(0.62f, 0.30f)),
        Pill(PillKind.TRUNK, if (trunk) "Trunk open" else "Trunk closed", if (trunk) "Trunk open" else "Trunk closed", if (trunk) p.red else p.dim, trunk, at?.trunk ?: Offset(0.03f, 0.30f)),
        (when (doors.size) { 0 -> "Doors closed"; 1 -> "Door open"; else -> "${doors.size} doors open" }).let { Pill(PillKind.DOORS, it, if (doors.isEmpty()) it else doors.joinToString() + " open", if (doors.isEmpty()) p.dim else p.red, doors.isNotEmpty(), door) },
        (when (car.locked) { true -> "Locked"; false -> "Unlocked"; null -> "Lock ?" }).let { Pill(PillKind.LOCK, it, if (car.locked == null) "Lock unknown" else it, when (car.locked) { true -> p.green; false -> p.red; null -> p.dim }, car.locked != null, at?.lock ?: Offset(0.30f, 0.40f), car.locked != null) },
        Pill(PillKind.TIRES, if (car.tiresLow) "Low tire" else "Tires OK", if (car.tiresLow) "Low tire" else "Tires OK", if (car.tiresLow) p.red else p.dim, car.tiresLow, at?.tire ?: if (newer) Offset(0.10f, 0.67f) else Offset(0.10f, 0.77f)),
        (when { car.charging -> "Charging"; car.pluggedIn -> "Plugged in"; car.cableUnknown -> "Cable ?"; else -> "Unplugged" }).let { Pill(PillKind.PLUG, it, if (car.cableUnknown) "Cable unknown" else it, if (car.charging || car.pluggedIn) p.cyan else p.dim, car.charging || car.pluggedIn, at?.plug ?: if (newer) Offset(0.81f, 0.51f) else Offset(0.92f, 0.51f), car.charging || car.pluggedIn) },
        left?.let { Pill(PillKind.TIME, it, it, p.cyan, true, null) }, // it has nothing to point at
    )
}

/** How strongly the pills show that have nothing to report, from 0 to 1. The iPhone version uses 0.14, but here they are buttons too. */
private const val QUIET = 0.45f

/** The name, the percent and the car with its pills, measured like the iPhone version's picture: 360 wide and 176 high. With very large text everything is stacked instead. */
@Composable
private fun CarStage(s: UiState, a: Actions, taps: Taps, level: Color, show: (Page) -> Unit, openStatus: () -> Unit) {
    val list = s.car?.let { pills(it, s.look, P) }.orEmpty()
    val unit = if (s.car?.km == true) "km" else "mi"
    val range = s.car?.range?.let { "$it $unit range" } ?: "Range unknown"
    val leaf = s.history.efficiency(System.currentTimeMillis())?.takeIf { it.perKwh > s.kind.model.leaf }?.let { s.history.short(it) }
    val soc = s.car?.soc
    val spoken = if (soc != null) "Battery $soc percent" else "Battery level unknown"
    fun tap(k: PillKind) = when (k) {
        PillKind.LOCK -> if (s.car?.locked == null) show(Page.LOCK) else taps.lockCarefully()
        PillKind.PLUG -> if (s.car?.pluggedIn == true || s.car?.charging == true) taps.charge() else show(Page.CHARGE)
        PillKind.TIME -> show(Page.CHARGE)
        else -> openStatus()
    }
    val switch = s.cars.size > 1 || (s.cars.isNotEmpty() && s.cars.none { it.slot == s.slot })
    val font = LocalDensity.current.fontScale
    @OptIn(ExperimentalLayoutApi::class)
    if (font > 1.3f) {
        if (switch) CarSwitch(s, a, 24.sp, Modifier.height(IntrinsicSize.Min)) else Text(s.carName, color = P.text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Column { Text(range, color = P.dim, fontSize = 13.sp); if (leaf != null) Leaf(leaf, 13f) }
            Text(if (soc != null) "$soc%" else "--", Modifier.semantics { contentDescription = spoken }, color = level, fontSize = 40.sp, fontWeight = FontWeight.Bold)
        }
        CarPicture(s.look, s.slot, Modifier.fillMaxWidth().height(150.dp))
        FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { list.forEach { PillView(it, Modifier.heightIn(min = 40.dp), 11f, s.busy) { tap(it.kind) } } }
        return
    }
    BoxWithConstraints(Modifier.fillMaxWidth(), Alignment.TopCenter) {
        // Not larger than this on a tablet or a phone on its side, where it would fill the screen.
        val u = minOf(maxWidth / 360f, 480.dp / 360f, LocalConfiguration.current.screenHeightDp.dp * 0.5f / 176f)
        val t = u * font // text, and what has to grow with it
        val top = t * 58f; val tall = t * 11f; val pitch = t * 15f; val wide = t * 81.3f
        val high = maxOf(t * 176f, u * 176f)
        val built = s.look.photo == 0L
        val carW = u * 232f; val carH = carW * 371f / 760f
        val x0 = u * 122f; val y0 = high - u * 12f - carH
        Box(Modifier.width(u * 360f).height(high)) {
            val glow = P.cyan; val back = P.bg; val light = LocalPalette.current === Light
            if (built) Canvas(Modifier.matchParentSize()) {
                val w = carW.toPx(); val h = carH.toPx(); val x = x0.toPx(); val y = y0.toPx()
                if (s.car?.charging == true) for (i in 0..3) drawOval(glow.copy(alpha = 0.11f), Offset(x + w * (0.02f + i * 0.035f), y + h * (0.86f + i * 0.012f)), Size(w * (0.98f - i * 0.07f), h * (0.22f - i * 0.035f)))
                if (light) drawOval(Color.Black.copy(alpha = 0.10f), Offset(x + w * 0.06f, y + h * 0.86f), Size(w * 0.88f, h * 0.14f))
            }
            CarPicture(s.look, s.slot, Modifier.padding(start = x0, top = y0).size(carW, carH))
            if (built) Canvas(Modifier.matchParentSize()) {
                val k = u.toPx() * 0.55f // the iPhone draws lines and dots smaller for pills this small
                list.forEachIndexed { i, it ->
                    if (!it.shown || it.spot == null) return@forEachIndexed
                    val y = (top + pitch * i + tall / 2).toPx(); val from = wide.toPx()
                    val to = Offset((x0 + carW * it.spot.x).toPx(), (y0 + carH * it.spot.y).toPx())
                    // Straight out of the pill, then at 45 degrees to its place on the car.
                    val turn = max(from + 2 * u.toPx(), to.x - abs(to.y - y))
                    val line = Path().apply { moveTo(from, y); lineTo(turn, y); lineTo(to.x, to.y) }
                    if (light) drawPath(line, back.copy(alpha = 0.5f), style = Stroke(4 * k)) // so it shows on a dark car too
                    drawPath(line, it.color.copy(alpha = 0.7f), style = Stroke(max(1.dp.toPx(), 1.3f * k), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6 * k, 6 * k))))
                    drawCircle(back.copy(alpha = 0.85f), 4 * k, to); drawCircle(it.color, 4 * k, to, style = Stroke(2 * k))
                }
            }
            val size = u.value // sizes in sp still grow with the phone's setting
            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    if (switch) CarSwitch(s, a, (22 * size).sp, Modifier.padding(end = 8.dp).height(t * 29f))
                    else Text(s.carName, color = P.text, fontSize = (24 * size).sp, lineHeight = (29 * size).sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(range, color = P.dim, fontSize = (13 * size).sp, lineHeight = (18 * size).sp, maxLines = 1)
                        // Left out where it doesn't fit. Mileage and service has it too.
                        if (leaf != null && font * (if (s.car?.km == true) 212 else 182) <= 360 - font * (if (soc == 100) 112 else 86)) { Spacer(Modifier.width(u * 14f)); Leaf(leaf, 13 * size) }
                    }
                }
                Row(Modifier.clearAndSetSemantics { contentDescription = spoken }) {
                    Text(soc?.toString() ?: "--", Modifier.alignByBaseline(), color = level, fontSize = (50 * size).sp, lineHeight = (50 * size).sp, fontWeight = FontWeight.Bold)
                    Text("%", Modifier.alignByBaseline().padding(start = u * 6f), color = P.dim, fontSize = (22 * size).sp, fontWeight = FontWeight.Bold)
                }
            }
            list.forEachIndexed { i, it -> PillView(it, Modifier.padding(top = top + pitch * i).size(wide, tall), 8 * size, s.busy) { tap(it.kind) } }
        }
    }
}

@Composable
private fun Leaf(text: String, size: Float) = Row(verticalAlignment = Alignment.CenterVertically) {
    val c = P.green
    Canvas(Modifier.size((size * 1.2f).dp)) {
        val k = this.size.width / 15f
        drawPath(Path().apply { moveTo(k, 13 * k); quadraticTo(0f, k, 14 * k, k); quadraticTo(15 * k, 14 * k, k, 13 * k); close() }, c)
        drawLine(c, Offset(0f, 15 * k), Offset(9 * k, 6 * k), 1.2f * k)
    }
    Text(text, Modifier.padding(start = 4.dp), color = c, fontSize = size.sp, maxLines = 1, softWrap = false)
}

@Composable
private fun PillView(p: Pill, modifier: Modifier, size: Float, busy: Boolean, tap: () -> Unit) {
    val f = if (p.shown) 1f else QUIET
    // Commands wait for the one before. Looking at something never does.
    val on = !(busy && p.sends)
    val light = LocalPalette.current === Light
    // Small text on its own color needs a little more contrast than large text.
    val ink = when { !p.shown -> p.color.copy(alpha = f); light -> lerp(p.color, Color.Black, 0.25f); p.color == P.red -> lerp(p.color, Color.White, 0.15f); else -> p.color }
    Box(modifier.alpha(if (on) 1f else 0.6f).clip(RoundedCornerShape(50)).background(p.color.copy(alpha = 0.18f * f)).border(BorderStroke(0.9.dp, p.color.copy(alpha = 0.85f * f)), RoundedCornerShape(50))
        .clickable(on, onClickLabel = when (p.kind) { PillKind.LOCK -> if (p.text == "Locked") "Unlock" else if (p.text == "Unlocked") "Lock" else "Open Lock"; PillKind.PLUG -> when (p.text) { "Charging" -> "Stop charging"; "Plugged in" -> "Start charging"; else -> "Open Charge" }; PillKind.TIME -> "Open Charge"; else -> "Open Car status" }, role = Role.Button, onClick = tap)
        .padding(horizontal = if (size > 10) 8.dp else 1.dp).semantics(mergeDescendants = true) { contentDescription = p.says }, Alignment.Center) {
        Text(p.text.uppercase(), Modifier.clearAndSetSemantics { }, color = ink, fontSize = size.sp, lineHeight = (size * 1.2f).sp, fontWeight = FontWeight.Bold, letterSpacing = 0.sp, textAlign = TextAlign.Center, maxLines = 1, softWrap = false)
    }
}

// ---------- Round icons ----------

internal enum class Icon { BOLT, HEAT, LOCK, UNLOCK, PLACE, CALENDAR }

/** The iPhone version's icons: a thin ring, or a full circle while it is on. */
@Composable
internal fun RoundIcon(icon: Icon, color: Color, filled: Boolean) {
    val ink = if (filled) P.bg else color
    Canvas(Modifier.size(46.dp)) {
        val u = size.width / 68f // the drawing below is on a 68 by 68 grid
        drawCircle(color.copy(alpha = if (filled) 1f else 0.10f))
        if (!filled) drawCircle(color, size.width / 2 - u * 1.25f, style = Stroke(u * 2.5f))
        val pen = Stroke(3 * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun path(make: Path.() -> Unit) = drawPath(Path().apply(make), ink, style = pen)
        fun Path.m(x: Float, y: Float) = moveTo(x * u, y * u)
        fun Path.l(x: Float, y: Float) = lineTo(x * u, y * u)
        fun Path.c(a: Float, b: Float, c: Float, d: Float, x: Float, y: Float) = cubicTo(a * u, b * u, c * u, d * u, x * u, y * u)
        when (icon) {
            Icon.BOLT -> path { m(40f, 18f); l(24f, 39f); l(33f, 39f); l(28f, 54f); l(45f, 32f); l(36f, 32f); close() }
            Icon.HEAT -> { for (x in listOf(24f, 34f, 44f)) path { m(x, 48f); c(x + 6, 43f, x - 6, 39f, x, 34f); c(x + 6, 29f, x - 6, 25f, x, 20f) }; path { m(18f, 54f); l(50f, 54f) } }
            Icon.LOCK, Icon.UNLOCK -> {
                path { m(26f, 33f); l(26f, 27f); if (icon == Icon.LOCK) { c(26f, 14f, 42f, 14f, 42f, 27f); l(42f, 33f) } else c(26f, 12f, 41f, 12f, 42f, 22f) }
                drawRoundRect(ink, Offset(21 * u, 33 * u), Size(26 * u, 20 * u), CornerRadius(4 * u), pen)
            }
            Icon.CALENDAR -> {
                drawRoundRect(ink, Offset(20 * u, 23 * u), Size(28 * u, 28 * u), CornerRadius(3 * u), pen)
                path { m(20f, 31f); l(48f, 31f); m(27f, 18f); l(27f, 26f); m(41f, 18f); l(41f, 26f); m(28f, 39f); l(32f, 39f); m(38f, 39f); l(41f, 39f) }
            }
            Icon.PLACE -> { path { m(34f, 54f); c(28f, 45f, 22f, 38f, 22f, 30f); c(22f, 14f, 46f, 14f, 46f, 30f); c(46f, 38f, 40f, 45f, 34f, 54f); close() }; drawCircle(ink, 4 * u, Offset(34 * u, 30 * u), style = pen) }
        }
    }
}

/** A row that opens its page, with a button for the usual command. */
@Composable
internal fun HomeRow(icon: Icon, color: Color, filled: Boolean, title: String, sub: String, open: (() -> Unit)?, button: String? = null, enabled: Boolean = true, press: () -> Unit = {}) {
    // Large text on a narrow phone needs the whole row.
    val under = LocalDensity.current.fontScale > 1.3f && LocalConfiguration.current.screenWidthDp < 380
    Row(Modifier.fillMaxWidth().then(if (open != null) Modifier.clickable(onClickLabel = "Open $title", onClick = open) else Modifier).padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundIcon(icon, color, filled)
        Column(Modifier.weight(1f).padding(start = 14.dp, end = 8.dp)) {
            Text(title, color = P.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text(sub, color = P.dim, fontSize = 14.sp)
        }
        if (button != null && !under) OutlinedButton(press, Modifier.widthIn(min = 96.dp).semantics { contentDescription = "$button, $title" }, enabled = enabled) { Text(button) }
        else if (button == null) Text("▸", Modifier.padding(horizontal = 12.dp).clearAndSetSemantics { }, color = P.dim, fontSize = 26.sp)
    }
    if (button != null && under) OutlinedButton(press, Modifier.fillMaxWidth().semantics { contentDescription = "$button, $title" }, enabled = enabled) { Text(button) }
}

/** A title that opens and closes what is under it. */
@Composable
internal fun FoldSection(title: String, sub: String, color: Color?, open: Boolean, toggle: () -> Unit, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Close" else "Open", onClick = toggle).padding(top = 14.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, Modifier.semantics { heading() }, color = P.text, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            Text(sub, color = color ?: P.dim, fontSize = 14.sp)
        }
        Text(if (open) "▾" else "▸", Modifier.padding(horizontal = 12.dp).clearAndSetSemantics { }, color = P.dim, fontSize = 26.sp)
    }
    HorizontalDivider(color = P.line)
    if (open) content()
}

/** The battery bar, with a mark at the charge limit. */
@Composable
internal fun BatteryBar(s: UiState, color: Color) {
    val limit = s.car?.limitNow()
    val track = P.line; val mark = P.text
    Canvas(Modifier.fillMaxWidth().height(14.dp)) {
        val h = 8.dp.toPx(); val y = (size.height - h) / 2; val r = CornerRadius(h / 2)
        drawRoundRect(track, Offset(0f, y), Size(size.width, h), r)
        val soc = (s.car?.soc ?: 0).coerceIn(0, 100)
        if (soc > 0) drawRoundRect(color, Offset(0f, y), Size(max(h, size.width * soc / 100), h), r)
        if (limit != null && limit < 100) drawLine(mark, Offset(size.width * limit / 100, 0f), Offset(size.width * limit / 100, size.height), 2.dp.toPx(), StrokeCap.Round)
    }
    @OptIn(ExperimentalLayoutApi::class)
    FlowRow(Modifier.fillMaxWidth().padding(top = 2.dp), Arrangement.SpaceBetween) {
        Text(ago(s.car?.updated) + s.car?.batteryAt?.let { " · battery from " + ago(it).removePrefix("Updated ") }.orEmpty(), color = P.dim, fontSize = 12.sp)
        if (limit != null) Text("Limit $limit%", color = P.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

// ---------- The rows, on the home screen and at the top of their own pages ----------

@Composable
internal fun ChargeRow(s: UiState, taps: Taps, open: (() -> Unit)?) {
    val car = s.car
    val on = car?.charging == true
    HomeRow(Icon.BOLT, P.cyan, on, "Charge", when {
        car == null -> "Unknown"
        on -> listOfNotNull("Charging", car.chargeLevel()?.let { "Level $it" }, car.chargeKw?.takeIf { it > 0 }?.let { "%.1f kW".format(it) }, car.timeLeft()).joinToString(" · ")
        car.pluggedIn -> "Plugged in"
        car.cableUnknown -> "Unknown, refresh from the car"
        else -> "Unplugged"
    }, open, if (on) "Stop" else "Start", !s.busy && car != null && (on || car.pluggedIn || car.cableUnknown || s.demo), taps::charge)
}

@Composable
internal fun ClimateRow(s: UiState, taps: Taps, open: (() -> Unit)?) {
    val on = s.car?.climateOn == true
    val old = s.car?.climateMayBeOff(s.climateStarted) == true
    HomeRow(Icon.HEAT, P.amber, on && !old, "Climate", (if (s.car == null) "Unknown" else if (old) "May be off by now" else if (on) "On" else "Off") + (s.outside?.let { " · " + s.prefs.degrees.outside(it) } ?: ""), open, if (on) "Stop" else "Start", !s.busy && s.car != null, taps::climate)
}

@Composable
internal fun LockRow(s: UiState, taps: Taps, open: (() -> Unit)?) {
    val locked = s.car?.locked
    HomeRow(if (locked == false) Icon.UNLOCK else Icon.LOCK, when (locked) { true -> P.green; false -> P.red; null -> P.dim }, locked == false, "Lock", when (locked) { true -> "Locked"; false -> "Unlocked"; null -> "Unknown" },
        open, if (locked == false) "Lock" else "Unlock", !s.busy && s.car != null, taps::lock)
}

/** In the same order as the iPhone version. */
@Composable
internal fun HomeScreen(s: UiState, a: Actions, taps: Taps, show: (Page) -> Unit) {
    val car = s.car
    val unit = if (car?.km == true) "km" else "mi"
    val soc = car?.soc
    val level = when { soc == null -> P.dim; car.charging -> P.cyan; soc <= 15 -> P.red; soc <= 30 -> P.amber; else -> P.green }
    UpdateCard(s, a)
    if (s.notify == null && !s.demo && s.update == null) Card("Get a notification when there is a new version?", "The app would check GitHub about once a day. It doesn't contact Kia or the car.") {
        TextButton({ a.setNotify(false) }) { Text("No thanks") }
        Button({ a.setNotify(true) }) { Text("Notify me") }
    }
    BatteryCard(s, a)
    if (s.demo) Text("MADE-UP CAR", color = P.amber, fontSize = 12.sp, fontWeight = FontWeight.Bold)

    val issues = car?.problems().orEmpty()
    val codes = car?.faultCodes ?: 0
    // Opens by itself when something is wrong, and again only for something else, not for another percent.
    val wrong = issues.joinToString { it.substringBefore(" ").takeIf { w -> w == "12V" } ?: it } + if (codes > 0) codes else ""
    // A key, because what is only an input is not looked at after another page was on top.
    var status by key(s.slot, wrong) { rememberSaveable { mutableStateOf(wrong.isNotEmpty()) } }
    var service by key(s.slot) { rememberSaveable { mutableStateOf(false) } }
    val statusAt = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    CarStage(s, a, taps, level, show) { status = true; scope.launch { withFrameNanos { }; withFrameNanos { }; statusAt.bringIntoView() } } // it may be open already, but out of sight
    Spacer(Modifier.height(8.dp))
    BatteryBar(s, level)
    Message(s)
    car?.low12v()?.let { Card("The 12V battery is low ($it%)", "The car may ignore commands until it has been driven. If it keeps getting low, have the battery checked.") {} }
    if (s.report != null && !s.demo) Card("Kia sent no battery level or range", "Try Refresh from the car, under More. If they are still missing, copy a report and send it to the developer. It has the names of the values Kia sent and small numbers, but nothing about you, your car's ID or where it is.") {
        Button({ a.copyReport(s.report) }) { Text("Copy report") }
    }

    ChargeRow(s, taps) { show(Page.CHARGE) }
    ClimateRow(s, taps) { show(Page.CLIMATE) }
    LockRow(s, taps) { show(Page.LOCK) }
    if (BuildConfig.BETA_FEATURES) SchedulesRow(s, show)

    if (car != null) {
        val bad = issues + listOfNotNull(if (codes == 1) "1 fault code" else if (codes > 1) "$codes fault codes" else null)
        Column(Modifier.bringIntoViewRequester(statusAt)) { FoldSection("Car status", if (bad.isEmpty()) "No problems reported" else bad.joinToString(" · "), if (bad.isEmpty()) null else if (car.open.isNotEmpty() || car.tiresLow || codes > 0 || car.low12v() != null) P.red else P.amber, status, { status = !status }) {
            Fact("Doors, hood and trunk", if (car.open.isEmpty()) "Closed" else car.open.joinToString() + " open", if (car.open.isEmpty()) null else P.red)
            Fact("Tires", if (car.tiresLow) "Low pressure" else "OK", if (car.tiresLow) P.red else null)
            Fact("Cable", if (car.charging) "Charging" else if (car.pluggedIn) "Plugged in" else if (car.cableUnknown) "Unknown" else "Unplugged", null)
            Fact("12V battery", car.battery12v?.takeIf { it > 0 }?.let { "$it%" } ?: "Unknown", car.battery12v?.takeIf { it > 0 }?.let { if (it < V12_RED) P.red else if (it < V12_AMBER) P.amber else null })
            car.preconditioning?.let { Fact("Battery preconditioning", if (it) "On" else "Off", null) }
            car.faultCodes?.let { Fact("Fault codes", "$it", if (it > 0) P.red else null) }
        } }
        val next = car.serviceIn?.let { if (it < 0) "overdue by %,d $unit".format(-it) else "in %,d $unit".format(it) }
        FoldSection("Mileage and service", listOfNotNull(car.odometer?.let { "%,d $unit".format(it) }, next?.let { "service $it" }).joinToString(" · ").ifEmpty { "Unknown" }, if ((car.serviceIn ?: 0) < 0) P.amber else null, service, { service = !service }) {
            Fact("Odometer", car.odometer?.let { "%,d $unit".format(it) } ?: "Unknown", null)
            next?.let { Fact("Next service", it.replaceFirstChar(Char::uppercase), if (car.serviceIn!! < 0) P.amber else null) }
            s.history.efficiency(System.currentTimeMillis())?.let { Fact("Recent efficiency", "About " + s.history.short(it), null) }
        }
    } else Note(if (s.busy) "Loading…" else "No data yet. Tap Refresh.")
    PlainRow("More", "Settings, alerts and updates", P.text) { show(Page.MORE) }
    HorizontalDivider(color = P.line)
    PlainRow("Refresh", "Gets Kia's saved data. Does not wake the car.", P.cyan, !s.busy, a.refresh)
}

@Composable
private fun PlainRow(title: String, sub: String, color: Color, enabled: Boolean = true, tap: () -> Unit) = Column(Modifier.fillMaxWidth().clickable(enabled, role = Role.Button, onClick = tap).padding(vertical = 12.dp)) {
    Text(title, color = color, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    Text(sub, color = P.dim, fontSize = 13.sp)
}
