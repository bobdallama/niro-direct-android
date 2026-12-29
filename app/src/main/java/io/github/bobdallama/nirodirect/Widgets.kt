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
import android.os.Bundle
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.view.View
import android.widget.RemoteViews
import kotlinx.coroutines.sync.Mutex
import org.json.JSONArray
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

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = Widgets.draw(context) // resized

    override fun onDeleted(context: Context, ids: IntArray) = Widgets.removed(context, ids)

    override fun onDisabled(context: Context) = Widgets.schedule(context)

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Widgets.REFRESH) Widgets.refresh(context) else super.onReceive(context, intent)
    }
}

/** What the widgets show. It has no position, login or vehicle ID. */
data class WidgetCar(val name: String, val soc: Int?, val range: Int?, val km: Boolean, val locked: Boolean?, val climateOn: Boolean, val charging: Boolean, val pluggedIn: Boolean, val updated: Instant?, val problems: List<String> = emptyList(), val left: String? = null) {
    constructor(name: String, c: CarStatus) : this(name, c.soc, c.range, c.km, c.locked, c.climateOn, c.charging, c.pluggedIn, c.batteryAt ?: c.updated, c.problems(), c.timeLeft())

    fun text(): String = JSONObject().put("name", name).putOpt("soc", soc).putOpt("range", range).put("km", km).putOpt("locked", locked)
        .put("climate", climateOn).put("charging", charging).put("plugged", pluggedIn).putOpt("updated", updated?.toEpochMilli()).put("problems", JSONArray(problems)).putOpt("left", left).toString()

    private val lock get() = when (locked) { true -> "Locked"; false -> "Unlocked"; null -> "Lock unknown" }

    /** Such as "Locked · Trunk open · Charging, 35 min left". The small widget has [extra] on a line of its own. */
    fun line(medium: Boolean) = (listOf(lock) + (if (medium) problems else emptyList()) + listOfNotNull(
        "Climate on".takeIf { climateOn }, if (charging) "Charging" + (left?.takeIf { medium }?.let { ", $it" } ?: "") else "Plugged in".takeIf { pluggedIn },
    )).joinToString(" · ")
    fun extra() = problems.joinToString(" · ").ifEmpty { left.orEmpty() }

