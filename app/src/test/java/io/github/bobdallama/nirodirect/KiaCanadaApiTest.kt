package io.github.bobdallama.nirodirect

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** A pretend Kia Canada, built from how two working projects talk to the real one. */
private class FakeCanada : Transport {
    val log = mutableListOf<String>()
    var needCode = false
    var loginError: String? = null
    var token = 0
    var endWith = "7606"
    var keepEnding = false
    var detailsFail = false
    var blocked = false
    var year = "2022"
    var pinError: String? = null
    var results = mutableListOf("P", "C")
    var pollFails = false
    var refuseShape = false
    val sent = mutableListOf<Pair<String, JSONObject>>()
    val status = """{"lastStatusDate":"20261222120000","doorLock":true,"airCtrlOn":false,"hoodOpen":false,"trunkOpen":true,"battery":{"batSoc":81},
      "doorOpen":{"frontLeft":0,"backRight":1},"tirePressureLamp":{"tirePressureLampAll":0},"evStatus":{"batteryStatus":73,"batteryCharge":true,"batteryPlugin":2,
      "batteryPower":{"batteryStndChrgPower":7.1},"drvDistance":[{"rangeByFuel":{"evModeRange":{"value":349,"unit":1}}}]}}"""

    var fuel = "E"
    var gas = true
    private fun ok(result: String) = Reply(200, JSONObject("""{"responseHeader":{"responseCode":0},"result":$result}"""), emptyMap())
    private fun no(code: String, text: String = "No") = Reply(200, JSONObject("""{"responseHeader":{"responseCode":1},"error":{"errorCode":"$code","errorDesc":"$text"}}"""), emptyMap())

    override fun send(url: String, method: String, headers: Map<String, String>, body: String?): Reply {
        assertTrue(url, url.startsWith("https://kiaconnect.ca/"))
        if (url.endsWith("/login") && method == "GET") return Reply(200, JSONObject(), emptyMap())
        val path = url.removePrefix("https://kiaconnect.ca/tods/api/"); log += path
        assertEquals("POST", method); assertTrue(headers["deviceid"]!!.isNotEmpty())
        if (blocked) return Reply(403, JSONObject(), emptyMap())
        val b = if (body.isNullOrEmpty()) JSONObject() else JSONObject(body)
        fun grant(): Reply { token++; return ok("""{"token":{"accessToken":"t$token","refreshToken":"r","expireIn":"3600"}}""") }
        when (path) {
            "v2/login" -> return loginError?.let { no(it) } ?: if (needCode) no("7110") else grant()
            "mfa/selverifmeth" -> return ok("""{"userInfoUuid":"u1","emailList":["a***"],"userPhone":"***12"}""")
            "mfa/sendotp" -> { assertEquals("E", b.getString("otpMethod")); assertEquals("u1", b.getString("userInfoUuid")); return ok("""{"otpKey":"k1"}""") }
            "mfa/validateotp" -> { assertEquals("k1", b.getString("otpKey")); return if (b.getString("otpNo") == "123456") ok("""{"verifiedOtp":true,"otpValidationKey":"v1"}""") else no("7000", "Bad code") }
            "mfa/genmfatkn" -> { assertEquals("v1", b.getString("otpValidationKey")); needCode = false; return grant() }
        }
        if (headers["accessToken"] != "t$token" || keepEnding) return no(endWith)
        if (path == "vhcllst") return ok("""{"vehicles":[${if (gas) """{"vehicleId":"gas","fuelKindCode":"G","nickName":"Gas"},""" else ""}{"vehicleId":"ev","fuelKindCode":"$fuel","nickName":"","modelName":"NIRO EV","modelYear":"$year"}]}""")
        if (path != "vrfypin") assertEquals("ev", headers["vehicleId"])
        return when (path) {
            "lstvhclsts" -> ok("""{"status":$status}""")
            "nxtsvc" -> if (detailsFail) no("9999") else ok("""{"maintenanceInfo":{"currentOdometer":32412.4,"currentOdometerUnit":1}}""")
            "evc/selsoc" -> if (detailsFail) no("9999") else ok("""[{"plugType":0,"level":90},{"plugType":1,"level":80}]""")
            "rltmvhclsts" -> ok("""{"status":$status}""")
            "vrfypin" -> { assertEquals("1234", b.getString("pin")); pinError?.let { no(it) } ?: ok("""{"pAuth":"p$token"}""") }
            "rmtsts" -> {
                assertEquals("p1 for x1", headers["pAuth"] + " for " + headers["transactionId"])
                if (pollFails) no("9999") else ok("""{"transaction":{"apiResult":"${if (results.size > 1) results.removeAt(0) else results[0]}"}}""")
            }
            "drlck", "drulck", "evc/rcstrt", "evc/rcstp", "evc/rfon", "evc/rfoff" -> {
                assertEquals("p$token", headers["pAuth"]); assertEquals("1234", b.getString("pin"))
                if (refuseShape && b.has("hvacInfo")) return no("6452")
                sent += path to b
                Reply(200, JSONObject("""{"responseHeader":{"responseCode":0}}"""), mapOf("TransactionId" to "x1"))
            }
            else -> throw AssertionError("Unexpected request: $path")
        }
    }
}

