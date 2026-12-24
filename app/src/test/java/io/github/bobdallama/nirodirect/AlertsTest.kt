package io.github.bobdallama.nirodirect

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.job.JobScheduler
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AlertsTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val jobs = app.getSystemService(JobScheduler::class.java)
    private val start = Instant.parse("2026-12-01T12:00:00Z")
    private val plugged = demoCar(start).copy(pluggedIn = true, charging = true, soc = 60, updated = start)
    private val parked = demoCar(start).copy(updated = start)

    @Before fun allow() { shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS); Alert.entries.forEach { Alerts.set(app, it, true) } }

    private fun look(minutes: Long, car: CarStatus, quiet: Boolean = false, slot: Int = 0) = Alerts.look(app, slot, "Blue", car, quiet, start.plusSeconds(minutes * 60))
    private fun titles() = manager.activeNotifications.map { it.notification.extras.getString(Notification.EXTRA_TITLE) }
    private fun shown() = titles().also { manager.cancelAll() }

    @Test fun chargingFinished() {
        look(0, plugged); look(30, plugged.copy(soc = 72)); assertTrue(shown().isEmpty())
        look(60, plugged.copy(soc = 80, charging = false)); assertEquals(listOf("Blue: charging finished"), shown())
        look(90, plugged.copy(soc = 80, charging = false)); assertTrue("once", shown().isEmpty())
    }

    @Test fun chargingStoppedEarly() { look(0, plugged); look(30, plugged.copy(charging = false)); assertEquals(listOf("Blue: charging stopped"), shown()) }
    @Test fun unpluggingSaysNothing() { look(0, plugged); look(30, plugged.copy(charging = false, pluggedIn = false)); assertTrue(shown().isEmpty()) }
    @Test fun chargeBetweenTwoLooks() { look(0, plugged.copy(charging = false, soc = 70)); look(30, plugged.copy(charging = false, soc = 80)); assertEquals(listOf("Blue: charging finished"), shown()) }

    @Test fun missingBatteryIsNotTheEndOfCharging() {
        look(0, plugged); look(30, plugged.copy(soc = null, charging = false, pluggedIn = false)); assertTrue(shown().isEmpty())
        look(60, plugged.copy(soc = 80, charging = false)); assertEquals("still remembered", listOf("Blue: charging finished"), shown())
    }

    @Test fun nothingWhileTheAppShowsIt() {
        look(0, plugged); look(30, plugged.copy(charging = false), quiet = true); look(60, plugged.copy(charging = false)); assertTrue(shown().isEmpty())
    }

    @Test fun leftUnlocked() {
        val open = parked.copy(locked = false); look(0, parked); look(5, open.copy(updated = start.plusSeconds(240))); look(20, open); assertTrue(shown().isEmpty())
        look(35, open); assertEquals(listOf("Blue may be unlocked"), shown()); look(65, open); assertTrue("once", shown().isEmpty())
        look(95, open.copy(odometer = 20155)); assertEquals("again after a drive", 1, shown().size)
        look(125, parked); look(130, open); look(160, open); assertEquals("again after a lock", 1, shown().size)
    }

    @Test fun drivingIsNotLeftUnlocked() {
        val drive = parked.copy(locked = false, inUse = true); look(0, drive); look(60, drive); assertTrue(shown().isEmpty())
        look(65, drive.copy(inUse = false)); assertTrue("just parked, even if the data time is hours off", shown().isEmpty())
        look(95, drive.copy(inUse = false)); assertEquals(1, shown().size)
    }

    @Test fun lockingTakesTheAlertAway() {
        look(0, parked.copy(locked = false)); look(30, parked.copy(locked = false)); assertEquals(1, titles().size)
        val n = manager.activeNotifications.single().notification; val lock = shadowOf(n.actions.single().actionIntent).savedIntent
        assertEquals("only opens the app", MainActivity::class.java.name, lock.component!!.className); assertEquals("LOCK", lock.getStringExtra(Widgets.COMMAND))
        look(31, parked, quiet = true); assertTrue(titles().isEmpty())
    }

    @Test fun unknownLockSaysNothing() { look(0, parked.copy(locked = null)); look(60, parked.copy(locked = null)); assertTrue(shown().isEmpty()) }

    @Test fun low12v() {
        look(0, parked); look(30, parked.copy(battery12v = 50)); assertTrue(shown().isEmpty())
        look(60, parked.copy(battery12v = 49)); assertEquals(listOf("Blue: 12V battery is low"), titles()); look(90, parked.copy(battery12v = 40)); assertEquals(1, shown().size)
        look(120, parked.copy(battery12v = 41)); look(150, parked.copy(battery12v = 55)); look(180, parked.copy(battery12v = null)); look(210, parked.copy(battery12v = 45)); assertTrue("once until it has recovered", shown().isEmpty())
        look(240, parked.copy(battery12v = 80)); look(270, parked.copy(battery12v = 45)); assertEquals("again later", 1, titles().size); look(300, parked.copy(battery12v = 70)); assertTrue("goes away", titles().isEmpty())
    }
    @Test fun low12vSeenInTheApp() { look(0, parked.copy(battery12v = 45), quiet = true); look(30, parked.copy(battery12v = 45)); assertTrue(shown().isEmpty()) }
    @Test fun no12vLevelIsNotLow() { look(0, parked.copy(battery12v = 0)); look(30, parked.copy(battery12v = null)); assertTrue(shown().isEmpty()); assertNull(parked.copy(battery12v = 0).low12v()); assertEquals("", null.warning12v()) }
    @Test fun low12vCanBeTurnedOnLater() { Alerts.set(app, Alert.LOW_12V, false); look(0, parked.copy(battery12v = 45)); assertTrue(shown().isEmpty()); Alerts.set(app, Alert.LOW_12V, true); look(30, parked.copy(battery12v = 45)); assertEquals(1, shown().size) }

    @Test fun anOldBatteryLevelSaysNothing() { look(0, plugged); look(30, plugged.copy(charging = false, batteryAt = start.minusSeconds(7200))); assertTrue(shown().isEmpty()) }

    @Test fun offMeansOff() {
        Alert.entries.forEach { Alerts.set(app, it, false) }; look(0, plugged.copy(locked = false)); look(60, plugged.copy(locked = false, charging = false)); assertTrue(shown().isEmpty())
        Alerts.set(app, Alert.CHARGED, true); look(90, plugged.copy(locked = false)); look(120, plugged.copy(locked = false, charging = false)); assertEquals(listOf("Blue: charging stopped"), shown())
    }

    @Test fun carsAreKeptApart() { look(0, plugged); look(0, plugged.copy(charging = false), slot = 1); look(30, plugged, slot = 0); look(30, plugged.copy(charging = false), slot = 1); assertTrue(shown().isEmpty()) }

    @Test fun checksWithoutAWidgetOnlyWhileSignedIn() {
        assertTrue(jobs.allPendingJobs.isEmpty())
        Widgets.save(app, "Blue", parked); assertEquals(listOf(2), jobs.allPendingJobs.map { it.id })
        Widgets.signedOut(app); assertTrue(jobs.allPendingJobs.isEmpty())
        Widgets.save(app, "Blue", parked); Alert.entries.forEach { Alerts.set(app, it, false) }; assertTrue(jobs.allPendingJobs.isEmpty())
    }

    @Test fun readsEveryCarAndSaysWhenItHasToStop() {
        val read = mutableListOf<Int>(); var refuse = false
        val none = java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(KiaService::class.java)) { _, m, _ -> throw AssertionError("alerts called ${m.name}") } as KiaService
        val api = object : KiaService by none {
            override val hasLogin = true
            override val carName get() = cars[slot].name
            override val cars = listOf(Car(0, "Blue", ""), Car(1, "Work", ""))
            override var slot = 0
            override fun use(slot: Int) { this.slot = slot }
            override fun status(): CarStatus { if (refuse) throw KiaException("no"); read += slot; return parked }
        }
        Widgets.save(app, "Blue", parked); Widgets.load(app, api); assertEquals(listOf(0, 1), read)
        refuse = true; repeat(2) { Widgets.load(app, api) }; assertTrue(titles().isEmpty()); Widgets.load(app, api); assertEquals(listOf("Car alerts are paused"), titles())
    }

    @Test fun switchedOnIsRead() {
        for (k in listOf("engine", "ign3")) assertTrue(parseCanada(JSONObject("""{"$k":true}"""), null, null).inUse)
        assertFalse(parseCanada(JSONObject("""{"engine":false}"""), null, null).inUse)
        assertTrue(parseStatus(JSONObject("""{"payload":{"vehicleInfoList":[{"lastVehicleInfo":{"vehicleStatusRpt":{"vehicleStatus":{"engine":true}}}}]}}""")).inUse)
    }
}
