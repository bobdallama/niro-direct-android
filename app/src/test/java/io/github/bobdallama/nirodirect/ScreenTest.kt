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

    /** Opens the pages one after another, from the main screen. */
    private fun go(vararg pages: String) = pages.forEach { rule.onNodeWithText(it).performScrollTo().performClick() }

    @Test fun home() {
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), demo = true), actions, dark = true) }
        shot("home_dark")
        rule.onNodeWithContentDescription("Battery 73 percent").assertExists()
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
        go("Climate"); rule.onNodeWithText("Seats, wheel and defrost").performClick()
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
        rule.onNodeWithText("Download").performScrollTo().performClick(); assertEquals("0.4 beta 2", got!!.version.toString())
        go("Charge"); shot("limits_update")
        rule.onNodeWithContentDescription("Raise Fast charger (DC)").performClick(); assertEquals(70 to 100, pick)
        rule.onNodeWithText("Save limits to the car").performClick(); assertEquals(listOf(Command.LIMITS), sent)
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
        go("More"); rule.onNodeWithText("Please don't feel", substring = true).performScrollTo(); shot("donate_dark"); rule.onNodeWithText("Buy me a Ko-fi 🙂").performClick(); assertEquals(1, tapped)
    }
    @Test fun donateButtonLight() { rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true), actions, dark = false) }; go("More"); rule.onNodeWithText("Please don't feel", substring = true).performScrollTo(); shot("donate_light") }

    @Test fun whatsNew() {
        var tapped = 0; var s by mutableStateOf(UiState(Screen.HOME, car = demoCar(), notify = true))
        rule.setContent { NiroApp(s, Actions(donate = { tapped++ }), dark = true) }
        fun open() { rule.onNodeWithText("What's new").performScrollTo().performClick(); rule.onNodeWithText("Installed").assertExists() }
        go("More"); open(); shot("news"); rule.onNodeWithText("Buy me a Ko-fi 🙂").performScrollTo().performClick(); assertEquals(1, tapped)
        rule.onNodeWithText("‹ Back").performScrollTo().performClick(); rule.onNodeWithText("Installed").assertDoesNotExist(); rule.onNodeWithText("What's new").assertIsDisplayed()
        open(); rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; rule.onNodeWithText("Installed").assertDoesNotExist()
        open(); s = s.copy(asked = Asked(Command.LOCK, 0)); rule.onNodeWithText("Lock the car?").assertExists(); rule.onNodeWithText("Installed").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w411dp-h800dp-xhdpi") fun newsKeepsYourPlace() {
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true), actions, dark = false) }
        go("More"); rule.onNodeWithText("What's new").performScrollTo().performClick(); rule.onNodeWithText("‹ Back").assertIsDisplayed().performClick(); rule.onNodeWithText("Check for updates").assertExists(); rule.onNodeWithText("What's new").assertIsDisplayed()
    }

    private val sample = demoHistory(java.time.Instant.now(), km = false)

    @Test fun newerCarAndOwnPhoto() {
        var picked = 0; var removed = 0; var s by mutableStateOf(UiState(Screen.HOME, car = demoCar(), notify = true, look = CarLook(CarColor.RED, CarYears.AUTO, newer = true)))
        rule.setContent { NiroApp(s, Actions(pickPhoto = { picked++ }, removePhoto = { removed++ }), dark = true) }
        go("More", "Car picture"); rule.onNodeWithText("2023 and later · Runway Red").assertExists(); shot("picture_new"); rule.onNodeWithText("Use my own photo").performClick(); assertEquals(1, picked)
        val b = Bitmap.createBitmap(1200, 800, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.rgb(70, 120, 90)) }
        java.io.File(rule.activity.filesDir, "photo0.jpg").outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        s = s.copy(look = s.look.copy(photo = 5)); rule.onNodeWithText("Your own photo").assertExists(); rule.onNodeWithText("Runway Red").assertDoesNotExist(); rule.onNodeWithText("Remove photo").performClick(); assertEquals(1, removed); shot("picture_photo")
    }

    @Test fun colorsForEachModel() {
        var s by mutableStateOf(UiState(Screen.HOME, car = demoCar(), notify = true, look = CarLook(CarColor.GREEN, CarYears.NEW, newer = true, chosen = CarColor.GREEN)))
        rule.setContent { NiroApp(s, actions, dark = true) }; go("More", "Car picture")
        rule.onNodeWithText("2023 and later · Cityscape Green").assertExists(); rule.onNodeWithText("Cityscape Green").performScrollTo().assertIsSelected(); rule.onNodeWithText("Interstellar Gray").assertExists(); rule.onNodeWithText("Mineral Blue").assertExists(); rule.onNodeWithText("Gravity Blue").assertDoesNotExist(); shot("colors23")
        s = s.copy(look = CarLook(CarColor.WHITE, CarYears.OLD, newer = false, chosen = CarColor.GREEN)); rule.onNodeWithText("Cityscape Green").assertDoesNotExist(); rule.onNodeWithText("Snow White Pearl").assertIsSelected(); rule.onNodeWithText("Gravity Blue").assertExists(); rule.onNodeWithText("Graphite Gray").assertExists(); shot("colors19")
    }

    @Test fun chargingHistory() {
        var p = Prefs(); var cleared = 0
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true, history = sample, prefs = Prefs(price = 0.14)), Actions(setPrefs = { p = it }, clearCharges = { cleared++ }), dark = true) }
        go("Charge"); rule.onNodeWithText("View all sessions").performScrollTo(); shot("history_links"); rule.onNodeWithText("View all sessions").performClick(); rule.onNodeWithText("This month").assertExists(); shot("history_charges")
        rule.onNodeWithText("Charging settings").performScrollTo().performClick()
        rule.onNodeWithText("Cents per kWh, such as 14").performScrollTo().performTextReplacement("0.2"); rule.onNodeWithText("Save price").assertIsNotEnabled()
        rule.onNodeWithText("Cents per kWh, such as 14").performTextReplacement("5,7"); rule.onNodeWithText("Save price").performClick(); assertEquals(0.057, p.price, 1e-9)
        go("‹ Back")
        rule.onNodeWithText("Clear charging history").performScrollTo().performClick(); assertEquals("asks first", 0, cleared); rule.onNodeWithText("Clear").performClick(); assertEquals(1, cleared)
        rule.onNodeWithText("‹ Back").performScrollTo().performClick(); rule.onNodeWithText("Batteries and efficiency").assertExists()
    }

    @Test fun lowRateHours() {
        var s by mutableStateOf(UiState(Screen.HOME, car = demoCar(), notify = true, history = sample, prefs = Prefs(price = 0.14)))
        rule.setContent { NiroApp(s, Actions(setPrefs = { s = s.copy(prefs = it) }), dark = true) }
        go("Charge", "Charging settings", "Low-rate hours"); rule.onNodeWithText("Hours").assertDoesNotExist(); rule.onNodeWithText("Warns you", substring = true).performClick(); assertTrue(s.prefs.lowOn)
        rule.onNodeWithContentDescription("Raise Starts").performClick(); assertEquals(0, s.prefs.lowFrom); rule.onNodeWithContentDescription("Lower Ends").performClick(); assertEquals(6, s.prefs.lowTo)
        repeat(6) { rule.onNodeWithContentDescription("Lower Ends").performClick() }; assertEquals("skips the start", 23, s.prefs.lowTo); rule.onNodeWithContentDescription("Raise Ends").performClick(); assertEquals(1, s.prefs.lowTo)
        rule.onNodeWithText("Low rate, in cents per kWh").performTextReplacement("5,7"); rule.onNodeWithText("Save prices").performClick(); assertEquals(0.057, s.prefs.lowPrice, 1e-9); assertEquals(0.14, s.prefs.price, 1e-9)
        rule.onNodeWithContentDescription("Home charger: Level 1").performClick(); assertEquals(HomeCharger.LEVEL_1, s.prefs.charger); s = s.copy(prefs = s.prefs.copy(charger = HomeCharger.LEVEL_2, lowFrom = 23, lowTo = 7), car = demoCar().copy(soc = 40)); shot("rates")
        rule.onNodeWithText("Find my plan").performClick(); shot("plans"); rule.onNodeWithText("Power company, as on your bill").performTextInput("austin"); rule.onNodeWithText("Austin Energy").performClick(); shot("plans_company")
        val plan = Plans.load(rule.activity).first { it.company == "Austin Energy" }; rule.onAllNodesWithText(plan.name)[0].performClick(); rule.onNodeWithText("compare them with your bill", substring = true).assertExists(); rule.onNodeWithText("Use this plan").performClick()
        assertEquals(plan, s.prefs.plan); rule.onNodeWithText("Your plan").assertExists(); shot("rates_plan"); rule.onNodeWithContentDescription("Raise Ends").performClick(); assertNull("by hand", s.prefs.plan); assertEquals(plan.rates(true, java.time.LocalDate.now().monthValue).low, s.prefs.lowPrice, 1e-9)
    }

    @Test fun warnsAboutTheRegularRate() {
        val hour = java.time.LocalTime.now().hour; var on by mutableStateOf(Prefs(lowOn = true, lowFrom = (hour + 3) % 24, lowTo = (hour + 6) % 24))
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar().copy(pluggedIn = true), notify = true, prefs = on), actions, dark = true) }
        fun open() = rule.onNodeWithContentDescription("Start, Charge").performScrollTo().performClick()
        open(); rule.onNodeWithText("Your low rate starts at ${clock((hour + 3) % 24)}", substring = true).assertExists(); rule.onNodeWithText("Cancel").performClick()
        on = on.copy(lowFrom = (hour + 23) % 24); open(); rule.onNodeWithText("Your low rate starts", substring = true).assertDoesNotExist(); rule.onNodeWithText("This wakes the car", substring = true).assertExists()
    }

    @Test fun canadaHasNoPlanList() { rule.setContent { NiroApp(UiState(Screen.HOME, region = Region.CANADA, car = demoCar(km = true), notify = true, prefs = Prefs(lowOn = true)), actions, dark = false) }; go("Charge", "Charging settings", "Low-rate hours"); rule.onNodeWithText("Find my plan").assertDoesNotExist(); rule.onNodeWithText("Hours").assertExists(); shot("rates_canada") }

    @Test fun autoClimate() {
        var started = 0; var preset: Preset? = null; var s by mutableStateOf(UiState(Screen.HOME, car = demoCar(), notify = true))
        rule.setContent { NiroApp(s, Actions(setAuto = { s = s.copy(auto = it) }, startAuto = { started++ }, dropAuto = { s = s.copy(autoPlan = null) }, startPreset = { preset = it }), dark = true) }
        go("Climate"); rule.onNodeWithContentDescription("Start auto climate").assertDoesNotExist(); rule.onNodeWithText("Auto climate").performScrollTo().performClick(); rule.onNodeWithText("Heat to").assertDoesNotExist()
        rule.onNodeWithText("Each time you tap Start", substring = true).performClick(); rule.onNodeWithContentDescription("Raise Heat to").performClick(); rule.onNodeWithContentDescription("Lower Cool to").performClick(); rule.onNodeWithContentDescription("Lower Heat below, outside").performClick()
        rule.onNodeWithText("Driver seat heat").performClick(); rule.onNodeWithText("Driver seat cooling").performClick(); rule.onNodeWithText("Watch for mild weather").performScrollTo().performClick(); rule.onNodeWithContentDescription("Raise Mild from, outside").performScrollTo().performClick(); shot("auto")
        assertEquals(AutoClimate(true, 73, 69, Extras(driver = Seat.HEAT), Extras(driver = Seat.COOL), 58, true, 51, 70), s.auto)
        rule.onNodeWithText("‹ Back").performScrollTo().performClick(); shot("auto_home"); rule.onNodeWithContentDescription("Start auto climate").performScrollTo().performClick(); assertEquals(1, started)
        s = s.copy(autoPlan = s.auto.plan(5.0, 10)); rule.onNodeWithText("Heat to 73°F?").assertExists(); rule.onNodeWithText("It's 41° outside. Runs for 10 minutes", substring = true).assertExists(); rule.onNodeWithText("Cancel").performClick(); assertNull(s.autoPlan); assertNull(preset)
        s = s.copy(autoPlan = s.auto.plan(16.0, 10)); rule.onNodeWithText("Cool to 69°F?").assertExists(); rule.onNodeWithText("which you set as mild", substring = true).assertExists(); rule.onNodeWithText("Start anyway").performClick(); assertEquals(69, preset!!.temp); assertNull(s.autoPlan)
    }

    @Test fun autoClimateInCelsius() {
        var s by mutableStateOf(UiState(Screen.HOME, region = Region.CANADA, car = demoCar(km = true), notify = true).let { it.copy(auto = it.auto.copy(on = true, mild = true)) })
        rule.setContent { NiroApp(s, Actions(setAuto = { s = s.copy(auto = it) }), dark = false) }; go("Climate", "Auto climate"); shot("auto_canada"); rule.onNodeWithText("15°C").assertExists(); rule.onNodeWithText("10°C").assertExists()
        rule.onNodeWithContentDescription("Raise Heat below, outside").performClick(); rule.onNodeWithText("16°C").assertExists(); rule.onNodeWithText("your PIN", substring = true).assertExists()
    }

    @Test fun testingABeta() {
        var copied = ""; var s by mutableStateOf(UiState(Screen.HOME, testing = true, car = demoCar(), notify = true, cars = listOf(Car(0, "Secret name", "", 2023))))
        rule.setContent { NiroApp(s, Actions(setTried = { c, w -> s = s.copy(tried = if (w == null) s.tried - c else s.tried + (c to Tried(w, Updates.installed.toString()))) }, copyReport = { copied = it }), dark = true) }
        go("More", "What's new"); rule.onNodeWithText("0 of 16 tried").assertExists(); rule.onNodeWithText("Copy my results").assertDoesNotExist(); rule.onNodeWithText("Help test this beta").performClick(); rule.onNodeWithText("Copy my results").assertIsNotEnabled(); rule.onNodeWithText("Battery and range").assertDoesNotExist()
        rule.onNodeWithContentDescription("Lock and unlock: Works").performClick(); rule.onNodeWithContentDescription("Widgets: Problem").performScrollTo().performClick(); rule.onNodeWithContentDescription("Climate: Works").performScrollTo().performClick().performClick(); assertEquals(setOf(Check.LOCK, Check.WIDGETS), s.tried.keys)
        rule.onNodeWithText("2 of 16 tried").assertExists(); shot("testing"); rule.onNodeWithText("Copy my results").performScrollTo().performClick(); assertTrue(copied, "2023 Niro EV" in copied && "Problem:\n- Widgets\n\nWorks:\n- Lock and unlock" in copied && "Secret" !in copied)
        s = s.copy(region = Region.CANADA); rule.onNodeWithText("2 of 17 tried").assertExists(); rule.onNodeWithText("After your Kia PIN", substring = true).assertExists()
        s = s.copy(testing = false); rule.onNodeWithText("Help test this beta").assertDoesNotExist()
    }

    @Test fun low12vBattery() {
        var s by mutableStateOf(UiState(Screen.HOME, car = demoCar().copy(battery12v = 42), notify = true)); var on: Alert? = null
        rule.setContent { NiroApp(s, Actions(setAlert = { a, _ -> on = a }), dark = true) }
        rule.onNodeWithText("The 12V battery is low (42%)").assertExists(); shot("low12v"); rule.onNodeWithContentDescription("Start, Climate").performScrollTo().performClick(); rule.onNodeWithText("so the car may ignore commands", substring = true).assertExists(); rule.onNodeWithText("Cancel").performClick()
        go("More"); rule.onNodeWithText("Low 12V battery").performScrollTo().performClick(); assertEquals(Alert.LOW_12V, on); rule.onNodeWithText("‹ Back").performScrollTo().performClick(); s = s.copy(car = demoCar().copy(battery12v = 55)); rule.onNodeWithText("The 12V battery is low", substring = true).assertDoesNotExist()
        rule.onNodeWithContentDescription("Start, Climate").performScrollTo().performClick(); rule.onNodeWithText("so the car may ignore commands", substring = true).assertDoesNotExist()
    }

    @Test fun batteryUse() {
        var saved = 0
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true, history = sample), Actions(saveLog = { saved++ }), dark = true) }
        go("Charge", "Batteries and efficiency"); rule.onNode(hasContentDescription("Main battery chart", substring = true)).performTouchInput { click(center) }
        rule.onAllNodesWithText("Touch the chart to read a point").assertCountEquals(1); shot("history_battery"); rule.onNodeWithText("30 days").performClick(); rule.onNodeWithText("Driven in 30 days").assertExists()
        rule.onNodeWithText("Save as a text file").performScrollTo().performClick(); assertEquals(1, saved)
    }
    @Test fun batteryUseLight() { rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true, history = sample), actions, dark = false) }; go("Charge", "Batteries and efficiency"); shot("history_battery_light") }
    @Test fun firstDayFillsTheChart() {
        val now = System.currentTimeMillis(); val h = sample.copy(log = listOf(10 to 70, 6 to 58, 3 to 52, 0 to 66).map { (hours, soc) -> sample.log.last().copy(t = now - hours * 3_600_000L, soc = soc) })
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true, history = h), actions, dark = true) }
        go("Charge", "Batteries and efficiency"); shot("history_first_day"); val from = java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.US).format(now - 10 * 3_600_000L)
        rule.onNode(hasContentDescription("Main battery chart, $from", substring = true)).assertExists()
    }
    @Test fun emptyHistory() { rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true), actions, dark = true) }; go("Charge", "Batteries and efficiency"); rule.onAllNodesWithText("Needs more readings").assertCountEquals(2); rule.onNodeWithText("Save as a text file").assertIsNotEnabled() }

    @Test fun creditForThePhoto() {
        val links = mutableListOf<String>(); rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true), Actions(openLink = { links += it }), dark = true) }
        go("More", "What's new"); rule.onNodeWithText("Harvey Bold", substring = true).performScrollTo(); rule.onNodeWithText("See the photo").performScrollTo().performClick(); rule.onNodeWithText("See the license").performClick(); shot("credit")
        assertEquals(listOf(PHOTO_PAGE, PHOTO_LICENSE), links)
    }

    @Test fun optionsAndCharging() {
        var p = Prefs(); var name = ""
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar().copy(charging = true, pluggedIn = true, cable = 2, minutesLeft = 95, spot = Spot(1.0, 2.0)), notify = true, prefs = Prefs(maps = MapsApp.GOOGLE, weather = true), outside = 5.0), Actions(setPrefs = { p = it }, rename = { name = it }), dark = true) }
        rule.onNodeWithText("Off · 41° outside").assertExists(); rule.onNodeWithContentDescription("1 h 35 min left").assertExists(); go("Lock"); rule.onNodeWithText("Opens Google Maps").assertExists(); shot("page_lock"); go("‹ Back", "Charge"); rule.onNodeWithText("Charging · Level 2 · 1 h 35 min left").assertExists(); go("‹ Back", "More")
        rule.onNodeWithText("Car name").performScrollTo().performClick(); shot("beta8_options"); rule.onNodeWithText("Your name for the car").performTextReplacement("Sparky"); rule.onNodeWithText("Save name").performScrollTo().performClick(); assertEquals("Sparky", name)
        rule.onNodeWithContentDescription("Temperature: °C").performScrollTo().performClick(); assertEquals(Degrees.C, p.degrees)
        rule.onNodeWithContentDescription("Widgets: Dark").performScrollTo().performClick(); assertEquals(WidgetLook.DARK, p.look)
        rule.onNodeWithContentDescription("Maps app: Waze").performScrollTo().performClick(); assertEquals(MapsApp.WAZE, p.maps)
        rule.onNodeWithText("Outside temperature").performScrollTo().performClick(); assertFalse(p.weather)
        rule.onNodeWithText("Setup guide").performScrollTo(); shot("beta8_options2")
    }

    @Test fun celsiusInTheUs() {
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true, temp = 71, prefs = Prefs(Degrees.C)), actions, dark = true) }
        go("Climate"); rule.onNodeWithText("21.5°C").assertExists(); rule.onNodeWithContentDescription("Start, Climate").performClick(); rule.onNodeWithText("Start climate at 21.5°C?").assertExists()
    }

    @Test fun setupGuide() {
        val added = mutableListOf<Boolean>(); var s by mutableStateOf(UiState(Screen.HOME, car = demoCar(), notify = true, showGuide = true))
        rule.setContent { NiroApp(s, Actions(addWidget = { added += it }, guideShown = { s = s.copy(showGuide = false) }), dark = true) }
        rule.onNodeWithText("Add small").performClick(); rule.onNodeWithText("Add wide").performClick(); assertEquals(listOf(false, true), added); shot("beta8_guide")
        go("‹ Back", "More", "Setup guide"); rule.onNodeWithText("Add small").assertExists()
    }

    @Test fun noWeatherSwitchInCanada() { rule.setContent { NiroApp(UiState(Screen.HOME, Region.CANADA, car = demoCar(km = true)), actions, dark = true) }; go("More"); rule.onNodeWithText("Outside temperature").assertDoesNotExist() }

    @Test fun carAlerts() {
        val set = mutableListOf<Pair<Alert, Boolean>>()
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true, alerts = setOf(Alert.CHARGED)), Actions(setAlert = { a, on -> set += a to on }), dark = true) }
        go("More"); shot("alerts"); rule.onNodeWithText("Left unlocked").performScrollTo().performClick(); rule.onNodeWithText("Charging finished").performClick()
        assertEquals(listOf(Alert.UNLOCKED to true, Alert.CHARGED to false), set)
    }

    private fun colors(dark: Boolean) {
        var picked: CarColor? = null; var years: CarYears? = null
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true, look = CarLook(CarColor.BLACK, chosen = CarColor.BLACK)), Actions(setColor = { picked = it }, setYears = { years = it }), dark = dark) }
        go("More", "Car picture"); rule.onNodeWithContentDescription("Car years: 2023+").performScrollTo().performClick(); assertEquals(CarYears.NEW, years); rule.onNodeWithText("Runway Red").performScrollTo().performClick(); assertEquals(CarColor.RED, picked)
        rule.onNode(isSelected() and SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Role, androidx.compose.ui.semantics.Role.RadioButton)).assertTextEquals("Aurora Black Pearl"); shot("colors_" + if (dark) "dark" else "light")
    }
    @Test @Config(qualifiers = "w411dp-h3000dp-xhdpi") fun carColorsDark() = colors(true)
    @Test @Config(qualifiers = "w411dp-h3000dp-xhdpi") fun carColorsLight() = colors(false)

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
        rule.onNodeWithText("Locked").assertDoesNotExist(); rule.onNodeWithText("Unplugged").assertDoesNotExist(); rule.onNodeWithText("No data yet. Tap Refresh.").assertExists()
    }

    // ---------- The new home screen ----------

    @Test fun pillsUseTheSameQuestions() {
        var s by mutableStateOf(UiState(Screen.HOME, car = demoCar(), notify = true)); rule.setContent { NiroApp(s, actions, dark = true) }
        fun pill(says: String) = rule.onNodeWithContentDescription(says).performClick()
        pill("Locked"); assertEquals("unlocking goes to the fingerprint check", listOf(Command.UNLOCK), sent); sent.clear()
        s = s.copy(car = demoCar().copy(locked = false)); pill("Unlocked"); assertTrue("asks first", sent.isEmpty()); rule.onNodeWithText("Lock the car?").assertExists(); rule.onNode(hasText("Lock") and hasAnyAncestor(isDialog())).performClick(); assertEquals(listOf(Command.LOCK), sent); sent.clear()
        s = s.copy(car = demoCar().copy(pluggedIn = true)); pill("Plugged in"); rule.onNodeWithText("Start charging?").assertExists(); rule.onNodeWithText("Cancel").performClick(); assertTrue(sent.isEmpty())
        s = s.copy(car = demoCar().copy(pluggedIn = true, charging = true)); pill("Charging"); rule.onNodeWithText("Stop charging?").assertExists(); rule.onNodeWithText("Cancel").performClick()
        s = s.copy(car = demoCar().copy(locked = null)); pill("Lock unknown"); rule.onNodeWithText("Find my car").assertExists(); assertTrue(sent.isEmpty()); go("‹ Back")
        pill("Unplugged"); rule.onNodeWithText("Charge limits").assertExists(); assertTrue(sent.isEmpty())
    }

    @Test fun otherPillsOpenCarStatus() {
        for (says in listOf("Hood closed", "12 volt battery 81 percent", "Trunk closed", "Doors closed", "Tires OK")) assertNotNull(says, pills(demoCar(), CarLook(), Dark).firstOrNull { it.says == says })
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true), actions, dark = true) }; rule.onNodeWithText("Fault codes").assertDoesNotExist(); rule.onNodeWithContentDescription("Tires OK").performClick(); rule.onNodeWithText("Fault codes").assertExists(); assertTrue(sent.isEmpty())
    }

    @Test @Config(qualifiers = "w320dp-h700dp-xhdpi") fun pillsShowCarStatusWhenItIsOutOfSight() {
        rule.setContent { androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(2f, 2f)) { NiroApp(UiState(Screen.HOME, car = demoCar().copy(open = listOf("Trunk")), notify = true), actions, dark = true) } }
        rule.onNodeWithText("Car status").assertIsNotDisplayed(); rule.onNodeWithContentDescription("Trunk open").performScrollTo().performClick(); rule.waitForIdle(); rule.onNodeWithText("Car status").assertIsDisplayed()
    }

    @Test fun pillsSayWhatIsWrong() {
        val bad = pills(demoCar().copy(locked = false, open = listOf("Front left door", "Rear left door", "Trunk"), tiresLow = true, battery12v = 44, charging = true, pluggedIn = true, cable = 2, minutesLeft = 95), CarLook(newer = true), Dark)
        assertEquals(listOf("Hood closed", "12V 44%", "Trunk open", "2 doors open", "Unlocked", "Low tire", "Charging", "1 h 35 min left"), bad.map { it.text }); assertEquals(listOf(false, true, true, true, true, true, true, true), bad.map { it.shown })
        assertEquals("12 volt battery low, 44 percent", bad[1].says); assertEquals("Front left door, Rear left door open", bad[3].says); assertEquals(listOf(PillKind.LOCK, PillKind.PLUG), bad.filter { it.sends }.map { it.kind })
        assertEquals("12V ?", pills(demoCar().copy(battery12v = 0), CarLook(newer = true), Dark)[1].text); assertTrue("0 is not a problem", demoCar().copy(battery12v = 0).problems().isEmpty())
    }

    @Test fun busyPillsOnlyBlockCommands() {
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), busy = true, message = "Locking… waiting for the car (5 s)", notify = true), actions, dark = true) }
        rule.onNodeWithText("Locking… waiting for the car (5 s)").assertIsDisplayed(); rule.onNodeWithContentDescription("Locked").assertIsNotEnabled(); rule.onNodeWithContentDescription("Unplugged").assertIsEnabled(); rule.onNodeWithContentDescription("Hood closed").assertIsEnabled(); go("Climate"); rule.onNodeWithText("Locking… waiting for the car (5 s)").assertIsDisplayed()
    }

    @Test fun thePinComesFirstOnEveryPage() {
        var cancelled = 0; var s by mutableStateOf(UiState(Screen.HOME, Region.CANADA, car = demoCar(km = true), notify = true)); rule.setContent { NiroApp(s, Actions(cancelPin = { cancelled++; s = s.copy(pinFor = null) }), dark = true) }
        go("Climate"); s = s.copy(pinFor = Command.CLIMATE_ON); rule.onNodeWithText("Enter your Kia PIN").assertIsDisplayed(); rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; assertEquals(1, cancelled); rule.onNodeWithText("Run time").assertExists()
    }

    @Test fun backGoesOnePageAtATime() {
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true, history = sample, prefs = Prefs(lowOn = true)), actions, dark = true) }; fun back() = rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        go("Charge", "View all sessions", "Charging settings", "Low-rate hours", "Find my plan"); rule.onNodeWithText("Power company, as on your bill").assertExists(); back(); rule.onNodeWithText("Hours").assertExists(); back(); rule.onNodeWithText("Home GPS").assertExists(); back(); rule.onNodeWithText("Charging sessions").assertExists(); back(); rule.onNodeWithText("Charge limits").assertExists(); back(); rule.onNodeWithText("Mileage and service").assertExists()
    }

    @Test fun questionsShowOnTheirOwnPage() { rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true), actions, dark = true) }; go("Climate"); rule.onNodeWithContentDescription("Start, Climate").performClick(); rule.onNodeWithText("Start climate at 72°F?").assertExists(); rule.onNode(hasText("Start") and hasAnyAncestor(isDialog())).performClick(); assertEquals(listOf(Command.CLIMATE_ON), sent) }

    @Test fun refreshAndWake() { var n = 0; rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true), Actions(refresh = { n++ }, run = { sent += it }), dark = true) }; go("Refresh"); assertEquals(1, n); go("More", "Refresh from the car"); assertTrue("asks first", sent.isEmpty()); rule.onNode(hasText("Refresh") and hasAnyAncestor(isDialog())).performClick(); assertEquals(listOf(Command.WAKE), sent) }

    @Test fun aNewPlanBringsItsPrices() {
        var s by mutableStateOf(UiState(Screen.HOME, car = demoCar(), notify = true, prefs = Prefs(price = 0.14, lowOn = true, lowPrice = 0.05))); rule.setContent { NiroApp(s, Actions(setPrefs = { s = s.copy(prefs = it) }), dark = true) }
        go("Charge", "Charging settings", "Low-rate hours"); rule.onNodeWithText("Low rate, in cents per kWh").assertTextContains("5"); go("Find my plan", "Austin Energy"); val plan = Plans.load(rule.activity).first { it.company == "Austin Energy" }; rule.onAllNodesWithText(plan.name)[0].performClick(); rule.onNodeWithText("Use this plan").performClick()
        rule.onNodeWithText("Low rate, in cents per kWh").assertTextContains(cents(s.prefs.rates().low)); rule.onNodeWithText("Regular rate, in cents per kWh").assertTextContains(cents(s.prefs.rates().regular)); rule.onNodeWithText("Save prices").assertIsNotEnabled()
    }

    @Test fun turningThePhoneKeepsThePage() {
        val again = androidx.compose.ui.test.junit4.StateRestorationTester(rule); again.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true), actions, dark = true) }
        go("More", "Setup guide"); again.emulateSavedInstanceStateRestore(); rule.onNodeWithText("Add small").assertExists(); go("‹ Back"); rule.onNodeWithText("Car and display").assertExists()
    }

    @Test fun carStatusOpensForAProblemFoundElsewhere() {
        var s by mutableStateOf(UiState(Screen.HOME, car = demoCar(), notify = true)); rule.setContent { NiroApp(s, actions, dark = true) }
        go("Lock"); s = s.copy(car = demoCar().copy(tiresLow = true)); go("‹ Back"); rule.onNodeWithText("Low pressure").assertExists(); go("Car status"); rule.onNodeWithText("Low pressure").assertDoesNotExist(); go("Lock", "‹ Back"); rule.onNodeWithText("Low pressure").assertDoesNotExist()
    }

    @Test fun signingOutForgetsTheEmail() {
        var s by mutableStateOf(UiState(Screen.SIGN_IN)); rule.setContent { NiroApp(s, actions, dark = true) }; rule.onNodeWithText("Email").performTextInput("me@example.com"); s = UiState(Screen.ENTER_CODE, code = SignIn.NeedsCode("", "x", "", "a***")); rule.waitForIdle(); s = UiState(Screen.SIGN_IN); rule.onNodeWithText("me@example.com").assertExists()
        s = UiState(Screen.HOME, car = demoCar(), notify = true); rule.waitForIdle(); s = UiState(Screen.SIGN_IN); rule.onNodeWithText("me@example.com").assertDoesNotExist()
    }

    @Test fun anUpdateShowsWhereItWasLookedFor() { var got = 0; rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true, update = Update(Version(listOf(9, 0), null), "Things.", "x")), Actions(getUpdate = { got++ }), dark = true) }; go("More"); rule.onNodeWithText("Download").performScrollTo().performClick(); assertEquals(1, got) }

    @Test @Config(qualifiers = "w891dp-h411dp-land-xhdpi") fun onItsSide() { rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true, message = "Locking…"), actions, dark = true) }; shot("home_side"); rule.onNodeWithText("Locking…").assertIsDisplayed() }

    @Test fun oldClimateMayBeOff() {
        val now = java.time.Instant.now();
        fun car(min: Long) = demoCar().copy(climateOn = true, updated = now.minusSeconds(min * 60))
        assertFalse(car(29).climateMayBeOff(0, now)); assertTrue(car(31).climateMayBeOff(0, now)); assertFalse("just started again", car(300).climateMayBeOff(now.toEpochMilli() - 60_000, now)); assertFalse(car(300).copy(climateOn = false).climateMayBeOff(0, now))
        rule.setContent { NiroApp(UiState(Screen.HOME, car = car(45), notify = true), actions, dark = true) }; rule.onNodeWithText("May be off by now").assertExists(); rule.onNodeWithContentDescription("Stop, Climate").assertIsEnabled(); go("Climate"); rule.onNodeWithText("Run time").assertExists()
    }

    @Test fun olderBatterySaysSo() { val now = java.time.Instant.now(); rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(km = true).copy(updated = now.minusSeconds(120), batteryAt = now.minusSeconds(3 * 3600)), notify = true), actions, dark = true) }; rule.onNodeWithText("Updated 2 min ago · battery from 3 hr ago").assertExists() }

    /** On a tester's phone the page slid under the clock after coming back from another one. */
    @Test @Config(qualifiers = "w411dp-h700dp-xhdpi") fun keepsClearOfTheClock() {
        rule.runOnUiThread { androidx.core.view.WindowCompat.setDecorFitsSystemWindows(rule.activity.window, false) }; rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true), actions, dark = true) }; rule.waitForIdle()
        val bar = android.view.WindowInsets.Builder().setInsets(android.view.WindowInsets.Type.statusBars(), android.graphics.Insets.of(0, 100, 0, 0)).build(); rule.runOnUiThread { rule.activity.window.decorView.dispatchApplyWindowInsets(bar) }; rule.waitForIdle()
        fun top() = rule.onNodeWithText("My Niro").fetchSemanticsNode().boundsInRoot.top
        val before = top(); assertTrue("$before", before >= 100); go("Charge", "‹ Back", "More", "Setup guide", "‹ Back", "‹ Back"); rule.onNodeWithText("My Niro").performScrollTo(); rule.waitForIdle(); assertTrue("${top()}", top() >= 100)
        rule.onNodeWithText("Refresh").performScrollTo(); rule.waitForIdle(); val v = rule.activity.window.decorView; val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888); rule.runOnUiThread { v.draw(android.graphics.Canvas(b)) }
        assertTrue("scrolled", top() < before); val bg = b.getPixel(1, 1); for (y in 0 until 100) for (x in 0 until b.width step 3) assertEquals("nothing behind the clock at $x, $y", bg, b.getPixel(x, y))
    }

    @Test fun preconditioningAndCarData() {
        var copied = ""; var s by mutableStateOf(UiState(Screen.HOME, car = demoCar(km = true).copy(preconditioning = true), notify = true, details = "Canada\nSaved: {}", kind = CarKind(year = 2024, trim = "Wind+")))
        rule.setContent { NiroApp(s, Actions(copyReport = { copied = it }), dark = true) }; go("Car status"); rule.onNodeWithText("Battery preconditioning").assertExists(); go("Charge"); rule.onNodeWithText("Battery preconditioning").assertExists(); rule.onNodeWithText("On").assertExists(); shot("precondition"); go("‹ Back", "More", "Copy car data")
        assertEquals("2024 Niro EV Wind+\nUpdated 5 min ago\nPreconditioning: on\n\nCanada\nSaved: {}", copied)
        s = s.copy(details = null, car = demoCar()); rule.onNodeWithText("Copy car data").assertDoesNotExist(); go("‹ Back", "Charge"); rule.onNodeWithText("Battery preconditioning").assertDoesNotExist()
    }

    // ---------- EV3, EV6 and EV9 ----------

    @Test fun otherCars() {
        var got: Double? = -1.0; var s by mutableStateOf(UiState(Screen.HOME, testing = true, car = demoCar(), notify = true, carName = "Six", look = CarLook(newer = true, model = Model.EV6), kind = CarKind(Model.EV6, 2023)))
        rule.setContent { NiroApp(s, Actions(pickPack = { got = it }), dark = true) }; rule.onNodeWithText("Which battery does your EV6 have?").assertExists(); rule.onNodeWithText("77.4 kWh, long range", substring = true).assertExists(); rule.onNodeWithText("84 kWh").assertDoesNotExist(); shot("ev6_home")
        rule.onNodeWithText("58 kWh").performClick(); assertEquals(58.0, got!!, 0.0); rule.onNodeWithText("Not sure").performClick(); assertNull(got); s = s.copy(kind = CarKind(Model.EV6, 2023, picked = 58.0)); rule.onNodeWithText("Not sure").assertDoesNotExist()
        go("More"); rule.onNodeWithContentDescription("Battery: 58 kWh, standard range").performScrollTo().assertIsSelected(); rule.onNodeWithText("EV6, white").performScrollTo().performClick(); rule.onNodeWithText("Car years").assertDoesNotExist(); rule.onNodeWithText("comes in white only", substring = true).assertExists()
        go("What's new", "Help test this beta"); rule.onNodeWithText("Your EV3, EV6 or EV9").assertExists()
    }
    @Test fun aNiroIsNotAsked() { rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true), actions, dark = true) }; rule.onNodeWithText("Which battery", substring = true).assertDoesNotExist(); go("More"); rule.onNodeWithText("Battery size").assertDoesNotExist() }

    // ---------- Preheat ----------

    private var asked: Preheat? = null
    private fun preheat(v: PreheatView, two: Boolean = false, dark: Boolean = true) {
        var x by mutableStateOf(v)
        rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), notify = true, preheat = x, cars = if (two) listOf(Car(0, "Blue", ""), Car(1, "Work", "")) else listOf(Car(0, "Blue", ""))), Actions(setPreheat = { asked = it; x = x.copy(set = it) }), dark = dark) }; if (BuildConfig.BETA_FEATURES) go("Schedules") else go("Climate", "Preheat")
    }
    private val soon = java.time.LocalDate.now().plusDays(1).atTime(7, 30).atZone(java.time.ZoneId.systemDefault()).toInstant()
    private val dues = listOf(Due("a", null, soon, soon.minusSeconds(600)), Due("b", "Dentist", soon.plusSeconds(3600), soon.plusSeconds(3000), soon.plusSeconds(5400)))

    @Test fun preheatStartsOff() { preheat(PreheatView()); rule.onNodeWithText("Regular times").assertDoesNotExist(); rule.onNodeWithText("without asking", substring = true).performClick(); assertTrue(asked!!.on); rule.onNodeWithText("Regular times").assertExists(); rule.onNodeWithText("Nothing yet.", substring = true).assertExists() }

    @Test fun preheatPage() {
        preheat(PreheatView(Preheat(on = true, times = listOf(LeaveTime(450, LeaveTime.WORKDAYS)), calendar = true), dues, listOf(CalendarInfo(1, "Family")), "Dec 28: Blue: heating to 72°F."), two = true)
        rule.onNodeWithText("Weekdays").assertExists(); rule.onNodeWithText("Dentist at", substring = true).performScrollTo().performClick(); assertEquals(setOf("b"), asked!!.skipped); rule.onNodeWithText("Skipped", substring = true).performClick(); assertTrue(asked!!.skipped.isEmpty())
        rule.onNodeWithText("Family").performScrollTo().performClick(); assertEquals(setOf(1L), asked!!.calendarsOff); rule.onNodeWithContentDescription("Raise Leave before the event").performScrollTo().performClick(); assertEquals(35, asked!!.travel)
        rule.onNodeWithContentDescription("Lower Lowest battery, unplugged").performScrollTo().performClick(); assertEquals(25, asked!!.floor); rule.onNodeWithContentDescription("Car: Work").performScrollTo().performClick(); assertEquals(1, asked!!.slot); rule.onNodeWithText("Uses the climate settings of Work", substring = true).assertExists(); shot("preheat_page")
    }

    @Test fun preheatTimes() {
        preheat(PreheatView(Preheat(on = true))); go("Add a time"); rule.onNodeWithText("Sat").performClick(); rule.onNodeWithText("Save").performClick(); assertEquals(LeaveTime(450, LeaveTime.WORKDAYS + java.time.DayOfWeek.SATURDAY), asked!!.times.single())
        rule.onNodeWithText("Mon, Tue", substring = true).performScrollTo().performClick(); rule.onNodeWithText("Delete").performClick(); assertTrue(asked!!.times.isEmpty())
    }

    @Test fun preheatSaysWhatIsMissing() { preheat(PreheatView(Preheat(on = true, calendar = true), calendarAllowed = false, exact = false, pinMissing = true), dark = false); rule.onNodeWithText("It can't start on time").assertExists(); rule.onNodeWithText("Your Kia PIN is needed").assertExists(); rule.onNodeWithText("Leave before the event").assertDoesNotExist() }
    @Test fun noPreheatForTheMadeUpCar() { rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar(), demo = true), actions, dark = true) }; go("Climate"); rule.onNodeWithText("Preheat").assertDoesNotExist() }

    @Test fun findMyCar() { rule.setContent { NiroApp(UiState(Screen.HOME, car = demoCar().copy(spot = Spot(1.0, 2.0)), notify = true), actions, dark = true) }; go("Lock"); rule.onNodeWithContentDescription("Find, Find my car").performClick(); assertEquals(listOf(Command.FIND), sent) }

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
        rule.onNodeWithText("32,412 km", substring = true).assertExists()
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
