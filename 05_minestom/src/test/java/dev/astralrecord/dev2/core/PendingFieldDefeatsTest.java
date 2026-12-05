package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.core.FieldDefeatRewards.Defeat;
import dev.astralrecord.dev2.core.PendingFieldDefeats.Catalog;
import dev.astralrecord.dev2.feature.challenge.ChallengeCatalog;
import dev.astralrecord.dev2.feature.challenge.ChallengeLoot.Reward;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Before;
import org.junit.Test;

public final class PendingFieldDefeatsTest {
    private record Recorded(Defeat defeat, List<Reward> items) {}

    private final List<Recorded> records = new ArrayList<>();
    private final UUID originalAccount = UUID.randomUUID();
    private final ChallengeCatalog empty = ChallengeCatalog.empty();
    private UUID selected = originalAccount;
    private boolean online = true;
    private Catalog catalog = new Catalog(empty, null);
    private String revision = "master-1";
    private PendingFieldDefeats queue;
    private Player player;

    @Before
    public void prepare() {
        MinecraftServer.init();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        player = new Player(connection, new GameProfile(UUID.randomUUID(), "fixture")) {
            @Override public boolean isOnline() { return online; }
        };
        queue = new PendingFieldDefeats(() -> catalog.atRevision(revision), ignored -> selected,
                ignored -> online ? selected : null, (defeat, items) -> records.add(new Recorded(defeat, items)));
    }

    @Test
    public void waitsForTheMatchingRevisionBeforeRecordingTheOriginalReward() {
        var defeat = defeat(false, "{}");
        queue.submit(defeat);
        queue.drain();
        assertTrue(records.isEmpty());

        catalog = new Catalog(empty, revision);
        revision = "master-2";
        queue.drain();
        assertTrue(records.isEmpty());

        catalog = new Catalog(empty, revision);
        queue.drain();
        queue.drain();
        assertEquals(List.of(new Recorded(defeat, List.of(new Reward("hide", 1, 50d)))), records);
        assertEquals(15, records.getFirst().defeat().experience());
        assertEquals(8, records.getFirst().defeat().gold());
    }

    @Test
    public void defersRollExceptionsAndOnlyFallsBackWhileTheCatalogMatches() {
        var defeat = defeat(false, """
                {"lootTable":"loot_table:missing"}
                """);
        catalog = new Catalog(empty, revision);
        queue.submit(defeat);
        assertTrue(records.isEmpty());
        revision = "master-2";
        queue.drain();
        assertTrue(records.isEmpty());
        catalog = new Catalog(empty, revision);
        queue.drain();
        assertEquals(List.of(new Recorded(defeat, List.of(new Reward("hide", 1, 50d)))), records);
        assertThrows(IllegalArgumentException.class, () -> defeat.roll(empty, true, new Random(3)));
    }

    @Test
    public void discardsDefeatsFromAnOldCharacterOrDisconnectedPlayer() {
        queue.submit(defeat(false, "{}"));
        selected = UUID.randomUUID();
        queue.drain();
        selected = originalAccount;
        queue.submit(defeat(false, "{}"));
        online = false;
        queue.drain();
        online = true;
        catalog = new Catalog(empty, revision);
        queue.drain();
        assertTrue(records.isEmpty());
    }

    @Test
    public void recordsAfkKillsWithZeroRewardsEvenWhenTheLootTableIsMissing() {
        var defeat = defeat(true, """
                {"lootTable":"loot_table:missing"}
                """);
        queue.submit(defeat);
        catalog = new Catalog(empty, revision);
        queue.drain();
        assertEquals(List.of(new Recorded(defeat, List.of())), records);
        assertEquals(0, records.getFirst().defeat().experience());
        assertEquals(0, records.getFirst().defeat().gold());
        assertTrue(defeat.roll(empty, true, new Random(3)).isEmpty());
    }

    private Defeat defeat(boolean afk, String json) {
        var drops = JsonParser.parseString(json).getAsJsonObject();
        drops.add("items", JsonParser.parseString("""
                [{"itemId":"item:hide","rate":50}]
                """));
        return new Defeat(player, originalAccount, UUID.randomUUID(), "mob", 10, "ENEMY", 15, 8, drops, 25, 160, afk);
    }
}
