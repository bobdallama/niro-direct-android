package io.github.bobdallama.nirodirect

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class PleosApiTest {
    private val now = Instant.parse("2026-12-29T12:00:00Z")
    private val at = now.minusSeconds(60).toString()
    private val vin = "KNAC381JGL5000001"
    private val other = "KNAC381JGL5000002"
    private fun ok(data: JSONObject) = Reply(200, JSONObject().put("data", data).put("meta", JSONObject().put("success", true).put("code", 200).put("timestamp", "2099-01-01T00:00:00Z")), emptyMap())
    private fun json(text: String) = JSONObject(text)
    private fun vehicles(id: String = vin) = json("""{"vehicles":[{"vin":"$id","nickname":"Private vehicle name","type":"EV"}]}""")
    private fun battery() = json("""{"timestamp":"$at","charge":{"stateOfCharge":64,"plugin":"connected","charging":true,"status":"charging","targetStateOfCharge":{"standard":80,"quick":90},"remainTime":30,"batteryCapacity":273960}}""")
    private data class Call(val url: String, val method: String, val headers: Map<String,String>, val body: String?)
    private inner class Harness(var clock: Long = now.toEpochMilli()) {
        val replies = ArrayDeque<Reply>()
        val calls = mutableListOf<Call>()
        var failure: Exception? = null
        val api = PleosApi(Transport { u,m,h,b -> calls += Call(u,m,h.toMap(),b); failure?.let { throw it }; check(replies.isNotEmpty()); replies.removeFirst() }, { clock })
        fun connect() { replies += ok(json("""{"accessToken":"fixture-token"}""")); replies += ok(vehicles()); api.connect("private-id","private-secret"); api.select(vin); calls.clear() }
    }

    @Test fun ownerAuthUsesOnlyKiaPleosAndNeverSendsTheSecretAsABearerToken() {
        val h=Harness();h.connect()
        h.replies += ok(json("""{"accessToken":"new-token"}"""));h.replies += ok(vehicles(other))
        h.api.connect(" other-id "," other-secret ")
        assertEquals("https://api.pleos.ai/v1/auth/personal-token",h.calls[0].url)
        assertEquals("POST",h.calls[0].method);assertEquals("kia",h.calls[0].headers["Brand"])
        assertFalse(h.calls[0].headers.containsKey("Authorization"))
        assertEquals("other-secret",JSONObject(h.calls[0].body!!).getString("clientSecret"))
        assertEquals("Bearer new-token",h.calls[1].headers["Authorization"])
        assertEquals("https://api.pleos.ai/v1/vehicles/consent",h.calls[1].url)
        assertNull(h.api.selected);assertEquals(other,h.api.vehicles.single().vin)
        assertThrows(PleosException::class.java) { h.api.select(vin) }
    }

    @Test fun routesRedirectsAndMalformedSuccessCannotSendAnUndocumentedRequest() {
        val h=Harness()
        listOf("GET" to "https://evil.invalid", "GET" to "/v1/vehicles/consent?forward=x", "POST" to "/v1/vehicles/$vin/batteries", "POST" to "/v1/vehicles/$vin/charge", "GET" to "/v1/vehicles/../../secret/status").forEach { (m,p) ->
            assertThrows(PleosException::class.java) { h.api.request(m,p) }
        }
        assertTrue(h.calls.isEmpty())
        for (r in listOf(Reply(302,JSONObject(),mapOf("Location" to "https://evil.invalid")), Reply(200,json("""{"data":{"accessToken":"x"}}"""),emptyMap()),ok(json("""{"accessToken":"bad\r\ntoken"}""")))) {
            val f=Harness();f.replies+=r
            assertThrows(PleosException::class.java) { f.api.connect("id","secret") }
            assertFalse(f.api.connected);assertEquals(1,f.calls.size)
        }
    }

    @Test fun refreshChecksConsentAndKeepsSourceTimestampsAndRedactedFields() {
        val h=Harness();h.connect()
        h.replies += ok(vehicles());h.replies += ok(battery())
        h.replies += ok(json("""{"timestamp":"$at","distanceToEmpties":[{"type":"EV","value":"106","unit":"km"}]}"""))
        h.replies += ok(json("""{"timestamp":"$at","location":{"latitude":51.5,"longitude":-0.1,"type":0}}"""))
        h.replies += ok(json("""{"timestamp":"$at","odometer":{"value":1234,"unit":"km"},"ignition":{"status":"off"},"transmission":{"parkingPosition":true}}"""))
        h.replies += ok(json("""{"timestamp":"$at","climateControl":{"status":"off"}}"""))
        val s=h.api.refresh();assertEquals(6,h.calls.size);assertTrue(h.calls.all { it.method=="GET" })
        assertEquals(Instant.parse(at),s.sections.getValue("batteries").observedAt)
        assertEquals("64%",s.sections.getValue("batteries").fields["Battery"])
        assertEquals(106.0,s.sections.getValue("powertrains").distance!!.km!!,.00001)
        assertEquals(Spot(51.5,-.1),s.sections.getValue("locations").location)
        val report=s.redactedSummary()
        listOf(vin,"Private vehicle name","private-id","private-secret","fixture-token","51.5","-0.1","location\"").forEach { assertFalse(report,report.contains(it)) }
        assertTrue(report,report.contains("64%"));assertTrue(report,report.contains(at))
        assertFalse(s.toString().contains(vin))
        assertThrows(PleosException::class.java) { h.api.refresh() };assertEquals(6,h.calls.size)
    }

    @Test fun removedConsentStopsBeforeAnyVehicleReads() {
        val h=Harness();h.connect();h.replies+=ok(vehicles(other))
        assertThrows(PleosException::class.java) { h.api.refresh() }
        assertNull(h.api.selected);assertEquals(1,h.calls.size)
    }

    @Test fun revokedKeyClearsSessionAndTransportDetailsNeverReachErrors() {
        val h=Harness();h.connect();h.replies+=ok(vehicles());h.replies+=Reply(401,json("""{"error":{"message":"private-secret-token","code":"40101"}}"""),emptyMap())
        val e=assertThrows(PleosException::class.java) { h.api.refresh() }
        assertEquals(PleosFailure.AUTH,e.kind);assertEquals("40101",e.code)
        assertFalse(e.message!!.contains("private-secret-token"));assertFalse(h.api.connected);assertNull(h.api.selected);assertTrue(h.api.vehicles.isEmpty())
        val n=Harness();n.failure=java.io.IOException("private-secret https://evil.invalid?token=x")
        val failure=assertThrows(PleosException::class.java) { n.api.connect("id","secret") }
        assertEquals(PleosFailure.NETWORK,failure.kind);assertFalse(failure.message!!.contains("private-secret"));assertFalse(failure.message!!.contains("token="))
    }

    @Test fun partialUnavailableReadsSurviveAndRateLimitStopsTheRemainingReads() {
        val h=Harness();h.connect();h.replies+=ok(vehicles());h.replies+=ok(battery())
        h.replies+=Reply(404,JSONObject(),emptyMap());h.replies+=Reply(403,JSONObject(),emptyMap());h.replies+=ok(JSONObject());h.replies+=ok(JSONObject())
        val first=h.api.refresh();assertTrue(first.sections.getValue("batteries").available)
        assertEquals(PleosFailure.MISSING,first.sections.getValue("powertrains").error);assertEquals(PleosFailure.DENIED,first.sections.getValue("locations").error)
        h.clock+=60_001;h.calls.clear();h.replies+=ok(vehicles());h.replies+=ok(battery());h.replies+=Reply(429,JSONObject(),emptyMap())
        val rate=h.api.refresh();assertEquals(3,h.calls.size)
        assertEquals(PleosFailure.RATE,rate.sections.getValue("powertrains").error)
        assertEquals(PleosFailure.NOT_REQUESTED,rate.sections.getValue("status").error)
        assertThrows(PleosException::class.java) { h.api.refresh() };assertEquals(3,h.calls.size)
    }

    @Test fun malformedVehiclesCannotBecomePathsAndFailureToChangeKeysClearsOldSelection() {
        val h=Harness();h.connect()
        h.replies+=ok(json("""{"vehicles":[{"vin":"$vin"},{"vin":"$vin"},{"vin":"../../secret"},{"vin":"short"},null]}"""))
        assertEquals(1,h.api.listVehicles().size)
        h.replies+=Reply(401,JSONObject(),emptyMap())
        assertThrows(PleosException::class.java) { h.api.connect("new-id","new-secret") }
        assertFalse(h.api.connected);assertNull(h.api.selected);assertTrue(h.api.vehicles.isEmpty())
    }

    @Test fun zeroFalseNullUnknownUnitsAndSourceFreshnessAreNotGuessed() {
        val b=PleosApi.normalize("batteries",json("""{"charge":{"stateOfCharge":0,"charging":false,"remainTime":0,"targetStateOfCharge":{"standard":0,"quick":100}}}"""))
        assertEquals("0%",b.fields["Battery"]);assertEquals("No",b.fields["Charging"]);assertEquals("0 min",b.fields["Reported time remaining"]);assertNull(b.observedAt)
        val invalid=PleosApi.normalize("batteries",json("""{"charge":{"stateOfCharge":null,"charging":"false","remainTime":"12junk","targetStateOfCharge":{"standard":101}}}"""))
        assertNull(invalid.fields["Battery"]);assertNull(invalid.fields["Charging"]);assertNull(invalid.fields["AC target"])
        assertFalse(b.fields.containsKey("Battery capacity"))
        assertNull(PleosApi.sourceTime("2026-12-29T12:00:00"))
        assertEquals("Stale reading",PleosSection(now.minusSeconds(601)).freshness(now));assertEquals("Future timestamp",PleosSection(now.plusSeconds(121)).freshness(now))
        assertEquals(.3048,PleosApi.distance(json("""{"value":1000,"unit":"feet"}""")).km!!,.0000001)
        assertEquals(1.609344,PleosApi.distance(json("""{"value":1,"unit":"mile"}""")).km!!,.0000001)
        assertNull(PleosApi.distance(json("""{"value":10,"unit":"invalid"}""")).km)
        for (type in listOf("1","2","null")) assertNull(PleosApi.normalize("locations",json("""{"location":{"type":$type,"latitude":51.5,"longitude":-0.1}}""")).location)
        assertEquals(Spot(0.0,0.0),PleosApi.normalize("locations",json("""{"location":{"type":0,"latitude":0,"longitude":0}}""")).location)
        val st=PleosApi.normalize("status",json("""{"climateControl":{"temperature":{"value":68,"unit":"F"}},"outsideTemperature":{"value":5,"unit":"bad"}}"""))
        assertEquals("20.0°C",st.fields["Cabin temperature"]);assertNull(st.fields["Outside temperature"])
    }

    @Test fun onlyExplicitRememberStoresAKeyAndReplacingItRemovesThePreviousKey() {
        val store=MemoryStore();val keys=PleosKeys(store)
        keys.prepare("id","secret",false);assertNull(keys.read())
        keys.prepare("id","secret",true);assertEquals("id" to "secret",keys.read())
        keys.prepare("new-id","new-secret",false);assertNull(keys.read())
        keys.prepare("new-id","new-secret",true);keys.forget();assertNull(keys.read())
    }
}