class KiaCanadaApiTest {
    private val store = MemoryStore()
    private val kia = FakeCanada()
    private var now = 0L
    private val api = KiaCanadaApi(store, kia, pause = { now += it }, clock = { now })
    private fun ready() { signedIn(); api.savePin("1234") }
    private fun signedIn() = assertEquals(SignIn.Done, api.signIn("me", "right"))
    private fun fails(run: () -> Unit) = assertThrows(KiaException::class.java) { run() }

    @Test fun signsInAndReadsTheElectricCar() {
        signedIn(); val c = api.status()
        assertEquals("NIRO EV", api.carName)
        assertEquals(listOf(73, 349, 80, 90, 81, 32412), listOf(c.soc, c.range, c.limitAc, c.limitDc, c.battery12v, c.odometer))
        assertTrue(c.km && c.pluggedIn && c.charging && c.locked == true && !c.climateOn && !c.tiresLow)
        assertEquals(7.1, c.chargeKw!!, 0.01)
        assertEquals(listOf("Rear right door", "Trunk"), c.open)
        assertEquals("2026-12-22T12:00:00Z", c.updated.toString())
        assertEquals("reading the status must not reach the car", listOf("v2/login", "vhcllst", "lstvhclsts", "nxtsvc", "evc/selsoc"), kia.log)
    }

    @Test fun oneTimeCodeByEmail() {
        kia.needCode = true
        val need = api.signIn("me", "right") as SignIn.NeedsCode
        assertEquals("a***", need.email); assertEquals("", need.phone)
        val sent = api.sendCode(need, byText = false)
        assertTrue(fails { api.verifyCode(sent, "0") }.message!!.contains("Bad code"))
        api.verifyCode(sent, "123456"); assertEquals(73, api.status().soc)
    }

    @Test fun newSignInAfterChangingNetwork() {
        for (code in listOf("7403", "7602", "7606")) {
            signedIn(); api.status(); kia.endWith = code; kia.token++; kia.log.clear()
            assertEquals(73, api.status().soc)
            assertEquals(listOf("lstvhclsts", "v2/login", "vhcllst", "lstvhclsts", "nxtsvc", "evc/selsoc"), kia.log)
        }
    }

    @Test fun neverLoopsWhenTheSessionKeepsEnding() { signedIn(); kia.keepEnding = true; fails { api.status() }; assertTrue(kia.log.size < 8) }

    @Test fun badLoginIsTriedOnlyOnce() {
        signedIn(); api.status(); kia.token++; kia.loginError = "7404"; kia.log.clear()
        assertTrue(fails { api.status() }.signIn); assertTrue(fails { api.status() }.signIn)
        assertEquals("a second refresh must not count as another wrong password", 1, kia.log.count { it == "v2/login" })
    }

    @Test fun blocksAndCaptchasAreExplained() {
        kia.loginError = "7549"; assertTrue(fails { api.signIn("me", "right") }.message!!.contains("captcha"))
        kia.loginError = "7402"; assertTrue(fails { api.signIn("me", "right") }.message!!.contains("locked"))
        kia.blocked = true; assertTrue(fails { api.signIn("me", "right") }.message!!.contains("403")); assertFalse(api.hasLogin)
    }

    @Test fun missingDetailsDoNotHideTheStatus() {
        signedIn(); kia.detailsFail = true
        val c = api.status(); assertEquals(73, c.soc); assertNull(c.odometer); assertNull(c.limitAc)
    }

    @Test fun oddValuesAreUnknown() {
        val c = parseCanada(JSONObject("""{"battery":{"batSoc":255},"evStatus":{"drvDistance":[{"rangeByFuel":{"evModeRange":{"value":0,"unit":1}}}]}}"""), null, JSONArray("""[{"plugType":1,"level":255}]"""))
        assertNull(c.soc); assertNull(c.range); assertNull(c.battery12v); assertNull(c.locked); assertNull(c.limitAc); assertNull(c.updated)
        assertEquals(161, parseCanada(JSONObject("""{"evStatus":{"drvDistance":[{"rangeByFuel":{"evModeRange":{"value":100,"unit":3}}}]}}"""), null, null).range)
    }

