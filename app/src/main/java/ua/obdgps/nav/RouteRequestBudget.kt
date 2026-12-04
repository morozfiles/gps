package ua.obdgps.nav

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal class RouteQuotaException(message:String):IllegalStateException(message)

/** Google Maps daily and monthly quotas reset at Pacific midnight (DST-aware). */
internal object RouteQuotaClock {
    private val pacific=TimeZone.getTimeZone("America/Los_Angeles")
    fun day(now:Long,zone:TimeZone=pacific):String =
        SimpleDateFormat("yyyy-MM-dd",Locale.US).apply{timeZone=zone}.format(Date(now))
    fun nextReset(now:Long,monthly:Boolean=false):Long =
        Calendar.getInstance(pacific,Locale.US).apply{
            timeInMillis=now
            set(Calendar.HOUR_OF_DAY,0);set(Calendar.MINUTE,0)
            set(Calendar.SECOND,0);set(Calendar.MILLISECOND,0)
            if(monthly){set(Calendar.DAY_OF_MONTH,1);add(Calendar.MONTH,1)}
            else add(Calendar.DAY_OF_MONTH,1)
        }.timeInMillis
    fun display(time:Long):String =
        SimpleDateFormat("dd.MM HH:mm",Locale.getDefault()).format(Date(time))
}

internal data class RouteQuotaSnapshot(val daily:Int,val monthly:Int,
    val cloudBlockedUntil:Long,val now:Long){
    val manualRemaining:Int get()=minOf(
        (TrafficRoutingPolicy.DAILY_CAP-daily).coerceAtLeast(0),
        (TrafficRoutingPolicy.MONTHLY_CAP-monthly).coerceAtLeast(0))
    val automaticRemaining:Int get()=minOf(
        (TrafficRoutingPolicy.AUTOMATIC_DAILY_CAP-daily).coerceAtLeast(0),manualRemaining)
    fun blockedReason(automatic:Boolean):String? = when{
        cloudBlockedUntil>now -> "Google ограничил запросы. Повтор после "+
            RouteQuotaClock.display(cloudBlockedUntil)+". Текущий маршрут сохранён."
        monthly>=TrafficRoutingPolicy.MONTHLY_CAP -> "Месячный лимит маршрутов исчерпан. "+
            "Сброс "+RouteQuotaClock.display(RouteQuotaClock.nextReset(now,true))+"."
        daily>=TrafficRoutingPolicy.DAILY_CAP -> "Суточный лимит маршрутов (150) исчерпан. "+
            "Сброс "+RouteQuotaClock.display(RouteQuotaClock.nextReset(now))+"."
        automatic && automaticRemaining==0 -> "Автоперестроение приостановлено: остаток запросов для ручных маршрутов."
        else -> null
    }
}

/** Persistent local attempt counter; server quota is shared by the entire project. */
internal class RouteRequestBudget(context:Context){
    private val store=context.getSharedPreferences("google_route_request_budget_v1",Context.MODE_PRIVATE)
    private fun read(now:Long):RouteQuotaSnapshot{
        val day=RouteQuotaClock.day(now)
        val month=day.substring(0,7)
        // Preserve earlier UTC counters conservatively during the one-time
        // migration; never grant a fresh budget just because the APK updated.
        if(!store.getBoolean("pacificClock",false)){
            val utc=RouteQuotaClock.day(now,TimeZone.getTimeZone("UTC"))
            val oldDay=store.getString("day",null)
            val oldMonth=store.getString("month",null)
            val d=if(oldDay==day || oldDay==utc)store.getInt("daily",0) else 0
            val m=if(oldMonth==month || oldMonth==utc.substring(0,7))store.getInt("monthly",0) else 0
            store.edit().putBoolean("pacificClock",true).putString("day",day)
                .putString("month",month).putInt("daily",d).putInt("monthly",m).commit()
        }
        val d=if(store.getString("day",null)==day)store.getInt("daily",0) else 0
        val m=if(store.getString("month",null)==month)store.getInt("monthly",0) else 0
        return RouteQuotaSnapshot(d.coerceAtLeast(0),m.coerceAtLeast(0),
            store.getLong("cloudBlockedUntil",0L),now)
    }
    fun snapshot():RouteQuotaSnapshot=synchronized(lock){read(System.currentTimeMillis())}
    fun reserve(automatic:Boolean){
        synchronized(lock){
            val now=System.currentTimeMillis()
            val current=read(now)
            current.blockedReason(automatic)?.let{throw RouteQuotaException(it)}
            val day=RouteQuotaClock.day(now)
            if(!store.edit().putString("day",day).putString("month",day.substring(0,7))
                .putInt("daily",current.daily+1).putInt("monthly",current.monthly+1).commit())
                throw RouteQuotaException("Не удалось сохранить счётчик запросов. Маршрут не запрошен.")
        }
    }
    /** Explicit daily/monthly exhaustion waits for reset. Generic throttling
     * is not assumed to mean daily exhaustion: pause at least five minutes. */
    fun markCloudLimited(body:String,retryAfter:String?):String=synchronized(lock){
        val now=System.currentTimeMillis()
        val info=body.lowercase(Locale.ROOT)
        val daily=info.contains("per day") || info.contains("perday") ||
            info.contains("daily") || info.contains("1/d/{project}") ||
            info.contains("requests/day") || info.contains("requests_per_day")
        val monthly=info.contains("per month") || info.contains("permonth") ||
            info.contains("monthly") || info.contains("1/mo/{project}")
        val retrySeconds=retryAfter?.trim()?.toLongOrNull()?.coerceIn(0L,86400L)
        val until=when{
            monthly->RouteQuotaClock.nextReset(now,true)
            daily->RouteQuotaClock.nextReset(now)
            else->maxOf(now+300_000L,now+(retrySeconds?:0L)*1000L)
        }
        store.edit().putLong("cloudBlockedUntil",maxOf(until,
            store.getLong("cloudBlockedUntil",0L))).commit()
        read(now).blockedReason(false)?:"Google временно ограничил запросы."
    }
    companion object {private val lock=Any()}
}
