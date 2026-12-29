package io.github.bobdallama.nirodirect

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HomeLocationTest {
    private val now = Instant.parse("2026-12-29T17:00:00Z")
    private val home = HomeLocation(Spot(33.75, -84.39))
    private val car get() = demoCar().copy(updated = now, spotAt = now, spot = home.spot, charging = true, pluggedIn = true, cable = 2, chargeKw = 7.2, batteryAt = null)
    private fun charge() = Charge(now.minusSeconds(600).toEpochMilli(), now.toEpochMilli(), 20, 30, 6.4, 1000, false, packKwh = 64.0)

    @Test fun usGpsTimestampIsParsedIndependentlyOfVehicleStatusTime() {
        val body=JSONObject("""{"payload":{"vehicleInfoList":[{"lastVehicleInfo":{"location":{"coord":{"lat":33.75,"lon":-84.39},"syncDate":{"utc":"20261229165900"}},"vehicleStatusRpt":{"vehicleStatus":{"syncDate":{"utc":"20261229170000"}}}}}]}}""")
        val car=parseStatus(body)
        assertEquals(now,car.updated)
        assertEquals(now.minusSeconds(60),car.spotAt)
        body.getJSONObject("payload").getJSONArray("vehicleInfoList").getJSONObject(0).getJSONObject("lastVehicleInfo").getJSONObject("location").remove("syncDate")
        assertNull(parseStatus(body).spotAt)
    }

    @Test fun onlyTheActiveNewReadingCanBeAutomaticallyLabeledAndSaved() {
        val at=Instant.now()
        val current=car.copy(updated=at,spotAt=at,soc=40,pack=77.4)
        val old=charge().copy(t0=1,t1=2)
        val h=History(charges=listOf(old)).plus(current,Prefs(home=home,price=.14))
        assertEquals(old,h.charges.first())
        assertEquals(ChargerSource.HOME_GPS,h.charges.last().charger.source)
        assertEquals(77.4,h.charges.last().packKwh!!,.00001)
        assertEquals(h.charges,History.from(h.json()).charges)
        val manual=h.withCharger(h.charges.last().t0,SessionCharger())
        val later=manual.plus(current.copy(updated=at.plusSeconds(60),spotAt=at.plusSeconds(60),soc=41),Prefs(home=home,price=.14))
        assertEquals(ChargerSource.MANUAL,later.charges.last().charger.source)
        assertEquals(ChargePlace.UNSPECIFIED,later.charges.last().charger.place)
    }

    @Test fun matchingRequiresTheCarsOwnFreshValidGpsAndEnabledRadius() {
        assertTrue(home.matches(car, now))
        assertTrue(home.matches(car.copy(spotAt = now.minusSeconds(600)), now))
        assertFalse(home.matches(car.copy(spotAt = now.minusSeconds(601)), now))
        assertFalse(home.matches(car.copy(spotAt = null), now))
        assertFalse(home.matches(car.copy(spotAt = now.plusSeconds(121)), now))
        assertFalse(home.matches(car.copy(batteryAt = now.minusSeconds(3600)), now))
        assertFalse(home.matches(car.copy(spot = Spot(0.0, 0.0)), now))
        assertFalse(home.matches(car.copy(spot = Spot(33.76, -84.39)), now))
        assertFalse(home.copy(enabled = false).matches(car, now))
        assertEquals(home, HomeLocation.from(home.json()))
        assertNull(HomeLocation.from("{\"lat\":0,\"lon\":0}"))
    }

    @Test fun activeAcCanMatchButManualChoicesAndCompletedRecordsStayInControl() {
        val p = Prefs(home = home, price = .2)
        val c = charge()
        val matched = c.matchHome(car, p, now)
        assertEquals(ChargerSource.HOME_GPS, matched.charger.source)
        assertEquals(ChargePlace.HOME, matched.charger.place)
        assertEquals(1.4336, matched.estimate(p)!!, .000001)
        assertEquals(c, c.matchHome(car.copy(charging = false), p, now))
        assertEquals(c, c.matchHome(car.copy(spotAt = null), p, now))
        val manual = History(charges = listOf(c)).withCharger(c.t0, SessionCharger()).charges.single()
        assertEquals(ChargerSource.MANUAL, manual.charger.source)
        assertEquals(manual, manual.matchHome(car, p, now))
        val commercial = c.copy(charger = SessionCharger(ChargePlace.COMMERCIAL, ChargerBrand.IONNA))
        assertEquals(commercial, commercial.matchHome(car, p, now))
        assertEquals(SessionCharger(), matched.copy(fast = true).matchHome(car, p, now).charger)
        val priced = matched.copy(price = FastPrice(FastUnit.KWH, .5), paid = 8.0)
        assertEquals(8.0, priced.matchHome(car, p, now).estimate(p)!!, .00001)
        assertEquals(matched.homePrice, matched.matchHome(car, p.copy(price = 1.0), now).homePrice)
        val unknown = c.matchHome(car, p.copy(price = 0.0), now)
        assertNull(unknown.estimate(Prefs(home = home)))
        assertNotNull(unknown.matchHome(car, p, now).homePrice)
    }

    @Test fun savedPackIsUsedForEnergyAndSurvivesSerializationAndCurrentPackChanges() {
        val c = charge().copy(samples = listOf(ChargeSample(now.minusSeconds(600).toEpochMilli(), 20, null), ChargeSample(now.toEpochMilli(), 30, 7.2)))
        val h = History(charges = listOf(c))
        val read = History.from(h.json())
        assertEquals(c, read.charges.single())
        assertEquals(6.4, c.energyPoints(h).last().second, .00001)
        assertEquals(c.energyPoints(h), read.resized(99.8).charges.single().energyPoints(read))
        assertEquals(c.kwh, h.resized(99.8).charges.single().kwh, .00001)
        assertTrue(c.copy(packKwh = null).energyPoints(h).isEmpty())
        assertTrue(h.withoutReadings().charges.single().energyPoints(h.withoutReadings()).isEmpty())
        val legacy = JSONObject(h.json()).also { it.getJSONArray("charges").getJSONArray(0).remove(12) }
        assertNull(History.from(legacy.toString()).charges.single().packKwh)
        val one = c.copy(samples = c.samples.take(1))
        assertEquals(1, one.energyPoints(History()).size)
        assertEquals(listOf(c), h.sessions(ChargeOrder.OLDEST))
    }

    @Test fun homePreferenceRoundTripsAndLegacyBrandsBecomeManual() {
        val settings = ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("home-test", 0)
        settings.edit().clear().commit()
        Prefs(home = home).save(settings)
        assertEquals(home, Prefs.from(settings, Region.US).home)
        val brand = JSONObject().put("place", "HOME").put("brand", "TESLA")
        assertEquals(ChargerSource.MANUAL, SessionCharger.from(brand).source)
        assertEquals(ChargerSource.UNSET, SessionCharger.from(null).source)
    }
}
