package ua.obdgps.nav

import android.content.Context
import android.content.pm.PackageManager
import java.security.MessageDigest
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.*

/** Official Google Routes API client. */
internal class GoogleRouteClient(private val context: Context) {
    private val signingFingerprint by lazy {
        val info = context.packageManager.getPackageInfo(
            context.packageName, PackageManager.GET_SIGNING_CERTIFICATES
        )
        val signer = requireNotNull(info.signingInfo?.apkContentsSigners?.singleOrNull()) {
            "Не удалось определить сертификат подписи APK"
        }
        MessageDigest.getInstance("SHA-1").digest(signer.toByteArray())
            .joinToString("") { "%02X".format(it) }
    }
    private val background=Executors.newSingleThreadExecutor()
    private val main=Handler(Looper.getMainLooper())
    private val prefs=NavigatorPrefs(context)
    private val budget=RouteRequestBudget(context)
    fun request(from:RoutingEngine.Point,to:RoutingEngine.Point,
                done:(Result<RoutingEngine.Route>)->Unit) {
        background.execute {
            val result=runCatching { fetch(from,to) }
            main.post { done(result) }
        }
    }
    fun requestAlternatives(from:RoutingEngine.Point,to:RoutingEngine.Point,
                automatic:Boolean=false,
                done:(Result<List<RoutingEngine.Route>>)->Unit) {
        background.execute {
            val result=runCatching { fetchAll(from,to,automatic) }
            main.post { done(result) }
        }
    }
    private fun fetch(a:RoutingEngine.Point,b:RoutingEngine.Point):RoutingEngine.Route =
        fetchAll(a,b).first()

    private fun fetchAll(a:RoutingEngine.Point,b:RoutingEngine.Point,
                         automatic:Boolean=false):List<RoutingEngine.Route> {
        val traffic=BuildConfig.FYT7870_HEAD_UNIT && prefs.trafficEnabled
        val key=BuildConfig.GOOGLE_ROUTES_KEY
        require(key.isNotBlank()){"Не задан GOOGLE_ROUTES_API_KEY"}
        if(BuildConfig.FYT7870_HEAD_UNIT)budget.reserve(automatic)
        fun location(p:RoutingEngine.Point)=JSONObject().put("location",
            JSONObject().put("latLng",JSONObject()
                .put("latitude",p.lat).put("longitude",p.lon)))
        val body=JSONObject().put("origin",location(a)).put("destination",location(b))
            .put("travelMode","DRIVE").put("routingPreference",
                if(traffic)"TRAFFIC_AWARE_OPTIMAL" else "TRAFFIC_UNAWARE")
            .put("computeAlternativeRoutes",true)
            .put("languageCode","ru-RU")
        if(traffic)body.put("trafficModel","BEST_GUESS")
        val c=URL("https://routes.googleapis.com/directions/v2:computeRoutes")
            .openConnection() as HttpURLConnection
        c.requestMethod="POST";c.connectTimeout=10000;c.readTimeout=20000;c.doOutput=true
        c.setRequestProperty("Content-Type","application/json")
        c.instanceFollowRedirects = false
        c.setRequestProperty("X-Android-Package", context.packageName)
        c.setRequestProperty("X-Android-Cert", signingFingerprint)
        c.setRequestProperty("X-Goog-Api-Key",key)
        c.setRequestProperty("X-Goog-FieldMask","routes.distanceMeters,routes.duration,"+
            "routes.polyline.encodedPolyline,routes.legs.steps.navigationInstruction,"+
            "routes.legs.steps.polyline.encodedPolyline"+
            (if(traffic)",routes.staticDuration" else ""))
        return try {
            c.outputStream.use{it.write(body.toString().toByteArray(Charsets.UTF_8))}
            val response=(if(c.responseCode in 200..299)c.inputStream else c.errorStream)
                ?.bufferedReader()?.use{it.readText().take(2000000)}?:""
            val code=c.responseCode
            val quotaError=code==429 || ((code==403 || code==400) &&
                (response.contains("RESOURCE_EXHAUSTED",true) ||
                 response.contains("RATE_LIMIT_EXCEEDED",true) ||
                 response.contains("quotaExceeded",true) ||
                 response.contains("rateLimitExceeded",true) ||
                 response.contains("QUOTA_EXCEEDED",true)))
            if(quotaError && BuildConfig.FYT7870_HEAD_UNIT)
                throw RouteQuotaException(budget.markCloudLimited(response,c.getHeaderField("Retry-After")))
            if(code !in 200..299)
                error("Google Routes HTTP "+code+": "+response.take(150))
            val all=JSONObject(response).getJSONArray("routes")
            require(all.length()>0){"Google не вернул маршрутов"}
            (0 until all.length()).map { ri ->
            val r=all.getJSONObject(ri)
            val points=decode(r.getJSONObject("polyline").getString("encodedPolyline"))
            require(points.size>=2){"Маршрут Google пуст"}
            val turns=ArrayList<RoutingEngine.Turn>()
            var minIndex=0
            val legs=r.optJSONArray("legs")
            if(legs!=null)for(li in 0 until legs.length()){
                val steps=legs.getJSONObject(li).optJSONArray("steps")?:continue
                for(si in 0 until steps.length()) {
                    val step=steps.getJSONObject(si)
                    val nav=step.optJSONObject("navigationInstruction")?:continue
                    val kind=nav.optString("maneuver")
                    if(kind=="DEPART" || kind=="DESTINATION")continue
                    val first=step.optJSONObject("polyline")
                        ?.optString("encodedPolyline")?.takeIf{it.isNotEmpty()}
                        ?.let{decode(it).firstOrNull()}
                    if(first!=null) {
                        var closest=Double.MAX_VALUE
                        for(i in minIndex until points.size){
                            val d=RoutingEngine.meters(points[i],first)
                            if(d<closest){closest=d;minIndex=i}
                        }
                    }
                    val instruction=nav.optString("instructions","Манёвр")
                        .replace(Regex("<[^>]*>")," ")
                    val type=when {
                        kind.contains("UTURN")->4
                        kind.contains("ROUNDABOUT")->5
                        kind.contains("LEFT")->1
                        kind.contains("RIGHT")->2
                        kind.contains("STRAIGHT")->3
                        else->0
                    }
                    turns.add(RoutingEngine.Turn(minIndex,instruction,instruction,type))
                }
            }
            val seconds=r.optString("duration","0s").removeSuffix("s")
                .toDoubleOrNull()?.roundToInt()?:0
            RoutingEngine.Route(points,turns,
                r.getDouble("distanceMeters")/1000.0,seconds,b,traffic,
                r.optString("staticDuration","").removeSuffix("s")
                    .toDoubleOrNull()?.roundToInt()?.takeIf{it>0})
            }
        } finally {c.disconnect()}
    }
    private fun decode(encoded:String):List<RoutingEngine.Point>{
        var lat=0;var lon=0;var i=0
        fun component():Int{
            var value=0;var shift=0
            while(true){
                require(i<encoded.length && shift<=30){"Некорректная полилиния"}
                val v=encoded[i++].code-63
                require(v>=0)
                value=value or ((v and 31) shl shift)
                shift+=5
                if(v<32)break
            }
            return if(value and 1==1)(value shr 1).inv() else value shr 1
        }
        val result=ArrayList<RoutingEngine.Point>()
        while(i<encoded.length){
            lat+=component();lon+=component()
            result.add(RoutingEngine.Point(lat/1e5,lon/1e5))
            require(result.size<200000){"Слишком длинный маршрут"}
        }
        return result
    }
}