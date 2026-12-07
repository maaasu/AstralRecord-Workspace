package dev.astralrecord.dev2.feature.challenge.sunbird;

import static org.junit.Assert.*;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;

public class SunbirdTelegraphTest {
    @Test public void beamWarningAndImpactShareTheActualAttackLane() {
        var window = new SunbirdCastQueue.Window(2, SunbirdCadence.Attack.SOLAR_BEAM,
                new Vec(10, 20, 30), new Vec(2, 1, 0), null, 20);
        var line = SunbirdTelegraph.warning(window).getFirst();
        var impact = SunbirdTelegraph.impact(window);
        assertEquals(22, line.at().x(), 1e-5);
        assertEquals(-90, line.at().yaw(), 1e-5);
        assertEquals(2.5, line.width(), 1e-5);
        assertEquals(24, line.length(), 1e-5);
        assertEquals(line.at(), impact.at());
        assertEquals("astralrecord:sunbird_impact_line_v2", impact.style().javaModel);
        assertEquals(1, line.bedrockPayload() & 0xff);
        assertEquals(80, (line.bedrockPayload() >>> 8) & 0xfff);
        assertEquals(768, (line.bedrockPayload() >>> 20) & 0xfff);
    }

    @Test public void teleportFlashesAtBothEndpointsWithMatchingPackModel() {
        var from = new Vec(-7, 70, 0);
        var to = new Vec(7, 70, 0);
        var effects = SunbirdArenaFight.teleportParticles(from, to);
        assertEquals(42, effects.size());
        assertEquals(Particle.FLASH, ((ParticlePacket)effects.get(20)).particle());
        assertEquals(Particle.FLASH, ((ParticlePacket)effects.get(41)).particle());
        assertEquals(from.x(), SunbirdTelegraph.teleport(from).at().x(), 1e-5);
        assertEquals(to.x(), SunbirdTelegraph.teleport(to).at().x(), 1e-5);
        assertEquals(3.6, SunbirdTelegraph.teleport(to).width(), 1e-5);
    }

    @Test public void chargeRisesAndNarrowsWithinTheOldRing() {
        var at = new Vec(2, 80, 3);
        var packets = SunbirdArenaFight.chargeParticles(at, 5);
        assertEquals(152, packets.size());
        assertEquals(56, packets.stream().map(ParticlePacket.class::cast)
                .filter(p -> p.particle() == Particle.SMALL_FLAME).count());
        assertNotEquals(packets.getFirst(), SunbirdArenaFight.chargeParticles(at, 10).getFirst());
        assertEquals(5f, SunbirdTelegraph.charge(at).width(), 1e-5);
        assertEquals(2.2f, SunbirdTelegraph.charge(at).height(), 1e-5);
    }

    @Test public void meteorSeparatesBoundaryFromTwoSafeZoneMarkers() {
        var window = new SunbirdCastQueue.Window(1, null, Vec.ZERO, Vec.ZERO, new Vec(5, 7, 6), 80);
        var shapes = SunbirdTelegraph.warning(window);
        assertEquals(3, shapes.size());
        assertEquals(36, shapes.getFirst().width(), 1e-5);
        assertEquals(6, shapes.get(1).width(), 1e-5);
        assertEquals(shapes.get(1).at().x(), shapes.get(2).at().x(), 1e-5);
        assertTrue(shapes.get(2).at().y() > shapes.get(1).at().y());
        assertEquals(16.2, SunbirdTelegraph.impact(window).width(), 1e-5);
    }
}
