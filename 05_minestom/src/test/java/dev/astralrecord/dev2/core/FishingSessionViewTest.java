package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.fishing.service.FishingFixtures;
import dev.astralrecord.dev2.feature.fishing.service.FishingGeneration;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public final class FishingSessionViewTest {
    @Test public void requiresTheCurrentAccountLeaseAndPublishedInventoryGeneration() throws Exception {
        MinecraftServer.init();
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var channel = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        channel.setClientState(ConnectionState.PLAY);
        channel.setServerState(ConnectionState.PLAY);
        var player = new Player(channel, new GameProfile(UUID.randomUUID(), "FishSession"));
        channel.setPlayer(player);
        try {
            player.setInstance(world, new Pos(3, 64, 3)).get(5, TimeUnit.SECONDS);
            var session = new PlayerSessions.Session();
            var account = UUID.randomUUID();
            var lease = UUID.randomUUID();
            session.character = new CharacterState(player.getUuid(), account, "fixture", 0, 0, 1, 0,
                    "adventurer", "冒険者", 1, 0, 0, 0, 0, 0, false, Map.of(), List.of(), Map.of(),
                    List.of(), List.of(), new CharacterHealth(20, Map.of()));
            session.leaseId = lease;
            session.leaseAccount = account;
            session.inventoryDefinitions = masters();
            var generation = new FishingGeneration(session.inventoryDefinitions.revision(), FishingFixtures.catalog());
            var source = new FishingSessionView(ignored -> session, current -> current == world ? "fixture_world" : null,
                    () -> generation);
            assertNull(source.apply(player)); // 入場中
            session.joining = false;
            var ready = source.apply(player);
            assertNotNull(ready);
            assertEquals(generation.revision(), ready.itemRevision());
            assertEquals(session.connectionIdentity(), ready.connection());
            assertEquals(lease, ready.lease());
            assertNotEquals(session.connectionIdentity(), new PlayerSessions.Session().connectionIdentity());
            session.leaseAccount = UUID.randomUUID();
            assertNull(source.apply(player)); // 別キャラのリース
            session.leaseAccount = account;
            session.uncertainInventory = true;
            assertNull(source.apply(player));
            session.uncertainInventory = false;
            var racing = new FishingSessionView(ignored -> session, current -> "fixture_world", () -> {
                session.leaseId = UUID.randomUUID();
                return generation;
            });
            assertNull(racing.apply(player)); // 読み取り中にリースが変わった
            session.departed = true;
            assertNull(source.apply(player));
        } finally {
            player.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(world);
        }
    }

    private static MasterData.Snapshot masters() throws IOException {
        return new MasterData(path -> JsonParser.parseString(switch (path) {
            case "master-data/health" -> """
                    {"lastSeedRunId":"00000000-0000-0000-0000-000000000005",
                     "lastSeedRunStatus":"SUCCEEDED","lastSucceededAt":"2026-12-05T00:00:00Z"}
                    """;
            case "master-data/runtime-filebase" -> "{\"schemaVersion\":1,\"files\":[]}";
            case "Class/details?offset=0&limit=100",
                 "Class/details?offset=0&limit=1&generation=fixture",
                 "Skill/details?offset=0&limit=100&generation=fixture",
                 "Item/details?offset=0&limit=100&generation=fixture" ->
                    "{\"generation\":\"fixture\",\"total\":0,\"items\":[]}";
            default -> throw new IOException("Unexpected fixture request: " + path);
        })).refresh();
    }
}
