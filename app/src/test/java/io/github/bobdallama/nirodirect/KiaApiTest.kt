package io.github.bobdallama.nirodirect

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

internal class MemoryStore : Store {
    val m = mutableMapOf<String, String>()
    override fun get(key: String) = m[key]
    override fun set(key: String, value: String?) { if (value == null) m.remove(key) else m[key] = value }
    override fun clear() = m.clear()
}

/** A pretend Kia. Each session has its own vehicle key, as with the real one. */
private class FakeKia : Transport {
    val log = mutableListOf<String>()
    val bodies = mutableListOf<Pair<String, JSONObject?>>()
    val reached = mutableListOf<Pair<String, String>>()
    var needCode = false
    var password = "right"
    var session = 0
    var expireNext = 0
    var actionStates = mutableListOf(1, 0)
    var status = """{"vehicleConfig":{"vehicleDetail":{"vehicle":{"mileage":"20140.4"}},"maintenance":{"nextServiceMile":-120}},
      "lastVehicleInfo":{"location":{"coord":{"lat":40.5,"lon":-75.25}},"activeDTC":{"dtcActiveCount":"0"},"vehicleStatusRpt":{"vehicleStatus":{"doorLock":true,"syncDate":{"utc":"20261222120000"},
      "climate":{"airCtrl":false},"batteryStatus":{"stateOfCharge":81},"doorStatus":{"frontLeft":0,"trunk":1},"tirePressure":{"all":0},
      "evStatus":{"batteryStatus":73,"batteryCharge":false,"batteryPlugin":2,"drvDistance":[{"rangeByFuel":{"evModeRange":{"value":217}}}]}}}}}"""
    private val ok = """"status":{"statusCode":0}"""
    /** One car, to test other kinds. */
    var only: String? = null
    /** Two Niros and a gas car. The keys change with each session and the order can change too. */
    var two: List<String>? = null
    private val cars get() = two?.let { l -> l.joinToString(",", "[", "]") { """{"vehicleKey":"$it$session","vehicleIdentifier":"id-$it","fuelType":${if (it == "gas") 1 else 4},"modelName":"${if (it == "gas") "SORENTO" else if (it == "ev6") "EV6" else "NIRO EV"}","nickName":"$it","modelYear":"2023"}""" } } ?: only?.let { """[{"vehicleKey":"v$session",$it}]""" }

    override fun send(url: String, method: String, headers: Map<String, String>, body: String?): Reply {
        val path = url.removePrefix("https://api.owners.kia.com/apigw/v1/")
        val b = body?.let { JSONObject(it) }
        log += path; bodies += path to b
        fun r(json: String, vararg h: Pair<String, String>) = Reply(200, JSONObject(json), mapOf(*h))
        when (path) {
            "prof/authUser" -> {
                if (b!!.getJSONObject("userCredential").getString("password") != password) return r("""{"status":{"statusCode":1,"errorType":1,"errorCode":1001,"errorMessage":"Wrong password"}}""")
                if (needCode && headers["rmtoken"].isNullOrEmpty()) return r("""{$ok,"payload":{"otpKey":"K","phone":"***12","email":"a***"}}""", "XID" to "x1")
                session++; return r("{$ok}", "Sid" to "s$session")
            }
            "cmm/sendOTP" -> return r("{$ok}")
            "cmm/verifyOTP" -> return if (b!!.getString("otp") == "123456") r("{$ok}", "sid" to "tmp", "rmtoken" to "rm") else r("""{"status":{"statusCode":1,"errorType":1,"errorCode":9,"errorMessage":"Bad code"}}""")
        }
        if (headers["sid"] != "s$session" || expireNext > 0) { if (expireNext > 0) expireNext--; return r("""{"status":{"statusCode":1,"errorType":1,"errorCode":1003,"errorMessage":"Session Key is either invalid or expired"}}""") }
        if (path == "ownr/gvl") return r("""{$ok,"payload":{"vehicleSummary":${cars ?: """[{"vehicleKey":"gas","fuelType":1,"modelName":"Gas"},{"vehicleKey":"v$session","fuelType":4,"modelName":"NIRO EV","nickName":""}]"""}}}""")
        val key = headers["vinkey"]!!
        if (two != null) { if (!key.endsWith("$session") || key.removeSuffix("$session") !in two!!) return r("""{"status":{"statusCode":1,"errorType":1,"errorCode":7,"errorMessage":"Invalid vehicle for current session"}}"""); reached += path to key.removeSuffix("$session") }
        else if (key != "v$session") return r("""{"status":{"statusCode":1,"errorType":1,"errorCode":7,"errorMessage":"Invalid vehicle for current session"}}""")
        return when (path) {
            "cmm/gvi" -> { assertEquals(key, b!!.getJSONArray("vinKey").getString(0)); r("""{$ok,"payload":{"vehicleInfoList":[$status]}}""") }
            "evc/gts" -> r("""{$ok,"payload":{"targetSOClist":[{"plugType":0,"targetSOClevel":90},{"plugType":1,"targetSOClevel":80}]}}""")
            "cmm/gts" -> r("""{$ok,"payload":{"remoteStatus":${if (actionStates.size > 1) actionStates.removeAt(0) else actionStates[0]},"calSyncStatus":0}}""")
            else -> r("{$ok}", "xid" to "cmd")
        }
    }
}

