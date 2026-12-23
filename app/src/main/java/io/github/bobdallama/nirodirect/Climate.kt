package io.github.bobdallama.nirodirect

import org.json.JSONArray
import org.json.JSONObject

enum class Seat(val label: String) { OFF("Off"), HEAT("Heat"), COOL("Cool") }

/** What can run along with climate. Everything is off unless the person turns it on. */
data class Extras(val defrost: Boolean = false, val rear: Boolean = false, val wheel: Boolean = false, val driver: Seat = Seat.OFF, val passenger: Seat = Seat.OFF) {
    fun json(): JSONObject = JSONObject().put("defrost", defrost).put("rear", rear).put("wheel", wheel).put("driver", driver.name).put("passenger", passenger.name)

    /** Such as "Defrost, driver seat heat". Empty when nothing is on. */
    fun text() = listOfNotNull(
        "defrost".takeIf { defrost }, "rear defrost".takeIf { rear }, "heated wheel".takeIf { wheel },
        "driver seat ${driver.label.lowercase()}".takeIf { driver != Seat.OFF }, "passenger seat ${passenger.label.lowercase()}".takeIf { passenger != Seat.OFF },
    ).joinToString().replaceFirstChar { it.uppercase() }

    companion object {
        private fun seat(name: String) = Seat.entries.firstOrNull { it.name == name } ?: Seat.OFF
        fun from(o: JSONObject?) = if (o == null) Extras() else Extras(o.optBoolean("defrost"), o.optBoolean("rear"), o.optBoolean("wheel"), seat(o.optString("driver")), seat(o.optString("passenger")))
    }
}

/** Climate settings saved under a name. [temp] is in the degrees of the region it was saved in. */
data class Preset(val name: String, val temp: Int, val minutes: Int, val extras: Extras)

internal const val MAX_PRESETS = 8

internal fun List<Preset>.toText(): String =
    JSONArray(map { JSONObject().put("name", it.name).put("temp", it.temp).put("minutes", it.minutes).put("extras", it.extras.json()) }).toString()

/** Leaves out anything that isn't valid for [region]. */
internal fun presetsFrom(text: String?, region: Region): List<Preset> = runCatching {
    val a = JSONArray(text ?: return emptyList())
    (0 until a.length()).mapNotNull { a.optJSONObject(it) }
        .map { Preset(it.optString("name"), it.optInt("temp"), it.optInt("minutes"), Extras.from(it.optJSONObject("extras"))) }
        .filter { it.name.isNotBlank() && it.temp in region.temps && it.minutes in RUN_RANGE }
}.getOrDefault(emptyList())

/** The limits Kia accepts, in percent. */
val LIMITS = listOf(50, 60, 70, 80, 90, 100)

/** Where the car last was. */
data class Spot(val lat: Double, val lon: Double) {
    companion object {
        /** Null when Kia has no position, which it can also send as 0, 0. */
        fun of(lat: Any?, lon: Any?): Spot? {
            val a = lat.number() ?: return null
            val b = lon.number() ?: return null
            return if ((a == 0.0 && b == 0.0) || a !in -90.0..90.0 || b !in -180.0..180.0) null else Spot(a, b)
        }
    }
}
