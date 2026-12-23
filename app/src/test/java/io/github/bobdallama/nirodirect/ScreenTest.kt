package io.github.bobdallama.nirodirect

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
@Config(sdk = [34], qualifiers = "w411dp-h2100dp-xhdpi")
class ScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val sent = mutableListOf<Command>()
    private val actions = Actions(run = { sent += it })

    private fun shot(name: String) {
        rule.waitForIdle()
        val view = rule.activity.window.decorView
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(picture)) }
        File("build/shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun home() {
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), demo = true), actions, dark = true) }
        shot("home_dark")
        rule.onNodeWithText("73%").assertExists()
        rule.onNodeWithContentDescription("Unlock, Lock").performClick()
        assertEquals(listOf(Command.UNLOCK), sent)
        rule.onNodeWithContentDescription("Start, Climate").performClick()
        assertEquals("asks before starting climate", 1, sent.size)
        rule.onNodeWithText("Start climate at 72°F?").assertExists()
        rule.onNode(hasText("Start") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(Command.CLIMATE_ON, sent.last())
    }

    @Test fun climateSettingsAndPresets() {
        val winter = Preset("Winter", 74, 15, Extras(defrost = true, driver = Seat.HEAT)); var started: Preset? = null; var saved = ""; var extras = Extras()
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true, extras = Extras(wheel = true), presets = listOf(winter)),
            Actions(startPreset = { started = it }, savePreset = { saved = it }, setExtras = { extras = it }), dark = true) }
        rule.onNodeWithText("Seats, wheel and defrost").performClick()
        shot("climate_open")
        rule.onNodeWithContentDescription("Driver seat: Heat").performClick(); assertEquals(Extras(wheel = true, driver = Seat.HEAT), extras)
        rule.onNodeWithContentDescription("Start Winter").performClick(); assertNull("asks first", started)
        rule.onNode(hasText("Start") and hasAnyAncestor(isDialog())).performClick(); assertEquals(winter, started)
        rule.onNodeWithText("Edit presets").performClick(); rule.onNodeWithText("Name, such as Winter").performTextInput("Summer")
        rule.onNodeWithText("Save preset").performScrollTo().performClick(); assertEquals("Summer", saved)
    }

    @Test fun limitsAndUpdates() {
        var pick: Pair<Int?, Int?>? = null; var got: Update? = null
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true, betas = true, pickAc = 70, updateNote = "", update = Update(Version(listOf(0, 4), 2), "Home screen widgets.", "x")),
            Actions(run = { sent += it }, pickLimits = { a, d -> pick = a to d }, getUpdate = { got = it }), dark = true) }
        shot("limits_update")
        rule.onNodeWithContentDescription("Raise Fast charger (DC)").performClick(); assertEquals(70 to 100, pick)
        rule.onNodeWithText("Save limits to the car").performClick(); assertEquals(listOf(Command.LIMITS), sent)
        rule.onNodeWithText("Download").performScrollTo().performClick(); assertEquals("0.4 beta 2", got!!.version.toString())
    }

    @Test fun asksAboutNotificationsOnce() {
        var on: Boolean? = null
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar()), Actions(setNotify = { on = it }), dark = false) }
        shot("ask_notify"); rule.onNodeWithText("Notify me").performClick(); assertEquals(true, on)
    }

    /** Also draws menus and dialogs, which are windows of their own. */
    private fun shotAll(name: String) {
        rule.waitForIdle()
        val g = Class.forName("android.view.WindowManagerGlobal"); val views = (g.getDeclaredField("mViews").apply { isAccessible = true }.get(g.getMethod("getInstance").invoke(null)) as List<*>).map { it as android.view.View }
        val picture = Bitmap.createBitmap(views[0].width, views[0].height, Bitmap.Config.ARGB_8888); val c = Canvas(picture)
        rule.runOnUiThread { views.forEachIndexed { i, v -> val at = v.layoutParams as android.view.WindowManager.LayoutParams; c.save(); if (i > 0) c.translate(at.x.toFloat(), at.y.toFloat()); v.draw(c); c.restore() } }
        File("build/shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val two = listOf(Car(0, "Blue Niro", "2023 Niro EV"), Car(1, "Work Niro", "2026 Niro EV"))

    @Test fun switchesCars() {
        var to = -1
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true, cars = two, carName = "Blue Niro"), Actions(choose = { to = it }), dark = true) }
        rule.onAllNodesWithText("Blue Niro")[0].performClick(); shotAll("switch_open"); rule.onNodeWithText("Work Niro").performClick(); assertEquals(1, to)
        rule.onNodeWithContentDescription("Start, Climate").performClick(); rule.onNodeWithText("Blue Niro: Start climate at 72°F?").assertExists()
    }

    @Test fun donateButton() {
        var tapped = 0
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true), Actions(donate = { tapped++ }), dark = true) }
        rule.onNodeWithText("Please don't feel", substring = true).performScrollTo(); shot("donate_dark"); rule.onNodeWithText("Buy me a Ko-fi 🙂").performClick(); assertEquals(1, tapped)
    }
    @Test fun donateButtonLight() { rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true), actions, dark = false) }; rule.onNodeWithText("Please don't feel", substring = true).performScrollTo(); shot("donate_light") }

    @Test fun whatsNew() {
        var tapped = 0; var s by mutableStateOf(UiState(Screen.HOME, car = demoCar(), notify = true))
        rule.setContent { NiroApp(s, Actions(donate = { tapped++ }), dark = true) }
        fun open() { rule.onNodeWithText("What's new").performScrollTo().performClick(); rule.onNodeWithText("Installed").assertExists() }
        open(); shot("news"); rule.onNodeWithText("Buy me a Ko-fi 🙂").performScrollTo().performClick(); assertEquals(1, tapped)
        rule.onNodeWithText("‹ Back").performScrollTo().performClick(); rule.onNodeWithText("Installed").assertDoesNotExist(); rule.onNodeWithText("What's new").assertIsDisplayed()
        open(); rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; rule.onNodeWithText("Installed").assertDoesNotExist()
        open(); s = s.copy(asked = Asked(Command.LOCK, 0)); rule.onNodeWithText("Lock the car?").assertExists()
    }

    @Test @Config(qualifiers = "w411dp-h800dp-xhdpi") fun newsKeepsYourPlace() {
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true), actions, dark = false) }
        rule.onNodeWithText("What's new").performScrollTo().performClick(); rule.onNodeWithText("‹ Back").assertIsDisplayed().performClick(); rule.onNodeWithText("Check for updates").assertExists(); rule.onNodeWithText("What's new").assertIsDisplayed()
    }

    @Test fun optionsAndCharging() {
        var p = Prefs(); var name = ""
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar().copy(charging = true, pluggedIn = true, cable = 2, minutesLeft = 95, spot = Spot(1.0, 2.0)), notify = true, prefs = Prefs(maps = MapsApp.GOOGLE, weather = true), outside = 5.0), Actions(setPrefs = { p = it }, rename = { name = it }), dark = true) }
        rule.onNodeWithText("Charging · Level 2 · 1 h 35 min left").assertExists(); rule.onNodeWithText("Off · 41° outside").assertExists(); rule.onNodeWithText("Opens Google Maps").assertExists(); shot("beta8_top")
        rule.onNodeWithText("Car name").performScrollTo().performClick(); shot("beta8_options"); rule.onNodeWithText("Your name for the car").performTextReplacement("Sparky"); rule.onNodeWithText("Save name").performScrollTo().performClick(); assertEquals("Sparky", name)
        rule.onNodeWithContentDescription("Temperature: °C").performScrollTo().performClick(); assertEquals(Degrees.C, p.degrees)
        rule.onNodeWithContentDescription("Widgets: Dark").performScrollTo().performClick(); assertEquals(WidgetLook.DARK, p.look)
        rule.onNodeWithContentDescription("Maps app: Waze").performScrollTo().performClick(); assertEquals(MapsApp.WAZE, p.maps)
        rule.onNodeWithText("Outside temperature").performScrollTo().performClick(); assertFalse(p.weather)
        rule.onNodeWithText("Setup guide").performScrollTo(); shot("beta8_options2")
    }

    @Test fun celsiusInTheUs() {
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true, temp = 71, prefs = Prefs(Degrees.C)), actions, dark = true) }
        rule.onNodeWithText("21.5°C").assertExists(); rule.onNodeWithContentDescription("Start, Climate").performClick(); rule.onNodeWithText("Start climate at 21.5°C?").assertExists()
    }

    @Test fun setupGuide() {
        val added = mutableListOf<Boolean>(); var s by mutableStateOf(UiState(Screen.HOME, car = demoCar(), notify = true, showGuide = true))
        rule.setContent { NiroApp(s, Actions(addWidget = { added += it }, guideShown = { s = s.copy(showGuide = false) }), dark = true) }
        rule.onNodeWithText("Add small").performClick(); rule.onNodeWithText("Add wide").performClick(); assertEquals(listOf(false, true), added); shot("beta8_guide")
        rule.onNodeWithText("‹ Back").performClick(); rule.onNodeWithText("Setup guide").performScrollTo().performClick(); rule.onNodeWithText("Add small").assertExists()
    }

    @Test fun noWeatherSwitchInCanada() { rule.setContent { NiroApp(UiState(Screen.HOME, Region.CANADA, car = demoCar(km = true)), actions, dark = true) }; rule.onNodeWithText("Outside temperature").assertDoesNotExist() }

    @Test fun carAlerts() {
        val set = mutableListOf<Pair<Alert, Boolean>>()
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true, alerts = setOf(Alert.CHARGED)), Actions(setAlert = { a, on -> set += a to on }), dark = true) }
        shot("alerts"); rule.onNodeWithText("Left unlocked").performScrollTo().performClick(); rule.onNodeWithText("Charging finished").performClick()
        assertEquals(listOf(Alert.UNLOCKED to true, Alert.CHARGED to false), set)
    }

    private fun colors(dark: Boolean) {
        var picked: CarColor? = null
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true, color = CarColor.BLACK), Actions(setColor = { picked = it }), dark = dark) }
        rule.onNodeWithText("Car color").performScrollTo().performClick(); rule.onNodeWithText("Runway Red").performScrollTo().performClick(); assertEquals(CarColor.RED, picked)
        rule.onNode(isSelected() and SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Role, androidx.compose.ui.semantics.Role.RadioButton)).assertTextEquals("Aurora Black Pearl"); shot("colors_" + if (dark) "dark" else "light")
    }
    @Test @Config(qualifiers = "w411dp-h2700dp-xhdpi") fun carColorsDark() = colors(true)
    @Test @Config(qualifiers = "w411dp-h2700dp-xhdpi") fun carColorsLight() = colors(false)

    @Test fun oneCarHasNoSwitch() {
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true, cars = two.take(1), carName = "Blue Niro"), actions, dark = true) }
        rule.onAllNodesWithText("Blue Niro")[0].assertHasNoClickAction(); rule.onNodeWithContentDescription("Start, Climate").performClick(); rule.onNodeWithText("Start climate at 72°F?").assertExists()
    }

    @Test fun newWidgetAsksWhichCar() { var to = -1; rule.setContent { ChooseCar(two, { to = it }, dark = true) }; shot("widget_choose"); rule.onNodeWithText("Work Niro").performClick(); assertEquals(1, to) }

    @Test fun homeLight() { rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar().copy(locked = false, charging = true, pluggedIn = true, chargeKw = 7.2, open = listOf("Trunk"), battery12v = 48)), actions, dark = false) }; shot("home_light") }

    @Test fun busyBlocksCommands() {
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), busy = true, message = "Locking…"), actions, dark = true) }
        rule.onNodeWithContentDescription("Unlock, Lock").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Start, Climate").assertIsNotEnabled()
    }

    @Test fun unknownDataShowsNoFalseLock() {
        rule.setContent { NiroApp(UiState(Screen.HOME), actions, dark = true) }
        rule.onNodeWithContentDescription("Unlock, Lock").assertIsNotEnabled()
        rule.onNodeWithText("Locked").assertDoesNotExist()
    }

    @Test fun signIn() {
        rule.setContent { NiroApp(UiState(Screen.SIGN_IN), actions, dark = true) }
        rule.onNodeWithText("Sign in").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Niro Direct").assertExists()
        shot("sign_in")
    }

    @Test fun canadaIsMetric() {
        rule.setContent { NiroApp(UiState(Screen.HOME, Region.CANADA, car = demoCar(km = true)), actions, dark = true) }
        shot("canada_home")
        rule.onNodeWithText("349 km range").assertExists()
        rule.onNodeWithText("32,412 km").assertExists()
        rule.onNodeWithContentDescription("Unlock, Lock").performClick(); assertEquals(listOf(Command.UNLOCK), sent)
        rule.onNodeWithContentDescription("Start, Climate").performClick()
        rule.onNodeWithText("Start climate at 22°C?").assertExists()
    }

    @Test fun offersAReportWhenTheBatteryIsMissing() {
        var copied = ""
        rule.setContent { NiroApp(UiState(Screen.HOME, Region.CANADA, car = demoCar(km = true).copy(soc = null, range = null), notify = true, report = "saved: {}"), Actions(copyReport = { copied = it }), dark = true) }
        shot("canada_report"); rule.onNodeWithText("Copy report").performClick(); assertEquals("saved: {}", copied)
    }

    @Test fun canadaAsksForThePin() {
        var typed = ""
        rule.setContent { NiroApp(UiState(Screen.HOME, Region.CANADA, car = demoCar(km = true), pinFor = Command.UNLOCK), Actions(enterPin = { typed = it }), dark = true) }
        shot("canada_pin")
        rule.onNodeWithText("Continue").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Unlock, Lock").assertDoesNotExist()
        rule.onNodeWithText("PIN").performTextInput("12a34")
        rule.onNodeWithText("Continue").performClick()
        assertEquals("1234", typed)
    }

    @Test fun canadaSignIn() {
        rule.setContent { NiroApp(UiState(Screen.SIGN_IN, Region.CANADA), actions, dark = true) }
        shot("canada_sign_in")
    }

    @Test fun canadaSendsTheCodeByEmailOnly() {
        rule.setContent { NiroApp(UiState(Screen.SEND_CODE, Region.CANADA, code = SignIn.NeedsCode("", "x", "", "a***")), actions, dark = true) }
        rule.onNodeWithText("Email a***").assertExists()
        rule.onNodeWithText("Text message", substring = true).assertDoesNotExist()
    }
}
