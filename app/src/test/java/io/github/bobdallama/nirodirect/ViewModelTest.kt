package io.github.bobdallama.nirodirect

import android.app.Application
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ViewModelTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val sent = mutableListOf<String>()

    private var garage = emptyList<Car>()
    private var gone = false
    /** Keeps the car from answering until it is counted down. */
    private var held: java.util.concurrent.CountDownLatch? = null
    private var climate = false; private var really = false; private var stop = Outcome.DONE; private var wakes = true
    private val store = MemoryStore()

    private inner class FakeCar(val canada: Boolean) : KiaService {
        override val cars get() = garage
        override var slot = store.get(Keys.CHOSEN)?.toInt() ?: 0
        override fun use(slot: Int) { this.slot = slot }
        override fun rename(name: String) { garage = garage.map { if (it.slot == slot) it.copy(name = name) else it } }
        var pin: String? = null
        override val hasLogin = true
        override val carName get() = garage.firstOrNull { it.slot == slot }?.name ?: "Car"
        override fun signIn(user: String, password: String) = SignIn.Done
        override fun sendCode(need: SignIn.NeedsCode, byText: Boolean) = need
        override fun verifyCode(need: SignIn.NeedsCode, code: String) {}
        override val needsPin get() = canada && pin == null
        override fun savePin(pin: String) { this.pin = pin }
        override fun status(): CarStatus = if (held?.await(10, java.util.concurrent.TimeUnit.SECONDS) == false) error("held too long") else if (gone) throw CarGoneException("Car") else demoCar().copy(spot = Spot(1.0, 2.0).takeIf { !canada }, climateOn = climate)
        override fun forget() {}
        private fun did(s: String): Outcome { sent += if (garage.isEmpty()) s else "$carName: $s"; return Outcome.DONE }
        override fun lock(tick: (Int) -> Unit) = did("lock")
        override fun unlock(tick: (Int) -> Unit) = did("unlock")
        override fun startCharge(tick: (Int) -> Unit) = did("charge")
        override fun stopCharge(tick: (Int) -> Unit) = did("stop charge")
        override fun startClimate(temp: Int, minutes: Int, extras: Extras, tick: (Int) -> Unit) = did("climate $temp $minutes ${extras.text()}".trim())
        override fun setLimits(ac: Int, dc: Int, tick: (Int) -> Unit) = did("limits $ac $dc")
        override fun spot() = Spot(3.0, 4.0).also { sent += "spot" }
        override fun stopClimate(tick: (Int) -> Unit) = did("stop climate").let { stop }
        override fun wake(tick: (Int) -> Unit) = did("wake").also { if (wakes) climate = really else throw java.io.IOException() }
    }

    private fun model(region: Region = Region.US, weather: (String) -> String = { throw AssertionError("asked for the weather") }, releases: () -> String = { "[]" }): CarViewModel {
        store.set(Keys.REGION, region.name)
        return CarViewModel(app, store, { FakeCar(it == Region.CANADA) }, releases, weather).also { m -> until { m.state.value.car != null && !m.state.value.busy } }
    }

    private fun until(done: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!done()) { check(System.currentTimeMillis() < end) { "took too long" }; shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500)); Thread.sleep(5) }
    }
    private fun CarViewModel.settle() = until { !state.value.busy }

    @Test fun aLatePhoneFixCannotUndoRemovingHome() {
        val m=model()
        m.savePhoneHome(m.homeRequestToken()!!,Spot(33.75,-84.39))
        val token=m.homeRequestToken()!!
        m.setPrefs(m.state.value.prefs.copy(home=null))
        m.savePhoneHome(token,Spot(33.75,-84.39))
        assertNull(m.state.value.prefs.home)
    }

    @Test fun homeIsClearedOnSignOutAndLatePhoneFixCannotRestoreIt() {
        val m = model()
        val token = m.homeRequestToken()!!
        m.savePhoneHome(token, Spot(33.75, -84.39))
        assertNotNull(m.state.value.prefs.home)
        m.signOut()
        assertNull(m.state.value.prefs.home)
        assertNull(app.getSharedPreferences("settings", 0).getString("homeLocation", null))
        m.savePhoneHome(token, Spot(33.75, -84.39))
        assertNull(m.state.value.prefs.home)
    }

    @Test fun presetsAreKeptAndStartedAsSaved() {
        val m = model(); m.setTemp(70); m.setExtras(Extras(defrost = true, driver = Seat.HEAT)); m.savePreset(" Winter ")
        m.setTemp(65); m.setExtras(Extras()); m.savePreset("Summer")
        val again = model(); assertEquals(listOf("Winter", "Summer"), again.state.value.presets.map { it.name })
        again.startPreset(again.state.value.presets[0]); again.settle()
        again.run(Command.CLIMATE_ON); again.settle()
        assertEquals("the settings on screen do not change", listOf("climate 70 10 Defrost, driver seat heat", "climate 65 10"), sent)
        again.savePreset("winter"); assertEquals(listOf(65, 65), again.state.value.presets.map { it.temp })
        again.deletePreset(again.state.value.presets[0]); assertEquals(1, model().state.value.presets.size)
        for (i in 1..12) again.savePreset("p$i"); assertEquals(MAX_PRESETS, again.state.value.presets.size)
        again.setRegion(Region.CANADA); assertTrue(model(Region.CANADA).state.value.presets.isEmpty())
    }

    @Test fun presetSurvivesThePinQuestion() {
        val m = model(Region.CANADA); m.savePreset("Mine"); m.setTemp(25)
        m.startPreset(m.state.value.presets[0]); m.settle(); assertEquals(Command.CLIMATE_ON, m.state.value.pinFor); assertTrue(sent.isEmpty())
        m.enterPin("1234"); m.settle(); assertEquals(listOf("climate 22 10"), sent)
    }

    @Test fun limitsSendBothValues() {
        val m = model(); m.pickLimits(70, 90); assertNull("same as the car", m.state.value.pickDc)
        m.run(Command.LIMITS); m.settle(); assertEquals(listOf("limits 70 90"), sent)
        assertEquals(70, m.state.value.car!!.limitAc); assertNull(m.state.value.pickAc)
    }

    @Test fun findMyCar() {
        val us = model(); us.run(Command.FIND); assertEquals(Spot(1.0, 2.0), us.state.value.openSpot); assertTrue(sent.isEmpty())
        us.mapsOpened(); assertNull(us.state.value.openSpot)
        val ca = model(Region.CANADA); ca.run(Command.FIND); ca.settle(); assertEquals(Command.FIND, ca.state.value.pinFor)
        ca.enterPin("1234"); ca.settle(); assertEquals(Spot(3.0, 4.0), ca.state.value.openSpot); assertEquals(listOf("spot"), sent)
    }

    private fun widget() = WidgetCar.from(app.getSharedPreferences("settings", 0).getString("widgetCar", null))

    @Test fun widgetsFollowTheApp() {
        val m = model(); assertEquals(true, widget()!!.locked)
        m.run(Command.UNLOCK); m.settle(); assertEquals(false, widget()!!.locked)
        m.signOut(); assertNull(widget()); m.startDemo(); m.run(Command.LOCK); assertNull("the made-up car stays out of them", widget())
    }

    @Test fun widgetButtonsSendNothingThemselves() {
        val m = model(); m.ask(Command.UNLOCK, 0); assertEquals(Asked(Command.UNLOCK, 0), m.state.value.asked); m.askShown()
        m.ask(Command.CHARGE_ON, null); assertNull("not a widget button", m.state.value.asked!!.command)
        m.signOut(); m.ask(Command.LOCK, 0); assertNull(m.state.value.asked); assertTrue(sent.isEmpty())
    }

    @Test fun weatherOnlyWhenTurnedOn() {
        val asked = mutableListOf<String>(); val m = model(weather = { asked += it; """{"current":{"temperature_2m":5.0}}""" }); m.refresh(); m.settle(); assertTrue(asked.isEmpty())
        m.setPrefs(m.state.value.prefs.copy(weather = true)); until { m.state.value.outside != null }; assertEquals(5.0, m.state.value.outside!!, 0.0)
        assertEquals(listOf("https://api.open-meteo.com/v1/forecast?latitude=1.00&longitude=2.00&current=temperature_2m"), asked)
        m.refresh(); m.settle(); assertEquals("not again within 15 minutes", 1, asked.size)
        m.setPrefs(m.state.value.prefs.copy(weather = false)); assertNull(m.state.value.outside); assertFalse(model().state.value.prefs.weather)
    }

    @Test fun weatherTroubleShowsNothing() {
        val m = model(weather = { throw java.io.IOException() }); m.setPrefs(m.state.value.prefs.copy(weather = true)); m.refresh(); m.settle(); assertNull(m.state.value.outside); assertFalse(m.state.value.isError)
    }

    @Test fun settingsAreKept() {
        assertEquals(Prefs(), model().state.value.prefs); assertEquals(Degrees.C, model(Region.CANADA).state.value.prefs.degrees)
        val p = Prefs(Degrees.C, WidgetLook.DARK, MapsApp.WAZE); model().setPrefs(p); assertEquals(p, model().state.value.prefs)
    }

    @Test fun renamingReachesTheWidget() {
        garage = listOf(Car(0, "NIRO EV", "")); val m = model(); m.rename("Sparky"); assertEquals("Sparky", m.state.value.carName); assertEquals("Sparky", widget()!!.name)
    }

    @Test fun guideOpensOnceAfterSigningIn() {
        val m = model(); assertFalse("not for someone already signed in", m.state.value.showGuide)
        m.signOut(); m.signIn("a", "b"); m.settle(); assertTrue(m.state.value.showGuide); m.guideShown(); m.signOut(); m.signIn("a", "b"); m.settle(); assertFalse(m.state.value.showGuide)
    }

    @Test fun pictureFollowsKiaUntilSomeoneChooses() {
        garage = listOf(Car(0, "Blue", "", 2026, "RUNWAY RED"), Car(1, "Work", "", 2021, "Cityscape Green")); val m = model(); fun look() = m.state.value.look
        assertEquals(R.drawable.car23_red, look().picture); m.choose(1); m.settle(); assertEquals("an older car has no green", R.drawable.car19_white, look().picture)
        m.setYears(CarYears.NEW); m.setColor(CarColor.BLUE); assertEquals(R.drawable.car23_blue, look().picture); m.refresh(); m.settle(); assertEquals("stays as chosen", R.drawable.car23_blue, look().picture)
        m.setColor(CarColor.GREEN); assertEquals(R.drawable.car23_green, look().picture); m.setYears(CarYears.OLD); assertEquals(R.drawable.car19_white, look().picture); assertEquals("Snow White Pearl", look().label)
        m.setYears(CarYears.NEW); assertEquals("green is remembered", R.drawable.car23_green, look().picture)
        m.choose(0); m.settle(); assertEquals(R.drawable.car23_red, look().picture); m.setColor(CarColor.WHITE); m.setColor(null); assertEquals(CarColor.RED, look().color)
    }

    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun ownPhotoIsSmallAndCanBeRemoved() {
        val m = model(); val f = java.io.File(app.cacheDir, "in.png"); f.outputStream().use { android.graphics.Bitmap.createBitmap(2400, 1200, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
        m.setPhoto(android.net.Uri.fromFile(f), 0); until { m.state.value.look.photo > 0 }; assertTrue(java.io.File(app.filesDir, "photo0.jpg").length() > 0)
        m.setPhoto(null, 0); until { m.state.value.look.photo == 0L }; assertFalse(java.io.File(app.filesDir, "photo0.jpg").exists())
        m.setPhoto(android.net.Uri.fromFile(java.io.File(app.cacheDir, "missing")), 0); until { m.state.value.isError }; assertEquals(0L, m.state.value.look.photo)
    }

    @Test fun historyIsKeptPerCarAndPerLogin() {
        store.set(Keys.USER, "a"); garage = listOf(Car(0, "Blue", ""), Car(1, "Work", "")); val m = model(); until { m.state.value.history.log.size == 1 }
        m.choose(1); m.settle(); assertEquals(1, HistoryFile.read(app, 1).log.size); assertEquals(1, HistoryFile.read(app, 0).log.size)
        m.clearLog(); until { m.state.value.history.log.isEmpty() }; assertEquals("only this car", 1, HistoryFile.read(app, 0).log.size)
        m.signOut(); m.signIn("A", "x"); m.settle(); assertTrue("the same login keeps it", HistoryFile.read(app, 0).log.isNotEmpty())
        m.signOut(); store.set(Keys.CHOSEN, null); val before = HistoryFile.read(app, 0).log.first().t; m.signIn("someone", "x"); m.settle(); assertTrue(HistoryFile.read(app, 0).log.none { it.t == before }); assertTrue(HistoryFile.read(app, 1).log.isEmpty() || m.state.value.slot == 1)
    }

    @Test fun sessionEditsAreBoundToTheCarSlotThatOpenedTheEditor() {
        val m = model(); m.startDemo()
        val slot = m.state.value.slot
        val h = m.state.value.history
        val id = h.charges.last().t0
        val price = FastPrice(FastUnit.KWH, .5)
        val charger = SessionCharger(ChargePlace.HOME, ChargerBrand.TESLA)
        m.setChargeCost(slot + 1, id, price, 10.0)
        m.setSessionCharger(slot + 1, id, charger)
        assertEquals(h, m.state.value.history)
        m.setChargeCost(slot, id, price, 10.0)
        m.setSessionCharger(slot, id, charger)
        val saved = m.state.value.history.charges.last()
        assertEquals(price, saved.price); assertEquals(10.0, saved.paid!!, .001); assertEquals(charger, saved.charger)
    }

    @Test fun madeUpCarWritesNoHistory() { val m = model(); m.signOut(); HistoryFile.clearAll(app); m.startDemo(); assertTrue(m.state.value.history.charges.isNotEmpty()); m.clearCharges(); assertTrue(m.state.value.history.charges.isEmpty()); assertTrue(HistoryFile.read(app, 0).log.isEmpty()) }

    @Test fun autoClimateAsksFirst() {
        var c = 5.0; val asked = mutableListOf<String>(); val m = model(weather = { asked += it; """{"current":{"temperature_2m":$c}}""" }); m.startAuto(); m.settle(); assertTrue("off", asked.isEmpty())
        m.setAuto(m.state.value.auto.copy(on = true, heatWith = Extras(defrost = true))); m.startAuto(); m.settle(); val p = m.state.value.autoPlan!!
        assertTrue(p.heating); assertEquals(listOf("nothing sent yet"), sent.ifEmpty { listOf("nothing sent yet") }); assertTrue(asked.single().contains("latitude=1.00&longitude=2.00"))
        m.dropAuto(); m.startPreset(p.preset); m.settle(); assertEquals(listOf("climate 72 10 Defrost"), sent); assertEquals("the settings on screen stay", Extras(), m.state.value.extras)
        c = 30.0; m.startAuto(); m.settle(); assertEquals(70, m.state.value.autoPlan!!.preset.temp); assertTrue("kept", model(weather = { "" }).state.value.auto.on)
    }

    @Test fun autoClimateNeedsTheWeather() {
        val m = model(weather = { throw java.io.IOException() }); m.setAuto(m.state.value.auto.copy(on = true)); m.startAuto(); m.settle(); assertNull(m.state.value.autoPlan); assertTrue(m.state.value.isError); assertTrue(m.state.value.message, m.state.value.message.startsWith("Could not get the weather")); assertTrue(sent.isEmpty())
    }

    @Test fun autoClimateInCanadaTakesThePin() {
        val m = model(Region.CANADA, weather = { """{"current":{"temperature_2m":-8}}""" }); m.setAuto(m.state.value.auto.copy(on = true)); m.startAuto(); m.settle(); assertNotNull(m.state.value.pinFor); assertTrue(sent.isEmpty())
        m.cancelPin(); m.startAuto(); m.settle(); m.enterPin("1234"); m.settle(); assertEquals("only the position", listOf("spot"), sent); assertEquals(22, m.state.value.autoPlan!!.preset.temp)
        m.startPreset(m.state.value.autoPlan!!.preset); m.settle(); assertEquals(listOf("spot", "climate 22 10"), sent)
    }

    @Test fun cancelledAutoPinDoesNotComeBack() {
        val m = model(Region.CANADA); m.setAuto(m.state.value.auto.copy(on = true)); m.startAuto(); m.settle(); m.cancelPin(); m.run(Command.LOCK); m.settle(); m.enterPin("1234"); m.settle(); assertEquals(listOf("lock"), sent)
    }

    @Test fun autoClimateIsKeptForEachCar() {
        garage = listOf(Car(0, "Blue", ""), Car(1, "Work", "")); val m = model(); m.setAuto(m.state.value.auto.copy(on = true, heat = 75)); m.choose(1); m.settle(); assertEquals(AutoClimate.usual(Region.US), m.state.value.auto); m.choose(0); m.settle(); assertEquals(75, m.state.value.auto.heat)
    }

    @Test fun testResultsAreKeptWithTheirVersion() {
        val m = model(); m.setTried(Check.LOCK, true); m.setTried(Check.FIND, false); m.setTried(Check.AUTO, true); m.setTried(Check.AUTO, null); app.getSharedPreferences("settings", 0).edit().putString("triedCLIMATE", "works|0.5 beta 1").commit()
        val s = model().state.value; assertEquals(mapOf(Check.LOCK to Tried(true, Updates.installed.toString()), Check.CLIMATE to Tried(true, "0.5 beta 1"), Check.FIND to Tried(false, Updates.installed.toString())), s.tried)
        val r = Testing.report(s, "Some Phone"); assertTrue(r, r.startsWith("Some Phone, United States\n\nProblem:\n- Find my car\n\nWorks:\n- Lock and unlock\n- Climate (on 0.5 beta 1)\n\nNot tried:\n- Updating"))
    }

    @Test fun testersKeepGettingBetas() {
        val p = app.getSharedPreferences("settings", 0); val beta = Version(listOf(0, 5), 3); val regular = Version(listOf(0, 5), null); fun fresh() = p.edit().clear().commit()
        fresh(); assertFalse("new here", Updates.wantsBetas(p, regular)); p.edit().putString("historyOf", "x").commit(); assertFalse("signing in later changes nothing", Updates.wantsBetas(p, regular))
        assertTrue("installed a beta by hand", Updates.wantsBetas(p, beta)); assertTrue("and moved on", Updates.wantsBetas(p, regular))
        fresh(); p.edit().putString("historyOf", "x").commit(); assertTrue("from an earlier beta", Updates.wantsBetas(p, regular))
        fresh(); Updates.wantsBetas(p, beta); p.edit().putBoolean(Updates.BETA, false).commit(); assertFalse("turned off", Updates.wantsBetas(p, regular))
    }

    @Test fun climateThatWasOffAlready() {
        climate = true; stop = Outcome.FAILED; val m = model(); assertTrue(m.state.value.car!!.climateOn); m.run(Command.CLIMATE_OFF); m.settle(); assertEquals(listOf("stop climate", "wake"), sent); assertFalse(m.state.value.car!!.climateOn); assertEquals("✓ Climate is off", m.state.value.message); assertFalse(m.state.value.isError)
    }
    @Test fun climateThatReallyIsOn() { climate = true; really = true; stop = Outcome.NO_ANSWER; val m = model(); m.run(Command.CLIMATE_OFF); m.settle(); assertTrue(m.state.value.car!!.climateOn); assertTrue(m.state.value.message, "still on" in m.state.value.message); assertTrue(m.state.value.isError) }
    @Test fun carThatCannotBeAsked() { climate = true; stop = Outcome.FAILED; wakes = false; val m = model(); m.run(Command.CLIMATE_OFF); m.settle(); assertTrue(m.state.value.message, "may be off already" in m.state.value.message); assertTrue("shows what Kia has", m.state.value.car!!.climateOn) }
    @Test fun oldOffIsNotProof() { climate = true; stop = Outcome.NO_ANSWER; wakes = false; val m = model(); climate = false; m.run(Command.CLIMATE_OFF); m.settle(); assertTrue("Kia may be behind", m.state.value.car!!.climateOn); assertFalse(m.state.value.message, "✓" in m.state.value.message) }
    @Test fun otherCommandsDoNotWakeTwice() { stop = Outcome.DONE; val m = model(); m.run(Command.CLIMATE_OFF); m.settle(); m.run(Command.LOCK); m.settle(); assertEquals(listOf("stop climate", "lock"), sent) }
    @Test fun remembersWhenClimateStarted() { val m = model(); assertEquals(0L, m.state.value.climateStarted); m.run(Command.CLIMATE_ON); m.settle(); assertTrue(System.currentTimeMillis() - m.state.value.climateStarted < 60_000); assertTrue(model().state.value.climateStarted > 0) }

    @Test fun switchingCars() {
        garage = listOf(Car(0, "Blue", "2023 Niro EV"), Car(1, "Work", "2026 Niro EV")); val m = model(); m.setTemp(70); m.savePreset("Mine")
        m.run(Command.LOCK); m.settle(); assertEquals("✓ Blue: Locked", m.state.value.message)
        held = java.util.concurrent.CountDownLatch(1); m.choose(1); assertNull("no data of the other car", m.state.value.car); held!!.countDown(); held = null; m.settle()
        assertEquals("Work", m.state.value.carName); assertEquals(72, m.state.value.temp); assertTrue(m.state.value.presets.isEmpty())
        m.setColor(CarColor.RED)
        m.setTemp(65); m.run(Command.UNLOCK); m.settle(); assertEquals(listOf("Blue: lock", "Work: unlock"), sent)
        val p = app.getSharedPreferences("settings", 0); assertEquals(true, WidgetCar.from(p.getString("widgetCar", null))!!.locked); assertEquals("Work", WidgetCar.from(p.getString("widgetCar@1", null))!!.name)
        val again = model(); assertEquals("Work", again.state.value.carName); assertEquals(65, again.state.value.temp); assertEquals(CarColor.RED, again.state.value.look.color)
        again.choose(0); again.settle(); assertEquals(70, again.state.value.temp); assertEquals("each car has its own", CarColor.WHITE, again.state.value.look.color); assertEquals("Mine", again.state.value.presets.single().name)
        again.choose(7); assertEquals(0, again.state.value.slot)
    }

    @Test fun batteryOfAnEv9() {
        garage = listOf(Car(0, "Nine", "2024 EV9", 2024, "", Model.EV9)); val m = model(); assertTrue(m.state.value.kind.ask); assertEquals(99.8, m.state.value.car!!.pack, 0.0); assertEquals(99.8, m.state.value.history.pack, 0.0)
        m.pickPack(76.1); until { m.state.value.history.pack == 76.1 }; assertEquals(76.1, m.state.value.car!!.pack, 0.0); assertFalse(m.state.value.kind.ask); assertEquals(76.1, model().state.value.car!!.pack, 0.0)
    }

    @Test fun preheatIsSavedAndEndsWithTheLogin() {
        val m = model(); val h = Preheat(on = true, times = listOf(LeaveTime(450, java.time.DayOfWeek.entries.toSet()))); m.setPreheat(h); until { m.state.value.preheat.next.isNotEmpty() }; assertEquals(h, Preheat.load(app.getSharedPreferences("settings", 0)))
        val was = m.state.value.preheat.next.last(); m.setMinutes(20); until { m.state.value.preheat.next.last().let { it.leave == was.leave && it.start == was.start.minusSeconds(600) } }
        store.set(Keys.USER, "one"); m.signIn("one", "x"); m.settle(); assertTrue("the same login", Preheat.load(app.getSharedPreferences("settings", 0)).on)
        m.signIn("two", "x"); m.settle(); assertFalse("without signing out first", Preheat.load(app.getSharedPreferences("settings", 0)).on); until { !m.state.value.preheat.set.on }; assertEquals("the times stay", 1, m.state.value.preheat.set.times.size)
        m.setPreheat(h); m.settle(); m.signOut(); assertEquals("never saved over with nothing", h.times, m.state.value.preheat.set.times); assertFalse("not for another login", Preheat.load(app.getSharedPreferences("settings", 0)).on); assertTrue(sent.isEmpty())
    }

    @Test fun switchingDropsThePinQuestion() {
        garage = listOf(Car(0, "Blue", ""), Car(1, "Work", "")); val m = model(Region.CANADA); m.pickLimits(70, 90)
        m.run(Command.UNLOCK); m.settle(); assertEquals(Command.UNLOCK, m.state.value.pinFor)
        m.choose(1); m.settle(); assertNull(m.state.value.pinFor); assertNull(m.state.value.pickAc); m.enterPin("1234"); m.settle(); assertTrue(sent.isEmpty())
    }

    @Test fun missingCarStopsEverything() {
        garage = listOf(Car(0, "Blue", ""), Car(1, "Work", "")); val m = model(); garage = garage.drop(1); gone = true; m.refresh(); m.settle()
        assertNull(m.state.value.car); assertEquals(1, m.state.value.cars.size); assertEquals("not another car", 0, m.state.value.slot)
        gone = false; m.choose(1); m.settle(); assertEquals("Work", m.state.value.carName); assertNotNull(m.state.value.car)
    }

    private val next = """[{"tag_name":"v9.0-beta.1","body":"New in 9.0: things.","assets":[{"state":"uploaded","size":22000000,"browser_download_url":"https://github.com/bobdallama/niro-direct-android/releases/download/v9.0-beta.1/a.apk"}]}]"""

    @Test fun updatesFollowTheBetaSwitch() {
        val m = model { next }; m.setBetas(true); until { m.state.value.update != null }
        m.setBetas(false); until { m.state.value.update == null }; assertEquals("You're up to date.", m.state.value.updateNote)
        assertFalse(model().state.value.betas)
        val offline = model { throw java.io.IOException() }; offline.checkForUpdates(manual = true); until { offline.state.value.updateNote.startsWith("Could not") }
    }

    @Test fun notificationsOnlyWhenTurnedOnAndOncePerVersion() {
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val shown = shadowOf(app.getSystemService(NotificationManager::class.java)); val jobs = app.getSystemService(JobScheduler::class.java)
        val u = Updates.newest(next, true)!!
        Updates.tell(app, u); assertEquals(0, shown.size())
        val m = model(); assertNull(m.state.value.notify); assertTrue(jobs.allPendingJobs.isEmpty())
        m.setNotify(true); assertEquals(1, jobs.allPendingJobs.size)
        Updates.tell(app, u); assertEquals(1, shown.size()); shown.setNotificationsEnabled(true)
        app.getSystemService(NotificationManager::class.java).cancelAll(); Updates.tell(app, u); assertEquals("once", 0, shown.size())
        m.setNotify(false); assertTrue(jobs.allPendingJobs.isEmpty())
    }
}
