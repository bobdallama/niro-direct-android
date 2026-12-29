package io.github.bobdallama.nirodirect

import org.json.JSONObject
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/** A tariff belongs to one session. No home tariff or previous station's price is reused. */
enum class FastUnit(val label: String) { KWH("Per kWh"), MINUTE("Per minute") }

data class FastPrice(val unit: FastUnit, val rate: Double, val fee: Double = 0.0) {
    init { require(rate.isFinite() && rate in 0.0..1000.0 && fee.isFinite() && fee in 0.0..10000.0) }
    fun cost(c: Charge) = fee + rate * when (unit) {
        FastUnit.KWH -> c.kwh
        FastUnit.MINUTE -> c.observedMinutes
    }
    fun text() = "${String.format(Locale.US, "$%.4f", rate).trimEnd('0').trimEnd('.')} / ${if (unit == FastUnit.KWH) "kWh" else "min"}" + if (fee > 0) " + ${money(fee)} session fee" else ""
    fun json() = JSONObject().put("unit", unit.name).put("rate", rate).put("fee", fee)
    companion object {
        fun from(o: JSONObject?): FastPrice? = runCatching {
            o ?: return null
            FastPrice(FastUnit.valueOf(o.getString("unit")), o.getDouble("rate"), o.optDouble("fee", 0.0))
        }.getOrNull()
    }
}

internal val Charge.observedMinutes get() = (t1 - t0).coerceAtLeast(0) / 60_000.0

/** Null means unpriced, rather than a misleading free charge. A receipt total takes precedence. */
internal fun Charge.estimate(p: Prefs, zone: ZoneId = ZoneId.systemDefault()): Double? {
    paid?.let { return it }
    if (fast) return price?.cost(this)
    val r = p.rates(Instant.ofEpochMilli(t1).atZone(zone).toLocalDate())
    return cost(p, zone).takeIf { r.regular > 0 || (r.on && r.low > 0) }
}

/** Only attach the editor to the actual latest charging observation for the selected car. */
internal fun History.currentFastCharge(car: CarStatus?): Charge? {
    if (car == null || !car.fast() || car.batteryAt != null) return null
    val last = log.lastOrNull() ?: return null
    if (last.state != 2 || last.t != car.updated?.toEpochMilli()) return null
    return charges.lastOrNull()?.takeIf { it.fast && it.t1 == last.t && it.odo == last.odo }
}

/** Expected total at the current DC target, using only Kia's last observation, never wall-clock extrapolation. */
internal fun Charge.atTarget(car: CarStatus): Double? {
    val tariff = price ?: return null
    val target = car.limitDc ?: return null
    val soc = car.soc ?: return null
    if (!car.fast() || target < soc || car.batteryAt != null) return null
    val extra = when (tariff.unit) {
        FastUnit.KWH -> (target - soc) / 100.0 * car.pack
        FastUnit.MINUTE -> if (target == soc) 0.0 else (car.minutesLeft?.takeIf { it > 0 } ?: return null).toDouble()
    }
    return tariff.cost(this) + extra * tariff.rate
}

internal fun History.withChargeCost(id: Long, price: FastPrice?, paid: Double?): History {
    require(paid == null || paid.isFinite() && paid in 0.0..100000.0)
    return copy(charges = charges.map { if (it.t0 == id && it.fast) it.copy(price = price, paid = paid) else it })
}

/** Public, documented links. No key, scraping, location permission or background request. */
enum class ChargerMap(val label: String) {
    GOOGLE("Google Maps"), PLUGSHARE("PlugShare");
    fun link(spot: Spot?): String = when (this) {
        GOOGLE -> "https://www.google.com/maps/search/?api=1&query=" + URLEncoder.encode(
            "EV charging stations" + (spot?.let { " near ${it.lat},${it.lon}" } ?: " near me"), "UTF-8")
        PLUGSHARE -> spot?.let { "https://api.plugshare.com/view/map?latitude=${it.lat}&longitude=${it.lon}&spanLat=0.15&spanLng=0.15" } ?: "https://www.plugshare.com/"
    }
}
