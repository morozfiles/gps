package ua.obdgps.nav

/** Camera-only hysteresis for noisy GNSS; DR/OBD does not use this filter. */
internal class GpsCameraStability {
    private var moving=false
    private var correcting=false
    fun reset(){moving=false;correcting=false}
    fun updateSpeed(speed:Double?):Boolean{
        val v=speed?.takeIf{it.isFinite()}?:0.0
        moving=if(moving)v>2.5 else v>=5.0
        return moving
    }
    fun needsCorrection(errorPx:Int,pixelsPerDp:Int):Boolean{
        val scale=pixelsPerDp.coerceAtLeast(1)
        val enter=(if(moving)7 else 14)*scale
        val exit=(if(moving)3 else 5)*scale
        correcting=if(correcting)errorPx>exit else errorPx>enter
        return correcting
    }
}
