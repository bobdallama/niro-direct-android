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
    val status = """{"lastStatusDate":"20261222120000","doorLock":true,"airCtrlOn":false,"hoodOpen":false,"trunkOpen":true,"battery":{"batSoc":81},
      "doorOpen":{"frontLeft":0,"backRight":1},"tirePressureLamp":{"tirePressureLampAll":0},"evStatus":{"batteryStatus":73,"batteryCharge":true,"batteryPlugin":2,
      "batteryPower":{"batteryStndChrgPower":7.1},"drvDistance":[{"rangeByFuel":{"evModeRange":{"value":349,"unit":1}}}]}}"""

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
        if (path == "vhcllst") return ok("""{"vehicles":[{"vehicleId":"gas","fuelKindCode":"G","nickName":"Gas"},{"vehicleId":"ev","fuelKindCode":"E","nickName":"","modelName":"NIRO EV"}]}""")
        assertEquals("ev", headers["vehicleId"])
        return when (path) {
            "lstvhclsts" -> ok("""{"status":$status}""")
            "nxtsvc" -> if (detailsFail) no("9999") else ok("""{"maintenanceInfo":{"currentOdometer":32412.4,"currentOdometerUnit":1}}""")
            "evc/selsoc" -> if (detailsFail) no("9999") else ok("""[{"plugType":0,"level":90},{"plugType":1,"level":80}]""")
            else -> throw AssertionError("Unexpected request: $path")
        }
    }
}

class KiaCanadaApiTest {
    private val store = MemoryStore()
    private val kia = FakeCanada()
    private val api = KiaCanadaApi(store, kia)
    private fun signedIn() = assertEquals(SignIn.Done, api.signIn("me", "right"))
    private fun fails(run: () -> Unit) = assertThrows(KiaException::class.java) { run() }

    /** Nothing in this version may reach the car. */
    @After fun onlyEverReads() = assertEquals(emptyList<String>(),
        kia.log - setOf("v2/login", "mfa/selverifmeth", "mfa/sendotp", "mfa/validateotp", "mfa/genmfatkn", "vhcllst", "lstvhclsts", "nxtsvc", "evc/selsoc"))

    @Test fun signsInAndReadsTheElectricCar() {
        signedIn(); val c = api.status()
        assertEquals("NIRO EV", api.carName)
        assertEquals(listOf(73, 349, 80, 90, 81, 32412), listOf(c.soc, c.range, c.limitAc, c.limitDc, c.battery12v, c.odometer))
        assertTrue(c.km && c.pluggedIn && c.charging && c.locked == true && !c.climateOn && !c.tiresLow)
        assertEquals(7.1, c.chargeKw!!, 0.01)
        assertEquals(listOf("Rear right door", "Trunk"), c.open)
        assertEquals("2026-12-22T12:00:00Z", c.updated.toString())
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
}
