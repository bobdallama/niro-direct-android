package io.github.bobdallama.nirodirect

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** How long before an event to leave, in minutes. */
internal val TRAVEL = 0..120
/** The battery level below which an unplugged car is left alone. */
internal val FLOORS = 20..80
internal const val MAX_TIMES = 6

/** A regular time to leave. [minute] is counted from midnight. */
data class LeaveTime(val minute: Int, val days: Set<DayOfWeek>, val on: Boolean = true) {
    fun daysText(): String = when {
        days.size == 7 -> "Every day"
        days == WORKDAYS -> "Weekdays"
        days == DayOfWeek.entries.toSet() - WORKDAYS -> "Weekends"
        else -> days.sorted().joinToString { it.name.take(3).lowercase().replaceFirstChar(Char::uppercase) }
    }
    companion object { val WORKDAYS = DayOfWeek.entries.take(5).toSet() }
}

/** Starting climate by itself. [travel] is how long before an event to leave, and [floor] a battery level in percent. */
data class Preheat(
    val on: Boolean = false, val slot: Int = 0, val times: List<LeaveTime> = emptyList(),
    val calendar: Boolean = false, val travel: Int = 30, val calendarsOff: Set<Long> = emptySet(), val floor: Int = 30,
    /** The [Due.key] of each one to leave out. */ val skipped: Set<String> = emptySet(),
) {
    /** Every departure whose climate would run between [from] and [to], also the skipped ones. [run] is in minutes. */
    fun dues(events: List<CalEvent>, run: Int, from: Instant, to: Instant, zone: ZoneId = ZoneId.systemDefault(), estimates: Map<String, DriveEstimate> = emptyMap(), now: Instant = from): List<Due> {
        fun due(key: String, title: String?, leave: Instant, begin: Instant? = null) = Due(key, title, leave, leave.minus(Duration.ofMinutes(run.toLong())), begin)
        val first = from.atZone(zone).toLocalDate()
        val days = generateSequence(first) { it.plusDays(1) }.takeWhile { !it.isAfter(to.atZone(zone).toLocalDate().plusDays(1)) }.toList()
        val regular = times.filter { it.on }.flatMap { t -> days.filter { it.dayOfWeek in t.days }.map { d ->
            due("t${t.minute}@$d", null, d.atTime(LocalTime.ofSecondOfDay(t.minute * 60L)).atZone(zone).toInstant()) } }
        val planned = if (calendar) events.filter { it.calendar !in calendarsOff }.map { e ->
            val estimate = estimates[e.key]?.takeIf { it.fresh(now) }
            due(e.key, e.title, e.begin.minus(Duration.ofMinutes((estimate?.takeIf { it.confirmed }?.minutes ?: travel).toLong())), e.begin).copy(drive = estimate)
        } else emptyList()
        return (regular + planned).filter { it.leave > from && it.start <= to }.distinctBy { it.key }.sortedBy { it.start }
    }

    fun json(): String = JSONObject().put("on", on).put("slot", slot).put("calendar", calendar).put("travel", travel).put("floor", floor)
        .put("off", JSONArray(calendarsOff.toList())).put("skipped", JSONArray(skipped.toList().takeLast(40)))
        .put("times", JSONArray(times.map { t -> JSONObject().put("minute", t.minute).put("on", t.on).put("days", JSONArray(t.days.map { it.value })) })).toString()

    fun save(p: SharedPreferences) = p.edit().putString(KEY, json()).apply()

    companion object {
        private const val KEY = "preheat"
        fun load(p: SharedPreferences) = from(p.getString(KEY, null))

        /** Anything missing or out of range goes back to the usual. */
        fun from(text: String?): Preheat = runCatching {
            val o = JSONObject(text ?: return Preheat())
            fun <T : Any> list(k: String, read: (JSONArray, Int) -> T?) = o.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { read(a, it) } }.orEmpty()
            val usual = Preheat()
            Preheat(o.optBoolean("on"), o.optInt("slot"), list("times") { a, i ->
                val t = a.getJSONObject(i); val d = t.getJSONArray("days")
                LeaveTime(t.getInt("minute"), (0 until d.length()).map { DayOfWeek.of(d.getInt(it)) }.toSet(), t.optBoolean("on", true)).takeIf { it.minute in 0 until 1440 && it.days.isNotEmpty() }
            }.take(MAX_TIMES), o.optBoolean("calendar"), o.optInt("travel", 30).takeIf { it in TRAVEL } ?: usual.travel, list("off") { a, i -> a.getLong(i) }.toSet(),
                o.optInt("floor", 30).takeIf { it in FLOORS } ?: usual.floor, list("skipped") { a, i -> a.getString(i) }.toSet())
        }.getOrDefault(Preheat())
    }
}

