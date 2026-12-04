package ua.obdgps.nav

import org.junit.Assert.*
import org.junit.Test

class TrafficRoutingPolicyTest {
    @Test fun reserveManualRequestsAndCapMonthlyUsage(){
        assertTrue(TrafficRoutingPolicy.allowed(79,2999,true))
        assertFalse(TrafficRoutingPolicy.allowed(80,100,true))
        assertTrue(TrafficRoutingPolicy.allowed(80,100,false))
        assertFalse(TrafficRoutingPolicy.allowed(100,100,false))
        assertFalse(TrafficRoutingPolicy.allowed(0,3000,false))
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
