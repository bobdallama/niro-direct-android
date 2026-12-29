package io.github.bobdallama.nirodirect

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

/** The usual power that reaches the battery at home, in kW. */
enum class HomeCharger(val label: String, val kw: Double) { LEVEL_1("Level 1", 1.2), LEVEL_2("Level 2", 7.2) }

/**
 * Cheaper hours, the same every day. [from] and [to] are whole hours, 0 to 23, and can go past midnight. The prices are in dollars per kWh, or 0 when they are not set.
 */
data class Rates(val on: Boolean = false, val from: Int = 23, val to: Int = 7, val low: Double = 0.0, val regular: Double = 0.0) {
    val hours get() = (to - from + 23) % 24 + 1
    fun text() = "${clock(from)} to ${clock(to)}"

    /** The low-rate hours that begin on [day]. Worked out on the wall clock, so they are right when it changes too. */
    private fun window(day: LocalDate, zone: ZoneId) = ZonedDateTime.of(day, LocalTime.of(from, 0), zone).toInstant() to ZonedDateTime.of(if (to <= from) day.plusDays(1) else day, LocalTime.of(to, 0), zone).toInstant()

    fun lowAt(t: Instant, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        val day = t.atZone(zone).toLocalDate()
        return listOf(day.minusDays(1), day).any { val (a, b) = window(it, zone); t >= a && t < b }
    }

    /** Milliseconds of low rate between two times. */
    private fun lowBetween(t0: Long, t1: Long, zone: ZoneId): Long {
        var sum = 0L
        var day = Instant.ofEpochMilli(t0).atZone(zone).toLocalDate().minusDays(1)
        while (true) {
            val (a, b) = window(day, zone)
            if (a.toEpochMilli() >= t1) return sum
            sum += (minOf(t1, b.toEpochMilli()) - maxOf(t0, a.toEpochMilli())).coerceAtLeast(0)
            day = day.plusDays(1)
        }
    }

    /** How much of a charge was at the low rate, 0 to 1. Only the times around it are known, so if it could have fit in the low-rate hours, it is counted there. */
    fun share(c: Charge, charger: HomeCharger, zone: ZoneId = ZoneId.systemDefault()): Double {
        if (!on || c.t1 <= c.t0) return 0.0
        val need = minOf((c.t1 - c.t0) / 3_600_000.0, c.kwh / charger.kw)
        return if (need > 0) (lowBetween(c.t0, c.t1, zone) / 3_600_000.0 / need).coerceAtMost(1.0) else 0.0
    }
}

/** 23 is "11 PM". */
fun clock(hour: Int): String = "${(hour + 11) % 12 + 1} ${if (hour < 12) "AM" else "PM"}"
fun cents(dollars: Double): String = (Math.round(dollars * 10000) / 100.0).toString().removeSuffix(".0")

/**
 * A power company's plan. [months] has one digit for each month, which says which of [seasons] applies.
 * [peak] is the highest price in cents, [weekends] says that they have other hours, and [steps] that the price goes up with use.
 */
data class Plan(val company: String, val name: String, val date: String, val months: String, val seasons: List<Season>, val peak: Double = 0.0, val weekends: Boolean = false, val steps: Boolean = false) {
    /** Whole hours, and prices in cents. */
    data class Season(val from: Int, val to: Int, val low: Double, val regular: Double)

    fun rates(on: Boolean, month: Int) = season(month).let { Rates(on, it.from, it.to, it.low / 100, it.regular / 100) }
    private fun season(month: Int) = seasons[months[month - 1].digitToInt()]

