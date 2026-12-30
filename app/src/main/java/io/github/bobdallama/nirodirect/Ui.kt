package io.github.bobdallama.nirodirect

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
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
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Duration
import java.time.Instant

class Actions(
    val openConnections: () -> Unit = {}, val cancelConnections: () -> Unit = {}, val chooseConnection: (AccountConnection) -> Unit = {},
    val connectPleos: (String, String, Boolean) -> Unit = { _, _, _ -> }, val connectSavedPleos: () -> Unit = {}, val choosePleosVehicle: (String) -> Unit = {},
    val refreshPleos: () -> Unit = {}, val forgetPleos: () -> Unit = {}, val pleosMiles: (Boolean) -> Unit = {},
    val signIn: (String, String) -> Unit = { _, _ -> }, val setRegion: (Region) -> Unit = {}, val enterPin: (String) -> Unit = {}, val cancelPin: () -> Unit = {}, val sendCode: (Boolean) -> Unit = {}, val verify: (String) -> Unit = {},
    val back: () -> Unit = {}, val askShown: () -> Unit = {}, val copyReport: (String) -> Unit = {}, val donate: () -> Unit = {}, val setPrefs: (Prefs) -> Unit = {}, val rename: (String) -> Unit = {}, val guideShown: () -> Unit = {}, val addWidget: (Boolean) -> Unit = {}, val appSettings: () -> Unit = {}, val choose: (Int) -> Unit = {}, val setColor: (CarColor?) -> Unit = {}, val setYears: (CarYears) -> Unit = {}, val pickPhoto: () -> Unit = {}, val removePhoto: () -> Unit = {},
    val confirmDriveTime: (String, String) -> Unit = { _, _ -> },
    val saveDriveTimes: (String, String) -> Unit = { _, _ -> }, val removeDriveTimes: () -> Unit = {}, val refreshDriveTimes: () -> Unit = {},
    val saveCarHome: () -> Unit = {}, val savePhoneHome: () -> Unit = {},
    val setSessionCharger: (Int, Long, SessionCharger) -> Unit = { _, _, _ -> },
    val setChargeCost: (Int, Long, FastPrice?, Double?) -> Unit = { _, _, _, _ -> },
    val clearCharges: () -> Unit = {}, val clearLog: () -> Unit = {}, val saveLog: () -> Unit = {}, val openLink: (String) -> Unit = {}, val demo: () -> Unit = {}, val refresh: () -> Unit = {}, val run: (Command) -> Unit = {},
    val setTemp: (Int) -> Unit = {}, val setMinutes: (Int) -> Unit = {}, val signOut: () -> Unit = {},
    val setExtras: (Extras) -> Unit = {}, val startPreset: (Preset) -> Unit = {}, val pickPack: (Double?) -> Unit = {}, val setPreheat: (Preheat) -> Unit = {}, val allowAlarms: () -> Unit = {}, val setAuto: (AutoClimate) -> Unit = {}, val startAuto: () -> Unit = {}, val dropAuto: () -> Unit = {}, val savePreset: (String) -> Unit = {}, val deletePreset: (Preset) -> Unit = {},
    val setupWalkAway: () -> Unit = {}, val disableWalkAway: () -> Unit = {}, val setLockDelay: (LockDelay) -> Unit = {}, val setCustomLockDelay: (Int) -> Unit = {},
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
            var pages by rememberSaveable { mutableStateOf(listOf<Page>()) } // the ones opened on top of the main screen
            val page = pages.lastOrNull() ?: Page.MAIN
            val kept = rememberSaveableStateHolder() // each page stays where it was while another is on top of it
            val show = { p: Page -> pages = pages + p }
            val back = { if (pages.isNotEmpty()) { kept.removeState(page.name); pages = pages.dropLast(1) } }
            fun home() { pages.forEach { kept.removeState(it.name) }; pages = emptyList() }
            // A widget button or signing out goes back to the main screen. Turning the phone doesn't.
            LaunchedEffect(s.asked, s.screen) {
                if (s.asked != null || s.screen != Screen.HOME) home()
                if (s.screen == Screen.HOME) kept.removeState(Screen.SIGN_IN.name) else { kept.removeState(Page.MAIN.name); kept.removeState("PIN") } // nothing of one login is left for the next
            }
            LaunchedEffect(s.showGuide) { if (s.showGuide) { home(); show(Page.GUIDE); a.guideShown() } }
            val pin = s.screen == Screen.HOME && s.pinFor != null // it comes first, whichever page the command was on
            BackHandler(pages.isNotEmpty() && !pin, back)
            BackHandler(pin, a.cancelPin)
            val ask = remember(s.slot, s.connection) { mutableStateOf<Ask?>(null) } // a question about one car goes away with it
            LaunchedEffect(s.screen) { if (s.screen != Screen.HOME) ask.value = null }
            val taps = Taps(s, a, ask)
            val now = if (s.screen != Screen.HOME) s.screen.name else if (pin) "PIN" else page.name
            // The padding is around the pages and each page gets a key, because otherwise Compose reuses the parts of the last page, and they lose their padding and their edges: the page then slides under the clock.
            Box(Modifier.fillMaxSize().background(p.bg).safeDrawingPadding()) { key(now) { kept.SaveableStateProvider(now) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
                    when (s.screen) {
                        Screen.CONNECTION -> ConnectionScreen(s, a)
                        Screen.PLEOS -> PleosScreen(s, a)
                        Screen.SIGN_IN -> SignInScreen(s, a)
                        Screen.SEND_CODE -> SendCodeScreen(s, a)
                        Screen.ENTER_CODE -> EnterCodeScreen(s, a)
                        Screen.HOME -> if (pin) PinScreen(s.pinFor!!, s.who, a) else when (page) {
                            Page.MAIN -> HomeScreen(s, a, taps, show)
                            Page.CHARGE -> ChargeScreen(s, a, taps, show, back)
                            Page.CHARGE_SETTINGS -> ChargingSettingsScreen(s, a, show, back)
                            Page.CLIMATE -> ClimateScreen(s, a, taps, show, back)
                            Page.LOCK -> LockScreen(s, a, taps, back)
                            Page.MORE -> MoreScreen(s, a, taps, show, back)
                            Page.NEWS -> NewsScreen(s, a, back)
                            Page.GUIDE -> GuideScreen(s, a, back)
                            Page.CHARGES -> ChargesScreen(s, a, show, back)
                            Page.BATTERY -> BatteryScreen(s, a, back)
                            Page.RATES -> RatesScreen(s, a, show, back)
                            Page.PLANS -> PlansScreen(s, a, back)
                            Page.AUTO -> AutoScreen(s, a, back)
                            Page.PREHEAT -> PreheatScreen(s, a, show, back)
                        }
                    }
                }
            } } }
            if (s.screen == Screen.HOME && !pin) Questions(s, a, taps, ask)
        }
    }
}

