package io.github.bobdallama.nirodirect

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Looper
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WalkAwayServiceTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val prefs = app.getSharedPreferences("settings", 0)
    @Before fun setup() {
        WalkAway.cycle.reset(); prefs.edit().clear().commit()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
    }
    private fun attempt(): WalkAwayCycle.Attempt {
        val set = WalkAwaySetting(true, 0, "00:11:22:33:44:55", "Test Bluetooth", "fake", "Test car", LockDelay.FIVE_MINUTES)
        set.save(prefs); WalkAway.cycle.appeared()
        return WalkAway.cycle.disappeared(set, SystemClock.elapsedRealtime())!!
    }
    private fun intent(t: WalkAwayCycle.Attempt) = Intent(app, WalkAwayService::class.java).putExtra(WalkAway.TOKEN, t.key)
    @Test fun longerDelayDoesNotUseTheThreeMinuteServiceType() {
        val info = app.packageManager.getServiceInfo(ComponentName(app, WalkAwayService::class.java), 0)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE, info.foregroundServiceType)
        val t = attempt(); val controller = Robolectric.buildService(WalkAwayService::class.java).create()
        try {
            controller.get().onStartCommand(intent(t), 0, 1)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(3))
            assertNotNull("five-minute delay must not be cut short at three minutes", WalkAway.cycle.get(t.key))
            assertFalse(WalkAway.cycle.get(t.key)!!.sent)
        } finally { controller.destroy() }
        assertNull("destroying the service revokes its pending command", WalkAway.cycle.get(t.key))
    }
    @Test fun serviceHasAFiniteDeadlineEvenForFiveMinutes() {
        val t = attempt(); val controller = Robolectric.buildService(WalkAwayService::class.java).create()
        try {
            controller.get().onStartCommand(intent(t), 0, 1)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(8))
            assertNull("five-minute wait plus three minutes to contact Kia is the hard stop", WalkAway.cycle.get(t.key))
        } finally { controller.destroy() }
    }
    @Test fun permissionRevocationBeforeServiceStartsCancels() {
        val t = attempt(); shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        val controller = Robolectric.buildService(WalkAwayService::class.java).create()
        try {
            controller.get().onStartCommand(intent(t), 0, 1)
            assertNull(WalkAway.cycle.get(t.key)); assertFalse(t.sent)
        } finally { controller.destroy() }
    }
}
