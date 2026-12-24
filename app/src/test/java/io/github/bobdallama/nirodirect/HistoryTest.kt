package io.github.bobdallama.nirodirect

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset

class HistoryTest {
    private val start = Instant.parse("2026-12-01T00:00:00Z")
    private fun car(hour: Double, soc: Int?, odo: Int? = 1000, plug: Boolean = false, charging: Boolean = false, cable: Int? = 2, km: Boolean = false) =
        demoCar(km = km).copy(updated = start.plusSeconds((hour * 3600).toLong()), soc = soc, odometer = odo, pluggedIn = plug, charging = charging, cable = cable, chargeKw = 0.0, battery12v = 80, range = 200)
    private fun of(vararg c: CarStatus) = c.fold(History()) { h, x -> h.plus(x) }
    private val now = start.plusSeconds(30 * 3600L).toEpochMilli()

    @Test fun oneChargeOverSeveralReadings() {
        val h = of(car(0.0, 40), car(1.0, 50, plug = true, charging = true), car(2.0, 61, plug = true, charging = true), car(3.0, 72, plug = true), car(5.0, 70, 1010))
        val c = h.charges.single(); assertEquals(40 to 72, c.from to c.to); assertEquals(20.48, c.kwh, 0.001); assertFalse(c.fast)
        assertEquals("20 kWh · $3.21", h.month(YearMonth.of(2026, 12), Prefs(price = 0.14), ZoneOffset.UTC)); assertEquals("20 kWh", h.month(YearMonth.of(2026, 12), Prefs(price = 0.0), ZoneOffset.UTC)); assertNull(h.month(YearMonth.of(2026, 11), Prefs(price = 0.14), ZoneOffset.UTC))
    }

    @Test fun fastChargesHaveNoHomeCost() {
        assertTrue("by the cable", of(car(0.0, 20), car(3.0, 40, plug = true, charging = true, cable = 1)).charges.single().fast)
        val h = of(car(0.0, 20), car(1.0, 60)); assertTrue("by the speed", h.charges.single().fast); assertEquals("26 kWh", h.month(YearMonth.of(2026, 12), Prefs(price = 0.14), ZoneOffset.UTC))
    }

    @Test fun smallRisesWithoutACableDoNotCount() { assertTrue(of(car(0.0, 50), car(1.0, 52, 1020)).charges.isEmpty()); assertEquals(1, of(car(0.0, 50), car(1.0, 53, 1020)).charges.size) }
    @Test fun anotherPlaceIsAnotherCharge() { assertEquals(2, of(car(0.0, 50), car(2.0, 60, plug = true), car(3.0, 55, 1020), car(6.0, 70, 1020, plug = true)).charges.size) }

    @Test fun oldRepeatedAndEmptyReadingsAreLeftOut() {
        val h = of(car(2.0, 50)); assertSame(h, h.plus(car(2.0, 60))); assertSame(h, h.plus(car(1.0, 60))); assertSame(h, h.plus(car(3.0, null))); assertSame(h, h.plus(car(3.0, 50).copy(updated = null)))
        assertEquals("a flat stretch is two readings", 2, of(car(0.0, 50), car(1.0, 50), car(2.0, 50), car(3.0, 50)).log.size)
    }

    @Test fun efficiency() {
        val h = of(car(0.0, 80), car(2.0, 70, 1025), car(4.0, 60, 1050)); val e = h.efficiency(now)!!
        assertEquals(50 / 12.8, e.perKwh, 0.001); assertEquals("3.9 mi/kWh over the last 50 miles", h.text(e)); assertNull("too little driving", of(car(0.0, 80), car(1.0, 75, 1020)).efficiency(now))
        val k = of(car(0.0, 80, km = true), car(2.0, 60, 1080, km = true)); assertEquals("16.0 kWh/100 km over the last 80 km", k.text(k.efficiency(now)!!))
    }

    @Test fun stretchesWithChargingAreSkipped() {
        assertNull("a hidden charge looks too good to be true", of(car(0.0, 80), car(9.0, 78, 1200)).efficiency(now))
        val late = of(car(0.0, 80), car(1.0, 60, 1000), car(2.0, 60, 1050)); assertEquals("the odometer can come later", 50.0, late.used(0).first, 0.001); assertEquals(20, late.used(0).second)
        assertEquals("after being plugged in", 0.0, of(car(0.0, 80, plug = true), car(1.0, 70, 1030)).used(0).first, 0.0)
    }

    @Test fun savesAndLoads() {
        val h = of(car(0.0, 40), car(1.0, 60, null, plug = true), car(2.0, 55, 1010).copy(battery12v = null, range = null)); assertEquals(h, History.from(h.json())); assertEquals(History(), History.from("broken")); assertEquals(History(), History.from(null))
        val t = h.export(start, ZoneOffset.UTC); assertTrue(t, "2026-12-01  01:00  60%      80%   --" in t && "Plugged in" in t && "not enough driving yet" in t)
        var big = History(); repeat(3200) { big = big.plus(car(it.toDouble(), 50 + it % 2)) }; assertEquals(3000, big.log.size)
    }

    @Test fun anOldLevelIsNotANewReading() { val h = of(car(5.0, 50)); assertSame(h, h.plus(car(9.0, 70).copy(batteryAt = start.plusSeconds(3600)))) }

    @Test fun paintNames() {
        assertEquals(listOf(CarColor.RED, CarColor.WHITE, CarColor.BLACK, CarColor.STEEL, CarColor.GRAPHITE, CarColor.BLUE, CarColor.GREEN, null), listOf("RUNWAY RED", "Snow White Pearl", "Aurora Black Pearl", "Steel Gray", "Interstellar Gray", "Mineral Blue", "Cityscape Green", "").map { CarColor.like(it) })
    }

    @Test fun colorNamesForEachModel() {
        assertEquals(listOf("Snow White Pearl", "Aurora Black Pearl", "Graphite Gray", "Steel Gray", "Gravity Blue", "Runway Red", null), CarColor.entries.map { it.label(false) })
        assertEquals(listOf("Snow White Pearl", "Aurora Black Pearl", "Interstellar Gray", "Steel Gray", "Mineral Blue", "Runway Red", "Cityscape Green"), CarColor.entries.map { it.label(true) })
        assertEquals("saved choices still work", listOf("WHITE", "BLACK", "GRAPHITE", "STEEL", "BLUE", "RED", "GREEN"), CarColor.entries.map { it.name })
    }
}
