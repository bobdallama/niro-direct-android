package io.github.bobdallama.nirodirect

import android.app.Application
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WalkAwayTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val p = app.getSharedPreferences("settings", 0)
    private val store = MemoryStore()
    private lateinit var set: WalkAwaySetting
    private var sent = 0
    private var outcome = Outcome.DONE
    private var before: () -> Unit = {}
    private var after: () -> Unit = {}
    private var trouble: Exception? = null
    private var pin = false

    @Before fun setup() {
        p.edit().clear().commit(); WalkAway.cycle.reset()
        store.set(Keys.USER, "test@example.invalid"); store.set(Keys.PASS, "fake"); store.set(Keys.REGION, "US")
        store.set(Keys.CARS, """[{"slot":0,"id":"FAKE-CAR-A","listed":true}]""")
        set = WalkAwaySetting(true, 0, "00:11:22:33:44:55", "Test car Bluetooth", WalkAway.identity(store, 0)!!)
        set.save(p)
    }

    private fun attempt(): WalkAwayCycle.Attempt { WalkAway.cycle.appeared(); return WalkAway.cycle.disappeared(set, SystemClock.elapsedRealtime())!! }
    private fun due(): WalkAwayCycle.Attempt = attempt().also { ShadowSystemClock.advanceBy(Duration.ofSeconds(60)) }
    private fun run(t: WalkAwayCycle.Attempt, ready: Boolean = true) = WalkAway.run(app, t.key, store, { ready }) { guard -> object : KiaService {
        override val hasLogin = true
        override val carName = "Test car"
        override val needsPin get() = pin
        override fun signIn(user: String, password: String) = SignIn.Done
        override fun sendCode(need: SignIn.NeedsCode, byText: Boolean) = need
        override fun verifyCode(need: SignIn.NeedsCode, code: String) {}
        override fun status() = throw AssertionError("must not poll Kia to detect departure")
        override fun forget() {}
        override fun lock(tick: (Int) -> Unit): Outcome { before(); guard(); sent++; after(); trouble?.let { throw it }; return outcome }
        override fun unlock(tick: (Int) -> Unit): Outcome = throw AssertionError("must never unlock")
        override fun startCharge(tick: (Int) -> Unit): Outcome = throw AssertionError()
        override fun stopCharge(tick: (Int) -> Unit): Outcome = throw AssertionError()
        override fun startClimate(temp: Int, minutes: Int, extras: Extras, tick: (Int) -> Unit): Outcome = throw AssertionError()
        override fun stopClimate(tick: (Int) -> Unit): Outcome = throw AssertionError()
        override fun setLimits(ac: Int, dc: Int, tick: (Int) -> Unit): Outcome = throw AssertionError()
        override fun spot(): Spot? = throw AssertionError()
        override fun wake(tick: (Int) -> Unit): Outcome = throw AssertionError("must not wake for status")
    } }
    private fun last() = p.getString("walkAwayLast", "").orEmpty()

    @Test fun onlyAfterAConnectionAndOnlyOnce() {
        val cycle = WalkAwayCycle()
        assertNull(cycle.disappeared(set, 0)); cycle.appeared()
        val t = cycle.disappeared(set, 0)!!
        assertNull(cycle.disappeared(set, 1)); assertFalse(cycle.claim(t.key, 59_999) { true })
        assertTrue(cycle.claim(t.key, 60_000) { true }); assertFalse(cycle.claim(t.key, 60_000) { true })
        assertFalse("cannot cancel a sent command", cycle.cancel(t.key)); assertTrue(cycle.finish(t.key)); assertNull(cycle.disappeared(set, 70_000))
    }
    @Test fun reconnectAndCancelRevokeBeforeSend() {
        val t = due(); WalkAway.cycle.appeared(); run(t); assertEquals(0, sent)
        val next = WalkAway.cycle.disappeared(set, SystemClock.elapsedRealtime())!!; ShadowSystemClock.advanceBy(Duration.ofSeconds(60)); assertTrue(WalkAway.cycle.cancel(next.key)); run(next); assertEquals(0, sent)
    }
    @Test fun oldCancelCannotCancelANewTrip() {
        val t = attempt(); WalkAway.cycle.cancel(t.key); val n = attempt()
        assertFalse(WalkAway.cycle.cancel(t.key)); assertNotNull(WalkAway.cycle.get(n.key))
    }
    @Test fun processDeathOrRebootNeverReplays() { val t = due(); WalkAway.cycle.reset(); run(t); assertEquals(0, sent); assertNull(WalkAwayCycle().disappeared(set, 100_000)) }
    @Test fun stopsWhenLateOrDisabled() {
        val t = due(); ShadowSystemClock.advanceBy(Duration.ofSeconds(61)); run(t); assertEquals(0, sent)
        val n = due(); set.copy(on = false).save(p); run(n); assertEquals(0, sent)
    }
    @Test fun confirmedLockOnlyOnce() { val t = due(); run(t); run(t); assertEquals(1, sent); assertTrue(last(), "Kia confirmed" in last()) }
    @Test fun ambiguousResultIsNotRetried() { outcome = Outcome.NO_ANSWER; val t = due(); run(t); run(t); assertEquals(1, sent); assertTrue(last(), "no answer" in last()); assertFalse(last().contains("confirmed")) }
    @Test fun failedCommandIsNotSuccess() { outcome = Outcome.FAILED; run(due()); assertEquals(1, sent); assertTrue(last(), "did not lock" in last()) }
    @Test fun missingPermissionOrPinSkips() { run(due(), ready = false); assertEquals(0, sent); pin = true; run(due()); assertEquals(0, sent) }
    @Test fun accountChangeDuringSignInCannotLockNewCar() { val t = due(); before = { store.set(Keys.USER, "another@example.invalid") }; run(t); assertEquals(0, sent) }
    @Test fun vehicleReplacementAtSameSlotCannotLockNewCar() { before = { store.set(Keys.CARS, """[{"slot":0,"id":"FAKE-CAR-B","listed":true}]""") }; run(due()); assertEquals(0, sent) }
    @Test fun reconnectWhileSigningInCancels() { before = { WalkAway.cycle.appeared() }; run(due()); assertEquals(0, sent) }
    @Test fun permissionRevokedWhileSigningInSkips() { before = { set.copy(on = false).save(p) }; run(due()); assertEquals(0, sent) }
    @Test fun connectionLostAfterSendingDoesNotRetry() { trouble = IOException(); val t = due(); run(t); run(t); assertEquals(1, sent); assertTrue(last(), "connection was lost" in last()) }
    @Test fun refusedLoginStopsFutureTrips() { trouble = KiaException("refused", refused = true); run(due()); assertTrue(Widgets.isRefused(app)); trouble = null; run(due()); assertEquals(1, sent) }
    @Test fun settingsDefaultOffAndIdentityMustBeKnown() { p.edit().clear().commit(); assertFalse(WalkAwaySetting.load(p).on); store.set(Keys.CARS, "[]"); assertNull(WalkAway.identity(store, 0)) }
    @Test fun guardIsInFrontOfBothRegionalRequests() {
        var guarded = false
        val transport = WalkAway.guardedTransport({ guarded = true }, Transport { _, _, _, _ -> assertTrue(guarded); Reply(200, org.json.JSONObject(), emptyMap()) })
        listOf("https://api.owners.kia.com/apigw/v1/rems/door/lock", "https://kiaconnect.ca/tods/api/drlck").forEach { url -> guarded = false; transport.send(url, "POST", emptyMap(), null) }
    }
    @Test fun guardFailurePreventsNetworkTransmission() {
        val transport = WalkAway.guardedTransport({ throw IllegalStateException("cancelled") }, Transport { _, _, _, _ -> throw AssertionError("must not send") })
        try { transport.send("https://kiaconnect.ca/tods/api/drlck", "POST", emptyMap(), null); fail() } catch (_: IllegalStateException) {}
    }
    @Test fun everyDelayUsesTheSelectedDisconnectTime() {
        LockDelay.entries.forEach { delay ->
            val cycle = WalkAwayCycle(); cycle.appeared()
            val selected = set.copy(delay = delay, customSeconds = 90)
            val t = cycle.disappeared(selected, 1000)!!
            assertEquals(1000L + selected.waitSeconds * 1000L, t.due)
            assertFalse(delay.label, cycle.claim(t.key, t.due - 1) { true })
            assertTrue(delay.label, cycle.claim(t.key, t.due) { true })
            assertFalse("only once", cycle.claim(t.key, t.due + 1) { true })
        }
    }
    @Test fun olderSettingsKeepTheBindingAndDefaultToOneMinute() {
        val old = org.json.JSONObject(p.getString("walkAway", null)!!).apply { remove("delaySeconds") }
        p.edit().putString("walkAway", old.toString()).commit()
        assertEquals(set, WalkAwaySetting.load(p)); assertEquals(LockDelay.MINUTE, WalkAwaySetting.load(p).delay)
        old.put("delaySeconds", -5); p.edit().putString("walkAway", old.toString()).commit()
        assertEquals(LockDelay.MINUTE, WalkAwaySetting.load(p).delay)
    }
    @Test fun selectedDelayIsSavedForTheNextTrip() {
        WalkAway.setDelay(app, LockDelay.FIVE_MINUTES)
        val saved = WalkAway.setting(app)
        assertEquals(LockDelay.FIVE_MINUTES, saved.delay); assertTrue(saved.on)
        assertEquals(set.identity, saved.identity); assertEquals(set.address, saved.address)
        WalkAway.cycle.appeared(); val t = WalkAway.cycle.disappeared(saved, 0)!!
        assertEquals(300_000L, t.due)
    }
    @Test fun changingDelayCancelsAnUnsentCountdown() {
        val t = attempt(); WalkAway.setDelay(app, LockDelay.THIRTY)
        assertNull(WalkAway.cycle.get(t.key)); run(t); assertEquals(0, sent)
        assertTrue(last(), "delay changed" in last())
    }
    @Test fun choosingTheSameDelayDoesNotCancel() {
        val t = attempt(); WalkAway.setDelay(app, LockDelay.MINUTE)
        assertNotNull(WalkAway.cycle.get(t.key))
    }
    @Test fun changingDelayCannotUndoALockAlreadySent() {
        after = { WalkAway.setCustomDelay(app, 120) }
        run(due()); assertEquals(1, sent); assertTrue(last(), "Kia confirmed" in last())
        assertEquals(LockDelay.CUSTOM, WalkAway.setting(app).delay); assertEquals(120, WalkAway.setting(app).waitSeconds)
    }
    @Test fun mapsChoiceSurvivesAnAppRestart() {
        Prefs(maps = MapsApp.ABRP).save(p)
        assertEquals(MapsApp.ABRP, Prefs.from(p, Region.US).maps)
        Prefs(maps = MapsApp.GOOGLE).save(p)
        assertEquals(MapsApp.GOOGLE, Prefs.from(p, Region.US).maps)
    }

    @Test fun newSessionCannotResendSameLock() { before = {}; after = { throw UnclearException("no confirmation") }; val t = due(); run(t); run(t); assertEquals(1, sent) }
    @Test fun customValuesAndPresetSizedCustomChoicesSurviveRestart() {
        listOf(1, 30, 60, 90, 300, 1800).forEach { seconds ->
            WalkAway.setCustomDelay(app, seconds)
            assertEquals(LockDelay.CUSTOM, WalkAway.setting(app).delay)
            assertEquals(seconds, WalkAway.setting(app).waitSeconds)
            val cycle = WalkAwayCycle(); cycle.appeared()
            val t = cycle.disappeared(WalkAway.setting(app), 0)!!
            assertFalse(cycle.claim(t.key, seconds * 1000L - 1) { true })
            assertTrue(cycle.claim(t.key, seconds * 1000L) { true })
        }
    }
    @Test fun invalidCustomValuesCannotChangeTheDelayOrCancelATrip() {
        val t = attempt()
        listOf(-1, 0, 1801, Int.MAX_VALUE).forEach { seconds ->
            WalkAway.setCustomDelay(app, seconds)
            assertEquals(LockDelay.MINUTE, WalkAway.setting(app).delay)
            assertNotNull(WalkAway.cycle.get(t.key))
        }
    }
    @Test fun changingACustomValueCancelsOnlyThePendingCountdown() {
        val t = attempt(); WalkAway.setCustomDelay(app, 75)
        assertNull(WalkAway.cycle.get(t.key)); assertEquals(75, WalkAway.setting(app).waitSeconds)
        assertTrue(WalkAway.setting(app).on)
        assertEquals(set.identity, WalkAway.setting(app).identity)
    }

}
