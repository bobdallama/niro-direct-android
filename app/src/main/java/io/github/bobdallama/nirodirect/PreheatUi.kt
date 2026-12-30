package io.github.bobdallama.nirodirect

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import java.time.Duration
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/** The phone's own way of writing a time. */
@Composable
private fun time(t: Instant) = Preheater.clock(LocalContext.current, t)
@Composable
private fun time(minute: Int) = time(LocalDate.of(2026, 1, 15).atTime(LocalTime.ofSecondOfDay(minute * 60L)).atZone(ZoneId.systemDefault()).toInstant())

private fun day(t: Instant, today: LocalDate = LocalDate.now()): String = t.atZone(ZoneId.systemDefault()).toLocalDate().let { d ->
    when (d) { today -> "Today"; today.plusDays(1) -> "Tomorrow"; else -> d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US) }
}

@Composable
internal fun PreheatLink(s: UiState, show: (Page) -> Unit) {
    if (s.demo) return // it is about a real car at a real time
    val v = s.preheat
    val next = v.next.firstOrNull { it.key !in v.set.skipped }
    Link("Preheat", when { !v.set.on -> "Starts climate by itself before you leave. Off."; next == null -> "On. Nothing planned in the next two days."; else -> "Next: ${day(next.start).let { if (it[0] == 'T' && it != "Tuesday" && it != "Thursday") it.lowercase() else it }} at ${time(next.start)}" }) { show(Page.PREHEAT) }
}

@Composable
internal fun SchedulesRow(s: UiState, show: (Page) -> Unit) {
    if (s.demo) return
    val v = s.preheat
    val next = v.next.firstOrNull { it.key !in v.set.skipped }
    val text = when { !v.set.on -> "Calendar and regular departures · Off"; next == null -> "On · Nothing planned in the next two days"; else -> "${day(next.leave)} · Leave at ${time(next.leave)}" }
    HomeRow(Icon.CALENDAR, P.amber, false, "Schedules", text, { show(Page.PREHEAT) })
}

