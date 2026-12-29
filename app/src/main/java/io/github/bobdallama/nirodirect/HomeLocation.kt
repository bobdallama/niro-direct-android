package io.github.bobdallama.nirodirect

import org.json.JSONObject
import java.time.Instant
import kotlin.math.*

internal val HOME_RADII = listOf(50, 100, 150, 250)

internal fun Spot.validHomePoint() = lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0 && (lat != 0.0 || lon != 0.0)

/** One private Home point, shared by this account's cars. No background phone tracking. */
data class HomeLocation(val spot: Spot, val radius: Int = 100, val enabled: Boolean = true) {
    init { require(spot.validHomePoint() && radius in HOME_RADII) }
    fun json() = JSONObject().put("lat", spot.lat).put("lon", spot.lon).put("radius", radius).put("enabled", enabled).toString()
    fun matches(car: CarStatus, at: Instant): Boolean = enabled && car.recentSpot(at)?.let { distance(spot, it) <= radius } == true
    companion object {
        fun from(text: String?): HomeLocation? = runCatching {
            val o = JSONObject(text ?: return null)
            HomeLocation(Spot(o.getDouble("lat"), o.getDouble("lon")), o.optInt("radius", 100).takeIf { it in HOME_RADII } ?: 100, o.optBoolean("enabled", true))
        }.getOrNull()
        internal fun distance(a: Spot, b: Spot): Double {
            val lat = Math.toRadians(b.lat - a.lat); val lon = Math.toRadians(b.lon - a.lon)
            val h = sin(lat / 2).pow(2) + cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(lon / 2).pow(2)
            return 6_371_000 * 2 * asin(sqrt(h.coerceIn(0.0, 1.0)))
        }
    }
}

/** Status time cannot stand in for a missing or stale GPS timestamp. */
internal fun CarStatus.recentSpot(at: Instant = Instant.now()): Spot? {
    val age = spotAt?.let { at.toEpochMilli() - it.toEpochMilli() } ?: return null
    return spot?.takeIf { batteryAt == null && it.validHomePoint() && age in -120_000L..600_000L }
}

internal fun Charge.matchHome(car: CarStatus, prefs: Prefs?, at: Instant): Charge {
    if (fast && charger.source == ChargerSource.HOME_GPS) return copy(charger = SessionCharger())
    if (!car.charging || car.batteryAt != null || fast || prefs?.home?.matches(car, at) != true) return this
    if (charger.source == ChargerSource.MANUAL || charger.place == ChargePlace.COMMERCIAL || charger.brand != null) return this
    if (charger.place != ChargePlace.UNSPECIFIED && charger.source != ChargerSource.HOME_GPS) return this
    return copy(charger = SessionCharger(ChargePlace.HOME, source = ChargerSource.HOME_GPS),
        homePrice = homePrice ?: HomeSessionPrice.from(prefs, t1))
}
