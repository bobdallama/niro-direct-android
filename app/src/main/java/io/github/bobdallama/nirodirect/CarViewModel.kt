package io.github.bobdallama.nirodirect

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.time.Instant

enum class Screen { SIGN_IN, SEND_CODE, ENTER_CODE, HOME, CONNECTION, PLEOS }

data class PleosView(val connected: Boolean = false, val remembered: Boolean = false, val vehicles: List<PleosVehicle> = emptyList(),
    val selected: String? = null, val snapshot: PleosSnapshot? = null, val miles: Boolean = false)

data class UiState(
    val screen: Screen,
    val region: Region = Region.US,
    val carName: String = "My Niro",
    val cars: List<Car> = emptyList(),
    /** The chosen car, one of [cars]. */
    val slot: Int = 0,
    val look: CarLook = CarLook(),
    val kind: CarKind = CarKind(),
    val history: History = History(),
    val car: CarStatus? = null,
    /** When this app last started climate in the car. */
    val climateStarted: Long = 0,
    val busy: Boolean = false,
    val message: String = "",
    val isError: Boolean = false,
    val demo: Boolean = false,
    val code: SignIn.NeedsCode? = null,
    val temp: Int = region.usualTemp,
    val minutes: Int = 10,
    /** A command that is waiting for the Kia PIN. */
    val pinFor: Command? = null,
    val extras: Extras = Extras(),
    val presets: List<Preset> = emptyList(),
    val auto: AutoClimate = AutoClimate.usual(region),
    /** What auto climate wants to start, for the person to confirm. */
    val autoPlan: AutoPlan? = null,
    /** Charge limits that were picked but not sent yet. */
    val pickAc: Int? = null,
    val pickDc: Int? = null,
    /** The car's position, once it should open in a maps app. */
    val openSpot: Spot? = null,
    /** What a widget button asked for. Nothing is sent until the person confirms it. */
    val asked: Asked? = null,
    /** What Kia sent instead of the battery level, to pass on to the developer. */
    val report: String? = null,
    /** What the data on screen was made from, without anything personal. */
    val details: String? = null,
    val update: Update? = null,
    val updateNote: String = "",
    val betas: Boolean = false,
    /** Null until the person has chosen. */
    val notify: Boolean? = null,
    val alerts: Set<Alert> = emptySet(),
    val tried: Map<Check, Tried> = emptyMap(),
    /** The list of things to try is only for betas. */
    val testing: Boolean = Updates.installed.beta != null,
    val prefs: Prefs = Prefs(if (region == Region.CANADA) Degrees.C else Degrees.F),
    /** In °C, or null when it is off or not known. */
    val outside: Double? = null,
    val walkAway: WalkAwayView = WalkAwayView(),
    val preheat: PreheatView = PreheatView(),
    /** Right after someone signed in for the first time. */
    val showGuide: Boolean = false,
    val connection: AccountConnection = AccountConnection.LEGACY,
    val connectionCanCancel: Boolean = false,
    val legacyAvailable: Boolean = false,
    val pleos: PleosView = PleosView(),
) {
    /** Goes in front of questions and results once there is more than one car. */
    val who get() = if (cars.size > 1) "$carName: " else ""
}

/** What the Preheat page shows. [next] has the skipped ones too. */
data class PreheatView(val set: Preheat = Preheat(), val next: List<Due> = emptyList(), val calendars: List<CalendarInfo> = emptyList(), val last: String = "",
    val calendarAllowed: Boolean = true, /** Whether it can say what it did. */ val canTell: Boolean = true, val exact: Boolean = true, val pinMissing: Boolean = false, val drive: DriveView = DriveView())

/** From a widget: show the car in [slot], and ask about [command] if there is one. */
data class Asked(val command: Command?, val slot: Int)

enum class Command(val doing: String, val done: String) {
    LOCK("Locking", "Locked"), UNLOCK("Unlocking", "Unlocked"),
    CLIMATE_ON("Starting climate", "Climate started"), CLIMATE_OFF("Stopping climate", "Climate stopped"),
    CHARGE_ON("Starting charge", "Charging started"), CHARGE_OFF("Stopping charge", "Charging stopped"),
    LIMITS("Saving charge limits", "Charge limits saved"), FIND("Finding the car", "Found"),
    WAKE("Asking the car for fresh data", "Updated"),
}

