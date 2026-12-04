package ua.obdgps.nav

import org.junit.Assert.*
import org.junit.Test

class TrafficRoutingPolicyTest {
    @Test fun reserveManualRequestsAndCapMonthlyUsage(){
        assertTrue(TrafficRoutingPolicy.allowed(119,4649,true))
        assertFalse(TrafficRoutingPolicy.allowed(120,100,true))
        assertTrue(TrafficRoutingPolicy.allowed(120,100,false))
        assertTrue(TrafficRoutingPolicy.allowed(149,4649,false))
        assertFalse(TrafficRoutingPolicy.allowed(150,150,false))
        assertFalse(TrafficRoutingPolicy.allowed(0,4650,false))
        val q=RouteQuotaSnapshot(120,120,0L,1L)
        assertEquals(30,q.manualRemaining)
        assertEquals(0,q.automaticRemaining)
        assertNotNull(q.blockedReason(true))
        assertNull(q.blockedReason(false))
        assertNotNull(RouteQuotaSnapshot(0,0,1000L,1L).blockedReason(false))
    }
    @Test fun pacificResetUsesDaylightSaving(){
        fun utc(s:String):Long=java.text.SimpleDateFormat("yyyy-MM-dd HH:mm",java.util.Locale.US)
            .apply{timeZone=java.util.TimeZone.getTimeZone("UTC")}.parse(s)!!.time
        val winter=utc("2026-12-04 07:30")
        assertEquals("2026-12-03",RouteQuotaClock.day(winter))
        assertEquals(utc("2026-12-04 08:00"),RouteQuotaClock.nextReset(winter))
        val summer=utc("2026-07-01 06:30")
        assertEquals("2026-06-30",RouteQuotaClock.day(summer))
        assertEquals(utc("2026-07-01 07:00"),RouteQuotaClock.nextReset(summer,true))
    }
    @Test fun offerOnlyIfMoreThanThreeMinutesFaster(){
        assertNull(TrafficRoutingPolicy.saving(600,420))
        assertEquals(181,TrafficRoutingPolicy.saving(600,419))
        assertNull(TrafficRoutingPolicy.saving(0,10))
    }
    @Test fun distinguishesDifferentRoadsBetweenSameEndpoints(){
        val a=RoutingEngine.Point(50.0,30.0)
        val b=RoutingEngine.Point(50.0,30.02)
        val direct=listOf(a,b)
        assertTrue(TrafficRoutingPolicy.samePath(direct,listOf(a,RoutingEngine.Point(50.0,30.01),b)))
        assertFalse(TrafficRoutingPolicy.samePath(direct,listOf(a,RoutingEngine.Point(50.005,30.01),b)))
    }
    @Test fun liveEtaDecreasesWithTravelledDistance(){
        assertEquals(300,TrafficRoutingPolicy.Eta(600,10000.0,0).remaining(5000.0))
    }
}
