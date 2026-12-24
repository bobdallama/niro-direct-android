package io.github.bobdallama.nirodirect

import android.app.Application
import android.app.job.JobScheduler
import android.appwidget.AppWidgetManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h2100dp-xhdpi")
class WidgetTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val jobs = app.getSystemService(JobScheduler::class.java)
    private val calls = mutableListOf<String>()

    @After fun lineIsFree() = assertFalse(kiaLine.isLocked)

    /** Fails on anything but reading: a widget must never send a command or wake the car. */
    private fun kia(login: Boolean = true, read: () -> CarStatus = { demoCar() }): KiaService = object : KiaService by nothingElse {
        override val hasLogin get() = login.also { calls += "getHasLogin" }
        override val carName get() = "My Niro".also { calls += "getCarName" }
        override val cars get() = if (many) listOf(Car(0, "Blue", ""), Car(1, "Work", "")) else emptyList()
        override var slot = 0
        override fun use(slot: Int) { this.slot = slot; used += slot }
        override fun status() = run { calls += "status"; read() }
    }
    private var many = false
    private val used = mutableListOf<Int>()
    private val nothingElse = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(KiaService::class.java)) { _, m, _ -> throw AssertionError("a widget called ${m.name}") } as KiaService

    private fun add(kind: Class<out CarWidget> = MediumWidget::class.java) =
        shadowOf(AppWidgetManager.getInstance(app)).createWidget(kind, R.layout.widget_loading)

    private fun draw(medium: Boolean, dark: Boolean = true, w: Int = if (medium) 340 else 160, h: Int = 170, shot: String? = null): View {
        val c = app.createConfigurationContext(Configuration(app.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO })
        val v = Widgets.views(app, medium).apply(c, FrameLayout(c))
        val d = c.resources.displayMetrics.density
        fun px(dp: Int) = View.MeasureSpec.makeMeasureSpec((dp * d).toInt(), View.MeasureSpec.EXACTLY)
        v.measure(px(w), px(h)); v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        if (shot != null) {
            val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
            File("build/shots").apply { mkdirs() }.resolve("$shot.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        return v
    }
    private fun View.text(id: Int) = findViewById<TextView>(id).text.toString()
    /** Every visible text is inside each of the boxes around it. */
    private fun View.fits() = listOf(R.id.name, R.id.soc, R.id.range, R.id.line, R.id.time).map { findViewById<TextView>(it) }.filter { it.visibility == View.VISIBLE }.forEach { t ->
        var y = t.top; var p = t.parent as View
        while (true) {
            assertTrue("${resources.getResourceEntryName(t.id)} is cut off: $y + ${t.height} in ${p.height}", y >= p.paddingTop && y + t.height <= p.height - p.paddingBottom && t.height >= t.layout.height && t.width > 0)
            if (p === this) break
            y += p.top; p = p.parent as View
        }
    }

    @Test fun showsTheCar() {
        Widgets.save(app, "My Niro", demoCar())
        for (dark in listOf(true, false)) { val n = if (dark) "dark" else "light"; draw(false, dark, shot = "widget_small_$n"); draw(true, dark, shot = "widget_medium_$n") }
        val v = draw(true); assertEquals("73%", v.text(R.id.soc)); assertEquals("217 mi", v.text(R.id.range)); assertEquals("Locked", v.text(R.id.line)); assertEquals("Unlock", v.text(R.id.lock))
        assertTrue(v.text(R.id.time), v.text(R.id.time).startsWith("As of "))
        val busy = demoCar(km = true).copy(soc = 12, locked = false, climateOn = true, charging = true, updated = Instant.parse("2026-01-02T12:00:00Z"))
        Widgets.save(app, "My Niro", busy); assertEquals("climate from long ago is over", "Unlocked · Charging", draw(true).text(R.id.line))
        Widgets.save(app, "My Niro", busy.copy(updated = Instant.now()))
        val b = draw(true, shot = "widget_medium_busy"); draw(false, shot = "widget_small_busy")
        assertEquals("349 km", b.text(R.id.range)); assertEquals("Unlocked · Climate on · Charging", b.text(R.id.line)); assertEquals("Lock", b.text(R.id.lock)); assertEquals("Stop climate", b.text(R.id.climate))
        draw(true, w = 276, h = 150, shot = "widget_medium_tight").fits(); draw(false, w = 130, h = 150, shot = "widget_small_tight").fits()
    }

    @Test @Config(fontScale = 1.3f) fun fitsLargeText() {
        Widgets.save(app, "My Niro", demoCar().copy(soc = 100)); draw(true, shot = "widget_medium_large_text").fits(); draw(false, shot = "widget_small_large_text").fits()
    }

    @Test fun problemsAndTimeLeft() {
        val charging = demoCar().copy(charging = true, pluggedIn = true, cable = 2, minutesLeft = 95)
        Widgets.save(app, "My Niro", charging); assertEquals("Locked · Charging, 1 h 35 min left", draw(true, shot = "widget_medium_charging").text(R.id.line))
        draw(false, shot = "widget_small_charging").let { assertEquals("1 h 35 min left", it.text(R.id.extra)); assertEquals(View.GONE, it.findViewById<View>(R.id.name).visibility); it.fits() }
        Widgets.save(app, "My Niro", charging.copy(open = listOf("Trunk"), tiresLow = true, battery12v = 48))
        assertEquals("Locked · Low tire · Trunk open · 12V 48% · Charging, 1 h 35 min left", draw(true, shot = "widget_medium_problems").text(R.id.line))
        draw(false, shot = "widget_small_problems").let { assertEquals("Low tire · Trunk open · 12V 48%", it.text(R.id.extra)); it.fits() }; draw(false, w = 130, h = 150).fits(); draw(true, w = 276, h = 150).fits()
        Widgets.save(app, "Blue", charging, 0, many = true); draw(false).let { assertEquals("two cars keep the name", View.VISIBLE, it.findViewById<View>(R.id.name).visibility); assertEquals(View.GONE, it.findViewById<View>(R.id.range).visibility) }
        val tall = add(SmallWidget::class.java); Widgets.choose(app, tall, 0); val m = AppWidgetManager.getInstance(app)
        fun range() = shadowOf(m).getViewFor(tall).findViewById<View>(R.id.range).visibility
        assertEquals(View.GONE, range()); m.updateAppWidgetOptions(tall, android.os.Bundle().apply { putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 200) }); Widgets.draw(app); assertEquals("room for everything", View.VISIBLE, range())
    }

    @Test fun looks() {
        Widgets.save(app, "My Niro", demoCar()); val p = app.getSharedPreferences("settings", 0)
        fun middle(phoneDark: Boolean, shot: String): Int { val v = draw(true, phoneDark, shot = shot); val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b)); return b.getPixel(v.width / 2, 12) }
        fun ink(phoneDark: Boolean) = draw(true, phoneDark).findViewById<TextView>(R.id.line).currentTextColor
        val light = app.getColor(R.color.l_bg); val dark = app.getColor(R.color.d_bg)
        assertEquals(listOf(light, dark), listOf(middle(false, "look_auto_light"), middle(true, "look_auto_dark")))
        Prefs(look = WidgetLook.DARK).save(p); assertEquals(listOf(dark, dark), listOf(middle(false, "look_dark"), middle(true, "look_dark2"))); assertEquals(app.getColor(R.color.d_text), ink(false))
        Prefs(look = WidgetLook.LIGHT).save(p); assertEquals(listOf(light, light), listOf(middle(false, "look_light"), middle(true, "look_light2"))); assertEquals(app.getColor(R.color.l_text), ink(true))
    }

    @Test fun carPictures() {
        Widgets.save(app, "My Niro", demoCar()); val p = app.getSharedPreferences("settings", 0)
        fun picture(v: View) = shadowOf(v.findViewById<android.widget.ImageView>(R.id.car).drawable).createdFromResId
        assertEquals(R.drawable.car19_white, picture(draw(true)))
        for (c in CarColor.entries) { CarLook.color(p, 0, c); assertEquals(c.picture ?: R.drawable.car19_white, picture(draw(true, shot = "widget_color_${c.name.lowercase()}_dark"))) }
        CarLook.years(p, 0, CarYears.NEW)
        for (c in CarColor.entries) { CarLook.color(p, 0, c); assertEquals(c.newer, picture(draw(true, shot = "widget23_${c.name.lowercase()}_dark"))); draw(true, dark = false, shot = "widget23_${c.name.lowercase()}_light") }
        CarLook.years(p, 0, CarYears.OLD); assertEquals("no green older car", R.drawable.car19_white, picture(draw(true))); CarLook.years(p, 0, CarYears.NEW); assertEquals(R.drawable.car23_green, picture(draw(true)))
        File(app.filesDir, "photo0.jpg").outputStream().use { Bitmap.createBitmap(900, 600, Bitmap.Config.ARGB_8888).apply { eraseColor(-0xff8800) }.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        CarLook.photo(p, 0, 5); val v = draw(true, shot = "widget_photo").findViewById<android.widget.ImageView>(R.id.car).drawable as android.graphics.drawable.BitmapDrawable; assertTrue("small enough for a widget", v.bitmap.byteCount < 1_000_000)
        File(app.filesDir, "photo0.jpg").delete(); assertEquals("falls back", R.drawable.car23_green, picture(draw(true)))
    }

    @Test fun backgroundReadingsAreWrittenDown() { Widgets.load(app, kia()); assertEquals(1, HistoryFile.read(app, 0).log.size) }

    @Test fun unknownIsNotShownAsLocked() {
        Widgets.save(app, "My Niro", demoCar().copy(locked = null, soc = null, range = null, updated = null))
        val v = draw(true); assertEquals("Lock unknown", v.text(R.id.line)); assertEquals("--", v.text(R.id.soc)); assertEquals("Lock", v.text(R.id.lock))
    }

    /** The pretend Android in these tests does not check this, but a real one crashes the app. */
    @Test fun mayWaitForAConnection() = assertTrue(android.Manifest.permission.ACCESS_NETWORK_STATE in
        app.packageManager.getPackageInfo(app.packageName, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions!!)

    @Test fun savesNoPosition() {
        Widgets.save(app, "My Niro", demoCar().copy(spot = Spot(12.5, 34.5)))
        assertFalse(app.getSharedPreferences("settings", 0).all.values.any { "12.5" in it.toString() || "34.5" in it.toString() })
    }

    @Test fun buttonsOnlyOpenTheApp() {
        Widgets.save(app, "My Niro", demoCar()); val v = draw(true)
        fun tap(id: Int) = v.findViewById<View>(id).performClick().let { shadowOf(app).nextStartedActivity }
        for ((id, c) in listOf(R.id.lock to "UNLOCK", R.id.climate to "CLIMATE_ON", android.R.id.background to null)) {
            val i = tap(id); assertEquals(MainActivity::class.java.name, i.component!!.className); assertEquals(c, i.getStringExtra(Widgets.COMMAND))
        }
    }

    @Test fun readsOnlyWhileThereIsAWidget() {
        Widgets.save(app, "My Niro", demoCar()); assertTrue(jobs.allPendingJobs.isEmpty())
        add(); assertEquals(setOf(2, 3), jobs.allPendingJobs.map { it.id }.toSet())
        Widgets.load(app, kia()); assertEquals("73%", draw(true).text(R.id.soc)); assertEquals(setOf("getHasLogin", "status", "getCarName"), calls.toSet())
        Widgets.signedOut(app); val v = draw(true, shot = "widget_signed_out")
        assertEquals("Open the app to sign in", v.text(R.id.empty)); assertEquals(View.GONE, v.findViewById<View>(R.id.body).visibility)
    }

    @Test fun interruptedRefreshDoesNotSayRefreshingForever() {
        Widgets.save(app, "My Niro", demoCar()); add(); assertEquals("Refreshing…", draw(true).text(R.id.time))
        Widgets.interrupted(app); assertTrue(draw(true).text(R.id.time).startsWith("As of "))
    }

    @Test fun eachWidgetHasItsOwnCar() {
        val a = add(); val b = add(SmallWidget::class.java); many = true; Widgets.choose(app, a, 0); Widgets.choose(app, b, 1); var n = 0
        Widgets.load(app, kia { if (n++ == 0) demoCar() else demoCar().copy(soc = 20) }); assertEquals(setOf(0, 1), used.toSet())
        fun text(id: Int) = shadowOf(AppWidgetManager.getInstance(app)).getViewFor(id).findViewById<TextView>(R.id.soc).text.toString()
        assertEquals(setOf("73%", "20%"), setOf(text(a), text(b)))
        Widgets.views(app, true, 1).apply(app, FrameLayout(app)).findViewById<View>(R.id.lock).performClick()
        assertEquals("the button carries its car", 1, shadowOf(app).nextStartedActivity.getIntExtra(Widgets.SLOT, -1))
        Widgets.load(app, kia { throw CarGoneException("Work") }); assertEquals("Kia no longer lists this car", draw(true).text(R.id.empty))
        Widgets.removed(app, intArrayOf(b)); assertFalse(app.getSharedPreferences("settings", 0).contains("widgetSlot$b"))
    }

    @Test fun newWidgetAsksOnlyWhenThereAreSeveralCars() {
        fun shown(id: Int): String = shadowOf(AppWidgetManager.getInstance(app)).getViewFor(id).run { if (findViewById<View>(R.id.body).visibility == View.VISIBLE) text(R.id.soc) else text(R.id.empty) }
        val old = add(); Widgets.save(app, "Blue", demoCar()); assertEquals("73%", shown(old))
        many = true; Widgets.load(app, kia()); assertEquals("keeps its car when a second one appears", "73%", shown(old))
        val new = add(); assertEquals("Tap to choose a car", shown(new)); used.clear(); Widgets.load(app, kia()); assertEquals("not read before someone chooses", listOf(0), used)
        shadowOf(AppWidgetManager.getInstance(app)).getViewFor(new).findViewById<View>(android.R.id.background).performClick()
        shadowOf(app).nextStartedActivity.let { assertEquals(WidgetSetup::class.java.name, it.component!!.className); assertEquals(new, it.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1)) }
        Widgets.choose(app, new, 1); Widgets.load(app, kia()); assertEquals("73%", shown(new)); assertTrue(1 in used)
    }

    @Test fun widgetsFromAnOlderVersionKeepTheFirstCar() {
        val old = add(); many = true; Widgets.save(app, "Work", demoCar().copy(soc = 20), 1, true); Widgets.save(app, "Blue", demoCar(), 0, true)
        assertEquals("73%", shadowOf(AppWidgetManager.getInstance(app)).getViewFor(old).findViewById<TextView>(R.id.soc).text.toString())
    }

    @Test fun widgetOfAnotherCarSwitchesFirst() {
        val cars = listOf(Car(0, "Blue", ""), Car(1, "Work", "")); val log = mutableListOf<String>()
        var s by mutableStateOf(UiState(Screen.HOME, car = demoCar(), cars = cars, carName = "Blue", asked = Asked(Command.LOCK, 1)))
        rule.setContent { NiroApp(s, Actions(run = { log += "run $it for ${s.carName}" }, askShown = { s = s.copy(asked = null) }, choose = { log += "choose $it"; s = s.copy(slot = it, carName = "Work", busy = true, car = null) }), dark = true) }
        rule.waitForIdle(); assertEquals(listOf("choose 1"), log); rule.onNode(isDialog()).assertDoesNotExist()
        s = s.copy(busy = false, car = demoCar()); rule.onNodeWithText("Work: Lock the car?").assertExists()
        rule.onNode(hasText("Lock") and hasAnyAncestor(isDialog()) and hasClickAction()).performClick(); assertEquals("run LOCK for Work", log.last())
    }

    @Test fun signedOutAsksKiaNothing() { add(); Widgets.load(app, kia(login = false)); assertEquals(listOf("getHasLogin"), calls) }

    @Test fun stopsAfterRefusalsSoKiaDoesNotLockTheAccount() {
        Widgets.save(app, "My Niro", demoCar()); add()
        repeat(5) { Widgets.load(app, kia { throw IOException() }) }; assertEquals("No connection to Kia", draw(true).text(R.id.time))
        calls.clear(); repeat(6) { Widgets.load(app, kia { throw KiaException("wrong password") }) }
        assertEquals(3, calls.count { it == "status" }); assertEquals("73%", draw(true).text(R.id.soc)); assertEquals("Open the app to refresh", draw(true).text(R.id.time))
        Widgets.interrupted(app); assertEquals("Open the app to refresh", draw(true).text(R.id.time))
        assertFalse(jobs.allPendingJobs.any { it.id == 2 })
        Widgets.save(app, "My Niro", demoCar()); assertTrue("the app got through", jobs.allPendingJobs.any { it.id == 2 })
        calls.clear(); repeat(3) { Widgets.load(app, kia { throw KiaException("code", signIn = true) }) }; assertEquals(1, calls.count { it == "status" })
        assertEquals("Open the app to sign in", draw(true).text(R.id.time))
    }

    @Test fun waitsWhileTheAppTalksToKia() {
        assertTrue(kiaLine.tryLock()); try { Widgets.load(app, kia()) } finally { kiaLine.unlock() }
        assertTrue(calls.isEmpty())
    }

    @Test fun appAsksBeforeAWidgetCommand() {
        val sent = mutableListOf<Command>(); var s by mutableStateOf(UiState(Screen.HOME, car = demoCar(), busy = true, asked = Asked(Command.CLIMATE_ON, 0)))
        rule.setContent { NiroApp(s, Actions(run = { sent += it }, askShown = { s = s.copy(asked = null) }), dark = true) }
        rule.onNode(isDialog()).assertDoesNotExist()
        s = s.copy(busy = false); rule.onNodeWithText("Start climate at 72°F?").assertExists(); assertTrue(sent.isEmpty()); assertNull(s.asked)
        rule.onNodeWithText("Cancel").performClick(); rule.waitForIdle(); assertTrue(sent.isEmpty())
        s = s.copy(asked = Asked(Command.LOCK, 0)); rule.onNodeWithText("Lock the car?").assertExists(); assertTrue(sent.isEmpty())
        rule.onNode(hasText("Lock") and hasAnyAncestor(isDialog()) and hasClickAction()).performClick(); assertEquals(listOf(Command.LOCK), sent)
        s = s.copy(asked = Asked(Command.UNLOCK, 0)); rule.waitForIdle(); assertEquals("goes to the fingerprint check in MainActivity", Command.UNLOCK, sent.last())
        s = s.copy(asked = Asked(Command.LOCK, 0), car = null); rule.waitForIdle(); rule.onNode(isDialog()).assertDoesNotExist(); assertEquals(2, sent.size)
    }
}
