package io.github.bobdallama.nirodirect

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.drawable.Icon
import android.os.Build
import android.os.PowerManager
import android.provider.CalendarContract
import android.text.format.DateFormat
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.util.Date
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Where the climate settings of a car are kept. The first car has the names from before there was a choice. */
internal object ClimateKeys {
    fun temp(r: Region, slot: Int) = (if (r == Region.US) "temp" else "temp" + r.name) + forSlot(slot)
    fun auto(r: Region, slot: Int) = "auto" + r.name + forSlot(slot)
    fun minutes(slot: Int) = "minutes" + forSlot(slot)
    fun extras(slot: Int) = "extras" + forSlot(slot)
    fun started(slot: Int) = "climateStarted" + forSlot(slot)
    /** When the last run that this app started ends. */
    private fun until(slot: Int) = "climateUntil" + forSlot(slot)
    fun end(p: SharedPreferences, slot: Int): Instant = Instant.ofEpochMilli(p.getLong(until(slot), 0))
    fun on(p: SharedPreferences, slot: Int, at: Long, minutes: Int) = p.edit().putLong(started(slot), at).putLong(until(slot), at + minutes * 60_000L).apply()
    fun off(p: SharedPreferences, slot: Int) = p.edit().putLong(started(slot), 0).putLong(until(slot), 0).apply()

    fun readAuto(p: SharedPreferences, r: Region, slot: Int) = AutoClimate.from(p.getString(auto(r, slot), null), r)
    fun readMinutes(p: SharedPreferences, slot: Int) = p.getInt(minutes(slot), 10)
    fun readExtras(p: SharedPreferences, slot: Int) = Extras.from(p.getString(extras(slot), null)?.let { runCatching { JSONObject(it) }.getOrNull() })
    /** The settings on the Climate page. */
    fun read(p: SharedPreferences, r: Region, slot: Int) = Preset("", p.getInt(temp(r, slot), r.usualTemp), readMinutes(p, slot), readExtras(p, slot))
}

/**
 * Starts climate by itself before the person leaves. An alarm wakes the phone when it is time, and everything is looked at again before anything is sent:
 * the calendar, the car and the weather. Whatever it does, it says so.
 */
object Preheater {
    private const val DONE = "preheatDone"
    private const val TRY = "preheatTry"
    private const val LAST = "preheatLast"
    private const val CHANNEL = "preheat"
    private const val QUIET = "preheatWork"
    private const val EVERY_JOB = 4
    private const val CHANGE_JOB = 5
    internal const val NOTE = 60
    internal const val WORKING = 61
    internal const val DUE = "io.github.bobdallama.nirodirect.PREHEAT"
    internal const val STOP = "io.github.bobdallama.nirodirect.PREHEAT_STOP"
    /** How far ahead the alarm is set. The plan is made again well before that. */
    val AHEAD: Duration = Duration.ofHours(48)
    private val AGAIN: Duration = Duration.ofMinutes(4)
    private const val MAX_TRIES = 3
    /** Climate that ends this close to leaving is close enough. */
    private val CLOSE: Duration = Duration.ofMinutes(3)

    private fun prefs(context: Context): SharedPreferences = context.getSharedPreferences("settings", 0)

    // ---------- Planning ----------

    /** What is coming up, also the skipped ones, but not what was already done. */
    fun upcoming(context: Context, now: Instant = Instant.now()): List<Due> {
        val p = prefs(context); val h = Preheat.load(p)
        val run = ClimateKeys.readMinutes(p, h.slot)
        // Events are looked for past the end, because climate starts well before them.
        val events = if (h.calendar) PhoneCalendar.events(context, now, now.plus(AHEAD).plus(Duration.ofMinutes((if (BuildConfig.BETA_FEATURES) 720 else TRAVEL.last) + run.toLong()))) else emptyList()
        val done = done(p)
        return h.dues(events, run, now, now.plus(AHEAD), estimates = DriveTimes.estimates(context, events, h, now)).filter { it.key !in done }
    }

