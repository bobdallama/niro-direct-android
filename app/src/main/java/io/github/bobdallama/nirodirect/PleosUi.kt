package io.github.bobdallama.nirodirect

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun ConnectionScreen(s: UiState, a: Actions) {
    BackHandler(s.connectionCanCancel, a.cancelConnections)
    if (s.connectionCanCancel) TextButton(a.cancelConnections, enabled = !s.busy) { Text("‹ Back") }
    Text("Account region / connection", color = P.text, fontSize = 28.sp)
    Message(s)
    Note("Choose the service for your Kia account. Your phone’s location does not select the account region.")
    OutlinedButton({ a.chooseConnection(AccountConnection.LEGACY) }, Modifier.fillMaxWidth().padding(vertical = 8.dp), enabled = !s.busy) {
        Text(if (s.legacyAvailable) "Return to saved US / Canada account" else "US / Canada — Kia sign-in")
    }
    if (BuildConfig.BETA_FEATURES) {
        OutlinedButton({ a.chooseConnection(AccountConnection.PLEOS) }, Modifier.fillMaxWidth().padding(vertical = 8.dp), enabled = !s.busy) { Text("UK/Europe — read-only") }
        Note("UK/Europe uses an eligible owner’s Pleos Client ID and Client Secret. Manual status reads only: no remote controls, live widgets, automation or history imports.")
        Note("Switching preserves your other connection’s credentials, settings and history. Its widgets, alerts, preheat and walk-away lock pause while UK/Europe is selected.")
    } else Note("UK/Europe read-only setup is available in beta builds.")
}

