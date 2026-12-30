package io.github.bobdallama.nirodirect

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID
import kotlin.math.ceil

/** Only estimates; no traffic prediction and no background phone location. */
data class DriveEstimate(val minutes: Int, val checked: Instant, val origin: String, val destination: String, val confirmed: Boolean = false, val routeToken: String = "") {
    fun fresh(now: Instant) = minutes in 1..720 && now.toEpochMilli() - checked.toEpochMilli() in 0 until 86_400_000L
}
data class DriveView(val enabled: Boolean = false, val origin: String = "", val busy: Boolean = false, val message: String = "")
internal class RouteProblem(val explanation: String, val stop: Boolean = false) : IOException(explanation)

/** Only two fixed HTTPS endpoints; redirects are refused and keys never go into URLs. */
private fun java.io.Reader.readTextLimited(): String {
    val result = StringBuilder(); val buffer = CharArray(4096)
    while (true) { val n = read(buffer); if (n < 0) break; if (result.length + n > 1_000_000) throw IOException("Routing response too large"); result.append(buffer, 0, n) }
    return result.toString()
}
internal object RoutingTransport : Transport {
    override fun send(url: String, method: String, headers: Map<String, String>, body: String?): Reply {
        require((method == "GET" && url.startsWith("https://api.heigit.org/photon/v1/api?")) ||
            (method == "POST" && url == OrsRoutes.DIRECTIONS))
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method; c.instanceFollowRedirects = false; c.connectTimeout = 8_000; c.readTimeout = 8_000
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body.toByteArray()) } }
            val code = c.responseCode
            // Never surface provider bodies or URL-bearing network exceptions in diagnostics.
            val stream = if (code in 200..299) c.inputStream else null
            val raw = stream?.bufferedReader()?.use { it.readTextLimited() }.orEmpty()
            return Reply(code, runCatching { JSONObject(raw) }.getOrDefault(JSONObject()), emptyMap())
        } finally { c.disconnect() }
    }
}

internal class OrsRoutes(private val transport: Transport = RoutingTransport) {
    data class Place(val spot: Spot, val label: String)
    private fun request(url: String, method: String, key: String, body: String? = null): JSONObject {
        val reply = try { transport.send(url, method, mapOf("Authorization" to key, "Accept" to "application/json", "Content-Type" to "application/json"), body) }
        catch (_: Exception) { throw RouteProblem("Couldn't reach openrouteservice. Using the fixed offset.", true) }
        when (reply.code) {
            200 -> return reply.json
            401, 403 -> throw RouteProblem("Check your openrouteservice key and service access. Using the fixed offset.", true)
            429 -> throw RouteProblem("openrouteservice quota reached. Try again later. Using the fixed offset.", true)
            else -> throw RouteProblem("No route available from openrouteservice. Using the fixed offset.", reply.code >= 500)
        }
    }
    fun place(address: String, key: String): Place {
        val o = request("https://api.heigit.org/photon/v1/api?q=${URLEncoder.encode(address, "UTF-8")}&limit=3", "GET", key)
        val a = o.optJSONArray("features") ?: JSONArray()
        val places = (0 until a.length()).mapNotNull { i -> runCatching {
            val f = a.getJSONObject(i); val p = f.getJSONObject("properties"); val xy = f.getJSONObject("geometry").getJSONArray("coordinates")
            val point = Spot.of(xy.getDouble(1), xy.getDouble(0)) ?: return@runCatching null
            // Photon has no confidence score. Require a specific street address or named venue,
            // reject ambiguous matches, and ask the owner to confirm every new matched route.
            val street = p.optString("street").trim()
            val house = p.optString("housenumber").trim()
            val name = p.optString("name").trim()
            if (street.isEmpty() || (house.isEmpty() && (name.isEmpty() || p.optString("osm_key") in setOf("place", "highway")))) return@runCatching null
            val label = listOf(name, "$house $street".trim(), p.optString("postcode"), p.optString("city"), p.optString("state"), p.optString("country"))
                .filter { it.isNotBlank() }.distinct().joinToString(", ").take(400)
            Place(point, label)
        }.getOrNull() }
        val best = places.firstOrNull()
            ?: throw RouteProblem("Address not precise enough. Include street, city and postcode. Using the fixed offset.")
        if (places.drop(1).any { HomeLocation.distance(it.spot, best.spot) > 500 })
            throw RouteProblem("Address has more than one match. Add city and postcode. Using the fixed offset.")
        return best
    }
    fun route(from: Place, to: Place, key: String, now: Instant): DriveEstimate {
        fun xy(s: Spot) = JSONArray(listOf(s.lon, s.lat))
        val body = JSONObject().put("coordinates", JSONArray(listOf(xy(from.spot), xy(to.spot)))).put("instructions", false).put("geometry", false)
        val o = request(DIRECTIONS, "POST", key, body.toString())
        val seconds = o.optJSONArray("routes")?.optJSONObject(0)?.optJSONObject("summary")?.optDouble("duration") ?: Double.NaN
        if (!seconds.isFinite() || seconds <= 0 || seconds > 43_200) throw RouteProblem("Drive duration unavailable or over 12 hours. Using the fixed offset.")
        return DriveEstimate(ceil(seconds / 60).toInt(), now, from.label, to.label, routeToken = DriveCache.digest("${from.spot.lat},${from.spot.lon}:${to.spot.lat},${to.spot.lon}"))
    }
    companion object { const val DIRECTIONS = "https://api.heigit.org/openrouteservice/v2/directions/driving-car/json" }
}

