package ua.obdgps.nav

import kotlin.math.*

/** Display orientation only; never writes a GPS/OBD fix. */
internal class DepartureHeading {
    var bearing:Double?=null
        private set
    private var startMeters=0.0
    fun begin(heading:Double,along:Double){
        bearing=heading
        startMeters=along
    }
    fun observe(speed:Double?,along:Double){
        if(bearing!=null && (speed?:0.0)>=5.0 && along-startMeters>=3.0)reset()
    }
    fun reset(){bearing=null}
    companion object {
        fun routeBearing(points:List<RoutingEngine.Point>,along:Double):Double {
            if(points.size<2)return 0.0
            val distances=RouteTurnMatcher.cumulative(points)
            val at=along.coerceIn(0.0,distances.last())
            var idx=(0 until points.lastIndex).firstOrNull {
                distances[it+1]>at+0.2 && distances[it+1]-distances[it]>0.2
            } ?: (points.lastIndex-1 downTo 0).firstOrNull {
                distances[it+1]-distances[it]>0.2
            } ?: return 0.0
            val a=points[idx];val b=points[idx+1]
            return (Math.toDegrees(atan2((b.lon-a.lon)*cos(Math.toRadians(a.lat)),
                b.lat-a.lat))+360.0)%360.0
        }
    }
}
