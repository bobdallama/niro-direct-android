package io.github.bobdallama.nirodirect

import org.json.JSONArray
import org.json.JSONObject
import java.net.CookieHandler
import java.net.CookieManager
import java.net.HttpURLConnection
import java.net.URL
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/** [signIn] is true when only the person can fix it, by signing in again. */
/** [refused] means that Kia turned down the saved login, so nothing may keep sending it by itself. */
open class KiaException(message: String, val signIn: Boolean = false, val refused: Boolean = signIn) : Exception(message)

/** An answer that says nothing about whether Kia passed the command on. */
class UnclearException(message: String) : KiaException(message)

/** Kia turned down the PIN, so the person has to type it again. */
class WrongPinException(message: String) : KiaException(message)

/** Where the login and tokens are kept. On a phone this is [SecureStore]. */
interface Store {
    val legacyConnectionActive: Boolean get() = true
    val connectionRevision: Long get() = 0
    fun get(key: String): String?
    fun set(key: String, value: String?)
    fun clear()
}

/** What is saved for the signed-in account, whichever region it is in. */
internal object Keys {
    const val REGION = "region"
    const val USER = "user"
    const val PASS = "pass"
    const val REMEMBER = "remember"
    const val SESSION = "session"
    /** Set once this session has read the car list. */
    const val CAR = "car"
    /** The car's name, from versions that knew only one car. */
    const val NAME = "name"
    const val CARS = "cars"
    const val CHOSEN = "chosen"
    const val OWNER = "owner"
}

enum class Region(val label: String, val degrees: String, val temps: IntRange, val usualTemp: Int) {
    US("United States", "°F", 62..82, 72), CANADA("Canada", "°C", 17..27, 22)
}

val RUN_RANGE = 1..30

/** Starting climate on a hybrid could run the gas engine, so it is refused unless Kia lists the car as electric. */
internal class NotElectricException : KiaException("Climate is turned off for this car, because Kia doesn't list it as fully electric. Starting climate could run a gas engine, which is dangerous in a closed garage.")

/** Kia's fuel type decides. If Kia gives none, the model name has to say EV. */
internal fun isElectric(fuel: String, electric: String, model: String) =
    if (HYBRID.containsMatchIn(model)) false else if (fuel.isEmpty() || fuel == "null") Regex("\\b(EV[369]?|electric)\\b", RegexOption.IGNORE_CASE).containsMatchIn(model) else fuel == electric
/** A name that says so is believed over anything else. */
private val HYBRID = Regex("hybrid|\\bp?hev\\b", RegexOption.IGNORE_CASE)

/** What every region can do. The calls block, so run them off the main thread. */
interface KiaService {
    val hasLogin: Boolean
    val carName: String
    /** The electric cars on the account that this app knows. */
    val cars: List<Car> get() = emptyList()
    /** Everything below is about this car. */
    val slot: Int get() = 0
    /** Only call this while nothing else is running. */
    fun use(slot: Int) {}
    /** The person's own name for this car. Empty brings back the one from Kia. */
    fun rename(name: String) {}
    fun signIn(user: String, password: String): SignIn
    /** Returns the details to pass to [verifyCode]. */
    fun sendCode(need: SignIn.NeedsCode, byText: Boolean): SignIn.NeedsCode
    fun verifyCode(need: SignIn.NeedsCode, code: String)
    /** True when a command needs the Kia PIN and none is saved. */
    val needsPin: Boolean get() = false
    fun savePin(pin: String) {}
    fun status(): CarStatus
    /** When the last [status] had no battery level: what Kia sent instead, without anything personal. */
    val report: String? get() = null
    /** Everything the last [status] was made from, for the developer. See [outline]. */
    val details: String? get() = null
    fun forget()

