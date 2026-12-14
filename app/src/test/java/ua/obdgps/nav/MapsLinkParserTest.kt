package ua.obdgps.nav
import org.junit.Assert.*
import org.junit.Test
class MapsLinkParserTest {
    @Test fun sharedDestinations(){
        assertEquals("50.45,30.52",MapsLinkParser.parse("geo:0,0?q=50.45,30.52")?.query)
        assertEquals("Kyiv",MapsLinkParser.parse("google.navigation:q=Kyiv")?.query)
        assertEquals("Kyiv Station",MapsLinkParser.parse("https://www.google.com/maps/search/?api=1&query=Kyiv+Station")?.query)
        assertEquals("50.4,30.5",MapsLinkParser.parse("https://www.google.com/maps/place/Test/@51,31,12z/data=!3d50.4!4d30.5")?.query)
        assertEquals("https://maps.app.goo.gl/AbC",MapsLinkParser.extract("Точка https://maps.app.goo.gl/AbC"))
    }
    @Test fun routeAndHostValidation(){
        val target=MapsLinkParser.parse("https://www.google.com/maps/dir/?api=1&origin=Kyiv&destination=Lviv")
        assertEquals("Lviv",target?.query)
        assertTrue(target?.partial==true)
        assertNull(MapsLinkParser.parse("https://evil.example/maps?q=Kyiv"))
        assertNull(MapsLinkParser.parse("https://maps.app.goo.gl/AbC"))
        assertNull(MapsLinkParser.parse("geo:0,0"))
    }
}
