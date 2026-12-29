package io.github.bobdallama.nirodirect

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset
import java.net.URLDecoder

class ChargeCostsTest {
    private val start = Instant.parse("2026-12-01T00:00:00Z")
    private fun car(min: Long, soc: Int, charging: Boolean = true, plugged: Boolean = true, odo: Int? = 1000) =
        demoCar().copy(updated = start.plusSeconds(min * 60), soc = soc, charging = charging, pluggedIn = plugged,
            cable = if (charging) 1 else 0, chargeKw = if (charging) 50.0 else 0.0, odometer = odo, batteryAt = null, limitDc = 80, minutesLeft = 12)
    private fun history() = History().plus(car(0, 20)).plus(car(10, 30))

    @Test fun sessionStartsAsSoonAsFastChargingIsObserved() {
        val c = car(0, 20)
        val h = History().plus(c)
        assertEquals(0.0, h.charges.single().kwh, 0.0)
        assertNotNull(h.currentFastCharge(c))
        assertNull(h.currentFastCharge(c.copy(charging = false)))
        assertNull(h.currentFastCharge(c.copy(batteryAt = start.minusSeconds(60))))
        assertNull(h.currentFastCharge(c.copy(updated = start.plusSeconds(60))))
    }

    @Test fun energyAndMinuteTariffsIncludeOneFeeAndZeroMeansFree() {
        val c = history().charges.single()
        assertEquals(6.4, c.kwh, 0.001)
        assertEquals(4.2, FastPrice(FastUnit.KWH, .5, 1.0).cost(c), .001)
        assertEquals(3.5, FastPrice(FastUnit.MINUTE, .25, 1.0).cost(c), .001)
        assertEquals(0.0, FastPrice(FastUnit.KWH, 0.0).cost(c), 0.0)
        assertNull(c.estimate(Prefs(price = .15)))
        assertEquals(0.0, c.cost(Prefs(price = .15)), 0.0)
    }

    @Test fun savedTariffSurvivesUpdatesAndDoesNotLeakToNextStopAtSameOdometer() {
        val h = history()
        val id = h.charges.single().t0
        val price = FastPrice(FastUnit.KWH, .5, 1.0)
        val priced = h.withChargeCost(id, price, null)
        val more = priced.plus(car(20, 40))
        assertEquals(price, more.charges.single().price)
        assertEquals(7.4, more.charges.single().estimate(Prefs())!!, .001)
        val next = more.plus(car(21, 40, false, false)).plus(car(23, 40, false, true)).plus(car(25, 40)).plus(car(30, 45))
        assertEquals(2, next.charges.size)
        assertEquals(price, next.charges.first().price)
        assertNull(next.charges.last().price)
        assertEquals(40, next.charges.last().from)
        assertEquals(3.2, next.charges.last().kwh, .001)
    }

    @Test fun unknownOdometerCanContinueOnlyAnObservedChargingSession() {
        val c = car(0, 20, odo = null)
        val h = History().plus(c).withChargeCost(start.toEpochMilli(), FastPrice(FastUnit.KWH, .5), null)
            .plus(car(10, 30, odo = null))
        assertEquals(1, h.charges.size)
        assertNotNull(h.charges.single().price)
        assertEquals(2, h.plus(car(11, 30, false, false, null)).plus(car(20, 30, odo = null)).charges.size)
    }

    @Test fun minuteEstimateUsesLastObservationAndDoesNotKeepRunningAfterStop() {
        val h = history().withChargeCost(start.toEpochMilli(), FastPrice(FastUnit.MINUTE, .5), null)
        val stopped = h.plus(car(20, 30, false, false))
        assertEquals(5.0, stopped.charges.single().estimate(Prefs())!!, .001)
        assertNull(stopped.currentFastCharge(car(20, 30, false, false)))
        val flat = h.plus(car(20, 30))
        assertEquals(10.0, flat.charges.single().estimate(Prefs())!!, .001)
    }

