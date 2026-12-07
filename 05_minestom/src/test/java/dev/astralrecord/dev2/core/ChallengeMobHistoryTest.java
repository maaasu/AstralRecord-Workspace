package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.challenge.ChallengeCatalog;
import dev.astralrecord.dev2.feature.challenge.ChallengeRuns;
import dev.astralrecord.dev2.feature.challenge.ChallengeType;
import dev.astralrecord.dev2.feature.channelboost.ChannelBoosts;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.mob.FieldMobFixture;
import dev.astralrecord.dev2.feature.party.PartyFeature;
import dev.astralrecord.dev2.infrastructure.api.ActivityTransportFixture;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import net.minestom.server.MinecraftServer;
import net.minestom.server.ServerProcess;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.entity.EntityDamageEvent;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class ChallengeMobHistoryTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test public void bossAndDungeonExperienceUseTheNormalMobRoundingAndRate() {
        for (var type : List.of(ChallengeType.BOSS, ChallengeType.DUNGEON)) {
            assertEquals(15, ChallengeActions.challengeExperience(type, 16, 12, 10, 110));
            assertEquals(18, ChallengeActions.challengeExperience(type, 16, 12, 10, 130));
            assertEquals(15, ChallengeActions.challengeExperience(type, 100, 80, 10, 150));
            assertEquals(0, ChallengeActions.challengeExperience(type, 1, 80, 10, 49));
            assertEquals(0, ChallengeActions.challengeExperience(type, 0, 10, 10, 200));
        }
        assertEquals(16, ChallengeActions.challengeExperience(ChallengeType.DEFENSE, 16, 12, 10, 110));
    }

    @Test public void idleChallengeMobKillsKeepProgressWithoutRollingEconomicRewards() {
        var active = new ChallengeActions.ChallengeKillLoot(10,
                List.of(new dev.astralrecord.dev2.feature.challenge.ChallengeLoot.Reward("fixture", 2)), 25);
        for (var type : List.of(ChallengeType.BOSS, ChallengeType.DUNGEON)) {
            assertSame(active, ChallengeActions.challengeKillLoot(type, false, () -> active));
            assertEquals(new ChallengeActions.ChallengeKillLoot(0, List.of(), 0),
                    ChallengeActions.challengeKillLoot(type, true, () -> {
                        throw new AssertionError("idle recipients must not roll items or gold");
                    }));
        }
        assertSame(active, ChallengeActions.challengeKillLoot(ChallengeType.DEFENSE, true, () -> active));
    }

    @Test public void cancelledLethalHitRecordsRemainingHealthAndDeathOnlyOnce() throws Exception {
        var process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        var sessions = new PlayerSessions();
        try {
            var root = temporary.getRoot().toPath();
            var storage = new StorageTransportFixture();
            var batches = new CopyOnWriteArrayList<JsonObject>();
            var api = ActivityTransportFixture.connect(root, storage, batches);
            var masters = StorageTransportFixture.masterData();
            masters.refresh();
            var player = player(storage.playerId());
            var lobby = process.instance().createInstanceContainer();
            player.setInstance(lobby, new Pos(1, 64, 1)).join();
            // このケースでは穴への落下でなく、挑戦中の死亡時だけフィールドの脅威が消えることを確認する。
            lobby.setBlock(2, 63, 1, net.minestom.server.instance.block.Block.STONE);
            var fieldMob = FieldMobFixture.spawn(lobby, new Pos(2, 64, 1));
            fieldMob.recordAttacker(player.getUuid(), 20);
            var session = sessions.begin(player);
            session.character = api.loadCharacter(player.getUuid(), masters.snapshot()).state();
            session.joining = false;
            sessions.activity.start(api);
            var actions = new ChallengeActions(root, api, masters, null, sessions, null, null, null,
                    new AdminCommandAccess(api, sessions, null), null, null, new FieldAfk(System::currentTimeMillis));
            try {
                // コマンドの入場審査を経由せず、実際のイベントリスナーに接続された挑戦を開始する。
                var field = ChallengeActions.class.getDeclaredField("runs");
                field.setAccessible(true);
                var runs = (ChallengeRuns) field.get(actions);
                var raw = JsonParser.parseString("""
                        {"generation":{"roomCount":{"min":3,"max":3}},"encounter":{"mobsPerRoom":{"min":1,"max":1},
                         "normalMobPool":[{"mobId":"mob:test","level":1,"weight":1}],"bossMobId":"mob:boss","bossMobLevel":2}}
                        """).getAsJsonObject();
                var dungeon = new ChallengeCatalog.Definition(ChallengeType.DUNGEON, "test", "試験",
                        new ChallengeCatalog.Entrance("lobby", Pos.ZERO, 5), null, null, null,
                        1, 4, 900, 2, 5, 1, raw);
                var started = runs.start(dungeon, UUID.randomUUID(), List.of(player), player);
                await(process, started::isDone);
                var run = started.join();
                await(process, () -> run.state() == ChallengeRuns.State.RUNNING);
                var master = JsonParser.parseString("""
                        {"id":"challenge_boss","name":"試験ボス","entityType":"ZOMBIE","level":1,"category":"BOSS",
                         "baseStats":[{"status":"ATTACK","value":100},{"status":"ACCURACY","value":100}],
                         "ai":{"targeting":{"aggroRange":5},"combat":{"normalAttack":{"range":4,"intervalTicks":20}}}}
                        """).getAsJsonObject();
                var mob = CombatMob.challenge(master, 1, player.getPosition(), p -> p == player,
                        ignored -> CombatDefense.NONE, null, 1, 1, 0, 0);
                mob.setInstance(run.instance(), player.getPosition().add(1, 0, 0)).join();
                // 挑戦中の死亡処理で HP が 20 に戻るため、Mob 側がキャンセルを無視すれば二重に計上される。
                player.getAttribute(Attribute.MAX_HEALTH).setBaseValue(40);
                player.setHealth(33.5f);
                player.setAdditionalHearts(5);
                assertTrue(player.damage(Damage.fromEntity(mob, 35f)));
                assertEquals(3.5f, player.getHealth(), 0);
                assertEquals(0, player.getAdditionalHearts(), 0);
                assertFalse(runs.skillRevivePending(player));
                player.setHealth(33.5f);
                mob.setTarget(player);
                assertEquals(List.of(player.getUuid()), fieldMob.attackers());
                mob.update(System.nanoTime());
                player.scheduler().processTick();
                assertEquals(GameMode.SPECTATOR, player.getGameMode());
                assertEquals(20, player.getHealth(), 0);
                assertTrue(runs.skillRevivePending(player));
                assertTrue(fieldMob.attackers().isEmpty());

                // 観戦モードの通常の無敵判定を越えてリスナーに届いた追撃も検証する。
                var followUp = new EntityDamageEvent(player, Damage.fromEntity(mob, 100f), null);
                EventDispatcher.call(followUp);
                assertTrue(followUp.isCancelled());
                var takenField = ChallengeRuns.Run.class.getDeclaredField("encounterTaken");
                takenField.setAccessible(true);
                var taken = (java.util.Map<?, ?>) takenField.get(run);
                assertEquals(68.5, (Double) taken.get(player.getUuid()), 0);
                sessions.activity.stop();
                assertEquals(1, batches.size());
                var summaries = batches.getFirst().getAsJsonArray("mobDamageSummaries");
                var deaths = batches.getFirst().getAsJsonArray("mobPlayerDeaths");
                assertEquals(1, summaries.size());
                assertEquals(1, deaths.size());
                var summary = summaries.get(0).getAsJsonObject();
                assertEquals(1, summary.get("hitCount").getAsInt());
                assertEquals(33.5, summary.get("damage").getAsDouble(), 0);
                for (var event : List.of(summary, deaths.get(0).getAsJsonObject())) {
                    assertEquals("challenge_boss", event.get("mobId").getAsString());
                    assertEquals("試験ボス", event.get("mobName").getAsString());
                    assertEquals(storage.accountId().toString(),
                            event.getAsJsonObject("victim").get("accountId").getAsString());
                }
            } finally {
                var stopped = actions.suspend();
                await(process, stopped::isDone);
                stopped.join();
                actions.flush();
                actions.finish();
            }
        } finally {
            sessions.activity.stop();
            process.stop();
        }
    }

    @Test public void malformedFieldRewardsStillReachTheDefeatJournal() throws Exception {
        var process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        var root = temporary.getRoot().toPath();
        var storage = new StorageTransportFixture();
        var sessions = new PlayerSessions();
        var api = storage.connect(root);
        var masters = StorageTransportFixture.masterData();
        masters.refresh();
        var player = player(storage.playerId());
        var instance = process.instance().createInstanceContainer();
        player.setInstance(instance, new Pos(1, 64, 1)).join();
        var session = sessions.begin(player);
        session.character = api.loadCharacter(player.getUuid(), masters.snapshot()).state();
        session.joining = false;
        var release = new CompletableFuture<Void>();
        assertTrue(sessions.submit(session, release::join));
        try (var boosts = new ChannelBoosts(api, "test", ignored -> {})) {
            var quests = new QuestActions(Path.of("."), api, masters, sessions);
            var guide = new GuideActions(api, sessions, masters, null, (p, action) -> {});
            var parties = new PartyFeature(api, sessions::language, p -> true, p -> false);
            var actions = new ChallengeActions(root, api, masters, null, sessions, null, quests, parties,
                    new AdminCommandAccess(api, sessions, null), boosts, guide, new FieldAfk(System::currentTimeMillis));
            try {
                var journal = new ChallengeJournal(root);
                var drops = JsonParser.parseString("""
                        {"exp":20,"money":{"min":8,"max":8},"items":[
                            {"itemId":"broken","rate":100,"amount":"1~x"},{"itemId":"hide","rate":100}]}
                        """).getAsJsonObject();
                for (boolean invalidMoneyAndExp : List.of(false, true)) {
                    if (invalidMoneyAndExp) {
                        drops.addProperty("exp", "x");
                        drops.getAsJsonObject("money").remove("max");
                        drops.add("lootTable", new JsonObject());
                    }
                    var mob = FieldMobFixture.spawn(instance, player.getPosition(), drops);
                    actions.fieldDefeated(player, mob);
                    assertTrue(actions.flush());
                    var pending = journal.pending(player.getUuid(), storage.accountId());
                    assertEquals(invalidMoneyAndExp ? 2 : 1, pending.size());
                    var event = pending.stream().filter(e -> e.gold() == (invalidMoneyAndExp ? 0 : 8))
                            .findFirst().orElseThrow();
                    assertEquals("field_mob", event.subject());
                    assertEquals("ENEMY", event.category());
                    if (invalidMoneyAndExp) assertEquals(0, event.experience());
                    else assertTrue(event.experience() > 0);
                    assertEquals(1, event.drops().size());
                    assertEquals("hide", event.drops().getFirst().itemId());
                    assertEquals(1, event.drops().getFirst().amount());
                }
            } finally {
                actions.finish();
            }
        } finally {
            sessions.remove(player);
            release.complete(null);
            sessions.finish(session, () -> {}).join();
            sessions.shutdown(ignored -> CompletableFuture.completedFuture(null));
            process.stop();
        }
    }

    private static Player player(UUID id) {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(id, "HistoryFixture"));
        player.setHasPhysics(false);
        player.setNoGravity(true);
        return player;
    }

    private static void await(ServerProcess process, BooleanSupplier done) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!done.getAsBoolean() && System.nanoTime() < deadline) {
            process.ticker().tick(System.nanoTime());
            Thread.sleep(2);
        }
        assertTrue("挑戦の状態遷移が期限までに完了しませんでした", done.getAsBoolean());
    }
}
