package io.github.bobdallama.nirodirect

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Manual choices, not a live PlugShare ranking or an automatic station lookup. */
enum class ChargerBrand(val label: String) {
    CHARGEPOINT("ChargePoint"), ELECTRIFY_AMERICA("Electrify America"), EVGO("EVgo"), TESLA("Tesla"),
    BLINK("Blink"), EV_CONNECT("EV Connect"), SHELL_RECHARGE("Shell Recharge"), FLO("FLO"),
    BP_PULSE("bp pulse"), IONNA("IONNA"), OTHER("Other");
}

enum class ChargePlace(val label: String) { UNSPECIFIED("Not specified"), HOME("Home"), COMMERCIAL("Commercial") }
enum class ChargeOrder(val label: String) { NEWEST("Newest first"), OLDEST("Oldest first"), BRAND("Charger brand") }

enum class ChargerSource { UNSET, MANUAL, HOME_GPS }

/** Home/commercial is separate from network: a home charger can be Tesla, ChargePoint or a custom brand. */
data class SessionCharger(val place: ChargePlace = ChargePlace.UNSPECIFIED, val brand: ChargerBrand? = null, val other: String = "", val source: ChargerSource = if (place != ChargePlace.UNSPECIFIED || brand != null) ChargerSource.MANUAL else ChargerSource.UNSET) {
    init { require(other.length <= 48 && other.none { it.isISOControl() }) }
    val brandLabel get() = if (brand == ChargerBrand.OTHER) "Other" + other.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty() else brand?.label ?: if (place == ChargePlace.HOME) "Home" else "Not specified"
    val label get() = listOfNotNull(place.label.takeIf { place != ChargePlace.UNSPECIFIED }, brandLabel.takeIf { brand != null }).joinToString(" · ").ifEmpty { "Not specified" }
    val brandKey get() = brand?.name?.let { if (brand == ChargerBrand.OTHER) "OTHER:${other.trim().lowercase(Locale.ROOT)}" else it } ?: if (place == ChargePlace.HOME) "HOME" else "UNSPECIFIED"
    internal val sortKey get() = if (brand == null && place != ChargePlace.HOME) "\uFFFF" else brandLabel.lowercase(Locale.ROOT)
    fun json() = JSONObject().put("place", place.name).put("brand", brand?.name ?: JSONObject.NULL).put("other", other).put("source", source.name)
    companion object {
        fun from(o: JSONObject?) = if (o == null) SessionCharger() else runCatching {
            val place = ChargePlace.entries.firstOrNull { it.name == o.optString("place") } ?: ChargePlace.UNSPECIFIED
            val brand = ChargerBrand.entries.firstOrNull { it.name == o.optString("brand") }
            val name = o.optString("other").filterNot { it.isISOControl() }.trim().take(48)
            SessionCharger(place, brand, if (brand == ChargerBrand.OTHER) name else "",
                ChargerSource.entries.firstOrNull { it.name == o.optString("source") } ?: if (place != ChargePlace.UNSPECIFIED || brand != null) ChargerSource.MANUAL else ChargerSource.UNSET)
        }.getOrDefault(SessionCharger())
    }
}

internal fun History.withCharger(id: Long, charger: SessionCharger) = copy(charges = charges.map { if (it.t0 == id) it.copy(charger = charger.copy(source = ChargerSource.MANUAL)) else it })

internal fun History.sessions(order: ChargeOrder, place: ChargePlace? = null, brandKey: String? = null): List<Charge> {
    val list = charges.filter { (place == null || it.charger.place == place) && (brandKey == null || it.charger.brandKey == brandKey) }
    val latest = compareByDescending<Charge> { it.t1 }.thenByDescending { it.t0 }
    return list.sortedWith(when (order) { ChargeOrder.NEWEST -> latest; ChargeOrder.OLDEST -> compareBy<Charge> { it.t1 }.thenBy { it.t0 }; ChargeOrder.BRAND -> compareBy<Charge> { it.charger.sortKey }.then(latest) })
}

/** Real observations only. No samples are manufactured from a session's start/end summary. */
data class ChargeSample(val t: Long, val soc: Int?, val kw: Double?) {
    fun json() = JSONArray(listOf(t, soc ?: JSONObject.NULL, kw ?: JSONObject.NULL))
    companion object {
        internal fun read(a: JSONArray?): List<ChargeSample> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { i ->
            val row = a.optJSONArray(i) ?: return@mapNotNull null
            if (row.isNull(0)) return@mapNotNull null
            val soc = row.optInt(1, -1).takeIf { it in 0..100 }
            val kw = row.optDouble(2).takeIf { it.isFinite() && it in 0.5..1000.0 }
            ChargeSample(row.optLong(0), soc, kw).takeIf { soc != null || kw != null }
        }
    }
}

internal const val MAX_CHARGE_SAMPLES = 240
internal const val CHARGE_GRAPH_GAP_MILLIS = 20 * 60_000L
internal fun Reading.chargeSample() = ChargeSample(t, soc.takeIf { it in 0..100 }, kw?.takeIf { state == 2 && it.isFinite() && it in 0.5..1000.0 })

/** Bounded storage, retaining the first observation and the latest readings. Never interpolate missing data. */
internal fun chargeSamples(rows: List<ChargeSample>, t0: Long, t1: Long, cap: Int = MAX_CHARGE_SAMPLES): List<ChargeSample> {
    require(cap >= 2)
    val samples = rows.filter { it.t in t0..t1 }.mapNotNull {
        val soc = it.soc?.takeIf { v -> v in 0..100 }
        val kw = it.kw?.takeIf { v -> v.isFinite() && v in 0.5..1000.0 }
        if (soc == null && kw == null) null else ChargeSample(it.t, soc, kw)
    }.groupBy { it.t }.map { (t, group) -> ChargeSample(t, group.lastNotNullOfOrNull { it.soc }, group.lastNotNullOfOrNull { it.kw }) }.sortedBy { it.t }
    if (samples.size <= cap) return samples
    return samples.take(1) + samples.takeLast(cap - 1)
}

private inline fun <T, R : Any> List<T>.lastNotNullOfOrNull(transform: (T) -> R?): R? = asReversed().firstNotNullOfOrNull(transform)

internal fun Charge.graphSamples(history: History): List<ChargeSample> = chargeSamples(
    history.log.filter { it.t in t0..t1 && (odo == null || it.odo == odo) }.map { it.chargeSample() } + samples, t0, t1)

/** Clearing the battery log also removes saved graph readings from session records. Prices and summaries stay. */
internal fun History.withoutReadings() = copy(log = emptyList(), charges = charges.map { it.copy(samples = emptyList()) })

/** Net battery energy at saved observation times, using only this session's saved pack size. */
internal fun Charge.energyPoints(history: History): List<Pair<Long, Double>> {
    val size = packKwh?.takeIf { it.isFinite() && it > 0 } ?: return emptyList()
    if (from !in 0..100) return emptyList()
    return graphSamples(history).mapNotNull { sample -> sample.soc?.let { sample.t to ((it - from).coerceAtLeast(0) / 100.0 * size) } }
}
