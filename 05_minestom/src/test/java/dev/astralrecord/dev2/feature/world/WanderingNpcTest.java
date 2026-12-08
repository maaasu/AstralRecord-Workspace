package dev.astralrecord.dev2.feature.world;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.List;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class WanderingNpcTest {
    @Test public void usesPublishedWanderSettingsOnlyWhenValid() {
        var valid = JsonParser.parseString("""
                {"idle_behavior":"WANDER","idle_wander_radius":8,"idle_wander_speed":0.6}
                """).getAsJsonObject();
        assertEquals(new WanderingNpc.Settings(8, .6), WanderingNpc.Settings.read(valid));
        valid.addProperty("idle_wander_speed", -1);
        assertNull(WanderingNpc.Settings.read(valid));
        valid.addProperty("idle_behavior", "STATIONARY");
        valid.addProperty("idle_wander_speed", .6);
        assertNull(WanderingNpc.Settings.read(valid));
    }

    @Test public void pausesAfterArrivalAndReturnsOnlyWhenPlayersCanSeeIt() {
        var cadence = new WanderingNpc.Cadence();
        var wait = WanderingNpc.Cadence.Decision.WAIT;
        var path = WanderingNpc.Cadence.Decision.WANDER;
        var stop = WanderingNpc.Cadence.Decision.STOP;
        var home = WanderingNpc.Cadence.Decision.RETURN;
        assertEquals(wait, cadence.advance(0, true, true, 20));
        assertEquals(wait, cadence.advance(19, true, true, 20));
        assertEquals(path, cadence.advance(20, true, true, 20));
        cadence.begin(20);
        assertEquals(wait, cadence.advance(45, true, false, 60));
        assertEquals(stop, cadence.advance(60, true, true, 60));
        assertEquals(wait, cadence.advance(119, true, true, 60));
        assertEquals(path, cadence.advance(120, true, true, 60));
        cadence.begin(120);
        assertEquals(stop, cadence.advance(130, false, false, 20));
        assertEquals(wait, cadence.advance(600, false, true, 20));
        assertEquals(home, cadence.advance(620, true, true, 20));
        assertEquals(wait, cadence.advance(621, true, true, 20));
    }

    @Test public void nativePathMovesTheBodyWithItsNameAndInteractionBox() {
        MinecraftServer.init();
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).join();
        world.enableAutoChunkLoad(false);
        for (int x = 1; x < 12; x++)
            for (int z = 1; z < 8; z++) world.setBlock(x, 63, z, Block.STONE);
        var start = new Pos(3.5, 64, 3.5);
        var walker = new WanderingNpc(EntityType.MANNEQUIN, UUID.randomUUID(), start, new WanderingNpc.Settings(8, .6));
        var interaction = new Entity(EntityType.INTERACTION);
        var label = new Entity(EntityType.TEXT_DISPLAY);
        var viewer = new Player(new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        }, new GameProfile(UUID.randomUUID(), "WanderFixture"));
        try {
            walker.setInstance(world, start).join();
            interaction.setInstance(world, start).join();
            label.setInstance(world, start.add(0, 2, 0)).join();
            viewer.setInstance(world, start.add(0, 0, 2)).join();
            walker.addViewer(viewer);
            walker.followWith(List.of(interaction, label));
            assertTrue(walker.startPath(start.add(4, 0, 0), 0));
            for (int tick = 0; tick < 70; tick++) {
                walker.update(tick * 50L);
                assertTrue(interaction.getPosition().samePoint(walker.getPosition()));
                assertTrue(label.getPosition().samePoint(walker.getPosition().add(0, 2, 0)));
            }
            assertTrue("native path advances", walker.getPosition().x() > start.x() + 1);
            assertTrue(walker.getPosition().x() <= start.x() + 8);

            // Navigator 以外で縦に動いても、次の update で表示と操作位置を揃える。
            walker.removeViewer(viewer);
            walker.getNavigator().reset();
            var afterPhysics = walker.getPosition().add(0, .5, 0);
            walker.refreshPosition(afterPhysics);
            walker.update(3_550L);
            assertTrue(interaction.getPosition().samePoint(afterPhysics));
            assertTrue(label.getPosition().samePoint(afterPhysics.add(0, 2, 0)));
        } finally {
            viewer.remove();
            walker.remove();
            interaction.remove();
            label.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(world);
        }
    }
}
