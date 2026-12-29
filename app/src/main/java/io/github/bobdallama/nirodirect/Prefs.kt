package io.github.bobdallama.nirodirect

import android.content.SharedPreferences
import java.net.URLEncoder
import kotlin.math.roundToInt

/** How temperatures are shown. What is sent to the car stays in the region's own degrees. */
enum class Degrees(val label: String) {
    F("°F"), C("°C");

    /** [temp] is in the degrees of [region]. Half degrees keep every °F step apart when shown in °C. */
    fun text(temp: Int, region: Region): String = when {
        label == region.degrees -> "$temp$label"
        this == C -> ((temp - 32) / 1.8 * 2).roundToInt().let { if (it % 2 == 0) "${it / 2}" else "${it / 2}.5" } + label
        else -> "${(temp * 1.8 + 32).roundToInt()}$label"
    }

    fun outside(celsius: Double) = "${(if (this == C) celsius else celsius * 1.8 + 32).roundToInt()}° outside"
}

enum class WidgetLook(val label: String) { AUTO("Like the phone"), LIGHT("Light"), DARK("Dark") }

enum class MapsApp(val label: String) {
    PHONE("Phone's choice"), GOOGLE("Google Maps"), WAZE("Waze"), ABRP("ABRP");

    /** Opens in the app, or in the browser if it isn't installed. [name] is already safe for a link. */
    fun link(s: Spot, name: String) = when (this) {
        PHONE -> "geo:${s.lat},${s.lon}?q=${s.lat},${s.lon}($name)"
        GOOGLE -> "https://www.google.com/maps/search/?api=1&query=${s.lat}%2C${s.lon}"
        WAZE -> "https://waze.com/ul?ll=${s.lat}%2C${s.lon}"
        // Empty origin uses the phone's position; coordinates avoid ambiguous address lookup.
        ABRP -> "https://abetterrouteplanner.com/?destinations=" + URLEncoder.encode("[{},{\"lat\":${s.lat},\"lon\":${s.lon}}]", "UTF-8")
    }
}

/** Settings that are the same for every car. */
data class Prefs(val degrees: Degrees = Degrees.F, val look: WidgetLook = WidgetLook.AUTO, val maps: MapsApp = MapsApp.PHONE, val weather: Boolean = false, /** Dollars per kWh at home, or 0 when it is not set. */ val price: Double = 0.0,
    /** Low-rate hours, as entered by hand. Use [rates], which also knows the [plan]. */ val lowOn: Boolean = false, val lowFrom: Int = 23, val lowTo: Int = 7, val lowPrice: Double = 0.0, val plan: Plan? = null, val charger: HomeCharger = HomeCharger.LEVEL_2, val home: HomeLocation? = null) {
    fun save(p: SharedPreferences) = p.edit().putString("degrees", degrees.name).putString(LOOK, look.name).putString("mapsApp", maps.name).putBoolean("weather", weather).putFloat("price", price.toFloat())
        .putBoolean("lowOn", lowOn).putInt("lowFrom", lowFrom).putInt("lowTo", lowTo).putFloat("lowPrice", lowPrice.toFloat()).putString("plan", plan?.json()).putString("homeCharger", charger.name).putString("homeLocation", home?.json()).apply()

    companion object {
        private const val LOOK = "widgetLook"
        private inline fun <reified T : Enum<T>> SharedPreferences.pick(key: String, usual: T) = enumValues<T>().firstOrNull { it.name == getString(key, null) } ?: usual
        fun look(p: SharedPreferences) = p.pick(LOOK, WidgetLook.AUTO)
        fun from(p: SharedPreferences, r: Region) = Prefs(p.pick("degrees", if (r == Region.CANADA) Degrees.C else Degrees.F), look(p), p.pick("mapsApp", MapsApp.PHONE), p.getBoolean("weather", false), p.dollars("price"),
            p.getBoolean("lowOn", false), p.getInt("lowFrom", 23), p.getInt("lowTo", 7), p.dollars("lowPrice"), Plan.saved(p.getString("plan", null)), p.pick("homeCharger", HomeCharger.LEVEL_2), HomeLocation.from(p.getString("homeLocation", null)))
        private fun SharedPreferences.dollars(key: String) = Math.round(getFloat(key, 0f) * 10000.0) / 10000.0
    }
}
