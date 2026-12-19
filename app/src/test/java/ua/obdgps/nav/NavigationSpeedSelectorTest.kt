package ua.obdgps.nav

import org.junit.Assert.*
import org.junit.Test

class NavigationSpeedSelectorTest {
    @Test fun trustedGpsWinsInGpsMode() {
        assertEquals(SpeedDisplay(62.0,"GPS"),
            NavigationSpeedSelector.choose(false,true,62.0,57.0))
    }
    @Test fun obdWinsInInertialMode() {
        assertEquals(SpeedDisplay(57.0,"OBD"),
            NavigationSpeedSelector.choose(true,true,62.0,57.0))
    }
    @Test fun ignoresSpoofedGpsAndFallsBackToObd() {
        assertEquals(SpeedDisplay(39.0,"OBD"),
            NavigationSpeedSelector.choose(false,false,88.0,39.0))
    }
    @Test fun neverUsesStaleOrUntrustedGpsAlone() {
        assertEquals(SpeedDisplay(null,"НЕТ ДАННЫХ"),
            NavigationSpeedSelector.choose(true,false,88.0,null))
    }
    @Test fun rejectsInvalidMeasurements() {
        assertEquals(SpeedDisplay(null,"НЕТ ДАННЫХ"),
            NavigationSpeedSelector.choose(false,true,Double.NaN,-5.0))
        assertEquals(SpeedDisplay(null,"НЕТ ДАННЫХ"),
            NavigationSpeedSelector.choose(false,true,201.0,null))
    }
    @Test fun movingObdImmediatelyOverridesZeroGps() {
        assertEquals(SpeedDisplay(1.0,"OBD"),
            NavigationSpeedSelector.choose(false,true,0.0,1.0))
        assertTrue(FytGpsFailover.shouldUseObd(0.0,1.0,0))
        assertTrue(FytGpsFailover.shouldUseObd(null,20.0,0))
    }
    @Test fun gpsSilenceUsesActualFixAge() {
        assertFalse(FytGpsFailover.shouldUseObd(20.0,20.0,2500))
        assertTrue(FytGpsFailover.shouldUseObd(20.0,20.0,2501))
        assertFalse(FytGpsFailover.shouldUseObd(0.0,0.0,3000))
        assertFalse(FytGpsFailover.shouldUseObd(null,null,3000))
    }
    @Test fun fytStoppedAndCrawlingDoNotTriggerFalseFailover(){
        for(obd in listOf(0.0,1.0,2.5)){
            assertFalse(FytGpsFailover.shouldUseObd(0.0,obd,5000,true))
            assertEquals(8000L,FytGpsFailover.timeoutMs(obd,true))
            assertEquals(SpeedDisplay(0.0,"GPS"),NavigationSpeedSelector.choose(false,true,0.0,obd,true))
        }
        assertTrue(FytGpsFailover.shouldUseObd(0.0,3.0,0,true))
        assertTrue(FytGpsFailover.shouldUseObd(30.0,30.0,2501,true))
        assertEquals(1,FytGpsFailover.returnSamples(true))
        assertEquals(0L,FytGpsFailover.returnWindowMs(true))
    }
    @Test fun stoppedVehicleDisplaysZero() {
        assertEquals(SpeedDisplay(0.0,"OBD"),
            NavigationSpeedSelector.choose(true,false,null,0.0))
    }

    @Test fun fytSilenceAndConflicts(){
        assertFalse(FytGpsFailover.shouldUseObd(72.0,72.0,1200,true))
        assertTrue(FytGpsFailover.shouldUseObd(72.0,72.0,1201,true))
        assertTrue(FytGpsFailover.shouldUseObd(0.0,30.0,0,true))
        assertTrue(FytGpsFailover.shouldUseObd(null,30.0,0,true))
        assertTrue(FytMotionHistory.frozen(0.0,10.0,500))
        assertTrue(FytMotionHistory.frozen(1.0,18.0,1000))
        assertFalse(FytMotionHistory.frozen(20.0,20.0,1000))
        assertFalse(FytMotionHistory.frozen(0.0,0.0,1000))
        assertTrue(FytMotionHistory.mismatch(12.0,62.0))
        assertFalse(FytMotionHistory.mismatch(62.0,62.0))
        assertEquals(5,FytGpsFailover.returnSamples(false))
        assertEquals(5000L,FytGpsFailover.returnWindowMs(false))
    }
    @Test fun restoresDistanceFromMeasurementNotFromDetection(){
        val h=FytMotionHistory()
        for(t in 1000L..2400L step 100L)h.record(t,72.0,1000L,0.0)
        val d=DeadReckoner()
        d.seed(50.0,30.0,0.0)
        assertEquals(25.0,h.advance(1150,2400,d),0.0001)
        assertEquals(25.0,(d.pose!!.lat-50.0)*111195,0.02)
        assertEquals(0.0,h.advance(2400,2400,d),0.0)
        assertEquals(25.0,(d.pose!!.lat-50.0)*111195,0.02)
    }
    @Test fun noMotionInferredAcrossStopsStaleSamplesOrSleep(){
        val h=FytMotionHistory()
        h.record(1000,0.0,1000,0.0)
        h.record(2000,36.0,2000,0.0)
        h.record(2500,null,0,0.0)
        h.record(3000,36.0,3000,0.0)
        assertEquals(5.0,h.advance(1000,3000),0.001)
        h.record(9000,36.0,3000,0.0)
        h.record(9200,36.0,9200,0.0)
        assertEquals(0.0,h.advance(1000,9200),0.0)
    }
    @Test fun integratesTurnAndReverseDuringGap(){
        val h=FytMotionHistory()
        h.record(1000,36.0,1000,0.0)
        h.record(2000,36.0,2000,90.0)
        val d=DeadReckoner()
        d.seed(0.0,0.0,0.0)
        h.advance(1000,2000,d)
        assertEquals(90.0,d.pose!!.bearing,0.001)
        assertEquals(6.37,d.pose!!.lat*111195,0.05)
        assertEquals(6.37,d.pose!!.lon*111195,0.05)
        d.seed(0.0,0.0,180.0)
        h.advance(1000,2000,d,true)
        assertEquals(6.37,d.pose!!.lat*111195,0.05)
    }
}
