package io.github.bobdallama.nirodirect

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Duration
import java.time.Instant

class Actions(
    val signIn: (String, String) -> Unit = { _, _ -> }, val setRegion: (Region) -> Unit = {}, val enterPin: (String) -> Unit = {}, val cancelPin: () -> Unit = {}, val sendCode: (Boolean) -> Unit = {}, val verify: (String) -> Unit = {},
    val back: () -> Unit = {}, val askShown: () -> Unit = {}, val copyReport: (String) -> Unit = {}, val donate: () -> Unit = {}, val setPrefs: (Prefs) -> Unit = {}, val rename: (String) -> Unit = {}, val guideShown: () -> Unit = {}, val addWidget: (Boolean) -> Unit = {}, val appSettings: () -> Unit = {}, val choose: (Int) -> Unit = {}, val setColor: (CarColor?) -> Unit = {}, val setYears: (CarYears) -> Unit = {}, val pickPhoto: () -> Unit = {}, val removePhoto: () -> Unit = {},
    val clearCharges: () -> Unit = {}, val clearLog: () -> Unit = {}, val saveLog: () -> Unit = {}, val openLink: (String) -> Unit = {}, val demo: () -> Unit = {}, val refresh: () -> Unit = {}, val run: (Command) -> Unit = {},
    val setTemp: (Int) -> Unit = {}, val setMinutes: (Int) -> Unit = {}, val signOut: () -> Unit = {},
    val setExtras: (Extras) -> Unit = {}, val startPreset: (Preset) -> Unit = {}, val setAuto: (AutoClimate) -> Unit = {}, val startAuto: () -> Unit = {}, val dropAuto: () -> Unit = {}, val savePreset: (String) -> Unit = {}, val deletePreset: (Preset) -> Unit = {},
    val pickLimits: (Int?, Int?) -> Unit = { _, _ -> },
    val getUpdate: (Update) -> Unit = {}, val checkForUpdates: () -> Unit = {}, val setBetas: (Boolean) -> Unit = {}, val setNotify: (Boolean) -> Unit = {}, val setAlert: (Alert, Boolean) -> Unit = { _, _ -> }, val setTried: (Check, Boolean?) -> Unit = { _, _ -> },
)

internal class Palette(val bg: Color, val text: Color, val dim: Color, val line: Color, val green: Color, val amber: Color, val red: Color, val cyan: Color)

// The iPhone version's colors.
internal val Dark = Palette(Color(0xFF1C1C1E), Color(0xFFF2F2F7), Color(0xFF8E939C), Color(0xFF48484A), Color(0xFF5FD38D), Color(0xFFFFA046), Color(0xFFFF5D5D), Color(0xFF2BB8D6))
internal val Light = Palette(Color(0xFFF2F2F7), Color(0xFF1C1C1E), Color(0xFF63666E), Color(0xFFC6C6C8), Color(0xFF187A43), Color(0xFFA85800), Color(0xFFD92D2D), Color(0xFF14758C))
internal val LocalPalette = staticCompositionLocalOf { Dark }
internal val P @Composable get() = LocalPalette.current

@Composable
fun NiroApp(s: UiState, a: Actions, dark: Boolean = isSystemInDarkTheme()) {
    val p = if (dark) Dark else Light
    val scheme = if (dark) darkColorScheme(primary = p.cyan, onPrimary = p.bg, background = p.bg, surface = p.bg, onSurface = p.text, onBackground = p.text)
    else lightColorScheme(primary = p.cyan, onPrimary = Color.White, background = p.bg, surface = p.bg, onSurface = p.text, onBackground = p.text)
    CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(scheme) {
            var page by rememberSaveable { mutableStateOf(Page.MAIN) }
            LaunchedEffect(s.asked, s.screen) { page = Page.MAIN } // a widget button or signing out goes back to the main screen
            LaunchedEffect(s.showGuide) { if (s.showGuide) { page = Page.GUIDE; a.guideShown() } }
            val main = rememberScrollState() // stays where it was while another page is open
            val back = { page = Page.MAIN }
            BackHandler(page != Page.MAIN) { page = if (page == Page.PLANS) Page.RATES else Page.MAIN }
            Column(Modifier.fillMaxSize().background(p.bg).safeDrawingPadding().verticalScroll(if (page != Page.MAIN) key(page) { rememberScrollState() } else main).padding(horizontal = 16.dp, vertical = 12.dp)) {
                when (s.screen) {
                    Screen.SIGN_IN -> SignInScreen(s, a)
                    Screen.SEND_CODE -> SendCodeScreen(s, a)
                    Screen.ENTER_CODE -> EnterCodeScreen(s, a)
                    Screen.HOME -> when {
                        page == Page.NEWS -> NewsScreen(s, a, back)
                        page == Page.GUIDE -> GuideScreen(s, a, back)
                        page == Page.CHARGES -> ChargesScreen(s, a, { page = it }, back)
                        page == Page.AUTO -> AutoScreen(s, a, back)
                        page == Page.RATES -> RatesScreen(s, a, { page = it }, back)
                        page == Page.PLANS -> PlansScreen(s, a) { page = Page.RATES }
                        page == Page.BATTERY -> BatteryScreen(s, a, back)
                        s.pinFor != null -> PinScreen(s.pinFor, s.who, a)
                        else -> HomeScreen(s, a) { page = it }
                    }
                }
            }
        }
    }
}

