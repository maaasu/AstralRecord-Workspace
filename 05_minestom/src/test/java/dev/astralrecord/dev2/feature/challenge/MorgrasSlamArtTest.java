package dev.astralrecord.dev2.feature.challenge;
import static org.junit.Assert.*;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;

public class MorgrasSlamArtTest {
    @Test public void warningAndImpactUseTheLegacyShapesAndMarkerUnits() {
        var fan = MorgrasSlamGeometry.targeted(new Vec(10,70,4), new Vec(12,70,4), Vec.ZERO);
        var vines = MorgrasSlamArt.warning(fan);
        var spikes = MorgrasSlamArt.impact(fan);
        assertEquals(8,vines.size());
        assertEquals(8,spikes.size());
        assertTrue(spikes.stream().allMatch(s -> fan.hits(s.at())));
        var edge = vines.getFirst();
        assertEquals(3.5,edge.length(),1e-5);
        var marker = edge.marker(-1L);
        assertEquals(0x4153544D4F534631L,marker.getMostSignificantBits());
        assertEquals(2,marker.getLeastSignificantBits() & 0xff);
        assertEquals(112,(marker.getLeastSignificantBits() >>> 20) & 0xfff);
        assertEquals(19,(marker.getLeastSignificantBits() >>> 8) & 0xfff);
        assertEquals(32,(marker.getLeastSignificantBits() >>> 32) & 0xfff);
    }

    @Test public void vineLoopsButImpactHoldsTheFinalFrame() {
        assertEquals(0,MorgrasSlamArt.frameAt(MorgrasSlamArt.Style.VINE,12));
        assertEquals(3,MorgrasSlamArt.frameAt(MorgrasSlamArt.Style.VINE,11));
        assertEquals(3,MorgrasSlamArt.frameAt(MorgrasSlamArt.Style.SPIKES,20));
    }
}
