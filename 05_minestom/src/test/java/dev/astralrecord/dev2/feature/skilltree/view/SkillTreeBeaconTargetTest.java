package dev.astralrecord.dev2.feature.skilltree.view;

import static org.junit.Assert.*;

import java.util.Map;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;

public class SkillTreeBeaconTargetTest {
    private static final Pos FEET = new Pos(0,64,0), EYE = new Pos(0,68,0);
    private static final Vec FORWARD = new Vec(0,0,1);

    private static SkillTreeBeaconPackets.Beacon marker(double z) {
        return new SkillTreeBeaconPackets.Beacon(null,new Pos(0,64,z),1d);
    }

    @Test public void beamClickSelectsOnlyNearestDisplayedMarkerInPaperDistanceRange() {
        var candidates = Map.of("close",marker(3),"first",marker(7),"next",marker(12),"beyond",marker(81));
        var nearest = SkillTreeBeaconPackets.target(FEET,EYE,FORWARD,candidates).orElseThrow();
        assertEquals("first",nearest.node());
        assertEquals(6.96,nearest.distance(),.00001);
        assertTrue(SkillTreeBeaconPackets.target(FEET,EYE,new Vec(0,0,-1),candidates).isEmpty());
        assertTrue(SkillTreeBeaconPackets.target(FEET,EYE,Vec.ZERO,candidates).isEmpty());
        assertTrue(SkillTreeBeaconPackets.target(FEET,EYE,FORWARD,Map.of("far",marker(81))).isEmpty());
    }

    @Test public void verifiesUnobstructedPathBeforeReturningAPlayerWarp() {
        assertTrue(SkillTreeBeaconPackets.pathClear(EYE,FORWARD,7,p -> true));
        assertFalse(SkillTreeBeaconPackets.pathClear(EYE,FORWARD,7,p -> p.z()<3));
        assertFalse(SkillTreeBeaconPackets.pathClear(EYE,FORWARD,81,p -> true));
    }
}
