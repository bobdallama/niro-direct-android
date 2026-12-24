package io.github.bobdallama.nirodirect

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate

@Composable
internal fun LowRateLink(s: UiState, show: (Page) -> Unit) {
    val r = s.prefs.rates()
    Link("Low-rate hours", if (!r.on) "For power plans with cheaper hours. Off." else r.text() + if (r.lowAt(Instant.now())) " · low rate now" else "") { show(Page.RATES) }
}

/** A price in cents. Empty means that it is not set. */
private fun typedCents(t: String): Double? = if (t.isBlank()) 0.0 else t.replace(',', '.').toDoubleOrNull()?.takeIf { it in 1.0..200.0 }?.div(100)

@Composable
internal fun CentsField(label: String, text: String, change: (String) -> Unit) =
    OutlinedTextField(text, { change(it.take(6)) }, Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text(label) }, singleLine = true, isError = typedCents(text) == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))

/** One price, or both with low-rate hours on. */
@Composable
internal fun PriceFields(s: UiState, a: Actions) {
    val r = s.prefs.rates()
    fun shown(v: Double) = if (v > 0) cents(v) else ""
    // With other prices these are new fields, also when they changed while another page was on top.
    key(r.regular, r.low, r.on) {
        var regular by rememberSaveable { mutableStateOf(shown(r.regular)) }
        var low by rememberSaveable { mutableStateOf(shown(r.low)) }
        if (r.on) CentsField("Low rate, in cents per kWh", low) { low = it }
        CentsField(if (r.on) "Regular rate, in cents per kWh" else "Cents per kWh, such as 14", regular) { regular = it }
        val good = typedCents(regular) != null && (!r.on || typedCents(low) != null)
        Button({
            val p = s.prefs.byHand()
            a.setPrefs(p.copy(price = typedCents(regular)!!, lowPrice = if (r.on) typedCents(low)!! else p.lowPrice))
        }, Modifier.padding(vertical = 8.dp), enabled = good && (regular != shown(r.regular) || (r.on && low != shown(r.low)))) { Text(if (r.on) "Save prices" else "Save price") }
    }
}

@Composable
internal fun RatesScreen(s: UiState, a: Actions, show: (Page) -> Unit, back: () -> Unit) {
    val p = s.prefs
    val r = p.rates()
    Head("Low-rate hours", s, back)
    Note("For power plans where electricity costs less at some hours.")
    Toggle("Low-rate hours", "Warns you before charging at the regular rate, and prices your charging history", r.on) { a.setPrefs(p.copy(lowOn = it)) }
    if (s.region == Region.US) Link(if (p.plan == null) "Find my plan" else "Your plan", p.plan?.let { "${it.company}: ${it.name}. Prices from ${it.since()}. Tap to change" } ?: "Fills in the hours and prices for more than 50 US power companies") { show(Page.PLANS) }
    if (!r.on) return

    Section("Hours")
    // Skips over the other end, because the two can't be the same.
    fun step(h: Int, by: Int, other: Int) = ((h + by + 24) % 24).let { if (it == other) (it + by + 24) % 24 else it }
    Stepper("Starts", clock(r.from), true, true) { a.setPrefs(p.byHand().copy(lowFrom = step(r.from, it, r.to))) }
    Stepper("Ends", clock(r.to), true, true) { a.setPrefs(p.byHand().copy(lowTo = step(r.to, it, r.from))) }
    if (p.plan == null) Note("The same every day.") else Note("Changing the hours or prices by hand removes the plan.")

    Section("Prices")
    PriceFields(s, a)
    Note("Include fuel and other charges per kWh if your bill lists them.")

    Section("Your charger")
    Pick("Home charger", HomeCharger.entries, p.charger, { it.label }) { a.setPrefs(p.copy(charger = it)) }
    Note("Level 1 is a regular outlet. Level 2 is a wall charger or a dryer outlet.")
    val car = s.car
    if (car != null) p.chargeTime(car)?.let { (text, fits) -> Fact("Charge to ${car.limitAc}%", text, if (fits) null else P.amber) }

    Section("Make the car wait")
    Note("The app can't hold off charging by itself. Set the same hours in the car, so it waits after you plug in.\n\nOn the car's screen, open EV, then the scheduled charging settings. Set the off-peak hours to ${r.text()}. Menu names vary by model year.\n\nChoosing off-peak only keeps charging inside these hours, but the car may not reach its limit. Prioritizing off-peak can also charge outside them.")
}

@Composable
internal fun PlansScreen(s: UiState, a: Actions, back: () -> Unit) {
    val context = LocalContext.current
    val all = remember { Plans.load(context) }
    val month = remember { LocalDate.now().monthValue }
    var typed by rememberSaveable { mutableStateOf("") }
    var company by rememberSaveable { mutableStateOf<String?>(null) }
    var pick by remember { mutableStateOf<Plan?>(null) }
    val c = company
    BackHandler(c != null) { company = null }
    Head(c ?: "Find my plan", s) { if (c != null) company = null else back() }
    fun line(p: Plan) = p.rates(true, month).let { "${it.text()}: ${cents(it.low)}¢. Regular: ${cents(it.regular)}¢" }
    if (c == null) {
        OutlinedTextField(typed, { typed = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Power company, as on your bill") }, singleLine = true)
        val found = Plans.companies(all, typed)
        if (found.isEmpty()) Note("Not in the list. It only has companies with a recent plan that has cheaper hours. You can enter your hours and prices by hand from your bill.")
        found.forEach { name -> val n = all.count { it.company == name }; Link(name, if (n == 1) "1 plan" else "$n plans") { company = name } }
        Note("The list comes with the app, from the public OpenEI U.S. Utility Rate Database. Your search stays on this phone.")
    } else {
        Note("Choose the plan named on your bill.")
        all.filter { it.company == c }.forEach { p -> Link(p.name, line(p)) { pick = p } }
    }
    pick?.let { p ->
        AlertDialog({ pick = null }, { TextButton({ pick = null; a.setPrefs(s.prefs.copy(plan = p, lowOn = true)); back() }) { Text("Use this plan") } }, dismissButton = { TextButton({ pick = null }) { Text("Cancel") } },
            title = { Text("Use this plan?") }, text = { Text("${p.name}\n\n${line(p)}.\n\nThese prices are from ${p.since()} and may leave out taxes or fees, so compare them with your bill." + p.notes(month).let { if (it.isEmpty()) "" else "\n\n$it" }) })
    }
}
