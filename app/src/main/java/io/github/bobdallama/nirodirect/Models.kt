package io.github.bobdallama.nirodirect

import android.content.SharedPreferences
import androidx.compose.ui.geometry.Offset

/** Where the lines of the home screen point, as a part of the picture's width and height. In these pictures the left side of the car is the far one. */
internal class Spots(val hood: Offset, val v12: Offset, val trunk: Offset, val lock: Offset, val door: Offset, val farDoor: Offset, val tire: Offset, val plug: Offset)

/** The cars this app knows, with the same numbers as the iPhone version. [leaf] is the efficiency in miles per kWh that earns a leaf. The Niro's pictures and places depend on its years. */
enum class Model(val label: String, val leaf: Double, internal val picture: Int? = null, internal val spots: Spots? = null) {
    NIRO("Niro EV", 3.8),
    EV3("EV3", 3.8, R.drawable.car_ev3, Spots(Offset(0.80f, 0.37f), Offset(0.73f, 0.35f), Offset(0.09f, 0.27f), Offset(0.24f, 0.40f), Offset(0.30f, 0.45f), Offset(0.73f, 0.22f), Offset(0.45f, 0.75f), Offset(0.40f, 0.45f))),
    EV6("EV6", 3.4, R.drawable.car_ev6, Spots(Offset(0.79f, 0.46f), Offset(0.72f, 0.45f), Offset(0.10f, 0.31f), Offset(0.26f, 0.38f), Offset(0.32f, 0.45f), Offset(0.73f, 0.28f), Offset(0.47f, 0.80f), Offset(0.08f, 0.40f))),
    EV9("EV9", 2.7, R.drawable.car_ev9, Spots(Offset(0.79f, 0.34f), Offset(0.71f, 0.32f), Offset(0.09f, 0.30f), Offset(0.24f, 0.42f), Offset(0.30f, 0.47f), Offset(0.76f, 0.22f), Offset(0.43f, 0.78f), Offset(0.07f, 0.48f)));

    companion object {
        private val EV = Regex("\\bEV[ -]?([369])(?!\\d)", RegexOption.IGNORE_CASE)
        /** Null for a car that the app doesn't know. */
        fun of(name: String): Model? = EV.find(name)?.let { valueOf("EV" + it.groupValues[1]) } ?: NIRO.takeIf { name.contains("niro", ignoreCase = true) }
    }
}

/** A battery size in kWh. */
data class Pack(val kwh: Double, val long: Boolean) {
    val text get() = "${kwh.toString().removeSuffix(".0")} kWh"
    val label get() = "$text, ${if (long) "long range" else "standard range"}"
}

/** Which car it is, and its battery. Kia doesn't name the battery, so it is a guess from the year and trim until the person picks one. */
data class CarKind(val model: Model = Model.NIRO, val year: Int = 0, val trim: String = "", /** What the person picked, in kWh. */ val picked: Double? = null, private val asked: Boolean = false) {
    /** The sizes this car can have. The Niro has only one that matters here. */
    val packs: List<Pack> get() = when (model) {
        Model.NIRO -> listOf(Pack(PACK, true))
        Model.EV3 -> listOf(Pack(58.3, false), Pack(81.4, true))
        Model.EV6 -> listOf(Pack(58.0, false), Pack(77.4, true)).takeIf { year < 2025 }.orEmpty() + listOf(Pack(63.0, false), Pack(84.0, true)).takeIf { year == 0 || year >= 2025 }.orEmpty()
        Model.EV9 -> listOf(Pack(76.1, false), Pack(99.8, true))
    }
    /** An unknown trim counts as the big battery, which most of these cars have. */
    val guess: Pack get() = (SMALL.containsMatchIn(trim) && !LONG.containsMatchIn(trim)).let { small -> packs.last { it.long != small || packs.size == 1 } }
    val pack: Pack get() = packs.firstOrNull { it.kwh == picked } ?: guess
    val ask get() = model != Model.NIRO && !asked && picked == null

    companion object {
        private val SMALL = Regex("\\b(light|standard)\\b", RegexOption.IGNORE_CASE)
        private val LONG = Regex("long range|\\blr\\b", RegexOption.IGNORE_CASE)
        private const val MODEL = "seenModel"; private const val TRIM = "seenTrim"
        private fun key(m: Model, slot: Int) = "pack" + m.name + forSlot(slot)

        fun of(p: SharedPreferences, slot: Int): CarKind {
            val m = Model.entries.firstOrNull { it.name == p.getString(MODEL + forSlot(slot), null) } ?: Model.NIRO
            return CarKind(m, p.getInt("seenYear" + forSlot(slot), 0), p.getString(TRIM + forSlot(slot), "")!!, p.getFloat(key(m, slot), 0f).takeIf { it > 0 }?.let { Math.round(it * 10) / 10.0 }, p.getBoolean("asked" + key(m, slot), false))
        }
        internal fun learn(e: SharedPreferences.Editor, c: Car) { e.putString(MODEL + forSlot(c.slot), c.model.name).putString(TRIM + forSlot(c.slot), c.trim) }
        /** Null means that the person doesn't know, so the guess stays. */
        fun pick(p: SharedPreferences, slot: Int, m: Model, kwh: Double?) = p.edit().apply { if (kwh != null) putFloat(key(m, slot), kwh.toFloat()) }.putBoolean("asked" + key(m, slot), true).apply()
    }
}

/** The status with what this app knows about the car. Everything outside [KiaService] reads it through here. */
fun KiaService.read(p: SharedPreferences): CarStatus {
    val car = status()
    CarLook.learn(p, cars)
    return car.copy(pack = CarKind.of(p, slot).pack.kwh)
}
