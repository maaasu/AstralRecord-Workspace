package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;

public class SeleneaSupportWavesTest {
    @Test public void partialSummonRetriesAfterFiveSecondsAndAHealedThresholdStaysRecorded() {
        var state=new SeleneaSupportWaves(UUID.randomUUID(),new Vec(0,64,0));
        assertNull(state.attempt(0,50,100));
        var broken=state.attempt(10,9,100);
        assertNotNull(broken);
        assertEquals(1,broken.wave());
        assertEquals(100.0/6,broken.addHealth(),1e-9);
        assertFalse(state.commit(broken,10,Map.of(SeleneaSupportWaves.Role.WARD,UUID.randomUUID())));
        assertTrue(state.living().isEmpty());
        assertNull(state.attempt(109,90,100));
        var actual=state.attempt(110,90,100);
        var roster=roles();
        assertFalse(state.commit(broken,111,roster));
        assertTrue(state.commit(actual,111,roster));
        assertEquals(4,state.living().size());
        assertFalse(state.defeated(SeleneaSupportWaves.Role.WARD,UUID.randomUUID()));
        assertNull(state.attempt(500,90,100));
        roster.forEach((role,id)->assertTrue(state.defeated(role,id)));
        var next=state.attempt(501,90,100);
        assertEquals(2,next.wave());
        assertEquals(100.0/3,next.addHealth(),1e-9);
    }

    @Test public void blastUsesAThreeDimensionalRoomScopedRadiusAndConsumesSurvivorsOnce() {
        var room=UUID.randomUUID();
        var center=new Vec(3,64,7);
        var state=new SeleneaSupportWaves(room,center);
        var roster=roles();
        var ticket=state.attempt(0,20,100);
        assertTrue(state.commit(ticket,5,roster));
        assertTrue(state.defeated(SeleneaSupportWaves.Role.MERCY,roster.get(SeleneaSupportWaves.Role.MERCY)));
        assertTrue(state.detonate(3604).isEmpty());
        var blasts=state.detonate(3605);
        assertEquals(3,blasts.size());
        var ward=blasts.getFirst();
        assertEquals(center.add(77,3,0),ward.center());
        assertEquals(center.add(26,0,0),ward.remnant());
        assertTrue(state.inBlast(ward,room,ward.center().add(0,60,0)));
        assertFalse(state.inBlast(ward,room,ward.center().add(0,60.01,0)));
        assertFalse(state.inBlast(ward,UUID.randomUUID(),ward.center()));
        assertTrue(state.living().isEmpty());
        assertFalse(state.permanent().contains(SeleneaSupportWaves.Role.MERCY));
        assertTrue(state.detonate(3606).isEmpty());
    }

    private static Map<SeleneaSupportWaves.Role,UUID> roles() {
        var result=new EnumMap<SeleneaSupportWaves.Role,UUID>(SeleneaSupportWaves.Role.class);
        for(var role:SeleneaSupportWaves.Role.values()) result.put(role,UUID.randomUUID());
        return result;
    }
}