    @Test fun eachCommandGoesToItsOwnAddressOnce() {
        ready()
        for ((path, run) in listOf<Pair<String, () -> Outcome>>("drlck" to { api.lock() }, "drulck" to { api.unlock() }, "evc/rcstrt" to { api.startCharge() },
            "evc/rcstp" to { api.stopCharge() }, "evc/rfoff" to { api.stopClimate() }, "evc/rfon" to { api.startClimate(22, 10) })) {
            kia.sent.clear(); kia.results = mutableListOf("P", "C")
            assertEquals(Outcome.DONE, run()); assertEquals(listOf(path), kia.sent.map { it.first })
        }
    }

    @Test fun climateOnlyStartsOnAnElectricCar() {
        ready(); store.set(Keys.ELECTRIC, null); assertEquals(Outcome.DONE, api.startClimate(22, 10)) // signed in before this check
        kia.sent.clear(); kia.gas = false
        for (f in listOf("P", "H", "G")) {
            kia.fuel = f; store.set(Keys.ELECTRIC, null)
            assertThrows(NotElectricException::class.java) { api.startClimate(22, 10) }
        }
        assertTrue(kia.sent.isEmpty())
        kia.fuel = ""; assertEquals(Outcome.DONE, api.startClimate(22, 10)) // no fuel type, but the model is NIRO EV
    }

    @Test fun climateRequest() {
        ready(); api.startClimate(22, 10)
        val h = kia.sent.single().second.getJSONObject("hvacInfo")
        assertEquals("10H", h.getJSONObject("airTemp").getString("value")); assertEquals(0, h.getJSONObject("airTemp").getInt("unit"))
        assertEquals(10, h.getInt("igniOnDuration")); assertEquals(1, h.getInt("airCtrl")); assertFalse(h.getBoolean("defrost"))
        assertThrows(IllegalArgumentException::class.java) { api.startClimate(72, 10) }
        kia.sent.clear(); kia.refuseShape = true; assertEquals(Outcome.DONE, api.startClimate(22, 10))
        assertTrue(kia.sent.single().second.has("remoteControl"))
    }

    @Test fun temperatureCodes() {
        assertEquals(listOf("06H", "10H", "1AH"), listOf(17, 22, 27).map { canadaTempCode(it, 2022) })
        assertEquals(listOf("02H", "0CH", "16H"), listOf(17, 22, 27).map { canadaTempCode(it, 2019) })
        kia.year = "2019"; ready(); api.startClimate(22, 10)
        assertEquals("0CH", kia.sent.single().second.getJSONObject("hvacInfo").getJSONObject("airTemp").getString("value"))
    }

    @Test fun updatingFromVersion02FindsTheModelYear() {
        kia.year = "2019"; ready(); api.status(); store.set("year", null)
        api.startClimate(22, 10)
        assertEquals("0CH", kia.sent.single().second.getJSONObject("hvacInfo").getJSONObject("airTemp").getString("value"))
    }

    @Test fun nothingIsSentWithoutAGoodPin() {
        signedIn(); assertTrue(api.needsPin)
        assertThrows(WrongPinException::class.java) { api.unlock() }
        api.savePin("1234"); assertFalse(api.needsPin); kia.pinError = "7312"
        assertThrows(WrongPinException::class.java) { api.unlock() }
        assertTrue("a refused PIN is not kept", api.needsPin)
        kia.log.clear(); assertThrows(WrongPinException::class.java) { api.unlock() }
        assertFalse("and is never tried again", "vrfypin" in kia.log)
        api.savePin("1234"); kia.pinError = "7316"; assertTrue(fails { api.unlock() }.message!!.contains("locked")); assertTrue(api.needsPin)
        assertTrue(kia.sent.isEmpty())
    }

    @Test fun commandAfterChangingNetworkIsSentOnce() {
        ready(); kia.token = 0; store.set("session", "old"); store.set("car", "ev")
        assertEquals(Outcome.DONE, api.lock()); assertEquals(1, kia.sent.size)
    }

    @Test fun failedAndUnansweredCommands() {
        ready(); kia.results = mutableListOf("P", "F"); assertEquals(Outcome.FAILED, api.lock())
        kia.results = mutableListOf("P"); now = 0; assertEquals(Outcome.NO_ANSWER, api.lock()); assertTrue(now in 90_000..96_000)
        kia.pollFails = true; kia.sent.clear(); assertEquals("trouble asking is not a failure", Outcome.NO_ANSWER, api.lock()); assertEquals(1, kia.sent.size)
    }

    @Test fun refreshFromTheCarNeedsNoPin() { signedIn(); assertEquals(Outcome.DONE, api.wake()); assertFalse("vrfypin" in kia.log) }

    @Test fun signOutForgetsThePin() { ready(); api.status(); api.forget(); assertTrue(store.m.isEmpty()) }
}
