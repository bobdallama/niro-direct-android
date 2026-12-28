package io.github.bobdallama.nirodirect

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h1100dp-xhdpi")
class WalkAwayScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private fun shot(name: String) {
        rule.waitForIdle()
        val view = rule.activity.window.decorView
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(picture)) }
        File("build/shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun open(v: WalkAwayView, a: Actions, dark: Boolean) {
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar().copy(locked = true), cars = listOf(Car(0, "Blue Niro", "2022 Niro EV")), carName = "Blue Niro", notify = true, walkAway = v), a, dark = dark) }
        rule.onNodeWithText("Lock").performScrollTo().performClick()
    }
    @Test fun setupIsAnExplicitAction() {
        var setups = 0
        open(WalkAwayView(), Actions(setupWalkAway = { setups++ }), true)
        rule.onNodeWithText("Take your keys", substring = true).assertExists()
        shot("walk_away_off")
        rule.onNodeWithText("Set up walk-away lock").performScrollTo().performClick()
        assertEquals(1, setups)
    }
    @Test fun enabledNamesTheBoundCarAndCanBeDisabled() {
        var off = 0
        open(WalkAwayView(WalkAwaySetting(true, 0, "00:11:22:33:44:55", "Niro Bluetooth", "fake"), last = "Blue Niro: locked. Kia confirmed the command."), Actions(disableWalkAway = { off++ }), false)
        rule.onNodeWithText("Niro Bluetooth").assertExists()
        shot("walk_away_on")
        rule.onNodeWithText("Turn off walk-away lock").performScrollTo().performClick()
        assertEquals(1, off)
    }
    @Test fun unsupportedPhonesKeepManualLock() {
        open(WalkAwayView(supported = false), Actions(), true)
        rule.onNodeWithText("Walk-away lock needs Android 12", substring = true).assertExists()
        rule.onNodeWithText("Set up walk-away lock").assertDoesNotExist()
    }
    @Test fun delayChoicesWrapAndCanBeChanged() {
        var selected by mutableStateOf(LockDelay.MINUTE)
        rule.setContent {
            NiroApp(UiState(Screen.HOME, car = demoCar(), cars = listOf(Car(0, "Blue Niro", "2022 Niro EV")), notify = true, walkAway = WalkAwayView(WalkAwaySetting(delay = selected))), Actions(setLockDelay = { selected = it }), dark = true)
        }
        rule.onNodeWithText("Lock").performScrollTo().performClick()
        rule.onNodeWithContentDescription("Auto-lock delay: 1 minute").assertIsSelected()
        LockDelay.entries.filter { it != LockDelay.CUSTOM }.forEach { delay ->
            rule.onNodeWithContentDescription("Auto-lock delay: ${delay.label}").performScrollTo().assertIsDisplayed().performClick()
            assertEquals(delay, selected)
            rule.onNodeWithContentDescription("Auto-lock delay: ${delay.label}").assertIsSelected()
        }
        shot("beta2_lock_delays")
    }
    @Test fun abrpIsNextToGoogleAndWazeAndCanBeSaved() {
        var prefs by mutableStateOf(Prefs())
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true, prefs = prefs), Actions(setPrefs = { prefs = it }), dark = true) }
        rule.onNodeWithText("More").performScrollTo().performClick()
        rule.onNodeWithContentDescription("Maps app: Google Maps").performScrollTo().assertIsDisplayed()
        rule.onNodeWithContentDescription("Maps app: Waze").performScrollTo().assertIsDisplayed()
        rule.onNodeWithContentDescription("Maps app: ABRP").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(MapsApp.ABRP, prefs.maps)
        rule.onNodeWithContentDescription("Maps app: ABRP").assertIsSelected()
        shot("beta2_abrp_maps")
    }

    @Test fun customDelayValidatesInputAndSavesOnlyOnConfirmation() {
        var setting by mutableStateOf(WalkAwaySetting())
        rule.setContent {
            NiroApp(UiState(Screen.HOME, car = demoCar(), cars = listOf(Car(0, "Blue Niro", "2022 Niro EV")), notify = true, walkAway = WalkAwayView(setting)),
                Actions(setLockDelay = { setting = setting.copy(delay = it) }, setCustomLockDelay = { setting = setting.copy(delay = LockDelay.CUSTOM, customSeconds = it) }), dark = true)
        }
        rule.onNodeWithText("Lock").performScrollTo().performClick()
        rule.onNodeWithContentDescription("Auto-lock delay: Custom").performScrollTo().performClick()
        assertEquals(LockDelay.MINUTE, setting.delay)
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(LockDelay.MINUTE, setting.delay)
        rule.onNodeWithContentDescription("Auto-lock delay: Custom").performClick()
        listOf("", "0", "1801").forEach { invalid ->
            rule.onNodeWithText("Delay in seconds").performTextReplacement(invalid)
            rule.onNodeWithText("Save delay").assertIsNotEnabled()
        }
        rule.onNodeWithText("Delay in seconds").performTextReplacement("90")
        rule.onNodeWithText("Save delay").assertIsEnabled().performClick()
        assertEquals(LockDelay.CUSTOM, setting.delay); assertEquals(90, setting.waitSeconds)
        rule.onNodeWithText("Custom delay: 1 min 30 s").assertExists()
        shot("beta2_custom_delay")
    }

}