@Composable
internal fun PleosScreen(s: UiState, a: Actions) {
    val p = s.pleos
    Text("UK/Europe", color = P.text, fontSize = 28.sp)
    Text("READ-ONLY · BETA", color = P.amber, fontSize = 12.sp)
    Message(s)
    TextButton(a.openConnections, enabled = !s.busy) { Text("Account region / connection") }
    if (!BuildConfig.BETA_FEATURES) { Note("Use a beta build for this connection, or explicitly return to your saved US/Canada account. No existing Kia requests are running."); return }
    Note("Official Pleos owner-key connection. Reads the latest data Kia supplied; it does not wake the car. Available countries and fields depend on your account and vehicle.")
    UpdateCard(s, a)
    var editing by remember { mutableStateOf(!p.remembered && !p.connected) }
    var clientId by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") } // never rememberSaveable or prefill the saved secret
    var rememberKey by remember { mutableStateOf(false) }
    var showLocation by remember(p.snapshot, p.selected) { mutableStateOf(false) }
    if (p.remembered) TextButton({ clientId = ""; secret = ""; a.connectSavedPleos() }, enabled = !s.busy) { Text("Connect with saved Pleos key") }
    TextButton({ editing = !editing; clientId = ""; secret = ""; rememberKey = false }, enabled = !s.busy) { Text(if (editing) "Cancel key entry" else "Use a different Pleos key") }
    if (editing) {
        Note("Enter the Client ID and Client Secret issued for Kia in Pleos → My Vehicle Data API. Enter them only on this phone. Do not enter your Kia password or send these keys in chat.")
        OutlinedTextField(clientId, { clientId = it.take(512) }, Modifier.fillMaxWidth().padding(vertical = 4.dp), label = { Text("Pleos Client ID") }, singleLine = true, enabled = !s.busy)
        OutlinedTextField(secret, { secret = it.take(4096) }, Modifier.fillMaxWidth().padding(vertical = 4.dp), label = { Text("Pleos Client Secret") }, singleLine = true, enabled = !s.busy,
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
        Toggle("Remember Pleos key", "Off by default. Stores only this owner key encrypted on this phone; tokens and readings stay in memory.", rememberKey) { if (!s.busy) rememberKey = it }
        Button({
            val id = clientId; val key = secret; val keep = rememberKey
            clientId = ""; secret = ""; rememberKey = false; editing = false
            a.connectPleos(id, key, keep)
        }, Modifier.fillMaxWidth(), enabled = !s.busy && clientId.isNotBlank() && secret.isNotBlank()) { Text(if (rememberKey) "Connect & remember" else "Connect once") }
    }
    TextButton({ a.openLink(PLEOS_KEY_GUIDE) }) { Text("How to get a Pleos key") }
    if (p.connected) {
        Section("Vehicle")
        if (p.vehicles.isEmpty()) Note("No vehicles returned for this key. Vehicles added to the Kia account after the key was issued may require a newly issued key.")
        p.vehicles.forEachIndexed { i, car ->
            FilterChip(p.selected == car.vin, { if (!s.busy) a.choosePleosVehicle(car.vin) }, { Text("${i + 1}. ${car.label} · ${car.type}") }, enabled = !s.busy,
                colors = FilterChipDefaults.filterChipColors(labelColor = P.text, selectedContainerColor = P.cyan, selectedLabelColor = P.bg))
        }
        Button(a.refreshPleos, Modifier.fillMaxWidth().padding(vertical = 8.dp), enabled = !s.busy && p.selected != null) { Text("Refresh status") }
        Note("Manual refresh only. Wait at least one minute between refreshes. Compare the source times with the official Kia app.")
    }
    Toggle("Show miles", "Converts each distance from its reported unit", p.miles, a.pleosMiles)
    p.snapshot?.let { snapshot ->
        PleosResults(snapshot, p.miles)
        snapshot.sections["locations"]?.location?.let { spot ->
            TextButton({ showLocation = true }) { Text("Show last reported location") }
            if (showLocation) AlertDialog({ showLocation = false }, confirmButton = { TextButton({ showLocation = false }) { Text("Close") } }, title = { Text("Last reported location") },
                text = { Note("${spot.lat}, ${spot.lon}\nWGS84 · ${snapshot.sections["locations"]?.freshness()}\nThis is the source location reading, not your phone’s location. Avoid sharing this screen.") })
        }
        TextButton({ a.copyReport(snapshot.redactedSummary()) }) { Text("Copy redacted diagnostic summary") }
        Note("The copied summary contains source timestamps, availability and basic charging values. Keys, tokens, VINs, vehicle names, coordinates and raw responses are excluded. Nothing is sent automatically.")
    }
    if (p.connected || p.remembered) TextButton({ clientId = ""; secret = ""; editing = true; a.forgetPleos() }, enabled = !s.busy) { Text("Forget Pleos key and readings") }
    Note("No lock/unlock, climate or charging commands, limit changes, vehicle wake, cost calculations or history imports are available on this connection. Unknown values stay unknown. Reconnect explicitly after an expired or revoked token. Forget removes the local key; server-side revocation is done through Pleos.")
}

@Composable
private fun PleosResults(snapshot: PleosSnapshot, miles: Boolean) {
    val titles = mapOf("batteries" to "Battery and charging", "powertrains" to "EV range", "locations" to "Location availability", "driving" to "Driving", "status" to "Doors and climate")
    val time = DateTimeFormatter.ofPattern("MMM d, yyyy · HH:mm:ss z").withZone(ZoneId.systemDefault())
    PLEOS_SECTIONS.forEach { kind ->
        Section(titles.getValue(kind))
        val section = snapshot.sections[kind]
        if (section == null || !section.available) {
            Note(when (section?.error) {
                PleosFailure.DENIED -> "Not available: permission denied"
                PleosFailure.RATE -> "Not available: rate limited; refresh stopped"
                PleosFailure.NOT_REQUESTED -> "Not requested after a rate limit"
                PleosFailure.MISSING -> "Not available for this vehicle"
                else -> "Not available"
            })
        } else {
            if (kind == "powertrains") Fact("EV range", section.distance?.text(miles) ?: "Not supplied", null)
            if (kind == "driving") Fact("Odometer", section.distance?.text(miles) ?: "Not supplied", null)
            section.fields.forEach { (label, value) -> Fact(label, value ?: "Not supplied", null) }
            Note(section.freshness() + " · " + (section.observedAt?.let(time::format) ?: "No source timestamp"))
        }
    }
    Note("Each section has its own source time. A server response time is not substituted for missing vehicle timestamps. Older than ten minutes is labeled stale; more than two minutes ahead is labeled future. Reported data is not independently verified. Charging power, battery size, energy and costs are not inferred.")
}
