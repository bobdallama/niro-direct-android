package io.github.bobdallama.nirodirect

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LowRateTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val utc = ZoneOffset.UTC
    private val night = Rates(true, 23, 7, 0.05, 0.15)
    private fun t(s: String): Instant = Instant.parse("2026-12-${s}:00Z")
    private fun charge(a: String, b: String, kwh: Double, fast: Boolean = false) = Charge(t(a).toEpochMilli(), t(b).toEpochMilli(), 20, 80, kwh, 1, fast)

    @Test fun knowsWhenTheLowRateIsOn() {
        assertEquals(listOf(true, true, true, false, false), listOf("10T23:00", "10T02:00", "10T06:59", "10T07:00", "10T22:59").map { night.lowAt(t(it), utc) })
        val day = Rates(true, 10, 15); assertEquals(listOf(false, true, false), listOf("10T09:59", "10T10:00", "10T15:00").map { day.lowAt(t(it), utc) })
        assertEquals(8, night.hours); assertEquals(5, day.hours); assertEquals("11 PM to 7 AM", night.text()); assertEquals("12 AM to 12 PM", Rates(true, 0, 12).text())
    }

    @Test fun clockChangesKeepTheHours() {
        val zone = ZoneId.of("America/New_York"); fun at(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant()
        assertTrue(night.lowAt(at("2026-03-08T06:30"), zone)); assertFalse(night.lowAt(at("2026-03-08T07:30"), zone)); assertTrue(night.lowAt(at("2026-11-01T06:30"), zone)); assertFalse(night.lowAt(at("2026-11-01T07:30"), zone))
    }

    @Test fun howMuchOfAChargeWasCheap() {
        fun share(c: Charge, k: HomeCharger = HomeCharger.LEVEL_2) = night.share(c, k, utc)
        assertEquals("could have waited", 1.0, share(charge("10T18:00", "11T08:00", 40.0)), 0.001)
        assertEquals("slow charger, 8 of 14 hours", 8 / 14.0, share(charge("10T18:00", "11T08:00", 16.8), HomeCharger.LEVEL_1), 0.001)
        assertEquals("daytime", 0.0, share(charge("10T12:00", "10T16:00", 20.0)), 0.0); assertEquals("off", 0.0, night.copy(on = false).share(charge("10T23:30", "11T02:00", 10.0), HomeCharger.LEVEL_2, utc), 0.0)
        assertEquals("several nights", 1.0, share(charge("10T12:00", "13T12:00", 50.0)), 0.001)
    }

    @Test fun costs() {
        val p = Prefs(price = 0.15, lowOn = true, lowPrice = 0.05); val cheap = charge("10T22:00", "11T08:00", 20.0); val day = charge("12T12:00", "12T16:00", 20.0)
        assertEquals(20 * 0.05 * 1.12, cheap.cost(p, utc), 1e-9); assertEquals(20 * 0.15 * 1.12, day.cost(p, utc), 1e-9); assertEquals("off", 20 * 0.15 * 1.12, cheap.cost(p.copy(lowOn = false), utc), 1e-9)
        assertEquals("no low price entered", 20 * 0.15 * 1.12, cheap.cost(p.copy(lowPrice = 0.0), utc), 1e-9); assertEquals(0.0, charge("10T22:00", "11T08:00", 20.0, fast = true).cost(p, utc), 0.0)
        assertEquals("40 kWh · $4.48", History(listOf(cheap, day)).month(YearMonth.of(2026, 12), p, utc))
    }

    @Test fun everyPlanInTheListWorks() {
        val all = Plans.load(app); assertEquals(133, all.size); assertEquals(53, Plans.companies(all, "").size)
        for (p in all) { for (m in 1..12) { val r = p.rates(true, m); assertTrue(p.name, r.low > 0 && r.low < r.regular && r.hours in 1..23); p.notes(m) }; assertEquals(p, Plan.saved(p.json())) }
        assertEquals(listOf("Xcel Energy (Colorado)", "Xcel Energy (Minnesota)"), Plans.companies(all, "XCEL energy")); assertEquals(listOf("PG&E (Pacific Gas & Electric)"), Plans.companies(all, "pge ")); assertTrue(Plans.companies(all, "nowhere").isEmpty())
    }

    @Test fun plansFollowTheSeason() {
        val p = Prefs(price = 0.3, plan = Plans.load(app).first { it.company.startsWith("APS") }, lowOn = true)
        assertEquals("10 AM to 3 PM", p.rates(LocalDate.of(2026, 1, 5)).text()); assertEquals("11 PM to 5 AM", p.rates(LocalDate.of(2026, 7, 5)).text()); assertEquals(0.1533, p.rates(LocalDate.of(2026, 7, 5)).regular, 1e-9)
        val h = p.byHand(); assertNull(h.plan); assertEquals(p.rates(), h.rates()); assertEquals("February 2026", p.plan!!.since())
    }

    @Test fun settingsAreKept() {
        val s = app.getSharedPreferences("settings", 0); assertEquals(Rates(), Prefs.from(s, Region.US).rates())
        val p = Prefs(price = 0.1533, lowOn = true, lowFrom = 21, lowTo = 6, lowPrice = 0.057, plan = Plans.load(app)[3], charger = HomeCharger.LEVEL_1); p.save(s); assertEquals(p, Prefs.from(s, Region.US)); p.byHand().save(s); assertNull(Prefs.from(s, Region.US).plan)
        s.edit().putString("plan", "{\"u\":\"x\",\"n\":\"y\",\"d\":\"2025-01\",\"m\":\"000000000009\",\"v\":[[23,7,5,9]]}").commit(); assertNull("a damaged plan is dropped", Prefs.from(s, Region.US).plan)
    }

    @Test fun timeToTheLimit() {
        val car = demoCar().copy(soc = 50, limitAc = 80); assertEquals("About 2.5 hours, fits" to true, Prefs(lowOn = true).chargeTime(car)); assertEquals("About 16 hours, too long" to false, Prefs(lowOn = true, charger = HomeCharger.LEVEL_1).chargeTime(car))
        assertEquals("About 35 min, fits" to true, Prefs(lowOn = true).chargeTime(car.copy(soc = 74))); assertNull(Prefs().chargeTime(car.copy(soc = 80))); assertNull(Prefs().chargeTime(car.copy(limitAc = null)))
    }
}
