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
@Config(sdk = [34],qualifiers = "w411dp-h1100dp-xhdpi")
class ChargeSessionsScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val start = Instant.parse("2026-12-28T16:00:00Z").toEpochMilli()
    private fun charge(offset: Long = 0) = Charge(start + offset,start + offset + 7_200_000,20,45,16.0,1000,false,
        samples = listOf(ChargeSample(start + offset,20,7.2),ChargeSample(start + offset + 2_400_000,30,7.2),ChargeSample(start + offset + 4_800_000,38,7.1),ChargeSample(start + offset + 7_200_000,45,6.8)))
    private fun shot(name: String) {
        rule.waitForIdle()
        val view = rule.activity.window.decorView
        val image = Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(image)) }
        File("build/shots").apply { mkdirs() }.resolve(name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) }
    }
    private fun history() {
        rule.onNodeWithText("Charge").performScrollTo().performClick()
        rule.onNodeWithText("View all sessions").performScrollTo().performClick()
    }
    private fun session() { history();rule.onNodeWithText("20 to 45%",substring = true).performScrollTo().performClick() }

    @Test fun pastAcSessionAcceptsRateAndReceiptAndShowsFeesDifference() {
        var h by mutableStateOf(History(charges = listOf(charge())))
        rule.setContent { NiroApp(UiState(Screen.HOME,car = demoCar(),history = h,notify = true),Actions(setChargeCost = { slot,id,p,paid -> assertEquals(0,slot);h = h.withChargeCost(id,p,paid) }),dark = true) }
        session()
        rule.onNodeWithText("Edit session cost").performScrollTo().performClick()
        rule.onNodeWithText("Rate ($/kWh)").performScrollTo().performTextReplacement("0.5")
        rule.onNodeWithText("Session fee ($, optional)").performScrollTo().performTextReplacement("1")
        rule.onNodeWithText("Billed kWh from receipt (optional)").performScrollTo().performTextReplacement("18")
        rule.onNodeWithText("Receipt total ($, optional)").performScrollTo().performTextReplacement("11.96")
        rule.onNodeWithText("Save session cost").performScrollTo().performClick()
        assertEquals(2.96,h.charges.single().feesDifference(Prefs())!!,.00001)
        rule.onNodeWithText("Taxes and other fees").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("$2.96").assertExists()
        shot("android-beta4-session-cost.png")
    }

    @Test fun aLowerReceiptShowsDiscountRatherThanNegativeTax() {
        val c = charge().copy(price = FastPrice(FastUnit.KWH,.5,1.0),paid = 7.0)
        rule.setContent { NiroApp(UiState(Screen.HOME,car = demoCar(),history = History(charges = listOf(c)),notify = true),Actions(),dark = false) }
        session()
        rule.onNodeWithText("Discount / adjustment").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("−$1.00").assertExists()
        rule.onNodeWithText("Taxes and other fees",substring = false).assertDoesNotExist()
    }

    @Test fun chargerBrandCanBeSavedOrCustomNamedAndCancelledWithoutSaving() {
        var h by mutableStateOf(History(charges = listOf(charge())))
        var writes = 0
        rule.setContent { NiroApp(UiState(Screen.HOME,car = demoCar(),history = h,notify = true),Actions(setSessionCharger = { slot,id,charger -> assertEquals(0,slot);writes++;h = h.withCharger(id,charger) }),dark = false) }
        session()
        rule.onNodeWithText("Set charger").performScrollTo().performClick()
        rule.onNodeWithContentDescription("Charging location: Commercial").performScrollTo().performClick()
        rule.onNodeWithContentDescription("Charger brand: Not specified").performScrollTo().performClick()
        rule.onNodeWithText("IONNA").performScrollTo().performClick()
        rule.onNodeWithText("Save charger").performScrollTo().performClick()
        assertEquals(SessionCharger(ChargePlace.COMMERCIAL,ChargerBrand.IONNA),h.charges.single().charger)
        assertEquals(1,writes)
        rule.onNodeWithText("Edit charger").performScrollTo().performClick()
        rule.onNodeWithContentDescription("Charger brand: IONNA").performScrollTo().performClick()
        rule.onNodeWithText("Other",useUnmergedTree = true).performScrollTo().performClick()
        rule.onNodeWithText("Other charger brand").performScrollTo().performTextReplacement("x".repeat(49))
        rule.onNodeWithText("Save charger").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText("Other charger brand").performScrollTo().performTextReplacement("My local charger")
        rule.onNodeWithText("Cancel").performScrollTo().performClick()
        assertEquals(1,writes)
        assertEquals(ChargerBrand.IONNA,h.charges.single().charger.brand)
        rule.onNodeWithText("Saved charger").performScrollTo()
        shot("android-beta4-charger-brand.png")
    }

    @Test fun historyCanSortByBrandAndFilterHomeAndCommercial() {
        val a = charge().copy(charger = SessionCharger(ChargePlace.HOME,ChargerBrand.TESLA))
        val b = charge(86_400_000).copy(from = 30,to = 50,charger = SessionCharger(ChargePlace.COMMERCIAL,ChargerBrand.IONNA))
        rule.setContent { NiroApp(UiState(Screen.HOME,car = demoCar(),history = History(charges = listOf(a,b)),notify = true),Actions(),dark = true) }
        history()
        rule.onNodeWithContentDescription("Sort sessions: Charger brand").performScrollTo().performClick().assertIsSelected()
        rule.onNodeWithContentDescription("Show location: All locations").performScrollTo().performClick()
        rule.onNodeWithText("Home",useUnmergedTree = true).performClick()
        rule.onNodeWithText("20 to 45%",substring = true).assertExists()
        rule.onNodeWithText("30 to 50%",substring = true).assertDoesNotExist()
        rule.onNodeWithContentDescription("Show brand: All brands").performScrollTo().performClick()
        rule.onNodeWithText("Tesla",useUnmergedTree = true).performClick()
        rule.onNodeWithText("20 to 45%",substring = true).assertExists()
        shot("android-beta4-brand-filter.png")
    }

    @Test fun chartsShowRealObservationsAndLegacySummaryHasNoInventedCurve() {
        var h by mutableStateOf(History(charges = listOf(charge())))
        rule.setContent { NiroApp(UiState(Screen.HOME,car = demoCar(),history = h,notify = true),Actions(),dark = false) }
        session()
        rule.onNodeWithText("Charging graphs").performScrollTo().performClick()
        rule.onNodeWithContentDescription("Battery level chart:",substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithContentDescription("Reported charging power chart:",substring = true).performScrollTo().assertIsDisplayed().performTouchInput { click(center) }
        shot("android-beta4-session-graphs.png")
        rule.runOnIdle { h = h.copy(charges = h.charges.map { it.copy(samples = emptyList()) }) }
        rule.onNodeWithText("No graph data available",substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithContentDescription("Reported charging power chart:",substring = true).assertDoesNotExist()
    }
}
