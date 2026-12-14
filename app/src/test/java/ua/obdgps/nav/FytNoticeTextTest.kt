package ua.obdgps.nav

import org.junit.Assert.*
import org.junit.Test

class FytNoticeTextTest {
    private val summary="FYT 7870 · GPS ✓ · Wi-Fi/сеть ✓"
    @Test fun hidesRoutineDrivingText(){
        assertEquals("",FytNoticeText.direction("Двигайся по выбранному маршруту Google"))
        assertEquals("",FytNoticeText.hardware(
            "$summary · OBD нет свежей скорости · Google API: проверь доступ FYT",summary,false))
        assertEquals("",FytNoticeText.hardware("$summary · OBD ✓",summary,false))
    }
    @Test fun retainsActualWarnings(){
        val warning="Отклонение от маршрута. Перестраиваю по GPS..."
        assertEquals(warning,FytNoticeText.direction(warning))
        assertEquals("Лимит маршрутов исчерпан",FytNoticeText.hardware(
            "$summary · OBD ✓ · Лимит маршрутов исчерпан",summary,false))
        assertEquals("OBD нет свежей скорости · GPS недостоверен",
            FytNoticeText.hardware("$summary · OBD нет свежей скорости · GPS недостоверен",summary,true))
    }
}
