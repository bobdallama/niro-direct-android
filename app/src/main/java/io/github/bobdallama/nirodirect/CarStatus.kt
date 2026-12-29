package io.github.bobdallama.nirodirect

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Kia's names for the car being switched on. */
internal fun JSONObject.switchedOn() = listOf("engine", "ign3", "acc").any { at(it).yes() }

/** What Kia last knew about the car. A null means Kia did not send that value. */
data class CarStatus(
    val soc: Int?,
    val range: Int?,
    val pluggedIn: Boolean,
    val charging: Boolean,
    val chargeKw: Double?,
    val limitAc: Int?,
    val limitDc: Int?,
    val battery12v: Int?,
    val locked: Boolean?,
    val climateOn: Boolean,
    val open: List<String>,
    val tiresLow: Boolean,
    val faultCodes: Int?,
    val odometer: Int?,
    val serviceIn: Int?,
    val updated: Instant?,
    /** Distances are in kilometers instead of miles. */
    val km: Boolean = false,
    /** Only the US service sends it with the status. */
    val spot: Spot? = null,
    /** Switched on, so not left somewhere. */
    val inUse: Boolean = false,
    /** 1 is a fast charger, anything higher a home one. */
    val cable: Int? = null,
    /** The car's own estimate while charging. */
    val minutesLeft: Int? = null,
    /** When the battery part is from, if that is older than the rest. */
    val batteryAt: Instant? = null,
    /** What the cable and charging were at [batteryAt], as in [Reading.state]. They may have changed since, so the rest of this class then says nothing about them. */
    val stateThen: Int? = null,
    /** Whether the main battery is warmed for charging, as Kia has it, or null when Kia doesn't say. It isn't known yet whether this is the setting or the heater itself. */
    val preconditioning: Boolean? = null,
    /** The size of the battery, in kWh. */
    val pack: Double = PACK,
    /** Timestamp of the actual vehicle GPS observation, not the status refresh. */
    val spotAt: Instant? = null,
) {
    /** Whether the car is plugged in now is not known, because the battery part is old. */
    val cableUnknown get() = batteryAt != null && !charging && !pluggedIn

    /** Takes the cable and charging out of an old battery part. */
    fun onlyLevel() = if (batteryAt == null) this else copy(stateThen = if (charging) 2 else if (pluggedIn) 1 else 0, charging = false, pluggedIn = false, chargeKw = null, cable = null, minutesLeft = null, preconditioning = null)

    /** The app can start climate for 30 minutes at most, so an "on" from longer ago says little. [started] is when this app last did. */
    fun climateMayBeOff(started: Long, now: Instant = Instant.now()): Boolean = climateOn && updated != null && now.toEpochMilli() - maxOf(updated.toEpochMilli(), started) > 30 * 60_000L
}

/** Follows a dotted path such as "a.0.b". Returns null when any step is missing. */
internal fun JSONObject.at(path: String): Any? {
    var cur: Any? = this
    for (k in path.split(".")) {
        cur = when (cur) {
            is JSONObject -> cur.opt(k)
            is JSONArray -> k.toIntOrNull()?.let { (cur as JSONArray).opt(it) }
            else -> null
        }
        if (cur == null || cur == JSONObject.NULL) return null
    }
    return cur
}

internal fun Any?.number(): Double? = this?.toString()?.toDoubleOrNull()?.takeIf { it.isFinite() }
internal fun Any?.whole(): Int? = number()?.let { Math.round(it).toInt() }
/** Kia sends yes and no as true, 1 or "1". */
internal fun Any?.yes(): Boolean = this == true || number() == 1.0

private val KIA_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
private fun kiaTime(v: Any?): Instant? = runCatching {
    val s = v.toString()
    if (s.matches(Regex("\\d{14}"))) LocalDateTime.parse(s, KIA_TIME).toInstant(ZoneOffset.UTC) else Instant.parse(s)
}.getOrNull()

/** [extraTargets] is the charge limit list from a separate request, for cars that leave it out of the status. */
/** Kia has spelled it in more than one way. */
internal fun JSONObject.preconditioning(): Boolean? = (at("evStatus") as? JSONObject)?.let { ev -> ev.keys().asSequence().firstOrNull { it.startsWith("batteryPrecondition", ignoreCase = true) }?.let { ev.opt(it) } }
    ?.takeIf { it is Boolean || it is Number || it.toString().lowercase() in setOf("true", "false", "0", "1") }?.yes()

fun parseStatus(json: JSONObject, extraTargets: JSONArray? = null): CarStatus {
    val info = json.at("payload.vehicleInfoList.0") as? JSONObject ?: throw KiaException("Kia sent no vehicle data")
    val v = info.at("lastVehicleInfo.vehicleStatusRpt.vehicleStatus") as? JSONObject ?: JSONObject()
    val targets = v.at("evStatus.targetSOC") as? JSONArray ?: extraTargets
    fun limit(plug: Int): Int? = targets?.let { t ->
        (0 until t.length()).mapNotNull { t.optJSONObject(it) }
            .lastOrNull { it.opt("plugType").whole() == plug && (it.opt("targetSOClevel").whole() ?: 0) > 0 }
            ?.opt("targetSOClevel").whole()
    }
    val doors = listOf("frontLeft" to "Front left door", "frontRight" to "Front right door", "backLeft" to "Rear left door",
        "backRight" to "Rear right door", "hood" to "Hood", "trunk" to "Trunk")
    return CarStatus(
        soc = v.at("evStatus.batteryStatus").whole(),
        range = v.at("evStatus.drvDistance.0.rangeByFuel.evModeRange.value").whole(),
        pluggedIn = (v.at("evStatus.batteryPlugin").number() ?: 0.0) > 0,
        charging = v.at("evStatus.batteryCharge").yes(),
        chargeKw = v.at("evStatus.realTimePower").number(),
        limitAc = limit(1),
        limitDc = limit(0),
        battery12v = v.at("batteryStatus.stateOfCharge").whole()?.takeIf { it in 0..100 }, // some cars send 255 for "not measured"
        locked = v.at("doorLock")?.yes(),
        climateOn = v.at("climate.airCtrl").yes(),
        open = doors.filter { v.at("doorStatus.${it.first}").yes() }.map { it.second },
        tiresLow = v.at("tirePressure.all").yes(),
        faultCodes = info.at("lastVehicleInfo.activeDTC.dtcActiveCount").whole() ?: 0,
        odometer = info.at("vehicleConfig.vehicleDetail.vehicle.mileage").whole(),
        serviceIn = info.at("vehicleConfig.maintenance.nextServiceMile").whole(),
        updated = kiaTime(v.at("syncDate.utc")),
        spot = Spot.of(info.at("lastVehicleInfo.location.coord.lat"), info.at("lastVehicleInfo.location.coord.lon")),
        spotAt = kiaTime(info.at("lastVehicleInfo.location.syncDate.utc")),
        inUse = v.switchedOn(),
        cable = v.at("evStatus.batteryPlugin").whole(),
        minutesLeft = v.at("evStatus.remainChargeTime.0.timeInterval.value").whole(),
        preconditioning = v.preconditioning(),
    )
}