    /** Sets the alarm for the next start, or takes it away. Call it after anything changed. It can read the calendar, so not on the main thread. */
    @Synchronized fun plan(context: Context, now: Instant = Instant.now()) {
        val p = prefs(context); val h = Preheat.load(p)
        val jobs = context.getSystemService(JobScheduler::class.java); val alarms = context.getSystemService(AlarmManager::class.java)
        if (!AccountConnection.legacy(context) || !h.on) { alarms.cancel(alarm(context)); jobs.cancel(EVERY_JOB); jobs.cancel(CHANGE_JOB); return }
        missed(context, now)
        if (jobs.getPendingJob(EVERY_JOB) == null) jobs.schedule(JobInfo.Builder(EVERY_JOB, ComponentName(context, PreheatJob::class.java)).setPeriodic(TimeUnit.HOURS.toMillis(3)).setPersisted(true).build())
        if (h.calendar && PhoneCalendar.allowed(context)) watchCalendar(context, jobs) else jobs.cancel(CHANGE_JOB)
        val next = upcoming(context, now).firstOrNull { it.key !in h.skipped }
        if (next == null) { alarms.cancel(alarm(context)); return }
        val at = maxOf(next.start, now.plusSeconds(1), attempt(p, next.key)?.next ?: Instant.MIN)
        if (exact(context)) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), alarm(context)) else alarms.cancel(alarm(context))
    }

    /** Android lets people take this away on Android 12. Without it, it can't start on time, and so it doesn't. */
    fun exact(context: Context) = Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    private fun alarm(context: Context) = PendingIntent.getBroadcast(context, 0, Intent(context, PreheatReceiver::class.java).setAction(DUE), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** Runs once when an event changes, so it has to be set again each time. */
    private fun watchCalendar(context: Context, jobs: JobScheduler, again: Boolean = false) {
        if (!again && jobs.getPendingJob(CHANGE_JOB) != null) return
        jobs.schedule(JobInfo.Builder(CHANGE_JOB, ComponentName(context, PreheatJob::class.java)).addTriggerContentUri(JobInfo.TriggerContentUri(CalendarContract.CONTENT_URI, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
            .setTriggerContentUpdateDelay(5_000).setTriggerContentMaxDelay(60_000).build())
    }

    /** For the job itself, which still counts as set while it runs. False when there is nothing to watch any more. */
    internal fun keepWatching(context: Context, id: Int): Boolean {
        val h = Preheat.load(prefs(context))
        if (id != CHANGE_JOB || !h.on || !h.calendar || !PhoneCalendar.allowed(context)) return false
        watchCalendar(context, context.getSystemService(JobScheduler::class.java), again = true)
        return true
    }

    private fun done(p: SharedPreferences): List<String> = runCatching { JSONArray(p.getString(DONE, "[]")).let { a -> (0 until a.length()).map { a.getString(it) } } }.getOrDefault(emptyList())
    private fun finish(p: SharedPreferences, keys: Collection<String>) = p.edit().putString(DONE, JSONArray((done(p) - keys.toSet() + keys).takeLast(40)).toString()).remove(TRY).commit()

    /** One that waits for another try: how often Kia could not be reached, and when to look again. */
    private class Attempt(val key: String, val tries: Int, val next: Instant, val leave: Instant, val title: String, val why: String, val what: String) {
        fun text(): String = JSONObject().put("key", key).put("tries", tries).put("next", next.toEpochMilli()).put("leave", leave.toEpochMilli()).put("title", title).put("why", why).put("what", what).toString()
    }
    private fun attempt(p: SharedPreferences): Attempt? = runCatching { JSONObject(p.getString(TRY, null) ?: return null).run { Attempt(getString("key"), getInt("tries"), Instant.ofEpochMilli(getLong("next")), Instant.ofEpochMilli(getLong("leave")), getString("title"), getString("why"), getString("what")) } }.getOrNull()
    private fun attempt(p: SharedPreferences, key: String) = attempt(p)?.takeIf { it.key == key }

    /** The phone woke up too late for another try. */
    private fun missed(context: Context, now: Instant) {
        val p = prefs(context)
        val t = attempt(p)?.takeIf { it.leave <= now } ?: return
        finish(p, listOf(t.key))
        result(context, Preheat.load(p).slot, t.title, t.why, t.what, tell = true)
    }

    /** What it did last, for the Preheat page. */
    fun last(p: SharedPreferences): String = p.getString(LAST, null).orEmpty()

    /** Pause timers and notifications without deleting the saved preheat setup. */
    fun pause(context: Context) {
        plan(context)
        context.getSystemService(NotificationManager::class.java).cancel(NOTE)
        context.getSystemService(NotificationManager::class.java).cancel(WORKING)
        context.stopService(Intent(context, PreheatService::class.java))
    }

    /** Another login must not find its car started by these. */
    fun signedOut(context: Context) {
        val p = prefs(context)
        Preheat.load(p).copy(on = false, slot = 0).save(p)
        DriveTimes.clear(context)
        p.edit().remove(DONE).remove(TRY).remove(LAST).apply()
        context.getSystemService(NotificationManager::class.java).cancel(NOTE)
        plan(context)
    }

    // ---------- When it is time ----------

    /** What is being worked on, for when Android ends it early. A null [key] is a stop. [sent] is what the car was asked for. */
    private class Work(val key: String?, val slot: Int, var sent: String? = null)
    private var current: Work? = null
    /** Null once Android ended it. From then on nothing may be sent any more. */
    @Synchronized private fun ifOpen(w: Work, then: () -> Unit): Boolean { if (current !== w) return false; then(); return true }
    @Synchronized private fun working(w: Work?) { current = w }

    /** Blocks for up to a few minutes. */
    fun run(context: Context, api: KiaService, region: Region, weather: (String) -> String = Weather::download, now: Instant = Instant.now()) {
        val p = prefs(context); val h = Preheat.load(p)
        if (!AccountConnection.legacy(context) || !h.on) return
        missed(context, now)
        val open = upcoming(context, now).filter { it.key !in h.skipped }
        val due = open.firstOrNull { it.start <= now.plusSeconds(60) } ?: return
        if (attempt(p, due.key)?.next?.isAfter(now.plusSeconds(60)) == true) return
        val run = ClimateKeys.readMinutes(p, h.slot)
        val cars = api.cars
        val mine = cars.firstOrNull { it.slot == h.slot }
        val name = mine?.name ?: "Niro Direct"
        val what = due.what(context)
        // The same appointment can be in two calendars, or match a regular time.
        val twins = open.filter { it.start <= now.plusSeconds(60) }.map { it.key }
        fun over(title: String, text: String, tell: Boolean) { finish(p, twins); result(context, h.slot, "$name: $title", text, what, tell) }
        fun unclear(text: String) = result(context, h.slot, "$name: climate may not have started", text, what, tell = true, stop = true)
        fun later(why: String) {
            val tries = (attempt(p, due.key)?.tries ?: 0) + 1
            val next = now.plus(AGAIN)
            if (tries >= MAX_TRIES || next >= due.leave) return over("climate did not start", why, true)
            p.edit().putString(TRY, Attempt(due.key, tries, next, due.leave, "$name: climate did not start", why, what).text()).commit()
        }

        if (!canTell(context)) return over("climate did not start", "Notifications are off, and it doesn't start without telling you.", false)
        if (!api.hasLogin || Widgets.isRefused(context)) return over("climate did not start", "Open the app to sign in to Kia again.", true)
        if (mine == null && cars.isNotEmpty()) return over("climate did not start", "Kia no longer lists the car you chose. Choose another one under Preheat.", true)
        val got = runBlocking { withTimeoutOrNull(45_000) { kiaLine.lock(); true } } == true // the app or a widget may be talking to Kia
        if (!got) return later("The app was busy with Kia.")
        val work = Work(due.key, h.slot)
        working(work)
        try {
            if (!AccountConnection.legacy(context)) return
            if (!api.hasLogin || Widgets.isRefused(context)) return over("climate did not start", "Open the app to sign in to Kia again.", true) // it may have happened while this waited
            api.use(h.slot)
            if (api.needsPin) return over("climate did not start", "The app needs your Kia PIN. Start climate once in the app, and it asks for it.", true)
            val car = api.read(p)
            HistoryFile.record(context, h.slot, car)
            Widgets.save(context, api.carName, car, h.slot, api.cars.size > 1, quiet = false)
            val end = ClimateKeys.end(p, h.slot)
            if (end > now) {
                // This app started it already. If it ends well before it is time to leave, it starts again after that.
                if (end.plus(CLOSE) >= due.leave) return over("climate was already on", "Nothing was sent.", false)
                p.edit().putString(TRY, Attempt(due.key, 0, end, due.leave, "$name: climate did not start", "It was on earlier, and ended before you left.", what).text()).commit()
                return
            }
            val ended = end > Instant.EPOCH && car.updated?.isAfter(end) != true // Kia hasn't heard that this app's run is over
            val old = car.batteryAt?.isBefore(now.minus(Duration.ofHours(24))) == true
            val plug = if (car.cableUnknown) "it isn't known whether the car is plugged in" else "the car isn't plugged in"
            when {
                car.inUse && car.updated?.isAfter(now.minus(Duration.ofMinutes(30))) == true -> return over("climate did not start", "The car is in use.", false)
                car.climateOn && !ended && !car.climateMayBeOff(0, now) -> return over("climate was already on", "Kia says it is on, so nothing was sent.", true)
                !car.pluggedIn && (car.soc == null || old) -> return over("climate did not start", "Kia sent no battery level, so the app can't tell whether there is enough. Try Refresh from the car, under More.", true)
                !car.pluggedIn && car.soc!! < h.floor -> return over("climate did not start", "The battery is at ${car.soc}%, below the ${h.floor}% you chose, and $plug.", true)
            }
            val degrees = Prefs.from(p, region).degrees
            val auto = ClimateKeys.readAuto(p, region, h.slot)
            var plan: AutoPlan? = null
            if (auto.on) {
                val spot = car.spot ?: api.spot() ?: return over("climate did not start", "Kia has no position for the car, so the weather there isn't known.", true)
                val outside = try { Weather.read(weather(Weather.address(spot))) } catch (e: IOException) { null } ?: return later("The weather could not be looked up. To start without it, turn off Auto climate.")
                plan = auto.plan(outside, run)
                if (plan.mild) return over("climate wasn't needed", "It's ${degrees.outside(plan.outside)}, which you set as mild.", false)
            }
            // All of that can take a minute, and the person may have changed their mind.
            Preheat.load(p).let { if (!it.on || it.slot != h.slot || due.key in it.skipped) return }
            val set = plan?.preset ?: ClimateKeys.read(p, region, h.slot)
            val doing = (when (plan?.heating) { true -> "heating to "; false -> "cooling to "; null -> "climate on at " }) + degrees.text(set.temp, region)
            // From here on the car may have heard it, so this one is never sent again, nor another one that this run covers.
            val until = now.plus(Duration.ofMinutes(set.minutes.toLong()))
            if (!ifOpen(work) { finish(p, twins + open.filter { it.leave <= until.plus(CLOSE) }.map { it.key }); work.sent = "$name: $doing" }) return
            when (api.startClimate(set.temp, set.minutes, set.extras)) {
                Outcome.DONE -> {
                    ClimateKeys.on(p, h.slot, now.toEpochMilli(), set.minutes)
                    Widgets.save(context, api.carName, car.after(Command.CLIMATE_ON), h.slot, api.cars.size > 1, quiet = false)
                    result(context, h.slot, "$name: $doing", "Runs for ${set.minutes} minutes." + (plan?.let { " It's ${degrees.outside(it.outside)}." } ?: ""), what, tell = true, stop = true)
                }
                Outcome.NO_ANSWER -> result(context, h.slot, "$name: $doing", "Sent, but the car has not answered yet. Open the app to check.${car.warning12v()}", what, tell = true, stop = true)
                Outcome.FAILED -> result(context, h.slot, "$name: climate did not start", "Kia reported that the car did not do it.${car.warning12v()}", what, tell = true)
            }
        } catch (_: ConnectionInactive) {
            return
        } catch (e: NotElectricException) {
            Preheat.load(p).copy(on = false).save(p)
            over("Preheat is off", e.message.orEmpty(), true)
        } catch (e: KiaException) {
            // Trying again after a refusal could lock the account.
            if (e.refused) Widgets.refused(context)
            if (work.sent != null && e is UnclearException) unclear("${e.message}. Open the app to check.") else over("climate did not start", e.message ?: "Kia turned it down.", true)
        } catch (e: IOException) {
            if (work.sent != null) unclear("The connection was lost while sending. Open the app to check.") else ifOpen(work) { later("Kia could not be reached.") }
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Exception) { // it must not try this again and again
            if (work.sent != null) unclear("Something went wrong while sending. Open the app to check.") else over("climate did not start", "Something went wrong: ${e.javaClass.simpleName}.", true)
        } finally {
            working(null)
            kiaLine.unlock()
        }
    }

    /** Whether the person would see what it did. */
    fun canTell(context: Context) = Updates.mayNotify(context) && context.getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

    /** The Stop button of the notification. It also calls off what would start again during the run it stops. */
    fun stop(context: Context, api: KiaService, slot: Int, now: Instant = Instant.now()) {
        if (!AccountConnection.legacy(context)) return
        val p = prefs(context)
        val name = api.cars.firstOrNull { it.slot == slot }?.name ?: "Niro Direct"
        fun say(title: String, text: String) = result(context, slot, "$name: $title", text, "", tell = true)
        val until = maxOf(ClimateKeys.end(p, slot), now.plus(Duration.ofMinutes(ClimateKeys.readMinutes(p, slot).toLong())))
        finish(p, upcoming(context, now).filter { it.start < until }.map { it.key })
        if (!api.hasLogin || Widgets.isRefused(context)) return say("climate may still be on", "Open the app to sign in to Kia again.")
        val got = runBlocking { withTimeoutOrNull(45_000) { kiaLine.lock(); true } } == true
        if (!got) return say("climate may still be on", "The app was busy with Kia. Open it to stop climate.")
        working(Work(null, slot))
        try {
            if (!AccountConnection.legacy(context)) return
            if (!api.hasLogin || Widgets.isRefused(context)) return say("climate may still be on", "Open the app to sign in to Kia again.")
            api.use(slot)
            if (api.stopClimate() != Outcome.DONE) return say("climate may still be on", "The car did not confirm it. Open the app to check.")
            ClimateKeys.off(p, slot)
            Widgets.climateOff(context, slot)
            say("climate stopped", "")
        } catch (_: ConnectionInactive) {
            return
        } catch (e: KiaException) {
            if (e.refused) Widgets.refused(context)
            say("climate may still be on", e.message.orEmpty())
        } catch (e: IOException) {
            say("climate may still be on", "Kia could not be reached. Open the app to stop it.")
        } finally { working(null); kiaLine.unlock() }
    }

    // ---------- Saying what it did ----------

    private fun Due.what(context: Context): String = (begin ?: leave).let { clock(context, it) }.let { if (title != null) "For $title at $it." else "To leave at $it." }

    internal fun clock(context: Context, t: Instant): String = DateFormat.getTimeFormat(context).format(Date(t.toEpochMilli()))

    /** [what] can name an event, so a locked screen doesn't show it unless the phone is set to. */
    private fun result(context: Context, slot: Int, title: String, text: String, what: String, tell: Boolean, stop: Boolean = false) {
        val now = Date()
        prefs(context).edit().putString(LAST, "${DateFormat.getMediumDateFormat(context).format(now)}, ${DateFormat.getTimeFormat(context).format(now)}: ${listOf("$title.", text, what).filter { it.isNotEmpty() }.joinToString(" ")}").apply()
        if (!tell || !Updates.mayNotify(context)) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Preheat", NotificationManager.IMPORTANCE_DEFAULT))
        val icon = Icon.createWithResource(context, R.drawable.ic_update)
        fun note(body: String) = Notification.Builder(context, CHANNEL).setSmallIcon(icon).setContentTitle(title).setContentText(body).setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(Widgets.open(context, null, slot)).setAutoCancel(true)
        manager.notify(NOTE, note(listOf(what, text).filter { it.isNotEmpty() }.joinToString(" ")).setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(note(text).build())
            .apply { if (stop) addAction(Notification.Action.Builder(icon, "Stop", PendingIntent.getForegroundService(context, slot, Intent(context, PreheatService::class.java).setAction(STOP).putExtra(Widgets.SLOT, slot), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()) }.build())
    }

    /** Shown while it works, because Android wants to see that something is running. */
    internal fun working(context: Context, text: String): Notification {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(QUIET, "Preheat, while it works", NotificationManager.IMPORTANCE_LOW))
        return Notification.Builder(context, QUIET).setSmallIcon(R.drawable.ic_update).setContentTitle("Preheat").setContentText(text).setContentIntent(Widgets.open(context, null, Preheat.load(prefs(context)).slot)).setOngoing(true).build()
    }

    /** Android stopped it before it was done. */
    @Synchronized internal fun cutShort(context: Context) {
        val w = current ?: return
        current = null
        val sent = w.sent
        if (w.key == null) { result(context, w.slot, "Climate may still be on", "The car has not answered. Open the app to check.", "", tell = true); return }
        finish(prefs(context), listOf(w.key))
        result(context, w.slot, sent ?: "Preheat took too long", if (sent != null) "Sent, but the car has not answered yet. Open the app to check." else "Nothing was sent to the car.", "", tell = true, stop = sent != null)
    }

    internal fun cannotRun(context: Context) = result(context, Preheat.load(prefs(context)).slot, "Preheat did not run", "Android did not let the app run in the background. Open the app, and set its battery use to Unrestricted.", "", tell = true)
}

/** The alarm, and anything that would lose or move it. */
class PreheatReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Preheater.DUE) {
            // An exact alarm may start this from the background.
            try { context.startForegroundService(Intent(context, PreheatService::class.java).setAction(Preheater.DUE)) } catch (e: IllegalStateException) { Preheater.cannotRun(context) }
            return
        }
        if (intent.action !in PLAN_AGAIN || !Preheat.load(context.getSharedPreferences("settings", 0)).on) return
        val pending = goAsync()
        Thread { try { Preheater.plan(context.applicationContext) } finally { pending?.finish() } }.start()
    }
    private companion object { val PLAN_AGAIN = setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED) }
}

