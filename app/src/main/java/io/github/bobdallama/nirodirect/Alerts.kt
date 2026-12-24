package io.github.bobdallama.nirodirect

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.graphics.drawable.Icon
import android.text.format.DateFormat
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.util.Date

enum class Alert(val key: String) { CHARGED("alertCharged"), UNLOCKED("alertUnlocked"), LOW_12V("alertLow12v") }

/**
 * Notifications about the car. They compare what Kia had at the last look with what it has now, so they can be late and never wake the car.
 */
object Alerts {
    private const val STATE = "alertState"
    private const val CHANNEL = "car"
    private const val PAUSED = 9
    /** How long the car has to be parked and unlocked. */
    private val WAIT: Duration = Duration.ofMinutes(20)

    fun isOn(p: SharedPreferences, a: Alert) = p.getBoolean(a.key, false)
    fun any(p: SharedPreferences) = Alert.entries.any { isOn(p, it) }

    fun set(context: Context, a: Alert, on: Boolean) {
        val p = context.getSharedPreferences("settings", 0)
        if (!any(p)) forget(p) // what was seen long ago is no start for a comparison
        p.edit().putBoolean(a.key, on).apply()
        Widgets.schedule(context)
    }

    fun forget(p: SharedPreferences) = p.edit().apply { p.all.keys.filter { it.startsWith(STATE) }.forEach { remove(it) } }.apply()

    /** What the last look saw. [since] is when the car was first seen parked and unlocked, and [told] the odometer at the last alert about that. [low] is whether the person knows that the 12V battery is low. */
    private class Seen(val at: Instant, val charging: Boolean, val soc: Int?, val since: Instant?, val told: Int?, val low: Boolean) {
        fun text(): String = JSONObject().put("at", at.toEpochMilli()).put("charging", charging).putOpt("soc", soc).putOpt("since", since?.toEpochMilli()).putOpt("told", told).put("low", low).toString()

        companion object {
            private fun JSONObject.time(k: String) = (opt(k) as? Number)?.let { Instant.ofEpochMilli(it.toLong()) }
            fun from(text: String?): Seen? = runCatching { JSONObject(text ?: return null).run { Seen(time("at")!!, optBoolean("charging"), at("soc").whole(), time("since"), at("told").whole(), optBoolean("low")) } }.getOrNull()
        }
    }

    /** Takes in a new reading. With [quiet] the person is looking at the app, so it only remembers. */
    fun look(context: Context, slot: Int, name: String, car: CarStatus, quiet: Boolean, now: Instant = Instant.now()) {
        val p = context.getSharedPreferences("settings", 0)
        if (!any(p)) return
        val key = STATE + forSlot(slot)
        val last = Seen.from(p.getString(key, null))

        // Without a battery level Kia left out the whole battery part, so "not charging" means nothing.
        val knows = car.soc != null && car.batteryAt == null // an old one says nothing about now either
        if (knows && last != null && !quiet && isOn(p, Alert.CHARGED)) charged(last, car)?.let { (title, text) -> tell(context, slot, Alert.CHARGED, "$name: $title", text) }

        // Some data times are off by hours, so the wait never starts before the last look that saw the car locked or in use.
        val left = car.locked == false && !car.inUse
        val since = if (!left) null else last?.since ?: maxOf(car.updated ?: now, last?.at ?: Instant.MIN).coerceAtMost(now)
        // A lock ends it. After a drive the odometer is different, and it can tell again.
        var told = last?.told.takeIf { car.locked != true }
        val here = car.odometer ?: 0
        if (left && !quiet && told != here && isOn(p, Alert.UNLOCKED) && Duration.between(since, now) >= WAIT) {
            val at = car.updated?.let { " Kia's data is from ${DateFormat.getTimeFormat(context).format(Date(it.toEpochMilli()))}, so it may have been locked since." }.orEmpty()
            tell(context, slot, Alert.UNLOCKED, "$name may be unlocked", "It looks parked and unlocked.$at Open the app to check.")
            told = here
        }
        if (car.locked == true) context.getSystemService(NotificationManager::class.java).cancel(id(slot, Alert.UNLOCKED))

        // Once it is low, it has to recover well before there is another alert. Without a new level nothing changes.
        var low = last?.low == true
        if (car.low12v() != null) {
            if (!low && !quiet && isOn(p, Alert.LOW_12V)) tell(context, slot, Alert.LOW_12V, "$name: 12V battery is low", "It is at ${car.battery12v}%. The car may ignore commands until it has been driven. If it keeps getting low, have the battery checked.")
            low = quiet || isOn(p, Alert.LOW_12V)
        } else if ((car.battery12v ?: 0) >= V12_AMBER) {
            low = false
            context.getSystemService(NotificationManager::class.java).cancel(id(slot, Alert.LOW_12V))
        }

        p.edit().putString(key, Seen(now, if (knows) car.charging else last?.charging == true, car.soc ?: last?.soc, since, told, low).text()).apply()
    }

    /** What to say when charging has ended with the car still plugged in. Unplugging says nothing, because someone is there. */
    private fun charged(last: Seen, car: CarStatus): Pair<String, String>? {
        val soc = car.soc ?: return null
        if (car.charging || !car.pluggedIn) return null
        val limit = listOfNotNull(car.limitAc, car.limitDc).minOrNull() ?: 100
        val full = soc >= limit - 1
        return when {
            full && (last.charging || soc - (last.soc ?: soc) >= 3) -> "charging finished" to "The battery is at $soc%." // the second part is for a charge that began and ended between two looks
            last.charging -> "charging stopped" to "The battery is at $soc%, below the limit of $limit%. The car is still plugged in."
            else -> null
        }
    }

    /** The checks have stopped, so silence no longer means that all is well. */
    fun paused(context: Context) {
        if (any(context.getSharedPreferences("settings", 0))) post(context, PAUSED, "Car alerts are paused", "Kia turned down the last checks. Open the app to turn them back on.", 0, null)
    }

    private fun id(slot: Int, a: Alert) = 10 + slot * 10 + a.ordinal

    private fun tell(context: Context, slot: Int, a: Alert, title: String, text: String) = post(context, id(slot, a), title, text, slot, Command.LOCK.takeIf { a == Alert.UNLOCKED })

    private fun post(context: Context, id: Int, title: String, text: String, slot: Int, offer: Command?) {
        if (!Updates.mayNotify(context)) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Car alerts", NotificationManager.IMPORTANCE_DEFAULT))
        val icon = Icon.createWithResource(context, R.drawable.ic_update)
        manager.notify(id, Notification.Builder(context, CHANNEL).setSmallIcon(icon).setContentTitle(title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(Widgets.open(context, null, slot)).setAutoCancel(true)
            // Like the widget buttons, this only opens the app, which asks first.
            .apply { if (offer != null) addAction(Notification.Action.Builder(icon, "Lock", Widgets.open(context, offer, slot)).build()) }.build())
    }
}
