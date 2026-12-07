package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import java.util.EnumMap;
import java.util.List;
import java.util.UUID;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;

public class SeleneaSupportCountdownTest {
    @Test public void lastTenSecondsOnlyWarnsPlayersInsideActualBlastAndDoesNotRepeat() {
        var center=new Vec(3,64,5);
        var room=UUID.randomUUID();
        var waves=new SeleneaSupportWaves(room,center);
        var roles=new EnumMap<SeleneaSupportWaves.Role,UUID>(SeleneaSupportWaves.Role.class);
        for(var role:SeleneaSupportWaves.Role.values()) roles.put(role,UUID.randomUUID());
        assertTrue(waves.commit(waves.attempt(0,40,100),10,roles));
        var ward=center.add(77,3,0);
        var near=member(room,ward.add(0,60,0));
        var high=member(room,ward.add(0,60.5,0));
        var other=member(UUID.randomUUID(),ward);
        var flow=new SeleneaSupportCountdown();
        var players=List.of(near,high,other,near);
        var thirty=flow.frame(waves,3010,players);
        assertTrue(thirty.cue());
        assertEquals(30,thirty.seconds());
        assertTrue(thirty.danger().isEmpty());
        var ten=flow.frame(waves,3410,players);
        assertTrue(ten.cue());
        assertEquals(List.of(near.id()),ten.danger());
        assertFalse(flow.frame(waves,3411,players).cue());
        assertEquals(4,flow.frame(waves,3590,players).alive());
        assertEquals(SeleneaSupportCountdown.Frame.NONE,flow.frame(waves,3610,players));
    }

    private static SeleneaEncounter.Participant member(UUID room,Vec point) {
        return new SeleneaEncounter.Participant(UUID.randomUUID(),room,point,1.62,false,true);
    }
}
