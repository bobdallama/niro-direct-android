package io.github.bobdallama.nirodirect

import android.Manifest
import android.app.*
import android.bluetooth.BluetoothManager
import android.companion.*
import android.content.*
import android.content.pm.PackageManager
import android.os.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors

/** Delay after the chosen car disconnects. Names are only used in code; seconds are saved. */
enum class LockDelay(val seconds: Int, val label: String) {
    THIRTY(30, "30 seconds"), MINUTE(60, "1 minute"), FIVE_MINUTES(300, "5 minutes"), CUSTOM(0, "Custom");
    companion object { fun from(seconds: Int) = entries.firstOrNull { it != CUSTOM && it.seconds == seconds } ?: CUSTOM }
}

val CUSTOM_LOCK_SECONDS = 1..1800
internal fun lockDelayText(seconds: Int): String = when {
    seconds < 60 -> "$seconds " + if (seconds == 1) "second" else "seconds"
    seconds % 60 == 0 -> (seconds / 60).let { "$it " + if (it == 1) "minute" else "minutes" }
    else -> "${seconds / 60} min ${seconds % 60} s"
}

/** One explicit Bluetooth-to-vehicle binding. Never infer a car from the one currently on screen. */
data class WalkAwaySetting(val on: Boolean = false, val slot: Int = 0, val address: String = "", val device: String = "", val identity: String = "", val carName: String = "", val delay: LockDelay = LockDelay.MINUTE, val customSeconds: Int = 120) {
    val waitSeconds get() = if (delay == LockDelay.CUSTOM) customSeconds.coerceIn(CUSTOM_LOCK_SECONDS) else delay.seconds
    val delayText get() = lockDelayText(waitSeconds)
    fun save(p: android.content.SharedPreferences) = p.edit().putString("walkAway", JSONObject().put("on", on).put("slot", slot).put("address", address).put("device", device).put("identity", identity).put("carName", carName).put("delaySeconds", waitSeconds).put("delayMode", delay.name).put("customSeconds", customSeconds).toString()).commit()
    companion object {
        fun load(p: android.content.SharedPreferences): WalkAwaySetting = runCatching {
            JSONObject(p.getString("walkAway", null) ?: return WalkAwaySetting()).run {
                val seconds = optInt("delaySeconds", 60).takeIf { it in CUSTOM_LOCK_SECONDS } ?: 60
                val delay = if (optString("delayMode") == LockDelay.CUSTOM.name && optInt("delaySeconds", 60) in CUSTOM_LOCK_SECONDS) LockDelay.CUSTOM else LockDelay.from(seconds)
                val custom = if (delay == LockDelay.CUSTOM) seconds else optInt("customSeconds", 120).takeIf { it in CUSTOM_LOCK_SECONDS } ?: 120
                WalkAwaySetting(getBoolean("on"), getInt("slot"), getString("address"), getString("device"), getString("identity"), optString("carName"), delay, custom)
            }
        }.getOrDefault(WalkAwaySetting())
    }
}

data class WalkAwayView(val set: WalkAwaySetting = WalkAwaySetting(), val supported: Boolean = true, val ready: Boolean = true, val last: String = "")

/** Process-local on purpose: a killed process or reboot must never replay a delayed lock. */
internal class WalkAwayCycle {
    data class Attempt(val key: String, val set: WalkAwaySetting, val due: Long, @Volatile var sent: Boolean = false)
    private var connected = false
    private var pending: Attempt? = null
    @Synchronized fun appeared(): Boolean {
        connected = true
        val cancelled = pending?.sent == false
        if (pending?.sent != true) pending = null
        return cancelled
    }
    @Synchronized fun disappeared(set: WalkAwaySetting, now: Long): Attempt? {
        if (!set.on || !connected || pending != null) return null
        connected = false
        return Attempt(UUID.randomUUID().toString(), set, now + set.waitSeconds * 1000L).also { pending = it }
    }
    @Synchronized fun get(key: String) = pending?.takeIf { it.key == key }
    @Synchronized fun cancel(key: String? = null): Boolean {
        val p = pending ?: return false
        if ((key != null && key != p.key) || p.sent) return false
        pending = null
        return true
    }
    @Synchronized fun reset() { connected = false; pending = null }
    @Synchronized fun claim(key: String, now: Long, allowed: () -> Boolean): Boolean {
        val p = get(key) ?: return false
        if (p.sent || connected || now < p.due || now > p.due + 60_000 || !allowed()) return false
        p.sent = true // before the network call: no duplicate after an ambiguous response or session retry
        return true
    }
    @Synchronized fun finish(key: String): Boolean { if (get(key) == null) return false; pending = null; return true }
}