    // Commands. [tick] gets the seconds waited so far.
    fun lock(tick: (Int) -> Unit = {}): Outcome
    fun unlock(tick: (Int) -> Unit = {}): Outcome
    fun startCharge(tick: (Int) -> Unit = {}): Outcome
    fun stopCharge(tick: (Int) -> Unit = {}): Outcome
    /** [temp] is in the region's own degrees. */
    fun startClimate(temp: Int, minutes: Int, extras: Extras = Extras(), tick: (Int) -> Unit = {}): Outcome
    /** Both are from [LIMITS]. [ac] is for home charging and [dc] for fast charging. */
    fun setLimits(ac: Int, dc: Int, tick: (Int) -> Unit = {}): Outcome
    /** Where Kia last saw the car, or null. */
    fun spot(): Spot?
    fun stopClimate(tick: (Int) -> Unit = {}): Outcome
    /** Asks the car itself for fresh data. This wakes the car and uses a little of the 12V battery. */
    fun wake(tick: (Int) -> Unit = {}): Outcome
}

internal fun savedRegion(store: Store) = Region.entries.firstOrNull { it.name == store.get(Keys.REGION) } ?: Region.US
internal fun kiaService(store: Store, region: Region): KiaService = when (region) { Region.US -> KiaApi(store); Region.CANADA -> KiaCanadaApi(store) }

class Reply(val code: Int, val json: JSONObject, private val headers: Map<String, String>) {
    fun header(name: String) = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.takeIf { it.isNotEmpty() }
}

fun interface Transport {
    fun send(url: String, method: String, headers: Map<String, String>, body: String?): Reply
}

object HttpTransport : Transport {
    init {
        // Kia Canada's website needs its cookies back. They stay in memory, and the US service gets none.
        CookieHandler.setDefault(CookieManager(null) { uri, _ -> uri?.host == "kiaconnect.ca" })
    }

    override fun send(url: String, method: String, headers: Map<String, String>, body: String?): Reply {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 30_000
            c.readTimeout = if (url.endsWith("/rltmvhclsts")) 90_000 else 30_000 // that one waits for the car
            c.instanceFollowRedirects = false // never carry the login to another address
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (body != null) {
                c.doOutput = true
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            val text = (if (code >= 400) c.errorStream else c.inputStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(text) }.getOrDefault(JSONObject())
            return Reply(code, json, c.headerFields.filterKeys { it != null }.mapValues { it.value.firstOrNull().orEmpty() })
        } finally {
            c.disconnect()
        }
    }
}

sealed interface SignIn {
    data object Done : SignIn
    /** Kia wants a one-time code. [phone] and [email] are partly hidden by Kia. */
    data class NeedsCode(val otpKey: String, val xid: String, val phone: String, val email: String) : SignIn
}

enum class Outcome { DONE, FAILED, NO_ANSWER }

/**
 * Talks to Kia's US owner service the way Kia's own app does. Ported from the iPhone version, and the calls block,
 * so run them off the main thread.
 */
