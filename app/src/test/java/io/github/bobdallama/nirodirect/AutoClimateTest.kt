package io.github.bobdallama.nirodirect

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AutoClimateTest {
    private val us = AutoClimate.usual(Region.US)

    @Test fun heatsBelowTheEdge() {
        assertTrue(us.plan(14.9, 10).heating); assertFalse(us.plan(15.0, 10).heating); assertEquals(72, us.plan(-20.0, 10).preset.temp); assertEquals(70, us.plan(35.0, 25).preset.temp); assertEquals(25, us.plan(35.0, 25).preset.minutes)
        assertEquals(22, AutoClimate.usual(Region.CANADA).plan(0.0, 10).preset.temp)
    }

    @Test fun mildOnlyWhenTurnedOn() {
        assertFalse(us.plan(16.0, 10).mild); val m = us.copy(mild = true); assertEquals(listOf(false, true, true, false), listOf(9.0, 10.0, 21.1, 22.0).map { m.plan(it, 10).mild })
    }

    @Test fun savesAndDropsWhatIsWrong() {
        val a = us.copy(on = true, heat = 80, heatWith = Extras(rear = true, driver = Seat.HEAT), coolWith = Extras(passenger = Seat.COOL), edge = 65, mild = true, mildLo = 45, mildHi = 60); assertEquals(a, AutoClimate.from(a.json(), Region.US))
        assertEquals(us, AutoClimate.from(null, Region.US)); assertEquals(us, AutoClimate.from("oops", Region.US)); assertEquals("°F in Canada", 22, AutoClimate.from(a.json(), Region.CANADA).heat)
        val bad = AutoClimate.from("""{"on":true,"heat":200,"edge":0,"mildLo":80,"mildHi":40}""", Region.US); assertEquals(us.copy(on = true), bad)
    }

    @Test fun celsiusStepsNeverSkipOrStick() {
        var f = 50; for (c in 10..21) { assertEquals("$c°C", Degrees.C.shown(f)); f = Degrees.C.step(f, 1) }; for (c in 22 downTo 10) { assertEquals("$c°C", Degrees.C.shown(f)); f = Degrees.C.step(f, -1) }
        assertEquals("59°F", Degrees.F.shown(59)); assertEquals(58, Degrees.F.step(59, -1))
    }
}