@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
object WalkAway {
    private const val CHANNEL = "walkAway"
    internal const val NOTE = 70
    internal const val CANCEL = "io.github.bobdallama.nirodirect.CANCEL_WALK_AWAY"
    internal const val TOKEN = "walkAwayToken"
    internal val cycle = WalkAwayCycle()
    private fun prefs(c: Context) = c.getSharedPreferences("settings", 0)
    fun setting(c: Context) = WalkAwaySetting.load(prefs(c)).let { if (BuildConfig.BETA_FEATURES && AccountConnection.legacy(c)) it else it.copy(on = false) }
    @androidx.annotation.ChecksSdkIntAtLeast(api = 31)
    fun supported(c: Context) = BuildConfig.BETA_FEATURES && AccountConnection.legacy(c) && Build.VERSION.SDK_INT >= 31 && c.packageManager.hasSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP)
    fun bluetoothAllowed(c: Context) = Build.VERSION.SDK_INT < 31 || c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    @android.annotation.SuppressLint("MissingPermission")
    private fun bluetoothOn(c: Context) = bluetoothAllowed(c) && runCatching { c.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true }.getOrDefault(false)
    fun canTell(c: Context) = Updates.mayNotify(c) && c.getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    fun view(c: Context) = WalkAwayView(setting(c), supported(c), bluetoothAllowed(c) && canTell(c) && associated(c, setting(c).address), prefs(c).getString("walkAwayLast", "").orEmpty())

    /** Private digest, including account and region. No vehicle ID is saved in plain settings. */
    internal fun identity(store: Store, slot: Int): String? = runCatching {
        val cars = JSONArray(store.get(Keys.CARS) ?: return null)
        val car = (0 until cars.length()).map { cars.getJSONObject(it) }.singleOrNull { it.getInt("slot") == slot && it.optBoolean("listed") } ?: return null
        val id = car.getString("id").takeIf { it.isNotBlank() } ?: return null
        val user = store.get(Keys.USER)?.lowercase() ?: return null
        MessageDigest.getInstance("SHA-256").digest("${savedRegion(store)}\n$user\n$id".toByteArray()).joinToString("") { "%02x".format(it) }
    }.getOrNull()

    internal fun associated(c: Context, address: String): Boolean = supported(c) && address.isNotEmpty() && runCatching {
        c.getSystemService(CompanionDeviceManager::class.java).associations.any { it.equals(address, true) }
    }.getOrDefault(false)

    /** Only after Android's association consent, from a foreground settings action. */
    fun enable(c: Context, slot: Int, address: String, device: String, expectedIdentity: String): Boolean {
        val store = SecureStore(c)
        if (!supported(c) || !bluetoothAllowed(c) || !canTell(c) || !associated(c, address) || identity(store, slot) != expectedIdentity) return false
        disable(c, forget = false)
        val set = WalkAwaySetting(true, slot, address, device, expectedIdentity, Garage(store).cars().firstOrNull { it.slot == slot }?.name ?: "Chosen car", setting(c).delay, setting(c).customSeconds)
        if (!set.save(prefs(c))) return false
        return try {
            val manager = c.getSystemService(CompanionDeviceManager::class.java)
            if (Build.VERSION.SDK_INT >= 36) {
                val association = manager.myAssociations.single { it.deviceMacAddress?.toString().equals(address, true) }
                manager.startObservingDevicePresence(ObservingDevicePresenceRequest.Builder().setAssociationId(association.id).build())
            } else manager.startObservingDevicePresence(address)
            true
        } catch (_: Exception) { disable(c); false }
    }

    /** New settings cancel an unsent countdown, never shorten an already running one. */
    fun setDelay(c: Context, delay: LockDelay) {
        val old = setting(c)
        if (old.delay == delay) return
        saveDelay(c, old.copy(delay = delay))
    }

    fun setCustomDelay(c: Context, seconds: Int) {
        if (seconds !in CUSTOM_LOCK_SECONDS) return
        val old = setting(c)
        if (old.delay == LockDelay.CUSTOM && old.customSeconds == seconds) return
        saveDelay(c, old.copy(delay = LockDelay.CUSTOM, customSeconds = seconds))
    }

    private fun saveDelay(c: Context, set: WalkAwaySetting) {
        if (!set.save(prefs(c))) return
        if (cycle.cancel()) result(c, "Auto-lock cancelled because the delay changed. Nothing was sent. The new delay applies after the next connection and disconnection.")
    }

    fun pause(c: Context) {
        cycle.reset()
        c.getSystemService(NotificationManager::class.java).cancel(NOTE)
        c.stopService(Intent(c, WalkAwayService::class.java))
    }

    fun disable(c: Context, forget: Boolean = true) {
        val old = setting(c)
        cycle.reset() // before changing settings or clearing credentials
        old.copy(on = false).save(prefs(c))
        if (supported(c) && old.address.isNotEmpty()) runCatching {
            val manager = c.getSystemService(CompanionDeviceManager::class.java)
            if (Build.VERSION.SDK_INT >= 36) {
                manager.myAssociations.firstOrNull { it.deviceMacAddress?.toString().equals(old.address, true) }?.let {
                    manager.stopObservingDevicePresence(ObservingDevicePresenceRequest.Builder().setAssociationId(it.id).build())
                }
            } else manager.stopObservingDevicePresence(old.address)
        }
        c.getSystemService(NotificationManager::class.java).cancel(NOTE)
        c.stopService(Intent(c, WalkAwayService::class.java))
        if (forget && supported(c)) runCatching {
            val manager = c.getSystemService(CompanionDeviceManager::class.java)
            manager.associations.toList().forEach { manager.disassociate(it) }
        }
    }

    internal fun appeared(c: Context, address: String) {
        val s = setting(c)
        if (!s.on || !s.address.equals(address, true)) return
        if (cycle.appeared()) result(c, "Auto-lock cancelled because the car reconnected. Nothing was sent.")
        // A running service observes the cancelled token and exits without sending anything.
    }

    internal fun disappeared(c: Context, address: String) {
        val s = setting(c)
        if (!s.on || !s.address.equals(address, true)) return
        if (!bluetoothOn(c) || !canTell(c) || !associated(c, address)) { cycle.reset(); return }
        val t = cycle.disappeared(s, SystemClock.elapsedRealtime()) ?: return
        try { c.startForegroundService(Intent(c, WalkAwayService::class.java).putExtra(TOKEN, t.key)) }
        catch (_: IllegalStateException) { cycle.finish(t.key); result(c, "Auto-lock did not run. Android did not allow it to run in the background.") }
        catch (_: SecurityException) { cycle.finish(t.key); result(c, "Auto-lock did not run. Check Bluetooth and notification permissions.") }
    }

    internal fun cancel(c: Context, key: String) {
        if (cycle.cancel(key)) result(c, "Auto-lock cancelled. Nothing was sent.")
    }

    internal fun notification(c: Context, t: WalkAwayCycle.Attempt, seconds: Int): Notification {
        val manager = c.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Walk-away lock", NotificationManager.IMPORTANCE_DEFAULT))
        val cancel = PendingIntent.getBroadcast(c, 0, Intent(c, WalkAwayCancel::class.java).setAction(CANCEL).putExtra(TOKEN, t.key), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_update).setContentTitle(t.set.carName.ifBlank { "Chosen car" } + if (t.sent) ": locking…" else ": locking in $seconds seconds")
            .setContentText(if (t.sent) "Waiting for Kia. The command can no longer be cancelled." else "Take your keys. Cancel if someone is staying inside.")
            .setContentIntent(Widgets.open(c, null, t.set.slot)).setOnlyAlertOnce(true).setOngoing(true).setVisibility(Notification.VISIBILITY_PRIVATE)
            .apply { if (!t.sent) addAction(Notification.Action.Builder(null, "Cancel", cancel).build()) }.build()
    }

    internal fun result(c: Context, text: String) {
        val date = java.util.Date()
        val whenItRan = android.text.format.DateFormat.getDateFormat(c).format(date) + " " + android.text.format.DateFormat.getTimeFormat(c).format(date)
        prefs(c).edit().putString("walkAwayLast", "$whenItRan: $text").apply()
        if (!canTell(c)) return
        val manager = c.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Walk-away lock", NotificationManager.IMPORTANCE_DEFAULT))
        manager.notify(NOTE + 1, Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_update).setContentTitle("Walk-away lock").setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(Widgets.open(c, null, setting(c).slot)).build())
    }

    /** Same regional API and command path as the Lock button. The transport guard runs AFTER any sign-in/car-list refresh. */
    internal fun run(c: Context, key: String, store: Store = SecureStore(c), ready: ((WalkAwaySetting) -> Boolean)? = null, makeApi: ((() -> Unit) -> KiaService)? = null) {
        if (!BuildConfig.BETA_FEATURES || !AccountConnection.legacy(c)) { cycle.cancel(key); return }
        val t = cycle.get(key) ?: return
        fun finish(text: String) { if (cycle.finish(key)) result(c, text) }
        val got = runBlocking { withTimeoutOrNull(5_000) { kiaLine.lock(); true } } == true
        if (!got) return finish("Auto-lock skipped. The app was busy with Kia.")
        var attempted = false
        try {
            fun allowed() = BuildConfig.BETA_FEATURES && AccountConnection.legacy(c) && setting(c) == t.set && (ready?.invoke(t.set) ?: (bluetoothOn(c) && canTell(c) && associated(c, t.set.address))) && identity(store, t.set.slot) == t.set.identity && !Widgets.isRefused(c)
            val guard = {
                if (!cycle.claim(key, SystemClock.elapsedRealtime(), ::allowed)) throw WalkAwayCancelled()
                attempted = true
                c.getSystemService(NotificationManager::class.java).notify(NOTE, notification(c, t, 0))
            }
            val transport = guardedTransport(guard)
            val api = makeApi?.invoke(guard) ?: when (savedRegion(store)) { Region.US -> KiaApi(store, transport); Region.CANADA -> KiaCanadaApi(store, transport) }
            if (!allowed() || !api.hasLogin) return finish("Auto-lock skipped. Check the chosen car, permissions and Kia sign-in.")
            api.use(t.set.slot)
            if (api.needsPin) return finish("Auto-lock skipped. Lock once in the app to save your Kia PIN.")
            val outcome = api.lock() // never calls unlock; never retries this trip
            finish(when (outcome) {
                Outcome.DONE -> "${api.carName}: locked. Kia confirmed the command."
                Outcome.FAILED -> "${api.carName}: Kia reported that the car did not lock. Check it yourself."
                Outcome.NO_ANSWER -> "${api.carName}: lock sent, but no answer. Check the car yourself."
            })
        } catch (_: WalkAwayCancelled) {
            finish(if (attempted) "Lock may have been sent. Check the car yourself." else "Auto-lock cancelled or skipped. Nothing was sent.")
        } catch (e: KiaException) {
            if (e.refused) Widgets.refused(c)
            finish(if (attempted) "Lock was attempted, but could not be confirmed. Check the car yourself." else "Auto-lock skipped. Open the app to check your Kia sign-in or PIN.")
        } catch (_: IOException) {
            finish(if (attempted) "Lock was attempted, but the connection was lost. Check the car yourself." else "Auto-lock did not run. Kia could not be reached.")
        } catch (e: InterruptedException) { throw e }
        catch (_: Exception) { finish(if (attempted) "Lock could not be confirmed. Check the car yourself." else "Auto-lock did not run. Open the app to check.") }
        finally { kiaLine.unlock() }
    }
    internal fun guardedTransport(guard: () -> Unit, delegate: Transport = HttpTransport) = Transport { url, method, headers, body ->
        if (url.endsWith("/rems/door/lock") || url.endsWith("/drlck")) guard()
        delegate.send(url, method, headers, body)
    }
    private class WalkAwayCancelled : RuntimeException()
}

