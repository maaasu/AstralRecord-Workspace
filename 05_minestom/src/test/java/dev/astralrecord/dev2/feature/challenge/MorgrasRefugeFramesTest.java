package dev.astralrecord.dev2.feature.challenge;
import static org.junit.Assert.*;
import java.util.Set;
import net.minestom.server.coordinate.Pos;
import org.junit.Test;

public class MorgrasRefugeFramesTest {
    @Test public void twoIslandsProduceSeparateStableLanternAnchors() {
        var cells = Set.of(new MorgrasRefugePlan.Cell(0,0),new MorgrasRefugePlan.Cell(1,0),
                new MorgrasRefugePlan.Cell(0,1),new MorgrasRefugePlan.Cell(1,1),
                new MorgrasRefugePlan.Cell(9,9),new MorgrasRefugePlan.Cell(10,9));
        var anchors = MorgrasRefugeFrames.anchors(cells,64);
        assertEquals(2,anchors.size());
        assertEquals(new Pos(1,64,1),anchors.getFirst());
        assertEquals(new Pos(10,64,9.5),anchors.getLast());
    }
    @Test public void v3AnimationDescendsAndWardRisesOverTheSafeFloor() {
        var base = new Pos(1,64,1);
        var a = MorgrasRefugeFrames.sample(MorgrasRefugeFrames.Art.LANTERN,base,0);
        var b = MorgrasRefugeFrames.sample(MorgrasRefugeFrames.Art.LANTERN,base,1);
        assertEquals(0,a.frame());
        assertEquals(2,b.frame());
        assertEquals(1.15,a.at().y()-b.at().y(),.0001);
        assertEquals(150,b.at().yaw(),.0001);
        var ward = MorgrasRefugeFrames.sample(MorgrasRefugeFrames.Art.WARD,base,1);
        assertEquals("astralrecord:morgras_refuge_ward",ward.art().model);
        assertEquals(.63,ward.at().y()-base.y(),.0001);
    }
}
