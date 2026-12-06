package dev.astralrecord.dev2.feature.challenge.selenea;

import static dev.astralrecord.dev2.feature.challenge.selenea.SeleneaSupportWaves.Role.*;
import static org.junit.Assert.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;

public class SeleneaSupportOrbsTest {
    @Test public void sapFromSourceToTargetUsesOldClockAndRespectsCapacity() {
        var room=UUID.randomUUID();
        var boss=UUID.randomUUID();
        var lunar=UUID.randomUUID();
        var mercy=UUID.randomUUID();
        var ward=UUID.randomUUID();
        var wrath=UUID.randomUUID();
        var remnant=UUID.randomUUID();
        var live=Map.of(WARD,ward,LUNAR,lunar,WRATH,wrath,MERCY,mercy);
        var remnants=Map.of(MERCY,remnant);
        var at=new Vec(6.5,64,8.5);
        var snapshot=new HashMap<UUID,SeleneaSupportOrbs.Actor>();
        for(var actor:List.of(lunar,mercy,ward,wrath,remnant)) snapshot.put(actor,new SeleneaSupportOrbs.Actor(room,at,600,true));
        snapshot.put(boss,new SeleneaSupportOrbs.Actor(room,at.add(10,0,0),1200,true));
        var orbs=new SeleneaSupportOrbs(room);
        assertEquals(0,orbs.tick(0,boss,live,remnants,snapshot).flying());
        assertEquals(0,orbs.tick(59,boss,live,remnants,snapshot).flying());
        assertEquals(5,orbs.tick(60,boss,live,remnants,snapshot).flying());
        var half=orbs.tick(80,boss,live,remnants,snapshot);
        assertEquals(30,half.trail().size());
        assertEquals(77.2,half.trail().getFirst().y(),1e-9);
        assertTrue(half.heals().isEmpty());
        var arrival=orbs.tick(100,boss,live,remnants,snapshot).heals();
        assertEquals(5,arrival.size());
        assertEquals(2,arrival.stream().filter(h->h.target().equals(boss) && h.amount()==36).count());
        assertTrue(orbs.tick(100,boss,live,remnants,snapshot).heals().isEmpty());
    }

    @Test public void defeatedSourceOrCrossRoomTargetCancelsAndWardAndWrathUseSeparateFactors() {
        var room=UUID.randomUUID();
        var boss=UUID.randomUUID();
        var add=UUID.randomUUID();
        var actors=new HashMap<UUID,SeleneaSupportOrbs.Actor>();
        actors.put(add,new SeleneaSupportOrbs.Actor(room,Vec.ZERO,100,true));
        actors.put(boss,new SeleneaSupportOrbs.Actor(room,Vec.ZERO,1000,true));
        var orbs=new SeleneaSupportOrbs(room);
        var lunar=Map.of(LUNAR,add);
        orbs.tick(0,boss,lunar,Map.of(),actors);
        assertEquals(1,orbs.tick(60,boss,lunar,Map.of(),actors).flying());
        actors.put(boss,new SeleneaSupportOrbs.Actor(UUID.randomUUID(),Vec.ZERO,1000,true));
        assertEquals(0,orbs.tick(100,boss,lunar,Map.of(),actors).flying());
        assertTrue(orbs.tick(101,boss,lunar,Map.of(),actors).heals().isEmpty());
        assertEquals(new SeleneaSupportOrbs.Traits(3,2),SeleneaSupportOrbs.traits(Set.of(WARD),Set.of(WRATH)));
        assertEquals(new SeleneaSupportOrbs.Traits(1,1),SeleneaSupportOrbs.traits(Set.of(MERCY),Set.of(LUNAR)));
    }
}
