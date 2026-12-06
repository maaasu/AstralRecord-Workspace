package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.skill.hud.EquippedSkillHud;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.Auth;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class BedrockLocationClockReadinessTest {
    @Test public void routeRequiresOperatorVerificationAndVelocityAuthentication() {
        var forwarding = new Auth.Velocity("fixture-only");
        assertFalse(BedrockLocationClockReadiness.safeRoute(false, forwarding));
        assertFalse(BedrockLocationClockReadiness.safeRoute(true, null));
        assertTrue(BedrockLocationClockReadiness.safeRoute(true, forwarding));
    }

    @Test public void requiresExactProxyPackNoticeForCurrentBedrockConnectionAndDoesNotPersistReadiness() throws Exception {
        MinecraftServer.init();
        UUID id = new UUID(0, 184);
        var bedrock = new Client(id, ".ClockBedrock");
        var replacement = new Client(id, ".ClockBedrock");
        var java = new Client(UUID.randomUUID(), "ClockJava");
        var active = new AtomicReference<>(bedrock.player);
        var trusted = new AtomicBoolean();
        var readiness = new BedrockLocationClockReadiness(p -> trusted.get(), p -> p == active.get());
        var exact = bytes("bedrock_quest_hud_v2_ready");
        var channel = BedrockLocationClockReadiness.CHANNEL;
        assertFalse(readiness.ready(bedrock.player));
        assertFalse(readiness.accept(bedrock.player, channel, exact));
        trusted.set(true);
        assertFalse(readiness.accept(bedrock.player, "custom:other", exact));
        assertFalse(readiness.accept(bedrock.player, channel, bytes("bedrock_quest_hud_ready")));
        assertFalse(readiness.accept(bedrock.player, channel, Arrays.copyOf(exact, exact.length + 1)));
        bedrock.setClientState(ConnectionState.CONFIGURATION);
        assertFalse(readiness.accept(bedrock.player, channel, exact));
        bedrock.setClientState(ConnectionState.PLAY);
        assertTrue(readiness.accept(bedrock.player, channel, exact));
        assertTrue(readiness.ready(bedrock.player));

        var perf = new EquippedSkillHud.Performance(false, false, 0, 0);
        var daylight = new EquippedSkillHud.Location("ミズガルズ", "森", "06:30", 15);
        var fixed = new EquippedSkillHud.Location("拠点", "拠点", null);
        var worldHidden = new EquippedSkillHud.Location(null, "森", "06:30", 15);
        var plain = PlainTextComponentSerializer.plainText();
        assertEquals("ワールド: ミズガルズ 06:30",
                plain.serialize(LocationSidebar.rows(daylight, perf, readiness.ready(bedrock.player)).get("world")));
        assertEquals("ワールド: 拠点",
                plain.serialize(LocationSidebar.rows(fixed, perf, readiness.ready(bedrock.player)).get("world")));
        assertFalse(LocationSidebar.rows(worldHidden, perf, readiness.ready(bedrock.player)).containsKey("world"));
        active.set(replacement.player);
        assertFalse(readiness.ready(bedrock.player));
        assertFalse(readiness.ready(replacement.player));
        assertEquals("ワールド: ミズガルズ",
                plain.serialize(LocationSidebar.rows(daylight, perf, readiness.ready(replacement.player)).get("world")));
        assertTrue(readiness.accept(replacement.player, channel, exact));
        readiness.clear(replacement.player);
        assertFalse(readiness.ready(replacement.player));
        active.set(java.player);
        assertFalse(readiness.accept(java.player, channel, exact));
    }

    private static byte[] bytes(String value) throws Exception {
        var output = new ByteArrayOutputStream();
        try (var writer = new DataOutputStream(output)) { writer.writeUTF(value); }
        return output.toByteArray();
    }

    private static final class Client extends PlayerConnection {
        final Player player;

        Client(UUID id, String name) {
            player = new Player(this, new GameProfile(id, name));
            setPlayer(player);
            setServerState(ConnectionState.PLAY);
            setClientState(ConnectionState.PLAY);
        }

        @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        @Override public void sendPacket(SendablePacket packet) {}
    }
}
