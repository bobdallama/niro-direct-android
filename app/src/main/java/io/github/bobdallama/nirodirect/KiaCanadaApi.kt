package io.github.bobdallama.nirodirect

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.UUID

/**
 * Kia's Canadian owner service, which is separate from the US one. Every command also needs the Kia PIN.
 *
 * The requests follow two MIT-licensed projects that work in Canada: hyundai_kia_connect_api (Fuat Akgun and others) and
 * egmp-bluelink-scriptable (Andy Fase).
 */
class KiaCanadaApi(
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
    override fun use(slot: Int) { if (slot != this.slot) report = null; this.slot = slot }

    override fun forget() = store.clear()

    // ---------- Sign-in ----------

    override fun signIn(user: String, password: String): SignIn {
        garage.signingIn(Region.CANADA, user); use(garage.chosen())
        store.set(Keys.USER, user); store.set(Keys.PASS, password); store.set(PIN, null)
        listOf(Keys.REMEMBER, Keys.SESSION, Keys.CAR).forEach { store.set(it, null) }
        return try {
            authenticate()
        } catch (e: KiaException) {
            store.set(Keys.PASS, null) // do not keep a login Kia turned down
            throw e
        }
    }

    private fun authenticate(): SignIn {
        if (!hasLogin) throw KiaException("Sign in to Kia first.", signIn = true)
        // The site gives out its cookies on the sign-in page. If this fails, the sign-in itself says why.
        runCatching { transport.send("$SITE/login", "GET", headers(), null) }
        val r = raw("v2/login", JSONObject().put("loginId", store.get(Keys.USER)).put("password", store.get(Keys.PASS)))
        if (r.ok()) { newSession(r.json); return SignIn.Done }
        if (r.error() != NEEDS_CODE) {
            // Stop here instead of trying a bad login again, because Kia locks the account after a few tries.
            if (r.error() in BAD_LOGIN) store.set(Keys.PASS, null)
            throw r.turnedDown()
        }
        val m = raw("mfa/selverifmeth", JSONObject().put("mfaApiCode", MFA).put("userAccount", store.get(Keys.USER))).also { if (!it.ok()) throw it.turnedDown() }
        val email = m.json.at("result.emailList.0")?.toString() ?: store.get(Keys.USER).orEmpty()
        // Email only: the two projects disagree on how to ask for a text message.
        return SignIn.NeedsCode(otpKey = "", xid = m.json.at("result.userInfoUuid")?.toString().orEmpty(), phone = "", email = email)
    }

    override fun sendCode(need: SignIn.NeedsCode, byText: Boolean): SignIn.NeedsCode {
        val r = raw("mfa/sendotp", JSONObject().put("otpMethod", "E").put("mfaApiCode", MFA).put("userAccount", need.email)
            .put("userPhone", "").put("userInfoUuid", need.xid)).orThrow()
        return need.copy(otpKey = r.json.at("result.otpKey")?.toString() ?: throw KiaException("Kia did not send a code. Try again."))
    }

    override fun verifyCode(need: SignIn.NeedsCode, code: String) {
        val user = store.get(Keys.USER)
        val r = raw("mfa/validateotp", JSONObject().put("otpNo", code).put("userAccount", user).put("otpKey", need.otpKey).put("mfaApiCode", MFA)).orThrow()
        val key = r.json.at("result.otpValidationKey")?.toString()
        if (r.json.at("result.verifiedOtp") != true || key == null) throw KiaException("Kia did not accept that code.")
        newSession(raw("mfa/genmfatkn", JSONObject().put("userAccount", user).put("otpEmail", need.email).put("mfaApiCode", MFA)
            .put("otpValidationKey", key).put("mfaYn", "Y")).orThrow().json)
    }

    private fun newSession(json: JSONObject) {
        val token = json.at("result.token.accessToken")?.toString() ?: throw KiaException("Kia's sign-in answer was incomplete.")
        store.set(Keys.CAR, null); store.set(Keys.SESSION, token)
    }

    private fun signInAgain() {
        if (authenticate() !is SignIn.Done) throw KiaException("Kia needs a new sign-in code. Sign in again.", signIn = true)
    }

    // ---------- Status ----------

    /** Reads what Kia already has. Does not wake the car. */
    override fun status(): CarStatus {
        val saved = call("lstvhclsts").json.at("result.status") as? JSONObject ?: throw KiaException("Kia sent no vehicle data")
        val status = withBattery(saved)
        // These two only add details, so the status still shows without them.
        val service = runCatching { call("nxtsvc").json.at("result.maintenanceInfo") as? JSONObject }.getOrNull()
        val limits = runCatching { call("evc/selsoc").json.at("result") as? JSONArray }.getOrNull()
        details = "Canada\nSaved: ${outline(saved)}\nFrom the car: ${heard?.takeIf { it.first == slot }?.second ?: fresh?.let(::outline) ?: "nothing yet"}"
        return parseCanada(status, service, limits)
    }

    override var details: String? = null
        private set
    /** All of what the car sent last, for [details], and which car it was. [fresh] has only the parts that the app uses. */
    private var heard: Pair<Int, String>? = null

    /** What the car itself sent after the last [wake], without anything about where it is. Kia's saved status can stay behind it for hours. Kept with the login, so it is still there after a restart and for the widgets. */
    private var fresh: JSONObject?
        get() = store.get(FRESH + slot)?.let { runCatching { JSONObject(it) }.getOrNull() }
        set(v) = store.set(FRESH + slot, v?.let { o -> JSONObject().apply { FRESH_PARTS.forEach { k -> if (o.has(k)) put(k, o.get(k)) } }.toString() })

    /** The newer of the two, and with a battery level: for some cars Kia leaves the battery out of the saved status, but sends it from another address or after a refresh from the car. */
    private fun withBattery(kias: JSONObject): JSONObject {
        fun JSONObject.knows() = at("evStatus.batteryStatus").whole() != null
        fun JSONObject.date() = at("lastStatusDate")?.toString().orEmpty()
        report = null
        val mine = fresh
        val saved = if (mine != null && mine.has("doorLock") && mine.has("airCtrlOn") && mine.date() > kias.date()) JSONObject(kias.toString()).apply { mine.keys().forEach { put(it, mine.get(it)) } } else kias
        if (saved.knows()) return saved
        val other = runCatching { withSession { raw("sltvhcl", JSONObject().put("vehicleId", it["vehicleId"]), it).orThrow() }.json.at("result.status") as? JSONObject }.getOrNull()
        val best = listOfNotNull(mine, other, kias).filter { it.knows() }.maxByOrNull { it.date().ifEmpty { saved.date() } }
        if (best == null) report = listOf("saved" to saved, "second" to other, "from the car" to mine).joinToString("\n") { (name, o) -> "$name: ${o?.let(::outline) ?: "nothing"}" }
        return if (best == null) saved else JSONObject(saved.toString()).put("evStatus", best.at("evStatus")).apply { if (older(best.date(), saved.date())) put(OLD_BATTERY, best.date()) } // so an old level never gets a new time
    }

    /** What Kia sent instead of the battery level, for finding out why. See [outline]. */
    override var report: String? = null
        private set

    private fun findCar() {
        val list = raw("vhcllst", null, mapOf("accessToken" to store.get(Keys.SESSION).orEmpty())).orThrow().json.at("result.vehicles") as? JSONArray ?: JSONArray()
        val cars = (0 until list.length()).mapNotNull { list.optJSONObject(it) }
        garage.update(cars.map { car ->
            Listed(car.optString("vehicleId"), car.optString("vehicleId"), car.optString("nickName").ifEmpty { car.optString("modelName") }, car.optString("modelName"),
                car.optString("modelYear"), isElectric(car.optString("fuelKindCode"), "E", car.optString("modelName")), car.optString("exteriorColor"), car.optString("trim"))
        })
    }

    private class SessionExpired : KiaException("Kia ended the session. Try again.")

    /** Signs in again once if the session has ended. Kia Canada also ends it when the phone changes network. */
    private fun <T> withSession(retry: Boolean = true, run: (Map<String, String>) -> T): T {
        try {
            if (store.get(Keys.SESSION) == null) signInAgain()
            if (!garage.current || garage.find(slot) == null) findCar()
            return run(mapOf("accessToken" to store.get(Keys.SESSION).orEmpty(), "vehicleId" to garage.get(slot).key))
        } catch (e: SessionExpired) {
            if (!retry) throw e
            store.set(Keys.SESSION, null)
            return withSession(retry = false, run)
        }
    }

    private fun call(path: String) = withSession { raw(path, null, it).orThrow() }

    // ---------- Commands ----------

    override val needsPin get() = store.get(PIN) == null
    override fun savePin(pin: String) = store.set(PIN, pin)

    override fun lock(tick: (Int) -> Unit) = command("drlck", tick).also { did(it, "doorLock", true) }
    override fun unlock(tick: (Int) -> Unit) = command("drulck", tick).also { did(it, "doorLock", false) }
    override fun startCharge(tick: (Int) -> Unit) = command("evc/rcstrt", tick).also { did(it, "batteryCharge", true) }
    override fun stopCharge(tick: (Int) -> Unit) = command("evc/rcstp", tick).also { did(it, "batteryCharge", false) }
    /** Puts what the car has just confirmed into what it said before, so that a refresh doesn't bring the old answer back. */
    private fun did(r: Outcome, part: String, now: Boolean) { if (r == Outcome.DONE) fresh?.let { o -> (if (part == "batteryCharge") o.optJSONObject("evStatus") else o)?.put(part, now); fresh = o } }

    override fun stopClimate(tick: (Int) -> Unit) = command("evc/rfoff", tick).also { did(it, "airCtrlOn", false) }
    override fun wake(tick: (Int) -> Unit): Outcome { (call("rltmvhclsts").json.at("result.status") as? JSONObject)?.let { fresh = it; heard = slot to outline(it) }; return Outcome.DONE }

    override fun setLimits(ac: Int, dc: Int, tick: (Int) -> Unit): Outcome {
        require(ac in LIMITS && dc in LIMITS)
        fun plug(type: Int, level: Int) = JSONObject().put("plugType", type).put("level", level)
        return command("evc/setsoc", tick, REMOTE_PAGE + ("offset" to "-8")) { JSONObject().put("tsoc", JSONArray().put(plug(0, dc)).put(plug(1, ac))) }
    }

    override fun spot(): Spot? {
        val r = withSession { session ->
            val pass = pinPass(session)
            raw("fndmcr", JSONObject().put("pin", store.get(PIN)), session + REMOTE_PAGE + ("pAuth" to pass)).orThrow()
        }
        return Spot.of(r.json.at("result.coord.lat"), r.json.at("result.coord.lon"))
    }

    override fun startClimate(temp: Int, minutes: Int, extras: Extras, tick: (Int) -> Unit): Outcome {
        require(temp in Region.CANADA.temps && minutes in RUN_RANGE)
        withSession {
            if (!garage.get(slot).electric) findCar() // the car may have changed
            if (!garage.get(slot).electric) throw NotElectricException()
        }
        val heating = when { extras.rear && extras.wheel -> 1; extras.rear -> 2; extras.wheel -> 3; else -> 0 }
        fun seat(s: Seat) = when (s) { Seat.OFF -> 0; Seat.HEAT -> 8; Seat.COOL -> 5 } // high heat and high cool
        val seats = JSONObject().put("drvSeatOptCmd", seat(extras.driver)).put("astSeatOptCmd", seat(extras.passenger)).put("rlSeatOptCmd", 0).put("rrSeatOptCmd", 0)
        // Built late, because the model year is only known once the car has been found.
        fun body(name: String) = {
            JSONObject().put(name, JSONObject().put("airCtrl", 1).put("defrost", extras.defrost).put("heating1", heating).put("igniOnDuration", minutes)
                .apply { if (extras.driver != Seat.OFF || extras.passenger != Seat.OFF) put("seatHeaterVentCMD", seats) }
                .put("airTemp", JSONObject().put("value", canadaTempCode(temp, garage.get(slot).year.toIntOrNull())).put("unit", 0).put("hvacTempType", 1))) }
        return try {
            command("evc/rfon", tick, body = body("hvacInfo"))
        } catch (e: WrongShape) {
            command("evc/rfon", tick, body = body("remoteControl")) // some newer cars want the same settings under this name
        }.also { did(it, "airCtrlOn", true) }
    }

    private class WrongShape(message: String) : KiaException(message)

    /** Trades the PIN for a pass that Kia wants with every command. A PIN Kia turns down is deleted, because Kia locks it after a few tries. */
    private fun pinPass(session: Map<String, String>): String {
        val pin = store.get(PIN) ?: throw WrongPinException("Kia needs your PIN for this.")
        val r = raw("vrfypin", JSONObject().put("pin", pin), session - "vehicleId")
        if (r.error() in BAD_PIN) {
            store.set(PIN, null)
            throw WrongPinException("Kia did not accept the PIN (code ${r.error()}). Nothing was sent to the car.")
        }
        if (r.error() == PIN_LOCKED) {
            store.set(PIN, null)
            throw KiaException("Kia has locked your PIN (code $PIN_LOCKED). Reset it in the Kia app or on kiaconnect.ca.")
        }
        return r.orThrow().json.at("result.pAuth")?.toString() ?: throw KiaException("Kia's answer to the PIN was incomplete. Nothing was sent to the car.")
    }

    /** Sends a command, then asks Kia every 3 seconds whether the car has done it. */
    private fun command(path: String, tick: (Int) -> Unit, headers: Map<String, String> = emptyMap(), body: () -> JSONObject = { JSONObject() }): Outcome {
        val (pass, id) = withSession { session ->
            val pass = pinPass(session)
            val r = raw(path, body().put("pin", store.get(PIN)), session + headers + ("pAuth" to pass))
            if (r.error() in WRONG_SHAPE) throw WrongShape("The car does not accept this request (code ${r.error()}).")
            pass to r.orThrow().header("transactionId")
        }
        if (id == null) return Outcome.NO_ANSWER
        val start = clock()
        var misses = 0
        while (clock() - start < 90_000 && misses < 3) {
            pause(3000)
            tick(((clock() - start) / 1000).toInt())
            // The command is already out, so trouble asking about it must not look like the command failed.
            val r = runCatching { withSession { raw("rmtsts", null, it + mapOf("pAuth" to pass, "transactionId" to id)).orThrow() } }.getOrNull()
            if (r == null) { misses++; continue }
            misses = 0
            when (r.json.at("result.transaction.apiResult")?.toString()) {
                "C" -> return Outcome.DONE
                "P", null -> continue
                else -> return Outcome.FAILED
            }
        }
        return Outcome.NO_ANSWER
    }

    private fun raw(path: String, body: JSONObject?, extra: Map<String, String> = emptyMap()): Reply {
        val r = transport.send("$SITE/tods/api/$path", "POST", headers() + extra, body?.toString().orEmpty())
        if (r.json.at("responseHeader.responseCode") == null)
            throw if (r.code == 403) KiaException("Kia Canada's website blocked the app (403).") else UnclearException("Kia Canada sent an answer the app can't read (${r.code}).")
        return r
    }

    private fun Reply.ok() = json.at("responseHeader.responseCode").toString() == "0"
    private fun Reply.error() = json.at("error.errorCode")?.toString().orEmpty()
    /** Whatever the reason, nothing may keep sending this login by itself. */
    private fun Reply.turnedDown() = failure().let { KiaException(it.message ?: "Kia did not accept the sign-in.", (it as? KiaException)?.signIn == true, refused = true) }
    private fun Reply.failure(): Exception {
        val code = error()
        val text = json.at("error.errorDesc")?.toString().orEmpty()
        return when {
            code in SESSION_ENDED -> SessionExpired()
            code in BAD_LOGIN -> KiaException("Kia did not accept the email or password (code $code).", signIn = true)
            code in LOCKED -> KiaException("Kia has locked this account (code $code). Unlock it in the Kia app or on kiaconnect.ca.", signIn = true)
            code == CAPTCHA -> KiaException("Kia's website asked for a captcha, which this app can't show (code $code).")
            else -> KiaException(text.ifEmpty { "Kia did not accept the request" } + if (code.isEmpty()) "" else " (code $code)")
        }
    }
    private fun Reply.orThrow() = if (ok()) this else throw failure()

    private fun deviceId() = store.get(DEVICE)
        ?: Base64.getEncoder().encodeToString(UUID.randomUUID().toString().replace("-", "").toByteArray()).also { store.set(DEVICE, it) }

    /** Kia Canada only accepts sign-ins shaped like its owner website, so these are the website's values. */
    private fun headers() = mapOf(
        "content-type" to "application/json;charset=UTF-8", "accept" to "application/json, text/plain, */*", "accept-language" to "en-CA,en-US;q=0.8,en;q=0.5,fr;q=0.3",
        "user-agent" to "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36",
        "from" to "CWP", "language" to "0", "offset" to "-5", "origin" to SITE, "referer" to "$SITE/login",
        "client_id" to "HATAHSPACA0232141ED9722C67715A0B", "client_secret" to "CLISCR01AHSPA", "deviceid" to deviceId(),
    )

    private companion object {
        const val SITE = "https://kiaconnect.ca"
        /** Kia Canada refuses its charge limit and location requests unless they come from this page. */
        val REMOTE_PAGE = mapOf("from" to "SPA", "referer" to "$SITE/remote/")
        const val DEVICE = "deviceCanada"
        const val MFA = "0107"
        const val PIN = "pin"
        const val FRESH = "fresh"
        val FRESH_PARTS = listOf("lastStatusDate", "evStatus", "battery", "doorLock", "doorOpen", "hoodOpen", "trunkOpen", "airCtrlOn", "tirePressureLamp", "engine", "ign3", "acc")
        const val PIN_LOCKED = "7316"
        val BAD_PIN = setOf("7312", "7314")
        val WRONG_SHAPE = setOf("6452", "15109")
        const val NEEDS_CODE = "7110"
        const val CAPTCHA = "7549"
        val BAD_LOGIN = setOf("7401", "7404", "7435", "7603")
        val LOCKED = setOf("7402", "7530", "7531", "7532")
        val SESSION_ENDED = setOf("7403", "7602", "7606")
    }
}