/** Talks to Kia while the phone is asleep. Android gives this kind about three minutes. */
class PreheatService : Service() {
    private val worker = Executors.newSingleThreadExecutor()

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val stop = intent?.action == Preheater.STOP
        startForeground(Preheater.WORKING, Preheater.working(this, if (stop) "Stopping climate…" else "Checking the car…"))
        if (stop) getSystemService(NotificationManager::class.java).cancel(Preheater.NOTE)
        val awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NiroDirect:preheat").apply { acquire(170_000) }
        worker.execute {
            try {
                val store = SecureStore(this); val api = kiaService(store, savedRegion(store))
                if (stop) Preheater.stop(this, api, intent!!.getIntExtra(Widgets.SLOT, 0))
                else Preheater.run(this, api, savedRegion(store))
            } catch (_: InterruptedException) { // Android ended it, and onTimeout said so
            } finally {
                Thread.interrupted()
                runCatching { Preheater.plan(this) }
                if (awake.isHeld) awake.release()
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int) { Preheater.cutShort(this); worker.shutdownNow(); stopSelf() }
    override fun onDestroy() { worker.shutdown(); super.onDestroy() }
}

/** Replans after calendar changes; opted-in routing may contact HeiGIT, never Kia. */
class PreheatJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread { runCatching { DriveTimes.refresh(this) }; runCatching { Preheater.plan(this) }; if (runCatching { Preheater.keepWatching(this, params.jobId) }.getOrDefault(false) != true) jobFinished(params, false) }.start()
        return true
    }
    override fun onStopJob(params: JobParameters) = false
}
