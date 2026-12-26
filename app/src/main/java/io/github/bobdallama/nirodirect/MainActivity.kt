package io.github.bobdallama.nirodirect

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue

class MainActivity : ComponentActivity() {
    private val model: CarViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) askFor(intent)
        photoFor = savedInstanceState?.getInt("photoFor") ?: 0
        setContent {
            val s by model.state.collectAsState()
            LaunchedEffect(s.openSpot) {
                val at = s.openSpot ?: return@LaunchedEffect
                model.mapsOpened()
                open(Uri.parse(s.prefs.maps.link(at, Uri.encode(s.carName))))
            }
            NiroApp(s, Actions(
                signIn = model::signIn, setRegion = model::setRegion, enterPin = model::enterPin, cancelPin = model::cancelPin, sendCode = model::sendCode, verify = model::verify, back = model::backToSignIn, demo = model::startDemo,
                refresh = model::refresh, setTemp = model::setTemp, setMinutes = model::setMinutes, signOut = model::signOut,
                setExtras = model::setExtras, startPreset = model::startPreset, setAuto = model::setAuto, startAuto = model::startAuto, dropAuto = model::dropAuto, savePreset = model::savePreset, deletePreset = model::deletePreset, pickLimits = model::pickLimits,
                getUpdate = { open(Uri.parse(it.link)) }, checkForUpdates = { model.checkForUpdates(manual = true) }, setBetas = model::setBetas, setNotify = { on -> ifAllowed(on, model::setNotify) }, pickPack = model::pickPack, setPreheat = { setPreheat(s, it) }, allowAlarms = { open(Uri.fromParts("package", packageName, null), Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM) }, setTried = model::setTried, setAlert = { a, on -> ifAllowed(on) { model.setAlert(a, it) } },
                askShown = model::askShown, choose = model::choose, setColor = model::setColor, setYears = model::setYears, removePhoto = { model.setPhoto(null, s.slot) },
                pickPhoto = { photoFor = s.slot; pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                clearCharges = model::clearCharges, clearLog = model::clearLog, saveLog = { saveLog.launch("Niro battery log.txt") }, openLink = { open(Uri.parse(it)) }, copyReport = ::copyReport, donate = { open(Uri.parse(DONATE)) }, setPrefs = model::setPrefs, rename = model::rename, guideShown = model::guideShown, addWidget = ::addWidget, appSettings = { open(Uri.fromParts("package", packageName, null), Settings.ACTION_APPLICATION_DETAILS_SETTINGS) },
                run = { c -> if (c == Command.UNLOCK) confirmOwner(s) { if (model.state.value.slot == s.slot) model.run(c) } else model.run(c) },
            ))
        }
    }

    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.putInt("photoFor", photoFor) }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); askFor(intent) }

    /** From a widget button. Any app could send this, so it only ever leads to a question or the unlock check. */
    private fun askFor(intent: Intent) {
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return // an old tap, not a new one
        if (!intent.hasExtra(Widgets.SLOT)) return
        val name = intent.getStringExtra(Widgets.COMMAND)
        model.ask(Command.entries.firstOrNull { it.name == name }, intent.getIntExtra(Widgets.SLOT, 0))
    }

    override fun onStart() { super.onStart(); model.checkForUpdates(); model.loadPreheat() }

    /** The car that the photo is being picked for. */
    private var photoFor = 0
    private val pickPhoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { if (it != null) model.setPhoto(it, photoFor) }
    private val saveLog = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { if (it != null) model.saveLog(it) }

    /** What to turn on once Android allows notifications. */
    private var waiting: ((Boolean) -> Unit)? = null
    private val askToNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        waiting?.invoke(allowed)
        waiting = null
        if (!allowed) notificationsAreOff()
    }

    private fun ifAllowed(on: Boolean, set: (Boolean) -> Unit) = when {
        !on || Updates.mayNotify(this) -> set(on)
        Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED -> { waiting = set; askToNotify.launch(Manifest.permission.POST_NOTIFICATIONS) }
        else -> { set(false); notificationsAreOff() }
    }

    /** What to save once Android lets the app read the calendar. */
    private var forCalendar: Preheat? = null
    private val askForCalendar = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        val h = forCalendar
        forCalendar = null
        if (allowed && h != null) model.setPreheat(h) else if (!allowed) Toast.makeText(this, "Niro Direct can't read your calendar. Allow it in Android's settings, under Permissions.", Toast.LENGTH_LONG).show()
    }

    /** It never starts the car without being able to say so, and reads the calendar only if the person turned that on. */
    private fun setPreheat(s: UiState, h: Preheat) = when {
        h.on && !s.preheat.set.on -> ifAllowed(true) { if (it) model.setPreheat(h) }
        // The same settings again mean a tap on a switch that is off only because the permission is gone.
        h.calendar && (!s.preheat.set.calendar || h == s.preheat.set) && !PhoneCalendar.allowed(this) -> { forCalendar = h; askForCalendar.launch(Manifest.permission.READ_CALENDAR) }
        else -> model.setPreheat(h)
    }

    private fun notificationsAreOff() = Toast.makeText(this, "Notifications are off for Niro Direct. Turn them on in Android's settings.", Toast.LENGTH_LONG).show()

    private fun copyReport(text: String) {
        val about = "Niro Direct ${BuildConfig.VERSION_NAME}, Android ${Build.VERSION.RELEASE}\n"
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Niro Direct report", about + text))
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, "Report copied", Toast.LENGTH_SHORT).show() // newer versions say so themselves
    }

    private fun addWidget(wide: Boolean) {
        val manager = getSystemService(AppWidgetManager::class.java)
        val asked = manager.isRequestPinAppWidgetSupported && manager.requestPinAppWidget(ComponentName(this, if (wide) MediumWidget::class.java else SmallWidget::class.java), null, null)
        if (!asked) Toast.makeText(this, "Your home screen can't add it from here. Touch and hold an empty spot on it, and choose Widgets.", Toast.LENGTH_LONG).show()
    }

    private fun open(link: Uri, action: String = Intent.ACTION_VIEW) = try {
        startActivity(Intent(action, link))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(this, if (link.scheme == "geo") "No maps app is installed." else "No browser is installed.", Toast.LENGTH_LONG).show()
    }

    /** Unlocking always needs a fingerprint, face or the phone's PIN. Without a screen lock it is refused. */
    private fun confirmOwner(s: UiState, then: () -> Unit) {
        val how = BIOMETRIC_STRONG or DEVICE_CREDENTIAL
        if (getSystemService(BiometricManager::class.java).canAuthenticate(how) != BiometricManager.BIOMETRIC_SUCCESS) {
            Toast.makeText(this, "Set up a screen lock on this phone to unlock the car.", Toast.LENGTH_LONG).show()
            return
        }
        BiometricPrompt.Builder(this).setTitle(if (s.cars.size > 1) "Unlock ${s.carName}?" else "Unlock the car?").setSubtitle("This leaves the car unlocked.").setAllowedAuthenticators(how).build()
            .authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = then()
            })
    }
}
