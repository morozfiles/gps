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
    /** Anchor at 58% of the entire screen, not relative to map padding. */
    fun markerX(viewWidth:Int,panelRight:Int,clearance:Int=0):Int {
        if(viewWidth<=0)return 0
        val safeEdge=(panelRight.coerceIn(0,viewWidth)+
            clearance.coerceAtLeast(0)).coerceAtMost(viewWidth)
        return max((viewWidth*0.58).roundToInt(),safeEdge)
    }
    /** Near the lower edge, with enough room for the arrow itself. */
    fun rightMarkerY(viewHeight:Int,clearance:Int):Int {
        if(viewHeight<=0)return 0
        return min(viewHeight*0.86,(viewHeight-clearance.coerceAtLeast(0)).toDouble())
            .coerceIn(0.0,viewHeight.toDouble()).roundToInt()
    }

    data class Padding(val left:Int,val top:Int,val right:Int,val bottom:Int) {
        fun centerX(width:Int):Int=(width+left-right)/2
        fun centerY(height:Int):Int=(height+top-bottom)/2
    }

    /**
     * Maps SDK centers its camera target within the padded region.
     * Balance the opposing insets around our desired screen anchor.
     * Keep the left inset clear of the HUD and the bottom attribution visible.
     */
    fun drivingPadding(width:Int,height:Int,hudRight:Int,bottomInset:Int,
                       clearance:Int):Padding {
        require(width>0 && height>0)
        val left=hudRight.coerceIn(0,width-1)
        val x=markerX(width,left,clearance).coerceIn(1,width-1)
        val y=rightMarkerY(height,clearance).coerceIn(1,height-1)
        val l=max(left,2*x-width).coerceAtMost(x-1)
        val b=max(bottomInset,height-2*y).coerceIn(0,height-y-1)
        return Padding(l,2*y-height+b,width+l-2*x,b)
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
