package io.github.bobdallama.nirodirect

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class ChargeSessionsTest {
    private val start = Instant.parse("2026-12-01T12:00:00Z").toEpochMilli()
    private fun charge(offset: Long = 0, fast: Boolean = true) = Charge(start + offset, start + offset + 600_000, 20, 45, 16.0, 1000, fast)

    @Test fun tenCommonNetworksAndOtherAreManualChoices() {
        assertEquals(10,ChargerBrand.entries.count { it != ChargerBrand.OTHER })
        assertEquals("IONNA",ChargerBrand.IONNA.label)
        assertEquals("Electrify America",ChargerBrand.ELECTRIFY_AMERICA.label)
        assertEquals("Not specified",SessionCharger().label)
        assertEquals("Home · Other: Wallbox",SessionCharger(ChargePlace.HOME,ChargerBrand.OTHER,"Wallbox").label)
    }

    @Test fun ratesAndReceiptsCanBeAddedAfterAcOrFastCharging() {
        for (fast in listOf(true,false)) {
            val c = charge(fast = fast)
            val h = History(charges = listOf(c)).withChargeCost(c.t0,FastPrice(FastUnit.KWH,.5,1.0),11.0)
            val saved = h.charges.single()
            assertEquals(9.0,saved.rateEstimate(Prefs())!!,.00001)
            assertEquals(3.0,saved.feesDifference(Prefs())!!,.00001)
            assertEquals(11.0,saved.estimate(Prefs())!!,.00001)
            assertEquals(saved.estimate(Prefs())!!,saved.cost(Prefs()),.00001)
        }
    }

    @Test fun perMinuteDoesNotApplyAcLossesAndFeeIsCountedOnce() {
        val c = charge(fast = false).copy(price = FastPrice(FastUnit.MINUTE,.5,1.0),paid = 7.0)
        assertEquals(6.0,c.rateEstimate(Prefs())!!,.00001)
        assertEquals(2.0,c.feesDifference(Prefs())!!,.00001)
    }

    @Test fun residualCanBeNegativeOrUnavailableWithoutInventingTax() {
        val c = charge().copy(price = FastPrice(FastUnit.KWH,.5),paid = 7.0)
        assertEquals(-1.0,c.feesDifference(Prefs())!!,.00001)
        assertNull(c.copy(paid = null).feesDifference(Prefs()))
        assertNull(c.copy(price = null).feesDifference(Prefs(price = .2)))
        assertEquals(7.0,c.copy(price = null).estimate(Prefs())!!,.00001)
        assertEquals(7.0,c.copy(price = FastPrice(FastUnit.KWH,0.0)).feesDifference(Prefs())!!,.00001)
    }

    @Test fun billedEnergyOrMinutesUseTheReceiptQuantityAndSuppressTargetProjection() {
        val c = charge().copy(price = FastPrice(FastUnit.KWH,.5,1.0,18.0),paid = 12.0)
        assertEquals(9.0,c.chargingSubtotal(Prefs())!!,.00001)
        assertEquals(10.0,c.rateEstimate(Prefs())!!,.00001)
        assertEquals(3.0,c.feesDifference(Prefs())!!,.00001)
        val minute = c.copy(price = FastPrice(FastUnit.MINUTE,.5,1.0,30.0),paid = 17.0)
        assertEquals(15.0,minute.chargingSubtotal(Prefs())!!,.00001)
        assertEquals(16.0,minute.rateEstimate(Prefs())!!,.00001)
        assertEquals(2.0,minute.feesDifference(Prefs())!!,.00001)
        assertEquals(c,History.from(History(charges = listOf(c)).json()).charges.single())
        val car = demoCar().copy(charging = true,cable = 1,chargeKw = 50.0,soc = 45,limitDc = 80,minutesLeft = 15)
        assertNull(c.atTarget(car))
        assertNull(c.copy(paid = null).atTarget(car))
        assertThrows(IllegalArgumentException::class.java) { FastPrice(FastUnit.KWH,.5,quantity = -1.0) }
    }

    @Test fun commercialAcNeverInheritsTheHomeTariffAndNewHomePricesAreFrozen() {
        val c = charge(fast = false)
        val home = Prefs(price = .2)
        assertEquals(3.584,c.rateEstimate(home)!!,.00001)
        assertNull(c.copy(charger = SessionCharger(ChargePlace.COMMERCIAL,ChargerBrand.IONNA)).rateEstimate(home))
        assertNull(c.copy(charger = SessionCharger(brand = ChargerBrand.TESLA)).rateEstimate(home))
        assertEquals(3.584,c.copy(charger = SessionCharger(ChargePlace.HOME,ChargerBrand.TESLA)).rateEstimate(home)!!,.00001)
        fun car(min: Long, soc: Int) = demoCar().copy(updated = Instant.ofEpochMilli(start + min * 60_000),batteryAt = null,
            charging = true,pluggedIn = true,cable = 2,chargeKw = 7.2,odometer = 1000,soc = soc)
        val h = History().plus(car(0,20),home).plus(car(120,45),Prefs(price = .8))
        assertEquals(3.584,h.charges.single().rateEstimate(Prefs(price = .9))!!,.00001)
        assertEquals(h,History.from(h.json()))
    }

    @Test fun metadataRoundTripsAndOldHistoryIsNotAssumedToBeHome() {
        val c = charge().copy(price = FastPrice(FastUnit.KWH,.5),paid = 10.0,
            charger = SessionCharger(ChargePlace.COMMERCIAL,ChargerBrand.IONNA),
            samples = listOf(ChargeSample(start,20,50.0),ChargeSample(start + 600_000,45,40.0)))
        val h = History(charges = listOf(c))
        assertEquals(h,History.from(h.json()))
        val old = """{"km":false,"charges":[[1,2,20,30,6.4,1000,false]],"log":[]}"""
        val read = History.from(old).charges.single()
        assertEquals(SessionCharger(),read.charger)
        assertTrue(read.samples.isEmpty())
        val future = JSONObject("""{"place":"FUTURE","brand":"FUTURE","other":"test"}""")
        assertEquals(SessionCharger(),SessionCharger.from(future))
    }

    @Test fun sortingAndFiltersIncludeHomeAndCommercialWithoutMutatingHistory() {
        val a = charge().copy(charger = SessionCharger(ChargePlace.HOME,ChargerBrand.TESLA))
        val b = charge(1000).copy(charger = SessionCharger(ChargePlace.COMMERCIAL,ChargerBrand.IONNA))
        val c = charge(2000).copy(charger = SessionCharger(ChargePlace.HOME,ChargerBrand.OTHER,"wallbox"))
        val unknown = charge(3000)
        val h = History(charges = listOf(a,b,c,unknown))
        assertEquals(listOf(unknown,c,b,a),h.sessions(ChargeOrder.NEWEST))
        assertEquals(listOf(b,c,a,unknown),h.sessions(ChargeOrder.BRAND))
        assertEquals(listOf(c,a),h.sessions(ChargeOrder.NEWEST,ChargePlace.HOME))
        assertEquals(listOf(b),h.sessions(ChargeOrder.BRAND,brandKey = b.charger.brandKey))
        assertEquals(listOf(unknown),h.sessions(ChargeOrder.NEWEST,ChargePlace.UNSPECIFIED))
        assertEquals(listOf(a,b,c,unknown),h.charges)
    }

    @Test fun homeWithoutANetworkRemainsAHomeBrandGroupAndDecimalInputsReopenCorrectly() {
        val home = charge().copy(charger = SessionCharger(ChargePlace.HOME))
        val public = charge(1000).copy(charger = SessionCharger(ChargePlace.COMMERCIAL,ChargerBrand.IONNA))
        val h = History(charges = listOf(public,home))
        assertEquals("Home",home.charger.brandLabel)
        assertEquals("HOME",home.charger.brandKey)
        assertEquals(listOf(home,public),h.sessions(ChargeOrder.BRAND))
        for (n in listOf(0.0,0.0001,0.5,100000.0)) assertEquals(n,chargeNumber(chargeInput(n),100000.0)!!,.0000001)
    }

    @Test fun customBrandsNormalizeForGroupingAndHaveBoundedNames() {
        val a = SessionCharger(ChargePlace.HOME,ChargerBrand.OTHER,"Wallbox")
        val b = SessionCharger(ChargePlace.COMMERCIAL,ChargerBrand.OTHER,"wallbox")
        assertEquals(a.brandKey,b.brandKey)
        assertThrows(IllegalArgumentException::class.java) { a.copy(other = "x".repeat(49)) }
        assertThrows(IllegalArgumentException::class.java) { a.copy(other = "a\nb") }
    }

    @Test fun actualSamplesSurviveUpdatesAndDoNotCarryToAnotherObservedStop() {
        fun car(min: Long, soc: Int, charging: Boolean = true) = demoCar().copy(updated = Instant.ofEpochMilli(start + min * 60_000),
            batteryAt = null,soc = soc,charging = charging,pluggedIn = charging,chargeKw = if (charging) 50.0 else 0.0,cable = if (charging) 1 else 0,odometer = 1000)
        var h = History().plus(car(0,20)).plus(car(5,25))
        val id = h.charges.single().t0
        val charger = SessionCharger(ChargePlace.COMMERCIAL,ChargerBrand.IONNA)
        h = h.withCharger(id,charger).withChargeCost(id,FastPrice(FastUnit.KWH,.5),10.0).plus(car(10,30))
        assertEquals(3,h.charges.single().samples.size)
        assertEquals(charger,h.charges.single().charger)
        assertEquals(10.0,h.charges.single().paid!!,.001)
        assertEquals(h,History.from(h.json()))
        val next = h.plus(car(11,30,false)).plus(car(20,30))
        assertEquals(2,next.charges.size)
        assertEquals(SessionCharger(),next.charges.last().charger)
        assertNull(next.charges.last().price)
        assertEquals(listOf(start + 20 * 60_000),next.charges.last().samples.map { it.t })
    }

    @Test fun graphSamplingIsBoundedAndRetainsOnlyActualPointsIncludingEndpoints() {
        val rows = (0..1000).map { ChargeSample(start + it * 1000L,20 + it % 60,50.0) }
        val sampled = chargeSamples(rows,start,rows.last().t)
        assertEquals(MAX_CHARGE_SAMPLES,sampled.size)
        assertEquals(rows.first(),sampled.first())
        assertEquals(rows.last(),sampled.last())
        assertTrue(sampled.all { it in rows })
        assertTrue(sampled.zipWithNext().all { (a,b) -> a.t < b.t })
    }

    @Test fun graphsUseRetainedReadingsOrSavedSamplesAndNeverFabricateAFullCurve() {
        val c = charge()
        val empty = History(charges = listOf(c))
        assertTrue(c.graphSamples(empty).isEmpty())
        val rows = listOf(Reading(start,20,80,1000,2,100,null),Reading(start + 600_000,45,80,1000,2,150,null))
        val h = empty.copy(log = rows + Reading(start + 100,70,80,2000,2,200,80.0))
        assertEquals(2,c.graphSamples(h).size)
        assertTrue(c.graphSamples(h).all { it.kw == null })
        val saved = c.copy(samples = rows.map { it.chargeSample() })
        assertEquals(saved.samples,saved.graphSamples(empty))
        assertEquals(saved.samples,empty.copy(charges = listOf(saved)).resized(77.4).charges.single().samples)
    }

    @Test fun invalidAndDuplicateSamplesAreCleanedWithoutLosingValidFields() {
        val samples = listOf(ChargeSample(start,20,50.0),ChargeSample(start,null,Double.NaN),
            ChargeSample(start + 1,101,-1.0),ChargeSample(start + 2,30,0.0),ChargeSample(start - 1,15,60.0))
        val result = chargeSamples(samples,start,start + 10)
        assertEquals(listOf(ChargeSample(start,20,50.0),ChargeSample(start + 2,30,null)),result)
    }

    @Test fun clearingBatteryReadingsRemovesGraphsButKeepsMetadataAndCost() {
        val c = charge().copy(charger = SessionCharger(ChargePlace.HOME,ChargerBrand.TESLA),paid = 5.0,
            samples = listOf(ChargeSample(start,20,50.0),ChargeSample(start + 600_000,45,40.0)))
        val h = History(charges = listOf(c),log = listOf(Reading(start,20,80,1000,2,100,50.0)))
        val cleared = h.withoutReadings()
        assertTrue(cleared.log.isEmpty())
        assertTrue(cleared.charges.single().samples.isEmpty())
        assertEquals(c.copy(samples = emptyList()),cleared.charges.single())
        assertTrue(cleared.charges.single().graphSamples(cleared).isEmpty())
    }
}
