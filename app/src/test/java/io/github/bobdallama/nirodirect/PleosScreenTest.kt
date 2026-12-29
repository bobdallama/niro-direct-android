package io.github.bobdallama.nirodirect

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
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
@Config(sdk=[34],qualifiers="w411dp-h1100dp-xhdpi")
class PleosScreenTest {
    @get:Rule val rule=createAndroidComposeRule<ComponentActivity>()
    private fun shot(name:String) {
        rule.waitForIdle();val v=rule.activity.window.decorView
        val b=Bitmap.createBitmap(v.width,v.height,Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(Canvas(b)) }
        File("build/shots").apply { mkdirs() }.resolve(name).outputStream().use { b.compress(Bitmap.CompressFormat.PNG,100,it) }
    }
    @Test fun stableScreenKeepsSavedUkModePausedWithoutKeyEntryOrStatusRequests() {
        org.junit.Assume.assumeFalse(BuildConfig.BETA_FEATURES)
        rule.setContent { NiroApp(UiState(Screen.PLEOS,connection=AccountConnection.PLEOS),Actions(),dark=false) }
        rule.onNodeWithText("Use a beta build",substring=true).assertExists()
        rule.onNodeWithText("Pleos Client Secret").assertDoesNotExist()
        rule.onNodeWithText("Refresh status").assertDoesNotExist()
        rule.onNodeWithText("Account region / connection").assertExists()
    }

    @Test fun onboardingOffersBothConnectionsAndNeverSendsALegacyCommand() {
        assumeTrue(BuildConfig.BETA_FEATURES)
        var picked:AccountConnection?=null;var commands=0
        rule.setContent { NiroApp(UiState(Screen.CONNECTION),Actions(chooseConnection={picked=it},run={commands++}),dark=true) }
        rule.onNodeWithText("US / Canada — Kia sign-in").assertExists()
        rule.onNodeWithText("UK/Europe — read-only").performScrollTo().performClick()
        assertEquals(AccountConnection.PLEOS,picked);assertEquals(0,commands)
        shot("android-uk-europe-connection-picker.png")
    }
    @Test fun keyIsOptionalToRememberAndSecretNeverSurvivesStateRestoration() {
        assumeTrue(BuildConfig.BETA_FEATURES)
        var credentials:Triple<String,String,Boolean>?=null
        val restored=StateRestorationTester(rule)
        restored.setContent { NiroApp(UiState(Screen.PLEOS,connection=AccountConnection.PLEOS),Actions(connectPleos={id,key,keep -> credentials=Triple(id,key,keep)}),dark=false) }
        rule.onNodeWithText("Pleos Client ID").performScrollTo().performTextInput("fixture-id")
        rule.onNodeWithText("Pleos Client Secret").performScrollTo().performTextInput("fixture-secret")
        restored.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("Pleos Client Secret").performScrollTo().assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        rule.onNodeWithText("Pleos Client ID").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        assertNull(credentials)
    }
    @Test fun connectOncePassesOnlyEnteredFieldsAndDefaultsToNoPersistence() {
        assumeTrue(BuildConfig.BETA_FEATURES)
        var credentials:Triple<String,String,Boolean>?=null
        rule.setContent { NiroApp(UiState(Screen.PLEOS,connection=AccountConnection.PLEOS),Actions(connectPleos={id,key,keep -> credentials=Triple(id,key,keep)}),dark=true) }
        rule.onNodeWithText("Pleos Client ID").performScrollTo().performTextReplacement("fixture-id")
        rule.onNodeWithText("Pleos Client Secret").performScrollTo().performTextReplacement("fixture-secret")
        rule.onNodeWithText("Connect once").performScrollTo().performClick()
        assertEquals(Triple("fixture-id","fixture-secret",false),credentials)
        rule.onNodeWithText("Pleos Client Secret").assertDoesNotExist()
    }
    @Test fun resultsKeepCoordinatesHiddenShowUnknownsAndHaveNoRemoteControlButtons() {
        assumeTrue(BuildConfig.BETA_FEATURES)
        val at=Instant.parse("2026-12-29T12:00:00Z")
        val sections=mapOf("batteries" to PleosApi.normalize("batteries",JSONObject("""{"timestamp":"$at","charge":{"stateOfCharge":64,"plugin":"connected","charging":true,"targetStateOfCharge":{"standard":80,"quick":90},"remainTime":30}}""")),
            "powertrains" to PleosApi.normalize("powertrains",JSONObject("""{"timestamp":"$at","distanceToEmpties":[{"type":"EV","value":106,"unit":"km"}]}""")),
            "locations" to PleosApi.normalize("locations",JSONObject("""{"timestamp":"$at","location":{"latitude":51.5,"longitude":-0.1,"type":0}}""")),
            "driving" to PleosSection(error=PleosFailure.DENIED),"status" to PleosApi.normalize("status",JSONObject()))
        val snap=PleosSnapshot(at,sections)
        var copied=""
        rule.setContent { NiroApp(UiState(Screen.PLEOS,connection=AccountConnection.PLEOS,pleos=PleosView(true,false,listOf(PleosVehicle("KNAC381JGL5000001","My Kia","EV")),"KNAC381JGL5000001",snap)),Actions(copyReport={copied=it}),dark=false) }
        rule.onNodeWithText("64%").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Copy redacted diagnostic summary").performScrollTo()
        rule.onNodeWithText("Battery and charging").performScrollTo()
        shot("android-uk-europe-read-only-status.png")
        rule.onNodeWithText("51.5",substring=true).assertDoesNotExist()
        listOf("Lock","Unlock","Start climate","Save limits to the car","Find a charger").forEach { rule.onNodeWithText(it).assertDoesNotExist() }
        rule.onNodeWithText("Source time not supplied",substring=true).performScrollTo().assertExists()
        rule.onNodeWithText("Show last reported location").performScrollTo().performClick()
        rule.onNodeWithText("51.5, -0.1",substring=true).assertExists()
        rule.onNodeWithText("Close").performClick()
        rule.onNodeWithText("Copy redacted diagnostic summary").performScrollTo().performClick()
        assertFalse(copied.contains("51.5"));assertFalse(copied.contains("KNAC381JGL5000001"));assertTrue(copied.contains("64%"))
    }
}
