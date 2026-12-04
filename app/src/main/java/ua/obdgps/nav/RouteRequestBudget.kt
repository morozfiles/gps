package ua.obdgps.nav

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Per-install persistent request cap; cloud quota is still the global cap. */
internal class RouteRequestBudget(context:Context){
    private val store=context.getSharedPreferences("google_route_request_budget_v1",Context.MODE_PRIVATE)
    fun reserve(automatic:Boolean):Boolean=synchronized(lock){
        val clock=SimpleDateFormat("yyyy-MM-dd",Locale.US).apply{
            timeZone=TimeZone.getTimeZone("UTC")
        }
        val day=clock.format(Date())
        val month=day.substring(0,7)
        val daily=if(store.getString("day",null)==day)store.getInt("daily",0) else 0
        val monthly=if(store.getString("month",null)==month)store.getInt("monthly",0) else 0
        if(!TrafficRoutingPolicy.allowed(daily,monthly,automatic))return@synchronized false
        store.edit().putString("day",day).putString("month",month)
            .putInt("daily",daily+1).putInt("monthly",monthly+1).commit()
    }
    companion object {private val lock=Any()}
}
