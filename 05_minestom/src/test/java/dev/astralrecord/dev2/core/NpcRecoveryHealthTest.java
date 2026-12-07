package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class NpcRecoveryHealthTest {
    @Test public void restoresMissingHpUpToCapAndKeepsThePhoenixHalfRecovery() {
        MinecraftServer.init();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), "NpcHpTest"));
        player.getAttribute(Attribute.MAX_HEALTH).setBaseValue(40);
        player.setHealth(16);
        assertEquals(12f, SkillActions.refillNpcHealth(player, .5), 0f);
        assertEquals(28f, player.getHealth(), 0f);
        assertEquals(12f, SkillActions.refillNpcHealth(player, 1), 0f);
        assertEquals(40f, player.getHealth(), 0f);
        assertEquals(0f, SkillActions.refillNpcHealth(player, 1), 0f);
    }
}
