package ua.obdgps.nav

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.SystemClock
import java.util.UUID

/** Local OBD-only feed. No coordinates, commands, or Bluetooth operations. */
object LpgOdometer {
    private val epoch=UUID.randomUUID().toString()
    private var speed=0.0
    private var stamp=0L
    private var metres=0.0
    private var discontinuities=0L
    @Synchronized fun accept(kmh:Double?, now:Long) {
        if(kmh==null || !kmh.isFinite() || kmh !in 0.0..250.0 || now<=0) {
            invalidate();return
        }
        if(stamp>0) {
            val dt=now-stamp
            if(dt in 1L..3500L) metres+=(speed+kmh)*0.5*dt/3600.0
            else if(dt!=0L) discontinuities++
            if(dt==0L)return
        }
        speed=kmh;stamp=now
    }
    @Synchronized fun invalidate(){
        if(stamp>0)discontinuities++
        stamp=0L;speed=0.0
    }
    @Synchronized fun row(now:Long):Array<Any?> {
        val valid=stamp>0 && now-stamp in 0L..3500L
        return arrayOf(epoch,if(valid) 1 else 0,if(valid) speed else null,stamp,metres,discontinuities)
    }
}

class LpgOdometerProvider:ContentProvider(){
    override fun onCreate()=true
    override fun getType(uri:Uri)="vnd.android.cursor.item/vnd.ua.obdgps.nav.obd"
    override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):Cursor{
        if(callingPackage!="ua.stag.lpgmonitor") throw SecurityException("LPG Monitor only")
        if(uri.path!="/obd" || selection!=null || selectionArgs!=null || sortOrder!=null)throw IllegalArgumentException("Read-only OBD feed")
        return MatrixCursor(arrayOf("epoch","valid","speed_kmh","sample_elapsed_ms","distance_m","discontinuities"),1).apply{
            addRow(LpgOdometer.row(SystemClock.elapsedRealtime()))
        }
    }
    override fun insert(uri:Uri,values:ContentValues?):Uri?=throw UnsupportedOperationException()
    override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?):Int=throw UnsupportedOperationException()
    override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?):Int=throw UnsupportedOperationException()
}
