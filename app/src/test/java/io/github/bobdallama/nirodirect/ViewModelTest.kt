package io.github.bobdallama.nirodirect

import android.app.Application
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ViewModelTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val sent = mutableListOf<String>()

    private inner class FakeCar(val canada: Boolean) : KiaService {
        var pin: String? = null
        override val hasLogin = true
        override val carName = "Car"
        override fun signIn(user: String, password: String) = SignIn.Done
        override fun sendCode(need: SignIn.NeedsCode, byText: Boolean) = need
        override fun verifyCode(need: SignIn.NeedsCode, code: String) {}
        override val needsPin get() = canada && pin == null
        override fun savePin(pin: String) { this.pin = pin }
        override fun status() = demoCar().copy(spot = Spot(1.0, 2.0).takeIf { !canada })
        override fun forget() {}
        private fun did(s: String): Outcome { sent += s; return Outcome.DONE }
        override fun lock(tick: (Int) -> Unit) = did("lock")
        override fun unlock(tick: (Int) -> Unit) = did("unlock")
        override fun startCharge(tick: (Int) -> Unit) = did("charge")
        override fun stopCharge(tick: (Int) -> Unit) = did("stop charge")
        override fun startClimate(temp: Int, minutes: Int, extras: Extras, tick: (Int) -> Unit) = did("climate $temp $minutes ${extras.text()}".trim())
        override fun setLimits(ac: Int, dc: Int, tick: (Int) -> Unit) = did("limits $ac $dc")
        override fun spot() = Spot(3.0, 4.0).also { sent += "spot" }
        override fun stopClimate(tick: (Int) -> Unit) = did("stop climate")
        override fun wake(tick: (Int) -> Unit) = did("wake")
    }

    private fun model(region: Region = Region.US, releases: () -> String = { "[]" }): CarViewModel {
        val store = MemoryStore().apply { set(Keys.REGION, region.name) }
        return CarViewModel(app, store, { FakeCar(it == Region.CANADA) }, releases).also { m -> until { m.state.value.car != null && !m.state.value.busy } }
    }

    private fun until(done: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!done()) { check(System.currentTimeMillis() < end) { "took too long" }; shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500)); Thread.sleep(5) }
    }
    private fun CarViewModel.settle() = until { !state.value.busy }

    @Test fun presetsAreKeptAndStartedAsSaved() {
        val m = model(); m.setTemp(70); m.setExtras(Extras(defrost = true, driver = Seat.HEAT)); m.savePreset(" Winter ")
        m.setTemp(65); m.setExtras(Extras()); m.savePreset("Summer")
        val again = model(); assertEquals(listOf("Winter", "Summer"), again.state.value.presets.map { it.name })
        again.startPreset(again.state.value.presets[0]); again.settle()
        again.run(Command.CLIMATE_ON); again.settle()
        assertEquals("the settings on screen do not change", listOf("climate 70 10 Defrost, driver seat heat", "climate 65 10"), sent)
        again.savePreset("winter"); assertEquals(listOf(65, 65), again.state.value.presets.map { it.temp })
        again.deletePreset(again.state.value.presets[0]); assertEquals(1, model().state.value.presets.size)
        for (i in 1..12) again.savePreset("p$i"); assertEquals(MAX_PRESETS, again.state.value.presets.size)
        again.setRegion(Region.CANADA); assertTrue(model(Region.CANADA).state.value.presets.isEmpty())
    }

    @Test fun presetSurvivesThePinQuestion() {
        val m = model(Region.CANADA); m.savePreset("Mine"); m.setTemp(25)
        m.startPreset(m.state.value.presets[0]); m.settle(); assertEquals(Command.CLIMATE_ON, m.state.value.pinFor); assertTrue(sent.isEmpty())
        m.enterPin("1234"); m.settle(); assertEquals(listOf("climate 22 10"), sent)
    }

    @Test fun limitsSendBothValues() {
        val m = model(); m.pickLimits(70, 90); assertNull("same as the car", m.state.value.pickDc)
        m.run(Command.LIMITS); m.settle(); assertEquals(listOf("limits 70 90"), sent)
        assertEquals(70, m.state.value.car!!.limitAc); assertNull(m.state.value.pickAc)
    }

    @Test fun findMyCar() {
        val us = model(); us.run(Command.FIND); assertEquals(Spot(1.0, 2.0), us.state.value.openSpot); assertTrue(sent.isEmpty())
        us.mapsOpened(); assertNull(us.state.value.openSpot)
        val ca = model(Region.CANADA); ca.run(Command.FIND); ca.settle(); assertEquals(Command.FIND, ca.state.value.pinFor)
        ca.enterPin("1234"); ca.settle(); assertEquals(Spot(3.0, 4.0), ca.state.value.openSpot); assertEquals(listOf("spot"), sent)
    }

    private fun widget() = WidgetCar.from(app.getSharedPreferences("settings", 0).getString("widgetCar", null))

    @Test fun widgetsFollowTheApp() {
        val m = model(); assertEquals(true, widget()!!.locked)
        m.run(Command.UNLOCK); m.settle(); assertEquals(false, widget()!!.locked)
        m.signOut(); assertNull(widget()); m.startDemo(); m.run(Command.LOCK); assertNull("the made-up car stays out of them", widget())
    }

    @Test fun widgetButtonsSendNothingThemselves() {
        val m = model(); m.ask(Command.UNLOCK); assertEquals(Command.UNLOCK, m.state.value.asked); m.askShown()
        m.ask(Command.CHARGE_ON); assertNull("not a widget button", m.state.value.asked)
        m.signOut(); m.ask(Command.LOCK); assertNull(m.state.value.asked); assertTrue(sent.isEmpty())
    }

    private val next = """[{"tag_name":"v9.0-beta.1","body":"New in 9.0: things.","assets":[{"browser_download_url":"https://github.com/bobdallama/niro-direct-android/releases/download/v9.0-beta.1/a.apk"}]}]"""

    @Test fun updatesFollowTheBetaSwitch() {
        val m = model { next }; m.checkForUpdates(); until { m.state.value.update != null }
        m.setBetas(false); until { m.state.value.update == null }; assertEquals("You're up to date.", m.state.value.updateNote)
        assertFalse(model().state.value.betas)
        val offline = model { throw java.io.IOException() }; offline.checkForUpdates(manual = true); until { offline.state.value.updateNote.startsWith("Could not") }
    }

    @Test fun notificationsOnlyWhenTurnedOnAndOncePerVersion() {
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val shown = shadowOf(app.getSystemService(NotificationManager::class.java)); val jobs = app.getSystemService(JobScheduler::class.java)
        val u = Updates.newest(next, true)!!
        Updates.tell(app, u); assertEquals(0, shown.size())
        val m = model(); assertNull(m.state.value.notify); assertTrue(jobs.allPendingJobs.isEmpty())
        m.setNotify(true); assertEquals(1, jobs.allPendingJobs.size)
        Updates.tell(app, u); assertEquals(1, shown.size()); shown.setNotificationsEnabled(true)
        app.getSystemService(NotificationManager::class.java).cancelAll(); Updates.tell(app, u); assertEquals("once", 0, shown.size())
        m.setNotify(false); assertTrue(jobs.allPendingJobs.isEmpty())
    }
}
