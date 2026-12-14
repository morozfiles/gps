package ua.obdgps.nav

import kotlin.math.*

/**
 * Keep the driving arrow low on screen, but ABOVE FYT's bottom notification
 * banner. The map projection supplies the geographic camera correction.
 */
internal object GuidanceCameraAnchor {
    fun markerY(viewHeightPx:Int,noticeTopPx:Int,clearancePx:Int):Int {
        if(viewHeightPx<=0)return 0
        val preferred=viewHeightPx*0.80
        val safeLimit=(noticeTopPx-clearancePx.coerceAtLeast(0)).toDouble()
        // A tall notification must not force the marker behind it.
        return min(preferred,safeLimit)
            .coerceIn(0.0,viewHeightPx*0.84).roundToInt()
    }

    /** Left HUD occupies slightly less than half the landscape screen. */
    fun panelWidth(viewWidth:Int):Int=(viewWidth.coerceAtLeast(0)*0.46).roundToInt()
    /** Place the arrow slightly left of center in the unobstructed right-hand area. */
    fun markerX(viewWidth:Int,panelRight:Int):Int {
        if(viewWidth<=0)return 0
        val edge=panelRight.coerceIn(0,viewWidth)
        return (edge+(viewWidth-edge)*0.38).roundToInt()
    }
    /** Near the lower edge, with enough room for the arrow itself. */
    fun rightMarkerY(viewHeight:Int,clearance:Int):Int {
        if(viewHeight<=0)return 0
        return min(viewHeight*0.88,(viewHeight-clearance.coerceAtLeast(0)).toDouble())
            .coerceIn(0.0,viewHeight.toDouble()).roundToInt()
    }

    /** Geographic delta of the camera target toward a fixed marker pixel. */
    fun shiftedTarget(currentTarget:RoutingEngine.Point,
                      marker:RoutingEngine.Point,
                      geoAtDesiredPixel:RoutingEngine.Point,
                      gain:Double=0.30):RoutingEngine.Point {
        val a=gain.coerceIn(0.0,1.0)
        val deltaLat=(marker.lat-geoAtDesiredPixel.lat)*a
        val deltaLon=(((marker.lon-geoAtDesiredPixel.lon+540.0)%360.0)-180.0)*a
        return RoutingEngine.Point(
            (currentTarget.lat+deltaLat).coerceIn(-85.0,85.0),
            ((currentTarget.lon+deltaLon+540.0)%360.0)-180.0)
    }
}
