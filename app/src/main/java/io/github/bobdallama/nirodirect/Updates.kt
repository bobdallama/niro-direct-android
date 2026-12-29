package io.github.bobdallama.nirodirect

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONArray
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/** "0.4" or "0.4-beta.1". A beta comes before the regular version with the same number. */
data class Version(val numbers: List<Int>, val beta: Int?) : Comparable<Version> {
    override fun compareTo(other: Version): Int {
        for (i in 0 until maxOf(numbers.size, other.numbers.size)) {
            val d = (numbers.getOrElse(i) { 0 }).compareTo(other.numbers.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return (beta ?: Int.MAX_VALUE).compareTo(other.beta ?: Int.MAX_VALUE)
    }

    /** As shown to people: "0.4 beta 1". */
    override fun toString() = numbers.joinToString(".") + (beta?.let { " beta $it" } ?: "")

    companion object {
        private val SHAPE = Regex("(\\d{1,6}(?:\\.\\d{1,6}){1,3})(?:-beta\\.(\\d{1,6}))?")
        fun parse(text: String): Version? = SHAPE.matchEntire(text)?.let { m -> Version(m.groupValues[1].split(".").map(String::toInt), m.groupValues[2].toIntOrNull()) }
    }
}

data class Update(val version: Version, val notes: String, val link: String)

/** Finds new versions among this project's releases on GitHub. Sends nothing about the person, the car or the phone. */
object Updates {
    private const val LIST = "https://api.github.com/repos/bobdallama/niro-direct-android/releases?per_page=50"
    private const val FILES = "https://github.com/bobdallama/niro-direct-android/releases/download/"
    private const val TAG = "v"
    const val BETA = "betaUpdates"
    private const val HAD_BETA = "hadBeta"
    const val NOTIFY = "notifyUpdates"
    const val TOLD = "toldAbout"
    val installed = Version.parse(BuildConfig.VERSION_NAME) ?: Version(listOf(0), null)

    /** Someone who installed a beta gets betas until they turn them off. */
    fun wantsBetas(p: SharedPreferences, current: Version = installed): Boolean {
        if (p.contains(BETA)) return p.getBoolean(BETA, false)
        if (current.beta != null) { p.edit().putBoolean(HAD_BETA, true).apply(); return true }
        // On a regular version, betas go on for those who came from one. The betas before 0.5 only left "historyOf" behind. It is looked at once, because later versions write it too.
        if (!p.contains(HAD_BETA)) p.edit().putBoolean(HAD_BETA, p.contains("historyOf")).apply()
        return p.getBoolean(HAD_BETA, false)
    }

    fun download(): String {
        val c = URL(LIST).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 15_000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "NiroDirect")
            if (c.responseCode != 200) throw IOException("GitHub returned ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    /** The newest version after [current], or null. Skips releases without an app file, and betas unless [betas]. */
    fun newest(json: String, betas: Boolean, current: Version = installed): Update? {
        val all = JSONArray(json)
        return (0 until all.length()).mapNotNull { i ->
            val r = all.optJSONObject(i) ?: return@mapNotNull null
            if (r.optBoolean("draft") || !r.optString("tag_name").startsWith(TAG)) return@mapNotNull null
            val v = Version.parse(r.optString("tag_name").removePrefix(TAG)) ?: return@mapNotNull null
            // A prerelease is never offered to the stable channel, even if its tag lacks "beta".
            if (v <= current || (!betas && (v.beta != null || r.optBoolean("prerelease")))) return@mapNotNull null
            val files = r.optJSONArray("assets") ?: return@mapNotNull null
            val tag = r.optString("tag_name")
            val link = (0 until files.length()).mapNotNull { files.optJSONObject(it) }
                .firstOrNull { asset ->
                    asset.optString("state") == "uploaded" && asset.optLong("size") > 0 &&
                        asset.optString("browser_download_url").let { url ->
                            url.startsWith("$FILES$tag/") && url.endsWith(".apk") &&
                                !url.removePrefix("$FILES$tag/").contains('/')
                        }
                }?.optString("browser_download_url") ?: return@mapNotNull null
            Update(v, notes(r.optString("body")), link)
        }.maxByOrNull { it.version }
    }

    /** The paragraph of the release text that says what is new. */
    private fun notes(body: String) = body.lines().map { it.trim() }.firstOrNull { it.startsWith("New in ") }?.substringAfter(": ")?.take(400).orEmpty()

    // ---------- The daily check ----------

    private const val JOB = 1
    private const val CHANNEL = "updates"

    fun schedule(context: Context, on: Boolean) {
        val jobs = context.getSystemService(JobScheduler::class.java)
        if (!on) { jobs.cancel(JOB); return }
        if (jobs.getPendingJob(JOB) != null) return
        jobs.schedule(JobInfo.Builder(JOB, ComponentName(context, UpdateJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(TimeUnit.DAYS.toMillis(1)).setPersisted(true).build())
    }

    fun mayNotify(context: Context) = (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
        context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    /** Tells the person about [u] once. */
    fun tell(context: Context, u: Update) {
        val p = context.getSharedPreferences("settings", 0)
        if (!p.getBoolean(NOTIFY, false) || !mayNotify(context) || p.getString(TOLD, null) == u.version.toString()) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE)
        manager.notify(JOB, Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_update).setContentTitle("Niro Direct ${u.version} is available")
            .setContentText(u.notes.ifEmpty { "Open the app to get it." }).setStyle(Notification.BigTextStyle().bigText(u.notes.ifEmpty { "Open the app to get it." }))
            .setContentIntent(open).setAutoCancel(true).build())
        p.edit().putString(TOLD, u.version.toString()).apply()
    }
}

/** Looks for a new version about once a day while update notifications are on. It never contacts Kia or the car. */
class UpdateJob : JobService() {
    @Volatile private var worker: Thread? = null

    override fun onStartJob(params: JobParameters): Boolean {
        worker = Thread {
            // With no connection it simply tries again the next day.
            runCatching { Updates.newest(Updates.download(), Updates.wantsBetas(getSharedPreferences("settings", 0)))?.let { Updates.tell(this, it) } }
            jobFinished(params, false)
        }.apply { start() }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean { worker?.interrupt(); return false }
}
