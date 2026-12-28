package io.github.bobdallama.nirodirect

import android.content.SharedPreferences
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Something to try on a real car. The names are saved, so keep them. [only] is for one country, [other] for cars that aren't a Niro, and [text] can differ by country. */
enum class Check(val title: String, val only: Region? = null, val other: Boolean = false, val text: (Region) -> String) {
    UPDATE("Updating", text = { "You got this version from inside the app, and you were still signed in." }),
    LAYOUT("New layout", text = { "You can find everything you used before, and tapping the small signs beside the car does what you expect." }),
    LOCK("Lock and unlock", text = { "The car itself really locks and unlocks." }),
    WALK_AWAY("Walk-away lock", text = { "Keep the key with you and stay near the car. Set it up under Lock. With the phone locked, disconnect Bluetooth and check the countdown, Cancel, reconnect cancellation, and the actual lock after your chosen delay. Also try with the app swiped away. Android 12 or later." }),
    CLIMATE("Climate", text = { "It starts and stops in the car." }),
    EXTRAS("Seats, wheel and defrost", text = { "They come on with climate. Skip what your car doesn't have." }),
    AUTO("Auto climate", text = { "The outside temperature is right, and the car heats or cools." + if (it == Region.CANADA) " After your Kia PIN, it carries on by itself." else "" }),
    PREHEAT("Preheat", text = { "It starts climate at the right time, also while the phone is locked, and the Stop button works." + if (it == Region.CANADA) " Start climate in the app once first, for your Kia PIN." else "" }),
    MODEL("Your EV3, EV6 or EV9", other = true, text = { "The picture and battery size are right, and battery, range, lock and doors match the car. Try climate outdoors first, with and without a seat on." }),
    CHARGE("Charging", text = { "Start and Stop work while the car is plugged in." }),
    PRECONDITION("Battery preconditioning", text = { "Only if your car has it. Under More, tap Copy car data and paste it in a message. Then turn preconditioning on, in the car or in Kia's app. Tap Refresh from the car, copy again and send both. Does Car status show On?" }),
    LIMITS("Charge limits", text = { "A limit you save here also changes in the car." }),
    KEPT("Battery and range", Region.CANADA, text = { "They still show after you close the app and open it again." }),
    FIND("Find my car", text = { "The selected map opens where the car is. Try ABRP under More, Maps app; it should show a route destination at the car." }),
    PICTURE("Car picture", text = { "It matches your car's years and color before you change it yourself." }),
    WIDGETS("Widgets", text = { "They match the app, and update by themselves within an hour or two." }),
    ALERTS("Car alerts", text = { "They come when they should, and not when they shouldn't." }),
    HISTORY("Charging history", text = { "After charging at home, the start and end levels are about right." }),
}

/** [version] is the one it was tried on. */
data class Tried(val works: Boolean, val version: String)

/** What a beta tester has tried. Kept on the phone until they copy it themselves. */
object Testing {
    private fun key(c: Check) = "tried${c.name}"
    fun checks(s: UiState) = Check.entries.filter { (it.only == null || it.only == s.region) && (!it.other || s.kind.model != Model.NIRO) }

    fun load(p: SharedPreferences): Map<Check, Tried> = Check.entries.mapNotNull { c ->
        p.getString(key(c), null)?.split('|', limit = 2)?.takeIf { it.size == 2 }?.let { c to Tried(it[0] == "works", it[1]) }
    }.toMap()

    /** Null forgets the answer. */
    fun save(p: SharedPreferences, c: Check, works: Boolean?) = p.edit().putString(key(c), works?.let { "${if (it) "works" else "problem"}|${Updates.installed}" }).apply()

    /** For the developer. It has nothing about who the person is, the car's ID or where it is. */
    fun report(s: UiState, phone: String = "${Build.MANUFACTURER} ${Build.MODEL}"): String {
        val all = checks(s)
        fun list(title: String, of: List<Check>, line: (Check) -> String) = if (of.isEmpty()) null else "$title:\n" + of.joinToString("\n") { "- " + line(it) }
        fun tried(c: Check) = c.title + s.tried[c]!!.version.let { if (it == Updates.installed.toString()) "" else " (on $it)" }
        return listOfNotNull(
            listOfNotNull(phone, s.region.label, s.cars.firstOrNull { it.slot == s.slot }?.year?.let { "$it ${s.kind.model.label}" }).joinToString(", "),
            list("Problem", all.filter { s.tried[it]?.works == false }, ::tried), list("Works", all.filter { s.tried[it]?.works == true }, ::tried),
            list("Not tried", all.filter { it !in s.tried }) { it.title }).joinToString("\n\n")
    }
}

@Composable
internal fun TestList(s: UiState, a: Actions) {
    var open by rememberSaveable { mutableStateOf(false) }
    val all = Testing.checks(s)
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Close" else "Open") { open = !open }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Help test this beta", color = P.cyan, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Note("${all.count { it in s.tried }} of ${all.size} tried")
        }
        Text(if (open) "▾" else "▸", Modifier.padding(horizontal = 12.dp).clearAndSetSemantics { }, color = P.dim, fontSize = 26.sp)
    }
    if (!open) return
    Note("Try these when it suits you, in any order. Stay near the car the first time, and keep the key with you.")
    all.forEach { c ->
        val was = s.tried[c]
        Column(Modifier.padding(top = 14.dp)) {
            Text(c.title, color = P.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Note(c.text(s.region) + if (was != null && was.version != Updates.installed.toString()) " Tried on ${was.version}." else "")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(true to "Works", false to "Problem").forEach { (works, label) ->
                    // Tapping the same answer again takes it back.
                    FilterChip(was?.works == works, { a.setTried(c, if (was?.works == works) null else works) }, { Text(label) }, Modifier.semantics { contentDescription = "${c.title}: $label" },
                        colors = FilterChipDefaults.filterChipColors(labelColor = P.text, selectedContainerColor = if (works) P.green else P.red, selectedLabelColor = P.bg))
                }
            }
        }
    }
    Button({ a.copyReport(Testing.report(s)) }, Modifier.padding(top = 14.dp, bottom = 4.dp), enabled = all.any { it in s.tried }) { Text("Copy my results") }
    Note("Then paste them in a message to the developer, and say what went wrong for any problem. They include your phone's model and Android version, your country and the car's model year. Nothing is sent by itself.")
}
