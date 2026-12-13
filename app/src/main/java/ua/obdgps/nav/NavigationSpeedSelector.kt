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
        if(fyt && stationary(obd))STATIONARY_TIMEOUT_MS else GPS_TIMEOUT_MS
    private fun moving(obd:Double?,fyt:Boolean):Boolean =
        obd!=null && obd.isFinite() && obd>(if(fyt)STATIONARY_MAX_KMH else 0.0) && obd<=180.0
    fun speedMissingWhileMoving(gps:Double?,obd:Double?,fyt:Boolean=false):Boolean =
        moving(obd,fyt) && (gps==null || !gps.isFinite() || gps<=0.0 || gps>180.0)

    fun shouldUseObd(gps:Double?,obd:Double?,acceptedFixAgeMs:Long,fyt:Boolean=false):Boolean =
        moving(obd,fyt) && (speedMissingWhileMoving(gps,obd,fyt) ||
                acceptedFixAgeMs !in 0L..timeoutMs(obd,fyt))
    // Ordinary recovery near a known accepted fix needs fewer samples than
    // re-acquisition after an actual suspicious geographic jump.
    fun returnSamples(fyt:Boolean)=if(fyt)3 else 5
    fun returnWindowMs(fyt:Boolean)=if(fyt)2000L else 5000L
}
