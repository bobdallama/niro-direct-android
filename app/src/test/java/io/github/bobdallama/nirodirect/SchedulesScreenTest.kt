package io.github.bobdallama.nirodirect

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[34],qualifiers="w411dp-h1100dp-xhdpi")
class SchedulesScreenTest {
    @get:Rule val rule=createAndroidComposeRule<ComponentActivity>()
    private val now=Instant.now()
    private val eventAt=LocalDate.now().plusDays(1).atTime(9,0).atZone(ZoneId.systemDefault()).toInstant()
    private val estimate=DriveEstimate(26,now,"100 Example Street, Sample City","200 Sample Road, Sample City",confirmed=true,routeToken="fictional-route")
    private val due=Due("e1", "Morning appointment", eventAt.minusSeconds(1560),eventAt.minusSeconds(2160),eventAt,estimate)
    private fun state(drive:DriveView=DriveView(true,estimate.origin), estimateOn:Boolean=true)=UiState(Screen.HOME,car=demoCar(now),notify=true,cars=listOf(Car(0,"Niro EV","")),preheat=PreheatView(Preheat(on=true,calendar=true),listOf(if(estimateOn) due else due.copy(drive=null)),listOf(CalendarInfo(1,"Personal")),drive=drive))
    private fun shot(name:String) {
        rule.waitForIdle(); val v=rule.activity.window.decorView
        val b=Bitmap.createBitmap(v.width,v.height,Bitmap.Config.ARGB_8888)
        rule.runOnUiThread {v.draw(Canvas(b))}
        File("build/shots").apply{mkdirs()}.resolve(name).outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)}
    }
    private fun go() {rule.onNodeWithText("Schedules",substring=false).performScrollTo().performClick()}
    @Test fun homeSchedulesOpensCalendarAndShowsCalculatedTimes() {
        assumeTrue(BuildConfig.BETA_FEATURES)
        var s by mutableStateOf(state());var commands=0
        rule.setContent{NiroApp(s,Actions(run={commands++},setPreheat={s=s.copy(preheat=s.preheat.copy(set=it))}),dark=true)}
        rule.onNodeWithText("Schedules").performScrollTo();shot("android-beta4-home-schedules.png")
        go();rule.onNodeWithText("Drive about 26 min",substring=true).assertExists()
        shot("android-beta4-schedules.png")
        rule.onNodeWithText("Estimated routes").performScrollTo()
        rule.onNodeWithText("From: 100 Example Street",substring=true).performScrollTo();shot("android-beta4-estimated-route.png")
        assertEquals(0,commands)
    }
    @Test fun setupRequiresExplicitConsentAndDoesNotDisplaySavedKey() {
        assumeTrue(BuildConfig.BETA_FEATURES)
        var saved:Pair<String,String>?=null
        rule.setContent{NiroApp(state(DriveView()),Actions(saveDriveTimes={k,o->saved=k to o}),dark=false)}
        go();rule.onNodeWithText("Set up drive-time lookup").performScrollTo().performClick()
        rule.onNodeWithText("Enable & share addresses").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText("Your openrouteservice API key").performTextInput("personal-test-key")
        rule.onNodeWithText("Start address, city and postcode").performTextInput("100 Example Street, Sample City")
        rule.onNodeWithText("Enabling sends",substring=true).performScrollTo();shot("android-beta4-drive-time-setup.png")
        assertNull(saved)
        rule.onNodeWithText("Enable & share addresses").performScrollTo().performClick()
        assertEquals("personal-test-key",saved!!.first)
    }
    @Test fun pendingRouteRequiresAddressConfirmationBeforeEstimatedDepartureIsUsed() {
        assumeTrue(BuildConfig.BETA_FEATURES)
        var confirmed:Pair<String,String>?=null
        val s=state().let { it.copy(preheat=it.preheat.copy(next=listOf(due.copy(drive=estimate.copy(confirmed=false),leave=eventAt.minusSeconds(1800),start=eventAt.minusSeconds(2400))))) }
        rule.setContent{NiroApp(s,Actions(confirmDriveTime={k,t->confirmed=k to t}),dark=true)}
        go();rule.onNodeWithText("Fixed 30 min offset",substring=true).assertExists()
        rule.onNodeWithText("Use matched addresses").performScrollTo().performClick()
        assertEquals("e1" to "fictional-route",confirmed)
    }
    @Test fun missingRouteShowsFixedOffsetAndRemovalRemainsAvailable() {
        assumeTrue(BuildConfig.BETA_FEATURES)
        var removed=false
        rule.setContent{NiroApp(state(DriveView(true,estimate.origin,message="No route available from openrouteservice. Using the fixed offset."),false),Actions(removeDriveTimes={removed=true}),dark=true)}
        go();rule.onNodeWithText("Fixed 30 min offset",substring=true).assertExists()
        rule.onNodeWithText("Drive about",substring=true).assertDoesNotExist()
        rule.onNodeWithText("Remove lookup & saved key").performScrollTo().performClick();assertTrue(removed)
    }
}
