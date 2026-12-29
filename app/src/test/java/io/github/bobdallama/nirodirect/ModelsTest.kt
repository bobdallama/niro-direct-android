package io.github.bobdallama.nirodirect

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModelsTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val p = app.getSharedPreferences("settings", 0)

    @Test fun knowsTheCars() {
        mapOf("EV6" to Model.EV6, "EV 9" to Model.EV9, "2024 EV3 Wind" to Model.EV3, "NIRO EV" to Model.NIRO, "Niro" to Model.NIRO).forEach { (n, m) -> assertEquals(n, m, Model.of(n)) }
        listOf("SORENTO", "SOUL EV", "EV5", "EV60", "K5", "").forEach { assertNull(it, Model.of(it)) }
    }

    @Test fun neverElectricIfItSaysHybrid() {
        for (n in listOf("NIRO PLUG-IN HYBRID", "Sorento Hybrid", "NIRO PHEV", "Niro HEV")) { assertFalse(n, isElectric("4", "4", n)); assertFalse(n, isElectric("", "4", n)) }
        for (n in listOf("EV6", "EV9", "EV3", "NIRO EV")) { assertTrue(n, isElectric("", "4", n)); assertTrue(n, isElectric("4", "4", n)); assertFalse("Kia says otherwise", isElectric("1", "4", n)) }
    }

    @Test fun guessesTheBattery() {
        fun g(m: Model, y: Int, t: String) = CarKind(m, y, t).pack.kwh
        assertEquals(64.0, g(Model.NIRO, 2023, "Light"), 0.0); assertEquals(77.4, g(Model.EV6, 2022, "Wind"), 0.0); assertEquals(58.0, g(Model.EV6, 2023, "Light"), 0.0); assertEquals(84.0, g(Model.EV6, 2025, "GT-Line"), 0.0); assertEquals(63.0, g(Model.EV6, 2026, "LIGHT"), 0.0)
        assertEquals(84.0, g(Model.EV6, 2025, "Light Long Range"), 0.0); assertEquals(84.0, g(Model.EV6, 0, ""), 0.0); assertEquals(99.8, g(Model.EV9, 2024, "Land"), 0.0); assertEquals(76.1, g(Model.EV9, 2024, "Light"), 0.0); assertEquals(99.8, g(Model.EV9, 2024, "Light LR"), 0.0); assertEquals(81.4, g(Model.EV3, 2026, "Wind"), 0.0); assertEquals(58.3, g(Model.EV3, 2026, "Light"), 0.0)
        assertEquals("only what that year had", listOf(58.0, 77.4), CarKind(Model.EV6, 2023).packs.map { it.kwh }); assertEquals(4, CarKind(Model.EV6).packs.size); assertEquals("58 kWh, standard range", Pack(58.0, false).label)
    }

    @Test fun thePersonKnowsBetter() {
        CarLook.learn(p, listOf(Car(1, "Six", "", 2023, "Runway Red", Model.EV6, "Wind"))); var k = CarKind.of(p, 1); assertTrue(k.ask); assertEquals(77.4, k.pack.kwh, 0.0); assertEquals("the first car is still a Niro", Model.NIRO, CarKind.of(p, 0).model); assertFalse(CarKind.of(p, 0).ask)
        CarKind.pick(p, 1, Model.EV6, null); k = CarKind.of(p, 1); assertFalse("not again", k.ask); assertEquals(77.4, k.pack.kwh, 0.0)
        CarKind.pick(p, 1, Model.EV6, 58.0); assertEquals(58.0, CarKind.of(p, 1).pack.kwh, 0.0); CarLook.learn(p, listOf(Car(1, "Nine", "", 2024, "", Model.EV9))); k = CarKind.of(p, 1); assertEquals("another car", 99.8, k.pack.kwh, 0.0); assertTrue(k.ask)
        val look = CarLook.of(p, 1); assertEquals(R.drawable.car_ev9, look.picture); CarLook.color(p, 1, CarColor.GREEN); assertEquals("white only", CarColor.WHITE, CarLook.of(p, 1).color)
    }

    @Test fun theSizeChangesTimesAndHistory() {
        val now = Instant.now(); val c = demoCar(now).copy(charging = true, pluggedIn = true, chargeKw = 7.0, cable = 2, soc = 50, limitAc = 80); assertEquals("2 h 45 min left", c.timeLeft()); assertEquals("4 h 15 min left", c.copy(pack = 99.8).timeLeft())
        val h = History(pack = 99.8).plus(c.copy(updated = now.minusSeconds(3600 * 5), pack = 99.8)).plus(c.copy(soc = 60, updated = now, pack = 99.8)); assertEquals(9.98, h.charges.single().kwh, 0.001); assertEquals("saved session basis stays fixed",9.98, h.resized(76.1).charges.single().kwh, 0.001); assertEquals("legacy estimates can still be resized",7.61, h.copy(charges=h.charges.map { it.copy(packKwh=null) }).resized(76.1).charges.single().kwh,0.001); assertEquals(76.1, h.resized(76.1).pack, 0.0)
        CarLook.learn(p, listOf(Car(0, "Nine", "", 2024, "", Model.EV9))); HistoryFile.write(app, 0, h); assertEquals(99.8, HistoryFile.read(app, 0).pack, 0.0); assertTrue("99.8 kWh" in h.export(now))
    }
}
