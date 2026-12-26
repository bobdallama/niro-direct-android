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
      "doorOpen":{"frontLeft":0,"backRight":1},"tirePressureLamp":{"tirePressureLampAll":0},"evStatus":{"batteryStatus":73,"batteryCharge":true,"batteryPlugin":2,"remainTime2":{"atc":{"value":95}},
      "batteryPower":{"batteryStndChrgPower":7.1},"drvDistance":[{"rangeByFuel":{"evModeRange":{"value":349,"unit":1}}}]}}"""

    private val none = """{"lastStatusDate":"20261222120000","doorLock":true,"evStatus":{"newName":{"soc":73}},"vin":"KNDSECRET","place":{"lat":45.123},"odometer":32412}"""
    /** For cars whose saved status has no battery. */
    var bare = false
    var status2: String? = null
    var second: String? = null
    var fresh: String? = null
    var fuel = "E"
    var gas = true
    var second2: String? = null
    var want = "ev"
    var place = """{"coord":{"lat":45.5,"lon":-73.5}}"""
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
        if (path == "vhcllst") return ok("""{"vehicles":[${if (gas) """{"vehicleId":"gas","fuelKindCode":"G","nickName":"Gas"},""" else ""}{"vehicleId":"ev","fuelKindCode":"$fuel","nickName":"","modelName":"NIRO EV","modelYear":"$year"}${second2?.let { ""","""+it } ?: ""}]}""")
        if (path != "vrfypin") assertEquals(want, headers["vehicleId"])
        return when (path) {
            "lstvhclsts" -> ok("""{"status":${if (bare) none else status2 ?: status}}""")
            "sltvhcl" -> { assertEquals(want, b.getString("vehicleId")); second?.let { ok("""{"status":$it}""") } ?: no("9999") }
            "nxtsvc" -> if (detailsFail) no("9999") else ok("""{"maintenanceInfo":{"currentOdometer":32412.4,"currentOdometerUnit":1}}""")
            "evc/selsoc" -> if (detailsFail) no("9999") else ok("""[{"plugType":0,"level":90},{"plugType":1,"level":80}]""")
            "rltmvhclsts" -> ok("""{"status":${fresh ?: status}}""")
            "fndmcr" -> { assertEquals("SPA", headers["from"]); assertEquals("p$token", headers["pAuth"]); assertEquals("1234", b.getString("pin")); ok(place) }
            "vrfypin" -> { assertEquals("1234", b.getString("pin")); pinError?.let { no(it) } ?: ok("""{"pAuth":"p$token"}""") }
            "rmtsts" -> {
                assertEquals("p1 for x1", headers["pAuth"] + " for " + headers["transactionId"])
                if (pollFails) no("9999") else ok("""{"transaction":{"apiResult":"${if (results.size > 1) results.removeAt(0) else results[0]}"}}""")
            }
            "drlck", "drulck", "evc/rcstrt", "evc/rcstp", "evc/rfon", "evc/rfoff", "evc/setsoc" -> {
                assertEquals(path, if (path == "evc/setsoc") "SPA" else "CWP", headers["from"])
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
        assertEquals(7.1, c.chargeKw!!, 0.01); assertEquals(95, c.minutesLeft); assertEquals(2, c.cable)
        assertEquals(listOf("Rear right door", "Trunk"), c.open)
        assertEquals("2026-12-22T12:00:00Z", c.updated.toString())
        assertEquals("reading the status must not reach the car", listOf("v2/login", "vhcllst", "lstvhclsts", "nxtsvc", "evc/selsoc"), kia.log)
    }

    @Test fun batteryFromTheSecondAddress() {
        kia.bare = true; kia.second = kia.status.replace("73", "64"); signedIn(); val c = api.status()
        assertEquals(64, c.soc); assertEquals(349, c.range); assertEquals(true, c.locked); assertNull(api.report)
        assertFalse("must not wake the car", "rltmvhclsts" in kia.log)
    }

    @Test fun batteryFromTheCarItself() {
        kia.bare = true; signedIn(); assertNull(api.status().soc)
        kia.fresh = kia.status.replace("73", "55"); api.wake(); assertEquals(55, api.status().soc); assertNull(api.report)
        val later = KiaCanadaApi(store, kia); assertEquals("after a restart, and for widgets", 55, later.status().soc)
        later.use(1); assertNull("not for another car", runCatching { later.status() }.getOrNull()); assertFalse(store.m.values.any { "KNDSECRET" in it })
        kia.fresh = kia.status.replace("20261222", "20261221").replace("73", "50"); api.wake(); val old = api.status(); assertEquals("the last known level", 50, old.soc)
        assertEquals("with its own time", java.time.Instant.parse("2026-12-21T12:00:00Z"), old.batteryAt); assertEquals(java.time.Instant.parse("2026-12-22T12:00:00Z"), old.updated); assertNull(old.timeLeft()); assertNull(api.report)
        assertFalse("not known to be charging now", old.charging); assertTrue(old.cableUnknown); assertNull(old.chargeKw); assertEquals("for the history", 2, old.stateThen)
    }

    @Test fun theCarItselfKnowsBetterThanKia() {
        kia.fresh = null; signedIn(); val on = kia.status.replace("\"airCtrlOn\":false", "\"airCtrlOn\":true").replace("\"doorLock\":true", "\"doorLock\":false"); kia.fresh = on.replace("20261222", "20261223")
        assertFalse(api.status().climateOn); api.wake(); val c = api.status(); assertTrue("not only the battery", c.climateOn); assertEquals(false, c.locked); assertNull(c.batteryAt); assertEquals(java.time.Instant.parse("2026-12-23T12:00:00Z"), c.updated)
        kia.fresh = on.replace("20261222", "20261221"); api.wake(); assertFalse("Kia has newer data", api.status().climateOn)
    }

    @Test fun preconditioning() {
        ready(); assertNull("not sent", api.status().preconditioning)
        for ((sent, is_) in listOf("true" to true, "false" to false, "1" to true, "0" to false, "{\"a\":1}" to null)) for (name in listOf("batteryPreconditiong", "batteryPrecondition", "batteryPreconditioning")) { kia.status2 = kia.status.replace("\"batteryPlugin\"", "\"$name\":$sent,\"batteryPlugin\""); assertEquals("$name $sent", is_, api.status().preconditioning) }
    }

    @Test fun carDataHasNothingPersonal() {
        ready(); val more = "\"vin\":\"KNDSECRET\",\"coord\":[45.12,-75.6],\"vehicleLocation\":{\"x\":45.1},\"owner\":{\"nickName\":\"Sam\"},\"battTemp\":21,"
        kia.status2 = kia.status.replaceFirst("{", "{" + more); kia.fresh = kia.status2!!.replace("21", "23"); api.status(); assertTrue("from the car: nothing yet" in api.details!!.lowercase()); api.wake(); api.status(); val d = api.details!!
        for (no in listOf("KNDSECRET", "45.1", "75.6", "Sam", "20261222")) assertFalse(no, no in d); assertTrue(d, "battTemp:21" in d && "battTemp:23" in d && "batteryStatus:73" in d)
        assertFalse("only shown, never kept", "battTemp" in store.get("fresh0")!!)
    }

    @Test fun keepsWhatKiaDoesHave() {
        ready(); kia.fresh = kia.status.replace("20261222", "20261223").replace("\"batteryStatus\"", "\"x\""); api.wake(); val c = api.status(); assertEquals(73, c.soc); assertEquals(java.time.Instant.parse("2026-12-22T12:00:00Z"), c.batteryAt)
        kia.fresh = """{"lastStatusDate":"20261223120000","evStatus":{"batteryStatus":55}}"""; api.wake(); val d = api.status(); assertEquals("only the battery, so nothing else gets a new time", java.time.Instant.parse("2026-12-22T12:00:00Z"), d.updated)
    }

    @Test fun aCommandIsNotUndoneByAnOlderAnswer() {
        ready(); kia.fresh = kia.status.replace("20261222", "20261223").replace("\"doorLock\":true", "\"doorLock\":false").replace("\"airCtrlOn\":false", "\"airCtrlOn\":true"); api.wake(); assertEquals(false, api.status().locked)
        assertEquals(Outcome.DONE, api.lock()); assertEquals(true, api.status().locked); assertEquals(Outcome.DONE, api.stopClimate()); assertFalse(api.status().climateOn)
        assertEquals(Outcome.DONE, api.startClimate(21, 10)); assertTrue(api.status().climateOn); assertEquals(Outcome.DONE, api.startCharge()); assertTrue(api.status().charging); assertEquals(Outcome.DONE, api.stopCharge()); assertFalse(api.status().charging)
    }

    @Test fun reportSaysNothingPersonal() {
        kia.bare = true; signedIn(); val c = api.status(); assertNull(c.soc); assertNull(c.range)
        val r = api.report!!; assertTrue(r, "newName:{soc:73}" in r); assertTrue("second: nothing" in r)
        for (secret in listOf("KNDSECRET", "45.1", "32412", "2026")) assertFalse(secret, secret in r)
        kia.bare = false; api.status(); assertNull(api.report)
    }

    @Test fun secondCarHasItsOwnYearAndCommands() {
        kia.second2 = """{"vehicleId":"old","fuelKindCode":"E","nickName":"Old","modelName":"NIRO EV","modelYear":"2019"}"""; ready(); api.status()
        assertEquals(listOf("NIRO EV", "Old"), api.cars.map { it.name })
        api.use(1); kia.want = "old"; api.startClimate(22, 10)
        assertEquals("0CH", kia.sent.single().second.getJSONObject("hvacInfo").getJSONObject("airTemp").getString("value"))
        kia.second2 = null; kia.token++; kia.sent.clear(); assertThrows(CarGoneException::class.java) { api.unlock() }; assertTrue(kia.sent.isEmpty())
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
            "evc/rcstp" to { api.stopCharge() }, "evc/rfoff" to { api.stopClimate() }, "evc/rfon" to { api.startClimate(22, 10) }, "evc/setsoc" to { api.setLimits(80, 90) })) {
            kia.sent.clear(); kia.results = mutableListOf("P", "C")
            assertEquals(Outcome.DONE, run()); assertEquals(listOf(path), kia.sent.map { it.first })
        }
    }

    @Test fun climateOnlyStartsOnAnElectricCar() {
        ready(); store.set(Keys.CARS, null); assertEquals(Outcome.DONE, api.startClimate(22, 10)) // signed in before this check
        kia.sent.clear(); kia.gas = false
        for (f in listOf("P", "H", "G")) {
            kia.fuel = f; store.set(Keys.CARS, null)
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

    @Test fun seatsWheelAndDefrost() {
        ready()
        fun sent(e: Extras) = kia.sent.run { clear(); api.startClimate(22, 10, e); single().second.getJSONObject("hvacInfo") }
        assertEquals(listOf(0, 1, 2, 3), listOf(Extras(), Extras(rear = true, wheel = true), Extras(rear = true), Extras(wheel = true)).map { sent(it).getInt("heating1") })
        assertFalse(sent(Extras()).has("seatHeaterVentCMD")); assertTrue(sent(Extras(defrost = true)).getBoolean("defrost"))
        val s = sent(Extras(driver = Seat.HEAT, passenger = Seat.COOL)).getJSONObject("seatHeaterVentCMD")
        assertEquals(listOf(8, 5, 0, 0), listOf("drvSeatOptCmd", "astSeatOptCmd", "rlSeatOptCmd", "rrSeatOptCmd").map { s.getInt(it) })
    }

    @Test fun chargeLimitsAndPosition() {
        ready(); api.setLimits(ac = 80, dc = 90)
        val t = kia.sent.single().second.getJSONArray("tsoc")
        assertEquals(listOf(0 to 90, 1 to 80), (0..1).map { t.getJSONObject(it).getInt("plugType") to t.getJSONObject(it).getInt("level") })
        assertEquals(Spot(45.5, -73.5), api.spot()); kia.place = "{}"; assertNull(api.spot())
    }

    @Test fun temperatureCodes() {
        assertEquals(listOf("06H", "10H", "1AH"), listOf(17, 22, 27).map { canadaTempCode(it, 2022) })
        assertEquals(listOf("02H", "0CH", "16H"), listOf(17, 22, 27).map { canadaTempCode(it, 2019) })
        kia.year = "2019"; ready(); api.startClimate(22, 10)
        assertEquals("0CH", kia.sent.single().second.getJSONObject("hvacInfo").getJSONObject("airTemp").getString("value"))
    }

    @Test fun updatingFromVersion02FindsTheModelYear() {
        kia.year = "2019"; ready(); api.status(); store.set(Keys.CARS, null)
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
