package io.github.bobdallama.nirodirect

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.view.View
import android.widget.RemoteViews
import kotlinx.coroutines.sync.Mutex
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.concurrent.TimeUnit

/** Battery, range and lock. */
class SmallWidget : CarWidget()

/** The same, with buttons. */
class MediumWidget : CarWidget()

abstract class CarWidget : AppWidgetProvider() {
    // Runs when a widget is added, after a restart and after an app update.
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        Widgets.draw(context)
        Widgets.schedule(context)
        Widgets.refresh(context)
    }

    override fun onDisabled(context: Context) = Widgets.schedule(context)

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Widgets.REFRESH) Widgets.refresh(context) else super.onReceive(context, intent)
    }
}

/** What the widgets show. It has no position, login or vehicle ID. */
data class WidgetCar(val name: String, val soc: Int?, val range: Int?, val km: Boolean, val locked: Boolean?, val climateOn: Boolean, val charging: Boolean, val pluggedIn: Boolean, val updated: Instant?) {
    constructor(name: String, c: CarStatus) : this(name, c.soc, c.range, c.km, c.locked, c.climateOn, c.charging, c.pluggedIn, c.updated)

    fun text(): String = JSONObject().put("name", name).putOpt("soc", soc).putOpt("range", range).put("km", km).putOpt("locked", locked)
        .put("climate", climateOn).put("charging", charging).put("plugged", pluggedIn).putOpt("updated", updated?.toEpochMilli()).toString()

    /** Such as "Locked · Charging". */
    fun line() = listOfNotNull(
        when (locked) { true -> "Locked"; false -> "Unlocked"; null -> "Lock unknown" },
        "Climate on".takeIf { climateOn }, if (charging) "Charging" else "Plugged in".takeIf { pluggedIn },
    ).joinToString(" · ")

    companion object {
        fun from(text: String?): WidgetCar? = runCatching {
            val o = JSONObject(text ?: return null)
            WidgetCar(o.getString("name"), o.at("soc").whole(), o.at("range").whole(), o.optBoolean("km"), o.at("locked") as? Boolean,
                o.optBoolean("climate"), o.optBoolean("charging"), o.optBoolean("plugged"), (o.at("updated") as? Number)?.let { Instant.ofEpochMilli(it.toLong()) })
        }.getOrNull()
    }
}

/** One conversation with Kia at a time, because the app and the widgets share a session and a new one ends the old one. */
internal val kiaLine = Mutex()

/**
 * The home screen widgets. They read what Kia already has, so they never wake the car. Their buttons send nothing either:
 * they open the app, which asks first.
 */
object Widgets {
    const val REFRESH = "io.github.bobdallama.nirodirect.REFRESH"
    const val COMMAND = "command"
    /** What a widget may ask the app for. */
    val COMMANDS = setOf(Command.LOCK, Command.UNLOCK, Command.CLIMATE_ON, Command.CLIMATE_OFF)
    private const val CAR = "widgetCar"
    private const val NOTE = "widgetNote"
    private const val FAILS = "widgetFails"
    private const val MAX_FAILS = 3
    private const val EVERY_JOB = 2
    private const val NOW_JOB = 3
    private const val REFRESHING = "Refreshing…"
    private const val SIGN_IN = "Open the app to sign in"
    private val KINDS = listOf(SmallWidget::class.java, MediumWidget::class.java)

    private fun prefs(context: Context): SharedPreferences = context.getSharedPreferences("settings", 0)
    private fun ids(context: Context, kind: Class<*>) = AppWidgetManager.getInstance(context)?.getAppWidgetIds(ComponentName(context, kind)) ?: IntArray(0)
    private fun any(context: Context) = KINDS.any { ids(context, it).isNotEmpty() }

    /** Keeps the newest data for the widgets. */
    fun save(context: Context, name: String, car: CarStatus) {
        prefs(context).edit().putString(CAR, WidgetCar(name, car).text()).remove(NOTE).remove(FAILS).apply()
        draw(context)
        schedule(context)
    }

    fun signedOut(context: Context) {
        prefs(context).edit().remove(CAR).remove(NOTE).remove(FAILS).apply()
        draw(context)
        schedule(context)
    }

    // ---------- Getting data ----------

    /** Reads Kia's saved data about every half hour, only while there is a widget and someone is signed in. */
    fun schedule(context: Context) {
        val jobs = context.getSystemService(JobScheduler::class.java)
        if (!any(context) || stopped(context)) { jobs.cancel(EVERY_JOB); return }
        if (jobs.getPendingJob(EVERY_JOB) != null) return
        jobs.schedule(job(context, EVERY_JOB).setPeriodic(TimeUnit.MINUTES.toMillis(30)).setPersisted(true).build())
    }

    fun refresh(context: Context) {
        if (stopped(context)) { draw(context); return }
        val jobs = context.getSystemService(JobScheduler::class.java)
        if (jobs.getPendingJob(NOW_JOB) != null) return
        note(context, REFRESHING)
        // Android allows only so many of the quick kind. When they run out, a normal job does the same a little later.
        if (Build.VERSION.SDK_INT >= 31 && jobs.schedule(job(context, NOW_JOB).setExpedited(true).build()) == JobScheduler.RESULT_SUCCESS) return
        jobs.schedule(job(context, NOW_JOB).build())
    }

