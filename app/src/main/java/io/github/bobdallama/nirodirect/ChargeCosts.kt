package io.github.bobdallama.nirodirect

import org.json.JSONObject
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/** A tariff belongs to one session. No home tariff or previous station's price is reused. */
enum class FastUnit(val label: String) { KWH("Per kWh"), MINUTE("Per minute") }

data class FastPrice(val unit: FastUnit, val rate: Double, val fee: Double = 0.0, val quantity: Double? = null) {
    init { require(rate.isFinite() && rate in 0.0..100000.0 && fee.isFinite() && fee in 0.0..100000.0 && (quantity == null || quantity.isFinite() && quantity in 0.0..100000.0)) }
    fun subtotal(c: Charge) = rate * (quantity ?: when (unit) {
        FastUnit.KWH -> c.kwh
        FastUnit.MINUTE -> c.observedMinutes
    })
    fun cost(c: Charge) = subtotal(c) + fee
    fun text() = "${String.format(Locale.US, "$%.4f", rate).trimEnd('0').trimEnd('.')} / ${if (unit == FastUnit.KWH) "kWh" else "min"}" + if (fee > 0) " + ${money(fee)} session fee" else ""
    fun json() = JSONObject().put("unit", unit.name).put("rate", rate).put("fee", fee).put("quantity", quantity ?: JSONObject.NULL)
    companion object {
        fun from(o: JSONObject?): FastPrice? = runCatching {
            o ?: return null
            FastPrice(FastUnit.valueOf(o.getString("unit")), o.getDouble("rate"), o.optDouble("fee", 0.0), o.optDouble("quantity").takeIf { it.isFinite() && it >= 0 })
        }.getOrNull()
    }
}

internal val Charge.observedMinutes get() = (t1 - t0).coerceAtLeast(0) / 60_000.0

/** Null means unpriced, rather than a misleading free charge. A receipt total takes precedence. */
internal fun Charge.estimate(p: Prefs, zone: ZoneId = ZoneId.systemDefault()): Double? {
    return paid ?: rateEstimate(p, zone)
}

/** A tariff-based subtotal excludes the session fee, matching the iPhone receipt breakdown. */
internal fun Charge.chargingSubtotal(p: Prefs, zone: ZoneId = ZoneId.systemDefault()): Double? {
    price?.let { return it.subtotal(this) }
    // Commercial AC must not inherit a home electricity price.
    if (fast || charger.place == ChargePlace.COMMERCIAL || (charger.place != ChargePlace.HOME && charger.brand != null)) return null
    homePrice?.let { return it.cost(this, zone) }
    return HomeSessionPrice.from(p, t1, zone)?.cost(this, zone)
}

internal fun Charge.rateEstimate(p: Prefs, zone: ZoneId = ZoneId.systemDefault()): Double? =
    chargingSubtotal(p, zone)?.let { it + (price?.fee ?: 0.0) }

/** The final total minus the rate subtotal, including fees once. A lower receipt is a discount/adjustment. */
internal fun Charge.feesDifference(p: Prefs): Double? = paid?.let { total -> chargingSubtotal(p)?.let { base -> Math.round((total - base) * 100) / 100.0 } }

/** Snapshot the home plan for new sessions so later price changes do not rewrite their estimate. */
data class HomeSessionPrice(val rates: Rates, val charger: HomeCharger) {
    fun cost(c: Charge, zone: ZoneId = ZoneId.systemDefault()): Double {
        val share = if (rates.low > 0) rates.share(c, charger, zone) else 0.0
        return c.kwh * (share * rates.low + (1 - share) * rates.regular) * LOSS
    }
    fun json() = JSONObject().put("on", rates.on).put("from", rates.from).put("to", rates.to)
        .put("low", rates.low).put("regular", rates.regular).put("charger", charger.name)
    companion object {
        fun from(p: Prefs, t: Long, zone: ZoneId = ZoneId.systemDefault()): HomeSessionPrice? {
            val rates = p.rates(Instant.ofEpochMilli(t).atZone(zone).toLocalDate())
            return if (rates.regular > 0 || rates.on && rates.low > 0) HomeSessionPrice(rates, p.charger) else null
        }
        fun from(o: JSONObject?): HomeSessionPrice? = runCatching {
            o ?: return null
            val from = o.getInt("from"); val to = o.getInt("to")
            val low = o.getDouble("low"); val regular = o.getDouble("regular")
            require(from in 0..23 && to in 0..23 && low.isFinite() && regular.isFinite() && low >= 0 && regular >= 0)
            HomeSessionPrice(Rates(o.getBoolean("on"), from, to, low, regular), HomeCharger.valueOf(o.getString("charger")))
        }.getOrNull()
    }
}

/** Only attach the editor to the actual latest charging observation for the selected car. */
internal fun History.currentFastCharge(car: CarStatus?): Charge? = currentCharge(car)?.takeIf { it.fast && car?.fast() == true }

internal fun History.currentCharge(car: CarStatus?): Charge? {
    if (car == null || !car.charging || car.batteryAt != null) return null
    val last = log.lastOrNull() ?: return null
    if (last.state != 2 || last.t != car.updated?.toEpochMilli()) return null
    return charges.lastOrNull()?.takeIf { it.t1 == last.t && it.odo == last.odo }
}

/** Expected total at the current DC target, using only Kia's last observation, never wall-clock extrapolation. */
internal fun Charge.atTarget(car: CarStatus): Double? {
    val tariff = price ?: return null
    if (paid != null || tariff.quantity != null) return null
    val target = car.limitDc ?: return null
    val soc = car.soc ?: return null
    if (!car.fast() || target < soc || car.batteryAt != null) return null
    val extra = when (tariff.unit) {
        FastUnit.KWH -> (target - soc) / 100.0 * (packKwh ?: car.pack)
        FastUnit.MINUTE -> if (target == soc) 0.0 else (car.minutesLeft?.takeIf { it > 0 } ?: return null).toDouble()
    }
    return tariff.cost(this) + extra * tariff.rate
}

internal fun History.withChargeCost(id: Long, price: FastPrice?, paid: Double?): History {
    require(paid == null || paid.isFinite() && paid in 0.0..100000.0)
    return copy(charges = charges.map { if (it.t0 == id) it.copy(price = price, paid = paid) else it })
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

internal fun Charge.targetEstimate(car: CarStatus, prefs: Prefs): Double? {
    if (car.fast()) return atTarget(car)
    if (!car.charging || car.batteryAt != null || paid != null || price?.quantity != null) return null
    val target = car.limitAc ?: return null
    val soc = car.soc ?: return null
    if (target < soc) return null
    val extra = (target - soc) / 100.0 * (packKwh ?: car.pack)
    if (price?.unit == FastUnit.MINUTE) {
        val minutes = if (target == soc) 0 else car.minutesLeft?.takeIf { it > 0 } ?: return null
        return price.cost(this) + minutes * price.rate
    }
    return copy(kwh = kwh + extra).rateEstimate(prefs)
}
