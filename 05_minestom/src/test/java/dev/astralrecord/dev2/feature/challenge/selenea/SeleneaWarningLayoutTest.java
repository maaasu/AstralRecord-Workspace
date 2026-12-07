package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import java.util.List;
import java.util.UUID;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;

public class SeleneaWarningLayoutTest {
    private final Vec center = new Vec(16.5,64,16.5);
    private final UUID room=UUID.randomUUID();

    @Test public void narrowCorridorLinesFollowFrozenGeometryAndMatchTheLegacyPackContract() {
        var area=new SeleneaAttackArea(SeleneaAttackArea.Shape.ULTIMATE_PASSAGE,room,center,new Vec(1,0,0),List.of(),18,false);
        var shown=SeleneaWarningLayout.build(new SeleneaEncounter.Warning(SeleneaCadence.Move.ULTIMATE,0,80,area,List.of(),null),center);
        assertEquals(3,shown.size());
        for(var edge:shown.subList(0,2)) {
            assertEquals(8,edge.style().bedrock);
            assertEquals("selenea_warning_edge",edge.style().model);
            assertEquals(-90,edge.yaw(),1e-6);
            assertEquals(2.95,Math.abs(edge.center().z()-center.z()),1e-6);
            assertTrue(area.hits(room,edge.center(),null));
        }
        assertEquals("selenea_eclipse",shown.getLast().style().model);
        assertEquals(7,shown.getLast().center().y()-center.y(),0);
    }

    @Test public void clippedMarkAndSealHaveDifferentVisualKinds() {
        var mark=center.add(16,0,0);
        var marks=new SeleneaAttackArea(SeleneaAttackArea.Shape.MARKS,room,center,new Vec(1,0,0),List.of(mark),18,false);
        var shown=SeleneaWarningLayout.build(new SeleneaEncounter.Warning(SeleneaCadence.Move.MARKS,0,50,marks,List.of(),null),center);
        assertEquals("selenea_warning_grimoire",shown.getFirst().style().model);
        var seals=new SeleneaAttackArea(SeleneaAttackArea.Shape.NONE,room,center,new Vec(1,0,0),List.of(),18,false);
        var rune=SeleneaWarningLayout.build(new SeleneaEncounter.Warning(SeleneaCadence.Move.SEALS,0,220,seals,List.of(mark),null),center);
        assertEquals(3,rune.getLast().style().bedrock);
        assertEquals(6,rune.getLast().width(),0);
    }
}