/** Bound only by Android, including when the app process wasn't running. Classic Bluetooth only. */
@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
@androidx.annotation.RequiresApi(31)
class WalkAwayPresence : CompanionDeviceService() {
    override fun onDeviceAppeared(address: String) = WalkAway.appeared(this, address)
    override fun onDeviceDisappeared(address: String) = WalkAway.disappeared(this, address)
    @androidx.annotation.RequiresApi(33)
    override fun onDeviceAppeared(info: AssociationInfo) { info.deviceMacAddress?.toString()?.let { WalkAway.appeared(this, it) } }
    @androidx.annotation.RequiresApi(33)
    override fun onDeviceDisappeared(info: AssociationInfo) { info.deviceMacAddress?.toString()?.let { WalkAway.disappeared(this, it) } }
    @androidx.annotation.RequiresApi(36)
    override fun onDevicePresenceEvent(event: DevicePresenceEvent) {
        val info = getSystemService(CompanionDeviceManager::class.java).myAssociations.firstOrNull { it.id == event.associationId } ?: return
        val address = info.deviceMacAddress?.toString() ?: return
        when (event.event) {
            DevicePresenceEvent.EVENT_BT_CONNECTED -> WalkAway.appeared(this, address)
            DevicePresenceEvent.EVENT_BT_DISCONNECTED -> WalkAway.disappeared(this, address)
        }
    }
}

