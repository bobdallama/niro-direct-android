package io.github.bobdallama.nirodirect

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// The pages behind the rows of the home screen.

@Composable
internal fun ChargeScreen(s: UiState, a: Actions, taps: Taps, show: (Page) -> Unit, back: () -> Unit) {
    val car = s.car
    Head("Charge", s, back)
    Message(s)
    ChargeRow(s, taps, null)
    key(s.slot) { FastChargeCost(s, a) }
    FindCharger(s, a)
    car?.preconditioning?.let {
        Fact("Battery preconditioning", if (it) "On" else "Off", null)
        Note("Warms the main battery for faster charging in the cold. This is what Kia says, and it can be wrong.")
    }
    if (car != null) {
        Section("Charge limits")
        Limit("Home charger (AC)", car.limitAc, s.pickAc) { a.pickLimits(it, s.pickDc ?: car.limitDc) }
        Limit("Fast charger (DC)", car.limitDc, s.pickDc) { a.pickLimits(s.pickAc ?: car.limitAc, it) }
        if (s.pickAc != null || s.pickDc != null)
            Button({ a.run(Command.LIMITS) }, Modifier.fillMaxWidth(), enabled = !s.busy && (s.pickAc ?: car.limitAc) != null && (s.pickDc ?: car.limitDc) != null) { Text("Save limits to the car") }
        LowRateLink(s, show)
    }
    Section("History")
    HistoryLinks(s, show)
}

@Composable
internal fun ClimateScreen(s: UiState, a: Actions, taps: Taps, show: (Page) -> Unit, back: () -> Unit) {
    val can = !s.busy && s.car != null
    Head("Climate", s, back)
    Message(s)
    ClimateRow(s, taps, null)
    PreheatLink(s, show)
    if (s.car?.climateOn == true && !s.car.climateMayBeOff(s.climateStarted)) return
    Stepper("Temperature", s.prefs.degrees.text(s.temp, s.region), s.temp > s.region.temps.first, s.temp < s.region.temps.last) { a.setTemp(s.temp + it) }
    Stepper("Run time", "${s.minutes} min", s.minutes > RUN_RANGE.first, s.minutes < RUN_RANGE.last) { a.setMinutes(s.minutes + it) }
    ExtrasPicker(s, a)
    AutoRow(s, a, can, show)
    Presets(s, a, can, taps::preset)
}

@Composable
internal fun LockScreen(s: UiState, a: Actions, taps: Taps, back: () -> Unit) {
    val car = s.car
    Head("Lock", s, back)
    Message(s)
    LockRow(s, taps, null)
    if (car == null) return
    WalkAwaySettings(s, a)
    Section("Location")
    val maps = if (s.prefs.maps == MapsApp.PHONE) "your maps app" else s.prefs.maps.label
    HomeRow(Icon.PLACE, P.cyan, false, "Find my car", if (s.region == Region.CANADA) "Asks Kia where it is, then opens $maps" else if (car.spot == null && !s.demo) "Kia has no position right now" else "Opens $maps", null, "Find", !s.busy, taps::find)
    Section("Doors, hood and trunk")
    val doors = car.open.filter { it != "Hood" && it != "Trunk" }
    Fact("Doors", if (doors.isEmpty()) "Closed" else doors.joinToString() + " open", if (doors.isEmpty()) null else P.red)
    for (part in listOf("Hood", "Trunk")) Fact(part, if (part in car.open) "Open" else "Closed", if (part in car.open) P.red else null)
}