class CarViewModel @JvmOverloads constructor(
    app: Application,
    private val store: Store = SecureStore(app),
    private val makeService: (Region) -> KiaService = { kiaService(store, it) },
    private val releases: () -> String = Updates::download,
    private val weather: (String) -> String = Weather::download,
    private val makePleos: () -> PleosApi = { PleosApi() },
    private val pleosKeyStore: Store = SecureStore(app, "pleos"),
) : AndroidViewModel(app) {
    private var region = savedRegion(store)
    private var api = makeService(region)
    private val settings = app.getSharedPreferences("settings", 0)
    private val slot get() = _state.value.slot
    private val pleosKeys = PleosKeys(pleosKeyStore)
    private var pleosApi = makePleos()
    private var pickerBack: Screen? = null
    private val connection get() = AccountConnection.of(settings)
    // The first car keeps the names from before there was a choice.
    private fun presetKey(r: Region, slot: Int) = "presets" + r.name + forSlot(slot)
    /** Fills in the climate settings of the car in [slot]. */
    private fun UiState.withSettings(r: Region, slot: Int) = copy(region = r, slot = slot, prefs = Prefs.from(settings, r), climateStarted = settings.getLong(ClimateKeys.started(slot), 0), outside = null, look = CarLook.of(settings, slot), kind = CarKind.of(settings, slot), temp = settings.getInt(ClimateKeys.temp(r, slot), r.usualTemp), minutes = ClimateKeys.readMinutes(settings, slot),
        auto = ClimateKeys.readAuto(settings, r, slot), autoPlan = null, presets = presetsFrom(settings.getString(presetKey(r, slot), null), r), extras = ClimateKeys.readExtras(settings, slot))
    private fun fresh(screen: Screen, r: Region, slot: Int = 0) = UiState(screen).withSettings(r, slot).copy(connection = connection, legacyAvailable = api.hasLogin,
        pleos = PleosView(remembered = pleosKeys.read() != null, miles = settings.getBoolean("pleosMiles", false)), preheat = PreheatView(Preheat.load(settings)),
        tried = Testing.load(settings), alerts = Alert.entries.filter { Alerts.isOn(settings, it) }.toSet(), betas = Updates.wantsBetas(settings), notify = if (settings.contains(Updates.NOTIFY)) settings.getBoolean(Updates.NOTIFY, false) else null)
    private val _state = MutableStateFlow(fresh(when { connection == AccountConnection.PLEOS -> Screen.PLEOS; api.hasLogin -> Screen.HOME; BuildConfig.BETA_FEATURES && !settings.getBoolean(AccountConnection.PICKED, false) -> Screen.CONNECTION; else -> Screen.SIGN_IN }, region, api.slot).copy(cars = api.cars, carName = api.carName))
    val state = _state.asStateFlow()

    init {
        if (connection == AccountConnection.LEGACY && api.hasLogin) { showHistory(api.slot); refresh() }
        if (connection == AccountConnection.PLEOS) { Widgets.schedule(app); Widgets.draw(app); WalkAway.pause(app); viewModelScope.launch { io { Preheater.pause(app) } } }
        if (_state.value.notify == true) Updates.schedule(app, true)
        loadPreheat()
    }

    /** What is already on the phone, so it shows without a connection too. */
    private fun showHistory(slot: Int) = viewModelScope.launch {
        if (connection != AccountConnection.LEGACY) return@launch
        val revision = settings.getLong(AccountConnection.REVISION, 0)
        if (!settings.contains("historyOf")) store.get(Keys.USER)?.let { settings.edit().putString("historyOf", owner(it)).apply() } // signed in before there was a history
        val h = io { HistoryFile.read(getApplication(), slot) }
        _state.update { if (connection == AccountConnection.LEGACY && revision == settings.getLong(AccountConnection.REVISION, 0) && it.slot == slot && it.history.log.isEmpty() && !it.demo) it.copy(history = h) else it }
    }

    private fun work(label: String, block: suspend () -> Unit) {
        if (connection != AccountConnection.LEGACY) { show("UK/Europe is read-only. Use its manual Refresh status button.", error = true); return }
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, message = "$label…", isError = false) }
        viewModelScope.launch {
            try {
                kiaLine.withLock { try { block() } catch (e: KiaException) { if (e.refused) Widgets.refused(getApplication()); throw e } } // before anything else can send it again
            } catch (_: ConnectionInactive) {
                show("The existing Kia connection is paused.", error = true)
            } catch (e: KiaException) {
                show(e.message ?: "Something went wrong", error = true)
                if (e is CarGoneException) _state.update { it.copy(cars = api.cars, car = null) }
                if (e.signIn) _state.update { it.copy(screen = Screen.SIGN_IN, asked = null) }
            } catch (e: IOException) {
                show("Could not reach Kia. Check your connection.", error = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                show("Something went wrong: ${e.javaClass.simpleName}", error = true)
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    private fun show(text: String, error: Boolean = false) = _state.update { it.copy(message = text, isError = error) }
    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    fun openConnections() {
        if (_state.value.busy) return
        pickerBack = _state.value.screen
        _state.update { it.copy(screen = Screen.CONNECTION, connectionCanCancel = true, asked = null, pinFor = null, message = "") }
    }
    fun cancelConnections() {
        val back = pickerBack ?: return
        pickerBack = null
        _state.update { it.copy(screen = back, connectionCanCancel = false, message = "") }
    }
    fun chooseConnection(mode: AccountConnection) {
        if (_state.value.busy || mode == AccountConnection.PLEOS && !BuildConfig.BETA_FEATURES) return
        _state.update { it.copy(busy = true, message = "Switching connection…", asked = null, pinFor = null, openSpot = null) }
        viewModelScope.launch {
            try {
                kiaLine.withLock {
                    if (!AccountConnection.save(settings, mode)) throw java.io.IOException()
                    homeGeneration++ // a late phone fix cannot cross a connection change
                    pickerBack = null; preset = null; autoWaits = false; lookedAt = null
                    pleosApi.clear(); pleosApi = makePleos()
                    region = savedRegion(store); api = makeService(region)
                    _state.update { fresh(if (mode == AccountConnection.PLEOS) Screen.PLEOS else if (api.hasLogin) Screen.HOME else Screen.SIGN_IN, region, api.slot).copy(busy = true, update = it.update) }
                    WalkAway.pause(getApplication())
                    Widgets.schedule(getApplication()); Widgets.draw(getApplication())
                    io { if (mode == AccountConnection.PLEOS) Preheater.pause(getApplication()) else Preheater.plan(getApplication()) }
                    if (mode == AccountConnection.LEGACY && api.hasLogin) { showHistory(api.slot); load() }
                }
            } catch (e: KiaException) {
                if (e.refused) Widgets.refused(getApplication())
                if (e.signIn) _state.update { it.copy(screen = Screen.SIGN_IN) }
                show(e.message ?: "Connection changed. Refresh the saved account again.", error = true)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { show("Could not finish switching connections. Try again.", error = true) }
            finally { _state.update { it.copy(busy = false) }; if (connection == AccountConnection.LEGACY) loadPreheat() }
        }
    }

    private fun pleosState(snapshot: PleosSnapshot? = _state.value.pleos.snapshot) = PleosView(pleosApi.connected, pleosKeys.read() != null, pleosApi.vehicles, pleosApi.selected,
        snapshot.takeIf { pleosApi.connected && pleosApi.selected != null }, settings.getBoolean("pleosMiles", false))
    private fun pleosWork(label: String, task: () -> PleosSnapshot?) {
        if (!BuildConfig.BETA_FEATURES || connection != AccountConnection.PLEOS || _state.value.busy) return
        _state.update { it.copy(busy = true, message = "$label…", isError = false) }
        viewModelScope.launch {
            try {
                kiaLine.withLock {
                    if (connection != AccountConnection.PLEOS) return@withLock
                    val snapshot = io(task)
                    _state.update { it.copy(pleos = pleosState(snapshot), message = "", isError = false) }
                }
            } catch (e: PleosException) {
                _state.update { it.copy(pleos = pleosState(if (e.kind == PleosFailure.AUTH) null else it.pleos.snapshot), message = e.message.orEmpty(), isError = true) }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _state.update { it.copy(pleos = pleosState(null), message = "The read-only connection could not be completed. No vehicle command was sent.", isError = true) } }
            finally { _state.update { it.copy(busy = false) } }
        }
    }
    fun connectPleos(id: String, secret: String, remember: Boolean) = pleosWork("Connecting to Pleos") {
        pleosApi.clear()
        pleosKeys.prepare(id.trim(), secret.trim(), remember)
        pleosApi.connect(id, secret)
        null
    }
    fun connectSavedPleos() = pleosWork("Connecting to Pleos") {
        val saved = pleosKeys.read() ?: throw PleosException(PleosFailure.AUTH, "No saved Pleos key. Enter your key on this phone.")
        pleosApi.connect(saved.first, saved.second)
        null
    }
    fun choosePleosVehicle(vin: String) {
        if (_state.value.busy || connection != AccountConnection.PLEOS || !BuildConfig.BETA_FEATURES) return
        try { pleosApi.select(vin); _state.update { it.copy(pleos = pleosState(null), message = "", isError = false) } }
        catch (_: PleosException) { show("Select a vehicle from this account.", error = true) }
    }
    fun refreshPleos() = pleosWork("Reading Pleos status") { pleosApi.refresh() }
    fun forgetPleos() {
        if (_state.value.busy || connection != AccountConnection.PLEOS) return
        pleosApi.clear(); pleosKeys.forget()
        _state.update { it.copy(pleos = pleosState(null), message = "Pleos key and readings removed from this phone.", isError = false) }
    }
    fun pleosMiles(miles: Boolean) {
        settings.edit().putBoolean("pleosMiles", miles).apply()
        _state.update { it.copy(pleos = it.pleos.copy(miles = miles)) }
    }

    fun setRegion(r: Region) {
        if (_state.value.busy || _state.value.screen != Screen.SIGN_IN) return
        _state.update { it.withSettings(r, 0).copy(message = "", isError = false) }
    }

    fun signIn(user: String, password: String) = work("Signing in") {
        region = _state.value.region
        api = makeService(region)
        io { store.set(Keys.REGION, region.name) }
        forgetOthers(user.trim())
        when (val r = io { api.signIn(user.trim(), password) }) {
            is SignIn.Done -> { load(); loadPreheat(); welcome() }
            is SignIn.NeedsCode -> _state.update { it.copy(screen = Screen.SEND_CODE, code = r, message = "") }
        }
    }

    fun sendCode(byText: Boolean) = work("Sending the code") {
        val need = _state.value.code ?: return@work
        val sent = io { api.sendCode(need, byText) }
        _state.update { it.copy(screen = Screen.ENTER_CODE, code = sent, message = "") }
    }

    fun verify(code: String) = work("Checking the code") {
        val need = _state.value.code ?: return@work
        io { api.verifyCode(need, code.trim()) }
        load()
        loadPreheat()
        welcome()
    }

    fun backToSignIn() = _state.update { it.copy(screen = Screen.SIGN_IN, message = "", code = null) }

    fun refresh() {
        if (_state.value.demo) { show("Made-up car: nothing to refresh"); return }
        work("Getting Kia's latest data") { load() }
    }

    private suspend fun load() {
        if (connection != AccountConnection.LEGACY) throw ConnectionInactive()
        val car = io { api.read(settings) }
        val history = io { HistoryFile.record(getApplication(), api.slot, car) }
        Widgets.save(getApplication(), api.carName, car, api.slot, api.cars.size > 1)
        _state.update { (if (it.slot == api.slot && it.region == region) it else it.withSettings(region, api.slot)).copy(cars = api.cars, look = CarLook.of(settings, api.slot), kind = CarKind.of(settings, api.slot), history = history, screen = Screen.HOME, report = api.report, details = api.details, car = car, carName = api.carName, climateStarted = settings.getLong(ClimateKeys.started(api.slot), 0), message = "", isError = false, code = null) }
        lookOutside()
    }

    /** The history belongs to the cars of one login. Another login must not see it or add to it. */
    private fun owner(user: String) = MessageDigest.getInstance("SHA-256").digest("${region.name} ${user.lowercase()}".toByteArray()).take(8).joinToString("") { "%02x".format(it) }
    private suspend fun forgetOthers(user: String) {
        val owner = owner(user)
        val before = settings.getString("historyOf", null)
        settings.edit().putString("historyOf", owner).apply()
        if (before != null && before != owner) { clearHome(); io { HistoryFile.clearAll(getApplication()); Preheater.signedOut(getApplication()); WalkAway.disable(getApplication()) } } // or it would start the next person's car
    }

    private fun welcome() {
        if (settings.getBoolean("guided", false)) return
        settings.edit().putBoolean("guided", true).apply()
        _state.update { it.copy(showGuide = true) }
    }
    fun guideShown() = _state.update { it.copy(showGuide = false) }

    private var lookedAt: Pair<Spot, Long>? = null

    /** The weather at the car. The last answer stays for 15 minutes, and trouble only means there is nothing to show. */
    private fun lookOutside() {
        val s = _state.value
        val spot = s.car?.spot
        if (!s.prefs.weather || s.demo || spot == null) return
        val now = System.currentTimeMillis()
        if (s.outside != null && lookedAt?.let { it.first == spot && now - it.second < 900_000 } == true) return
        viewModelScope.launch {
            val t = runCatching { io { Weather.read(weather(Weather.address(spot))) } }.getOrNull()
            lookedAt = spot to now
            _state.update { if (it.slot == s.slot && it.prefs.weather && it.car?.spot == spot) it.copy(outside = t) else it }
        }
    }

    private var homeGeneration = 0
    private fun clearHome() { homeGeneration++; settings.edit().remove("homeLocation").apply(); _state.update { it.copy(prefs = it.prefs.copy(home = null)) } }
    internal fun homeRequestToken(): String? = _state.value.takeIf { it.screen == Screen.HOME && !it.demo }?.let { "$homeGeneration:${it.slot}" }
    fun saveCarHome() {
        val s = _state.value
        if (s.demo) return
        val spot = s.car?.recentSpot()
        if (spot == null) { show("Kia has no car GPS position from the last 10 minutes. Refresh or save Home using your phone while at home.", error = true); return }
        setPrefs(s.prefs.copy(home = HomeLocation(spot, s.prefs.home?.radius ?: 100)))
        show("✓ Home saved from the car’s GPS")
    }
    internal fun savePhoneHome(token: String, spot: Spot) {
        if (token != homeRequestToken() || !spot.validHomePoint()) return
        val s = _state.value
        setPrefs(s.prefs.copy(home = HomeLocation(spot, s.prefs.home?.radius ?: 100)))
        show("✓ Home saved from your phone’s GPS")
    }

    fun setPrefs(p: Prefs) {
        if (p.home != _state.value.prefs.home) homeGeneration++ // later Home edits cancel an outstanding phone fix
        p.save(settings)
        _state.update { it.copy(prefs = p, outside = it.outside.takeIf { _ -> p.weather }) }
        Widgets.draw(getApplication())
        lookOutside()
    }

    fun rename(name: String) {
        val s = _state.value
        if (s.busy || s.demo) return
        api.rename(name)
        _state.update { it.copy(carName = api.carName, cars = api.cars) }
        Widgets.rename(getApplication(), api.slot, api.carName)
    }

    /** Shows another car. Anything half done for the one before is dropped. */
    fun choose(to: Int) {
        val s = _state.value
        if (s.busy || s.demo || s.screen != Screen.HOME || to == s.slot || s.cars.none { it.slot == to }) return
        preset = null
        autoWaits = false
        _state.update { it.withSettings(it.region, to).copy(carName = it.cars.first { c -> c.slot == to }.name, car = null, history = History(), outside = null, pickAc = null, pickDc = null, pinFor = null, openSpot = null, report = null, details = null, asked = it.asked?.takeIf { a -> a.slot == to }) }
        showHistory(to)
        work("Getting Kia's latest data") {
            io { store.set(Keys.CHOSEN, to.toString()); api.use(to) }
            load()
        }
    }

    /** Set while a preset, rather than the settings on screen, is to be started. */
    private var preset: Preset? = null

    fun setAuto(x: AutoClimate) { settings.edit().putString(ClimateKeys.auto(_state.value.region, slot), x.json()).apply(); _state.update { it.copy(auto = x) } }
    fun dropAuto() = _state.update { it.copy(autoPlan = null) }

    /** Set while auto climate waits for the Kia PIN. */
    private var autoWaits = false

    /** Looks at the weather at the car and offers what fits. It sends nothing to the car. */
    fun startAuto() {
        val s = _state.value
        if (s.busy || !s.auto.on) return
        if (s.demo) { _state.update { it.copy(autoPlan = it.auto.plan(5.0, it.minutes)) }; return }
        work("${s.who}Checking the weather") {
            // The US service already sent the position with the status. In Canada it takes the PIN.
            if (s.car?.spot == null && io { api.needsPin }) {
                autoWaits = true
                _state.update { it.copy(pinFor = Command.CLIMATE_ON, message = "") }
                return@work
            }
            val spot = s.car?.spot ?: io { api.spot() }
            if (spot == null) { show("Kia has no position for the car, so the weather there isn't known. Start climate yourself instead.", error = true); return@work }
            val t = runCatching { io { Weather.read(weather(Weather.address(spot))) } }.getOrNull()
            if (t == null) { show("Could not get the weather. Try again, or start climate yourself.", error = true); return@work }
            _state.update { it.copy(autoPlan = it.auto.plan(t, it.minutes), message = "") }
        }
    }

    fun startPreset(p: Preset) { if (!_state.value.busy) { preset = p; run(Command.CLIMATE_ON, p) } }

    fun run(c: Command) = run(c, null)

    private fun run(c: Command, p: Preset?) {
        if (connection != AccountConnection.LEGACY) { show("UK/Europe is read-only. Vehicle commands are unavailable.", error = true); return }
        val s = _state.value
        if (s.demo) return demo(c)
        if (s.busy) return
        preset = p
        val ac = s.pickAc ?: s.car?.limitAc
        val dc = s.pickDc ?: s.car?.limitDc
        if (c == Command.LIMITS && (ac == null || dc == null)) { show("Pick both limits first.", error = true); return }
        // The US service already sent the position with the status, so there is nothing to ask for.
        if (c == Command.FIND && s.region == Region.US) { s.car?.spot.let { if (it != null) openMaps(it) else noSpot() }; return }
        val who = s.who
        work(who + c.doing) {
            if (c != Command.WAKE && io { api.needsPin }) {
                _state.update { it.copy(pinFor = c, message = "") }
                return@work
            }
            if (c == Command.FIND) {
                val spot = io { api.spot() }
                if (spot != null) { show(""); openMaps(spot) } else noSpot()
                return@work
            }
            val tick = { sec: Int -> show("$who${c.doing}… waiting for the car ($sec s)") }
            val r = io {
                when (c) {
                    Command.LOCK -> api.lock(tick)
                    Command.UNLOCK -> api.unlock(tick)
                    Command.CLIMATE_ON -> if (p != null) api.startClimate(p.temp, p.minutes, p.extras, tick) else api.startClimate(s.temp, s.minutes, s.extras, tick)
                    Command.CLIMATE_OFF -> api.stopClimate(tick)
                    Command.CHARGE_ON -> api.startCharge(tick)
                    Command.CHARGE_OFF -> api.stopCharge(tick)
                    Command.LIMITS -> api.setLimits(ac!!, dc!!, tick)
                    Command.WAKE, Command.FIND -> api.wake(tick)
                }
            }
            if (c == Command.CLIMATE_ON && r == Outcome.DONE) System.currentTimeMillis().let { t -> ClimateKeys.on(settings, api.slot, t, p?.minutes ?: s.minutes); _state.update { it.copy(climateStarted = t) } }
            if (c == Command.CLIMATE_OFF && r == Outcome.DONE) ClimateKeys.off(settings, api.slot)
            if (c == Command.CLIMATE_OFF && r != Outcome.DONE) { lookAgain(who, r); return@work }
            if (r != Outcome.FAILED) {
                show("Updating…")
                delay(4000)
                // The command already went out, so a failed refresh must not look like a failed command.
                runCatching { io { api.read(settings) } }.onSuccess { car ->
                    // Kia's saved status can lag behind a command that the car has confirmed.
                    val now = if (r == Outcome.DONE && c != Command.WAKE) car.after(c, ac, dc) else car
                    val history = io { HistoryFile.record(getApplication(), api.slot, car) }
                    _state.update { it.copy(car = now, report = api.report, details = api.details, history = history) }
                    Widgets.save(getApplication(), api.carName, now, api.slot, api.cars.size > 1)
                }
            }
            if (c == Command.LIMITS && r == Outcome.DONE) _state.update { it.copy(pickAc = null, pickDc = null) }
            when (r) {
                Outcome.DONE -> show("✓ $who${c.done}")
                Outcome.NO_ANSWER -> show("${who}Sent, but the car has not answered yet. Tap Refresh on the main screen in a minute.${_state.value.car.warning12v()}")
                Outcome.FAILED -> show("${who}Kia reported that the car did not do it.${_state.value.car.warning12v()}", error = true)
            }
        }
    }

    /** The car turned down the stop, or didn't answer. Often climate was off already and Kia had only not heard, so ask the car itself. */
    private suspend fun lookAgain(who: String, r: Outcome) {
        val asked = runCatching { io { api.wake { sec -> show("${who}Checking with the car… ($sec s)") } } }.also { show("${who}Checking with the car…") }
        delay(4000)
        val sure = asked.getOrNull() == Outcome.DONE
        // Kia's saved status can be from before climate was started, so without the car's own answer it can't turn "on" into "off".
        val car = runCatching { io { api.read(settings) } }.getOrNull()?.let { it.copy(climateOn = it.climateOn || !sure && _state.value.car?.climateOn == true) }
        if (car != null) {
            val history = io { HistoryFile.record(getApplication(), api.slot, car) }
            _state.update { it.copy(car = car, report = api.report, details = api.details, history = history) }
            Widgets.save(getApplication(), api.carName, car, api.slot, api.cars.size > 1)
        }
        when {
            sure && car?.climateOn == false -> { ClimateKeys.off(settings, api.slot); show("✓ ${who}Climate is off") }
            sure && car != null -> show("${who}The car says climate is still on. Try again, or stop it in the car.", error = true)
            r == Outcome.FAILED -> show("${who}Kia reported that the car did not do it, and the car could not be asked. Climate may be off already.${car.warning12v()}", error = true)
            else -> show("${who}Sent, but the car has not answered yet. Tap Refresh on the main screen in a minute.${car.warning12v()}")
        }
    }

    /** Saves the PIN and carries on with the command that needed it. */
    fun enterPin(pin: String) {
        val c = _state.value.pinFor ?: return
        api.savePin(pin)
        loadPreheat()
        _state.update { it.copy(pinFor = null) }
        if (autoWaits) { autoWaits = false; startAuto() } else run(c, preset)
    }

    private fun openMaps(s: Spot) = _state.update { it.copy(openSpot = s) }
    private fun noSpot() = show("Kia has no position for the car right now. Try Refresh from the car, under More.", error = true)
    fun mapsOpened() = _state.update { it.copy(openSpot = null) }

    /** A widget button was tapped. The screen asks as soon as the app is done with what it is doing. */
    fun ask(c: Command?, slot: Int?) {
        if (connection != AccountConnection.LEGACY) { show("Widgets are paused for UK/Europe. Status refresh is manual in the app."); return }
        _state.update { if (it.screen != Screen.HOME || it.demo) it else it.copy(asked = Asked(c.takeIf { c in Widgets.COMMANDS }, slot ?: it.slot)) }
    }
    fun askShown() = _state.update { it.copy(asked = null) }

    fun cancelPin() { autoWaits = false; _state.update { it.copy(pinFor = null) } }

    fun setTemp(v: Int) {
        val r = _state.value.region
        if (v in r.temps) { settings.edit().putInt(ClimateKeys.temp(r, slot), v).apply(); _state.update { it.copy(temp = v) } }
    }
    fun setMinutes(v: Int) { if (v in RUN_RANGE) { settings.edit().putInt(ClimateKeys.minutes(slot), v).apply(); _state.update { it.copy(minutes = v) }; if (Preheat.load(settings).on) loadPreheat() } }

    fun setColor(c: CarColor?) = looks { CarLook.color(settings, slot, c) }
    fun setYears(y: CarYears) = looks { CarLook.years(settings, slot, y) }
    private fun looks(change: () -> Unit) {
        change()
        _state.update { it.copy(look = CarLook.of(settings, it.slot)) }
        Widgets.draw(getApplication())
    }

    /** Null takes the photo away. [at] is the car it was picked for. */
    fun setPhoto(from: Uri?, at: Int) {
        viewModelScope.launch {
            val done = runCatching { io { if (from != null) CarPhoto.save(getApplication(), at, from) else CarPhoto.delete(getApplication(), at) } }
            if (done.isFailure) { show("That photo could not be opened. Try another one.", error = true); return@launch }
            looks { CarLook.photo(settings, at, if (from != null) System.currentTimeMillis() else 0) }
        }
    }

    /** Null means that the person doesn't know. */
    fun pickPack(kwh: Double?) {
        val s = _state.value
        if (s.demo) return
        CarKind.pick(settings, s.slot, s.kind.model, kwh)
        val kind = CarKind.of(settings, s.slot)
        _state.update { it.copy(kind = kind, car = it.car?.copy(pack = kind.pack.kwh)) }
        if (kind.pack.kwh != s.history.pack) change { it.copy(pack = s.history.pack).resized(kind.pack.kwh) }
    }

    fun setChargeCost(expectedSlot: Int, id: Long, price: FastPrice?, paid: Double?) {
        if (_state.value.slot == expectedSlot) change { it.withChargeCost(id, price, paid) }
    }

    fun setSessionCharger(expectedSlot: Int, id: Long, charger: SessionCharger) {
        if (_state.value.slot == expectedSlot) change { it.withCharger(id, charger) }
    }

    fun clearCharges() = change { it.copy(charges = emptyList()) }
    fun clearLog() = change { it.withoutReadings() }
    private fun change(edit: (History) -> History) {
        if (connection != AccountConnection.LEGACY) return
        val s = _state.value
        if (s.demo) { _state.update { it.copy(history = edit(it.history)) }; return }
        viewModelScope.launch {
            val result = runCatching { io { HistoryFile.edit(getApplication(), s.slot, edit) } }
            result.onSuccess { h -> _state.update { if (it.slot == s.slot && !it.demo) it.copy(history = h) else it } }
                .onFailure { show("The charging history could not be saved. Try again.", error = true) }
        }
    }
    fun saveLog(to: Uri) {
        viewModelScope.launch {
            val text = _state.value.history.export(Instant.now())
            val done = runCatching { io { getApplication<Application>().contentResolver.openOutputStream(to, "wt")!!.use { it.write(text.toByteArray()) } } }
            if (done.isSuccess) show("✓ Battery log saved") else show("The battery log was not saved.", error = true)
        }
    }

    fun setExtras(e: Extras) { settings.edit().putString(ClimateKeys.extras(slot), e.json().toString()).apply(); _state.update { it.copy(extras = e) } }
    fun pickLimits(ac: Int?, dc: Int?) = _state.update { it.copy(pickAc = ac.takeIf { v -> v != it.car?.limitAc }, pickDc = dc.takeIf { v -> v != it.car?.limitDc }) }

    /** Saves the settings on screen. The same name replaces the older preset. */
    fun savePreset(name: String) {
        val s = _state.value
        val n = name.trim().take(24)
        if (n.isEmpty()) return
        val p = Preset(n, s.temp, s.minutes, s.extras)
        val i = s.presets.indexOfFirst { it.name.equals(n, ignoreCase = true) }
        if (i < 0 && s.presets.size >= MAX_PRESETS) return
        keep(if (i < 0) s.presets + p else s.presets.toMutableList().also { it[i] = p })
    }
    fun deletePreset(p: Preset) = keep(_state.value.presets - p)
    private fun keep(list: List<Preset>) {
        settings.edit().putString(presetKey(_state.value.region, slot), list.toText()).apply()
        _state.update { it.copy(presets = list) }
    }

    // ---------- Updates of this app ----------

    private var checkedAt = 0L

    /** Runs when the app opens, at most once an hour. The button ([manual]) always checks, and says what it found. */
    fun checkForUpdates(manual: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!manual && now - checkedAt < 3_600_000) return
        checkedAt = now
        if (manual) _state.update { it.copy(updateNote = "Checking…") }
        viewModelScope.launch {
            val found = runCatching { io { Updates.newest(releases(), Updates.wantsBetas(settings)) } }
            if (found.isFailure) {
                checkedAt = 0
                if (manual) _state.update { it.copy(updateNote = "Could not reach GitHub. Try again later.") }
                return@launch
            }
            val u = found.getOrNull()
            if (u != null) settings.edit().putString(Updates.TOLD, u.version.toString()).apply() // seen here, so no notification as well
            _state.update { it.copy(update = u, updateNote = if (u == null && manual) "You're up to date." else "") }
        }
    }

    fun setBetas(on: Boolean) {
        settings.edit().putBoolean(Updates.BETA, on).apply()
        _state.update { it.copy(betas = on) }
        checkForUpdates(manual = true)
    }

    fun setTried(c: Check, works: Boolean?) { Testing.save(settings, c, works); _state.update { it.copy(tried = Testing.load(settings)) } }

    fun setAlert(a: Alert, on: Boolean) {
        Alerts.set(getApplication(), a, on)
        _state.update { it.copy(alerts = if (on) it.alerts + a else it.alerts - a) }
    }

    // ---------- Preheat ----------

    /** Makes the plan again and shows it. The person may have changed the calendar or a permission since. */
    fun loadPreheat() {
        if (connection != AccountConnection.LEGACY) return
        if (_state.value.demo) return
        val revision = settings.getLong(AccountConnection.REVISION, 0)
        viewModelScope.launch {
            val v = io {
                val app = getApplication<Application>()
                Preheater.plan(app)
                val h = Preheat.load(settings)
                PreheatView(h, if (h.on) Preheater.upcoming(app) else emptyList(), if (h.calendar) PhoneCalendar.calendars(app) else emptyList(), Preheater.last(settings),
                    !h.calendar || PhoneCalendar.allowed(app), Preheater.canTell(app), Preheater.exact(app), api.hasLogin && api.needsPin, DriveTimes.view(app).copy(busy = _state.value.preheat.drive.busy, message = _state.value.preheat.drive.message))
            }
            _state.update { if (it.demo || connection != AccountConnection.LEGACY || settings.getLong(AccountConnection.REVISION, 0) != revision) it else it.copy(preheat = v.copy(set = it.preheat.set.takeIf { x -> x.json() == Preheat.load(settings).json() } ?: v.set)) }
        }
    }

    fun setPreheat(h: Preheat) {
        if (_state.value.demo) return
        h.save(settings)
        _state.update { it.copy(preheat = it.preheat.copy(set = h)) }
        loadPreheat()
    }

    @Volatile private var driveGeneration = 0L
    fun saveDriveTimes(key: String, origin: String) {
        if (_state.value.demo || connection != AccountConnection.LEGACY || !BuildConfig.BETA_FEATURES) return
        val generation = ++driveGeneration
        val revision = settings.getLong(AccountConnection.REVISION, 0)
        viewModelScope.launch {
            val saved = io { runCatching { DriveTimes.save(getApplication(), key, origin) { generation == driveGeneration && connection == AccountConnection.LEGACY && settings.getLong(AccountConnection.REVISION, 0) == revision } }.isSuccess }
            if (generation != driveGeneration) return@launch
            if (saved) { loadPreheat(); refreshDriveTimes() }
            else _state.update { it.copy(preheat = it.preheat.copy(drive = it.preheat.drive.copy(message = "Enter a valid key and a full start address."))) }
        }
    }
    fun confirmDriveTime(eventKey: String, token: String) {
        if (_state.value.demo || connection != AccountConnection.LEGACY) return
        viewModelScope.launch {
            val ok = io { DriveTimes.confirm(getApplication(), eventKey, token) }
            _state.update { it.copy(preheat = it.preheat.copy(drive = it.preheat.drive.copy(message = if (ok) "Matched addresses confirmed. Using the estimated drive time." else "The event or route changed. Update drive times and check it again."))) }
            loadPreheat()
        }
    }
    fun removeDriveTimes() {
        if (_state.value.demo) return
        ++driveGeneration
        DriveTimes.clear(getApplication())
        _state.update { it.copy(preheat = it.preheat.copy(drive = DriveView(message = "Drive-time lookup removed. Using the fixed offset."))) }
        loadPreheat()
    }
    fun refreshDriveTimes() {
        if (_state.value.demo || connection != AccountConnection.LEGACY || !BuildConfig.BETA_FEATURES || _state.value.preheat.drive.busy) return
        val generation = ++driveGeneration
        val revision = settings.getLong(AccountConnection.REVISION, 0)
        _state.update { it.copy(preheat = it.preheat.copy(drive = it.preheat.drive.copy(busy = true, message = "Calculating drive times…"))) }
        viewModelScope.launch {
            val msg = io { runCatching { DriveTimes.refresh(getApplication()) }.getOrDefault("Couldn't update drive times. Using the fixed offset.") }
            if (generation != driveGeneration || connection != AccountConnection.LEGACY || settings.getLong(AccountConnection.REVISION, 0) != revision) return@launch
            _state.update { it.copy(preheat = it.preheat.copy(drive = it.preheat.drive.copy(busy = false, message = msg))) }
            loadPreheat()
        }
    }

    fun loadWalkAway() { if (!_state.value.demo) _state.update { it.copy(walkAway = WalkAway.view(getApplication())) } }
    fun setLockDelay(delay: LockDelay) { if (!_state.value.demo) { WalkAway.setDelay(getApplication(), delay); loadWalkAway() } }
    fun setCustomLockDelay(seconds: Int) { if (!_state.value.demo) { WalkAway.setCustomDelay(getApplication(), seconds); loadWalkAway() } }
    fun disableWalkAway() { WalkAway.disable(getApplication()); loadWalkAway() }

    fun setNotify(on: Boolean) {
        settings.edit().putBoolean(Updates.NOTIFY, on).apply()
        Updates.schedule(getApplication(), on)
        _state.update { it.copy(notify = on) }
    }

    fun signOut() {
        if (_state.value.busy) return
        if (connection == AccountConnection.PLEOS) { forgetPleos(); return }
        if (!_state.value.demo) { clearHome(); WalkAway.disable(getApplication()); api.forget(); Widgets.signedOut(getApplication()); Preheater.signedOut(getApplication()) }
        _state.update { fresh(Screen.SIGN_IN, it.region).copy(update = it.update) }
        loadPreheat()
    }

    // ---------- Made-up car, to look around without a login ----------

    fun startDemo() { if (connection != AccountConnection.LEGACY) return; _state.update { it.copy(screen = Screen.HOME, demo = true, cars = emptyList(), history = demoHistory(Instant.now(), it.region == Region.CANADA), car = demoCar(km = it.region == Region.CANADA), carName = "My Niro", message = "", isError = false) } }

    private fun demo(c: Command) = _state.update {
        val car = it.car ?: demoCar()
        if (c == Command.FIND) it.copy(message = "Opens your maps app at the car (made-up car, so there is no place to show)", isError = false)
        else it.copy(message = "✓ ${c.done} (made-up car, nothing was sent)", isError = false, car = car.after(c, it.pickAc, it.pickDc), pickAc = null, pickDc = null)
    }
}

/** Goes at the end of the names of settings that each car has. */
internal fun forSlot(slot: Int) = if (slot == 0) "" else "@$slot"

/** The car once it has done [c]. */
fun CarStatus.after(c: Command, ac: Int? = null, dc: Int? = null) = when (c) {
    Command.LOCK -> copy(locked = true)
    Command.UNLOCK -> copy(locked = false)
    Command.CLIMATE_ON -> copy(climateOn = true)
    Command.CLIMATE_OFF -> copy(climateOn = false)
    Command.CHARGE_ON -> copy(charging = true, pluggedIn = true, chargeKw = 7.2, cable = 2, minutesLeft = null)
    Command.CHARGE_OFF -> copy(charging = false)
    Command.LIMITS -> copy(limitAc = ac ?: limitAc, limitDc = dc ?: limitDc)
    Command.FIND -> this
    Command.WAKE -> copy(updated = Instant.now())
}

fun demoCar(now: Instant = Instant.now(), km: Boolean = false) = CarStatus(
    soc = 73, range = if (km) 349 else 217, pluggedIn = false, charging = false, chargeKw = null, limitAc = 80, limitDc = 90, battery12v = 81,
    locked = true, climateOn = false, open = emptyList(), tiresLow = false, faultCodes = if (km) null else 0,
    odometer = if (km) 32412 else 20140, serviceIn = if (km) null else 3200,
    updated = now.minusSeconds(300), km = km,
)