    private fun job(context: Context, id: Int) = JobInfo.Builder(id, ComponentName(context, WidgetJob::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)

    /** After a few refusals only the app may try again, because Kia locks accounts that keep sending a wrong password. */
    private fun stopped(context: Context) = prefs(context).getInt(FAILS, 0) >= MAX_FAILS

    /** Blocks, so run it off the main thread. */
    fun load(context: Context, api: KiaService) {
        if (stopped(context)) { draw(context); return }
        // When the app is already talking to Kia, it updates the widgets itself.
        if (!kiaLine.tryLock()) { note(context, null); return }
        try {
            if (!api.hasLogin) { signedOut(context); return }
            val car = api.status()
            if (api.hasLogin) save(context, api.carName, car) // unless they signed out meanwhile
        } catch (e: KiaException) {
            val fails = if (e.signIn) MAX_FAILS else prefs(context).getInt(FAILS, 0) + 1
            prefs(context).edit().putInt(FAILS, fails).apply()
            note(context, if (e.signIn) SIGN_IN else if (fails >= MAX_FAILS) "Open the app to refresh" else "Kia didn't answer")
            schedule(context)
        } catch (e: IOException) {
            note(context, "No connection to Kia")
        } catch (e: Exception) {
            note(context, "Couldn't refresh")
        } finally {
            kiaLine.unlock()
        }
    }

    /** Android ended the job early. Other notes stay, because stopping after refusals also ends the job. */
    fun interrupted(context: Context) { if (prefs(context).getString(NOTE, null) == REFRESHING) note(context, null) }

    internal fun note(context: Context, text: String?) {
        prefs(context).edit().putString(NOTE, text).apply()
        draw(context)
    }

    // ---------- Drawing ----------

    fun draw(context: Context) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        KINDS.forEach { kind -> ids(context, kind).let { if (it.isNotEmpty()) manager.updateAppWidget(it, views(context, kind == MediumWidget::class.java)) } }
    }

    internal fun views(context: Context, medium: Boolean): RemoteViews {
        val car = WidgetCar.from(prefs(context).getString(CAR, null))
        val note = prefs(context).getString(NOTE, null)
        val v = RemoteViews(context.packageName, if (medium) R.layout.widget_medium else R.layout.widget_small)
        v.setOnClickPendingIntent(android.R.id.background, open(context, null))
        v.setViewVisibility(R.id.body, if (car == null) View.GONE else View.VISIBLE)
        v.setViewVisibility(R.id.empty, if (car == null) View.VISIBLE else View.GONE)
        if (car == null) { v.setTextViewText(R.id.empty, note ?: SIGN_IN); return v }

        v.setTextViewText(R.id.name, car.name)
        v.setViewVisibility(R.id.name, if (context.resources.configuration.fontScale > 1.15f) View.GONE else View.VISIBLE) // leaves room for large text
        v.setTextViewText(R.id.soc, car.soc?.let { "$it%" } ?: "--")
        color(context, v, R.id.soc, when { car.soc == null -> R.color.w_dim; car.soc <= 15 -> R.color.w_red; car.soc <= 30 -> R.color.w_amber; else -> R.color.w_green })
        v.setTextViewText(R.id.range, car.range?.let { "$it ${if (car.km) "km" else "mi"}" } ?: "Range unknown")
        v.setProgressBar(R.id.bar, 100, car.soc ?: 0, false)
        v.setTextViewText(R.id.line, car.line())
        color(context, v, R.id.line, when (car.locked) { true -> R.color.w_text; false -> R.color.w_red; null -> R.color.w_dim })
        v.setTextViewText(R.id.time, note ?: time(context, car.updated))
        if (medium) {
            val lock = if (car.locked == true) Command.UNLOCK else Command.LOCK
            v.setTextViewText(R.id.lock, if (lock == Command.LOCK) "Lock" else "Unlock")
            v.setOnClickPendingIntent(R.id.lock, open(context, lock))
            v.setTextViewText(R.id.climate, if (car.climateOn) "Stop climate" else "Climate")
            v.setOnClickPendingIntent(R.id.climate, open(context, if (car.climateOn) Command.CLIMATE_OFF else Command.CLIMATE_ON))
            v.setOnClickPendingIntent(R.id.refresh, PendingIntent.getBroadcast(context, 0, Intent(context, MediumWidget::class.java).setAction(REFRESH), PendingIntent.FLAG_IMMUTABLE))
        }
        return v
    }

    /** From Android 12 on, the color follows the phone's light or dark setting without a redraw. */
    private fun color(context: Context, v: RemoteViews, id: Int, color: Int) =
        if (Build.VERSION.SDK_INT >= 31) v.setColor(id, "setTextColor", color) else v.setTextColor(id, context.getColor(color))

    /** A clock time, because "5 min ago" would be wrong until the next redraw. */
    private fun time(context: Context, t: Instant?): String {
        val ms = t?.toEpochMilli() ?: return "Update time unknown"
        val clock = DateFormat.getTimeFormat(context).format(Date(ms))
        return if (t.atZone(ZoneId.systemDefault()).toLocalDate() == LocalDate.now()) "As of $clock" else "As of " + DateUtils.formatDateTime(context, ms, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR) + ", $clock"
    }

    private fun open(context: Context, c: Command?): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (c != null) intent.putExtra(COMMAND, c.name)
        return PendingIntent.getActivity(context, 100 + (c?.ordinal ?: -1), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}

/** Gets Kia's saved data for the widgets. */
class WidgetJob : JobService() {
    @Volatile private var worker: Thread? = null

    override fun onStartJob(params: JobParameters): Boolean {
        worker = Thread {
            val store = SecureStore(this)
            Widgets.load(this, kiaService(store, savedRegion(store)))
            jobFinished(params, false)
        }.apply { start() }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean { worker?.interrupt(); Widgets.interrupted(this); return false }
}