internal enum class Page { MAIN, CHARGE, CHARGE_SETTINGS, CLIMATE, LOCK, MORE, NEWS, GUIDE, CHARGES, BATTERY, RATES, PLANS, AUTO, PREHEAT }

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
    if (BuildConfig.BETA_FEATURES) TextButton(a.openConnections, enabled = !s.busy) { Text("Account region / connection") }
    Note("Unofficial, and not connected with Kia. This sign-in supports US and Canadian accounts.")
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

// ---------- Questions and commands ----------

internal class Ask(val title: String, val text: String, val button: String, val command: Command, val preset: Preset? = null)

internal const val SLOW_NOTE = "Kia can take 10 to 30 seconds to act."

/** What the buttons do. Every place that offers a command uses these, so the same questions come first everywhere. */
internal class Taps(private val s: UiState, private val a: Actions, private val ask: MutableState<Ask?>) {
    fun lock() = a.run(if (s.car?.locked == false) Command.LOCK else Command.UNLOCK) // unlocking asks for a fingerprint, face or the phone's PIN
    /** From somewhere that is easy to touch by mistake. */
    fun lockCarefully() { if (s.car?.locked == false) ask.value = Ask("Lock the car?", SLOW_NOTE, "Lock", Command.LOCK) else lock() }
    fun askClimate() { ask.value = Ask("Start climate at ${s.prefs.degrees.text(s.temp, s.region)}?", "Runs for ${s.minutes} minutes from the main battery. ${s.extras.text().let { if (it.isEmpty()) "" else "With: $it. " }}$SLOW_NOTE", "Start", Command.CLIMATE_ON) }
    fun askClimateOff() { ask.value = Ask("Stop climate?", SLOW_NOTE, "Stop", Command.CLIMATE_OFF) }
    fun climate() { if (s.car?.climateOn == true) a.run(Command.CLIMATE_OFF) else askClimate() }
    fun preset(p: Preset) { ask.value = Ask("Start ${p.name}?", "${p.text(s)}. Runs from the main battery. $SLOW_NOTE", "Start", Command.CLIMATE_ON, p) }
    fun charge() {
        ask.value = if (s.car?.charging == true) Ask("Stop charging?", "This wakes the car.", "Stop", Command.CHARGE_OFF)
        else Ask("Start charging?", s.prefs.rates().let { if (it.on && !it.lowAt(Instant.now())) "Your low rate starts at ${clock(it.from)}, so this costs more now. " else "" } + "This wakes the car and ignores any low-rate schedule.", "Start", Command.CHARGE_ON)
    }
    fun wake() { ask.value = Ask("Refresh from the car?", "This wakes the car and uses a little of the 12V battery.", "Refresh", Command.WAKE) }
    fun find() = a.run(Command.FIND)
}

