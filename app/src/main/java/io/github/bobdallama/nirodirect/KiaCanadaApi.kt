package io.github.bobdallama.nirodirect

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.UUID

/**
 * Kia's Canadian owner service, which is separate from the US one. Read-only: this class has no way to send the car a command.
 *
 * The requests follow two MIT-licensed projects that work in Canada: hyundai_kia_connect_api (Fuat Akgun and others) and
 * egmp-bluelink-scriptable (Andy Fase).
 */
class KiaCanadaApi(private val store: Store, private val transport: Transport = HttpTransport) : KiaService {
    override val hasLogin get() = store.get(Keys.USER) != null && store.get(Keys.PASS) != null
    override val carName get() = store.get(Keys.NAME)?.takeIf { it.isNotEmpty() } ?: "My Niro"

    override fun forget() = store.clear()

    // ---------- Sign-in ----------

    override fun signIn(user: String, password: String): SignIn {
        store.set(Keys.USER, user); store.set(Keys.PASS, password)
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
            throw r.failure()
        }
        val m = raw("mfa/selverifmeth", JSONObject().put("mfaApiCode", MFA).put("userAccount", store.get(Keys.USER))).orThrow()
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
        val status = call("lstvhclsts").json.at("result.status") as? JSONObject ?: throw KiaException("Kia sent no vehicle data")
        // These two only add details, so the status still shows without them.
        val service = runCatching { call("nxtsvc").json.at("result.maintenanceInfo") as? JSONObject }.getOrNull()
        val limits = runCatching { call("evc/selsoc").json.at("result") as? JSONArray }.getOrNull()
        return parseCanada(status, service, limits)
    }

    private fun findCar() {
        val list = raw("vhcllst", null, mapOf("accessToken" to store.get(Keys.SESSION).orEmpty())).orThrow().json.at("result.vehicles") as? JSONArray ?: JSONArray()
        val cars = (0 until list.length()).mapNotNull { list.optJSONObject(it) }
        val car = cars.firstOrNull { it.optString("fuelKindCode") == "E" } ?: cars.firstOrNull() ?: throw KiaException("No vehicles found on this Kia account")
        store.set(Keys.CAR, car.optString("vehicleId"))
        store.set(Keys.NAME, car.optString("nickName").ifEmpty { car.optString("modelName") })
    }

    private class SessionExpired : KiaException("Kia ended the session. Try again.")

    /** Signs in again once if the session has ended. Kia Canada also ends it when the phone changes network. */
    private fun call(path: String, retry: Boolean = true): Reply {
        try {
            if (store.get(Keys.SESSION) == null) signInAgain()
            if (store.get(Keys.CAR) == null) findCar()
            return raw(path, null, mapOf("accessToken" to store.get(Keys.SESSION).orEmpty(), "vehicleId" to store.get(Keys.CAR).orEmpty())).orThrow()
        } catch (e: SessionExpired) {
            if (!retry) throw e
            store.set(Keys.SESSION, null)
            return call(path, retry = false)
        }
    }

    private fun raw(path: String, body: JSONObject?, extra: Map<String, String> = emptyMap()): Reply {
        val r = transport.send("$SITE/tods/api/$path", "POST", headers() + extra, body?.toString().orEmpty())
        if (r.json.at("responseHeader.responseCode") == null)
            throw KiaException(if (r.code == 403) "Kia Canada's website blocked the app (403)." else "Kia Canada sent an answer the app can't read (${r.code}).")
        return r
    }

    private fun Reply.ok() = json.at("responseHeader.responseCode").toString() == "0"
    private fun Reply.error() = json.at("error.errorCode")?.toString().orEmpty()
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
        const val DEVICE = "deviceCanada"
        const val MFA = "0107"
        const val NEEDS_CODE = "7110"
        const val CAPTCHA = "7549"
        val BAD_LOGIN = setOf("7401", "7404", "7435", "7603")
        val LOCKED = setOf("7402", "7530", "7531", "7532")
        val SESSION_ENDED = setOf("7403", "7602", "7606")
    }
}

private val CANADA_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")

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
        updated = runCatching { LocalDateTime.parse(v.at("lastStatusDate").toString().take(14), CANADA_TIME).toInstant(ZoneOffset.UTC) }.getOrNull(),
        km = true,
    )
}
