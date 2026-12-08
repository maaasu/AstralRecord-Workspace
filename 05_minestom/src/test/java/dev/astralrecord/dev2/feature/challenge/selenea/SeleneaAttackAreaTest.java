package dev.astralrecord.dev2.feature.challenge.selenea;
import static org.junit.Assert.*;
import java.util.List;
import java.util.UUID;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;

public class SeleneaAttackAreaTest {
    private static final UUID ROOM = UUID.randomUUID();
    private static final Vec HOME = new Vec(0,64,0);
    private static final Vec EAST = new Vec(1,0,0);

    @Test public void corridorBoundsAndOpposedMoonRingsAgreeAtTheirEdges() {
        var normal = new SeleneaAttackArea(SeleneaAttackArea.Shape.PASSAGE,ROOM,HOME,EAST,List.of(),18,false);
        var ult = new SeleneaAttackArea(SeleneaAttackArea.Shape.ULTIMATE_PASSAGE,ROOM,HOME,EAST,List.of(),18,false);
        assertFalse(normal.hits(ROOM,HOME.add(0,0,6),null));
        assertTrue(normal.hits(ROOM,HOME.add(0,0,6.01),null));
        assertFalse(ult.hits(ROOM,HOME.add(0,0,2.75),null));
        assertTrue(ult.hits(ROOM,HOME.add(0,0,2.76),null));
        var inner = new SeleneaAttackArea(SeleneaAttackArea.Shape.INNER,ROOM,HOME,EAST,List.of(),18,false);
        var outer = new SeleneaAttackArea(SeleneaAttackArea.Shape.OUTER,ROOM,HOME,EAST,List.of(),18,false);
        assertTrue(inner.hits(ROOM,HOME.add(12,3,0),null));
        assertFalse(outer.hits(ROOM,HOME.add(12,3,0),null));
        assertTrue(outer.hits(ROOM,HOME.add(12.01,3,0),null));
        assertFalse(outer.hits(ROOM,HOME.add(12.01,3.01,0),null));
    }

    @Test public void jumpingStillCountsOnTheFieldButUnloadedOrLowerFloorsNeverDo() {
        var field = new SeleneaAttackArea(SeleneaAttackArea.Shape.INNER,ROOM,HOME,EAST,List.of(),48,true);
        var airborne = HOME.add(2,12,0);
        assertTrue(field.hits(ROOM,airborne,at -> 64d));
        assertFalse(field.hits(ROOM,airborne,at -> null));
        assertFalse(field.hits(ROOM,airborne,at -> 62d));
        assertFalse(field.hits(UUID.randomUUID(),airborne,at -> 64d));
    }
}
