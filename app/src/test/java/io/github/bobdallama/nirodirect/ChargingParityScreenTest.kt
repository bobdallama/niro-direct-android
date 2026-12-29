package io.github.bobdallama.nirodirect

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h1100dp-xhdpi")
class ChargingParityScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val now = Instant.parse("2026-12-29T17:00:00Z")
    private val t = now.toEpochMilli()
    private val active = Charge(t-900_000,t,40,44,2.56,1000,false,
        charger = SessionCharger(ChargePlace.HOME, source = ChargerSource.HOME_GPS),
        samples = listOf(ChargeSample(t-900_000,40,7.2),ChargeSample(t-600_000,41,7.1),ChargeSample(t-300_000,43,7.2),ChargeSample(t,44,7.0)),
        packKwh = 64.0)
    private val completed = (1..3).map { active.copy(t0=t-it*86_400_000,t1=t-it*86_400_000+600_000,from=20+it,to=40+it,samples=emptyList()) }
    private fun shot(name: String) {
        rule.waitForIdle()
        val view = rule.activity.window.decorView
        val b = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(b)) }
        File("build/shots").apply { mkdirs() }.resolve(name).outputStream().use { b.compress(Bitmap.CompressFormat.PNG,100,it) }
    }
    private fun back() { rule.onNodeWithText("‹ Back").performScrollTo().performClick() }

    @Test fun compactActiveChargeOpensLimitsSessionGraphsAndBatteryScreen() {
        var s by mutableStateOf(UiState(Screen.HOME, car=demoCar(now).copy(updated=now,charging=true,pluggedIn=true,soc=44,cable=2,chargeKw=7.2,odometer=1000,limitAc=80),
            history=History(charges=completed+active,log=listOf(Reading(t,44,80,1000,2,150,7.2))),prefs=Prefs(price=.14),notify=true))
        rule.setContent { NiroApp(s,Actions(pickLimits={ac,dc -> s=s.copy(pickAc=ac,pickDc=dc)}),dark=true) }
        rule.onNodeWithText("Charge").performScrollTo().performClick()
        rule.onNodeWithText("Estimated so far").assertExists()
        rule.onNodeWithText("21 to 41%", substring=true).assertExists()
        rule.onNodeWithText("22 to 42%", substring=true).assertExists()
        rule.onNodeWithText("23 to 43%", substring=true).assertDoesNotExist()
        rule.onNodeWithText("44%", substring=false).assertExists()
        shot("android-aligned-active-charge.png")
        rule.onNodeWithText("Charge limits").performScrollTo().performClick()
        rule.onNodeWithContentDescription("Lower Home charger (AC)").performScrollTo().performClick()
        assertNotNull(s.pickAc)
        back()
        rule.onNodeWithText("not saved",substring=true).assertExists()
        rule.onNodeWithText("Session details & rate").performScrollTo().performClick()
        rule.onNodeWithText("Charging graphs").performScrollTo().performClick()
        rule.onNodeWithContentDescription("Calculated battery energy chart:", substring=true).performScrollTo().assertIsDisplayed()
        shot("android-aligned-charging-graphs.png")
        rule.onNodeWithText("How to read these graphs").performScrollTo().performClick()
        rule.onNodeWithText("Reported: filled dots",substring=true).assertExists()
        rule.onNodeWithText("Done").performClick()
        back(); rule.onNodeWithText("Charging session").assertExists()
        back(); rule.onNodeWithText("Batteries and efficiency").performScrollTo().performClick()
        rule.onNodeWithText("The log").performScrollTo().assertExists()
        back(); rule.onNodeWithText("Charging settings").assertExists()
    }

    @Test fun idleChargeHasLimitsAndHomeSettingsCanBeChangedWithoutSendingACommand() {
        val home=HomeLocation(Spot(33.75,-84.39))
        var s by mutableStateOf(UiState(Screen.HOME, car=demoCar(now).copy(charging=false,pluggedIn=false),history=History(charges=completed),prefs=Prefs(home=home),notify=true))
        var carSaves=0;var phoneSaves=0;var commands=0
        rule.setContent { NiroApp(s,Actions(setPrefs={s=s.copy(prefs=it)},saveCarHome={carSaves++},savePhoneHome={phoneSaves++},run={commands++}),dark=false) }
        rule.onNodeWithText("Charge").performScrollTo().performClick()
        rule.onNodeWithText("Plug in to charge").assertExists()
        rule.onNodeWithContentDescription("Lower Home charger (AC)").assertExists()
        shot("android-aligned-idle-charge.png")
        rule.onNodeWithText("Charging settings").performScrollTo().performClick()
        rule.onNodeWithContentDescription("Home radius: 100 m").performScrollTo().performClick()
        rule.onNodeWithText("150 m",useUnmergedTree=true).performClick()
        assertEquals(150,s.prefs.home!!.radius)
        rule.onNodeWithText("Match Home charging").performScrollTo().performClick()
        assertFalse(s.prefs.home!!.enabled)
        rule.onNodeWithText("Save Home from car GPS").performScrollTo().performClick()
        rule.onNodeWithText("Save Home from phone GPS").performScrollTo().performClick()
        assertEquals(1,carSaves);assertEquals(1,phoneSaves);assertEquals(0,commands)
        rule.onNodeWithText("Home GPS").performScrollTo()
        shot("android-aligned-home-settings.png")
        rule.onNodeWithText("Remove Home").performScrollTo().performClick()
        assertNull(s.prefs.home)
        back(); rule.onNodeWithText("Batteries and efficiency").assertExists()
    }

    @Test fun oneReportedReadingRendersADotWithoutInventingAnEnergyGraph() {
        val c=active.copy(packKwh=null,samples=listOf(ChargeSample(t,44,7.0)))
        rule.setContent { NiroApp(UiState(Screen.HOME,car=demoCar(now).copy(charging=false),history=History(charges=listOf(c)),notify=true),Actions(),dark=false) }
        rule.onNodeWithText("Charge").performScrollTo().performClick()
        rule.onNodeWithText("40 to 44%",substring=true).performScrollTo().performClick()
        rule.onNodeWithText("Charging graphs").performScrollTo().performClick()
        rule.onNodeWithContentDescription("Battery level chart: 1",substring=true).assertExists()
        rule.onNodeWithContentDescription("Calculated battery energy chart:",substring=true).assertDoesNotExist()
        rule.onNodeWithText("Calculated energy graph unavailable",substring=true).assertExists()
    }
}
