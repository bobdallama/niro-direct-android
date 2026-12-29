package io.github.bobdallama.nirodirect

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable
internal fun <T> SessionChoice(label: String, values: List<T>, selected: T, text: (T) -> String, choose: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton({ open = true }, Modifier.semantics { contentDescription = "$label: ${text(selected)}" }) { Text("$label: ${text(selected)} ▾") }
        DropdownMenu(open, { open = false }) {
            values.forEach { value -> DropdownMenuItem(text = { Text(text(value)) }, onClick = { choose(value); open = false }) }
        }
    }
}

@Composable
internal fun SessionChargerEditor(s: UiState, a: Actions, c: Charge) {
    Section("Charger")
    Fact("Saved charger", c.charger.label, null)
    if (c.charger.source == ChargerSource.HOME_GPS) Note("Matched saved Home GPS. You can change this manually.")
    var editing by rememberSaveable(s.slot, c.t0) { mutableStateOf(false) }
    var place by rememberSaveable(s.slot, c.t0) { mutableStateOf(c.charger.place) }
    var brand by rememberSaveable(s.slot, c.t0) { mutableStateOf(c.charger.brand) }
    var name by rememberSaveable(s.slot, c.t0) { mutableStateOf(c.charger.other) }
    if (!editing) {
        TextButton({ place = c.charger.place; brand = c.charger.brand; name = c.charger.other; editing = true }) {
            Text(if (c.charger == SessionCharger()) "Set charger" else "Edit charger")
        }
        return
    }
    Pick("Charging location", ChargePlace.entries, place, { it.label }) { place = it }
    SessionChoice("Charger brand", listOf<ChargerBrand?>(null) + ChargerBrand.entries, brand, { it?.label ?: "Not specified" }) { brand = it }
    val clean = name.trim().replace(Regex("\\s+"), " ")
    val validName = clean.length <= 48 && clean.none { it.isISOControl() }
    if (brand == ChargerBrand.OTHER) {
        OutlinedTextField(name, { name = it.take(96) }, Modifier.fillMaxWidth().padding(vertical = 4.dp),
            label = { Text("Other charger brand") }, singleLine = true, isError = !validName,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text))
        Note("Optional, up to 48 characters. You can use a home charger brand, a local network or another name.")
    }
    Note("Choose the brand shown at the charger. Ten common networks and Other are available; this does not identify a PlugShare station automatically.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({
            a.setSessionCharger(s.slot, c.t0, SessionCharger(place, brand, if (brand == ChargerBrand.OTHER) clean else "")); editing = false
        }, enabled = brand != ChargerBrand.OTHER || validName) { Text("Save charger") }
        TextButton({ editing = false }) { Text("Cancel") }
    }
    if (c.charger != SessionCharger()) TextButton({ a.setSessionCharger(s.slot, c.t0, SessionCharger()); editing = false }) { Text("Remove charger") }
}

@Composable
internal fun SessionHistory(s: UiState, a: Actions, open: (Charge) -> Unit) {
    var order by rememberSaveable(s.slot) { mutableStateOf(ChargeOrder.NEWEST) }
    var place by rememberSaveable(s.slot) { mutableStateOf<ChargePlace?>(null) }
    var brand by rememberSaveable(s.slot) { mutableStateOf<String?>(null) }
    var shown by rememberSaveable(s.slot) { mutableIntStateOf(10) }
    Pick("Sort sessions", ChargeOrder.entries, order, { it.label }) { order = it; shown = 10 }
    SessionChoice("Show location", listOf<ChargePlace?>(null) + ChargePlace.entries, place, { it?.label ?: "All locations" }) { place = it; brand = null; shown = 10 }
    val brandList = s.history.charges.filter { place == null || it.charger.place == place }
        .map { it.charger }.distinctBy { it.brandKey }.sortedBy { it.sortKey }
    val choices = listOf<Pair<String?, String>>(null to "All brands") + brandList.map { it.brandKey to it.brandLabel }
    SessionChoice("Show brand", choices.map { it.first }, brand, { key -> choices.firstOrNull { it.first == key }?.second ?: "Previous filter" }) { brand = it; shown = 10 }
    val list = s.history.sessions(order, place, brand)
    val filtered = s.history.copy(charges = list)
    val now = java.time.YearMonth.now()
    listOf("This month" to now, "Last month" to now.minusMonths(1)).forEach { (label, month) ->
        Fact(label, filtered.month(month, s.prefs)?.let { "About $it" } ?: "None recorded", null)
    }
    if (place != null || brand != null) {
        Note("Totals and sessions follow these filters.")
        TextButton({ place = null; brand = null; shown = 10 }) { Text("Show all sessions") }
    }
    Section("Charging sessions")
    if (s.history.charges.isEmpty()) Note("Nothing yet. The app records a session when it observes charging or a battery increase.")
    else if (list.isEmpty()) Note("No sessions match these filters.")
    list.take(shown).forEach { c ->
        SessionSummary(c, s.prefs) { open(c) }
    }
    if (list.size > shown) TextButton({ shown += 10 }) { Text("Show more sessions") }
    if (list.any { it.estimate(s.prefs) == null }) Note("Monthly costs include only sessions with a known price. Unpriced sessions are not counted as free.")
}

@Composable
internal fun SessionSummary(c: Charge, prefs: Prefs, open: () -> Unit) {
    val stamp = java.time.format.DateTimeFormatter.ofPattern("MMM d", java.util.Locale.US).withZone(java.time.ZoneId.systemDefault()).format(java.time.Instant.ofEpochMilli(c.t1))
    Link("$stamp · ${c.from} to ${c.to}%", "${c.charger.label} · ${kotlin.math.round(c.kwh).toInt()} kWh" + (if (c.fast) " · fast" else "") +
        (c.estimate(prefs)?.let { " · " + money(it) } ?: " · no price"), open)
}
