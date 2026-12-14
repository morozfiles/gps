package ua.obdgps.nav

import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/** Parse a shared Maps destination, not a camera position or a fabricated fix. */
internal object MapsLinkParser {
    data class Target(val query:String,val route:Boolean=false,val partial:Boolean=false)
    private fun decode(s:String)=runCatching{URLDecoder.decode(s,"UTF-8")}.getOrDefault(s)
    private fun params(s:String?)=s.orEmpty().split('&').mapNotNull{
        val n=it.indexOf('=');if(n<1)null else decode(it.substring(0,n)) to decode(it.substring(n+1))
    }.toMap()
    private val coordinate=Regex("""^(-?\d{1,2}(?:\.\d+)?)\s*,\s*(-?\d{1,3}(?:\.\d+)?)(?:\s*\([^)]*\))?$""")
    private fun normalized(s:String?):String? {
        val q=s?.trim()?.takeIf{it.isNotEmpty()}?:return null
        val m=coordinate.matchEntire(q)?:return q.take(1000)
        val a=m.groupValues[1].toDoubleOrNull()?:return null
        val b=m.groupValues[2].toDoubleOrNull()?:return null
        return if(a in -85.0..85.0 && b in -180.0..180.0) "$a,$b" else null
    }
    fun supportedWeb(uri:URI):Boolean {
        if(uri.scheme?.lowercase(Locale.ROOT) !in listOf("https","http") ||
            uri.userInfo!=null || (uri.port!=-1 && uri.port!=443 && uri.port!=80))return false
        val host=uri.host?.lowercase(Locale.ROOT)?:return false
        val path=uri.path.orEmpty()
        return when(host){
            "maps.app.goo.gl" -> true
            "goo.gl" -> path=="/maps" || path.startsWith("/maps/")
            "maps.google.com","maps.google.com.ua" -> true
            "google.com","www.google.com","google.com.ua","www.google.com.ua" ->
                path=="/maps" || path.startsWith("/maps/")
            else -> false
        }
    }
    fun shortLink(uri:URI)=supportedWeb(uri) && uri.host?.lowercase(Locale.ROOT) in listOf("maps.app.goo.gl","goo.gl")
    fun extract(raw:String):String? {
        val direct=raw.trim()
        val candidate=Regex("""(?:https?://[^\s<>]+|geo:[^\s<>]+|google\.navigation:[^\s<>]+)""",RegexOption.IGNORE_CASE)
            .findAll(direct).map{it.value.trimEnd('.',',',';','>')}
            .firstOrNull{v->runCatching{val u=URI(v);supportedWeb(u)||u.scheme in listOf("geo","google.navigation")}.getOrDefault(false)}
        return candidate?:direct.takeIf{v->runCatching{val u=URI(v);supportedWeb(u)||u.scheme in listOf("geo","google.navigation")}.getOrDefault(false)}
    }
    fun parse(raw:String):Target? {
        val uri=runCatching{URI(raw)}.getOrNull()?:return null
        if(uri.scheme=="geo" || uri.scheme=="google.navigation"){
            val body=uri.rawSchemeSpecificPart.orEmpty()
            val q=params(if(body.contains('?'))body.substringAfter('?') else body)
            val value=q["q"]?.let(::normalized)
                ?:if(uri.scheme=="geo")normalized(decode(body.substringBefore('?')))?.takeUnless{it=="0.0,0.0"} else null
            return value?.let{Target(it,uri.scheme=="google.navigation")}
        }
        if(!supportedWeb(uri) || shortLink(uri))return null
        val q=params(uri.rawQuery)
        val parts=uri.rawPath.orEmpty().split('/').filter{it.isNotEmpty()}
        val dir=parts.indexOf("dir")
        if(q.containsKey("destination")||q.containsKey("daddr")||dir>=0){
            val routeParts=if(dir>=0)parts.drop(dir+1).takeWhile{!it.startsWith("@")&&!it.startsWith("data=")} else emptyList()
            val dest=normalized(q["destination"]?:q["daddr"]?:routeParts.lastOrNull()?.let(::decode))
            val partial=q["origin"].orEmpty().isNotBlank()||q["saddr"].orEmpty().isNotBlank()||
                q["waypoints"].orEmpty().isNotBlank()||routeParts.size>1
            return dest?.let{Target(it,true,partial)}
        }
        normalized(q["query"]?:q["q"])?.let{return Target(it)}
        val point=Regex("""!3d(-?\d+(?:\.\d+)?)!4d(-?\d+(?:\.\d+)?)""")
            .findAll(decode(uri.rawPath.orEmpty())).lastOrNull()
        if(point!=null)normalized(point.groupValues[1]+","+point.groupValues[2])?.let{return Target(it)}
        val place=parts.indexOf("place")
        if(place>=0)normalized(parts.getOrNull(place+1)?.let(::decode))?.let{return Target(it)}
        val search=parts.indexOf("search")
        if(search>=0)normalized(parts.getOrNull(search+1)?.let(::decode))?.let{return Target(it)}
        normalized(q["ll"]?:q["center"])?.let{return Target(it)}
        val center=Regex("""@(-?\d+(?:\.\d+)?),(-?\d+(?:\.\d+)?)""").find(uri.path.orEmpty())
        return center?.let{normalized(it.groupValues[1]+","+it.groupValues[2])}?.let{Target(it)}
    }
}