@Composable
internal fun PreheatScreen(s: UiState, a: Actions, show: (Page) -> Unit, back: () -> Unit) {
    val v = s.preheat
    val h = v.set
    var edit by remember { mutableStateOf<Int?>(null) } // which time, or one past the last for a new one
    val car = s.cars.firstOrNull { it.slot == h.slot }?.name ?: "the car you chose"
    Head(if (BuildConfig.BETA_FEATURES) "Schedules" else "Preheat", s.copy(cars = emptyList()), back) // it has its own choice of car
    Note("Heats or cools the car so it's ready when you leave.")
    Toggle("Preheat", "Starts climate by itself, without asking. A notification tells you each time, with a Stop button.", h.on) { a.setPreheat(h.copy(on = it, slot = if (it) s.slot else h.slot)) }
    if (v.last.isNotEmpty()) Note("Last: ${v.last}")
    if (!h.on) {
        if (BuildConfig.BETA_FEATURES && v.drive.enabled) DriveTimeSettings(v, a)
        return
    }
    if (!v.exact) Card("It can't start on time", "Android has to allow alarms for Niro Direct. Until then Preheat doesn't run.") { Button(a.allowAlarms) { Text("Allow") } }
    if (!v.canTell) Card("Notifications are off", "Preheat always tells you when it starts the car, so it doesn't run without them.") { Button(a.appSettings) { Text("Open settings") } }
    if (v.pinMissing) Card("Your Kia PIN is needed", "Start climate once in the app. It asks for the PIN and keeps it, and then Preheat can work.") { }
    val known = s.cars.any { it.slot == h.slot }
    if (s.cars.size > 1 || (s.cars.isNotEmpty() && !known)) Pick("Car", s.cars, s.cars.firstOrNull { it.slot == h.slot }, { it?.name.orEmpty() }) { if (it != null) a.setPreheat(h.copy(slot = it.slot)) }

    Section("Next two days")
    if (v.next.isEmpty()) Note(if (h.times.none { it.on } && !h.calendar) "Nothing yet. Add a time below, or turn on calendar events." else "Nothing planned.")
    v.next.take(8).forEach { d ->
        val on = d.key !in h.skipped
        Toggle("${day(d.start)}, ${time(d.start)}", (if (d.begin != null) "${d.title} at ${time(d.begin)}, " else "") + (if (d.begin != null) "leave" else "Leave") + " at ${time(d.leave)}" + (if (d.begin != null) d.drive?.takeIf { it.confirmed }?.let { " · Drive about ${it.minutes} min" } ?: " · Fixed ${h.travel} min offset" else "") + if (on) "" else ". Skipped", on) { a.setPreheat(h.copy(skipped = if (it) h.skipped - d.key else h.skipped + d.key)) }
    }

    Section("Regular times")
    h.times.forEachIndexed { i, t ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable(onClickLabel = "Change") { edit = i }.padding(vertical = 8.dp)) { Text("Leave at ${time(t.minute)}", color = P.text, fontSize = 15.sp); Note(t.daysText()) }
            val label = "Leave at ${time(t.minute)}, ${t.daysText()}"
            Switch(t.on, { on -> a.setPreheat(h.copy(times = h.times.toMutableList().also { it[i] = t.copy(on = on) })) }, Modifier.semantics { contentDescription = label })
        }
    }
    if (h.times.size < MAX_TIMES) TextButton({ edit = h.times.size }) { Text("Add a time") }

    Section("Calendar")
    Toggle("Events with an address", "Reads the calendars on this phone. Event titles stay on your phone. Addresses are shared only if you enable drive-time lookup.", h.calendar && v.calendarAllowed) { a.setPreheat(h.copy(calendar = it)) }
    if (h.calendar && v.calendarAllowed) {
        Stepper("Leave before the event", if (h.travel == 0) "At its start" else "${h.travel} min", h.travel > TRAVEL.first, h.travel < TRAVEL.last) { a.setPreheat(h.copy(travel = (h.travel + it * 5).coerceIn(TRAVEL))) }
        Note(if (BuildConfig.BETA_FEATURES) "The fixed offset is used when drive-time lookup is off or an estimate is unavailable or over 24 hours old. Meeting rooms, all-day events, calls and declined events don't count." else "The app doesn't look up how long the drive is. Meeting rooms, all-day events, calls and events you declined don't count.")
        v.calendars.forEach { c -> Toggle(c.name, null, c.id !in h.calendarsOff) { a.setPreheat(h.copy(calendarsOff = if (it) h.calendarsOff - c.id else h.calendarsOff + c.id)) } }
    }

    if (BuildConfig.BETA_FEATURES && (h.calendar || v.drive.enabled)) DriveTimeSettings(v, a)

    Section("Climate and battery")
    if (h.slot == s.slot) {
        Fact("Climate", if (s.auto.on) "Auto climate" else s.prefs.degrees.text(s.temp, s.region), null)
        Fact("Run time", "${s.minutes} min", null)
        Link("Auto climate", if (s.auto.on) "Heats or cools by the weather, with your settings" else "Off, so it always runs the temperature on the Climate page") { show(Page.AUTO) }
        Note("Change the run time and temperature on the Climate page. Climate starts that long before you leave.")
    } else Note("Uses the climate settings of $car. Switch to that car on the main screen to change them.")
    Stepper("Lowest battery, unplugged", "${h.floor}%", h.floor > FLOORS.first, h.floor < FLOORS.last) { a.setPreheat(h.copy(floor = (h.floor + it * 5).coerceIn(FLOORS))) }
    Note("Below this it only starts if the car is plugged in. It also doesn't start while the car is in use.\n\nStarting wakes the car. Some phones stop apps in the background, so set this app's battery use to Unrestricted, and check it a few times before you count on it. After the phone restarts, unlock it once.")
    OutlinedButton(a.appSettings) { Text("Open settings") }

    edit?.let { i -> TimeEditor(h.times.getOrNull(i), { edit = null }, if (i < h.times.size) ({ edit = null; a.setPreheat(h.copy(times = h.times.filterIndexed { n, _ -> n != i })) }) else null) { t ->
        edit = null
        a.setPreheat(h.copy(times = if (i < h.times.size) h.times.toMutableList().also { it[i] = t } else h.times + t))
    } }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun TimeEditor(t: LeaveTime?, close: () -> Unit, delete: (() -> Unit)?, save: (LeaveTime) -> Unit) {
    val at = rememberTimePickerState((t?.minute ?: 450) / 60, (t?.minute ?: 450) % 60, DateFormat.is24HourFormat(LocalContext.current))
    var days by remember { mutableStateOf(t?.days ?: LeaveTime.WORKDAYS) }
    AlertDialog(close, { TextButton({ save(LeaveTime(at.hour * 60 + at.minute, days)) }, enabled = days.isNotEmpty()) { Text("Save") } },
        dismissButton = { Row { if (delete != null) TextButton(delete) { Text("Delete", color = P.red) }; TextButton(close) { Text("Cancel") } } },
        title = { Text("When do you leave?") }, text = {
            Column {
                TimeInput(at)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DayOfWeek.entries.forEach { d -> FilterChip(d in days, { days = if (d in days) days - d else days + d }, { Text(d.getDisplayName(TextStyle.SHORT, Locale.US)) }) }
                }
            }
        })
}


