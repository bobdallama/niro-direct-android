package io.github.bobdallama.nirodirect

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** One new reading from Kia. [state] is 0 unplugged, 1 plugged in, 2 charging. No position, name or vehicle ID. */
data class Reading(val t: Long, val soc: Int, val v12: Int?, val odo: Int?, val state: Int, val range: Int?, val kw: Double? = null)

/** A charge, worked out from the battery level going up. */
data class Charge(val t0: Long, val t1: Long, val from: Int, val to: Int, val kwh: Double, val odo: Int?, val fast: Boolean, val price: FastPrice? = null, val paid: Double? = null, val charger: SessionCharger = SessionCharger(), val samples: List<ChargeSample> = emptyList(), val homePrice: HomeSessionPrice? = null, val packKwh: Double? = null)

data class Efficiency(val perKwh: Double, val distance: Double)

/** The outlet supplies about 12% more than reaches the battery. */
internal const val LOSS = 1.12
private const val MILE = 1.609344
private const val DAY = 86_400_000L

/** What one car has done since the app started writing it down. The rules are the same as in the iPhone version. */
data class History(val charges: List<Charge> = emptyList(), val log: List<Reading> = emptyList(), val km: Boolean = false, /** The size of the battery, in kWh. It is not in the file. */ val pack: Double = PACK) {
    /** Update the current pack and legacy estimates; sessions with a saved pack retain their original basis. */
    fun resized(kwh: Double) = if (kwh == pack) this else copy(pack = kwh, charges = charges.map { if (it.packKwh == null) it.copy(kwh = it.kwh * kwh / pack) else it })

    /** Adds a reading. Returns the same history when there is nothing new. */
    fun plus(car: CarStatus, prefs: Prefs? = null): History {
        val soc = car.soc ?: return this
        val t = (car.batteryAt ?: car.updated)?.toEpochMilli() ?: return this
        val last = log.lastOrNull()
        if (last != null && t <= last.t) return this
        val now = Reading(t, soc, car.battery12v, car.odometer, car.stateThen ?: if (car.charging) 2 else if (car.pluggedIn) 1 else 0, car.range, car.chargeKw?.takeIf { car.charging && car.batteryAt == null && it.isFinite() && it >= 0.5 })
        fun same(r: Reading?) = r != null && r.copy(t = t) == now
        // Nothing changed: move the end of the flat stretch instead of adding to it.
        val rows = if (same(last) && same(log.getOrNull(log.size - 2))) log.dropLast(1) + now else log + now
        val next = if (last == null) {
            if (now.state == 2) (charges + Charge(t, t, soc, soc, 0.0, now.odo, car.fast(), samples = listOf(now.chargeSample()), homePrice = prefs?.let { HomeSessionPrice.from(it, t) }, packKwh = car.pack)).takeLast(400) else charges
        } else charged(last, now, car, prefs)
        val matched = if (next.isEmpty()) next else next.dropLast(1) + next.last().let { if (it.t1 == t) it.matchHome(car, prefs, Instant.now()) else it }
        return copy(charges = matched, log = rows.takeLast(3000), km = car.km, pack = car.pack)
    }

    private fun charged(last: Reading, now: Reading, car: CarStatus, prefs: Prefs?): List<Charge> {
        val gain = now.soc - last.soc
        val rising = gain > 0 && (now.state > 0 || last.state > 0 || gain >= 3)
        val energy = if (rising) gain / 100.0 * car.pack else 0.0
        val fast = car.fast() || energy / ((now.t - last.t) / 3_600_000.0) > FAST
        val c = charges.lastOrNull()
        // An observed unplug or drive separates sessions, even at the same odometer.
        // Without an odometer, only adjacent charging observations can continue it.
        val samePlace = (now.odo != null && c?.odo == now.odo && last.odo == now.odo) ||
            (now.odo == null && last.odo == null && c?.odo == null && c?.t1 == last.t && last.state == 2 && now.state == 2)
        val unbroken = c != null && log.none { it.t >= c.t1 && (it.state == 0 || (it.odo != null && c.odo != null && it.odo != c.odo) || it.soc < c.to) }
        val continuing = c != null && samePlace && unbroken && last.state > 0 && gain >= 0
        if (continuing && (rising || now.state == 2)) {
            return charges.dropLast(1) + c!!.copy(t1 = now.t, to = now.soc,
                kwh = c.kwh + gain / 100.0 * (c.packKwh ?: car.pack), fast = c.fast || fast,
                samples = chargeSamples(c.graphSamples(this) + now.chargeSample(), c.t0, now.t))
        }
        if (!rising && now.state != 2) return charges
        if (continuing) return charges
        return (charges + Charge(if (rising) last.t else now.t, now.t,
            if (rising) last.soc else now.soc, now.soc, energy, now.odo, fast,
            samples = if (rising) listOf(last.chargeSample(), now.chargeSample()) else listOf(now.chargeSample()),
            homePrice = prefs?.let { HomeSessionPrice.from(it, now.t) }, packKwh = car.pack)).takeLast(400)
    }