    companion object {
        fun from(text: String?): WidgetCar? = runCatching {
            val o = JSONObject(text ?: return null)
            WidgetCar(o.getString("name"), o.at("soc").whole(), o.at("range").whole(), o.optBoolean("km"), o.at("locked") as? Boolean,
                o.optBoolean("climate"), o.optBoolean("charging"), o.optBoolean("plugged"), (o.at("updated") as? Number)?.let { Instant.ofEpochMilli(it.toLong()) },
                o.optJSONArray("problems")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty(), o.at("left") as? String)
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
    const val SLOT = "slot"
    /** What a widget may ask the app for. */
    val COMMANDS = setOf(Command.LOCK, Command.UNLOCK, Command.CLIMATE_ON, Command.CLIMATE_OFF)
    private const val CAR = "widgetCar"
    private const val NOTE = "widgetNote"
    private const val OF = "widgetSlot"
    private const val MANY = "widgetMany"
    private const val FAILS = "widgetFails"
    private const val REFUSED = "loginRefused"
    private const val MAX_FAILS = 3
    private const val EVERY_JOB = 2
    private const val NOW_JOB = 3
    private const val REFRESHING = "Refreshing…"
    private const val SIGN_IN = "Open the app to sign in"
    private val KINDS = listOf(SmallWidget::class.java, MediumWidget::class.java)

    private fun prefs(context: Context): SharedPreferences = context.getSharedPreferences("settings", 0)
    private fun ids(context: Context, kind: Class<*>) = AppWidgetManager.getInstance(context)?.getAppWidgetIds(ComponentName(context, kind)) ?: IntArray(0)
    /** Which car a widget shows, or null while nobody has chosen one. */
    private fun slotOf(context: Context, id: Int): Int? = prefs(context).run { if (contains(OF + id)) getInt(OF + id, 0) else null }
    private fun slots(context: Context) = KINDS.flatMap { k -> ids(context, k).toList().mapNotNull { slotOf(context, it) } }.distinct().ifEmpty { listOf(0) }
    /** The cars to read: those on widgets, and all of them when alerts are on. */
    private fun wanted(context: Context, api: KiaService) =
        if (Alerts.any(prefs(context))) (api.cars.map { it.slot } + if (any(context)) slots(context) else emptyList()).distinct().ifEmpty { listOf(0) } else slots(context)

    /** Ties the widgets without a car to [slot]. */
    private fun settle(context: Context, slot: Int) {
        val open = KINDS.flatMap { ids(context, it).toList() }.filter { slotOf(context, it) == null }
        if (open.isNotEmpty()) prefs(context).edit().apply { open.forEach { putInt(OF + it, slot) } }.apply()
    }

    private fun any(context: Context) = KINDS.any { ids(context, it).isNotEmpty() }

    fun choose(context: Context, id: Int, slot: Int) {
        prefs(context).edit().putInt(OF + id, slot).apply()
        draw(context)
        schedule(context)
        refresh(context)
    }

    fun removed(context: Context, ids: IntArray) = prefs(context).edit().apply { ids.forEach { remove(OF + it) } }.apply()

    /** Keeps the newest data for the widgets. */
    fun save(context: Context, name: String, car: CarStatus, slot: Int = 0, many: Boolean = false, quiet: Boolean = true) {
        if (!AccountConnection.legacy(context)) { draw(context); return }
        // Widgets from before there was a second car, or from an older version, stay with the car they have.
        if (!many) settle(context, slot) else if (!prefs(context).getBoolean(MANY, false)) settle(context, 0)
        prefs(context).edit().putBoolean(MANY, many).apply()
        prefs(context).edit().putString(CAR + forSlot(slot), WidgetCar(name, car.copy(climateOn = car.climateOn && !car.climateMayBeOff(prefs(context).getLong("climateStarted" + forSlot(slot), 0)))).text()).remove(NOTE + forSlot(slot)).remove(FAILS).remove(REFUSED).apply()
        Alerts.look(context, slot, name, car, quiet)
        draw(context)
        schedule(context)
    }

    fun rename(context: Context, slot: Int, name: String) {
        val car = WidgetCar.from(prefs(context).getString(CAR + forSlot(slot), null)) ?: return
        prefs(context).edit().putString(CAR + forSlot(slot), car.copy(name = name).text()).apply()
        draw(context)
    }

    fun signedOut(context: Context) {
        val p = prefs(context)
        p.edit().apply { p.all.keys.filter { it.startsWith(CAR) || it.startsWith(NOTE) }.forEach { remove(it) } }.remove(FAILS).remove(REFUSED).apply()
        Alerts.forget(p)
        draw(context)
        schedule(context)
    }

    // ---------- Getting data ----------

    /** Reads Kia's saved data about every half hour, only while there is a widget or an alert and someone is signed in. */
    fun schedule(context: Context) {
        val jobs = context.getSystemService(JobScheduler::class.java)
        val alerts = Alerts.any(prefs(context)) && prefs(context).all.keys.any { it.startsWith(CAR) } // the saved data goes away when they sign out
        if (!AccountConnection.legacy(context)) { jobs.cancel(EVERY_JOB); jobs.cancel(NOW_JOB); return }
        if (!(any(context) || alerts) || stopped(context)) { jobs.cancel(EVERY_JOB); return }
        if (jobs.getPendingJob(EVERY_JOB) != null) return
        jobs.schedule(job(context, EVERY_JOB).setPeriodic(TimeUnit.MINUTES.toMillis(30)).setPersisted(true).build())
    }

    fun refresh(context: Context) {
        if (!AccountConnection.legacy(context)) { schedule(context); draw(context); return }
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

    /** Kia turned down the login outside the app. */
    internal fun refused(context: Context) {
        prefs(context).edit().putInt(FAILS, MAX_FAILS).putBoolean(REFUSED, true).apply()
        Alerts.paused(context)
        note(context, SIGN_IN)
        schedule(context)
    }
    internal fun isRefused(context: Context) = prefs(context).getBoolean(REFUSED, false)

    internal fun climateOff(context: Context, slot: Int) {
        val car = WidgetCar.from(prefs(context).getString(CAR + forSlot(slot), null)) ?: return
        prefs(context).edit().putString(CAR + forSlot(slot), car.copy(climateOn = false).text()).apply()
        draw(context)
    }

    /** Blocks, so run it off the main thread. */
    fun load(context: Context, api: KiaService) {
        if (!AccountConnection.legacy(context)) { draw(context); return }
        if (stopped(context)) { draw(context); return }
        // When the app is already talking to Kia, it updates the widgets itself.
        if (!kiaLine.tryLock()) { note(context, null); return }
        try {
            if (!AccountConnection.legacy(context)) return
            if (!api.hasLogin) { signedOut(context); return }
            for (slot in wanted(context, api)) {
                api.use(slot)
                try {
                    val car = api.read(prefs(context))
                    if (!api.hasLogin || !AccountConnection.legacy(context)) return // signed out or switched meanwhile
                    HistoryFile.record(context, slot, car)
                    save(context, api.carName, car, slot, api.cars.size > 1, quiet = false)
                } catch (e: CarGoneException) {
                    prefs(context).edit().remove(CAR + forSlot(slot)).putString(NOTE + forSlot(slot), "Kia no longer lists this car").apply()
                    draw(context)
                }
            }
        } catch (_: ConnectionInactive) {
            draw(context)
        } catch (e: KiaException) {
            val fails = if (e.signIn) MAX_FAILS else prefs(context).getInt(FAILS, 0) + 1
            prefs(context).edit().putInt(FAILS, fails).apply { if (e.refused) putBoolean(REFUSED, true) }.apply()
            if (fails >= MAX_FAILS) Alerts.paused(context)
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
    fun interrupted(context: Context) { if (slots(context).any { prefs(context).getString(NOTE + forSlot(it), null) == REFRESHING }) note(context, null) }

    internal fun note(context: Context, text: String?) {
        prefs(context).edit().apply { slots(context).forEach { putString(NOTE + forSlot(it), text) } }.apply()
        draw(context)
    }

    // ---------- Drawing ----------

    fun draw(context: Context) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        KINDS.forEach { kind -> ids(context, kind).forEach { manager.updateAppWidget(it, slotOf(context, it).let { slot ->
            if (AccountConnection.legacy(context) && slot == null && prefs(context).getBoolean(MANY, false)) choice(context, it) else views(context, kind == MediumWidget::class.java, slot ?: 0, roomy(context, manager.getAppWidgetOptions(it))) }) } }
    }

    /** A new widget when there is more than one car. Not every home screen can ask while adding it, so the widget asks. */
    internal fun choice(context: Context, id: Int) = RemoteViews(context.packageName, layout(context, medium = false)).apply {
        setViewVisibility(R.id.body, View.GONE)
        setViewVisibility(R.id.empty, View.VISIBLE)
        setTextViewText(R.id.empty, "Tap to choose a car")
        val intent = Intent(context, WidgetSetup::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        setOnClickPendingIntent(android.R.id.background, PendingIntent.getActivity(context, 100_000 + id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    }

    /** Tall enough for every line of the small widget. The largest height is the one with the phone upright. */
    private fun roomy(context: Context, options: Bundle) = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT) >= 180 * context.resources.configuration.fontScale

    private fun layout(context: Context, medium: Boolean) = when (Prefs.look(prefs(context))) {
        WidgetLook.AUTO -> if (medium) R.layout.widget_medium else R.layout.widget_small
        WidgetLook.LIGHT -> if (medium) R.layout.widget_medium_light else R.layout.widget_small_light
        WidgetLook.DARK -> if (medium) R.layout.widget_medium_dark else R.layout.widget_small_dark
    }

    internal fun views(context: Context, medium: Boolean, slot: Int = 0, roomy: Boolean = false): RemoteViews {
        val paused = !AccountConnection.legacy(context)
        val car = if (paused) null else WidgetCar.from(prefs(context).getString(CAR + forSlot(slot), null))
        val note = prefs(context).getString(NOTE + forSlot(slot), null)
        val v = RemoteViews(context.packageName, layout(context, medium))
        v.setOnClickPendingIntent(android.R.id.background, open(context, null, slot))
        v.setViewVisibility(R.id.body, if (car == null) View.GONE else View.VISIBLE)
        v.setViewVisibility(R.id.empty, if (car == null) View.VISIBLE else View.GONE)
        if (car == null) { v.setTextViewText(R.id.empty, if (paused) "UK/Europe: open app for read-only status" else note ?: SIGN_IN); return v }

        v.setTextViewText(R.id.name, car.name)
        v.setViewVisibility(R.id.range, View.VISIBLE)
        v.setViewVisibility(R.id.name, if (context.resources.configuration.fontScale > 1.15f) View.GONE else View.VISIBLE) // leaves room for large text
        v.setTextViewText(R.id.soc, car.soc?.let { "$it%" } ?: "--")
        color(context, v, R.id.soc, when { car.soc == null -> Paint.DIM; car.soc <= 15 -> Paint.RED; car.soc <= 30 -> Paint.AMBER; else -> Paint.GREEN })
        v.setTextViewText(R.id.range, car.range?.let { "$it ${if (car.km) "km" else "mi"}" } ?: "Range unknown")
        v.setProgressBar(R.id.bar, 100, car.soc ?: 0, false)
        v.setTextViewText(R.id.line, car.line(medium))
        color(context, v, R.id.line, when { car.locked == false -> Paint.RED; medium && car.problems.isNotEmpty() -> Paint.AMBER; car.locked == null -> Paint.DIM; else -> Paint.TEXT })
        if (!medium) {
            val extra = car.extra()
            v.setTextViewText(R.id.extra, extra)
            v.setViewVisibility(R.id.extra, if (extra.isEmpty()) View.GONE else View.VISIBLE)
            color(context, v, R.id.extra, if (car.problems.isEmpty()) Paint.TEXT else Paint.AMBER)
            // On a short widget it takes the place of the name, or of the range when the name tells two cars apart.
            if (extra.isNotEmpty() && !roomy) v.setViewVisibility(if (prefs(context).getBoolean(MANY, false)) R.id.range else R.id.name, View.GONE)
        }
        v.setTextViewText(R.id.time, note ?: time(context, car.updated))
        if (medium) {
            val look = CarLook.of(prefs(context), slot)
            val photo = if (look.photo > 0) CarPhoto.read(context, slot, small = true) else null
            if (photo != null) v.setImageViewBitmap(R.id.car, photo) else v.setImageViewResource(R.id.car, look.picture)
            v.setInt(R.id.car, "setBackgroundResource", if (photo == null && look.color.dark) R.drawable.w_glow else 0)
            val lock = if (car.locked == true) Command.UNLOCK else Command.LOCK
            v.setTextViewText(R.id.lock, if (lock == Command.LOCK) "Lock" else "Unlock")
            v.setOnClickPendingIntent(R.id.lock, open(context, lock, slot))
            v.setTextViewText(R.id.climate, if (car.climateOn) "Stop climate" else "Climate")
            v.setOnClickPendingIntent(R.id.climate, open(context, if (car.climateOn) Command.CLIMATE_OFF else Command.CLIMATE_ON, slot))
            v.setOnClickPendingIntent(R.id.refresh, PendingIntent.getBroadcast(context, 0, Intent(context, MediumWidget::class.java).setAction(REFRESH), PendingIntent.FLAG_IMMUTABLE))
        }
        return v
    }

    private enum class Paint(val auto: Int, val light: Int, val dark: Int) {
        TEXT(R.color.w_text, R.color.l_text, R.color.d_text), DIM(R.color.w_dim, R.color.l_dim, R.color.d_dim), GREEN(R.color.w_green, R.color.l_green, R.color.d_green),
        AMBER(R.color.w_amber, R.color.l_amber, R.color.d_amber), RED(R.color.w_red, R.color.l_red, R.color.d_red),
    }

    /** From Android 12 on, the color follows the phone's light or dark setting without a redraw. */
    private fun color(context: Context, v: RemoteViews, id: Int, paint: Paint) =
        color(context, v, id, when (Prefs.look(prefs(context))) { WidgetLook.AUTO -> paint.auto; WidgetLook.LIGHT -> paint.light; WidgetLook.DARK -> paint.dark })
    private fun color(context: Context, v: RemoteViews, id: Int, color: Int) =
        if (Build.VERSION.SDK_INT >= 31) v.setColor(id, "setTextColor", color) else v.setTextColor(id, context.getColor(color))

    /** A clock time, because "5 min ago" would be wrong until the next redraw. */
    private fun time(context: Context, t: Instant?): String {
        val ms = t?.toEpochMilli() ?: return "Update time unknown"
        val clock = DateFormat.getTimeFormat(context).format(Date(ms))
        return if (t.atZone(ZoneId.systemDefault()).toLocalDate() == LocalDate.now()) "As of $clock" else "As of " + DateUtils.formatDateTime(context, ms, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR) + ", $clock"
    }

    internal fun open(context: Context, c: Command?, slot: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(SLOT, slot)
        if (c != null) intent.putExtra(COMMAND, c.name)
        return PendingIntent.getActivity(context, 100 * (slot + 1) + (c?.ordinal ?: 99), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}

/** Gets Kia's saved data for the widgets and alerts. */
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