/** Shows the question that is open, on whichever page, and turns a widget button into one. */
@Composable
private fun Questions(s: UiState, a: Actions, taps: Taps, ask: MutableState<Ask?>) {
    val car = s.car
    // A widget button opened the app. Wait for fresh data, then ask.
    LaunchedEffect(s.asked, s.busy) {
        val q = s.asked ?: return@LaunchedEffect
        if (s.busy) return@LaunchedEffect
        if (q.slot != s.slot && s.cars.any { it.slot == q.slot }) { a.choose(q.slot); return@LaunchedEffect } // comes back here once that car is loaded
        a.askShown()
        if (car != null && q.slot == s.slot) when (q.command) {
            Command.LOCK -> ask.value = Ask("Lock the car?", SLOW_NOTE, "Lock", Command.LOCK)
            Command.UNLOCK -> a.run(Command.UNLOCK) // asks for a fingerprint, face or the phone's PIN
            Command.CLIMATE_ON -> taps.askClimate()
            Command.CLIMATE_OFF -> taps.askClimateOff()
            else -> {}
        }
    }
    AutoQuestion(s, a)
    ask.value?.let { q ->
        AlertDialog({ ask.value = null }, { TextButton({ ask.value = null; if (q.preset != null) a.startPreset(q.preset) else a.run(q.command) }) { Text(q.button) } },
            dismissButton = { TextButton({ ask.value = null }) { Text("Cancel") } }, title = { Text(s.who + q.title) }, text = { Text(q.text + car.warning12v()) })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> Pick(label: String, all: List<T>, on: T, name: (T) -> String, pick: (T) -> Unit) = Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
    Text(label, color = P.cyan, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        all.forEach { x -> FilterChip(x == on, { pick(x) }, { Text(name(x)) }, Modifier.semantics { contentDescription = "$label: ${name(x)}" },
            colors = FilterChipDefaults.filterChipColors(labelColor = P.text, selectedContainerColor = P.cyan, selectedLabelColor = P.bg)) }
    }
}

@Composable
internal fun NameEditor(s: UiState, a: Actions) {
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
internal fun CarSwitch(s: UiState, a: Actions, size: TextUnit, modifier: Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(Modifier.fillMaxHeight().clip(RoundedCornerShape(24.dp)).background(P.line.copy(alpha = 0.45f)).clickable(!s.busy, onClickLabel = "Switch car", role = Role.Button) { open = true }
            .padding(start = 10.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(s.carName, Modifier.weight(1f, fill = false), color = P.text, fontSize = size, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("▾", Modifier.padding(start = 6.dp).clearAndSetSemantics { }, color = if (s.busy) P.dim else P.cyan, fontSize = size)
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
internal fun ColumnScope.Donate(a: Actions) {
    Button(a.donate, Modifier.padding(top = 28.dp).align(Alignment.CenterHorizontally).heightIn(min = 48.dp), colors = ButtonDefaults.buttonColors(Color(0xFF1F6FEB), Color.White)) { Text("Buy me a Ko-fi 🙂", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
    Text("Please don't feel you have to. Every feature works the same either way.", Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 12.dp), color = P.dim, fontSize = 12.sp, textAlign = TextAlign.Center)
}

@Composable
private fun ColumnScope.NewsScreen(s: UiState, a: Actions, back: () -> Unit) {
    TextButton(back) { Text("‹ Back") }
    Text("What's new", Modifier.padding(vertical = 4.dp).semantics { heading() }, color = P.text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
    if (s.testing && !s.demo) TestList(s, a)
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
    Note("The pictures of the EV3 and EV6 are made from photos by Alexander Migl, and the EV9 from one by Kevauto, all under CC BY-SA 4.0. They were cut out, made white or brighter and smaller, the windows were darkened and the license plates removed. The changed pictures are under the same license.")
    @OptIn(ExperimentalLayoutApi::class)
    FlowRow { EV_PHOTOS.forEach { (name, link) -> TextButton({ a.openLink(link) }) { Text("$name photo") } }; TextButton({ a.openLink("https://creativecommons.org/licenses/by-sa/4.0/") }) { Text("License") } }
}
internal val EV_PHOTOS = listOf("EV3" to "https://commons.wikimedia.org/wiki/File:Kia_EV3_GT-Line_Automesse_Ludwigsburg_2025_DSC_2635_(cropped).jpg",
    "EV6" to "https://commons.wikimedia.org/wiki/File:Kia_EV6_GT-Line_IMG_5192.jpg", "EV9" to "https://commons.wikimedia.org/wiki/File:2024_Kia_EV9,_front_11.15.24.jpg")

const val PHOTO_PAGE = "https://commons.wikimedia.org/wiki/File:2023_KIA_Niro_3_EV_-_68kWh_(201PS)_Electric_-_Infra_Red_-_04-2024,_Front.jpg"
const val PHOTO_LICENSE = "https://creativecommons.org/licenses/by/4.0/"

@Composable
private fun GuideScreen(s: UiState, a: Actions, back: () -> Unit) {
    TextButton(back) { Text("‹ Back") }
    Text("Setup guide", Modifier.padding(vertical = 4.dp).semantics { heading() }, color = P.text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
    Note("You're ready to go. Everything here is optional, and you can come back to it under More.")
    Step("Add a widget", "Battery, range and lock on your home screen. The wide one also has buttons.") {
        OutlinedButton({ a.addWidget(false) }) { Text("Add small") }
        OutlinedButton({ a.addWidget(true) }) { Text("Add wide") }
    }
    Step("Make it yours", "Pick your car's name and picture under More, or use your own photo. You can also choose °F or °C, and light or dark widgets.")
    Step("Get alerts", "Under More, in Car alerts, turn on a notification for when charging finishes, when the car may have been left unlocked, or when the 12V battery is low.")
    Step("Save your climate settings", "Tap Climate on the main screen, set the temperature, seats and defrost the way you like, then tap New preset. After that, one tap starts them.")
    Step("Warm up before you leave", "Under Climate, open Preheat. It starts climate by itself at the times you set, or before events in your calendar.")
    Step("Unlocking", "The app always asks for your fingerprint, face or phone PIN, so your phone needs a screen lock.")
    if (s.region == Region.CANADA) Step("Your Kia PIN", "Kia Canada needs it for commands. The app asks the first time, and keeps it encrypted on this phone.")
    Step("If widgets, alerts or Preheat are late", "Some phones stop apps in the background to save battery. In Android's settings for this app, under Battery, choose Unrestricted.") {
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

internal fun Preset.text(s: UiState) = listOf(s.prefs.degrees.text(temp, s.region), "$minutes min", extras.text()).filter { it.isNotEmpty() }.joinToString(" · ")

@Composable
internal fun ExtrasPicker(s: UiState, a: Actions) {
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
internal fun Presets(s: UiState, a: Actions, can: Boolean, start: (Preset) -> Unit) {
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
internal fun Limit(label: String, now: Int?, picked: Int?, pick: (Int) -> Unit) {
    val v = picked ?: now
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = P.text, fontSize = 15.sp)
        TextButton({ pick(LIMITS.lastOrNull { it < (v ?: 90) } ?: LIMITS.first()) }, Modifier.semantics { contentDescription = "Lower $label" }, enabled = v == null || v > LIMITS.first()) { Text("−", fontSize = 20.sp) }
        Text(v?.let { "$it%" } ?: "--", color = P.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        TextButton({ pick(LIMITS.firstOrNull { it > (v ?: 70) } ?: LIMITS.last()) }, Modifier.semantics { contentDescription = "Raise $label" }, enabled = v == null || v < LIMITS.last()) { Text("+", fontSize = 20.sp) }
    }
    val notchColor = P.bg
    Box(Modifier.fillMaxWidth().height(8.dp)) {
        LinearProgressIndicator({ (v ?: 0) / 100f }, Modifier.fillMaxSize(), color = if (picked != null) P.amber else P.cyan, trackColor = P.line, drawStopIndicator = {})
        Canvas(Modifier.fillMaxSize()) {
            LIMITS.forEach { mark -> val x = size.width * mark / 100f; drawLine(notchColor, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx()) }
        }
    }
    Text(if (picked != null) "Not saved yet. The car has ${now?.let { "$it%" } ?: "no limit reported"}" else "", Modifier.padding(top = 4.dp, bottom = 6.dp), color = P.dim, fontSize = 12.sp)
}

// ---------- Pieces ----------

@Composable
internal fun UpdateCard(s: UiState, a: Actions) {
    val u = s.update ?: return
    Card("Niro Direct ${u.version} is available", listOf(u.notes, "Your browser downloads it. Open the file to install it over this version. Your sign-in stays.").filter { it.isNotEmpty() }.joinToString("\n\n")) {
        Button({ a.getUpdate(u) }) { Text("Download") }
    }
}

@Composable
internal fun Card(title: String, text: String, buttons: @Composable RowScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp).clip(RoundedCornerShape(12.dp)).background(P.line.copy(alpha = 0.45f)).padding(14.dp)) {
        Text(title, color = P.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text(text, Modifier.padding(vertical = 6.dp), color = P.text, fontSize = 14.sp)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.End), content = buttons)
    }

/** A row that opens and closes the settings below it. */
@Composable
internal fun Fold(title: String, sub: String, open: Boolean, tap: () -> Unit) =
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
internal fun Message(s: UiState) = Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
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
    // A long value wraps instead of squeezing the label away.
    Text(value, Modifier.widthIn(max = (LocalConfiguration.current.screenWidthDp * 0.72f).dp).padding(start = 12.dp), color = color ?: P.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
}

@Composable
internal fun Stepper(label: String, value: String, down: Boolean, up: Boolean, change: (Int) -> Unit) =
    Row(Modifier.fillMaxWidth().padding(start = 30.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = P.dim, fontSize = 15.sp)
        TextButton({ change(-1) }, Modifier.semantics { contentDescription = "Lower $label" }, enabled = down) { Text("−", fontSize = 20.sp) }
        Text(value, color = P.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        TextButton({ change(1) }, Modifier.semantics { contentDescription = "Raise $label" }, enabled = up) { Text("+", fontSize = 20.sp) }
    }
