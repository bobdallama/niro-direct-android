package io.github.bobdallama.nirodirect

import org.json.JSONObject
import kotlin.math.roundToInt

/** The outside temperatures that can be chosen, in °F. */
internal val EDGES = 49..69
internal val MILD = 30..95

/**
 * Picks heat or cool from the temperature outside. [heat] and [cool] are in the degrees of the region.
 * The outside temperatures are in °F: it heats below [edge], and from [mildLo] to [mildHi] it is mild.
 */
data class AutoClimate(
    val on: Boolean = false, val heat: Int, val cool: Int, val heatWith: Extras = Extras(), val coolWith: Extras = Extras(),
    val edge: Int = 59, val mild: Boolean = false, val mildLo: Int = 50, val mildHi: Int = 70,
) {
    /** What to start at [celsius] outside. */
    fun plan(celsius: Double, minutes: Int): AutoPlan {
        val f = celsius * 1.8 + 32
        val heating = f < edge
        return AutoPlan(Preset("Auto", if (heating) heat else cool, minutes, if (heating) heatWith else coolWith), heating, celsius, mild && f.roundToInt() in mildLo..mildHi)
    }

    fun json(): String = JSONObject().put("on", on).put("heat", heat).put("cool", cool).put("heatWith", heatWith.json()).put("coolWith", coolWith.json())
        .put("edge", edge).put("mild", mild).put("mildLo", mildLo).put("mildHi", mildHi).toString()

    companion object {
        /** About what the iPhone version starts with. */
        fun usual(r: Region) = if (r == Region.CANADA) AutoClimate(heat = 22, cool = 21) else AutoClimate(heat = 72, cool = 70)

        /** Anything missing or out of range goes back to the usual. */
        fun from(text: String?, r: Region): AutoClimate = usual(r).let { u ->
            val o = runCatching { JSONObject(text ?: return u) }.getOrNull() ?: return u
            fun int(k: String, range: IntRange, usual: Int) = o.optInt(k, usual).let { if (it in range) it else usual }
            val lo = int("mildLo", MILD, u.mildLo); val hi = int("mildHi", MILD, u.mildHi)
            AutoClimate(o.optBoolean("on"), int("heat", r.temps, u.heat), int("cool", r.temps, u.cool), Extras.from(o.optJSONObject("heatWith")), Extras.from(o.optJSONObject("coolWith")),
                int("edge", EDGES, u.edge), o.optBoolean("mild"), if (lo <= hi) lo else u.mildLo, if (lo <= hi) hi else u.mildHi)
        }
    }
}

/** What auto climate chose. Nothing is sent until the person agrees. [outside] is in °C. */
data class AutoPlan(val preset: Preset, val heating: Boolean, val outside: Double, val mild: Boolean)

/** An outside temperature in °F, as shown in these degrees. */
fun Degrees.shown(f: Int): String = "${if (this == Degrees.C) ((f - 32) / 1.8).roundToInt() else f}$label"
/** One step up or down in these degrees, in °F. */
fun Degrees.step(f: Int, by: Int): Int = if (this == Degrees.C) ((((f - 32) / 1.8).roundToInt() + by) * 1.8 + 32).roundToInt() else f + by