    private fun miles(a: Reading, b: Reading): Double? = if (a.odo == null || b.odo == null) null else (b.odo - a.odo) / (if (km) MILE else 1.0)

    /** Miles driven and percent used since [since], newest first, up to [enough] miles. Leaves out stretches where the car may have charged. */
    fun used(since: Long, enough: Double = Double.MAX_VALUE): Pair<Double, Int> {
        var miles = 0.0; var pct = 0; var i = log.lastIndex
        while (i > 0 && miles < enough) {
            val a = log[i - 1]; val b = log[i]
            if (a.t < since) break
            val drop = a.soc - b.soc
            val mi = miles(a, b)
            if (mi == null || mi < 0 || a.state > 0 || drop <= -3 || (drop < 0 && b.state > 0)) { i--; continue }
            if (mi >= 20 && mi > drop / 100.0 * pack * 7) {
                // Too good to be true. The odometer can arrive a reading after the battery level, so judge it together with the stretch before.
                val z = log.getOrNull(i - 2); i--
                if (z == null || z.t < since || z.state > 0 || z.soc < a.soc) continue
                val both = miles(z, b) ?: continue
                val fell = z.soc - b.soc
                if (both < mi || both > fell / 100.0 * pack * 7) continue
                miles += both; pct += fell; i--
                continue
            }
            miles += mi; pct += drop; i--
        }
        return miles to pct
    }

    /** Over about the last 100 miles, or null until there is enough to go on. */
    fun efficiency(now: Long): Efficiency? = used(now - 30 * DAY, 100.0).let { (mi, pct) -> if (mi >= 30 && pct >= 10) Efficiency(mi / (pct / 100.0 * pack), mi) else null }

    fun text(e: Efficiency): String = if (km) String.format(Locale.US, "%.1f kWh/100 km over the last %d km", 100 / (e.perKwh * MILE), (e.distance * MILE).roundToInt())
    else String.format(Locale.US, "%.1f mi/kWh over the last %d miles", e.perKwh, e.distance.roundToInt())

    /** Without the distance, for the home screen. */
    fun short(e: Efficiency): String = if (km) String.format(Locale.US, "%.1f kWh/100 km", 100 / (e.perKwh * MILE)) else String.format(Locale.US, "%.1f mi/kWh", e.perKwh)

    /** Such as "42 kWh · $6.59". Only sessions with a known price contribute to cost. */
    fun month(m: YearMonth, p: Prefs, zone: ZoneId = ZoneId.systemDefault()): String? {
        val list = charges.filter { YearMonth.from(Instant.ofEpochMilli(it.t1).atZone(zone)) == m }
        if (list.isEmpty()) return null
        val costs = list.mapNotNull { it.estimate(p, zone) }
        return "${list.sumOf { it.kwh }.roundToInt()} kWh" + if (costs.isNotEmpty()) " · " + money(costs.sum()) else ""
    }

    /** The log as plain text, oldest first. */
    fun export(now: Instant, zone: ZoneId = ZoneId.systemDefault()): String {
        val f = DateTimeFormatter.ofPattern("yyyy-MM-dd  HH:mm", Locale.US).withZone(zone)
        val unit = if (km) " km" else " mi"
        fun n(v: Int?, u: String) = if (v == null) "--" else "$v$u"
        return listOf("Niro Direct battery log", "Saved ${f.format(now)}", "Efficiency: " + (efficiency(now.toEpochMilli())?.let { "about " + text(it) } ?: "not enough driving yet"),
            "Assumes a ${Pack(pack, true).text} battery. The 12V figure is the charge level the car reports, not volts.", "",
            "Date        Time   Battery  12V   Odometer    Range    Status").plus(log.map {
            "${f.format(Instant.ofEpochMilli(it.t))}  ${n(it.soc, "%").padEnd(9)}${n(it.v12, "%").padEnd(6)}${n(it.odo, unit).padEnd(12)}${n(it.range, unit).padEnd(9)}${listOf("Unplugged", "Plugged in", "Charging")[it.state]}"
        }).joinToString("\n") + "\n"
    }

