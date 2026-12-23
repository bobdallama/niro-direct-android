package io.github.bobdallama.nirodirect

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant

enum class Screen { SIGN_IN, SEND_CODE, ENTER_CODE, HOME }

data class UiState(
    val screen: Screen,
    val region: Region = Region.US,
    val carName: String = "My Niro",
    val car: CarStatus? = null,
    val busy: Boolean = false,
    val message: String = "",
    val isError: Boolean = false,
    val demo: Boolean = false,
    val code: SignIn.NeedsCode? = null,
    val temp: Int = region.usualTemp,
    val minutes: Int = 10,
    /** A command that is waiting for the Kia PIN. */
    val pinFor: Command? = null,
)

enum class Command(val doing: String, val done: String) {
    LOCK("Locking", "Locked"), UNLOCK("Unlocking", "Unlocked"),
    CLIMATE_ON("Starting climate", "Climate started"), CLIMATE_OFF("Stopping climate", "Climate stopped"),
    CHARGE_ON("Starting charge", "Charging started"), CHARGE_OFF("Stopping charge", "Charging stopped"),
    WAKE("Asking the car for fresh data", "Updated"),
}

class CarViewModel(app: Application) : AndroidViewModel(app) {
    private val store = SecureStore(app)
    private var region = Region.entries.firstOrNull { it.name == store.get(Keys.REGION) } ?: Region.US
    private var api = service(region)
    private fun service(r: Region): KiaService = when (r) { Region.US -> KiaApi(store); Region.CANADA -> KiaCanadaApi(store) }
    private val settings = app.getSharedPreferences("settings", 0)
    private fun tempKey(r: Region) = if (r == Region.US) "temp" else "temp" + r.name
    private fun savedTemp(r: Region) = settings.getInt(tempKey(r), r.usualTemp)
    private val _state = MutableStateFlow(
        UiState(if (api.hasLogin) Screen.HOME else Screen.SIGN_IN, region, temp = savedTemp(region), minutes = settings.getInt("minutes", 10))
    )
    val state = _state.asStateFlow()

    init { if (api.hasLogin) refresh() }

    private fun work(label: String, block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, message = "$label…", isError = false) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: KiaException) {
                show(e.message ?: "Something went wrong", error = true)
                if (e.signIn) _state.update { it.copy(screen = Screen.SIGN_IN) }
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

    fun setRegion(r: Region) {
        if (_state.value.busy || _state.value.screen != Screen.SIGN_IN) return
        _state.update { it.copy(region = r, temp = savedTemp(r), message = "", isError = false) }
    }

    fun signIn(user: String, password: String) = work("Signing in") {
        region = _state.value.region
        api = service(region)
        io { store.set(Keys.REGION, region.name) }
        when (val r = io { api.signIn(user.trim(), password) }) {
            is SignIn.Done -> load()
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
    }

    fun backToSignIn() = _state.update { it.copy(screen = Screen.SIGN_IN, message = "", code = null) }

    fun refresh() {
        if (_state.value.demo) { show("Made-up car: nothing to refresh"); return }
        work("Getting Kia's latest data") { load() }
    }

    private suspend fun load() {
        val car = io { api.status() }
        _state.update { it.copy(screen = Screen.HOME, car = car, carName = api.carName, message = "", isError = false, code = null) }
    }

    fun run(c: Command) {
        val s = _state.value
        if (s.demo) return demo(c)
        if (s.busy) return
        work(c.doing) {
            if (c != Command.WAKE && io { api.needsPin }) {
                _state.update { it.copy(pinFor = c, message = "") }
                return@work
            }
            val tick = { sec: Int -> show("${c.doing}… waiting for the car ($sec s)") }
            val r = io {
                when (c) {
                    Command.LOCK -> api.lock(tick)
                    Command.UNLOCK -> api.unlock(tick)
                    Command.CLIMATE_ON -> api.startClimate(s.temp, s.minutes, tick)
                    Command.CLIMATE_OFF -> api.stopClimate(tick)
                    Command.CHARGE_ON -> api.startCharge(tick)
                    Command.CHARGE_OFF -> api.stopCharge(tick)
                    Command.WAKE -> api.wake(tick)
                }
            }
            if (r != Outcome.FAILED) {
                show("Updating…")
                delay(4000)
                // The command already went out, so a failed refresh must not look like a failed command.
                runCatching { io { api.status() } }.onSuccess { car ->
                    // Kia's saved status can lag behind a command that the car has confirmed.
                    _state.update { it.copy(car = if (r == Outcome.DONE && c != Command.WAKE) car.after(c) else car) }
                }
            }
            when (r) {
                Outcome.DONE -> show("✓ ${c.done}")
                Outcome.NO_ANSWER -> show("Sent, but the car has not answered yet. Refresh in a minute.")
                Outcome.FAILED -> show("Kia reported that the car did not do it.", error = true)
            }
        }
    }

    /** Saves the PIN and carries on with the command that needed it. */
    fun enterPin(pin: String) {
        val c = _state.value.pinFor ?: return
        api.savePin(pin)
        _state.update { it.copy(pinFor = null) }
        run(c)
    }

    fun cancelPin() = _state.update { it.copy(pinFor = null) }

    fun setTemp(v: Int) {
        val r = _state.value.region
        if (v in r.temps) { settings.edit().putInt(tempKey(r), v).apply(); _state.update { it.copy(temp = v) } }
    }
    fun setMinutes(v: Int) { if (v in RUN_RANGE) { settings.edit().putInt("minutes", v).apply(); _state.update { it.copy(minutes = v) } } }

    fun signOut() {
        if (_state.value.busy) return
        if (!_state.value.demo) api.forget()
        _state.update { UiState(Screen.SIGN_IN, it.region, temp = it.temp, minutes = it.minutes) }
    }

    // ---------- Made-up car, to look around without a login ----------

    fun startDemo() = _state.update { it.copy(screen = Screen.HOME, demo = true, car = demoCar(km = it.region == Region.CANADA), carName = "My Niro", message = "", isError = false) }

    private fun demo(c: Command) = _state.update {
        val car = it.car ?: demoCar()
        it.copy(message = "✓ ${c.done} (made-up car, nothing was sent)", isError = false, car = car.after(c))
    }
}

/** The car once it has done [c]. */
fun CarStatus.after(c: Command) = when (c) {
    Command.LOCK -> copy(locked = true)
    Command.UNLOCK -> copy(locked = false)
    Command.CLIMATE_ON -> copy(climateOn = true)
    Command.CLIMATE_OFF -> copy(climateOn = false)
    Command.CHARGE_ON -> copy(charging = true, pluggedIn = true, chargeKw = 7.2)
    Command.CHARGE_OFF -> copy(charging = false)
    Command.WAKE -> copy(updated = Instant.now())
}

fun demoCar(now: Instant = Instant.now(), km: Boolean = false) = CarStatus(
    soc = 73, range = if (km) 349 else 217, pluggedIn = false, charging = false, chargeKw = null, limitAc = 80, limitDc = 90, battery12v = 81,
    locked = true, climateOn = false, open = emptyList(), tiresLow = false, faultCodes = if (km) null else 0,
    odometer = if (km) 32412 else 20140, serviceIn = if (km) null else 3200,
    updated = now.minusSeconds(300), km = km,
)
