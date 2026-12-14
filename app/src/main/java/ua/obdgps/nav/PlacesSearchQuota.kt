package ua.obdgps.nav

import android.content.Context
import java.time.Instant
import java.time.ZoneId

/** Separate from Routes quota. Charge a slot before dispatch; never auto-retry. */
internal object PlacesQuotaPeriod {
    fun keys(now:Long):Pair<String,String>{
        val date=Instant.ofEpochMilli(now).atZone(ZoneId.of("America/Los_Angeles")).toLocalDate()
        return date.toString() to date.toString().substring(0,7)
    }
    fun blocked(daily:Int,monthly:Int):String?=when{
        monthly>=3000 -> "Лимит поиска: 3000 запросов в месяц"
        daily>=100 -> "Лимит поиска: 100 запросов в сутки"
        else -> null
    }
}
internal class PlacesSearchQuota(context:Context){
    private val prefs=context.getSharedPreferences("places_text_quota",Context.MODE_PRIVATE)
    @Synchronized fun reserve():String?{
        val (day,month)=PlacesQuotaPeriod.keys(System.currentTimeMillis())
        val daily=if(prefs.getString("day","")==day)prefs.getInt("daily",0) else 0
        val monthly=if(prefs.getString("month","")==month)prefs.getInt("monthly",0) else 0
        PlacesQuotaPeriod.blocked(daily,monthly)?.let{return it}
        val ok=prefs.edit().putString("day",day).putString("month",month)
            .putInt("daily",daily+1).putInt("monthly",monthly+1).commit()
        return if(ok)null else "Не удалось сохранить счётчик поиска"
    }
}
