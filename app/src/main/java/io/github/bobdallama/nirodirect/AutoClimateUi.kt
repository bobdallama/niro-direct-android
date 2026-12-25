package io.github.bobdallama.nirodirect

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Under Climate: opens the settings, and starts it once it is on. */
@Composable
internal fun AutoRow(s: UiState, a: Actions, can: Boolean, show: (Page) -> Unit) = Row(Modifier.fillMaxWidth().padding(start = 30.dp), verticalAlignment = Alignment.CenterVertically) {
    val d = s.prefs.degrees
    Row(Modifier.weight(1f).clickable(onClickLabel = "Open the settings") { show(Page.AUTO) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Auto climate", color = P.text, fontSize = 15.sp)
            Note(if (s.auto.on) "Heats to ${d.text(s.auto.heat, s.region)} or cools to ${d.text(s.auto.cool, s.region)}" else "Heats or cools by the weather. Off.")
        }
        Text("▸", Modifier.padding(horizontal = 12.dp).clearAndSetSemantics { }, color = P.dim, fontSize = 26.sp)
    }
    if (s.auto.on) TextButton(a.startAuto, Modifier.semantics { contentDescription = "Start auto climate" }, enabled = can) { Text("Start") }
}

/** Says what the weather is and what it chose, before anything is sent to the car. */
@Composable
internal fun AutoQuestion(s: UiState, a: Actions) {
    val p = s.autoPlan ?: return
    val d = s.prefs.degrees
    val with = p.preset.extras.text().let { if (it.isEmpty()) "" else " With: $it." }
    AlertDialog(a.dropAuto, { TextButton({ a.dropAuto(); a.startPreset(p.preset) }) { Text(if (p.mild) "Start anyway" else "Start") } }, dismissButton = { TextButton(a.dropAuto) { Text("Cancel") } },
        title = { Text("${s.who}${if (p.heating) "Heat" else "Cool"} to ${d.text(p.preset.temp, s.region)}?") },
        text = { Text("It's ${d.outside(p.outside)}${if (p.mild) ", which you set as mild, so the car may not need it" else ""}. Runs for ${p.preset.minutes} minutes from the main battery.$with $SLOW_NOTE${s.car.warning12v()}") })
}

@Composable
internal fun AutoScreen(s: UiState, a: Actions, back: () -> Unit) {
    val auto = s.auto
    val d = s.prefs.degrees
    Head("Auto climate", s, back)
    Note("Looks up the temperature outside, then heats or cools. Start asks you first. If Preheat is on, it uses these settings too, and starts by itself.")
    Toggle("Auto climate", "Each time you tap Start, and each time Preheat runs, sends the car's position, rounded to about half a mile, to Open-Meteo for the weather" + if (s.region == Region.CANADA) ". Kia needs your PIN to give the position." else "", auto.on) { a.setAuto(auto.copy(on = it)) }
    if (!auto.on) return

    // Inside temperatures are kept in the region's own degrees, and outside ones in °F.
    @Composable fun inside(label: String, v: Int, set: (Int) -> Unit) = Stepper(label, d.text(v, s.region), v > s.region.temps.first, v < s.region.temps.last) { set(v + it) }
    @Composable fun outside(label: String, v: Int, range: IntRange, set: (Int) -> Unit) = Stepper(label, d.shown(v), d.step(v, -1) in range, d.step(v, 1) in range) { set(d.step(v, it)) }

    Section("When it's cold")
    outside("Heat below, outside", auto.edge, EDGES) { a.setAuto(auto.copy(edge = it)) }
    inside("Heat to", auto.heat) { a.setAuto(auto.copy(heat = it)) }
    auto.heatWith.let { e ->
        fun set(x: Extras) = a.setAuto(auto.copy(heatWith = x))
        fun seat(on: Boolean) = if (on) Seat.HEAT else Seat.OFF
        Toggle("Defrost", null, e.defrost) { set(e.copy(defrost = it)) }
        Toggle("Rear defrost", null, e.rear) { set(e.copy(rear = it)) }
        Toggle(if (s.region == Region.CANADA) "Heated wheel" else "Heated wheel and mirrors", null, e.wheel) { set(e.copy(wheel = it)) }
        Toggle("Driver seat heat", null, e.driver == Seat.HEAT) { set(e.copy(driver = seat(it))) }
        Toggle("Passenger seat heat", null, e.passenger == Seat.HEAT) { set(e.copy(passenger = seat(it))) }
    }

    Section("When it's warmer")
    inside("Cool to", auto.cool) { a.setAuto(auto.copy(cool = it)) }
    auto.coolWith.let { e ->
        fun set(x: Extras) = a.setAuto(auto.copy(coolWith = x))
        fun seat(on: Boolean) = if (on) Seat.COOL else Seat.OFF
        Toggle("Driver seat cooling", null, e.driver == Seat.COOL) { set(e.copy(driver = seat(it))) }
        Toggle("Passenger seat cooling", null, e.passenger == Seat.COOL) { set(e.copy(passenger = seat(it))) }
    }
    Note("If your car doesn't have one of these, leave it off, because the car may refuse to start climate. The run time is the one on the Climate page, ${s.minutes} minutes.")

    Section("Mild weather")
    Toggle("Watch for mild weather", "Start says so first, because the car may not need it. Preheat doesn't start.", auto.mild) { a.setAuto(auto.copy(mild = it)) }
    if (auto.mild) {
        outside("Mild from, outside", auto.mildLo, MILD.first..auto.mildHi) { a.setAuto(auto.copy(mildLo = it)) }
        outside("Mild up to, outside", auto.mildHi, auto.mildLo..MILD.last) { a.setAuto(auto.copy(mildHi = it)) }
    }
}
