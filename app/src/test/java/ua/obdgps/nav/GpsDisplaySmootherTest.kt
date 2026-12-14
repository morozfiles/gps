package ua.obdgps.nav

import org.junit.Assert.*
import org.junit.Test

class GpsDisplaySmootherTest {
    @Test fun parkedCorrectionMovesSmoothlyWithoutFreezing(){
        val f=GpsDisplaySmoother()
        var last=f.along(0.0,4.0,0.033,0.0)
        assertTrue(last>0.0 && last<0.1)
        repeat(120){
            val next=f.along(last,4.0,0.033,0.0)
            assertTrue(next>=last && next<=4.0)
            last=next
        }
        assertEquals(4.0,last,0.01)
    }

    @Test fun movingFixDoesNotCreateAFullStep(){
        val f=GpsDisplaySmoother()
        var last=0.0
        repeat(20){last=f.along(last,10.0,0.033,50.0)}
        val next=f.along(last,20.0,0.033,50.0)
        assertTrue(next>last && next-last<1.0)
        repeat(100){last=f.along(last,20.0,0.033,50.0)}
        assertEquals(20.0,last,0.001)
    }

    @Test fun sourceResetAndCoordinateModeUseCurrentPose(){
        val f=GpsDisplaySmoother()
        f.along(0.0,100.0,0.1,40.0)
        f.reset()
        val a=RoutingEngine.Point(50.0,30.0)
        val b=RoutingEngine.Point(50.0001,30.0001)
        val first=f.point(a,b,0.033,0.0)
        assertTrue(first.lat>a.lat && first.lat<a.lat+0.000002)
        assertTrue(first.lon>a.lon && first.lon<a.lon+0.000002)
        f.reset()
        assertEquals(300.0,f.along(300.0,300.0,0.033,0.0),0.000001)
    }
}
