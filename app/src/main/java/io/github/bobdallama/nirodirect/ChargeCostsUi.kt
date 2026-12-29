package io.github.bobdallama.nirodirect

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun FastChargeCost(s: UiState, a: Actions) {
    val car = s.car ?: return
    if (!car.fast()) return
    Section("Fast-charge cost")
    val c = s.history.currentFastCharge(car)
    if (c == null) {
        Note("Waiting for a new battery reading to start this session. An older session's price is never reused.")
        return
    }
    Fact("Estimated so far", c.price?.cost(c)?.let(::money) ?: "Enter this station's rate", null)
    if (c.price != null) {
        Fact("Battery energy added", String.format(Locale.US, "About %.1f kWh", c.kwh), null)
        c.atTarget(car)?.let { Fact("Estimated total at ${car.limitDc}%", money(it), null) }
    }
    Note("As of ${sessionTime(c.t1)}. Updates when Kia supplies new battery data, not continuously. Battery energy is estimated; the charger may bill more. Tax, idle fees and billing rounding are not included unless you put them in the session fee.")
    ChargePriceEditor(c, a, receipt = false)
}

private fun sessionTime(t: Long) = DateTimeFormatter.ofPattern("MMM d, yyyy · h:mm a", Locale.US).withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(t))

@Composable
internal fun ChargeDetails(s: UiState, a: Actions, c: Charge, back: () -> Unit) {
    Head("Charging session", s, back)
    Message(s)
    Fact("First observation", sessionTime(c.t0), null)
    Fact("Last observation", sessionTime(c.t1), null)
    Fact("Observed interval", if (c.t1 > c.t0) "About ${c.observedMinutes.roundToInt()} min" else "Only one reading", null)
    Fact("Battery", "${c.from}% → ${c.to}% (+${c.to - c.from}%)", null)
    Fact("Energy added to battery", String.format(Locale.US, "About %.1f kWh", c.kwh), null)
    Fact("Charging type", if (c.fast) "Fast charging (detected)" else "AC / not detected as fast", null)
    c.odo?.let { Fact("Odometer", "$it ${if (s.history.km) "km" else "mi"}", null) }
    val power = s.history.log.filter { it.t in c.t0..c.t1 }.mapNotNull { it.kw }
    power.maxOrNull()?.let { Fact("Highest reported power", String.format(Locale.US, "%.1f kW", it), null) }
    if (c.t1 > c.t0 && c.kwh > 0) Fact("Average over observed interval", String.format(Locale.US, "About %.1f kW", c.kwh / (c.observedMinutes / 60.0)), null)
    Section("Cost")
    Fact(if (c.paid != null) "Receipt total (entered)" else "Estimated cost", c.estimate(s.prefs)?.let(::money) ?: "No price entered", null)
    if (c.fast) {
        c.price?.let { Fact("Session tariff", it.text(), null) }
        ChargePriceEditor(c, a, receipt = true)
    } else {
        Note("Uses your home electricity price and low-rate settings, with 12% added for charging losses.")
    }
    Section("About this record")
    Note("Times bracket Kia observations, not exact plug-in and unplug times. Gaps or driving between readings can make the energy and duration inaccurate. Per-minute costs use this observed interval. Fast-charge energy uses the battery increase without the home charging-loss allowance. The receipt total, if entered, replaces the estimate in monthly costs.")
    Note("Based on a ${Pack(s.history.pack, true).text} battery. Station name, location, charger-meter energy and a full charging curve were not recorded. Unknown details are left out.")
}

internal fun chargeNumber(text: String, max: Double): Double? = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..max }

@Composable
private fun ChargePriceEditor(c: Charge, a: Actions, receipt: Boolean) {
    var editing by rememberSaveable(c.t0) { mutableStateOf(c.price == null && c.paid == null) }
    if (!editing) {
        TextButton({ editing = true }) { Text(if (receipt) "Edit session cost" else "Edit fast-charge rate") }
        return
    }
    // Stage edits locally. A station price applies only after Save, and only to this session.
    var unit by rememberSaveable(c.t0) { mutableStateOf(c.price?.unit ?: FastUnit.KWH) }
    var rate by rememberSaveable(c.t0, c.price) { mutableStateOf(c.price?.rate?.toString().orEmpty()) }
    var fee by rememberSaveable(c.t0, c.price) { mutableStateOf(c.price?.fee?.toString().orEmpty()) }
    var paid by rememberSaveable(c.t0, c.paid) { mutableStateOf(c.paid?.toString().orEmpty()) }
    val rateNumber = chargeNumber(rate, 1000.0)
    val feeNumber = if (fee.isBlank()) 0.0 else chargeNumber(fee, 10000.0)
    val paidNumber = if (paid.isBlank()) null else chargeNumber(paid, 100000.0)
    val tariffValid = rateNumber != null && feeNumber != null
    val valid = (tariffValid || receipt && paidNumber != null && rate.isBlank() && fee.isBlank()) && (!receipt || paid.isBlank() || paidNumber != null)
    Pick("Billing unit", FastUnit.entries, unit, { it.label }) { unit = it }
    ChargeAmountField("Rate ($/${if (unit == FastUnit.KWH) "kWh" else "min"})", rate, { rate = it }, rate.isNotBlank() && rateNumber == null)
    ChargeAmountField("Session fee ($, optional)", fee, { fee = it }, fee.isNotBlank() && feeNumber == null)
    if (receipt) ChargeAmountField("Receipt total ($, optional)", paid, { paid = it }, paid.isNotBlank() && paidNumber == null)
    Note("Enter dollars, for example 0.48 per kWh. Zero means free. This rate is saved for this session only.${if (receipt) " A receipt total overrides the calculated estimate." else ""}")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({
            if (valid) {
                a.setChargeCost(c.t0, if (tariffValid) FastPrice(unit, rateNumber!!, feeNumber!!) else null, if (receipt) paidNumber else c.paid)
                editing = false
            }
        }, enabled = valid) { Text("Save session cost") }
        TextButton({ editing = false }) { Text("Cancel") }
    }
    if (c.price != null || c.paid != null) TextButton({ a.setChargeCost(c.t0, null, null); editing = false }) { Text("Remove session cost") }
}

@Composable
private fun ChargeAmountField(label: String, value: String, set: (String) -> Unit, error: Boolean) =
    OutlinedTextField(value, { set(it.take(12)) }, Modifier.fillMaxWidth().padding(vertical = 4.dp), label = { Text(label) },
        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), isError = error)

@Composable
internal fun FindCharger(s: UiState, a: Actions) {
    var open by rememberSaveable { mutableStateOf(false) }
    OutlinedButton({ open = true }, Modifier.fillMaxWidth().padding(vertical = 8.dp)) { Text("Find a charger") }
    if (open) AlertDialog(onDismissRequest = { open = false }, confirmButton = {},
        dismissButton = { TextButton({ open = false }) { Text("Cancel") } }, title = { Text("Find a charger") }, text = {
            Column {
                val spot = s.car?.spot?.takeIf { !s.demo && it.lat.isFinite() && it.lon.isFinite() && it.lat in -90.0..90.0 && it.lon in -180.0..180.0 }
                Note(if (spot == null) "No car position available. Google Maps can search near you; choose an area in PlugShare." else "Search near the car's last reported position. Choosing a provider sends those coordinates to it. The position may be old.")
                ChargerMap.entries.forEach { provider ->
                    TextButton({ open = false; a.openLink(provider.link(spot)) }, Modifier.fillMaxWidth()) { Text(provider.label) }
                }
                Note("Opens the provider's app or website. Check connector compatibility, access, price and availability there.")
            }
        })
}