/** A departure. Climate starts at [start] and ends about when it is time to [leave]. A regular time has no [title] and no [begin]. */
data class Due(val key: String, val title: String?, val leave: Instant, val start: Instant, val begin: Instant? = null, val drive: DriveEstimate? = null)

data class CalEvent(val id: Long, val calendar: Long, val title: String, val begin: Instant, val address: String = "") {
    val key get() = "e${id}@${begin.toEpochMilli()}"
}
data class CalendarInfo(val id: Long, val name: String)

/** Reads locally; addresses are shared only with optional routing after explicit consent. */
object PhoneCalendar {
    fun allowed(context: Context) = context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** Whether it looks like a place to drive to, not a link or a call. */
    fun isPlace(location: String?): Boolean {
        val l = location?.trim()?.lowercase() ?: return false
        if (l.length <= 5 || "://" in l || l.startsWith("www.") || CALLS.any { it in l } || l.count { it.isLetter() } < 4) return false // phone numbers too
        return !ROOM.containsMatchIn(l) || STREET.containsMatchIn(ROOM.replace(l, " "))
    }
    /** Such as "Conference Room B" or "3rd floor". It only counts with a street address next to it. */
    private val ROOM = Regex("\\b(conference|conf|meeting|board|break|class)?\\s*(room|rm|floor|desk|boardroom|classroom|auditorium)\\b\\.?\\s*#?\\w{0,4}\\b")
    private val STREET = Regex("\\b\\d+\\w?\\s+(\\d+(st|nd|rd|th)\\s+)?\\p{L}{2,}")
    private val CALLS = listOf("zoom", "microsoft teams", "teams meeting", "google meet", "meet.google", "webex", "skype", "facetime")

    /** The calendars that the phone shows. */
    fun calendars(context: Context): List<CalendarInfo> = query(context) {
        context.contentResolver.query(Calendars.CONTENT_URI, arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME), "${Calendars.VISIBLE} = 1", null, null)?.use { c ->
            buildList { while (c.moveToNext()) add(CalendarInfo(c.getLong(0), c.getString(1)?.ifBlank { null } ?: "(no name)")) }
        }?.sortedBy { it.name.lowercase() }
    }

    /** Events at a place that start between [from] and [to]. All-day, canceled and declined ones are left out. */
    fun events(context: Context, from: Instant, to: Instant): List<CalEvent> = query(context) {
        val uri = Instances.CONTENT_URI.buildUpon().appendPath("${from.toEpochMilli()}").appendPath("${to.toEpochMilli()}").build()
        val columns = arrayOf(Instances.EVENT_ID, Instances.CALENDAR_ID, Instances.TITLE, Instances.BEGIN, Instances.EVENT_LOCATION, Instances.ALL_DAY, Instances.STATUS, Instances.SELF_ATTENDEE_STATUS)
        context.contentResolver.query(uri, columns, "${Instances.VISIBLE} = 1", null, null)?.use { c ->
            buildList {
                while (c.moveToNext()) {
                    if (c.getInt(5) != 0 || (!c.isNull(6) && c.getInt(6) == Events.STATUS_CANCELED) || c.getInt(7) == Attendees.ATTENDEE_STATUS_DECLINED || !isPlace(c.getString(4))) continue
                    val begin = Instant.ofEpochMilli(c.getLong(3))
                    if (begin >= from) add(CalEvent(c.getLong(0), c.getLong(1), c.getString(2)?.trim()?.ifEmpty { null } ?: "Event", begin, c.getString(4).trim()))
                }
            }
        }
    }

    /** Empty when it isn't allowed. A calendar that can't be read is no reason to crash. */
    private fun <T> query(context: Context, read: () -> List<T>?): List<T> = if (!allowed(context)) emptyList() else runCatching(read).getOrNull().orEmpty()
}