    fun json(): String = JSONObject().put("km", km)
        .put("charges", JSONArray(charges.map { JSONArray(listOf(it.t0, it.t1, it.from, it.to, it.kwh, it.odo ?: JSONObject.NULL, it.fast, it.price?.json() ?: JSONObject.NULL, it.paid ?: JSONObject.NULL, it.charger.json(), JSONArray(it.samples.map { s -> s.json() }), it.homePrice?.json() ?: JSONObject.NULL, it.packKwh ?: JSONObject.NULL)) }))
        .put("log", JSONArray(log.map { JSONArray(listOf(it.t, it.soc, it.v12 ?: JSONObject.NULL, it.odo ?: JSONObject.NULL, it.state, it.range ?: JSONObject.NULL, it.kw ?: JSONObject.NULL)) })).toString()

    companion object {
        private fun JSONArray.rows() = (0 until length()).map { getJSONArray(it) }
        private fun JSONArray.int(i: Int): Int? = if (isNull(i)) null else getInt(i)
        fun from(text: String?): History = runCatching {
            val o = JSONObject(text ?: return History())
            History(o.getJSONArray("charges").rows().map { Charge(it.getLong(0), it.getLong(1), it.getInt(2), it.getInt(3), it.getDouble(4), it.int(5), it.getBoolean(6), FastPrice.from(it.optJSONObject(7)), it.optDouble(8).takeIf { n -> n.isFinite() && n in 0.0..100000.0 },
                SessionCharger.from(it.optJSONObject(9)), chargeSamples(ChargeSample.read(it.optJSONArray(10)), it.getLong(0), it.getLong(1)), HomeSessionPrice.from(it.optJSONObject(11)), it.optDouble(12).takeIf { n -> n.isFinite() && n in 1.0..300.0 }) },
                o.getJSONArray("log").rows().map { Reading(it.getLong(0), it.getInt(1), it.int(2), it.int(3), it.getInt(4), it.int(5), it.optDouble(6).takeIf { n -> n.isFinite() && n >= 0.5 }) }, o.getBoolean("km"))
        }.getOrDefault(History())
    }
}

fun money(v: Double): String = String.format(Locale.US, "$%.2f", v)

/** One file for each car, inside the app's own storage. It is never sent anywhere. */
object HistoryFile {
    private fun file(context: Context, slot: Int) = File(context.filesDir, "history$slot.json")

    @Synchronized fun read(context: Context, slot: Int) = History.from(runCatching { file(context, slot).readText() }.getOrNull()).copy(pack = CarKind.of(context.getSharedPreferences("settings", 0), slot).pack.kwh)

    @Synchronized fun write(context: Context, slot: Int, h: History) {
        // Written beside the old file first, so that stopping halfway can't lose what was there.
        val next = File(context.filesDir, "history$slot.new")
        next.writeText(h.json())
        next.renameTo(file(context, slot))
    }

    /** Keeps an edit and a background reading from overwriting each other. */
    @Synchronized fun edit(context: Context, slot: Int, edit: (History) -> History): History =
        edit(read(context, slot)).also { write(context, slot, it) }

    /** Never lets trouble with the file get in the way of the car. */
    @Synchronized fun record(context: Context, slot: Int, car: CarStatus): History {
        if (!AccountConnection.legacy(context)) return History()
        val old = read(context, slot)
        // Home prices are shared settings; region only supplies unrelated display defaults here.
        val prefs = Prefs.from(context.getSharedPreferences("settings", 0), Region.US)
        val new = old.plus(car, prefs)
        if (new != old) runCatching { write(context, slot, new) }
        return new
    }

    @Synchronized fun clearAll(context: Context) { context.filesDir.listFiles { f -> f.name.startsWith("history") }?.forEach { it.delete() } }
}

/** For the made-up car. */
fun demoHistory(now: Instant, km: Boolean): History {
    var h = History(); var soc = 78; var odo = if (km) 32000 else 19890; val f = if (km) MILE else 1.0
    for (step in 0 until 96) {
        val t = now.minusSeconds((95 - step) * 6 * 3600L + 600)
        val charging = step % 12 in 9..10
        if (charging) soc = minOf(80, soc + 24) else if (step % 4 == 1 || step % 4 == 3) { soc = maxOf(22, soc - 6); odo += (15 * f).roundToInt() }
        h = h.plus(demoCar(t, km).copy(soc = soc, odometer = odo, battery12v = 84 - step % 7, updated = t, charging = charging && soc < 80, pluggedIn = charging, cable = 2, chargeKw = 0.0))
    }
    return h
}
