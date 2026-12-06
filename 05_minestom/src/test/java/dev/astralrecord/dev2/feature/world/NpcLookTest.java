package dev.astralrecord.dev2.feature.world;

import com.google.gson.JsonPrimitive;
import net.minestom.server.coordinate.Pos;
import org.junit.Test;
import static org.junit.Assert.*;

public class NpcLookTest {
    @Test public void usesPaperStationaryDefaultWithoutOverridingWanderOrPatrol() {
        assertTrue(NpcLook.stationary(null));
        assertTrue(NpcLook.stationary(new JsonPrimitive("Stationary")));
        assertFalse(NpcLook.stationary(new JsonPrimitive("WANDER")));
        assertFalse(NpcLook.stationary(new JsonPrimitive("PATROL")));
    }

    @Test public void turnsTowardsThePlayerEyesWithoutMovingTheNpc() {
        var origin = new Pos(0, 64, 0, 0, 0);
        var facing = NpcLook.aim(origin, 1.6, new Pos(5, 66, 0));
        assertTrue(origin.samePoint(facing));
        assertEquals(-90f, facing.yaw(), .001f);
        assertTrue(facing.pitch() < 0);
        assertEquals(origin, NpcLook.aim(origin, 1.6, origin.add(0, 1.6, 0)));
    }
}
