package ua.obdgps.nav

/** Suppress routine FYT driving text, not actual navigation warnings. */
internal object FytNoticeText {
    fun direction(text:String):String=if(
        text.trim()=="Двигайся по выбранному маршруту Google") "" else text

    fun hardware(text:String,capabilities:String,deadReckoning:Boolean):String {
        return text.removePrefix(capabilities).split(" · ")
            .map{it.trim()}
            .filter{it.isNotEmpty() && it!="OBD ✓" &&
                (deadReckoning || it!="OBD нет свежей скорости") &&
                it!="Google API: проверь доступ FYT"}
            .joinToString(" · ")
    }
}
