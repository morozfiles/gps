package ua.obdgps.nav
import org.junit.Assert.*
import org.junit.Test
class DepartureHeadingTest {
    @Test fun westAndSouthRoutesFaceForward(){
        val a=RoutingEngine.Point(50.0,30.0)
        assertEquals(270.0,DepartureHeading.routeBearing(listOf(a,a,RoutingEngine.Point(50.0,29.99)),0.0),0.001)
        assertEquals(180.0,DepartureHeading.routeBearing(listOf(a,RoutingEngine.Point(49.99,30.0)),0.0),0.001)
    }
    @Test fun holdAtRestAndReleaseWhenMoving(){
        val h=DepartureHeading()
        h.begin(270.0,10.0)
        h.observe(0.0,13.0)
        assertEquals(270.0,h.bearing!!,0.001)
        h.observe(5.5,11.0)
        assertNotNull(h.bearing)
        h.observe(5.5,14.0)
        assertNull(h.bearing)
    }
}
