package ua.obdgps.nav

import org.junit.Assert.*
import org.junit.Test

class NavigationCameraMathTest {
    @Test fun zoomMovesOutWithSpeed() {
        assertTrue(NavigationCameraMath.zoom(0.0,null) >
            NavigationCameraMath.zoom(55.0,null))
        assertTrue(NavigationCameraMath.zoom(55.0,null) >
            NavigationCameraMath.zoom(125.0,null))
    }

    @Test fun fyT60KmhKeepsStreetsCloseAndMoreTilted() {
        assertEquals(17.4f,NavigationCameraMath.zoom(60.0,null),0.02f)
        assertEquals(66.0f,NavigationCameraMath.tilt(60.0),0.1f)
        assertTrue(NavigationCameraMath.lookAheadMeters(60.0)>85.0)
        assertTrue(NavigationCameraMath.tilt(180.0)<=67.0f)
        assertTrue(NavigationCameraMath.zoom(100.0,null)>=16.85f)
        assertTrue(NavigationCameraMath.zoom(180.0,null)>=16.5f)
        assertTrue(NavigationCameraMath.tilt(100.0)>=60.0f)
        assertTrue(NavigationCameraMath.zoom(60.0,35.0)>
            NavigationCameraMath.zoom(60.0,null))
    }

    @Test fun fytCityZoomIsCloserAndContinuous(){
        assertEquals(18.05f,NavigationCameraMath.zoom(60.0,null,true),0.001f)
        assertEquals(18.2f,NavigationCameraMath.zoom(0.0,null,true),0.001f)
        assertEquals(17.9f,NavigationCameraMath.zoom(80.0,null,true),0.001f)
        assertEquals(17.55f,NavigationCameraMath.zoom(90.0,null,true),0.001f)
        assertEquals(17.4f,NavigationCameraMath.zoom(60.0,null),0.001f)
        assertTrue(NavigationCameraMath.zoom(50.0,null,true)>NavigationCameraMath.zoom(50.0,null))
        assertTrue(NavigationCameraMath.zoom(70.0,null,true)>NavigationCameraMath.zoom(70.0,null))
        for(speed in listOf(100.0,180.0))
            assertEquals(NavigationCameraMath.zoom(speed,null),NavigationCameraMath.zoom(speed,null,true),0.001f)
        for(speed in 1..180){
            val prev=NavigationCameraMath.zoom(speed-1.0,null,true)
            val next=NavigationCameraMath.zoom(speed.toDouble(),null,true)
            assertTrue(next<=prev+0.0001f)
            assertTrue(prev-next<0.066f)
            if(speed<=90)assertTrue(next>NavigationCameraMath.zoom(speed.toDouble(),null))
        }
        assertTrue(NavigationCameraMath.zoom(60.0,35.0,true)>NavigationCameraMath.zoom(60.0,null,true))
    }

    @Test fun fytTiltStartsOverheadAndReturnsToNormalPerspective(){
        assertEquals(26f,NavigationCameraMath.tilt(0.0,true),0.01f)
        assertEquals(26f,NavigationCameraMath.tilt(5.0,true),0.01f)
        assertTrue(NavigationCameraMath.tilt(10.0,true)<30f)
        assertTrue(NavigationCameraMath.tilt(20.0,true) in 39f..43f)
        assertEquals(65.75f,NavigationCameraMath.tilt(40.0,true),0.01f)
        assertEquals(66.625f,NavigationCameraMath.tilt(60.0,true),0.01f)
        for(speed in 1..180){
            val previous=NavigationCameraMath.tilt(speed-1.0,true)
            val next=NavigationCameraMath.tilt(speed.toDouble(),true)
            assertTrue(next>=previous)
            assertTrue(next-previous<2.0f)
        }
        assertEquals(67.5f,NavigationCameraMath.tilt(100.0,true),0.01f)
        assertEquals(67.5f,NavigationCameraMath.tilt(180.0,true),0.01f)
        assertEquals(42f,NavigationCameraMath.tilt(0.0),0.01f)
    }
    @Test fun lowSpeedShowsWiderRoadOverview() {
        assertEquals(17.85f,NavigationCameraMath.zoom(0.0,null),0.02f)
        assertTrue(NavigationCameraMath.zoom(15.0,35.0)<18.1f)
    }

    @Test fun approachingTurnBringsCameraCloser() {
        assertTrue(NavigationCameraMath.zoom(55.0,30.0) >
            NavigationCameraMath.zoom(55.0,1000.0))
    }

    @Test fun smoothHeadingCrossesNorthWithoutRotatingBackwards() {
        val x=NavigationCameraMath.smoothBearing(355.0,5.0)
        assertEquals(5.0,x!!,0.01)
        val y=NavigationCameraMath.smoothBearing(5.0,270.0,24.0)
        assertEquals(341.0,y!!,0.01)
    }

    @Test fun routeCameraLooksForwardOnSelectedRoad() {
        val route=listOf(
            RoutingEngine.Point(50.0,30.0),
            RoutingEngine.Point(50.0,30.001),
            RoutingEngine.Point(50.001,30.001))
        val p=NavigationCameraMath.routeLookAhead(route,0,route[0],150.0)
        assertEquals(30.001,p.lon,0.000001)
        assertTrue(p.lat>50.0)
        assertTrue(p.lat<50.001)
    }

    @Test fun lookAheadExpandsAtSpeed() {
        assertTrue(NavigationCameraMath.lookAheadMeters(10.0) <
            NavigationCameraMath.lookAheadMeters(110.0))
    }
}