/** Nothing below these is looked at. */
private val PLACE = Regex("coord|position|address|location|place|gps|geo", RegexOption.IGNORE_CASE)
private val PRIVATE = Regex("lat|lon|coord|position|address|vin|id|name|phone|mail|token|date|time|odometer", RegexOption.IGNORE_CASE)

/** The names Kia uses, with only small numbers and yes or no as values. Leaves out anything that could say who, where or when. */
internal fun outline(v: Any?): String = when (v) {
    is JSONObject -> v.keys().asSequence().sorted().joinToString(",", "{", "}") { k -> k + ":" + v.opt(k).let { if (PLACE.containsMatchIn(k)) "hidden" else if (it is JSONObject || it is JSONArray || !PRIVATE.containsMatchIn(k)) outline(it) else "hidden" } }
    is JSONArray -> (0 until v.length()).joinToString(",", "[", "]") { outline(v.opt(it)) }
    is Boolean -> "$v"
    null, JSONObject.NULL -> "null"
    else -> v.toString().let { t -> if (t.toDoubleOrNull()?.let { it > -1000 && it < 1000 } == true && t.length <= 6) t else if (v is Number) "number" else "text" }
}

/**
 * Kia Canada's code for a temperature: how many half degrees it is above the lowest the car knows, in hexadecimal.
 * The lowest is 14°C for 2020 and later cars, and 16°C for older ones.
 */