class WalkAwayCancel : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) { if (intent.action == WalkAway.CANCEL) intent.getStringExtra(WalkAway.TOKEN)?.let { WalkAway.cancel(c, it) } }
}

/** Keeps the car's reconnect/cancel window visible, then sends one existing lock command. */
class WalkAwayService : Service() {
    private val worker = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var key: String? = null
    override fun onBind(intent: Intent?) = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val token = intent?.getStringExtra(WalkAway.TOKEN)
        val t = token?.let { WalkAway.cycle.get(it) }
        if (t == null) { stopSelf(startId); return START_NOT_STICKY }
        if (!WalkAway.bluetoothAllowed(this) || !WalkAway.canTell(this)) {
            if (WalkAway.cycle.finish(token)) WalkAway.result(this, "Auto-lock stopped. Check Bluetooth and notification permissions. Nothing was sent.")
            stopSelf(startId); return START_NOT_STICKY
        }
        val left = ((t.due - SystemClock.elapsedRealtime()).coerceAtLeast(0) + 999) / 1000
        try { startForeground(WalkAway.NOTE, WalkAway.notification(this, t, left.toInt())) }
        catch (_: SecurityException) {
            if (WalkAway.cycle.finish(token)) WalkAway.result(this, "Auto-lock could not run in the background. Nothing was sent.")
            stopSelf(startId); return START_NOT_STICKY
        }
        if (key == token) return START_NOT_STICKY
        key = token
        // This service monitors the associated Bluetooth car during the chosen delay and
        // sends a network command to that external device. It is a connectedDevice service.
        // A separate finite deadline includes the delay plus at most three minutes for Kia.
        val budget = (t.due - SystemClock.elapsedRealtime()).coerceAtLeast(0) + 180_000L
        val deadline = Runnable {
            if (WalkAway.cycle.finish(token)) WalkAway.result(this, if (t.sent) "Lock could not be confirmed. Check the car yourself." else "Auto-lock took too long. Nothing was sent.")
            stopSelf(startId)
        }
        handler.postDelayed(deadline, budget)
        val awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NiroDirect:walkAway").apply { acquire(budget + 1000) }
        worker.execute {
            try {
                while (WalkAway.cycle.get(token) != null && SystemClock.elapsedRealtime() < t.due) {
                    val seconds = ((t.due - SystemClock.elapsedRealtime() + 999) / 1000).toInt()
                    getSystemService(NotificationManager::class.java).notify(WalkAway.NOTE, WalkAway.notification(this, t, seconds))
                    Thread.sleep(1000)
                }
                WalkAway.run(this, token)
            } catch (_: InterruptedException) { // stopped: the token is revoked below
            } finally {
                handler.removeCallbacks(deadline)
                if (WalkAway.cycle.finish(token)) WalkAway.result(this, if (t.sent) "Lock could not be confirmed. Check the car yourself." else "Auto-lock stopped. Nothing was sent.")
                if (awake.isHeld) awake.release()
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }
    override fun onDestroy() {
        key?.let { token -> WalkAway.cycle.get(token)?.let { t ->
            if (WalkAway.cycle.finish(token)) WalkAway.result(this, if (t.sent) "Lock could not be confirmed. Check the car yourself." else "Auto-lock stopped. Nothing was sent.")
        } }
        handler.removeCallbacksAndMessages(null)
        worker.shutdownNow(); super.onDestroy()
    }
}