@Composable
internal fun ColumnScope.MoreScreen(s: UiState, a: Actions, taps: Taps, show: (Page) -> Unit, back: () -> Unit) {
    var confirmSignOut by remember { mutableStateOf(false) }
    Head("More", s, back)
    Message(s)
    TextButton(taps::wake, enabled = !s.busy) { Text("Refresh from the car") }
    TextButton({ show(Page.GUIDE) }) { Text("Setup guide") }

    Section("Car and display")
    if (!s.demo) NameEditor(s, a)
    PicturePicker(s, a)
    if (!s.demo) BatteryPick(s, a)
    Pick("Temperature", Degrees.entries, s.prefs.degrees, { it.label }) { a.setPrefs(s.prefs.copy(degrees = it)) }
    Pick("Widgets", WidgetLook.entries, s.prefs.look, { it.label }) { a.setPrefs(s.prefs.copy(look = it)) }
    Pick("Maps app", MapsApp.entries, s.prefs.maps, { it.label }) { a.setPrefs(s.prefs.copy(maps = it)) }
    if (s.prefs.maps == MapsApp.ABRP) Note("ABRP (A Better Routeplanner) plans a route to the car. Opens its website if needed.")
    if (s.region == Region.US) Box(Modifier.padding(horizontal = 12.dp)) {
        Toggle("Outside temperature", "Shows the weather at the car. Sends its position, rounded to about half a mile, to Open-Meteo when you open the app.", s.prefs.weather) { a.setPrefs(s.prefs.copy(weather = it)) }
    }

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
    UpdateCard(s, a) // where the button was tapped, as well as on the main screen

    if (s.details != null && !s.demo) {
        Section("For the developer")
        TextButton({ a.copyReport(carData(s)) }) { Text("Copy car data") }
        Note("What Kia sent about your car: battery, charging, climate, doors and tires. Your name, email, location and vehicle ID are left out. Nothing is sent by itself: paste it in a message if you're asked for it.")
    }

    Section("Kia account")
    TextButton({ confirmSignOut = true }, enabled = !s.busy) { Text(if (s.demo) "Leave the made-up car" else "Sign out", color = P.red) }
    Text("Version ${Updates.installed}", Modifier.padding(top = 8.dp), color = P.dim, fontSize = 12.sp)
    Donate(a)

    if (confirmSignOut) AlertDialog({ confirmSignOut = false }, { TextButton({ confirmSignOut = false; a.signOut() }) { Text(if (s.demo) "Leave" else "Sign out") } },
        dismissButton = { TextButton({ confirmSignOut = false }) { Text("Cancel") } }, title = { Text(if (s.demo) "Leave the made-up car?" else "Sign out?") },
        text = { Text(if (s.demo) "You go back to the sign-in screen." else "This deletes your Kia login from this phone.") })
}

/** For finding out what a car can tell. */
internal fun carData(s: UiState): String = listOfNotNull(s.kind.year.takeIf { it > 0 }?.toString(), s.kind.model.label, s.kind.trim.ifEmpty { null }).joinToString(" ") + "\n" + ago(s.car?.updated) +
    "\nPreconditioning: " + (when (s.car?.preconditioning) { true -> "on"; false -> "off"; null -> "not sent" }) + "\n\n" + s.details

@Composable
internal fun WalkAwaySettings(s: UiState, a: Actions) {
    val v = s.walkAway
    Section("Walk-away lock")
    Note("Locks after the delay you choose when the car’s Bluetooth disconnects. A notification has a Cancel button. Reconnecting cancels before the lock is sent.")
    Note("Take your keys with you. It can lock them inside, or lock while someone is still in the car. A Bluetooth disconnection does not prove you walked away.")
    if (s.demo) { Note("Set this up after signing in. Nothing runs for the made-up car."); return }
    if (!v.supported) { Note("Walk-away lock needs Android 12 or later and companion device support. Manual locking still works."); return }
    var editing by rememberSaveable { mutableStateOf(false) }
    var customText by rememberSaveable { mutableStateOf("") }
    Pick("Auto-lock delay", LockDelay.entries, if (editing) LockDelay.CUSTOM else v.set.delay, { it.label }) { delay ->
        if (delay == LockDelay.CUSTOM) { customText = v.set.customSeconds.toString(); editing = true }
        else { editing = false; a.setLockDelay(delay) }
    }
    if (v.set.delay == LockDelay.CUSTOM) Note("Custom delay: ${v.set.delayText}")
    if (editing) {
        val seconds = customText.toIntOrNull()
        val valid = seconds != null && seconds in CUSTOM_LOCK_SECONDS
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            OutlinedTextField(customText, { customText = it.filter(Char::isDigit).take(4) }, label = { Text("Delay in seconds") },
                modifier = Modifier.fillMaxWidth(), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), isError = !valid)
            Note("Enter 1–1800 seconds (up to 30 minutes). Current delay: ${v.set.delayText} until you save.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ if (valid) { a.setCustomLockDelay(seconds!!); editing = false } }, enabled = valid) { Text("Save delay") }
                TextButton({ editing = false }) { Text("Cancel") }
            }
        }
    }
    if (v.set.on) {
        val name = s.cars.firstOrNull { it.slot == v.set.slot }?.name ?: "Chosen car unavailable"
        Fact("Car", name, null)
        Fact("Bluetooth", v.set.device, null)
        if (!v.ready) Note("Paused: check Bluetooth permission, notifications and the car’s association in Android settings.")
        TextButton(a.disableWalkAway) { Text("Turn off walk-away lock") }
    } else {
        TextButton(a.setupWalkAway, enabled = !s.busy && s.cars.any { it.slot == s.slot }) { Text("Set up walk-away lock") }
    }
    if (v.last.isNotEmpty()) Note(v.last)
    Note("Needs an internet connection and a working Kia Connect plan. Android or Kia can delay or block it. Check the car yourself if locking is not confirmed.")
}
