package io.github.bobdallama.nirodirect

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.Locale

internal const val PLEOS_KEY_GUIDE = "https://document.pleos.ai/en/api-reference/vehicle-data-api/getting-started/for-private-users/request-my-vehicle-api-key"
private const val PLEOS_ORIGIN = "https://api.pleos.ai"
internal val PLEOS_SECTIONS = listOf("batteries", "powertrains", "locations", "driving", "status")

enum class PleosFailure { AUTH, DENIED, RATE, MISSING, NETWORK, SHAPE, API, HTTP, ROUTE, WAIT, NOT_REQUESTED }
internal class PleosException(val kind: PleosFailure, message: String, val status: Int? = null, val code: String? = null) : Exception(message)
data class PleosVehicle(val vin: String, val label: String, val type: String)
data class PleosDistance(val value: Double?, val unit: String?, val km: Double?) {
    fun text(miles: Boolean): String = km?.let { String.format(Locale.US, "%.1f %s", if (miles) it / 1.609344 else it, if (miles) "mi" else "km") } ?: "Not supplied / unknown unit"
}

/** Only normalized, documented fields. Raw responses, credentials and VINs never enter snapshots or reports. */
data class PleosSection(val observedAt: Instant? = null, val fields: Map<String, String?> = emptyMap(), val distance: PleosDistance? = null,
    val location: Spot? = null, val error: PleosFailure? = null, val status: Int? = null, val code: String? = null) {
    val available get() = error == null
    fun freshness(now: Instant = Instant.now()): String = observedAt?.let {
        val age = now.toEpochMilli() - it.toEpochMilli()
        when { age < -120_000 -> "Future timestamp"; age > 600_000 -> "Stale reading"; else -> "Recent reading" }
    } ?: "Source time not supplied"
}
data class PleosSnapshot(val fetchedAt: Instant, val sections: Map<String, PleosSection>) {
    fun redactedSummary(): String {
        val sections = JSONObject()
        this.sections.forEach { (name, s) -> sections.put(name, JSONObject().put("available", s.available)
            .put("observedAt", s.observedAt?.toString() ?: JSONObject.NULL).put("error", s.error?.name ?: JSONObject.NULL)
            .put("status", s.status ?: JSONObject.NULL).put("code", s.code ?: JSONObject.NULL)) }
        val battery = this.sections["batteries"]?.takeIf { it.available }
        val charging = JSONObject()
        listOf("Battery", "Charging", "AC target", "DC target").forEach { key -> charging.put(key, battery?.fields?.get(key) ?: JSONObject.NULL) }
        return JSONObject().put("app", "Niro Direct Android ${BuildConfig.VERSION_NAME}").put("provider", "pleos-kia-europe")
            .put("fetchedAt", fetchedAt.toString()).put("sections", sections).put("charging", charging).toString(2)
    }
}

/** Matches the iPhone read-only adapter. No command/wake routes, redirects, automatic refresh or token persistence. */
class PleosApi(private val transport: Transport = HttpTransport, private val now: () -> Long = System::currentTimeMillis) {
    private var token: String? = null
    var vehicles: List<PleosVehicle> = emptyList(); private set
    var selected: String? = null; private set
    var nextRefreshAt: Long = 0; private set
    val connected get() = token != null

    fun clear() { token = null; vehicles = emptyList(); selected = null; nextRefreshAt = 0 }

    internal fun request(method: String, path: String, body: JSONObject? = null): JSONObject {
        if (!allowed(method, path) || method == "GET" && body != null) throw PleosException(PleosFailure.ROUTE, "Only documented Pleos status reads are supported.")
        val headers = mutableMapOf("Accept" to "application/json", "Content-Type" to "application/json", "Brand" to "kia")
        if (path != "/v1/auth/personal-token") headers["Authorization"] = "Bearer " + (token ?: throw PleosException(PleosFailure.AUTH, "Connect with your Pleos key first."))
        val r = try { transport.send(PLEOS_ORIGIN + path, method, headers, body?.toString()) }
            catch (_: Exception) { throw PleosException(PleosFailure.NETWORK, "Could not reach Pleos. Check your connection and try later.") }
        val code = (r.json.optJSONObject("error")?.opt("code") ?: r.json.optJSONObject("meta")?.opt("code"))?.toString()?.takeIf { it.matches(Regex("\\d{3,6}")) }
        when (r.code) {
            401 -> { clear(); throw PleosException(PleosFailure.AUTH, "Pleos rejected this key or token. Reconnect or check key expiry/revocation.", 401, code) }
            403 -> throw PleosException(PleosFailure.DENIED, "Pleos denied access to this read. Check account permissions.", 403, code)
            429 -> { nextRefreshAt = maxOf(nextRefreshAt, now() + 60_000); throw PleosException(PleosFailure.RATE, "Pleos rate limited this request. Wait and try later.", 429, code) }
            404 -> throw PleosException(PleosFailure.MISSING, "This read is not available for this vehicle.", 404, code)
            200 -> Unit
            else -> throw PleosException(PleosFailure.HTTP, "Pleos returned HTTP ${r.code}.", r.code, code)
        }
        val meta = r.json.optJSONObject("meta")
        val success = meta?.opt("success")
        val data = r.json.optJSONObject("data")
        if (r.json.has("error") || !(success == true || success == "true") || meta?.opt("code")?.toString() != "200" || data == null)
            throw PleosException(PleosFailure.API, "Pleos did not return a successful data response.", r.code, code)
        return data
    }