    @Test fun projectedTotalUsesDcLimitAndCarTimeNotHomePrice() {
        val c = history().charges.single().copy(price = FastPrice(FastUnit.KWH, .5, 1.0))
        assertEquals(20.2, c.atTarget(car(10, 30))!!, .001)
        val minute = c.copy(price = FastPrice(FastUnit.MINUTE, .5, 1.0))
        assertEquals(12.0, minute.atTarget(car(10, 30))!!, .001)
        assertNull(minute.atTarget(car(10, 30).copy(minutesLeft = null)))
        assertNull(c.atTarget(car(10, 30).copy(limitDc = null)))
        assertNull(c.atTarget(car(10, 30).copy(batteryAt = start)))
    }

    @Test fun receiptOverridesEstimatesAndUnknownCostsAreExcludedFromTotals() {
        val h = history().withChargeCost(start.toEpochMilli(), FastPrice(FastUnit.KWH, .5), 9.99)
        assertEquals(9.99, h.charges.single().estimate(Prefs())!!, .001)
        assertEquals("6 kWh · $9.99", h.month(YearMonth.of(2026,12), Prefs(), ZoneOffset.UTC))
        val free = h.withChargeCost(start.toEpochMilli(), FastPrice(FastUnit.KWH, 0.0), null)
        assertEquals("6 kWh · $0.00", free.month(YearMonth.of(2026,12), Prefs(), ZoneOffset.UTC))
        assertEquals("6 kWh", h.withChargeCost(start.toEpochMilli(), null, null).month(YearMonth.of(2026,12), Prefs(price=.2), ZoneOffset.UTC))
    }

    @Test fun persistenceRoundTripsNewFieldsAndStillReadsOldArrays() {
        val h = history().withChargeCost(start.toEpochMilli(), FastPrice(FastUnit.MINUTE, .25, 1.0), 7.25)
        assertEquals(h, History.from(h.json()))
        val old = """{"km":false,"charges":[[1,2,20,30,6.4,1000,true]],"log":[[1,20,80,1000,2,200]]}"""
        val loaded = History.from(old)
        assertEquals(1, loaded.charges.size)
        assertNull(loaded.charges.single().price)
        assertNull(loaded.charges.single().paid)
        assertNull(loaded.log.single().kw)
        assertEquals(7.25, h.resized(77.4).charges.single().paid!!, .001)
    }

    @Test fun inputRejectsInvalidPricesAndAcceptsDecimalComma() {
        for (bad in listOf("", "-1", "NaN", "Infinity", "1001", "1.2.3", "1e2", "0.12345")) assertNull(bad, chargeNumber(bad,1000.0))
        assertEquals(.48, chargeNumber("0,48",1000.0)!!, .001)
        assertEquals(0.0, chargeNumber("0",1000.0)!!, 0.0)
        assertThrows(IllegalArgumentException::class.java) { FastPrice(FastUnit.KWH, Double.NaN) }
        assertThrows(IllegalArgumentException::class.java) { history().withChargeCost(start.toEpochMilli(), null, -1.0) }
    }

    @Test fun chargerLinksUseDocumentedProvidersAndAllowMissingLocation() {
        val spot = Spot(-33.87, 151.21)
        val google = URLDecoder.decode(ChargerMap.GOOGLE.link(spot),"UTF-8")
        assertTrue(google, google.contains("api=1&query=EV charging stations near -33.87,151.21"))
        assertEquals("https://api.plugshare.com/view/map?latitude=-33.87&longitude=151.21&spanLat=0.15&spanLng=0.15", ChargerMap.PLUGSHARE.link(spot))
        assertTrue(URLDecoder.decode(ChargerMap.GOOGLE.link(null),"UTF-8").endsWith("near me"))
        assertEquals("https://www.plugshare.com/", ChargerMap.PLUGSHARE.link(null))
    }
}