/** Same content in any order. Keeps text and numbers apart, because Kia may care. */
private fun plain(v: Any?): Any? = if (v is JSONObject) v.keys().asSequence().associateWith { plain(v.get(it)) } else v

class KiaApiTest {
    private val store = MemoryStore()
    private val kia = FakeKia()
    private var now = 0L
    private val api = KiaApi(store, kia, pause = { now += it }, clock = { now })
    private fun signedIn() = api.signIn("me", "right").also { assertEquals(SignIn.Done, it) }

    @Test fun signsInAndReadsTheElectricCar() {
        signedIn()
        val c = api.status()
        assertEquals("NIRO EV", api.carName)
        assertEquals(listOf(73, 217, 80, 90, 81, 20140, -120), listOf(c.soc, c.range, c.limitAc, c.limitDc, c.battery12v, c.odometer, c.serviceIn))
        assertTrue(c.pluggedIn && !c.charging && c.locked == true && !c.climateOn && !c.tiresLow)
        assertEquals(listOf("Trunk"), c.open)
        assertEquals("2026-12-22T12:00:00Z", c.updated.toString())
    }

    @Test fun wrongPasswordIsNotKept() {
        val e = assertThrows(KiaException::class.java) { api.signIn("me", "nope") }
        assertEquals("Wrong password", e.message); assertFalse(api.hasLogin)
    }

    @Test fun seatsOnTheOtherCars() {
        kia.only = """"vehicleIdentifier":"9","fuelType":4,"modelName":"EV9","modelYear":"2024","trimName":"Light""""; signedIn(); api.startClimate(72, 10, Extras(driver = Seat.HEAT))
        val seats = kia.bodies.last { it.first == "rems/start" }.second!!.at("remoteClimate.heatVentSeat") as JSONObject
        assertEquals("""{"heatVentType":1,"heatVentLevel":4,"heatVentStep":1}""", seats.getJSONObject("driverSeat").toString().let { JSONObject(it) }.let { """{"heatVentType":${it["heatVentType"]},"heatVentLevel":${it["heatVentLevel"]},"heatVentStep":${it["heatVentStep"]}}""" })
        for (s in listOf("passengerSeat", "rearLeftSeat", "rearRightSeat")) { val o = seats.getJSONObject(s); assertEquals(s, listOf(0, 1, 0), listOf(o["heatVentType"], o["heatVentLevel"], o["heatVentStep"])) }
        assertEquals(Model.EV9 to "Light", api.cars.single().let { it.model to it.trim })
    }

    @Test fun trimFromTheStatus() { val g = Garage(store); g.update(listOf(Listed("1", "k", "Six", "EV6", "2023", true))); g.rename(0, "Mine"); g.learnTrim(0, "Light"); assertEquals("Light", g.cars().single().trim); g.rename(0, ""); assertEquals("Kia's name stays", "Six", g.name(0)); g.update(listOf(Listed("1", "k2", "Six", "EV6", "2023", true))); assertEquals("kept when the list has none", "Light", g.cars().single().trim) }

