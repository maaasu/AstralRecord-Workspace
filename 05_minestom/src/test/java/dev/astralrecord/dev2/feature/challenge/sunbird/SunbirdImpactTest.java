package dev.astralrecord.dev2.feature.challenge.sunbird;

import static dev.astralrecord.dev2.feature.challenge.sunbird.SunbirdCadence.Attack.*;
import static org.junit.Assert.*;

import net.minestom.server.coordinate.Vec;
import org.junit.Test;

public class SunbirdImpactTest {
    @Test public void preservesHorizontalCircleAndBeamEdgesInBothDirections() {
        var nova = SunbirdImpact.ordinary(SOLAR_NOVA);
        assertTrue(nova.hits(Vec.ZERO, null, new Vec(12, 300, 0)));
        assertFalse(nova.hits(Vec.ZERO, null, new Vec(12.001, 0, 0)));
        assertEquals(1.45, nova.multiplier(), 0);
        assertEquals(25, nova.accuracyBonus(), 0);
        var beam = SunbirdImpact.ordinary(SOLAR_BEAM);
        var direction = new Vec(2, 300, 0);
        assertTrue(beam.hits(Vec.ZERO, direction, new Vec(24, 4, 1.25)));
        assertFalse(beam.hits(Vec.ZERO, direction, new Vec(24.01, 4, 1.25)));
        assertFalse(beam.hits(Vec.ZERO, direction, new Vec(10, 4, 1.251)));
        assertFalse(beam.hits(Vec.ZERO, direction, new Vec(-.01, 4, 0)));
        assertFalse(beam.hits(Vec.ZERO, new Vec(0, 1, 0), new Vec(0, 2, 0)));
        assertTrue(beam.hits(Vec.ZERO, direction.mul(-1), new Vec(-24, 4, 1.25)));
        assertEquals(5, SunbirdImpact.ordinary(SOLAR_FLARE).extent(), 0);
        assertEquals(3, SunbirdImpact.ordinary(SUNSTRIKE).extent(), 0);
    }

    @Test public void meteorRespectsItsSeparateSafeZoneAndArenaBoundaries() {
        var safe = new Vec(5, 64, 0);
        assertFalse(SunbirdImpact.meteorHits(Vec.ZERO, safe, new Vec(8, -10, 0)));
        assertTrue(SunbirdImpact.meteorHits(Vec.ZERO, safe, new Vec(8.001, -10, 0)));
        assertTrue(SunbirdImpact.meteorHits(Vec.ZERO, safe, new Vec(18, 500, 0)));
        assertFalse(SunbirdImpact.meteorHits(Vec.ZERO, safe, new Vec(18.001, 500, 0)));
        assertFalse(SunbirdImpact.meteorHits(Vec.ZERO, null, new Vec(18, 500, 0)));
        assertEquals(30, SunbirdImpact.METEOR.multiplier(), 0);
        assertEquals(1000, SunbirdImpact.METEOR.accuracyBonus(), 0);
    }
}
