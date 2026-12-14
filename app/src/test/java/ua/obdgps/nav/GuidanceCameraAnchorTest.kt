package ua.obdgps.nav

import org.junit.Assert.*
import org.junit.Test

class GuidanceCameraAnchorTest {
    @Test fun carIsLowOnMapWithoutOverlappingFytNotices(){
        val h=720
        val noticesStart=545
        val clearance=65
        val y=GuidanceCameraAnchor.markerY(h,noticesStart,clearance)
        assertTrue(y>h/2)
        assertTrue(y<=noticesStart-clearance)
        assertEquals(480,y)
    }

    @Test fun arrowUsesExtraSpaceWhenNoticeBannerAllows(){
        assertEquals(950,GuidanceCameraAnchor.markerY(1200,1000,50))
        assertEquals(960,GuidanceCameraAnchor.markerY(1200,1150,42))
        assertTrue(GuidanceCameraAnchor.markerY(600,250,42)<=208)
    }

    @Test fun shorterScreenKeepsVehicleAboveNoticeBanner(){
        val y=GuidanceCameraAnchor.markerY(600,425,62)
        assertEquals(363,y)
        assertTrue(y<425-45)
    }

    @Test fun landscapeGuidanceUsesLowerRightMap(){
        assertEquals(920,GuidanceCameraAnchor.panelWidth(2000))
        assertEquals(1160,GuidanceCameraAnchor.markerX(2000,920,88))
        assertEquals(580,GuidanceCameraAnchor.markerX(1000,460,44))
        assertEquals(644,GuidanceCameraAnchor.markerX(1000,600,44))
        assertEquals(1032,GuidanceCameraAnchor.rightMarkerY(1200,84))
        assertEquals(516,GuidanceCameraAnchor.rightMarkerY(600,84))
        assertEquals(0,GuidanceCameraAnchor.markerX(0,0))
    }

    @Test fun sdkPaddingCentersCameraAtDesiredScreenPixel(){
        val p=GuidanceCameraAnchor.drivingPadding(2000,1200,968,24,84)
        assertEquals(1160,p.centerX(2000))
        assertEquals(1032,p.centerY(1200))
        assertEquals(968,p.left)
        assertEquals(24,p.bottom)
        assertTrue(p.right>0 && p.top>0)
        val small=GuidanceCameraAnchor.drivingPadding(1000,600,484,12,42)
        assertEquals(580,small.centerX(1000))
        assertEquals(516,small.centerY(600))
        assertTrue(small.left+small.right<1000)
        assertTrue(small.top+small.bottom<600)
    }

    @Test fun cameraDoesNotMoveWhenVehicleIsAlreadyAtAnchor(){
        val current=RoutingEngine.Point(50.0,30.0)
        val marker=RoutingEngine.Point(50.001,30.001)
        assertEquals(current,GuidanceCameraAnchor.shiftedTarget(
            current,marker,marker))
    }

    @Test fun cameraMovesTowardVehicleDifferenceWithoutJump(){
        val current=RoutingEngine.Point(50.0,30.0)
        val marker=RoutingEngine.Point(50.0,30.003)
        val atAnchor=RoutingEngine.Point(50.0,30.002)
        val shifted=GuidanceCameraAnchor.shiftedTarget(current,marker,atAnchor)
        assertEquals(30.0003,shifted.lon,0.000001)
    }
}