internal enum class Page { MAIN, NEWS, GUIDE, CHARGES, BATTERY, RATES, PLANS, AUTO }

// ---------- Sign-in ----------

@Composable
private fun SignInScreen(s: UiState, a: Actions) {
    var user by rememberSaveable { mutableStateOf("") }
    var pass by remember { mutableStateOf("") } // not saved with the screen, so it is never written to disk unprotected
    UpdateCard(s, a)
    Logo()
    Note("Use the same email and password as the ${if (s.region == Region.CANADA) "Kia Connect" else "Kia Access"} app. They are encrypted, stay on this phone and are sent only to Kia.")
    Row(Modifier.padding(top = 12.dp, bottom = 4.dp), Arrangement.spacedBy(8.dp)) {
        Region.entries.forEach { r -> FilterChip(s.region == r, { a.setRegion(r) }, { Text(r.label) }, enabled = !s.busy,
            colors = FilterChipDefaults.filterChipColors(labelColor = P.text, selectedContainerColor = P.cyan, selectedLabelColor = P.bg)) }
    }
    if (s.region == Region.CANADA) { Note("Commands for Canada are new. The app asks for your Kia PIN the first time you use one."); Spacer(Modifier.height(8.dp)) }
    OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), label = { Text("Email") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(pass, { pass = it }, Modifier.fillMaxWidth(), label = { Text("Password") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
    Message(s)
    Button({ a.signIn(user, pass) }, Modifier.fillMaxWidth(), enabled = !s.busy && user.isNotBlank() && pass.isNotEmpty()) { Text("Sign in") }
    TextButton(a.demo, Modifier.fillMaxWidth(), enabled = !s.busy) { Text("Look around with a made-up car") }
    Note("Unofficial, and not connected with Kia. US and Canadian accounts only.")
}

@Composable
private fun SendCodeScreen(s: UiState, a: Actions) {
    Title("Kia sends a one-time code")
    Note("Where should it go?")
    Message(s)
    val c = s.code
    if (c == null || c.phone.isNotEmpty() || c.email.isEmpty())
        Button({ a.sendCode(true) }, Modifier.fillMaxWidth(), enabled = !s.busy) { Text(("Text message " + c?.phone.orEmpty()).trim()) }
    if (c == null || c.email.isNotEmpty() || c.phone.isEmpty())
        Button({ a.sendCode(false) }, Modifier.fillMaxWidth(), enabled = !s.busy) { Text(("Email " + c?.email.orEmpty()).trim()) }
    TextButton(a.back, enabled = !s.busy) { Text("Cancel") }
}

@Composable
private fun EnterCodeScreen(s: UiState, a: Actions) {
    var code by remember { mutableStateOf("") }
    Title("Enter the code")
    Note("Type the code Kia just sent.")
    Spacer(Modifier.height(12.dp))
    OutlinedTextField(code, { code = it }, Modifier.fillMaxWidth(), label = { Text("Code") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    Message(s)
    Button({ a.verify(code) }, Modifier.fillMaxWidth(), enabled = !s.busy && code.isNotBlank()) { Text("Verify") }
    TextButton(a.back, enabled = !s.busy) { Text("Cancel") }
}

// ---------- Home ----------

private class Ask(val title: String, val text: String, val button: String, val command: Command, val preset: Preset? = null)

internal const val SLOW_NOTE = "Kia can take 10 to 30 seconds to act."

@Composable
private fun ColumnScope.HomeScreen(s: UiState, a: Actions, show: (Page) -> Unit) {
    val car = s.car
    var ask by remember(s.slot) { mutableStateOf<Ask?>(null) } // a question about one car goes away with it
    var confirmSignOut by remember { mutableStateOf(false) }
    val can = !s.busy && car != null
    val unit = if (car?.km == true) "km" else "mi"

    fun askClimate() = Ask("Start climate at ${s.prefs.degrees.text(s.temp, s.region)}?", "Runs for ${s.minutes} minutes from the main battery. ${s.extras.text().let { if (it.isEmpty()) "" else "With: $it. " }}$SLOW_NOTE", "Start", Command.CLIMATE_ON)

    // A widget button opened the app. Wait for fresh data, then ask.
    LaunchedEffect(s.asked, s.busy) {
        val q = s.asked ?: return@LaunchedEffect
        if (s.busy) return@LaunchedEffect
        if (q.slot != s.slot && s.cars.any { it.slot == q.slot }) { a.choose(q.slot); return@LaunchedEffect } // comes back here once that car is loaded
        a.askShown()
        val c = q.command
        if (car != null && q.slot == s.slot) when (c) {
            Command.LOCK -> ask = Ask("Lock the car?", SLOW_NOTE, "Lock", c)
            Command.UNLOCK -> a.run(c) // asks for a fingerprint, face or the phone's PIN
            Command.CLIMATE_ON -> ask = askClimate()
            Command.CLIMATE_OFF -> ask = Ask("Stop climate?", SLOW_NOTE, "Stop", c)
            else -> {}
        }
    }

    UpdateCard(s, a)
    if (s.notify == null && !s.demo && s.update == null) Card("Get a notification when there is a new version?", "The app would check GitHub about once a day. It doesn't contact Kia or the car.") {
        TextButton({ a.setNotify(false) }) { Text("No thanks") }
        Button({ a.setNotify(true) }) { Text("Notify me") }
    }
    if (s.demo) Text("MADE-UP CAR", color = P.amber, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    Row(verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            if (s.cars.size > 1 || (s.cars.isNotEmpty() && s.cars.none { it.slot == s.slot })) CarSwitch(s, a)
            else Text(s.carName, color = P.text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text(car?.range?.let { "$it $unit range" } ?: "Range unknown", color = P.dim, fontSize = 15.sp)
        }
        val soc = car?.soc
        Text(if (soc != null) "$soc%" else "--", color = when { soc == null -> P.dim; soc <= 15 -> P.red; soc <= 30 -> P.amber; else -> P.green }, fontSize = 48.sp, fontWeight = FontWeight.Bold)
    }
    CarPicture(s.look, s.slot, Modifier.fillMaxWidth().height(170.dp).padding(horizontal = 24.dp))
    LinearProgressIndicator({ (car?.soc ?: 0) / 100f }, Modifier.fillMaxWidth().height(8.dp), color = P.green, trackColor = P.line, drawStopIndicator = {})
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.SpaceBetween) {
        Text(ago(car?.updated), color = P.dim, fontSize = 12.sp)
        car?.limitNow()?.let { Text("Limit $it%", color = P.dim, fontSize = 12.sp) }
    }
    Message(s)
    car?.low12v()?.let { Card("The 12V battery is low ($it%)", "The car may ignore commands until it has been driven. If it keeps getting low, have the battery checked.") {} }
    if (s.report != null && !s.demo) Card("Kia sent no battery level or range", "Try Refresh from the car, under Options. If they are still missing, copy a report and send it to the developer. It has the names of the values Kia sent and small numbers, but nothing about you, your car's ID or where it is.") {
        Button({ a.copyReport(s.report) }) { Text("Copy report") }
    }

    val locked = car?.locked
    Tile("Lock", when (locked) { true -> "Locked"; false -> "Unlocked"; null -> "Unknown" }, when (locked) { true -> P.green; false -> P.red; null -> P.dim }, can,
        if (locked == false) "Lock" else "Unlock") { a.run(if (locked == false) Command.LOCK else Command.UNLOCK) }
    val clim = car?.climateOn == true
    Tile("Climate", (if (clim) "On" else "Off") + (s.outside?.let { " · " + s.prefs.degrees.outside(it) } ?: ""), P.amber, can, if (clim) "Stop" else "Start") {
        if (clim) a.run(Command.CLIMATE_OFF)
        else ask = askClimate()
    }
    if (!clim) {
        Stepper("Temperature", s.prefs.degrees.text(s.temp, s.region), s.temp > s.region.temps.first, s.temp < s.region.temps.last) { a.setTemp(s.temp + it) }
        Stepper("Run time", "${s.minutes} min", s.minutes > RUN_RANGE.first, s.minutes < RUN_RANGE.last) { a.setMinutes(s.minutes + it) }
        ExtrasPicker(s, a)
        AutoRow(s, a, can, show)
        Presets(s, a, can) { p -> ask = Ask("Start ${p.name}?", "${p.text(s)}. Runs from the main battery. $SLOW_NOTE", "Start", Command.CLIMATE_ON, p) }
    }
    val chg = car?.charging == true
    Tile("Charge", when { chg -> listOfNotNull("Charging", car?.chargeLevel()?.let { "Level $it" }, car?.chargeKw?.takeIf { it > 0 }?.let { "%.1f kW".format(it) }, car?.timeLeft()).joinToString(" · "); car?.pluggedIn == true -> "Plugged in"; else -> "Unplugged" },
        P.cyan, can && (chg || car?.pluggedIn == true || s.demo), if (chg) "Stop" else "Start") {
        ask = if (chg) Ask("Stop charging?", "This wakes the car.", "Stop", Command.CHARGE_OFF) else Ask("Start charging?", s.prefs.rates().let { if (it.on && !it.lowAt(Instant.now())) "Your low rate starts at ${clock(it.from)}, so this costs more now. " else "" } + "This wakes the car and ignores any low-rate schedule.", "Start", Command.CHARGE_ON)
    }

    if (car != null) {
        Section("Charge limits")
        Limit("Home charger (AC)", car.limitAc, s.pickAc) { a.pickLimits(it, s.pickDc ?: car.limitDc) }
        Limit("Fast charger (DC)", car.limitDc, s.pickDc) { a.pickLimits(s.pickAc ?: car.limitAc, it) }
        if (s.pickAc != null || s.pickDc != null)
            Button({ a.run(Command.LIMITS) }, Modifier.fillMaxWidth(), enabled = can && (s.pickAc ?: car.limitAc) != null && (s.pickDc ?: car.limitDc) != null) { Text("Save limits to the car") }
        LowRateLink(s, show)

        Section("History")
        HistoryLinks(s, show)

        Section("Location")
        val maps = if (s.prefs.maps == MapsApp.PHONE) "your maps app" else s.prefs.maps.label
        Tile("Find my car", if (s.region == Region.CANADA) "Asks Kia where it is, then opens $maps" else if (car.spot == null && !s.demo) "Kia has no position right now" else "Opens $maps", P.cyan, can, "Find") { a.run(Command.FIND) }
    }

    Section("Car status")
    if (car != null) {
        Fact("Doors, hood and trunk", if (car.open.isEmpty()) "Closed" else car.open.joinToString() + " open", if (car.open.isEmpty()) null else P.amber)
        Fact("Tires", if (car.tiresLow) "Low pressure" else "OK", if (car.tiresLow) P.red else null)
        Fact("12V battery", car.battery12v?.let { "$it%" } ?: "Unknown", car.battery12v?.let { if (it < V12_RED) P.red else if (it < V12_AMBER) P.amber else null })
        car.faultCodes?.let { Fact("Fault codes", "$it", if (it > 0) P.red else null) }
        Fact("Odometer", car.odometer?.let { "%,d $unit".format(it) } ?: "Unknown", null)
        car.serviceIn?.let { Fact("Next service", if (it < 0) "Overdue by %,d $unit".format(-it) else "In %,d $unit".format(it), if (it < 0) P.amber else null) }
    } else Note(if (s.busy) "Loading…" else "No data yet. Tap Refresh.")

    Section("Coming later")
    Text("Calendar climate", Modifier.padding(vertical = 7.dp), color = P.dim, fontSize = 15.sp)

    Section("Options")
    TextButton(a.refresh, enabled = !s.busy) { Text("Refresh from Kia") }
    TextButton({ ask = Ask("Refresh from the car?", "This wakes the car and uses a little of the 12V battery.", "Refresh", Command.WAKE) }, enabled = !s.busy) { Text("Refresh from the car") }
    if (!s.demo) NameEditor(s, a)
    PicturePicker(s, a)
    Pick("Temperature", Degrees.entries, s.prefs.degrees, { it.label }) { a.setPrefs(s.prefs.copy(degrees = it)) }
    Pick("Widgets", WidgetLook.entries, s.prefs.look, { it.label }) { a.setPrefs(s.prefs.copy(look = it)) }
    Pick("Maps app", MapsApp.entries, s.prefs.maps, { it.label }) { a.setPrefs(s.prefs.copy(maps = it)) }
    if (s.region == Region.US) Box(Modifier.padding(horizontal = 12.dp)) {
        Toggle("Outside temperature", "Shows the weather at the car. Sends its position, rounded to about half a mile, to Open-Meteo when you open the app.", s.prefs.weather) { a.setPrefs(s.prefs.copy(weather = it)) }
    }
    TextButton({ show(Page.GUIDE) }) { Text("Setup guide") }
    TextButton({ confirmSignOut = true }, enabled = !s.busy) { Text(if (s.demo) "Leave the made-up car" else "Sign out", color = P.red) }

    if (!s.demo) {
        Section("Car alerts")
        Toggle("Charging finished", "Also if it stops early while plugged in", Alert.CHARGED in s.alerts) { a.setAlert(Alert.CHARGED, it) }
        Toggle("Left unlocked", "After about 20 minutes parked. It can be wrong if you locked the car and Kia hasn't heard yet.", Alert.UNLOCKED in s.alerts) { a.setAlert(Alert.UNLOCKED, it) }
        Toggle("Low 12V battery", "Below $V12_RED%, when the car may stop answering", Alert.LOW_12V in s.alerts) { a.setAlert(Alert.LOW_12V, it) }
        Note("The app looks at Kia's saved data about every half hour, so alerts can be late. This never wakes the car.")
    }

    Section("App updates")
    Toggle("Update notifications", "Checks GitHub about once a day", s.notify == true, a.setNotify)
    Toggle("Beta updates", "New features sooner, with less testing. If you turn this off on a beta, you stay on it until the next regular version.", s.betas, a.setBetas)
    TextButton({ show(Page.NEWS) }) { Text("What's new") }
    TextButton(a.checkForUpdates) { Text("Check for updates") }
    if (s.updateNote.isNotEmpty()) Note(s.updateNote)
    Text("Version ${Updates.installed}", Modifier.padding(top = 8.dp), color = P.dim, fontSize = 12.sp)

    Donate(a)

    AutoQuestion(s, a)
    ask?.let { q ->
        AlertDialog({ ask = null }, { TextButton({ ask = null; if (q.preset != null) a.startPreset(q.preset) else a.run(q.command) }) { Text(q.button) } },
            dismissButton = { TextButton({ ask = null }) { Text("Cancel") } }, title = { Text(s.who + q.title) }, text = { Text(q.text + car.warning12v()) })
    }
    if (confirmSignOut) AlertDialog({ confirmSignOut = false }, { TextButton({ confirmSignOut = false; a.signOut() }) { Text(if (s.demo) "Leave" else "Sign out") } },
        dismissButton = { TextButton({ confirmSignOut = false }) { Text("Cancel") } }, title = { Text(if (s.demo) "Leave the made-up car?" else "Sign out?") },
        text = { Text(if (s.demo) "You go back to the sign-in screen." else "This deletes your Kia login from this phone.") })
}

@Composable
internal fun <T> Pick(label: String, all: List<T>, on: T, name: (T) -> String, pick: (T) -> Unit) = Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
    Text(label, color = P.cyan, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        all.forEach { x -> FilterChip(x == on, { pick(x) }, { Text(name(x)) }, Modifier.semantics { contentDescription = "$label: ${name(x)}" },
            colors = FilterChipDefaults.filterChipColors(labelColor = P.text, selectedContainerColor = P.cyan, selectedLabelColor = P.bg)) }
    }
}

@Composable
private fun NameEditor(s: UiState, a: Actions) {
    var open by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable(s.slot, open) { mutableStateOf(s.carName) }
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Close" else "Open") { open = !open }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Car name", color = P.cyan, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Note(s.carName)
        }
        Text(if (open) "▾" else "▸", Modifier.clearAndSetSemantics { }, color = P.dim, fontSize = 26.sp)
    }
    if (open) Column(Modifier.padding(horizontal = 12.dp)) {
        OutlinedTextField(name, { name = it.take(24) }, Modifier.fillMaxWidth(), label = { Text("Your name for the car") }, singleLine = true)
        Note("Shown in the app, on widgets and in alerts. Leave it empty for the name from Kia.")
        Button({ a.rename(name); open = false }, Modifier.padding(vertical = 8.dp), enabled = !s.busy) { Text("Save name") }
    }
}

@Composable
private fun CarSwitch(s: UiState, a: Actions) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.padding(end = 8.dp, bottom = 4.dp)) {
        Row(Modifier.clip(RoundedCornerShape(24.dp)).background(P.line.copy(alpha = 0.45f)).clickable(!s.busy, onClickLabel = "Switch car", role = Role.Button) { open = true }
            .heightIn(min = 48.dp).padding(start = 14.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(s.carName, Modifier.weight(1f, fill = false), color = P.text, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("▾", Modifier.padding(start = 8.dp).clearAndSetSemantics { }, color = if (s.busy) P.dim else P.cyan, fontSize = 24.sp)
        }
        DropdownMenu(open && !s.busy, { open = false }, shape = RoundedCornerShape(14.dp), containerColor = P.bg, border = BorderStroke(1.dp, P.line)) {
            s.cars.forEach { c -> CarRow(c, c.slot == s.slot) { open = false; a.choose(c.slot) } }
        }
    }
}

@Composable
private fun CarRow(c: Car, on: Boolean, pick: () -> Unit) = DropdownMenuItem({
    Column(Modifier.padding(vertical = 6.dp)) {
        Text(c.name, color = P.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        if (c.detail.isNotEmpty()) Note(c.detail)
    }
}, pick, Modifier.widthIn(min = 220.dp).semantics { selected = on }, trailingIcon = { if (on) Text("✓", color = P.green, fontSize = 20.sp) })

/** For a new widget. */
@Composable
fun ChooseCar(cars: List<Car>, pick: (Int) -> Unit, dark: Boolean = isSystemInDarkTheme()) = CompositionLocalProvider(LocalPalette provides if (dark) Dark else Light) {
    MaterialTheme(if (dark) darkColorScheme() else lightColorScheme()) {
        Column(Modifier.fillMaxSize().background(P.bg).verticalScroll(rememberScrollState()).safeDrawingPadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Title("Which car is this widget for?")
            cars.forEach { c -> HorizontalDivider(color = P.line); CarRow(c, false) { pick(c.slot) } }
        }
    }
}

/** The same button as in the README. */
@Composable
private fun ColumnScope.Donate(a: Actions) {
    Button(a.donate, Modifier.padding(top = 28.dp).align(Alignment.CenterHorizontally).heightIn(min = 48.dp), colors = ButtonDefaults.buttonColors(Color(0xFF1F6FEB), Color.White)) { Text("Buy me a Ko-fi 🙂", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
    Text("Please don't feel you have to. Every feature works the same either way.", Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 12.dp), color = P.dim, fontSize = 12.sp, textAlign = TextAlign.Center)
}

@Composable
private fun ColumnScope.NewsScreen(s: UiState, a: Actions, back: () -> Unit) {
    TextButton(back) { Text("‹ Back") }
    Text("What's new", Modifier.padding(vertical = 4.dp).semantics { heading() }, color = P.text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
    if (Updates.installed.beta != null && !s.demo) TestList(s, a)
    NEWS.forEach { n ->
        val here = n.version.compareTo(Updates.installed) == 0
        Row(Modifier.padding(top = 18.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(n.version.toString(), color = P.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            if (here) Text("Installed", Modifier.padding(start = 10.dp), color = P.green, fontSize = 13.sp)
        }
        n.changes.forEach { Text("• $it", Modifier.padding(vertical = 2.dp), color = if (here) P.text else P.dim, fontSize = 15.sp) }
    }
    Donate(a)
    // The license of the photo asks for this.
    Note("The pictures of the 2023 and later Niro EV are made from a photo by Harvey Bold, under CC BY 4.0. It was cut out, flipped, recolored and made smaller, the windows were darkened and the license plates removed.")
    Row { TextButton({ a.openLink(PHOTO_PAGE) }) { Text("See the photo") }; TextButton({ a.openLink(PHOTO_LICENSE) }) { Text("See the license") } }
}

const val PHOTO_PAGE = "https://commons.wikimedia.org/wiki/File:2023_KIA_Niro_3_EV_-_68kWh_(201PS)_Electric_-_Infra_Red_-_04-2024,_Front.jpg"
const val PHOTO_LICENSE = "https://creativecommons.org/licenses/by/4.0/"

@Composable
private fun GuideScreen(s: UiState, a: Actions, back: () -> Unit) {
    TextButton(back) { Text("‹ Back") }
    Text("Setup guide", Modifier.padding(vertical = 4.dp).semantics { heading() }, color = P.text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
    Note("You're ready to go. Everything here is optional, and you can come back to it under Options.")
    Step("Add a widget", "Battery, range and lock on your home screen. The wide one also has buttons.") {
        OutlinedButton({ a.addWidget(false) }) { Text("Add small") }
        OutlinedButton({ a.addWidget(true) }) { Text("Add wide") }
    }
    Step("Make it yours", "Pick your car's name and picture under Options, or use your own photo. You can also choose °F or °C, and light or dark widgets.")
    Step("Get alerts", "Under Car alerts, turn on a notification for when charging finishes, when the car may have been left unlocked, or when the 12V battery is low.")
    Step("Save your climate settings", "Set the temperature, seats and defrost the way you like, then tap New preset. After that, one tap starts them.")
    Step("Unlocking", "The app always asks for your fingerprint, face or phone PIN, so your phone needs a screen lock.")
    if (s.region == Region.CANADA) Step("Your Kia PIN", "Kia Canada needs it for commands. The app asks the first time, and keeps it encrypted on this phone.")
    Step("If widgets or alerts are late", "Some phones stop apps in the background to save battery. In Android's settings for this app, under Battery, choose Unrestricted.") {
        OutlinedButton(a.appSettings) { Text("Open settings") }
    }
}

@Composable
private fun Step(title: String, text: String, buttons: (@Composable RowScope.() -> Unit)? = null) = Column(Modifier.fillMaxWidth().padding(top = 18.dp)) {
    Text(title, color = P.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
    Note(text)
    if (buttons != null) Row(Modifier.padding(top = 6.dp), Arrangement.spacedBy(8.dp), content = buttons)
}

@Composable
private fun PinScreen(c: Command, who: String, a: Actions) {
    var pin by remember { mutableStateOf("") } // never written to disk unprotected
    Title("Enter your Kia PIN")
    if (who.isNotEmpty()) Text(who + c.doing, Modifier.padding(bottom = 6.dp), color = P.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    Note("Kia Canada needs it before ${c.doing.lowercase()}. It's the same PIN you use in the Kia Connect app. It is encrypted, stays on this phone and is sent only to Kia.")
    Spacer(Modifier.height(12.dp))
    OutlinedTextField(pin, { v -> pin = v.filter(Char::isDigit) }, Modifier.fillMaxWidth(), label = { Text("PIN") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
    Spacer(Modifier.height(16.dp))
    Button({ a.enterPin(pin) }, Modifier.fillMaxWidth(), enabled = pin.length >= 4) { Text("Continue") }
    TextButton(a.cancelPin) { Text("Cancel") }
}

fun ago(t: Instant?, now: Instant = Instant.now()): String {
    val m = Duration.between(t ?: return "Update time unknown", now).toMinutes()
    return when { m < 1 -> "Updated just now"; m < 60 -> "Updated $m min ago"; m < 1440 -> "Updated ${m / 60} hr ago"; m < 2880 -> "Updated 1 day ago"; else -> "Updated ${m / 1440} days ago" }
}

// ---------- Climate settings, presets and limits ----------

private fun Preset.text(s: UiState) = listOf(s.prefs.degrees.text(temp, s.region), "$minutes min", extras.text()).filter { it.isNotEmpty() }.joinToString(" · ")

@Composable
private fun ExtrasPicker(s: UiState, a: Actions) {
    var open by rememberSaveable { mutableStateOf(false) }
    val e = s.extras
    Fold("Seats, wheel and defrost", e.text().ifEmpty { "All off" }, open) { open = !open }
    if (!open) return
    Column(Modifier.padding(start = 30.dp)) {
        Toggle("Defrost", null, e.defrost) { a.setExtras(e.copy(defrost = it)) }
        Toggle("Rear defrost", null, e.rear) { a.setExtras(e.copy(rear = it)) }
        Toggle(if (s.region == Region.CANADA) "Heated wheel" else "Heated wheel and mirrors", null, e.wheel) { a.setExtras(e.copy(wheel = it)) }
        SeatRow("Driver seat", e.driver) { a.setExtras(e.copy(driver = it)) }
        SeatRow("Passenger seat", e.passenger) { a.setExtras(e.copy(passenger = it)) }
        Note("Seats run on high. If your car doesn't have one of these, leave it off, because the car may refuse to start climate.")
    }
}

@Composable
private fun SeatRow(label: String, seat: Seat, pick: (Seat) -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Text(label, Modifier.weight(1f), color = P.text, fontSize = 15.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Seat.entries.forEach { x -> FilterChip(seat == x, { pick(x) }, { Text(x.label) }, Modifier.semantics { contentDescription = "$label: ${x.label}" },
            colors = FilterChipDefaults.filterChipColors(labelColor = P.text, selectedContainerColor = P.cyan, selectedLabelColor = P.bg)) }
    }
}

@Composable
private fun Presets(s: UiState, a: Actions, can: Boolean, start: (Preset) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    s.presets.forEach { p ->
        Row(Modifier.fillMaxWidth().padding(start = 30.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text(p.name, color = P.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Note(p.text(s))
            }
            if (open) TextButton({ a.deletePreset(p) }, Modifier.semantics { contentDescription = "Delete ${p.name}" }) { Text("Delete", color = P.red) }
            else TextButton({ start(p) }, Modifier.semantics { contentDescription = "Start ${p.name}" }, enabled = can) { Text("Start") }
        }
    }
    Fold(if (s.presets.isEmpty()) "New preset" else "Edit presets", "Saves the settings above under a name", open) { open = !open }
    if (!open) return
    val room = s.presets.size < MAX_PRESETS || s.presets.any { it.name.equals(name.trim(), ignoreCase = true) }
    Column(Modifier.padding(start = 30.dp)) {
        OutlinedTextField(name, { name = it.take(24) }, Modifier.fillMaxWidth(), label = { Text("Name, such as Winter") }, singleLine = true)
        if (!room) Note("You can keep up to $MAX_PRESETS presets.")
        else if (s.presets.isNotEmpty()) Note("Use a name you already have to replace that preset.")
        Button({ a.savePreset(name); name = ""; open = false }, Modifier.padding(top = 8.dp), enabled = name.isNotBlank() && room) { Text("Save preset") }
    }
}

/** [now] is the car's limit and [picked] one that is not saved yet. */
@Composable
private fun Limit(label: String, now: Int?, picked: Int?, pick: (Int) -> Unit) {
    val v = picked ?: now
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = P.text, fontSize = 15.sp)
        TextButton({ pick(LIMITS.lastOrNull { it < (v ?: 90) } ?: LIMITS.first()) }, Modifier.semantics { contentDescription = "Lower $label" }, enabled = v == null || v > LIMITS.first()) { Text("−", fontSize = 20.sp) }
        Text(v?.let { "$it%" } ?: "--", color = P.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        TextButton({ pick(LIMITS.firstOrNull { it > (v ?: 70) } ?: LIMITS.last()) }, Modifier.semantics { contentDescription = "Raise $label" }, enabled = v == null || v < LIMITS.last()) { Text("+", fontSize = 20.sp) }
    }
    LinearProgressIndicator({ (v ?: 0) / 100f }, Modifier.fillMaxWidth().height(8.dp), color = if (picked != null) P.amber else P.cyan, trackColor = P.line, drawStopIndicator = {})
    Text(if (picked != null) "Not saved yet. The car has ${now?.let { "$it%" } ?: "no limit reported"}" else "", Modifier.padding(top = 4.dp, bottom = 6.dp), color = P.dim, fontSize = 12.sp)
}

// ---------- Pieces ----------

@Composable
private fun UpdateCard(s: UiState, a: Actions) {
    val u = s.update ?: return
    Card("Niro Direct ${u.version} is available", listOf(u.notes, "Your browser downloads it. Open the file to install it over this version. Your sign-in stays.").filter { it.isNotEmpty() }.joinToString("\n\n")) {
        Button({ a.getUpdate(u) }) { Text("Download") }
    }
}

@Composable
private fun Card(title: String, text: String, buttons: @Composable RowScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp).clip(RoundedCornerShape(12.dp)).background(P.line.copy(alpha = 0.45f)).padding(14.dp)) {
        Text(title, color = P.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text(text, Modifier.padding(vertical = 6.dp), color = P.text, fontSize = 14.sp)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.End), content = buttons)
    }

/** A row that opens and closes the settings below it. */
@Composable
private fun Fold(title: String, sub: String, open: Boolean, tap: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Close" else "Open", onClick = tap).padding(start = 30.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = P.text, fontSize = 15.sp)
            Note(sub)
        }
        Text(if (open) "▾" else "▸", Modifier.padding(horizontal = 12.dp).clearAndSetSemantics { }, color = P.dim, fontSize = 26.sp)
    }

@Composable
internal fun Toggle(label: String, sub: String?, on: Boolean, change: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = change).heightIn(min = 48.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, color = P.text, fontSize = 15.sp)
            if (sub != null) Note(sub)
        }
        Switch(on, null)
    }


@Composable private fun Title(t: String) = Text(t, Modifier.padding(top = 24.dp, bottom = 8.dp), color = P.text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
// The name is two pictures of the same size, so NIRO can be dark on light screens.
@Composable
private fun Logo() = Box(Modifier.padding(top = 24.dp, bottom = 16.dp).widthIn(max = 320.dp).fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = "Niro Direct"; heading() }) {
    Image(painterResource(R.drawable.logo_direct), null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth, colorFilter = ColorFilter.tint(P.cyan))
    Image(painterResource(R.drawable.logo_niro), null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth, colorFilter = ColorFilter.tint(P.text))
}
@Composable internal fun Note(t: String) = Text(t, color = P.dim, fontSize = 14.sp)

@Composable
private fun Message(s: UiState) = Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    if (s.busy) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)) }
    Text(s.message, color = if (s.isError) P.red else P.text, fontSize = 14.sp)
}

@Composable
internal fun Section(t: String) {
    Text(t, Modifier.padding(top = 22.dp, bottom = 8.dp), color = P.text, fontSize = 21.sp, fontWeight = FontWeight.Bold)
    HorizontalDivider(color = P.line)
}

@Composable
internal fun Fact(label: String, value: String, color: Color?) = Row(Modifier.fillMaxWidth().padding(vertical = 9.dp)) {
    Text(label, Modifier.weight(1f), color = P.dim, fontSize = 15.sp)
    Text(value, color = color ?: P.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun Tile(title: String, sub: String, color: Color, enabled: Boolean, button: String, onTap: () -> Unit) =
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(14.dp).clip(CircleShape).background(color))
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            Text(title, color = P.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text(sub, color = P.dim, fontSize = 14.sp)
        }
        OutlinedButton(onTap, Modifier.widthIn(min = 96.dp).semantics { contentDescription = "$button, $title" }, enabled = enabled) { Text(button) }
    }

@Composable
internal fun Stepper(label: String, value: String, down: Boolean, up: Boolean, change: (Int) -> Unit) =
    Row(Modifier.fillMaxWidth().padding(start = 30.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = P.dim, fontSize = 15.sp)
        TextButton({ change(-1) }, Modifier.semantics { contentDescription = "Lower $label" }, enabled = down) { Text("−", fontSize = 20.sp) }
        Text(value, color = P.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        TextButton({ change(1) }, Modifier.semantics { contentDescription = "Raise $label" }, enabled = up) { Text("+", fontSize = 20.sp) }
    }
