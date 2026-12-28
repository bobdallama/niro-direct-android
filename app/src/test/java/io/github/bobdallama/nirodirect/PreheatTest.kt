package io.github.bobdallama.nirodirect

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PreheatTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val p = app.getSharedPreferences("settings", 0)
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
    private val jobs = app.getSystemService(JobScheduler::class.java)
    private val zone = ZoneId.of("America/New_York")
    private val home = TimeZone.getDefault()
    /** A Monday. */
    private val monday = LocalDate.of(2026, 12, 28)
    private fun at(h: Int, m: Int = 0, d: LocalDate = monday) = d.atTime(h, m).atZone(zone).toInstant()
    private val work = Preheat(on = true, times = listOf(LeaveTime(7 * 60 + 30, LeaveTime.WORKDAYS)))

    @Before fun ready() { TimeZone.setDefault(TimeZone.getTimeZone(zone)); shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS); org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true) }
    @After fun back() { TimeZone.setDefault(home) }

    // ---------- A car and a calendar to try it on ----------

    private val sent = mutableListOf<String>()
    private var car = demoCar(at(7)).copy(spot = Spot(1.0, 2.0))
    private var outcome = Outcome.DONE
    private var trouble: Exception? = null
    private var startTrouble: Exception? = null
    private var pin = true
    private var garage = listOf(Car(0, "Blue", ""))

    private inner class FakeCar : KiaService {
        override val hasLogin = true
        override val cars get() = garage
        override var slot = 0
        override val carName get() = garage.first { it.slot == slot }.name
        override val needsPin get() = !pin
        override fun use(slot: Int) { this.slot = slot }
        override fun signIn(user: String, password: String) = SignIn.Done
        override fun sendCode(need: SignIn.NeedsCode, byText: Boolean) = need
        override fun verifyCode(need: SignIn.NeedsCode, code: String) {}
        override fun status(): CarStatus { trouble?.let { throw it }; return car }
        override fun forget() {}
        private fun did(s: String): Outcome { sent += if (garage.size > 1) "$carName: $s" else s; return outcome }
        override fun lock(tick: (Int) -> Unit) = did("lock")
        override fun unlock(tick: (Int) -> Unit) = did("unlock")
        override fun startCharge(tick: (Int) -> Unit) = did("charge")
        override fun stopCharge(tick: (Int) -> Unit) = did("stop charge")
        override fun startClimate(temp: Int, minutes: Int, extras: Extras, tick: (Int) -> Unit): Outcome { startTrouble?.let { throw it }; return did("climate $temp $minutes ${extras.text()}".trim()) }
        override fun setLimits(ac: Int, dc: Int, tick: (Int) -> Unit) = did("limits")
        override fun spot() = Spot(3.0, 4.0)
        override fun stopClimate(tick: (Int) -> Unit) = did("stop climate")
        override fun wake(tick: (Int) -> Unit) = did("wake")
    }

    private fun run(now: Instant = at(7, 20), weather: (String) -> String = { throw AssertionError("asked for the weather") }) = Preheater.run(app, FakeCar(), Region.US, weather, now)
    private fun fresh() { p.edit().clear().commit(); manager.cancelAll() }
    private fun outside(c: Double): (String) -> String = { """{"current":{"temperature_2m":$c}}""" }
    private fun note() = manager.activeNotifications.singleOrNull()?.notification
    private fun Notification.title() = extras.getString(Notification.EXTRA_TITLE)!!
    private fun Notification.text() = extras.getCharSequence(Notification.EXTRA_TEXT).toString()

    /** One row for each event: id, calendar, title, begin, place, all day, status, my answer. */
    class Events : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, sort: String?): Cursor = MatrixCursor(columns).apply {
            if (uri.path!!.startsWith("/calendars")) { addRow(arrayOf<Any?>(1L, "Work")); addRow(arrayOf<Any?>(2L, null)) } else rows.forEach { addRow(it) }
        }
        override fun getType(uri: Uri) = null
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
        companion object { val rows = mutableListOf<Array<Any?>>() }
    }
    private fun calendar(vararg rows: Array<Any?>) { Events.rows.clear(); Events.rows += rows; Robolectric.buildContentProvider(Events::class.java).create(CalendarContract.AUTHORITY); shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR) }
    private fun event(id: Long, begin: Instant, place: String? = "12 Main St, Springfield", title: String? = "Dentist", cal: Long = 1, allDay: Int = 0, status: Int? = null, answer: Int = 0) = arrayOf<Any?>(id, cal, title, begin.toEpochMilli(), place, allDay, status, answer)

    // ---------- When ----------

    @Test fun regularTimes() {
        val d = work.dues(emptyList(), 10, at(6), at(6, d = monday.plusDays(1)), zone); assertEquals(listOf(at(7, 20)), d.map { it.start }); assertEquals(at(7, 30), d[0].leave); assertNull(d[0].title)
        assertEquals("already late, but still before leaving", 1, work.dues(emptyList(), 10, at(7, 29), at(8), zone).size); assertTrue("too late", work.dues(emptyList(), 10, at(7, 30), at(8), zone).isEmpty())
        val friday = monday.plusDays(4); assertTrue("not on a weekend", work.dues(emptyList(), 10, at(8, d = friday), at(23, d = friday.plusDays(2)), zone).isEmpty())
        assertTrue(work.copy(times = work.times.map { it.copy(on = false) }).dues(emptyList(), 10, at(6), at(9), zone).isEmpty())
        val midnight = Preheat(on = true, times = listOf(LeaveTime(5, setOf(DayOfWeek.TUESDAY)))); assertEquals("starts the day before", at(23, 55), midnight.dues(emptyList(), 10, at(20), at(23, 58), zone).single().start)
        val spring = LocalDate.of(2027, 3, 14); assertEquals("clocks change", at(7, 30, spring), Preheat(true, times = listOf(LeaveTime(450, setOf(DayOfWeek.SUNDAY)))).dues(emptyList(), 10, at(20, d = spring.minusDays(1)), at(9, d = spring), zone).single().leave)
    }

    @Test fun eventsLeaveEarlier() {
        val e = listOf(CalEvent(5, 1, "Dentist", at(9)), CalEvent(6, 2, "Gym", at(10))); val h = Preheat(on = true, calendar = true, travel = 25)
        val d = h.dues(e, 15, at(6), at(12), zone); assertEquals(listOf("Dentist", "Gym"), d.map { it.title }); assertEquals(at(8, 35), d[0].leave); assertEquals(at(8, 20), d[0].start); assertEquals(at(9), d[0].begin)
        assertEquals(listOf("Dentist"), h.copy(calendarsOff = setOf(2)).dues(e, 15, at(6), at(12), zone).map { it.title }); assertTrue(h.copy(calendar = false).dues(e, 15, at(6), at(12), zone).isEmpty())
    }

    @Test fun placesAndCalls() {
        listOf("12 Main St", "Springfield Hospital", "12 Main St, Room 4", "Joe's Pizza", "450 5th Ave, 3rd Floor").forEach { assertTrue(it, PhoneCalendar.isPlace(it)) }
        listOf(null, "", "Rm 4", "https://zoom.us/j/1", "Microsoft Teams Meeting", "www.example.com/call", "Zoom call", "Join: https://meet.google.com/abc", "Conference Room B", "Meeting Room 12", "3rd floor", "Boardroom", "+1 650-555-0100", "650-555-0100 ext 42").forEach { assertFalse("$it", PhoneCalendar.isPlace(it)) }
    }

    @Test fun savedAndRead() {
        val h = work.copy(slot = 1, calendar = true, travel = 45, calendarsOff = setOf(3, 9), floor = 50, skipped = setOf("a")); h.save(p); assertEquals(h, Preheat.load(p))
        assertEquals(Preheat(), Preheat.from("nonsense")); assertEquals(30, Preheat.from("""{"travel":999,"floor":1}""").travel); assertEquals(30, Preheat.from("""{"floor":1}""").floor); assertFalse("off to begin with", Preheat.from(null).on)
        assertEquals("Weekdays", work.times[0].daysText()); assertEquals("Mon, Wed", LeaveTime(1, setOf(DayOfWeek.WEDNESDAY, DayOfWeek.MONDAY)).daysText())
    }

    @Test fun readsTheCalendar() {
        val t = at(9); calendar(event(1, t), event(2, t, place = "https://zoom.us/j/1"), event(3, t, allDay = 1), event(4, t, status = CalendarContract.Events.STATUS_CANCELED), event(5, t, answer = CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED), event(6, t, title = null), event(7, at(5)))
        assertEquals(listOf("Dentist", "Event"), PhoneCalendar.events(app, at(6), at(12)).map { it.title }); assertEquals(listOf("(no name)", "Work"), PhoneCalendar.calendars(app).map { it.name })
        shadowOf(app).denyPermissions(Manifest.permission.READ_CALENDAR); assertTrue(PhoneCalendar.events(app, at(6), at(12)).isEmpty())
    }

    // ---------- The alarm ----------

    @Test fun setsOneExactAlarm() {
        Preheater.plan(app, at(6)); assertNull("off", alarms.peekNextScheduledAlarm())
        work.save(p); Preheater.plan(app, at(6)); val a = alarms.scheduledAlarms.single(); assertEquals(at(7, 20).toEpochMilli(), a.triggerAtMs); assertTrue("also while the phone sleeps", a.isAllowWhileIdle); assertNotNull(jobs.getPendingJob(4))
        work.copy(skipped = setOf("t450@$monday")).save(p); Preheater.plan(app, at(6)); assertEquals("skipped, so the next day", at(7, 20, monday.plusDays(1)).toEpochMilli(), alarms.scheduledAlarms.single().triggerAtMs)
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(false); Preheater.plan(app, at(6)); assertTrue("not allowed", alarms.scheduledAlarms.isEmpty()); org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true)
        work.save(p); Preheater.plan(app, at(6)); Preheater.signedOut(app); assertTrue(alarms.scheduledAlarms.isEmpty()); assertFalse(Preheat.load(p).on); assertNull(jobs.getPendingJob(4)); assertEquals("the times stay", 1, Preheat.load(p).times.size)
    }

    @Test fun followsTheCalendar() { calendar(event(1, at(9))); Preheat(on = true, calendar = true).save(p); Preheater.plan(app, at(6)); assertEquals(at(8, 20).toEpochMilli(), alarms.scheduledAlarms.single().triggerAtMs); assertNotNull("looks again when it changes", jobs.getPendingJob(5)?.triggerContentUris) }

    // ---------- Starting ----------

    @Test fun startsOnce() {
        // Widget freshness uses the wall clock, independently of the departure time passed to run().
        car = car.copy(updated = Instant.now())
        work.save(p); run(); assertEquals(listOf("climate 72 10"), sent); val n = note()!!; assertEquals("Blue: climate on at 72°F", n.title()); assertTrue(n.text(), n.text().startsWith("To leave at 7:30")); assertEquals("Stop", n.actions.single().title)
        run(at(7, 21)); assertEquals("only once", 1, sent.size); assertTrue(Preheater.last(p), "climate on at 72°F" in Preheater.last(p)); assertTrue(p.getLong("climateStarted", 0) > 0); assertTrue(WidgetCar.from(p.getString("widgetCar", null))!!.climateOn)
    }

    @Test fun nothingWhenItIsNotTime() { work.save(p); run(at(6)); run(at(7, 30)); run(at(7, 20, monday.minusDays(1))); work.copy(on = false).save(p); run(); work.copy(skipped = setOf("t450@$monday")).save(p); run(); assertTrue(sent.isEmpty()); assertNull(note()) }

    @Test fun eventThatIsGoneOrMoved() { calendar(event(1, at(8))); Preheat(on = true, calendar = true).save(p); Preheater.plan(app, at(6)); Events.rows.clear(); run(); assertTrue(sent.isEmpty()); Events.rows += event(1, at(9)); run(); assertTrue(sent.isEmpty()); run(at(8, 20)); assertEquals(1, sent.size) }

    @Test fun namesTheEventButNotOnALockedScreen() { calendar(event(1, at(8))); Preheat(on = true, calendar = true).save(p); run(); val n = note()!!; assertTrue(n.text(), n.text().startsWith("For Dentist at 8:00")); assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility); assertFalse("Dentist" in n.publicVersion.text()) }

    @Test fun leavesTheCarAlone() {
        fun no(why: String, tells: Boolean, c: CarStatus) { p.edit().clear().commit(); manager.cancelAll(); work.save(p); car = c; run(); assertTrue(why, sent.isEmpty()); assertEquals(why, tells, note() != null); assertTrue(why, Preheater.last(p).isNotEmpty()); trouble = AssertionError("asked twice").let { IllegalStateException(it) }; run(at(7, 21)); trouble = null }
        val c = car; no("battery low", true, c.copy(soc = 29)); no("battery unknown", true, c.copy(soc = null)); no("battery level from days ago", true, c.copy(batteryAt = at(7, d = monday.minusDays(2)))); no("in use", false, c.copy(inUse = true, updated = at(7, 15))); no("on already", true, c.copy(climateOn = true, updated = at(7, 15)))
        p.edit().clear().commit(); work.save(p); car = c.copy(soc = 10, pluggedIn = true); run(); assertEquals("plugged in", 1, sent.size)
        fresh(); work.save(p); car = c.copy(climateOn = true, updated = at(2)); run(); assertEquals("an old \"on\" means nothing", 2, sent.size)
    }

    @Test fun twoCloseTogetherStartOnce() { ClimateKeys.on(p, 0, at(7, 19).toEpochMilli(), 10); work.save(p); run(); assertTrue(sent.isEmpty()); assertTrue(Preheater.last(p), "already on" in Preheater.last(p)) }

    @Test fun anEarlierRunThatEndsTooSoon() { ClimateKeys.on(p, 0, at(7, 14).toEpochMilli(), 10); work.save(p); run(); assertTrue(sent.isEmpty()); Preheater.plan(app, at(7, 20)); assertEquals("right after it", at(7, 24).toEpochMilli(), alarms.scheduledAlarms.single().triggerAtMs); car = car.copy(climateOn = true, updated = at(7, 16)); run(at(7, 24)); assertEquals("Kia only has not heard that it ended", 1, sent.size) }

    @Test fun sameAppointmentTwice() {
        calendar(event(1, at(8)), event(2, at(8), cal = 2)); Preheat(on = true, calendar = true, times = work.times).save(p); outcome = Outcome.NO_ANSWER; run(); run(at(7, 21)); assertEquals("two calendars and a regular time", 1, sent.size); assertTrue(Preheater.upcoming(app, at(7, 21)).none { it.leave < at(8) })
    }

    @Test fun stoppingAlsoCallsOffTheNextOne() { calendar(event(1, at(8, 5))); Preheat(on = true, calendar = true, times = work.times).save(p); run(); assertEquals(1, sent.size); Preheater.stop(app, FakeCar(), 0, at(7, 22)); run(at(7, 25)); run(at(7, 30)); assertEquals(listOf("climate 72 10", "stop climate"), sent) }

    @Test fun neverWithoutTelling() { work.save(p); shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS); run(); assertTrue(sent.isEmpty()); assertTrue(Preheater.last(p), "Notifications are off" in Preheater.last(p)) }
    @Test fun changedTheirMindMeanwhile() { p.edit().putString("autoUS", AutoClimate.usual(Region.US).copy(on = true).json()).commit(); work.save(p); run(weather = { work.copy(on = false).save(p); outside(0.0)(it) }); assertTrue(sent.isEmpty()) }
    @Test fun saysSoWhenThePhoneWokeUpTooLate() { work.save(p); trouble = IOException(); run(); assertNull(note()); Preheater.plan(app, at(9)); assertTrue(note()!!.text(), "could not be reached" in note()!!.text()); manager.cancelAll(); Preheater.plan(app, at(9, 1)); assertNull("once", note()) }
    @Test fun keepsWatchingTheCalendar() { calendar(); Preheat(on = true, calendar = true).save(p); Preheater.plan(app, at(6)); val first = jobs.getPendingJob(5); assertTrue(Preheater.keepWatching(app, 5)); assertNotSame(first, jobs.getPendingJob(5)); assertFalse("the other job", Preheater.keepWatching(app, 4)); Preheat().save(p); assertFalse(Preheater.keepWatching(app, 5)) }
    @Test fun androidEndsItEarly() { work.save(p); run(weather = outside(0.0)); Preheater.cutShort(app); assertEquals("nothing is running, so nothing to say", "Blue: climate on at 72°F", note()!!.title())
        fresh(); sent.clear(); p.edit().putString("autoUS", AutoClimate.usual(Region.US).copy(on = true).json()).commit(); work.save(p); run(weather = { Preheater.cutShort(app); outside(0.0)(it) }); assertTrue("nothing after that", sent.isEmpty()); assertEquals("Preheat took too long", note()!!.title()); run(at(7, 21), outside(0.0)); assertTrue(sent.isEmpty())
    }

    @Test fun anAnswerThatSaysNothing() { work.save(p); startTrouble = UnclearException("Kia returned 504"); run(); assertTrue(note()!!.title(), "may not have started" in note()!!.title()); assertNotNull(note()!!.actions); fresh(); work.save(p); startTrouble = IllegalStateException(); run(); startTrouble = null; run(at(7, 24)); assertTrue("not again and again", sent.isEmpty()) }
    @Test fun refusedWhileItWaited() { work.save(p); runBlocking { kiaLine.lock() }; val t = Thread { run() }; t.start(); Thread.sleep(300); Widgets.refused(app); trouble = AssertionError("sent it again").let { IllegalStateException(it) }; kiaLine.unlock(); t.join(5000); assertTrue(sent.isEmpty()); assertTrue(note()!!.text(), "sign in to Kia again" in note()!!.text()) }

    @Test fun autoClimate() {
        val auto = AutoClimate.usual(Region.US).copy(on = true, heatWith = Extras(defrost = true), mild = true); fun set() { p.edit().clear().putString("autoUS", auto.json()).putInt("minutes", 10).commit(); work.save(p); manager.cancelAll() }
        set(); run(weather = outside(-5.0)); assertEquals("climate 72 10 Defrost", sent.last()); assertTrue(note()!!.title(), "heating to 72°F" in note()!!.title()); set(); run(weather = outside(35.0)); assertEquals("climate 70 10", sent.last())
        set(); run(weather = outside(15.0)); assertEquals("mild", 2, sent.size); assertNull(note()); set(); run(weather = { throw IOException() }); assertEquals("no weather, no guess", 2, sent.size); run(at(7, 24), { throw IOException() }); run(at(7, 28), { throw IOException() }); assertTrue(note()!!.text(), "weather could not" in note()!!.text())
    }

    // ---------- When something goes wrong ----------

    @Test fun triesAgainOnlyIfNothingWasSent() {
        work.save(p); trouble = IOException(); run(); assertNull(note()); Preheater.plan(app, at(7, 20)); assertEquals(at(7, 24).toEpochMilli(), alarms.scheduledAlarms.single().triggerAtMs)
        run(at(7, 21)); trouble = null; run(at(7, 24)); assertEquals(1, sent.size)
        p.edit().clear().commit(); work.save(p); trouble = IOException(); run(); run(at(7, 24)); run(at(7, 28)); assertTrue(note()!!.title(), "did not start" in note()!!.title())
        p.edit().clear().commit(); work.save(p); trouble = null; startTrouble = IOException(); run(); assertTrue(note()!!.title(), "may not have started" in note()!!.title()); startTrouble = null; run(at(7, 24)); assertEquals("it may have been sent", 1, sent.size)
    }

    @Test fun aRefusalIsNotRepeated() {
        work.save(p); trouble = KiaException("Kia wants a new sign-in.", signIn = true); run(); assertTrue(note()!!.text(), "new sign-in" in note()!!.text()); trouble = null; run(at(7, 24)); assertTrue(sent.isEmpty()); assertTrue("until the app is opened", Widgets.isRefused(app))
        fresh(); work.save(p); trouble = KiaException("Wrong password", refused = true); run(); assertTrue(Widgets.isRefused(app)); val before = sent.size; Preheater.stop(app, FakeCar(), 0); assertEquals("nor by Stop", before, sent.size); Widgets.save(app, "Blue", car); assertFalse(Widgets.isRefused(app)); fresh(); work.save(p); Widgets.refused(app); trouble = null
        manager.cancelAll(); run(at(7, 20, monday.plusDays(1))); assertTrue(sent.isEmpty()); assertTrue(note()!!.text(), "sign in" in note()!!.text())
    }

    @Test fun neverOnACarThatIsNotElectric() { work.save(p); startTrouble = NotElectricException(); run(); assertTrue(sent.isEmpty()); assertFalse(Preheat.load(p).on); assertTrue("fully electric" in note()!!.text()) }
    @Test fun needsThePin() { work.save(p); pin = false; run(); assertTrue(sent.isEmpty()); assertTrue("PIN" in note()!!.text()) }
    @Test fun aCarThatIsGone() { garage = listOf(Car(0, "Blue", "")); work.copy(slot = 3).save(p); run(); assertTrue("never another car", sent.isEmpty()) }
    @Test fun theChosenCar() { garage = listOf(Car(0, "Blue", ""), Car(1, "Work", "")); p.edit().putInt("temp@1", 68).putInt("minutes@1", 20).commit(); work.copy(slot = 1).save(p); run(at(7, 10)); assertEquals(listOf("Work: climate 68 20"), sent) }
    @Test fun whenTheCarSaysNo() { work.save(p); outcome = Outcome.FAILED; run(); assertTrue(note()!!.title(), "did not start" in note()!!.title()); assertNull(note()!!.actions); run(at(7, 24)); assertEquals(1, sent.size); assertEquals(0, p.getLong("climateStarted", 0)) }
    @Test fun whenTheCarIsSilent() { work.save(p); outcome = Outcome.NO_ANSWER; run(); assertTrue("not answered" in note()!!.text()); assertNotNull("Stop", note()!!.actions) }

    @Test fun stopButton() {
        work.save(p); run(); Preheater.stop(app, FakeCar(), 0); assertEquals("stop climate", sent.last()); assertEquals("Blue: climate stopped", note()!!.title()); assertFalse(WidgetCar.from(p.getString("widgetCar", null))!!.climateOn)
        outcome = Outcome.FAILED; Preheater.stop(app, FakeCar(), 0); assertEquals("Blue: climate may still be on", note()!!.title()); assertFalse("the line is free again", runBlocking { kiaLine.isLocked })
    }

    @Test fun theAlarmStartsTheService() { PreheatReceiver().onReceive(app, Intent(Preheater.DUE)); val i = shadowOf(app).nextStartedService; assertEquals(Preheater.DUE, i.action); assertEquals(PreheatService::class.java.name, i.component!!.className) }
    @Test fun plansAfterARestart() { work.copy(times = listOf(LeaveTime(720, DayOfWeek.entries.toSet()))).save(p); PreheatReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED)); val end = System.currentTimeMillis() + 5000; while (alarms.scheduledAlarms.isEmpty() && System.currentTimeMillis() < end) Thread.sleep(10); assertTrue(Duration.ofMillis(alarms.scheduledAlarms.single().triggerAtMs - System.currentTimeMillis()) < Duration.ofHours(25)) }
}
