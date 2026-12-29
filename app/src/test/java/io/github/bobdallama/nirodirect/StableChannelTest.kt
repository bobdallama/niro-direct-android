package io.github.bobdallama.nirodirect

import android.app.Application
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StableChannelTest {
    @Test fun stableBuildPausesSavedBetaWalkAwayConfigurationBeforeAnyApiAccess() {
        assumeFalse(BuildConfig.BETA_FEATURES)
        assertEquals("1.8.1", BuildConfig.VERSION_NAME)
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = app.getSharedPreferences("settings", 0)
        val store = MemoryStore().apply {
            set(Keys.USER, "test@example.invalid"); set(Keys.REGION, "US")
            set(Keys.CARS, """[{"slot":0,"id":"TEST-CAR","listed":true}]""")
        }
        val saved = WalkAwaySetting(true,0,"00:11:22:33:44:55","Car Bluetooth", WalkAway.identity(store,0)!!)
        saved.save(prefs)
        assertFalse(WalkAway.setting(app).on)
        assertFalse(WalkAway.supported(app))
        assertTrue("Saved setup stays available to a future beta", WalkAwaySetting.load(prefs).on)
        WalkAway.cycle.reset(); WalkAway.cycle.appeared()
        val attempt = WalkAway.cycle.disappeared(saved, SystemClock.elapsedRealtime())!!
        ShadowSystemClock.advanceBy(Duration.ofSeconds(60))
        var constructed = false
        WalkAway.run(app,attempt.key,store,{ true }) { constructed=true; throw AssertionError("Stable must not initialize an auto-lock API") }
        assertFalse(constructed)
    }
}
