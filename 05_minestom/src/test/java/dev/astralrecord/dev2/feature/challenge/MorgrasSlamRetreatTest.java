package dev.astralrecord.dev2.feature.challenge;

import static org.junit.Assert.*;
import java.util.List;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;
import org.junit.Test;

public class MorgrasSlamRetreatTest {
    @Test public void disabledSpeedOrASealedRoomDefersTheAttackButASideExitAllowsIt() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        try {
            world.loadChunk(0, 0).join();
            for (int x = 1; x < 10; x++) for (int z = 1; z < 10; z++) world.setBlock(x, 63, z, Block.STONE);
            var at = new Vec(4.5, 64, 4.5);
            var fan = MorgrasSlamGeometry.targeted(at, at.add(2,0,0), Vec.ZERO);
            var boss = new MorgrasSlamRetreat.Body(at, -.3, .3, 0, 1.9, -.3, .3);
            var walker = new MorgrasSlamRetreat.Subject(at.add(1,0,0), .6, 1.8, .1, true, false);
            var blocked = new MorgrasSlamRetreat.Subject(walker.feet(), .6, 1.8, .1, true, true);
            assertFalse(MorgrasSlamRetreat.anyInDangerCanNotRetreat(world, p -> true, fan, boss, List.of(walker)));
            assertTrue(MorgrasSlamRetreat.anyInDangerCanNotRetreat(world, p -> p.blockZ() == 4 && p.blockX() >= 4 && p.blockX() <= 6,
                    fan, boss, List.of(walker)));
            assertTrue(MorgrasSlamRetreat.anyInDangerCanNotRetreat(world, p -> true, fan, boss, List.of(blocked)));
            assertFalse(MorgrasSlamRetreat.anyInDangerCanNotRetreat(world, p -> p.blockX() == 4, fan, boss, List.of(blocked)));
        } finally {
            manager.unregisterInstance(world);
        }
    }
}
