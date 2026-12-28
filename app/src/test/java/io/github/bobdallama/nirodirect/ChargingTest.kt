package io.github.bobdallama.nirodirect

import org.junit.Assert.*
import org.junit.Test

class ChargingTest {
    private val car = demoCar().copy(soc = 50, charging = true, pluggedIn = true, limitAc = 80, limitDc = 90, chargeKw = 0.0)

    @Test fun levels() {
        assertEquals("the cable says fast", 3, car.copy(cable = 1, minutesLeft = 40).chargeLevel())
        assertEquals("7 kW", 2, car.copy(cable = 2, minutesLeft = 165).chargeLevel()); assertEquals("1.2 kW", 1, car.copy(cable = 2, minutesLeft = 960).chargeLevel())
        assertEquals(2, car.copy(chargeKw = 7.2).chargeLevel()); assertEquals(1, car.copy(chargeKw = 1.3).chargeLevel()); assertEquals(3, car.copy(chargeKw = 50.0).chargeLevel())
        assertNull("too close to the limit to tell", car.copy(cable = 2, soc = 78, minutesLeft = 20).chargeLevel()); assertNull(car.copy(charging = false).chargeLevel())
    }

    @Test fun limitThatApplies() { assertEquals(90, car.copy(cable = 1).limitNow()); assertEquals(80, car.copy(cable = 2).limitNow()); assertEquals(80, car.copy(charging = false, cable = 1).limitNow()) }

    @Test fun timeLeft() {
        assertEquals("35 min left", car.copy(minutesLeft = 35).timeLeft()); assertEquals("2 h left", car.copy(minutesLeft = 120).timeLeft()); assertEquals("1 h 5 min left", car.copy(minutesLeft = 65).timeLeft())
        assertEquals("from the rate", "2 h 40 min left", car.copy(chargeKw = 7.2, minutesLeft = 0).timeLeft())
        assertNull("no guess without a rate", car.timeLeft()); assertNull(car.copy(charging = false, minutesLeft = 35).timeLeft()); assertNull(car.copy(soc = 80, minutesLeft = 5).timeLeft()); assertNull(car.copy(soc = null, minutesLeft = 5).timeLeft())
    }

    @Test fun problems() {
        assertTrue(demoCar().problems().isEmpty())
        assertEquals(listOf("Low tire", "2 open", "12V 60%"), demoCar().copy(tiresLow = true, open = listOf("Hood", "Trunk"), battery12v = 60).problems())
    }

    @Test fun degrees() {
        assertEquals("72°F", Degrees.F.text(72, Region.US)); assertEquals("22°C", Degrees.C.text(72, Region.US)); assertEquals("22°C", Degrees.C.text(22, Region.CANADA)); assertEquals("72°F", Degrees.F.text(22, Region.CANADA))
        for (r in Region.entries) for (d in Degrees.entries) assertEquals("every step looks different", r.temps.count(), r.temps.map { d.text(it, r) }.toSet().size)
        assertEquals("41° outside", Degrees.F.outside(5.0)); assertEquals("-3° outside", Degrees.C.outside(-3.2))
    }

    @Test fun mapLinks() {
        val s = Spot(40.5, -75.25)
        assertEquals("geo:40.5,-75.25?q=40.5,-75.25(My%20Niro)", MapsApp.PHONE.link(s, "My%20Niro")); assertTrue(MapsApp.GOOGLE.link(s, "").endsWith("query=40.5%2C-75.25")); assertTrue(MapsApp.WAZE.link(s, "").endsWith("ll=40.5%2C-75.25"))
    }

    @Test fun abrpUsesCoordinatesAndKeepsThePhoneAsOrigin() {
        val link = MapsApp.ABRP.link(Spot(-33.87, 151.21), "My%20Niro")
        val uri = java.net.URI(link)
        assertEquals("https", uri.scheme); assertEquals("abetterrouteplanner.com", uri.host)
        val encoded = uri.rawQuery.removePrefix("destinations=")
        val destinations = org.json.JSONArray(java.net.URLDecoder.decode(encoded, "UTF-8"))
        assertEquals(2, destinations.length()); assertEquals(0, destinations.getJSONObject(0).length())
        assertEquals(-33.87, destinations.getJSONObject(1).getDouble("lat"), 0.0)
        assertEquals(151.21, destinations.getJSONObject(1).getDouble("lon"), 0.0)
        assertFalse("do not override the user's ABRP car", link.contains("car_model"))
    }

    @Test fun weatherSendsARoundedPosition() {
        assertEquals("https://api.open-meteo.com/v1/forecast?latitude=40.12&longitude=-75.99&current=temperature_2m", Weather.address(Spot(40.123456, -75.987654)))
        assertNull(Weather.read("oops")); assertNull(Weather.read("{}")); assertEquals(-1.5, Weather.read("""{"current":{"temperature_2m":-1.5}}""")!!, 0.0)
    }
}