    /** "January 2025" */
    fun since(): String = LocalDate.parse("$date-01").format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US))

    /** What to know before choosing it. */
    fun notes(month: Int) = listOfNotNull(
        "The hours or prices change by season, and the app follows that.".takeIf { seasons.size > 1 },
        "Weekends have different hours, which the app does not follow.".takeIf { weekends },
        "Some hours cost up to ${cents(peak / 100)}¢ at peak. The app does not count that.".takeIf { peak > season(month).regular + 0.5 },
        "The price goes up when you use more. This is the lowest step.".takeIf { steps },
    ).joinToString(" ")

    fun json(): String = JSONObject().put("u", company).put("n", name).put("d", date).put("m", months).put("v", JSONArray(seasons.map { JSONArray(listOf(it.from, it.to, it.low, it.regular)) })).put("hi", peak).put("we", if (weekends) 1 else 0).put("t", if (steps) 1 else 0).toString()

    companion object {
        /** Throws if anything is not as it should be, so that a bad plan is never used. */
        fun from(o: JSONObject, company: String): Plan {
            val v = o.getJSONArray("v")
            val seasons = (0 until v.length()).map { v.getJSONArray(it) }.map { Season(it.getInt(0), it.getInt(1), it.getDouble(2), it.getDouble(3)) }
            require(seasons.all { it.from in 0..23 && it.to in 0..23 && it.from != it.to })
            val months = o.getString("m")
            require(months.length == 12 && months.all { it.digitToInt() < seasons.size })
            return Plan(company, o.getString("n"), o.getString("d"), months, seasons, o.optDouble("hi", 0.0), o.optInt("we") == 1, o.optInt("t") == 1).also { it.since() }
        }
        fun saved(text: String?): Plan? = runCatching { JSONObject(text ?: return null).let { from(it, it.getString("u")) } }.getOrNull()
    }
}

/** The plans that come with the app, from OpenEI's U.S. Utility Rate Database (CC0). Looking for one sends nothing. */
object Plans {
    fun load(context: Context): List<Plan> = read(context.assets.open("rates.json").bufferedReader().use { it.readText() })

    fun read(text: String): List<Plan> = JSONObject(text).getJSONArray("list").let { list ->
        (0 until list.length()).map { list.getJSONObject(it) }.flatMap { c -> c.getJSONArray("p").let { p -> (0 until p.length()).map { Plan.from(p.getJSONObject(it), c.getString("u")) } } }
    }

    private fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() || it == ' ' }
    /** The companies with every typed word in their name. */
    fun companies(all: List<Plan>, typed: String): List<String> = all.map { it.company }.distinct().filter { c -> plain(typed).split(' ').all { it in plain(c) } }
}

/** The hours and prices for the month of [day]. A plan has its own; otherwise they are what the person entered. */
fun Prefs.rates(day: LocalDate = LocalDate.now()): Rates = plan?.rates(lowOn, day.monthValue) ?: Rates(lowOn, lowFrom, lowTo, lowPrice, price)

/** Lets go of the plan but keeps its hours and prices of today, for changing one of them by hand. */
fun Prefs.byHand(): Prefs = if (plan == null) this else rates().let { copy(plan = null, lowFrom = it.from, lowTo = it.to, lowPrice = it.low, price = it.regular) }

/** Dollars for a charge. Unpriced fast charging counts as 0 here; use estimate when absence matters. */
fun Charge.cost(p: Prefs, zone: ZoneId = ZoneId.systemDefault()): Double {
    if (fast) return paid ?: price?.cost(this) ?: 0.0
    val r = p.rates(Instant.ofEpochMilli(t1).atZone(zone).toLocalDate())
    val share = if (r.low > 0) r.share(this, p.charger, zone) else 0.0
    return kwh * (share * r.low + (1 - share) * r.regular) * LOSS
}

/** Such as "About 2.5 hours, fits", or null when there is nothing to charge. The second value says whether it fits in one night. */
fun Prefs.chargeTime(car: CarStatus): Pair<String, Boolean>? {
    val need = (car.limitAc ?: return null) - (car.soc ?: return null)
    if (need <= 0) return null
    val hours = need / 100.0 * car.pack / charger.kw
    val fits = hours <= rates().hours
    val text = if (hours < 1) "${ceil(hours * 12).toInt() * 5} min" else ((hours * 2).roundToInt() / 2.0).let { "${it.toString().removeSuffix(".0")} ${if (it == 1.0) "hour" else "hours"}" }
    return "About $text, ${if (fits) "fits" else "too long"}" to fits
}
