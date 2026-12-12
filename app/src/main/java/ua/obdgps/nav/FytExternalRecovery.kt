package ua.obdgps.nav

import kotlin.math.*

/** Independent moving-stream verification. No distance to start, DR or
 * route is used as a prerequisite. Mock provenance is not authentication.
 * A consistent spoof can still imitate motion; never trust a single fix.
 */
internal class FytExternalRecovery {
    data class Fix(val lat:Double,val lon:Double,val speed:Double,
                   val accuracy:Double,val at:Long)
    data class Result(val accepted:Boolean,val count:Int,val duration:Long,
                      val required:Long,val reason:String)
    private var previous:Fix?=null
    private var first=0L
    private var count=0
    private var travel=0.0
    private var expected=0.0
    private var allObd=true
    fun reset(){previous=null;first=0;count=0;travel=0.0;expected=0.0;allObd=true}
    private fun distance(a:Fix,b:Fix):Double {
        val p1=Math.toRadians(a.lat);val p2=Math.toRadians(b.lat)
        val dp=p2-p1;val dl=Math.toRadians(b.lon-a.lon)
        val h=(sin(dp/2).pow(2)+cos(p1)*cos(p2)*sin(dl/2).pow(2)).coerceIn(0.0,1.0)
        return 6371000.0*2*asin(sqrt(h))
    }
    fun add(f:Fix,obd:Double?):Result {
        val obdOk=obd!=null && obd.isFinite() && obd in 0.0..180.0
        if(!f.lat.isFinite()||!f.lon.isFinite()||f.lat !in -85.0..85.0||
            f.lon !in -180.0..180.0||f.speed !in 3.0..180.0||
            f.accuracy !in 1.0..50.0||f.at<=0||
            (obdOk && (obd!!<2.5||abs(f.speed-obd)>max(8.0,obd*0.25)))){
            reset();return Result(false,0,0,5000,"скорость/точность")
        }
        val old=previous
        if(old!=null){
            val gap=f.at-old.at
            if(gap<=0)return Result(false,count,(old.at-first).coerceAtLeast(0),if(allObd)5000 else 12000,"повтор старой точки")
            if(gap<400)return Result(false,count,(old.at-first).coerceAtLeast(0),if(allObd)5000 else 12000,"ожидание новой точки")
            val metres=distance(old,f)
            val predicted=(old.speed+f.speed)/7.2*gap/1000.0
            if(gap>3000||metres>predicted+max(25.0,min(65.0,(old.accuracy+f.accuracy)*1.2))){
                reset()
            }else {
                travel+=metres;expected+=predicted
            }
        }
        if(previous==null)first=f.at
        previous=f;count++;allObd=allObd&&obdOk
        val elapsed=f.at-first
        val required=if(allObd)5000L else 12000L
        val minSamples=if(allObd)5 else 9
        // Compare path length, not displacement from the old route/start.
        // Reject frozen coordinates and sequences moving much too quickly.
        val motionOk=expected>0 && travel>=max(5.0,expected*0.45) &&
            travel<=expected*1.8+15.0
        val accepted=elapsed>=required&&count>=minSamples&&motionOk
        return Result(accepted,count,elapsed,required,if(motionOk)"движение согласовано" else "жду перемещения координат")
    }
}
