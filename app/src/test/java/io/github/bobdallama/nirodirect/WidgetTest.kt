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
        override fun status() = run { calls += "status"; read() }
    }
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
        Widgets.save(app, "My Niro", demoCar(km = true).copy(soc = 12, locked = false, climateOn = true, charging = true, updated = Instant.parse("2026-01-02T12:00:00Z")))
        val b = draw(true, shot = "widget_medium_busy"); draw(false, shot = "widget_small_busy")
        assertEquals("349 km", b.text(R.id.range)); assertEquals("Unlocked · Climate on · Charging", b.text(R.id.line)); assertEquals("Lock", b.text(R.id.lock)); assertEquals("Stop climate", b.text(R.id.climate))
        draw(true, w = 276, h = 150, shot = "widget_medium_tight").fits(); draw(false, w = 130, h = 150, shot = "widget_small_tight").fits()
    }

    @Test @Config(fontScale = 1.3f) fun fitsLargeText() {
        Widgets.save(app, "My Niro", demoCar().copy(soc = 100)); draw(true, shot = "widget_medium_large_text").fits(); draw(false, shot = "widget_small_large_text").fits()
    }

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
        val sent = mutableListOf<Command>(); var s by mutableStateOf(UiState(Screen.HOME, car = demoCar(), busy = true, asked = Command.CLIMATE_ON))
        rule.setContent { NiroApp(s, Actions(run = { sent += it }, askShown = { s = s.copy(asked = null) }), dark = true) }
        rule.onNode(isDialog()).assertDoesNotExist()
        s = s.copy(busy = false); rule.onNodeWithText("Start climate at 72°F?").assertExists(); assertTrue(sent.isEmpty()); assertNull(s.asked)
        rule.onNodeWithText("Cancel").performClick(); rule.waitForIdle(); assertTrue(sent.isEmpty())
        s = s.copy(asked = Command.LOCK); rule.onNodeWithText("Lock the car?").assertExists(); assertTrue(sent.isEmpty())
        rule.onNode(hasText("Lock") and hasAnyAncestor(isDialog()) and hasClickAction()).performClick(); assertEquals(listOf(Command.LOCK), sent)
        s = s.copy(asked = Command.UNLOCK); rule.waitForIdle(); assertEquals("goes to the fingerprint check in MainActivity", Command.UNLOCK, sent.last())
        s = s.copy(asked = Command.LOCK, car = null); rule.waitForIdle(); rule.onNode(isDialog()).assertDoesNotExist(); assertEquals(2, sent.size)
    }
}
