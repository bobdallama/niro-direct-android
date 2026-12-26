package io.github.bobdallama.nirodirect

/** The same rules as the iPhone version. About right for every Niro EV battery, in kWh. Other cars have their own in [CarKind]. */
internal const val PACK = 64.0
/** Faster than this, in kW, is a public fast charger. */
internal const val FAST = 12.0

/** The rate the car reports. A 2022 Niro EV sends 0 even on a fast charger, which says nothing. */
private fun CarStatus.rate() = chargeKw?.takeIf { charging && it >= 0.5 }
private fun CarStatus.carMinutes() = minutesLeft?.takeIf { charging && it > 0 }
/** The average power that reaches [limit] in the car's own time left. Too rough close to the limit. */
private fun CarStatus.worked(limit: Int?): Double? {
    val need = (limit ?: return null) - (soc ?: return null)
    return if (need >= 5) need / 100.0 * pack / ((carMinutes() ?: return null) / 60.0) else null
}

internal fun CarStatus.fast() = charging && (rate()?.let { it > FAST } ?: cable?.takeIf { it > 0 }?.let { it == 1 } ?: worked(limitAc)?.let { it > FAST } ?: false)

/** The limit that applies now: the fast charger's while on one, else the home charger's. */
fun CarStatus.limitNow() = if (fast()) limitDc ?: limitAc else limitAc

/** 1, 2 or 3, or null when it can't be told. */
fun CarStatus.chargeLevel(): Int? = when {
    !charging -> null
    fast() -> 3
    else -> (rate() ?: worked(limitAc))?.let { if (it > 2) 2 else 1 }
}

/** Such as "1 h 20 min left", as of the last data. The car's own estimate comes first, because it allows for charging slowing down. */
fun CarStatus.timeLeft(): String? {
    if (!charging || batteryAt != null) return null
    val need = (limitNow() ?: 100) - (soc ?: return null)
    if (need <= 0) return null
    val m = carMinutes() ?: rate()?.let { Math.round(need / 100.0 * pack / it * 12).toInt() * 5 }?.coerceAtLeast(5) ?: return null
    return when { m < 60 -> "$m min left"; m % 60 == 0 -> "${m / 60} h left"; else -> "${m / 60} h ${m % 60} min left" }
}

/** Below these, in percent, the 12V battery is getting low, and is low. */
internal const val V12_AMBER = 65
internal const val V12_RED = 50

/** The 12V level when it is low, else null. A 0 says that the car doesn't know, because it couldn't have sent it otherwise. */
fun CarStatus.low12v(): Int? = battery12v?.takeIf { it in 1 until V12_RED }

/** Goes after a question or a result. A command is still sent, because the car may well do it. */
fun CarStatus?.warning12v(): String = this?.low12v()?.let { " The 12V battery is low ($it%), so the car may ignore commands until it has been driven." }.orEmpty()

/** What needs attention, most important first. */
fun CarStatus.problems() = listOfNotNull(
    "Low tire".takeIf { tiresLow },
    when (open.size) { 0 -> null; 1 -> "${open[0]} open"; else -> "${open.size} open" },
    battery12v?.takeIf { it in 1 until V12_AMBER }?.let { "12V $it%" },
)
