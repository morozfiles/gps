package ua.obdgps.nav

import kotlin.math.exp

/**
 * GPS-only, critically damped display correction. A new satellite target
 * changes acceleration, not displayed position or velocity instantaneously.
 * The two cascaded stages are integrated together on the animation clock.
 * No fixed standstill position and no writes to GNSS, route or OBD state.
 */
internal class GpsDisplaySmoother {
    private class Axis(initial:Double) {
        private var first=initial
        var value=initial
            private set
        fun step(target:Double,seconds:Double,tau:Double):Double{
            val t=seconds.coerceIn(0.0,0.10)/tau
            val e=exp(-t)
            value=target+(value-target+(first-target)*t)*e
            first=target+(first-target)*e
            return value
        }
    }
    private var alongAxis:Axis?=null
    private var latAxis:Axis?=null
    private var lonAxis:Axis?=null
    fun reset(){alongAxis=null;latAxis=null;lonAxis=null}

    // Continuous response across crawling speeds, so GPS speed noise
    // cannot toggle between two abrupt position modes.
    private fun tau(speed:Double?):Double {
        val moving=((speed?.takeIf{it.isFinite()}?:0.0)/8.0).coerceIn(0.0,1.0)
        return 0.42-0.25*moving
    }

    fun along(current:Double,target:Double,seconds:Double,speed:Double?):Double{
        if(alongAxis==null){
            reset()
            alongAxis=Axis(current)
        }
        return alongAxis!!.step(target,seconds,tau(speed))
    }

    fun point(current:RoutingEngine.Point,target:RoutingEngine.Point,
              seconds:Double,speed:Double?):RoutingEngine.Point{
        if(latAxis==null || lonAxis==null){
            reset()
            latAxis=Axis(current.lat)
            lonAxis=Axis(current.lon)
        }
        val lon=lonAxis!!
        val unwrapped=lon.value+(((target.lon-lon.value+540.0)%360.0)-180.0)
        val response=tau(speed)
        return RoutingEngine.Point(latAxis!!.step(target.lat,seconds,response),
            ((lon.step(unwrapped,seconds,response)+540.0)%360.0)-180.0)
    }
}
