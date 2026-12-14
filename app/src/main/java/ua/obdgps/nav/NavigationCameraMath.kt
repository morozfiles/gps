package ua.obdgps.nav

import kotlin.math.*

/**
 * Camera-only helpers for Google map guidance. These functions must never
 * alter the raw GNSS fix, network observations, or inertial state.
 */
internal object NavigationCameraMath {
    fun normalizeBearing(degrees:Double):Double =
        ((degrees%360.0)+360.0)%360.0

    fun smoothBearing(previous:Double?,heading:Double?,stepDegrees:Double=35.0):Double? {
        if(heading==null || !heading.isFinite())return previous
        if(previous==null || !previous.isFinite())return normalizeBearing(heading)
        val delta=((heading-previous+540.0)%360.0)-180.0
        return normalizeBearing(previous+delta.coerceIn(-stepDegrees,stepDegrees))
    }

    fun zoom(speedKmh:Double?,turnMeters:Double?,fyt:Boolean=false):Float {
        val speed=(speedKmh?:0.0).takeIf{it.isFinite()}?.coerceIn(0.0,180.0)?:0.0
        // FYT: keep roads readable throughout the urban speed range.
        // Only approach the existing highway scale near 100 km/h.
        // The live camera already interpolates zoom over time.
        val normal=if(fyt)when {
            speed<8.0 -> 18.2
            speed<30.0 -> 18.2-(speed-8.0)/22.0*0.08
            speed<60.0 -> 18.12-(speed-30.0)/30.0*0.07
            speed<80.0 -> 18.05-(speed-60.0)/20.0*0.15
            speed<90.0 -> 17.9-(speed-80.0)/10.0*0.35
            speed<100.0 -> 17.55-(speed-90.0)/10.0*0.65
            else -> 16.9-(speed-100.0)/80.0*0.35
        }else when {
            speed<8.0 -> 17.85
            speed<30.0 -> 17.85-(speed-8.0)/22.0*0.10
            speed<60.0 -> 17.75-(speed-30.0)/30.0*0.35
            speed<100.0 -> 17.4-(speed-60.0)/40.0*0.5
            else -> 16.9-(speed-100.0)/80.0*0.35
        }
        val turnBoost=if(turnMeters!=null && turnMeters.isFinite() &&
            turnMeters in 0.0..250.0 && speed>=10.0) {
            0.55*(1.0-turnMeters/250.0)*((speed-10.0)/25.0).coerceIn(0.0,1.0)
        }else 0.0
        return (normal+turnBoost).coerceIn(16.55,18.8).toFloat()
    }

    fun tilt(speedKmh:Double?,fyt:Boolean=false):Float {
        val speed=(speedKmh?:0.0).takeIf{it.isFinite()}?.coerceIn(0.0,180.0)?:0.0
        // FYT: overhead overview in traffic and at a stop. Blend smoothly
        // into the existing perspective by 40 km/h, with no threshold jump.
        if(fyt){
            val normal=64.0+speed.coerceAtMost(80.0)/80.0*3.5
            val t=((speed-5.0)/35.0).coerceIn(0.0,1.0)
            val blend=t*t*(3.0-2.0*t)
            return (26.0+(normal-26.0)*blend).toFloat()
        }
        // Original phone profile.
        // Maps SDK caps the effective tilt according to zoom and renderer.
        val angle=when {
            speed<8.0 -> 42.0+speed/8.0*9.0
            speed<60.0 -> 51.0+(speed-8.0)/52.0*15.0
            else -> 66.0+(speed-60.0)/120.0*1.0
        }
        return angle.coerceIn(42.0,67.0).toFloat()
    }

    fun lookAheadMeters(speedKmh:Double?):Double {
        val speed=(speedKmh?:0.0).takeIf{it.isFinite()}?.coerceIn(0.0,180.0)?:0.0
        // With the steeper camera angle, bias the view farther down the road.
        return (28.0+speed/3.6*3.65).coerceIn(28.0,196.0)
    }

    /** Find a point forward on the *selected* route, never on arbitrary roads. */
    fun routeLookAhead(route:List<RoutingEngine.Point>,segmentIndex:Int,
                       position:RoutingEngine.Point,distanceMeters:Double):RoutingEngine.Point {
        if(route.size<2)return position
        var remaining=distanceMeters.coerceIn(0.0,250.0)
        var previous=position
        val from=segmentIndex.coerceIn(0,route.size-2)
        for(i in from+1 until route.size) {
            val next=route[i]
            val leg=RoutingEngine.meters(previous,next)
            if(leg>0.01) {
                if(leg>=remaining) {
                    val fraction=(remaining/leg).coerceIn(0.0,1.0)
                    return RoutingEngine.Point(previous.lat+(next.lat-previous.lat)*fraction,
                        previous.lon+(next.lon-previous.lon)*fraction)
                }
                remaining-=leg
            }
            previous=next
        }
        return route.last()
    }
}