class KiaApi(
    private val store: Store,
    transport: Transport = HttpTransport,
    private val pause: (Long) -> Unit = Thread::sleep,
    private val clock: () -> Long = System::currentTimeMillis,
) : KiaService {
    private val transport = legacyTransport(store, transport)
    override val hasLogin get() = store.get(Keys.USER) != null && store.get(Keys.PASS) != null
    private val garage = Garage(store)
    override val carName get() = garage.name(slot)
    override val cars get() = garage.cars()
    override fun rename(name: String) = garage.rename(slot, name)
    override var slot = garage.chosen()
        private set
    override fun use(slot: Int) { this.slot = slot }

    override fun forget() = store.clear()

    // ---------- Sign-in ----------

    override fun signIn(user: String, password: String): SignIn {
        garage.signingIn(Region.US, user); slot = garage.chosen()
        store.set(Keys.USER, user); store.set(Keys.PASS, password)
        store.set(Keys.REMEMBER, null); store.set(Keys.SESSION, null); store.set(Keys.CAR, null)
        return try {
            authenticate()
        } catch (e: KiaException) {
            store.set(Keys.PASS, null) // do not keep a login Kia turned down
            throw e
        }
    }

    override fun sendCode(need: SignIn.NeedsCode, byText: Boolean): SignIn.NeedsCode {
        val r = raw("cmm/sendOTP", "POST", JSONObject(),
            mapOf("otpkey" to need.otpKey, "notifytype" to if (byText) "SMS" else "EMAIL", "xid" to need.xid))
        if (!r.ok()) throw KiaException(r.message())
        return need
    }

    override fun verifyCode(need: SignIn.NeedsCode, code: String) {
        val r = raw("cmm/verifyOTP", "POST", JSONObject().put("otp", code), mapOf("otpkey" to need.otpKey, "xid" to need.xid))
        if (!r.ok()) throw KiaException(r.message())
        val remember = r.header("rmtoken")
        val f = raw("prof/authUser", "POST", credentials(), mapOf("sid" to r.header("sid").orEmpty(), "rmtoken" to remember.orEmpty()))
        newSession(f.header("sid") ?: throw KiaException(f.message()))
        if (remember != null) store.set(Keys.REMEMBER, remember)
    }

    private fun credentials() = JSONObject()
        .put("deviceKey", deviceId()).put("deviceType", 2)
        .put("userCredential", JSONObject().put("userId", store.get(Keys.USER)).put("password", store.get(Keys.PASS)))

    private fun authenticate(): SignIn {
        if (!hasLogin) throw KiaException("Sign in to Kia first.", signIn = true)
        val remember = store.get(Keys.REMEMBER)
        val r = raw("prof/authUser", "POST", credentials().put("tncFlag", 1), if (remember != null) mapOf("rmtoken" to remember) else emptyMap())
        r.header("sid")?.let { newSession(it); return SignIn.Done }
        val key = r.json.at("payload.otpKey")?.toString() ?: throw KiaException(r.message(), refused = true)
        return SignIn.NeedsCode(key, r.header("xid").orEmpty(),
            r.json.at("payload.phone")?.toString().orEmpty(), r.json.at("payload.email")?.toString().orEmpty())
    }

    /** Kia's vehicle key only works with the session it came from, so a new session drops the old key. */
    private fun newSession(sid: String) { store.set(Keys.CAR, null); store.set(Keys.SESSION, sid) }

    private fun signInAgain() {
        if (authenticate() !is SignIn.Done) throw KiaException("Kia needs a new sign-in code. Sign in again.", signIn = true)
    }

    private fun findCar() {
        val r = raw("ownr/gvl", "GET", null, mapOf("sid" to store.get(Keys.SESSION).orEmpty()))
        if (r.sessionExpired()) throw SessionExpired()
        if (!r.ok()) throw KiaException(r.message())
        val list = r.json.at("payload.vehicleSummary") as? JSONArray ?: JSONArray()
        val cars = (0 until list.length()).mapNotNull { list.optJSONObject(it) }
        garage.update(cars.map { car ->
            Listed(car.optString("vehicleIdentifier"), car.optString("vehicleKey"), car.optString("nickName").ifEmpty { car.optString("modelName") }, car.optString("modelName"),
                car.optString("modelYear"), isElectric(car.optString("fuelType"), ELECTRIC.toString(), car.optString("modelName")), car.optString("colorName"), car.optString("trimName"))
        })
    }

    // ---------- Calls ----------

    private class SessionExpired : Exception()

    /** Signs in again once if the session has expired. [body] is built late, because signing in changes the vehicle key. */
    private fun call(path: String, method: String, body: (() -> JSONObject)? = null, retry: Boolean = true): Reply {
        try {
            if (store.get(Keys.SESSION) == null) signInAgain()
            if (!garage.current || garage.find(slot) == null) findCar()
            if (path == "rems/start" && !garage.get(slot).electric) {
                findCar() // the car may have changed
                if (!garage.get(slot).electric) throw NotElectricException()
            }
            val r = raw(path, method, body?.invoke(), mapOf("sid" to store.get(Keys.SESSION).orEmpty(), "vinkey" to garage.get(slot).key))
            if (r.sessionExpired()) throw SessionExpired()
            if (!r.ok()) throw KiaException(r.message())
            return r
        } catch (e: SessionExpired) {
            if (!retry) throw KiaException("Kia ended the session. Try again.")
            store.set(Keys.SESSION, null)
            return call(path, method, body, retry = false)
        }
    }

    private fun raw(path: String, method: String, body: JSONObject?, extra: Map<String, String>): Reply {
        val r = transport.send(BASE + path, method, headers() + extra, body?.toString())
        if (!r.json.has("status") && r.code !in 200..299) throw UnclearException("Kia returned ${r.code}")
        return r
    }

    private fun Reply.ok() = !json.has("status") || json.at("status.statusCode").toString().toDoubleOrNull() == 0.0
    private fun Reply.message() = json.at("status.errorMessage")?.toString()?.takeIf { it.isNotEmpty() } ?: "Kia did not accept the request"
    private fun Reply.sessionExpired(): Boolean {
        if (ok()) return false
        fun n(k: String) = json.at("status.$k").toString().toDoubleOrNull()?.toInt()
        return (n("statusCode") == 1 && n("errorType") == 1 && n("errorCode") in listOf(1003, 1005)) ||
            message().contains("invalid vehicle for current session", ignoreCase = true)
    }

    // ---------- The car ----------

    override var details: String? = null
        private set

    /** Reads what Kia already has. Does not wake the car. */
    override fun status(): CarStatus {
        fun ask() = call("cmm/gvi", "POST", {
            JSONObject()
                .put("vehicleConfigReq", JSONObject(mapOf("airTempRange" to "0", "maintenance" to "1", "seatHeatCoolOption" to "0", "vehicle" to "1", "vehicleFeature" to "0")))
                // "drivingActivty" is Kia's own spelling.
                .put("vehicleInfoReq", JSONObject(mapOf("drivingActivty" to "0", "dtc" to "1", "enrollment" to "1", "functionalCards" to "0", "location" to "1", "vehicleStatus" to "1", "weather" to "0")))
                .put("vinKey", JSONArray().put(garage.get(slot).key))
        })
        var r = ask()
        // An empty answer usually means an old vehicle key.
        if (r.json.at("payload.vehicleInfoList.0") == null) { store.set(Keys.CAR, null); r = ask() }
        r.json.at("payload.vehicleInfoList.0.vehicleConfig.vehicleDetail.vehicle.trim").let { (it as? JSONObject)?.optString("trimName") ?: it as? String }?.let { garage.learnTrim(slot, it) }
        val hasLimits = r.json.at("payload.vehicleInfoList.0.lastVehicleInfo.vehicleStatusRpt.vehicleStatus.evStatus.targetSOC") is JSONArray
        val limits = if (hasLimits) null else runCatching { call("evc/gts", "GET").json.at("payload.targetSOClist") as? JSONArray }.getOrNull()
        details = "US\nSaved: " + outline(r.json.at("payload.vehicleInfoList.0.lastVehicleInfo.vehicleStatusRpt.vehicleStatus"))
        return parseStatus(r.json, limits)
    }

    override fun lock(tick: (Int) -> Unit) = command("rems/door/lock", "GET", null, tick)
    override fun unlock(tick: (Int) -> Unit) = command("rems/door/unlock", "GET", null, tick)
    override fun startCharge(tick: (Int) -> Unit) = command("evc/charge", "POST", { JSONObject().put("chargeRatio", 100) }, tick)
    override fun stopCharge(tick: (Int) -> Unit) = command("evc/cancel", "GET", null, tick)
    override fun stopClimate(tick: (Int) -> Unit) = command("rems/stop", "GET", null, tick)
    override fun wake(tick: (Int) -> Unit) = command("rems/rvs", "POST", { JSONObject().put("requestType", 0) }, tick)

    override fun setLimits(ac: Int, dc: Int, tick: (Int) -> Unit): Outcome {
        require(ac in LIMITS && dc in LIMITS)
        fun plug(type: Int, level: Int) = JSONObject().put("plugType", type).put("targetSOClevel", level)
        return command("evc/sts", "POST", { JSONObject().put("targetSOClist", JSONArray().put(plug(0, dc)).put(plug(1, ac))) }, tick)
    }

    override fun spot() = status().spot

    override fun startClimate(temp: Int, minutes: Int, extras: Extras, tick: (Int) -> Unit): Outcome {
        require(temp in Region.US.temps && minutes in RUN_RANGE)
        val rear = if (extras.rear) 1 else 0
        val wheel = if (extras.wheel) 1 else 0
        val climate = JSONObject()
            .put("airTemp", JSONObject().put("unit", 1).put("value", temp.toString()))
            .put("airCtrl", true).put("defrost", extras.defrost)
            .put("heatingAccessory", JSONObject(mapOf("rearWindow" to rear, "sideMirror" to wheel, "steeringWheel" to wheel, "steeringWheelStep" to wheel)))
            .put("ignitionOnDuration", JSONObject().put("unit", 4).put("value", minutes))
        // The same seat values as the iPhone version. They are left out when both are off, because some cars refuse them.
        fun seat(s: Seat) = JSONObject().put("heatVentType", s.ordinal).put("heatVentLevel", if (s == Seat.OFF) 1 else 4).put("heatVentStep", 1)
        // Built late, because the model is only known once the car has been found.
        fun seats(climate: JSONObject) {
            if (extras.driver == Seat.OFF && extras.passenger == Seat.OFF) return
            // The others want every seat named, as in the iPhone version.
            val niro = garage.model(slot) == Model.NIRO
            fun other(s: Seat) = seat(s).apply { if (!niro && s == Seat.OFF) put("heatVentStep", 0) }
            val seats = JSONObject().put("driverSeat", other(extras.driver)).put("passengerSeat", other(extras.passenger))
            if (!niro) seats.put("rearLeftSeat", other(Seat.OFF)).put("rearRightSeat", other(Seat.OFF))
            climate.put("heatVentSeat", seats)
        }
        return command("rems/start", "POST", { JSONObject().put("remoteClimate", climate.also(::seats)) }, tick)
    }

    /** Sends a command, then asks Kia every 3 seconds whether the car has done it. [tick] gets the seconds waited. */
    private fun command(path: String, method: String, body: (() -> JSONObject)?, tick: (Int) -> Unit): Outcome {
        val xid = call(path, method, body).header("xid") ?: return Outcome.NO_ANSWER
        val start = clock()
        while (clock() - start < 90_000) {
            pause(3000)
            tick(((clock() - start) / 1000).toInt())
            val p = runCatching { call("cmm/gts", "POST", { JSONObject().put("xid", xid) }).json.at("payload") as? JSONObject }.getOrNull() ?: continue
            val values = p.keys().asSequence().map { p.opt(it)?.toString()?.toDoubleOrNull()?.toInt() }.toList()
            if (values.isNotEmpty() && values.all { it == 0 }) return Outcome.DONE
            if (values.any { it == 2 || it == 3 }) return Outcome.FAILED
        }
        return Outcome.NO_ANSWER
    }

    // ---------- Headers ----------

    private fun deviceId() = store.get(DEVICE) ?: UUID.randomUUID().toString().uppercase().also { store.set(DEVICE, it) }
    private fun clientId() = store.get(CLIENT) ?: UUID.randomUUID().toString().also { store.set(CLIENT, it) }

    /** The same values the iPhone version sends, because those are known to work. */
    private fun headers() = mapOf(
        "content-type" to "application/json;charset=utf-8", "accept" to "application/json", "accept-language" to "en-US,en;q=0.9",
        "accept-charset" to "utf-8", "apptype" to "L", "appversion" to "7.22.0", "clientid" to "SPACL716-APL", "clientuuid" to clientId(),
        "from" to "SPA", "language" to "0", "offset" to (ZonedDateTime.now(ZoneId.systemDefault()).offset.totalSeconds / 3600).toString(),
        "ostype" to "iOS", "osversion" to "15.8.5", "phonebrand" to "iPhone", "secretkey" to "sydnat-9kykci-Kuhtep-h5nK",
        "to" to "APIGW", "tokentype" to "A", "user-agent" to "KIAPrimo_iOS/37 CFNetwork/1335.0.3.4 Darwin/21.6.0",
        "date" to DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).format(ZonedDateTime.now(ZoneOffset.UTC)),
        "deviceid" to deviceId(),
    )

    companion object {
        private const val BASE = "https://api.owners.kia.com/apigw/v1/"
        private const val ELECTRIC = 4
        private const val DEVICE = "device"
        private const val CLIENT = "client"
    }
}
