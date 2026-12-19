package ua.obdgps.nav

/** Only display measurements from a currently trusted, fresh source. */
internal data class SpeedDisplay(val kmh:Double?,val source:String) {
    val available:Boolean get()=kmh!=null
}

internal object NavigationSpeedSelector {
    fun choose(drActive:Boolean,gpsTrusted:Boolean,
               freshGpsKmh:Double?,freshObdKmh:Double?,fyt:Boolean=false):SpeedDisplay {
        val gps=freshGpsKmh?.takeIf {it.isFinite() && it in 0.0..180.0}
        val obd=freshObdKmh?.takeIf {it.isFinite() && it in 0.0..180.0}
        return when {
            FytGpsFailover.speedMissingWhileMoving(gps,obd,fyt) -> SpeedDisplay(obd,"OBD")
            drActive && obd!=null -> SpeedDisplay(obd,"OBD")
            !drActive && gpsTrusted && gps!=null -> SpeedDisplay(gps,"GPS")
            obd!=null -> SpeedDisplay(obd,"OBD")
            gpsTrusted && gps!=null -> SpeedDisplay(gps,"GPS")
            else -> SpeedDisplay(null,"НЕТ ДАННЫХ")
        }
    }
}

/** FYT: no debounce when fresh OBD confirms motion and GNSS has no usable speed.
 * Silence is detected from the last actual accepted fix, not the UI republish.
 */
internal object FytGpsFailover {
    const val GPS_TIMEOUT_MS=2500L
    const val STATIONARY_TIMEOUT_MS=8000L
    const val STATIONARY_MAX_KMH=2.5
    fun stationary(obd:Double?):Boolean =
        obd!=null && obd.isFinite() && obd in 0.0..STATIONARY_MAX_KMH
    fun timeoutMs(obd:Double?,fyt:Boolean):Long =
        when {
            fyt && stationary(obd) -> STATIONARY_TIMEOUT_MS
            moving(obd,fyt) && fyt -> 1200L
            else -> GPS_TIMEOUT_MS
        }
    private fun moving(obd:Double?,fyt:Boolean):Boolean =
        obd!=null && obd.isFinite() && obd>(if(fyt)STATIONARY_MAX_KMH else 0.0) && obd<=180.0
    fun speedMissingWhileMoving(gps:Double?,obd:Double?,fyt:Boolean=false):Boolean =
        moving(obd,fyt) && (gps==null || !gps.isFinite() || gps<=0.0 || (fyt && gps<1.5) || gps>180.0)

    fun shouldUseObd(gps:Double?,obd:Double?,acceptedFixAgeMs:Long,fyt:Boolean=false):Boolean =
        moving(obd,fyt) && (speedMissingWhileMoving(gps,obd,fyt) ||
                acceptedFixAgeMs !in 0L..timeoutMs(obd,fyt))
    // Ordinary recovery near a known accepted fix needs fewer samples than
    // re-acquisition after an actual suspicious geographic jump.
    fun returnSamples(fyt:Boolean)=if(fyt)1 else 5
    fun returnWindowMs(fyt:Boolean)=if(fyt)0L else 5000L
}

/** Monotonic OBD and gyro history on the navigation main looper.
 * Each sample describes motion from its timestamp up to the next sample.
 * Never integrate a new speed backwards over a stop, sleep or disconnect. */
internal class FytMotionHistory {
    private data class Reading(val at:Long,val speed:Double,val yaw:Double,val until:Long)
    private val points=java.util.ArrayDeque<Reading>()
    fun clear()=points.clear()
    fun record(now:Long,kmh:Double?,speedAt:Long,yaw:Double) {
        val last=points.peekLast()
        if(last!=null && (now<last.at || now-last.at>3500L))clear()
        if(points.peekLast()?.at==now)points.removeLast()
        val valid=kmh!=null && kmh in 0.0..180.0 &&
            speedAt>0 && now-speedAt in 0L..3500L
        points.addLast(Reading(now,if(valid)kmh!! else 0.0,yaw,
            if(valid)speedAt+3500L else now))
        while(points.size>400 || now-points.first.at>31000L)points.removeFirst()
    }

    // Replay only the interval after the trusted measurement. Split long
    // segments so DeadReckoner keeps its normal integration bounds.
    fun advance(from:Long,to:Long,dr:DeadReckoner?=null,reverse:Boolean=false):Double {
        if(from<=0 || to<=from || to-from>30000L)return 0.0
        var meters=0.0
        var previous:Reading?=null
        for(b in points){
            val a=previous
            previous=b
            if(a==null || b.at<=from || a.at>=to)continue
            val begin=maxOf(a.at,from)
            val end=minOf(b.at,to,a.until)
            if(end<=begin || a.speed<=0.0)continue
            val seconds=(end-begin)/1000.0
            meters+=a.speed*seconds/3.6
            if(dr!=null){
                val delta=(b.yaw-a.yaw).takeIf{it.isFinite() && kotlin.math.abs(it)<=120.0}?:0.0
                val rate=-Math.toRadians(delta)*1000.0/(b.at-a.at)
                val count=((end-begin+99)/100).toInt()
                val dt=seconds/count
                repeat(count){
                    dr.turn(rate,dt/2)
                    dr.move(a.speed,dt,reverse)
                    dr.turn(rate,dt/2)
                }
            }
        }
        return meters
    }
    companion object {
        // A constant speed is normal on a straight road. It is the lack of
        // actual displacement despite wheel travel that identifies a stuck fix.
        fun frozen(shift:Double,travel:Double,age:Long):Boolean =
            age>=200 && ((shift<0.35 && travel>=0.7) ||
                (travel>=4.0 && shift<minOf(2.5,travel*0.18)))
        fun mismatch(gps:Double?,obd:Double):Boolean =
            gps!=null && obd>=7.0 && kotlin.math.abs(gps-obd)>maxOf(18.0,obd*0.50)
    }
}
