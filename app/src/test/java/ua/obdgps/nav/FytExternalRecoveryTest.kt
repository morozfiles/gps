package ua.obdgps.nav
import org.junit.Assert.*
import org.junit.Test

class FytExternalRecoveryTest {
    private fun fix(i:Int,lat:Double=50.0,speed:Double=36.0,step:Double=10.0)=
        FytExternalRecovery.Fix(lat+i*step/111195.0,30.0,speed,8.0,1000L+i*1000)
    @Test fun farAwayFromStartAndRouteCanRecover(){
        val recovery=FytExternalRecovery()
        // Position can be tens of kilometres from the old DR pose.
        // Only fresh motion is supplied, so no stale anchor can veto it.
        for(i in 0..4)assertFalse(recovery.add(fix(i,51.0),36.0).accepted)
        assertTrue(recovery.add(fix(5,51.0),36.0).accepted)
    }
    @Test fun sparseButConsistentExternalFixesCanRecover(){
        val r=FytExternalRecovery()
        assertFalse(r.add(fix(0),36.0).accepted)
        assertFalse(r.add(fix(3),36.0).accepted)
        assertTrue(r.add(fix(6),36.0).accepted)
    }
    @Test fun frozenCoordinateAndMismatchedSpeedStayInDr(){
        val r=FytExternalRecovery()
        for(i in 0..20)assertFalse(r.add(fix(i,step=0.0),36.0).accepted)
        for(i in 0..10)assertFalse(r.add(fix(i),70.0).accepted)
    }
    @Test fun noObdRequiresLongerContinuousMovement(){
        val r=FytExternalRecovery()
        for(i in 0..11)assertFalse(r.add(fix(i),null).accepted)
        assertTrue(r.add(fix(12),null).accepted)
    }
    @Test fun jumpsAndDuplicateFixesDoNotRecover(){
        val r=FytExternalRecovery()
        for(i in 0..20)assertFalse(r.add(fix(i,step=1000.0),36.0).accepted)
        r.reset()
        for(i in 0..20)assertFalse(r.add(fix(0),36.0).accepted)
    }
    @Test fun staleGapAndBadAccuracyRestartWindow(){
        val r=FytExternalRecovery()
        for(i in 0..4)r.add(fix(i),36.0)
        assertFalse(r.add(fix(10),36.0).accepted)
        assertFalse(r.add(fix(11).copy(accuracy=100.0),36.0).accepted)
        assertFalse(r.add(fix(12),36.0).accepted)
    }
}
