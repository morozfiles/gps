package ua.obdgps.nav
import org.junit.Assert.*
import org.junit.Test
class GpsCameraStabilityTest {
    @Test fun stationaryGpsNoiseDoesNotRestartCamera(){
        val f=GpsCameraStability()
        assertFalse(f.updateSpeed(3.0))
        assertFalse(f.needsCorrection(24,2))
        assertTrue(f.needsCorrection(50,2))
        assertTrue(f.needsCorrection(12,2))
        assertFalse(f.needsCorrection(8,2))
        assertFalse(f.needsCorrection(20,2))
    }
    @Test fun movingGpsRespondsAndSpeedDoesNotOscillate(){
        val f=GpsCameraStability()
        assertTrue(f.updateSpeed(6.0))
        assertTrue(f.updateSpeed(3.0))
        assertTrue(f.needsCorrection(16,2))
        assertFalse(f.needsCorrection(6,2))
        assertFalse(f.updateSpeed(2.0))
        assertFalse(f.updateSpeed(4.0))
    }
}