    fun connect(clientId: String, clientSecret: String): List<PleosVehicle> {
        clear()
        if (clientId.isBlank() || clientId.length > 512 || clientSecret.isBlank() || clientSecret.length > 4096)
            throw PleosException(PleosFailure.AUTH, "Enter your Pleos My Vehicle Client ID and Client Secret.")
        try {
            val data = request("POST", "/v1/auth/personal-token", JSONObject().put("clientId", clientId.trim()).put("clientSecret", clientSecret.trim()))
            token = (data.opt("accessToken") as? String)?.takeIf { it.isNotBlank() && it.length <= 16384 && it.none { c -> c.isISOControl() } }
                ?: throw PleosException(PleosFailure.AUTH, "Pleos returned no usable access token.")
            return listVehicles()
        } catch (e: Exception) { clear(); throw e }
    }

    fun listVehicles(): List<PleosVehicle> {
        val data = request("GET", "/v1/vehicles/consent")
        val list = data.optJSONArray("vehicles") ?: throw PleosException(PleosFailure.SHAPE, "Pleos returned an unexpected vehicle list.")
        vehicles = (0 until list.length()).mapNotNull { i ->
            val v = list.optJSONObject(i) ?: return@mapNotNull null
            val vin = (v.opt("vin") as? String)?.takeIf { it.matches(VIN) } ?: return@mapNotNull null
            val name = (v.opt("nickname") as? String)?.takeIf { it.isNotBlank() } ?: (v.opt("sellname") as? String) ?: "Kia"
            PleosVehicle(vin, name.filterNot { it.isISOControl() }.take(100).ifBlank { "Kia" }, (v.opt("type") as? String)?.takeIf { it in setOf("GN", "EV", "HV", "PE", "FV", "UNKNOWN") } ?: "UNKNOWN")
        }.distinctBy { it.vin }
        if (vehicles.none { it.vin == selected }) selected = null
        return vehicles
    }

    fun select(vin: String) {
        if (vehicles.none { it.vin == vin }) throw PleosException(PleosFailure.AUTH, "Select a vehicle returned by this Pleos account.")
        selected = vin
    }

    fun refresh(): PleosSnapshot {
        val vin = selected?.takeIf { connected } ?: throw PleosException(PleosFailure.AUTH, "Connect and select a vehicle first.")
        if (now() < nextRefreshAt) throw PleosException(PleosFailure.WAIT, "Wait one minute between manual refreshes.")
        nextRefreshAt = now() + 60_000 // local anti-double-tap rule, not a service quota claim
        listVehicles()
        if (vehicles.none { it.vin == vin }) throw PleosException(PleosFailure.AUTH, "The selected vehicle is no longer in this account.")
        val sections = linkedMapOf<String, PleosSection>()
        var stopped = false
        for (section in PLEOS_SECTIONS) {
            if (stopped) { sections[section] = PleosSection(error = PleosFailure.NOT_REQUESTED); continue }
            sections[section] = try { normalize(section, request("GET", "/v1/vehicles/$vin/$section")) }
                catch (e: PleosException) {
                    if (e.kind == PleosFailure.AUTH) throw e
                    if (e.kind == PleosFailure.RATE) stopped = true
                    PleosSection(error = e.kind, status = e.status, code = e.code)
                }
        }
        return PleosSnapshot(Instant.ofEpochMilli(now()), sections)
    }