/** All configuration, resolved addresses and cache entries use encrypted, app-private storage. */
internal class DriveCache(private val store: Store) {
    private fun config(): JSONObject? = synchronized(LOCK) { runCatching { store.get("config")?.let { JSONObject(it) } }.getOrNull() }
    fun view() = config()?.let { DriveView(true, it.optString("origin")) } ?: DriveView()
    fun save(key: String, origin: String) = synchronized(LOCK) {
        val old = config()
        val value = key.trim().ifEmpty { old?.optString("key").orEmpty() }
        require(value.length in 8..4096 && value.none { it.isWhitespace() || it.code < 32 } && origin.trim().length in 6..500)
        store.set("config", JSONObject().put("key", value).put("origin", origin.trim()).put("revision", UUID.randomUUID().toString()).toString())
        store.set("cache", null); store.set("attempt", null); store.set("approvals", null)
    }
    fun clear() = synchronized(LOCK) { store.clear() }
    private fun fingerprint(event: CalEvent, scope: String, revision: String): String = digest("$scope\n$revision\n${event.id}\n${event.calendar}\n${event.begin}\n${event.address}")
    private fun entries() = runCatching { JSONObject(store.get("cache") ?: "{}") }.getOrDefault(JSONObject())
    private fun approvals() = runCatching { JSONArray(store.get("approvals") ?: "[]").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } }.getOrDefault(emptySet())
    private fun approvedKey(scope: String, revision: String, event: CalEvent, token: String) = digest("$scope:$revision:${event.address}:$token")
    fun confirm(events: List<CalEvent>, scope: String, eventKey: String, token: String, now: Instant, guard: () -> Boolean = { true }): Boolean = synchronized(LOCK) {
        val c = config() ?: return false
        val event = events.singleOrNull { it.key == eventKey } ?: return false
        val e = estimates(listOf(event), scope, now)[eventKey] ?: return false
        if (e.routeToken != token || token.isBlank() || !guard()) return false
        store.set("approvals", JSONArray((approvals() + approvedKey(scope, c.getString("revision"), event, token)).toList().takeLast(40)).toString())
        true
    }
    fun estimates(events: List<CalEvent>, scope: String, now: Instant): Map<String, DriveEstimate> {
        val c = config() ?: return emptyMap(); val all = entries()
        return events.mapNotNull { e -> runCatching {
            val x = all.getJSONObject(fingerprint(e, scope, c.getString("revision")))
            val v = DriveEstimate(x.getInt("minutes"), Instant.ofEpochMilli(x.getLong("checked")), x.getString("origin"), x.getString("destination"), routeToken = x.getString("token")).let { it.copy(confirmed = approvedKey(scope, c.getString("revision"), e, it.routeToken) in approvals()) }
            if (v.fresh(now)) e.key to v else null
        }.getOrNull() }.toMap()
    }
    /** At most 8 eligible events per batch; fresh estimates reused, failures backed off. Guard checked around every request and write. */
    fun refresh(events: List<CalEvent>, scope: String, now: Instant, routes: OrsRoutes = OrsRoutes(), guard: () -> Boolean = { true }): String {
        val c = config() ?: return "Add your key and start address to calculate drive times."
        val revision = c.getString("revision")
        fun current() = guard() && config()?.optString("revision") == revision && !Thread.currentThread().isInterrupted
        if (!current()) return "Drive-time refresh paused."
        val attempt = runCatching { JSONObject(store.get("attempt") ?: "{}") }.getOrDefault(JSONObject())
        if (attempt.optString("scope") == scope && now.toEpochMilli() - attempt.optLong("at") in 0 until 60_000L) return "Wait a minute before updating drive times again."
        val wanted = events.sortedBy { it.begin }.take(8)
        if (wanted.isEmpty()) return "No upcoming eligible calendar events with an address."
        val fresh = estimates(wanted, scope, now)
        val missing = wanted.filter { it.key !in fresh }
        if (missing.isEmpty()) return "Drive times are up to date. Estimates expire after 24 hours."
        synchronized(LOCK) { if (!current()) return "Drive-time refresh paused."; store.set("attempt", JSONObject().put("scope", scope).put("at", now.toEpochMilli()).toString()) }
        val key = c.getString("key"); val origin = c.getString("origin")
        var message = "Drive times updated. Confirm any new matched addresses below. No live traffic."
        val all = JSONObject() // retain only entries for this current event batch, never an unbounded location history
        fun put(e: CalEvent, v: DriveEstimate) { all.put(fingerprint(e, scope, revision), JSONObject().put("minutes", v.minutes).put("checked", v.checked.toEpochMilli()).put("origin", v.origin).put("destination", v.destination).put("token", v.routeToken)) }
        wanted.forEach { e -> fresh[e.key]?.let { put(e, it) } }
        try {
            if (!current()) return "Drive-time refresh paused."
            val start = routes.place(origin, key)
            for (e in missing) {
                if (!current()) return "Drive-time refresh paused."
                try {
                    val end = routes.place(e.address, key)
                    if (!current()) return "Drive-time refresh paused."
                    val result = routes.route(start, end, key, now)
                    if (!current()) return "Drive-time refresh paused."
                    put(e, result)
                } catch (p: RouteProblem) { message = p.explanation; if (p.stop) break }
            }
        } catch (p: RouteProblem) { message = p.explanation }
        synchronized(LOCK) { if (current()) store.set("cache", all.toString()) }
        return message
    }
    companion object {
        private val LOCK = Any()
        fun digest(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

internal object DriveTimes {
    private val lock = Any()
    private val refreshLock = java.util.concurrent.locks.ReentrantLock()
    private fun prefs(c: Context) = c.getSharedPreferences("settings", 0)
    private fun cache(c: Context) = DriveCache(SecureStore(c, "routing"))
    fun view(c: Context) = if (BuildConfig.BETA_FEATURES) synchronized(lock) { cache(c).view() } else DriveView()
    fun save(c: Context, key: String, origin: String, guard: () -> Boolean = { true }) = synchronized(lock) { require(BuildConfig.BETA_FEATURES && guard()); cache(c).save(key, origin) }
    fun clear(c: Context) = synchronized(lock) { cache(c).clear() }
    private fun scope(c: Context, h: Preheat): String? = WalkAway.identity(SecureStore(c), h.slot)?.let { "$it:${prefs(c).getLong(AccountConnection.REVISION, 0)}:${h.slot}" }
    private fun active(c: Context, h: Preheat) = BuildConfig.BETA_FEATURES && AccountConnection.legacy(c) && h.on && h.calendar && PhoneCalendar.allowed(c)
    fun estimates(c: Context, events: List<CalEvent>, h: Preheat, now: Instant): Map<String, DriveEstimate> = synchronized(lock) {
        if (!active(c, h)) return emptyMap()
        cache(c).estimates(events, scope(c, h) ?: return emptyMap(), now)
    }
    fun confirm(c: Context, eventKey: String, token: String): Boolean = synchronized(lock) {
        val h = Preheat.load(prefs(c)); val now = Instant.now()
        if (!active(c, h)) return false
        val contextKey = scope(c, h) ?: return false
        val events = PhoneCalendar.events(c, now, now.plus(Preheater.AHEAD).plusSeconds(45_000))
            .filter { it.calendar !in h.calendarsOff && it.key !in h.skipped }
        cache(c).confirm(events, contextKey, eventKey, token, now) {
            val current = Preheat.load(prefs(c))
            active(c, current) && current.json() == h.json() && scope(c, current) == contextKey
        }
    }
    fun refresh(c: Context, now: Instant = Instant.now()): String {
        if (!refreshLock.tryLock()) return "Drive times are already being updated."
        try {
        val h = Preheat.load(prefs(c)); if (!active(c, h)) return "Turn on preheat and calendar events to update drive times."
        val contextKey = scope(c, h) ?: return "Select a signed-in car to calculate drive times."
        val engine = cache(c)
        val events = PhoneCalendar.events(c, now, now.plus(Preheater.AHEAD).plusSeconds(43_200 + 1_800))
            .filter { it.calendar !in h.calendarsOff && it.key !in h.skipped }
        // Settings can change during network IO. Never commit a response for a different car/account/setup.
        return engine.refresh(events, contextKey, now, guard = {
            val current = Preheat.load(prefs(c))
            active(c, current) && current.json() == h.json() && scope(c, current) == contextKey
        })
        } finally { refreshLock.unlock() }
    }
}