@Composable
private fun DriveTimeSettings(v: PreheatView, a: Actions) {
    val d = v.drive
    var edit by remember { mutableStateOf(false) }
    var key by remember { mutableStateOf("") }
    var origin by remember(d.origin) { mutableStateOf(d.origin) }
    Section("Drive-time estimates")
    Note("Optional openrouteservice estimates, without live traffic. All drives start from your saved address, even when the car is elsewhere. Change it before scheduling a different starting point.")
    if (d.enabled) {
        Fact("Start address", d.origin, null)
        Note("Uses estimates for the next 8 eligible events. Refreshed with calendar changes or the background schedule check; Android may delay this. Estimates expire after 24 hours.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(a.refreshDriveTimes, enabled = !d.busy) { Text(if (d.busy) "Calculating…" else "Update drive times") }
            TextButton({ edit = !edit }, enabled = !d.busy) { Text("Edit setup") }
        }
        TextButton(a.removeDriveTimes) { Text("Remove lookup & saved key") }
    } else TextButton({ edit = !edit }) { Text("Set up drive-time lookup") }
    if (d.message.isNotBlank()) Note(d.message)
    if (edit) {
        Note("Enabling sends your saved start address, event addresses and route coordinates to HeiGIT/openrouteservice to calculate driving time. Event titles and Kia credentials are never sent. The key, addresses and estimates are encrypted on this phone. Removing lookup deletes them.")
        OutlinedTextField(key, { key = it.take(4096) }, Modifier.fillMaxWidth(), label = { Text(if (d.enabled) "New API key (blank keeps saved key)" else "Your openrouteservice API key") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
        OutlinedTextField(origin, { origin = it.take(500) }, Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text("Start address, city and postcode") }, minLines = 2)
        TextButton({ a.openLink("https://account.heigit.org/") }) { Text("Get a personal free-tier key") }
        Button({ a.saveDriveTimes(key, origin); key = ""; edit = false }, enabled = !d.busy && origin.trim().length >= 6 && (d.enabled || key.trim().length >= 8)) { Text("Enable & share addresses") }
    }
    val estimates = v.next.filter { it.drive != null }.take(8)
    if (estimates.isNotEmpty()) {
        Section("Estimated routes")
        estimates.forEach { due ->
            val e = due.drive!!
            val age = Duration.between(e.checked, Instant.now()).toMinutes().coerceAtLeast(0)
            Card(due.title ?: "Calendar event", "From: ${e.origin}\nTo: ${e.destination}\nAbout ${e.minutes} min driving · Checked ${if (age < 60) "$age min" else "${age / 60} hr"} ago\n" + (if (e.confirmed) "Leave ${time(due.leave)} · Preheat ${time(due.start)}" else "Awaiting confirmation · Using fixed offset")) {
                if (!e.confirmed) Button({ a.confirmDriveTime(due.key, e.routeToken) }) { Text("Use matched addresses") }
            }
        }
        Note("Confirm new matched addresses before an estimate affects a schedule. Confirmation is remembered for the same start and destination; address or car/account changes require a new confirmation. Driving estimates exclude traffic, parking, stops and charger visits.")
    }
    TextButton({ a.openLink("https://openrouteservice.org/") }) { Text("© openrouteservice by HeiGIT") }
    TextButton({ a.openLink("https://www.openstreetmap.org/copyright") }) { Text("Data from OpenStreetMap contributors") }
}
