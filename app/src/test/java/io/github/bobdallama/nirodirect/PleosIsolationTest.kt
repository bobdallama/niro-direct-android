package io.github.bobdallama.nirodirect

import android.app.Application
import android.app.job.JobScheduler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PleosIsolationTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val p = app.getSharedPreferences("settings", 0)
    private val store = MemoryStore()
    private val keyStore = MemoryStore()
    private val calls = mutableListOf<String>()
    private var login = true
    private var stopFailure: Exception? = null
    private val vin="KNAC381JGL5000001"
    private val replies=ArrayDeque<Reply>()
    private var pleosCalls=0
    private fun ok(data: JSONObject)=Reply(200,JSONObject().put("data",data).put("meta",JSONObject().put("code",200).put("success",true)),emptyMap())
    @Before fun setup() { p.edit().clear().commit();WalkAway.cycle.reset();HistoryFile.clearAll(app);store.set(Keys.USER,"existing@example.invalid");store.set(Keys.PASS,"existing-password") }
    private inner class Legacy : KiaService {
        override val hasLogin get()=login
        override val carName="Existing car"
        override val cars=listOf(Car(0,"Existing car",""))
        override fun signIn(user:String,password:String):SignIn { calls+="sign-in";login=true;return SignIn.Done }
        override fun sendCode(need:SignIn.NeedsCode,byText:Boolean)=need
        override fun verifyCode(need:SignIn.NeedsCode,code:String) { calls+="verify" }
        override fun status()=demoCar().also { calls+="status" }
        override fun forget() { calls+="forget";store.clear() }
        private fun command(name:String):Outcome { calls+=name;return Outcome.DONE }
        override fun lock(tick:(Int)->Unit)=command("lock")
        override fun unlock(tick:(Int)->Unit)=command("unlock")
        override fun startCharge(tick:(Int)->Unit)=command("charge")
        override fun stopCharge(tick:(Int)->Unit)=command("stop-charge")
        override fun startClimate(temp:Int,minutes:Int,extras:Extras,tick:(Int)->Unit)=command("climate")
        override fun stopClimate(tick:(Int)->Unit): Outcome { stopFailure?.let { throw it };return command("stop-climate") }
        override fun setLimits(ac:Int,dc:Int,tick:(Int)->Unit)=command("limits")
        override fun spot()=Spot(1.0,2.0).also { calls+="location" }
        override fun wake(tick:(Int)->Unit)=command("wake")
    }
    private fun model()=CarViewModel(app,store,{ Legacy() },{ "[]" },{ throw AssertionError("No weather in UK mode") },
        { PleosApi(Transport { _,_,_,_ -> pleosCalls++;check(replies.isNotEmpty());replies.removeFirst() }) },keyStore)
    private fun until(done:()->Boolean) {
        val end=System.currentTimeMillis()+10_000
        while(!done()) { check(System.currentTimeMillis()<end) { "Timed out" };shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100));Thread.sleep(5) }
    }
    private fun settle(m:CarViewModel)=until { !m.state.value.busy }

    @Test fun stableBuildCannotEnableOrConnectTheBetaOnlySetup() {
        org.junit.Assume.assumeFalse(BuildConfig.BETA_FEATURES)
        login=false
        val m=model();assertEquals(Screen.SIGN_IN,m.state.value.screen)
        m.chooseConnection(AccountConnection.PLEOS);m.connectPleos("id","secret",true)
        assertEquals(AccountConnection.LEGACY,AccountConnection.of(p))
        assertEquals(Screen.SIGN_IN,m.state.value.screen);assertEquals(0,pleosCalls);assertNull(PleosKeys(keyStore).read())
        AccountConnection.save(p,AccountConnection.PLEOS)
        val paused=model();paused.connectSavedPleos();paused.run(Command.LOCK)
        assertEquals(Screen.PLEOS,paused.state.value.screen);assertEquals(0,pleosCalls);assertTrue(calls.isEmpty())
    }

    @Test fun workingLegacyLoginSkipsPickerAndNewBetaInstallOffersThePicker() {
        val old=model();until { old.state.value.car!=null && !old.state.value.busy };assertEquals(Screen.HOME,old.state.value.screen)
        login=false
        val fresh=model();assertEquals(if(BuildConfig.BETA_FEATURES) Screen.CONNECTION else Screen.SIGN_IN,fresh.state.value.screen)
        old.openConnections();assertEquals(Screen.CONNECTION,old.state.value.screen);old.cancelConnections();assertEquals(Screen.HOME,old.state.value.screen)
    }

    @Test fun ukSelectionAtStartupNeverLoadsTheRetainedLegacyAccountOrConnectsAutomatically() {
        AccountConnection.save(p,AccountConnection.PLEOS)
        PleosKeys(keyStore).prepare("id","secret",true)
        val m=model();shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertEquals(Screen.PLEOS,m.state.value.screen);assertTrue(m.state.value.pleos.remembered)
        assertTrue(calls.isEmpty());assertEquals(0,pleosCalls);assertFalse(m.state.value.pleos.connected)
        Command.entries.forEach(m::run);m.refresh();m.ask(Command.UNLOCK,0)
        assertTrue(calls.isEmpty());assertNull(m.state.value.asked)
    }

    @Test fun switchingPreservesTheOtherAccountAndHistoryAndClearsTheReadOnlySessionOnReturn() {
        org.junit.Assume.assumeTrue(BuildConfig.BETA_FEATURES)
        val m=model();until { m.state.value.car!=null && !m.state.value.busy }
        val old=Charge(1,2,20,30,6.4,1000,false)
        HistoryFile.write(app,0,History(charges=listOf(old)))
        Prefs(price=.17,home=HomeLocation(Spot(33.75,-84.39))).save(p)
        m.openConnections();m.chooseConnection(AccountConnection.PLEOS);settle(m)
        assertEquals(Screen.PLEOS,m.state.value.screen);assertEquals("existing-password",store.get(Keys.PASS))
        assertEquals(listOf(old),HistoryFile.read(app,0).charges)
        replies+=ok(JSONObject().put("accessToken","test-token"));replies+=ok(JSONObject("""{"vehicles":[{"vin":"$vin","nickname":"UK car","type":"EV"}]}"""))
        m.connectPleos("owner-id","owner-secret",true);settle(m)
        assertTrue(m.state.value.pleos.connected);assertTrue(m.state.value.pleos.remembered);assertEquals(2,pleosCalls)
        m.choosePleosVehicle(vin);assertEquals(vin,m.state.value.pleos.selected)
        val before=calls.toList();m.run(Command.LOCK);m.run(Command.WAKE);m.clearCharges();m.signOut()
        assertEquals(before,calls);assertFalse(m.state.value.pleos.connected)
        assertEquals("existing-password",store.get(Keys.PASS));assertEquals(listOf(old),HistoryFile.read(app,0).charges)
        assertNotNull(Prefs.from(p,Region.US).home)
        m.openConnections();m.chooseConnection(AccountConnection.LEGACY);settle(m)
        assertEquals(Screen.HOME,m.state.value.screen);assertNotNull(m.state.value.car);assertFalse(m.state.value.pleos.connected)
        assertTrue(HistoryFile.read(app,0).charges.contains(old));assertEquals(.17,Prefs.from(p,Region.US).price,.00001)
    }

    @Test fun centralTransportBlocksBothRegionalApisAndInvalidatesOldInstancesAfterSwitchBack() {
        class Gate(private val base:Store):Store by base {
            var active=true;var revision=0L
            override val legacyConnectionActive get()=active
            override val connectionRevision get()=revision
        }
        val gate=Gate(store);var sent=0
        val transport=Transport { _,_,_,_ -> sent++;Reply(200,JSONObject(),emptyMap()) }
        val us=KiaApi(gate,transport);val ca=KiaCanadaApi(gate,transport)
        gate.active=false;gate.revision++
        assertThrows(ConnectionInactive::class.java) { us.status() }
        assertThrows(ConnectionInactive::class.java) { ca.status() }
        assertThrows(ConnectionInactive::class.java) { us.lock() }
        assertThrows(ConnectionInactive::class.java) { ca.unlock() }
        assertEquals(0,sent);assertEquals("existing-password",store.get(Keys.PASS))
        gate.active=true;gate.revision++
        assertThrows(ConnectionInactive::class.java) { us.status() }
        assertThrows(ConnectionInactive::class.java) { ca.status() };assertEquals(0,sent)
        val current=legacyTransport(gate,transport);current.send("fixture","GET",emptyMap(),null);assertEquals(1,sent)
        val interrupted=legacyTransport(gate,Transport { _,_,_,_ -> gate.active=false;Reply(200,JSONObject(),emptyMap()) })
        assertThrows(ConnectionInactive::class.java) { interrupted.send("fixture","GET",emptyMap(),null) }
    }

    @Test fun aStalePreheatStopCallbackEndsCleanlyWithoutACommandAfterSwitchingBack() {
        stopFailure=ConnectionInactive()
        Preheater.stop(app,Legacy(),0)
        assertTrue(calls.isEmpty())
    }

    @Test fun backgroundJobsAndCountdownsCannotReadOrControlLegacyCarsInUkMode() {
        val car=demoCar();Widgets.save(app,"Existing car",car)
        val history=History(charges=listOf(Charge(1,2,20,30,6.4,1000,false)));HistoryFile.write(app,0,history)
        Preheat(on=true,times=listOf(LeaveTime(450,LeaveTime.WORKDAYS))).save(p)
        val set=WalkAwaySetting(true,0,"00:11:22:33:44:55","Car Bluetooth","fake")
        set.save(p);WalkAway.cycle.appeared();val attempt=WalkAway.cycle.disappeared(set,SystemClock.elapsedRealtime())!!
        AccountConnection.save(p,AccountConnection.PLEOS)
        val api=Legacy()
        Widgets.refresh(app);Widgets.load(app,api);Preheater.plan(app);Preheater.run(app,api,Region.US);Preheater.stop(app,api,0)
        WalkAway.run(app,attempt.key,store,{true}) { throw AssertionError("No auto-lock API may be constructed") }
        HistoryFile.record(app,0,car)
        assertTrue(calls.isEmpty());assertEquals(history,HistoryFile.read(app,0))
        assertTrue(Preheat.load(p).on);assertTrue(WalkAwaySetting.load(p).on);assertFalse(WalkAway.setting(app).on)
        assertNull(WalkAway.cycle.get(attempt.key))
        assertFalse(app.getSystemService(JobScheduler::class.java).allPendingJobs.any { it.id in setOf(2,3,4,5) })
        val view=Widgets.views(app,true).apply(app,null)
        assertEquals(View.GONE,view.findViewById<View>(R.id.body).visibility)
        assertTrue(view.findViewById<TextView>(R.id.empty).text.toString().contains("read-only"))
    }
}