    @Test fun refusedLoginIsMarked() {
        api.signIn("me", "right"); kia.password = "changed"; kia.expireNext = 1; val e = assertThrows(KiaException::class.java) { api.status() }
        assertTrue("so that nothing keeps sending it", e.refused); assertFalse(KiaException("Kia returned 503").refused)
    }

    @Test fun oneTimeCode() {
        kia.needCode = true
        val need = api.signIn("me", "right") as SignIn.NeedsCode
        assertEquals("***12", need.phone); assertEquals("x1", need.xid)
        assertEquals(need, api.sendCode(need, byText = true))
        assertThrows(KiaException::class.java) { api.verifyCode(need, "0") }
        api.verifyCode(need, "123456")
        assertEquals(73, api.status().soc)
        kia.session++ // a later session loss uses the remembered token, with no new code
        assertEquals(73, api.status().soc)
    }

    @Test fun lostSessionWithoutTokenAsksForSignIn() {
        signedIn(); api.status(); kia.needCode = true; kia.session++
        assertTrue(assertThrows(KiaException::class.java) { api.status() }.signIn)
    }

    @Test fun expiredSessionGetsANewVehicleKey() {
        signedIn(); api.status(); kia.session++; kia.log.clear()
        assertEquals(73, api.status().soc)
        assertEquals(listOf("cmm/gvi", "prof/authUser", "ownr/gvl", "cmm/gvi", "evc/gts"), kia.log)
    }

    @Test fun sessionThatExpiresBeforeTheCarIsFoundRecovers() { signedIn(); kia.expireNext = 1; assertEquals(73, api.status().soc) }

    @Test fun neverLoopsWhenTheSessionKeepsFailing() {
        signedIn(); kia.expireNext = 99
        assertThrows(KiaException::class.java) { api.status() }; assertTrue(kia.log.size < 8)
    }

    @Test fun commandWaitsForTheCar() {
        signedIn(); val ticks = mutableListOf<Int>()
        assertEquals(Outcome.DONE, api.lock { ticks += it }); assertEquals(listOf(3, 6), ticks)
        assertEquals(1, kia.log.count { it == "rems/door/lock" })
        kia.actionStates = mutableListOf(1, 3); assertEquals(Outcome.FAILED, api.unlock())
        kia.actionStates = mutableListOf(1); now = 0; assertEquals(Outcome.NO_ANSWER, api.stopClimate()); assertTrue(now in 90_000..96_000)
    }

