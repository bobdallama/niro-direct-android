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
    val tempF: Int = 72,
    val minutes: Int = 10,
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
    private val _state = MutableStateFlow(
        UiState(if (api.hasLogin) Screen.HOME else Screen.SIGN_IN, region, tempF = settings.getInt("temp", 72), minutes = settings.getInt("minutes", 10))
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
        _state.update { it.copy(region = r, message = "", isError = false) }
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
        val us = api as? KiaApi ?: return // no commands outside the US yet
        work(c.doing) {
            val tick = { sec: Int -> show("${c.doing}… waiting for the car ($sec s)") }
            val r = io {
                when (c) {
                    Command.LOCK -> us.lock(tick)
                    Command.UNLOCK -> us.unlock(tick)
                    Command.CLIMATE_ON -> us.startClimate(s.tempF, s.minutes, tick)
                    Command.CLIMATE_OFF -> us.stopClimate(tick)
                    Command.CHARGE_ON -> us.startCharge(tick)
                    Command.CHARGE_OFF -> us.stopCharge(tick)
                    Command.WAKE -> us.wake(tick)
                }
            }
            if (r != Outcome.FAILED) {
                show("Updating…")
                delay(4000)
                // The command already went out, so a failed refresh must not look like a failed command.
                runCatching { io { api.status() } }.onSuccess { car -> _state.update { it.copy(car = car) } }
            }
            when (r) {
                Outcome.DONE -> show("✓ ${c.done}")
                Outcome.NO_ANSWER -> show("Sent, but the car has not answered yet. Refresh in a minute.")
                Outcome.FAILED -> show("Kia reported that the car did not do it.", error = true)
            }
        }
    }

    fun setTemp(v: Int) { if (v in KiaApi.TEMP_RANGE) { settings.edit().putInt("temp", v).apply(); _state.update { it.copy(tempF = v) } } }
    fun setMinutes(v: Int) { if (v in KiaApi.RUN_RANGE) { settings.edit().putInt("minutes", v).apply(); _state.update { it.copy(minutes = v) } } }

    fun signOut() {
        if (_state.value.busy) return
        if (!_state.value.demo) api.forget()
        _state.update { UiState(Screen.SIGN_IN, it.region, tempF = it.tempF, minutes = it.minutes) }
    }

    // ---------- Made-up car, to look around without a login ----------

    fun startDemo() = _state.update { it.copy(screen = Screen.HOME, demo = true, car = demoCar(km = it.region == Region.CANADA), carName = "My Niro", message = "", isError = false) }

    private fun demo(c: Command) = _state.update {
        val car = it.car ?: demoCar()
        it.copy(message = "✓ ${c.done} (made-up car, nothing was sent)", isError = false, car = when (c) {
            Command.LOCK -> car.copy(locked = true)
            Command.UNLOCK -> car.copy(locked = false)
            Command.CLIMATE_ON -> car.copy(climateOn = true)
            Command.CLIMATE_OFF -> car.copy(climateOn = false)
            Command.CHARGE_ON -> car.copy(charging = true, pluggedIn = true, chargeKw = 7.2)
            Command.CHARGE_OFF -> car.copy(charging = false)
            Command.WAKE -> car.copy(updated = Instant.now())
        })
    }
}

fun demoCar(now: Instant = Instant.now(), km: Boolean = false) = CarStatus(
    soc = 73, range = if (km) 349 else 217, pluggedIn = false, charging = false, chargeKw = null, limitAc = 80, limitDc = 90, battery12v = 81,
    locked = true, climateOn = false, open = emptyList(), tiresLow = false, faultCodes = if (km) null else 0,
    odometer = if (km) 32412 else 20140, serviceIn = if (km) null else 3200,
    updated = now.minusSeconds(300), km = km,
)