fun canadaTempCode(celsius: Int, year: Int?): String = "%02XH".format((celsius - if (year != null && year < 2020) 16 else 14) * 2)

private val CANADA_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
/** Added by the app: when the battery part is from, if it is older than the rest. */
private const val OLD_BATTERY = "batteryFrom"
/** A few minutes don't count. */
private fun older(a: String, b: String): Boolean { val x = canadaTime(a) ?: return false; return x.plusSeconds(600) < (canadaTime(b) ?: return false) }
private fun canadaTime(v: Any?) = runCatching { LocalDateTime.parse(v.toString().take(14), CANADA_TIME).toInstant(ZoneOffset.UTC) }.getOrNull()

/** Turns Kia Canada's status into the same shape as the US one, with every distance in kilometers. */
fun parseCanada(v: JSONObject, service: JSONObject?, limits: JSONArray?): CarStatus {
    fun km(o: JSONObject?, value: String, unit: String): Int? {
        val n = o?.at(value).number() ?: return null
        return Math.round(when (o?.at(unit).whole()) { 1 -> n; 2, 3 -> n * 1.609344; else -> return null }).toInt()
    }
    fun limit(plug: Int) = limits?.let { t ->
        (0 until t.length()).mapNotNull { t.optJSONObject(it) }.lastOrNull { it.opt("plugType").whole() == plug }?.opt("level").whole()?.takeIf { it in 1..100 }
    }
    val opened = listOf("doorOpen.frontLeft" to "Front left door", "doorOpen.frontRight" to "Front right door", "doorOpen.backLeft" to "Rear left door",
        "doorOpen.backRight" to "Rear right door", "hoodOpen" to "Hood", "trunkOpen" to "Trunk")
    val distance = "evStatus.drvDistance.0.rangeByFuel.evModeRange"
    val kw = v.at("evStatus.batteryPower.batteryFstChrgPower").number()?.takeIf { it > 0 } ?: v.at("evStatus.batteryPower.batteryStndChrgPower").number()
    return CarStatus(
        soc = v.at("evStatus.batteryStatus").whole()?.takeIf { it in 0..100 },
        range = km(v, "$distance.value", "$distance.unit")?.takeIf { it > 0 }, // Kia Canada sometimes sends 0 for "not known"
        pluggedIn = (v.at("evStatus.batteryPlugin").number() ?: 0.0) > 0,
        charging = v.at("evStatus.batteryCharge").yes(),
        chargeKw = kw,
        limitAc = limit(1),
        limitDc = limit(0),
        battery12v = v.at("battery.batSoc").whole()?.takeIf { it in 0..100 },
        locked = v.at("doorLock")?.yes(),
        climateOn = v.at("airCtrlOn").yes(),
        open = opened.filter { v.at(it.first).yes() }.map { it.second },
        tiresLow = listOf("All", "FL", "FR", "RL", "RR").any { v.at("tirePressureLamp.tirePressureLamp$it").yes() },
        faultCodes = null,
        odometer = km(service, "currentOdometer", "currentOdometerUnit"),
        serviceIn = null,
        updated = canadaTime(v.at("lastStatusDate")),
        batteryAt = v.at(OLD_BATTERY)?.let(::canadaTime),
        km = true,
        inUse = v.switchedOn(),
        cable = v.at("evStatus.batteryPlugin").whole(),
        minutesLeft = v.at("evStatus.remainTime2.atc.value").whole(),
        preconditioning = v.preconditioning(),
    ).onlyLevel()
}
