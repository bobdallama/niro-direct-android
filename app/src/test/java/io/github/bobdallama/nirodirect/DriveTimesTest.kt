package io.github.bobdallama.nirodirect

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class DriveTimesTest {
    private val now = Instant.parse("2026-12-30T12:00:00Z")
    private val event = CalEvent(42, 3, "Appointment", now.plusSeconds(7200), "100 Example Street, Sample City 12345")
    private class Memory : Store {
        val values = mutableMapOf<String, String>()
        override fun get(key: String) = values[key]
        override fun set(key: String, value: String?) { if (value == null) values.remove(key) else values[key] = value }
        override fun clear() = values.clear()
    }
    private fun place(lon: Double = -84.39, lat: Double = 33.75, label: String = "100 Example St, Sample City", specific: Boolean = true) = JSONObject()
        .put("geometry", JSONObject().put("coordinates", JSONArray(listOf(lon, lat))))
        .put("properties", JSONObject().put("name", label).put("street", if (specific) "Example Street" else "").put("housenumber", "100").put("city", "Sample City"))
    private fun geocode(vararg p: JSONObject) = JSONObject().put("features", JSONArray(p.toList()))
    private val duration get() = JSONObject().put("routes", JSONArray().put(JSONObject().put("summary", JSONObject().put("duration", 1501))))
    private fun good(count: (() -> Unit)? = null, before: (() -> Unit)? = null) = OrsRoutes(Transport { url, method, headers, body ->
        count?.invoke(); assertEquals("personal-test-key", headers["Authorization"]); assertFalse(url.contains("personal-test-key"))
        before?.invoke()
        if (method == "GET") { assertTrue(url.startsWith("https://api.heigit.org/photon/v1/api?q=")); Reply(200, geocode(place()), emptyMap()) }
        else { assertEquals(OrsRoutes.DIRECTIONS, url); val xy = JSONObject(body!!).getJSONArray("coordinates").getJSONArray(0); assertEquals(-84.39, xy.getDouble(0), .00001); assertEquals(33.75, xy.getDouble(1), .00001); Reply(200, duration, emptyMap()) }
    })
    @Test fun routeUsesCurrentEndpointPrivateHeaderAndCeilingMinutes() {
        val ors = good(); val p = ors.place(event.address, "personal-test-key")
        assertEquals(26, ors.route(p, p, "personal-test-key", now).minutes)
    }
    @Test fun fixedOffsetAndExpiredOrFutureEstimatesNeverPretendToBeDrivingTime() {
        val h = Preheat(on = true, calendar = true, travel = 30)
        fun due(e: DriveEstimate?) = h.dues(listOf(event), 10, now, now.plusSeconds(10800), ZoneId.of("UTC"), e?.let { mapOf(event.key to it) }.orEmpty()).single()
        val estimate = DriveEstimate(26, now, "Start", "Finish", confirmed = true)
        assertEquals(event.begin.minusSeconds(26*60), due(estimate).leave)
        assertEquals(event.begin.minusSeconds(36*60), due(estimate).start)
        assertNotNull(due(estimate).drive)
        for (e in listOf(null, estimate.copy(checked = now.minusSeconds(86400)), estimate.copy(checked = now.plusSeconds(1)))) {
            assertEquals(event.begin.minusSeconds(30*60), due(e).leave); assertNull(due(e).drive)
        }
        assertTrue(h.copy(calendarsOff = setOf(3)).dues(listOf(event), 10, now, now.plusSeconds(10800)).isEmpty())
    }
    @Test fun unconfirmedRouteUsesFixedOffsetUntilOwnerConfirmsMatchedAddresses() {
        val store = Memory(); val c = DriveCache(store); c.save("personal-test-key", event.address)
        c.refresh(listOf(event), "A", now, good())
        val pending = c.estimates(listOf(event), "A", now).getValue(event.key)
        assertFalse(pending.confirmed)
        val h = Preheat(on=true,calendar=true)
        val due = h.dues(listOf(event),10,now,now.plusSeconds(10800), estimates=mapOf(event.key to pending)).single()
        assertEquals(event.begin.minusSeconds(1800),due.leave)
        assertFalse(c.confirm(listOf(event),"A",event.key,"wrong token",now))
        assertFalse(c.confirm(listOf(event.copy(address="Changed address")),"A",event.key,pending.routeToken,now))
        assertTrue(c.confirm(listOf(event),"A",event.key,pending.routeToken,now))
        val approved = c.estimates(listOf(event),"A",now)
        assertTrue(approved.getValue(event.key).confirmed)
        assertEquals(event.begin.minusSeconds(1560),h.dues(listOf(event),10,now,now.plusSeconds(10800),estimates=approved).single().leave)
        c.refresh(listOf(event),"A",now.plusSeconds(86401),good())
        assertTrue(c.estimates(listOf(event),"A",now.plusSeconds(86401)).getValue(event.key).confirmed)
    }
    @Test fun estimateExpiresExactlyAtTwentyFourHours() {
        val e = DriveEstimate(26, now, "Start", "End")
        assertTrue(e.fresh(now.plusSeconds(86399))); assertFalse(e.fresh(now.plusSeconds(86400))); assertFalse(e.copy(minutes=0).fresh(now))
    }
    @Test fun cacheReusesFreshResultsAndInvalidatesEditsScopeAndSetup() {
        val store = Memory(); val c = DriveCache(store); c.save("personal-test-key", event.address)
        var calls = 0; val ors = good({calls++})
        c.refresh(listOf(event), "car-account-A", now, ors); assertEquals(3, calls)
        c.refresh(listOf(event), "car-account-A", now.plusSeconds(120), ors); assertEquals(3, calls)
        assertEquals(26, c.estimates(listOf(event), "car-account-A", now).getValue(event.key).minutes)
        assertTrue(c.estimates(listOf(event.copy(address="200 Other Road")), "car-account-A", now).isEmpty())
        assertTrue(c.estimates(listOf(event.copy(begin=event.begin.plusSeconds(60))), "car-account-A", now).isEmpty())
        assertTrue(c.estimates(listOf(event.copy(calendar=8)), "car-account-A", now).isEmpty())
        assertTrue(c.estimates(listOf(event), "car-account-B", now).isEmpty())
        c.save("", "200 New Start Street"); assertTrue(c.estimates(listOf(event), "car-account-A", now).isEmpty())
        c.clear(); assertTrue(store.values.isEmpty()); assertFalse(c.view().enabled)
    }
    @Test fun switchOrRemovalDuringRequestCannotSaveOrContinueRouting() {
        for (remove in listOf(false, true)) {
            val store = Memory(); val c = DriveCache(store); c.save("personal-test-key", event.address)
            var active = true; var calls = 0
            c.refresh(listOf(event), "A", now, good({calls++}) { if(remove) c.clear() else active=false }, {active})
            assertEquals(1,calls); assertTrue(c.estimates(listOf(event),"A",now).isEmpty())
            if(remove) assertTrue(store.values.isEmpty())
        }
    }
    @Test fun emptyCalendarMakesNoRequestsAndBatchIsLimited() {
        val c = DriveCache(Memory()); c.save("personal-test-key", event.address)
        var calls = 0; val ors = good({calls++})
        c.refresh(emptyList(), "A", now, ors); assertEquals(0, calls)
        val events = (1L..15L).map { event.copy(id=it) }
        c.refresh(events, "A", now, ors); assertEquals(17, calls); assertEquals(8,c.estimates(events,"A",now).size)
    }
    @Test fun failedKeyQuotaAndNetworkAreSanitizedAndStopBatch() {
        for (status in listOf(401,403,429,503)) {
            val c = DriveCache(Memory()); c.save("personal-test-key", event.address); var calls=0
            val msg=c.refresh(listOf(event,event.copy(id=5)), "A", now, OrsRoutes(Transport {_,_,_,_->calls++;Reply(status,JSONObject().put("message","PRIVATE_SECRET_ADDRESS"),emptyMap())}))
            assertEquals(1,calls); assertFalse(msg.contains("PRIVATE")); assertTrue(c.estimates(listOf(event),"A",now).isEmpty())
            c.refresh(listOf(event),"A",now.plusSeconds(10),good({calls++})); assertEquals(1,calls)
        }
        val ors=OrsRoutes(Transport {_,_,_,_->throw java.io.IOException("PRIVATE_URL_WITH_SECRET")})
        try { ors.place("Private start", "personal-test-key"); fail() } catch(p:RouteProblem) { assertFalse(p.message!!.contains("PRIVATE")) }
    }
    @Test fun ambiguousCentroidAndInvalidCoordinatesAreRejected() {
        val invalid = listOf(geocode(), geocode(place(specific=false)), geocode(place(lat=100.0)), geocode(place(),place(lon=-85.0)))
        for (json in invalid) {
            val ors=OrsRoutes(Transport {_,_,_,_->Reply(200,json,emptyMap())})
            try { ors.place(event.address,"personal-test-key"); fail("bad address accepted") } catch(_:RouteProblem) {}
        }
    }
    @Test fun invalidDurationsAndNoRoutesAreRejected() {
        val p=OrsRoutes.Place(Spot(33.75,-84.39),"Place")
        for (seconds in listOf(-1.0,0.0,43201.0)) {
            val json=JSONObject().put("routes",JSONArray().put(JSONObject().put("summary",JSONObject().put("duration",seconds))))
            try { OrsRoutes(Transport {_,_,_,_->Reply(200,json,emptyMap())}).route(p,p,"key",now); fail() } catch(_:RouteProblem) {}
        }
        try { OrsRoutes(Transport {_,_,_,_->Reply(200,JSONObject(),emptyMap())}).route(p,p,"key",now); fail() } catch(_:RouteProblem) {}
    }
}
