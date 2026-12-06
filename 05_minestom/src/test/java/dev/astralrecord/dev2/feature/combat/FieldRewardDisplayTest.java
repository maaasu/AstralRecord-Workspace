package dev.astralrecord.dev2.feature.combat;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;
import static org.junit.Assert.*;

public class FieldRewardDisplayTest {
    @Test public void showsOnlyTheRecipientAndDoesNotLeaveTheDisplayBehind() throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var scene = manager.createInstanceContainer();
        scene.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        scene.enableAutoChunkLoad(false);
        Player recipient = fake("RewardOwner"), bystander = fake("Bystander");
        var origin = new Pos(8, 64, 8);
        try {
            recipient.setInstance(scene, origin).get(5, TimeUnit.SECONDS);
            bystander.setInstance(scene, origin.add(1,0,0)).get(5, TimeUnit.SECONDS);
            assertFalse(FieldRewardDisplay.show(recipient, scene, origin.add(100,0,0), Component.text("遠い")));
            var text = Component.text("討伐報酬");
            assertTrue(FieldRewardDisplay.show(recipient, scene, origin, text));
            var display = scene.getEntities().stream().filter(e -> e.getEntityType() == EntityType.TEXT_DISPLAY)
                    .findFirst().orElseThrow();
            assertEquals(text, ((TextDisplayMeta) display.getEntityMeta()).getText());
            assertEquals(origin.y() + 1.9, display.getPosition().y(), .001);
            assertEquals(List.of(recipient), List.copyOf(display.getViewers()));
            FieldRewardDisplay.clear(recipient);
            assertTrue(display.isRemoved());
        } finally {
            FieldRewardDisplay.clear(recipient);
            recipient.remove();
            bystander.remove();
            manager.unregisterInstance(scene);
        }
    }

    private static Player fake(String name) {
        var wire = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        wire.setServerState(ConnectionState.PLAY);
        wire.setClientState(ConnectionState.PLAY);
        var player = new Player(wire, new GameProfile(UUID.randomUUID(), name));
        wire.setPlayer(player);
        return player;
    }
}
