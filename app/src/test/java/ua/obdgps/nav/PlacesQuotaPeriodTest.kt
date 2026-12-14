package ua.obdgps.nav
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
class PlacesQuotaPeriodTest{
    @Test fun limits(){
        assertNull(PlacesQuotaPeriod.blocked(99,2999))
        assertNotNull(PlacesQuotaPeriod.blocked(100,100))
        assertNotNull(PlacesQuotaPeriod.blocked(1,3000))
    }
    @Test fun midnightUsesQuotaZone(){
        assertEquals("2026-12-31" to "2026-12",
            PlacesQuotaPeriod.keys(Instant.parse("2027-01-01T07:59:59Z").toEpochMilli()))
        assertEquals("2027-01-01" to "2027-01",
            PlacesQuotaPeriod.keys(Instant.parse("2027-01-01T08:00:00Z").toEpochMilli()))
    }
}
