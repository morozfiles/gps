package ua.obdgps.nav

import kotlin.math.*

internal object TrafficRoutingPolicy {
    const val CHECK_INTERVAL_MS=300_000L
    const val OFFER_MAX_MS=30_000L
    const val DAILY_CAP=150
    const val AUTOMATIC_DAILY_CAP=120
    const val MONTHLY_CAP=4650

    fun allowed(dayCount:Int,monthCount:Int,automatic:Boolean):Boolean =
        dayCount<(if(automatic)AUTOMATIC_DAILY_CAP else DAILY_CAP) &&
            monthCount<MONTHLY_CAP

    fun saving(currentSeconds:Int,newSeconds:Int):Int? =
        (currentSeconds-newSeconds).takeIf{currentSeconds>0 && newSeconds>0 && it>180}

    data class Eta(val seconds:Int,val distance:Double,val updatedMs:Long){
        fun remaining(meters:Double):Int =
            if(distance>0.0)(seconds*meters.coerceIn(0.0,distance)/distance).roundToInt()
            else 0
    }

    /** Compare ordered paths rather than just destinations or crossing points. */
    fun samePath(a:List<RoutingEngine.Point>,b:List<RoutingEngine.Point>):Boolean{
        if(a.size<2 || b.size<2)return false
        val la=RouteTurnMatcher.cumulative(a)
        val lb=RouteTurnMatcher.cumulative(b)
        val da=la.last();val db=lb.last()
        if(abs(da-db)>max(65.0,max(da,db)*0.05))return false
        val count=(max(da,db)/70.0).roundToInt().coerceIn(8,240)
        var misses=0
        for(i in 0..count){
            val fraction=i.toDouble()/count
            val pa=RouteTurnMatcher.positionAt(a,la,da*fraction)
            val pb=RouteTurnMatcher.positionAt(b,lb,db*fraction)
            if(RoutingEngine.meters(pa,pb)>65.0)misses++
        }
        return misses<=max(1,(count*0.04).toInt())
    }
}