    companion object {
        private val VIN = Regex("[A-Z0-9]{17}")
        internal fun allowed(method: String, path: String) = method == "POST" && path == "/v1/auth/personal-token" ||
            method == "GET" && (path == "/v1/vehicles/consent" || path.matches(Regex("/v1/vehicles/[A-Z0-9]{17}/(batteries|powertrains|locations|driving|status)")))

        private fun number(v: Any?, min: Double = 0.0, max: Double = Double.MAX_VALUE): Double? {
            if (v !is Number && (v !is String || !v.matches(Regex("-?\\d+(?:\\.\\d+)?")))) return null
            return v.toString().toDoubleOrNull()?.takeIf { it.isFinite() && it in min..max }
        }
        private fun numeric(o: JSONObject?, key: String, suffix: String = "", max: Double = 100.0) = number(o?.opt(key), max = max)?.let { chargeInput(it) + suffix }
        private fun choice(o: JSONObject?, key: String, vararg values: String) = (o?.opt(key) as? String)?.takeIf { it in values }
        private fun flag(o: JSONObject?, key: String) = (o?.opt(key) as? Boolean)?.let { if (it) "Yes" else "No" }
        internal fun sourceTime(value: Any?): Instant? = (value as? String)?.takeIf { it.contains(Regex("(Z|[+-]\\d{2}:\\d{2})$", RegexOption.IGNORE_CASE)) }
            ?.let { runCatching { Instant.parse(it) }.getOrNull() }?.takeIf { it >= Instant.parse("2000-01-01T00:00:00Z") }
        internal fun distance(o: JSONObject?, max: Double = Double.MAX_VALUE): PleosDistance {
            val value = number(o?.opt("value"), max = max)
            val unit = (o?.opt("unit") as? String)?.takeIf { it in setOf("km", "mile", "miles", "meter", "feet") }
            val factor = when (unit) { "km" -> 1.0; "mile", "miles" -> 1.609344; "meter" -> .001; "feet" -> .0003048; else -> null }
            return PleosDistance(value, unit, if (value != null && factor != null) value * factor else null)
        }
        private fun temperature(o: JSONObject?): String? {
            val n = number(o?.opt("value"), -100.0, 100.0) ?: return null
            val c = when (o?.opt("unit")) { "C" -> n; "F" -> (n - 32) * 5 / 9; else -> return null }
            return String.format(Locale.US, "%.1f°C", c)
        }
        internal fun normalize(section: String, data: JSONObject): PleosSection {
            val at = sourceTime(data.opt("timestamp")) // meta.timestamp is never a source-time fallback
            return when (section) {
                "batteries" -> {
                    val c = data.optJSONObject("charge"); val target = c?.optJSONObject("targetStateOfCharge")
                    PleosSection(at, linkedMapOf("Battery" to numeric(c, "stateOfCharge", "%"), "Plug" to choice(c, "plugin", "connected", "disconnected", "invalid"),
                        "Charging" to flag(c, "charging"), "Charging state" to choice(c, "status", "notCharging", "charging", "fastCharging", "v2lOperating", "v2lStop", "v2xOperating", "reservedCharging", "wirelessCharging"),
                        "AC target" to numeric(target, "standard", "%"), "DC target" to numeric(target, "quick", "%"), "Reported time remaining" to numeric(c, "remainTime", " min", 65535.0)))
                }
                "powertrains" -> {
                    val rows = data.optJSONArray("distanceToEmpties") ?: JSONArray()
                    val ev = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.firstOrNull { it.opt("type") == "EV" }
                    PleosSection(at, distance = distance(ev, 4095.0))
                }
                "locations" -> {
                    val l = data.optJSONObject("location"); val type = number(l?.opt("type"), 0.0, 2.0)
                    val lat = number(l?.opt("latitude"), -90.0, 90.0); val lon = number(l?.opt("longitude"), -180.0, 180.0)
                    val spot = if (type == 0.0 && lat != null && lon != null) Spot(lat, lon) else null
                    PleosSection(at, linkedMapOf("Location" to if (spot != null) "Available (WGS84)" else "No usable WGS84 position"), location = spot)
                }
                "driving" -> PleosSection(at, linkedMapOf("Ignition" to choice(data.optJSONObject("ignition"), "status", "on", "off"),
                    "Parked" to flag(data.optJSONObject("transmission"), "parkingPosition")), distance = distance(data.optJSONObject("odometer"), 16777214.0))
                "status" -> {
                    val fields = linkedMapOf<String, String?>(); val doors = data.optJSONArray("doors")
                    for (i in 0..1) { val row = doors?.optJSONObject(i); val end = if (i == 0) "Front" else "Rear"
                        fields["$end left door"] = choice(row, "left", "open", "closed", "locked"); fields["$end right door"] = choice(row, "right", "open", "closed", "locked") }
                    fields["Hood"] = choice(data, "hood", "open", "closed"); fields["Trunk"] = choice(data, "trunk", "open", "closed")
                    val climate = data.optJSONObject("climateControl")
                    fields["Climate"] = choice(climate, "status", "on", "off"); fields["Cabin temperature"] = temperature(climate?.optJSONObject("temperature"))
                    fields["Outside temperature"] = temperature(data.optJSONObject("outsideTemperature"))
                    PleosSection(at, fields)
                }
                else -> throw PleosException(PleosFailure.ROUTE, "This read is not supported.")
            }
        }
    }
}

/** Separate encrypted namespace. Tokens and readings are never persisted. */
internal class PleosKeys(private val store: Store) {
    private val key = "owner-key-v1"
    fun read(): Pair<String, String>? = runCatching {
        val o = JSONObject(store.get(key) ?: return null)
        val id = o.getString("clientId"); val secret = o.getString("clientSecret")
        if (id.isBlank() || id.length > 512 || secret.isBlank() || secret.length > 4096) null else id to secret
    }.getOrNull()
    fun prepare(id: String, secret: String, remember: Boolean) {
        val before = read()
        if (before != (id to secret)) forget()
        if (remember) store.set(key, JSONObject().put("clientId", id).put("clientSecret", secret).toString())
        else if (before == (id to secret)) forget()
    }
    fun forget() = store.set(key, null)
}
