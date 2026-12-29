package io.github.bobdallama.nirodirect

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import java.io.File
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
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h1100dp-xhdpi")
class ChargeCostsScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val now = Instant.parse("2026-12-28T18:00:00Z")
    private val car = demoCar().copy(updated = now, soc = 40, charging = true, pluggedIn = true, cable = 1,
        chargeKw = 50.0, odometer = 1000, batteryAt = null, limitDc = 80, minutesLeft = 20, spot = Spot(40.5, -75.25))
    private fun shot(name: String, dialog: Boolean = false) {
        rule.waitForIdle()
        val view = if (dialog) WindowInspector.getGlobalWindowViews().last() else rule.activity.window.decorView
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(picture)) }
        File("build/shots").apply { mkdirs() }.resolve(name).outputStream().use { picture.compress(Bitmap.CompressFormat.PNG,100,it) }
    }
    private fun history() = History().plus(car.copy(updated = now.minusSeconds(600), soc = 30)).plus(car)

    @Test fun rateIsValidatedStagedAndSavedPerSession() {
        var h by mutableStateOf(history())
        var writes = 0
        rule.setContent { NiroApp(UiState(Screen.HOME, car = car, history = h, notify = true), Actions(setChargeCost = { _, id, p, paid -> h = h.withChargeCost(id,p,paid); writes++ }), dark = true) }
        rule.onNodeWithText("Charge").performScrollTo().performClick()
        rule.onNodeWithText("Session details & rate").performScrollTo().performClick()
        rule.onNodeWithText("Edit session cost").performScrollTo().performClick()
        rule.onNodeWithText("Save session cost").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText("Rate ($/kWh)").performScrollTo().performTextReplacement("-1")
        rule.onNodeWithText("Save session cost").assertIsNotEnabled()
        rule.onNodeWithText("Rate ($/kWh)").performTextReplacement("0.5")
        rule.onNodeWithText("Session fee ($, optional)").performTextReplacement("1")
        assertEquals(0, writes)
        shot("android-fast-charge-rate.png")
        rule.onNodeWithText("Save session cost").performScrollTo().performClick()
        assertEquals(1, writes)
        assertEquals(FastPrice(FastUnit.KWH,.5,1.0),h.charges.single().price)
        rule.onNodeWithText("‹ Back").performScrollTo().performClick()
        rule.onNodeWithText("$4.20").assertExists()
        rule.onNodeWithText("Estimated total at 80%").assertExists()
        rule.onAllNodesWithText("Charge").onFirst().performScrollTo()
        shot("android-fast-charge-estimate.png")
    }

    @Test fun aHistoryRowOpensDetailsAndReceiptUpdatesMonthlyCost() {
        var h by mutableStateOf(history())
        rule.setContent { NiroApp(UiState(Screen.HOME, car = car.copy(charging = false), history = h, notify = true),
            Actions(setChargeCost = { _, id, p, paid -> h = h.withChargeCost(id,p,paid) }), dark = false) }
        rule.onNodeWithText("Charge").performScrollTo().performClick()
        rule.onNodeWithText("View all sessions").performScrollTo().performClick()
        rule.onNodeWithText("30 to 40%",substring = true).performScrollTo().performClick()
        rule.onNodeWithText("Charging session").assertExists()
        rule.onNodeWithText("Energy added to battery").assertExists()
        rule.onNodeWithText("Highest reported power").assertExists()
        rule.onNodeWithText("Edit session cost").performScrollTo().performClick()
        rule.onNodeWithText("Receipt total ($, optional)").performScrollTo().performTextReplacement("7.25")
        rule.onNodeWithText("Save session cost").performScrollTo().assertIsEnabled().performClick()
        assertEquals(7.25,h.charges.single().paid!!,.001)
        rule.onNodeWithText("Receipt total (entered)").assertExists()
        rule.onNodeWithText("$7.25").assertExists()
        rule.onNodeWithText("Charging session").performScrollTo()
        shot("android-charging-session.png")
    }

    @Test fun findingAChargerWaitsForProviderChoiceAndUsesCarCoordinates() {
        var link = ""
        rule.setContent { NiroApp(UiState(Screen.HOME, car = car.copy(charging = false), notify = true), Actions(openLink = { link = it }), dark = true) }
        rule.onNodeWithText("Charge").performScrollTo().performClick()
        rule.onNodeWithText("Find a charger").performScrollTo().performClick()
        assertEquals("",link)
        shot("android-find-a-charger.png", dialog = true)
        rule.onNodeWithText("PlugShare").performClick()
        assertEquals(ChargerMap.PLUGSHARE.link(car.spot),link)
    }

    @Test fun demoChargerSearchNeverSendsTheMadeUpLocation() {
        var link = ""
        rule.setContent { NiroApp(UiState(Screen.HOME, demo = true, car = car.copy(charging = false), notify = true), Actions(openLink = { link = it }), dark = false) }
        rule.onNodeWithText("Charge").performScrollTo().performClick()
        rule.onNodeWithText("Find a charger").performScrollTo().performClick()
        rule.onNodeWithText("Google Maps").performClick()
        assertEquals(ChargerMap.GOOGLE.link(null),link)
    }
}