    @Test fun climateOnlyStartsOnAnElectricCar() {
        for ((car, allowed) in listOf(""""fuelType":4,"modelName":"NIRO EV"""" to true, """"modelName":"NIRO EV"""" to true, """"fuelType":null,"modelName":"NIRO EV"""" to true,
            """"fuelType":3,"modelName":"NIRO HYBRID"""" to false, """"fuelType":2,"modelName":"NIRO EV"""" to false, """"modelName":"NIRO"""" to false, """"modelName":"SEVERAL"""" to false)) {
            kia.only = car; signedIn(); kia.log.clear()
            if (allowed) assertEquals(car, Outcome.DONE, api.startClimate(72, 10)) else assertThrows(car, NotElectricException::class.java) { api.startClimate(72, 10) }
            assertEquals(car, allowed, "rems/start" in kia.log)
            assertEquals(car, Outcome.DONE, api.stopClimate()); assertEquals(Outcome.DONE, api.lock())
        }
    }

    @Test fun carIsLookedUpForSomeoneSignedInBeforeThisCheck() {
        signedIn(); store.set(Keys.CARS, null); kia.expireNext = 1; kia.log.clear()
        assertEquals(Outcome.DONE, api.startClimate(72, 10)); assertEquals(1, kia.log.count { it == "rems/start" })
        kia.only = """"fuelType":3"""; store.set(Keys.CARS, null); kia.log.clear()
        assertThrows(NotElectricException::class.java) { api.startClimate(72, 10) }; assertFalse("rems/start" in kia.log)
    }

    @Test fun climateRequestMatchesTheIphoneVersion() {
        signedIn(); api.startClimate(72, 10)
        val sent = kia.bodies.last { it.first == "rems/start" }.second!!
        val iphone = """{"remoteClimate":{"airTemp":{"unit":1,"value":"72"},"airCtrl":true,"defrost":false,"heatingAccessory":{"rearWindow":0,"sideMirror":0,"steeringWheel":0,"steeringWheelStep":0},"ignitionOnDuration":{"unit":4,"value":10}}}"""
        assertEquals(plain(JSONObject(iphone)), plain(sent))
        assertThrows(IllegalArgumentException::class.java) { api.startClimate(100, 10) }
    }

    @Test fun seatsWheelAndDefrostMatchTheIphoneVersion() {
        signedIn(); api.startClimate(72, 10, Extras(defrost = true, rear = true, wheel = true, driver = Seat.HEAT))
        fun sent() = kia.bodies.last { it.first == "rems/start" }.second!!.getJSONObject("remoteClimate")
        val iphone = """{"airTemp":{"unit":1,"value":"72"},"airCtrl":true,"defrost":true,"heatingAccessory":{"rearWindow":1,"sideMirror":1,"steeringWheel":1,"steeringWheelStep":1},"ignitionOnDuration":{"unit":4,"value":10},
          "heatVentSeat":{"driverSeat":{"heatVentType":1,"heatVentLevel":4,"heatVentStep":1},"passengerSeat":{"heatVentType":0,"heatVentLevel":1,"heatVentStep":1}}}"""
        assertEquals(plain(JSONObject(iphone)), plain(sent()))
        api.startClimate(68, 10, Extras(passenger = Seat.COOL)); assertEquals(2, sent().at("heatVentSeat.passengerSeat.heatVentType")); assertEquals(0, sent().at("heatVentSeat.driverSeat.heatVentType"))
    }

    @Test fun chargeLimitsMatchTheIphoneVersion() {
        signedIn(); assertEquals(Outcome.DONE, api.setLimits(ac = 80, dc = 90))
        assertEquals("""[{"plugType":0,"targetSOClevel":90},{"plugType":1,"targetSOClevel":80}]""", JSONArray(kia.bodies.last { it.first == "evc/sts" }.second!!.getJSONArray("targetSOClist").toString()).let { a -> (0 until a.length()).joinToString(",", "[", "]") { i -> a.getJSONObject(i).let { "{\"plugType\":${it.get("plugType")},\"targetSOClevel\":${it.get("targetSOClevel")}}" } } })
        for (bad in listOf(0, 45, 85, 110)) assertThrows(IllegalArgumentException::class.java) { api.setLimits(bad, 90) }
    }

    @Test fun anEv6NextToANiro() {
        kia.two = listOf("ev6", "gas", "blue"); signedIn(); api.status(); assertEquals(listOf("ev6" to Model.EV6, "blue" to Model.NIRO), api.cars.map { it.name to it.model })
        fun car(id: String, model: String) = Listed(id, "k", id, model, "2023", true)
        val old = Garage(MemoryStore()); old.update(listOf(car("a", "NIRO EV"))); old.update(listOf(car("b", "EV6"), car("a", "NIRO EV"))); assertEquals("the car from before keeps its place", "a", old.get(old.cars().first { it.model == Model.NIRO }.slot).id)
    }

    @Test fun looksForMoreCarsAfterTheUpdate() {
        kia.two = listOf("blue"); signedIn(); api.status(); store.set(Keys.CARS, store.get(Keys.CARS)!!.replace(Regex(",?\"trim\":\"[^\"]*\""), "")); assertFalse("trim" in store.get(Keys.CARS)!!)
        kia.two = listOf("ev6", "blue"); kia.log.clear(); api.status(); assertEquals("blue", api.carName); assertEquals(listOf("blue", "ev6"), api.cars.map { it.name }); api.status(); assertEquals("once", 1, kia.log.count { it == "ownr/gvl" })
    }

    @Test fun severalCars() {
        kia.two = listOf("gas", "blue", "work"); signedIn(); api.status()
        assertEquals("only electric cars", listOf("blue", "work"), api.cars.map { it.name }); assertEquals("blue", api.carName); assertEquals("2023 NIRO EV", api.cars[0].detail)
        api.use(1); assertEquals("work", api.carName)
        kia.session++; kia.two = listOf("work", "gas", "blue"); kia.reached.clear(); kia.actionStates = mutableListOf(0)
        assertEquals("new keys, another order", Outcome.DONE, api.unlock()); assertTrue(kia.reached.isNotEmpty() && kia.reached.all { it.second == "work" })
        assertEquals(listOf(0, 1), api.cars.map { it.slot }); assertEquals(listOf("blue", "work"), api.cars.map { it.name })
    }

    @Test fun sessionEndingDuringACommandStaysWithTheCar() {
        kia.two = listOf("blue", "work"); signedIn(); api.status(); api.use(1); kia.reached.clear(); kia.actionStates = mutableListOf(1, 1, 0)
        var once = true
        assertEquals(Outcome.DONE, api.lock { if (once) { once = false; kia.session++; kia.two = listOf("work", "blue") } })
        assertEquals(setOf("work"), kia.reached.map { it.second }.toSet()); assertEquals(1, kia.reached.count { it.first == "rems/door/lock" })
    }

    @Test fun neverFallsBackToAnotherCar() {
        kia.two = listOf("blue", "work"); signedIn(); api.status(); api.use(1); kia.two = listOf("blue"); kia.session++; kia.reached.clear()
        for (run in listOf({ api.unlock() }, { api.startClimate(72, 10) }, { api.status() })) assertTrue(assertThrows(CarGoneException::class.java) { run() }.message!!.contains("work"))
        assertTrue(kia.reached.isEmpty()); assertEquals(listOf("blue"), api.cars.map { it.name })
        kia.two = listOf("blue", "work"); assertEquals("back again", 73, api.status().soc)
    }

    @Test fun carsWithoutAnIdAreNotOfferedForSwitching() {
        val g = Garage(store); fun car(id: String, name: String) = Listed(id, "k", name, "NIRO EV", "2023", true)
        g.update(listOf(car("", "a"), car("", "b"))); assertEquals(1, g.cars().size)
        g.update(listOf(car("1", "a"))); assertEquals("one car stays the same car", 0, g.cars().single().slot)
        g.update(listOf(car("2", "Niro"), car("1", "Niro"))); assertEquals(listOf(0, 1), g.cars().map { it.slot }); assertEquals("told apart", listOf("Niro 1", "Niro 2"), g.cars().map { it.name })
        assertEquals("1", g.get(0).id)
    }

    @Test fun ownNameStaysWithItsCar() {
        kia.two = listOf("blue", "work"); signedIn(); api.status(); api.use(1); api.rename("  Sparky ")
        assertEquals("Sparky", api.carName); kia.two = listOf("work", "blue"); kia.session++; api.status(); assertEquals(listOf("blue", "Sparky"), api.cars.map { it.name })
        api.rename(""); assertEquals("work", api.carName)
        api.rename("Sparky"); api.signIn("someone", "right"); api.status(); assertFalse("Sparky" in api.cars.map { it.name })
    }

    @Test fun anotherLoginStartsOver() {
        kia.two = listOf("blue", "work"); signedIn(); api.status(); store.set(Keys.CHOSEN, "1")
        signedIn(); assertEquals("the same login keeps the choice", 1, api.slot)
        api.signIn("someone", "right"); assertEquals(0, api.slot); assertTrue(api.cars.isEmpty())
    }

    @Test fun position() {
        signedIn(); assertEquals(Spot(40.5, -75.25), api.spot())
        assertNull(Spot.of(0, 0)); assertNull(Spot.of(null, 5)); assertNull(Spot.of(91, 0)); assertNull(Spot.of("x", 1)); assertEquals(Spot(0.0, 5.0), Spot.of("0", "5"))
    }

    @Test fun missingDataIsUnknownNotZero() {
        val c = parseStatus(JSONObject("""{"payload":{"vehicleInfoList":[{}]}}"""))
        assertNull(c.soc); assertNull(c.locked); assertNull(c.battery12v); assertNull(c.limitAc); assertNull(c.updated)
        assertThrows(KiaException::class.java) { parseStatus(JSONObject("{}")) }
    }

    @Test fun signOutForgetsEverything() { signedIn(); api.status(); api.forget(); assertTrue(store.m.isEmpty()) }
}
