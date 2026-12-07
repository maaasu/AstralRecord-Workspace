package dev.astralrecord.dev2.feature.challenge;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.mob.DungeonMobProfile;

import net.minestom.server.MinecraftServer;
import net.minestom.server.ServerProcess;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.collision.CollisionUtils;
import net.minestom.server.entity.*;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;

import org.junit.Test;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;

public class ChallengeRunsTest {
    @Test
    public void preparingDungeonAbandonsIfRemainingPartyIsTooSmall() throws Exception {
        checkPreparingDungeonAfterMemberSwitchesWorld(2, false);
    }

    @Test
    public void preparingDungeonKeepsEligiblePlayersIfMinimumIsMet() throws Exception {
        checkPreparingDungeonAfterMemberSwitchesWorld(1, false);
    }

    @Test
    public void countdownNotificationFailureDoesNotStrandTheReadyFuture() throws Exception {
        checkPreparingDungeonAfterMemberSwitchesWorld(1, true);
    }

    private void checkPreparingDungeonAfterMemberSwitchesWorld(int minimum, boolean badNotice) throws Exception {
        ServerProcess process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var lobby = process.instance().createInstanceContainer();
            var other = process.instance().createInstanceContainer();
            var leader = player("Stays");
            var member = player("Leaves");
            var origin = new Pos(1, 64, 1);
            var destination = new Pos(17, 64, 19);
            leader.setInstance(lobby, origin).join();
            member.setInstance(lobby, origin).join();
            var outcomes = new ArrayList<ChallengeRuns.Outcome>();
            var excluded = new ArrayList<Player>();
            var countdowns = new ArrayList<String>();
            var notices = new ArrayList<String>();
            var runs = new ChallengeRuns(Path.of("."), null, new ChallengeRuns.Hooks() {
                @Override public void entryExcluded(ChallengeRuns.Run run, Player player) {
                    excluded.add(player);
                }

                @Override public void countdown(ChallengeRuns.Run run, Player player, int seconds) {
                    countdowns.add(player.getUsername() + ":" + seconds);
                }

                @Override public void notice(Player player, ChallengeRuns.Notice notice, int value) {
                    notices.add(player.getUsername() + ":" + notice + ":" + value);
                    if (badNotice && notice == ChallengeRuns.Notice.COUNTDOWN_START)
                        throw new IllegalArgumentException("fixture: challenge_countdown_announced is unavailable");
                }

                @Override public boolean isCurrent(Player player) { return true; }

                @Override public CompletableFuture<? extends Entity> spawn(
                        Instance instance, String mobId, int level, Pos position) {
                    throw new AssertionError("中止した挑戦で敵を出現させない");
                }

                @Override public void resolved(ChallengeRuns.Run run, ChallengeRuns.Outcome outcome,
                                               List<Player> eligible) {
                    assertTrue(eligible.isEmpty());
                    outcomes.add(outcome);
                }
            });

            var leaderSpawns = new ArrayList<Instance>();
            MinecraftServer.getGlobalEventHandler().addListener(PlayerSpawnEvent.class, event -> {
                if (event.getPlayer() == leader) leaderSpawns.add(event.getSpawnInstance());
            });
            var ready = runs.start(definition(0, minimum), UUID.randomUUID(), List.of(leader, member), leader);
            var run = runs.find(member).orElseThrow();
            assertEquals(ChallengeRuns.State.PREPARING, run.state());
            assertTrue(runs.partyMutationBlocked(leader.getUuid()));
            assertTrue(runs.partyMutationBlocked(member.getUuid()));
            member.setInstance(other, destination).join();
            await(process, ready::isDone);

            assertSame(other, member.getInstance());
            assertTrue(destination.samePoint(member.getPosition()));
            assertTrue(runs.find(member).isEmpty());
            assertFalse(runs.partyMutationBlocked(member.getUuid()));
            if (minimum == 2) {
                assertTrue("必要人数を満たさなければ開始しない", ready.isCompletedExceptionally());
                await(process, () -> run.state() == ChallengeRuns.State.CLOSED);
                assertSame(lobby, leader.getInstance());
                assertTrue("残ったメンバーも一度も転送しない", leaderSpawns.isEmpty());
                assertTrue(countdowns.isEmpty());
                assertTrue(notices.isEmpty());
                assertEquals(List.of(ChallengeRuns.Outcome.ABANDONED), outcomes);
            } else {
                assertSame(run, ready.join());
                assertSame(run.instance(), leader.getInstance());
                assertEquals(List.of(leader), run.members());
                assertEquals(List.of(member), excluded);
                assertEquals(ChallengeRuns.State.COUNTDOWN, run.state());
                assertTrue(runs.partyMutationBlocked(leader.getUuid()));
                assertTrue(countdowns.contains("Stays:10"));
                assertEquals(List.of("Stays:COUNTDOWN_START:10"), notices);
                assertTrue(countdowns.stream().allMatch(e -> e.startsWith("Stays:")));
                assertTrue(outcomes.isEmpty());
                runs.stop(run);
                await(process, () -> run.state() == ChallengeRuns.State.CLOSED);
            }
            assertSame(other, member.getInstance());
            assertTrue(runs.find(leader).isEmpty());
            assertFalse(runs.partyMutationBlocked(leader.getUuid()));
            assertFalse(process.instance().getInstances().contains(run.instance()));

            member.remove();
            leader.remove();
            process.instance().unregisterInstance(other);
            process.instance().unregisterInstance(lobby);
        } finally {
            process.stop();
        }
    }

    @Test
    public void reservationsRoomsRewardsAndClosingAreIsolated() throws Exception {
        ServerProcess process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var lobby = process.instance().createInstanceContainer();
            var first = player("First");
            var second = player("Second");
            var ally = player("Ally");
            var viewer = player("Viewer");
            first.setInstance(lobby, new Pos(1, 64, 1)).join();
            second.setInstance(lobby, new Pos(3, 64, 3)).join();
            ally.setInstance(lobby, new Pos(5, 64, 5)).join();
            viewer.setInstance(lobby, new Pos(7, 64, 7)).join();
            var mobs = new HashMap<Instance, Entity>();
            var outcomes = new HashMap<UUID, List<ChallengeRuns.Outcome>>();
            var runs =
                    new ChallengeRuns(
                            Path.of("."),
                            null,
                            new ChallengeRuns.Hooks() {
                                public boolean isCurrent(Player p) {
                                    return true;
                                }

                                public CompletableFuture<? extends Entity> spawn(
                                        Instance instance, String id, int level, Pos pos) {
                                    Entity mob = new Entity(EntityType.ZOMBIE);
                                    mobs.put(instance, mob);
                                    return mob.setInstance(instance, pos).thenApply(v -> mob);
                                }

                                public void resolved(
                                        ChallengeRuns.Run run,
                                        ChallengeRuns.Outcome outcome,
                                        List<Player> players) {
                                    outcomes.computeIfAbsent(run.id(), k -> new ArrayList<>())
                                            .add(outcome);
                                }
                            });
            var def = definition();
            var fa = runs.start(definition(2), new UUID(0, 17), List.of(first, ally), first);
            assertTrue(
                    runs.start(def, UUID.randomUUID(), List.of(first), first)
                            .isCompletedExceptionally());
            var fb = runs.start(def, new UUID(0, 194), List.of(second), second);
            await(process, () -> fa.isDone() && fb.isDone());
            var a = fa.join();
            var b = fb.join();
            assertNotSame(a.instance(), b.instance());
            var marker = first.getPosition().add(0, 4, 0);
            b.instance().loadChunk(marker).join();
            a.instance().setBlock(marker, Block.GOLD_BLOCK);
            assertNotEquals(Block.GOLD_BLOCK, b.instance().getBlock(marker));
            var before = runs.dungeonMap(first, a);
            assertEquals(2, before.rooms().stream().filter(r -> r.state() == DungeonMapRoomState.LOCKED).count());
            for (int tick = 0; tick < 10; tick++) {
                runs.tick(a);
                runs.tick(b);
            }
            assertTrue(mobs.isEmpty());
            assertEquals(1, a.stage());
            var rooms =
                    new DungeonRooms(
                            def.raw(),
                            a.id().getMostSignificantBits() ^ a.id().getLeastSignificantBits(), DungeonMobProfile::standard);
            int normal = normalRoom(rooms);
            int bossRoom = rooms.layout.bossRoomId();
            assertEquals(DungeonMapRoomState.AVAILABLE, runs.dungeonMap(first, a).rooms().get(normal).state());
            var availableGuide = runs.roomGuides(a).get(normal);
            assertEquals(normal + 1, availableGuide.number());
            assertEquals(DungeonMapRoomState.AVAILABLE, availableGuide.state());
            assertTrue(availableGuide.position().y() > rooms.layout.baseY() + 1);
            assertTrue(availableGuide.position().y() < rooms.layout.baseY() + rooms.layout.roomHeight() - 1);
            assertFalse(runs.teleportToClearedRoom(first, a, bossRoom));
            assertTrue(runs.teleportToClearedRoom(first, a, rooms.layout.startRoomId()));
            assertTrue(runs.spectate(viewer, a));
            await(process, () -> viewer.getInstance() == a.instance());
            runs.moved(viewer, rooms.center(normal));
            assertTrue(mobs.isEmpty());
            assertFalse(runs.joinEmergency(ally, a, normal));
            var emergency = runs.emergency(first, a, normal);
            await(process, emergency::isDone);
            assertTrue(emergency.join());
            assertTrue(runs.joinEmergency(ally, a, normal));
            assertFalse(runs.joinEmergency(ally, a, normal));
            assertTrue(runs.dungeonMap(first, a).cooldown() > 0);
            var bRooms =
                    new DungeonRooms(
                            def.raw(),
                            b.id().getMostSignificantBits() ^ b.id().getLeastSignificantBits(), DungeonMobProfile::standard);
            runs.moved(second, bRooms.center(normalRoom(bRooms)));
            await(process, () -> mobs.size() == 2);
            assertEquals(DungeonMapRoomState.ACTIVE, runs.dungeonMap(first, a).rooms().get(normal).state());
            assertEquals(DungeonMapRoomState.ACTIVE, runs.roomGuides(a).get(normal).state());
            assertFalse(runs.teleportToClearedRoom(first, a, rooms.layout.startRoomId()));
            var aGate = gateOfFixture(rooms);
            var bGate = gateOfFixture(bRooms);
            assertEquals(Block.IRON_BARS, a.instance().getBlock(aGate.visual()));
            assertEquals("鉄格子とは別に衝突を保証する", Block.BARRIER, a.instance().getBlock(aGate.barrier()));
            assertEquals(Block.BARRIER, b.instance().getBlock(bGate.barrier()));
            assertTrue(aGate.blocks(a.instance()));
            assertTrue(bGate.blocks(b.instance()));
            Entity firstMob = mobs.get(a.instance());
            assertNull(a.victorySummary());
            assertNull(a.victoryDefeatedMobId());
            assertFalse(runs.recordDamage(second, firstMob, 90));
            assertFalse(runs.recordDamage(first, firstMob, Float.NaN));
            assertTrue(runs.recordDamage(first, firstMob, 4.5f));
            assertTrue(runs.recordDamage(second, mobs.get(b.instance()), 30f));
            assertTrue(runs.defeated(firstMob, first));
            assertFalse(a.finalRewardCandidate(firstMob.getUuid()));
            assertFalse(runs.defeated(firstMob, first));
            await(process, () -> a.stage() == 2);
            assertEquals(1, b.stage());
            assertEquals(Block.AIR, a.instance().getBlock(aGate.visual()));
            assertEquals(Block.AIR, a.instance().getBlock(aGate.barrier()));
            assertFalse(aGate.blocks(a.instance()));
            assertTrue(bGate.blocks(b.instance()));
            assertFalse(runs.emergency(first, a, bossRoom).join());
            assertEquals(DungeonMapRoomState.CLEARED, runs.dungeonMap(first, a).rooms().get(normal).state());
            assertEquals(DungeonMapRoomState.CLEARED, runs.roomGuides(a).get(normal).state());
            assertEquals(DungeonMapRoomState.ACTIVE, runs.roomGuides(b).get(normalRoom(bRooms)).state());
            assertTrue(runs.teleportToClearedRoom(first, a, normal));
            assertEquals(rooms.center(normal), first.getPosition());
            runs.moved(first, rooms.center(bossRoom));
            await(process, () -> mobs.get(a.instance()) != firstMob);
            Entity boss = mobs.get(a.instance());
            assertTrue(runs.recordTaken(first, 5.5));
            assertTrue(runs.recordTaken(first, 1.25));
            assertTrue(runs.recordTaken(second, 99));
            assertFalse(runs.recordTaken(viewer, 10));
            assertFalse(runs.recordTaken(first, Double.POSITIVE_INFINITY));
            a.instance().loadChunk(ally.getPosition()).join();
            assertTrue(runs.death(ally));
            assertTrue(runs.reviveWithSkill(ally, ally.getPosition()));
            assertTrue(runs.death(ally));
            assertTrue(runs.death(ally)); // 入力が重複しても同じ死亡は一度だけ。
            assertFalse(runs.recordHealing(first, ally, 20f)); // 観戦中は集計対象外。
            assertFalse(runs.recordHealing(first, second, 20f)); // 別の挑戦。
            assertFalse(runs.recordHealing(first, first, Float.NaN));
            assertTrue(runs.recordHealing(first, first, 5.25f));
            assertTrue(runs.recordDamage(first, boss, 7.25f));
            assertTrue(runs.defeated(boss, first));
            assertFalse(runs.defeated(boss, first));
            await(process, () -> a.state() == ChallengeRuns.State.RESULT);
            var result = a.victorySummary();
            assertNotNull(result);
            assertEquals(boss.getUuid(), a.victoryDefeatedMobId());
            assertTrue(a.finalRewardCandidate(boss.getUuid()));
            assertFalse(b.finalRewardCandidate(boss.getUuid()));
            assertNull(b.victoryDefeatedMobId());
            assertEquals(11.75, result.damageFor(first.getUuid()), 0.0);
            assertEquals(0.0, result.damageFor(second.getUuid()), 0.0);
            assertEquals(1, result.deathsFor(ally.getUuid()));
            assertEquals(0, result.deathsFor(first.getUuid()));
            assertEquals(0, result.deathsFor(second.getUuid()));
            assertEquals(5.25, result.healingFor(first.getUuid()), 0.0);
            assertEquals(0.0, result.healingFor(ally.getUuid()), 0.0);
            assertFalse(runs.recordHealing(first, first, 20f));
            assertEquals(List.of(first.getUuid(), ally.getUuid()),
                    result.roster().stream().map(ChallengeRuns.ResultMember::id).toList());
            assertEquals(6.75, result.takenFor(first.getUuid()), 0.0);
            assertEquals(0.0, result.takenFor(second.getUuid()), 0.0);
            assertFalse(runs.recordTaken(first, 55d));
            assertFalse(runs.recordDamage(first, boss, 8));
            assertSame(result, a.victorySummary());
            assertEquals(30, a.victoryReturnSeconds());
            runs.tick(a);
            assertEquals(29, a.victoryReturnSeconds());
            assertSame(result, a.victorySummary());
            assertNull(b.victorySummary());
            assertEquals(DungeonMapRoomState.CLEARED, runs.dungeonMap(first, a).rooms().get(bossRoom).state());
            assertEquals(Block.CHEST, a.instance().getBlock(a.rewardPosition()));
            runs.stop(a);
            runs.stop(a);
            await(process, () -> a.state() == ChallengeRuns.State.CLOSED);
            assertTrue(runs.roomGuides(a).isEmpty());
            assertFalse(runs.roomGuides(b).isEmpty());
            assertSame(lobby, first.getInstance());
            assertSame(lobby, viewer.getInstance());
            assertEquals(List.of(ChallengeRuns.Outcome.VICTORY), outcomes.get(a.id()));
            assertEquals(ChallengeRuns.State.RUNNING, b.state());
            assertNull(process.instance().getInstance(a.instance().getUuid()));
            assertSame(b.instance(), process.instance().getInstance(b.instance().getUuid()));
            assertTrue(bGate.blocks(b.instance()));
            assertTrue(runs.death(second));
            await(process, () -> b.state() == ChallengeRuns.State.CLOSED);
            assertEquals(List.of(ChallengeRuns.Outcome.DEFEAT), outcomes.get(b.id()));
            assertTrue(runs.active().isEmpty());
            var interrupted = runs.start(def, UUID.randomUUID(), List.of(first), first);
            var shutdown = runs.shutdown();
            assertFalse(runs.reopen());
            await(process, shutdown::isDone);
            shutdown.join();
            assertTrue(interrupted.isCompletedExceptionally());
            assertTrue(runs.active().isEmpty());
            assertTrue(runs.start(def, UUID.randomUUID(), List.of(first), first).isCompletedExceptionally());

            assertTrue(runs.reopen());
            var restarted = runs.start(def, UUID.randomUUID(), List.of(first), first);
            await(process, restarted::isDone);
            var reopenedRun = restarted.join();
            var secondShutdown = runs.shutdown();
            assertFalse(secondShutdown.isDone());
            await(process, secondShutdown::isDone);
            secondShutdown.join();
            assertEquals(ChallengeRuns.State.CLOSED, reopenedRun.state());
            assertSame(lobby, first.getInstance());
            assertTrue(runs.active().isEmpty());
            first.remove();
            second.remove();
            ally.remove();
            viewer.remove();
            process.instance().unregisterInstance(lobby);
        } finally {
            process.stop();
        }
    }

    @Test
    public void skillRevivalWaivesOnlyTheCurrentPendingDeathAndLeavesAutomaticRevivalUnchanged()
            throws Exception {
        ServerProcess process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var lobby = process.instance().createInstanceContainer();
            var participant = player("Revival");
            participant.setGameMode(GameMode.ADVENTURE);
            participant.setInstance(lobby, new Pos(1, 64, 1)).join();
            var modeAccount = new java.util.concurrent.atomic.AtomicReference<>(UUID.randomUUID());
            var outcomes = new ArrayList<ChallengeRuns.Outcome>();
            var runs = new ChallengeRuns(Path.of("."), null, new ChallengeRuns.Hooks() {
                @Override public boolean isCurrent(Player player) { return player == participant; }

                @Override public UUID accountId(Player player) { return modeAccount.get(); }

                @Override public CompletableFuture<? extends Entity> spawn(
                        Instance instance, String mobId, int level, Pos position) {
                    throw new AssertionError("復活試験中に敵を起動しません");
                }

                @Override public void resolved(ChallengeRuns.Run run, ChallengeRuns.Outcome outcome,
                                               List<Player> eligible) {
                    outcomes.add(outcome);
                }
            });
            var started = runs.start(definition(1), UUID.randomUUID(), List.of(participant), participant);
            await(process, started::isDone);
            var run = started.join();
            for (int index = 0; index < 10; index++) runs.tick(run);
            assertEquals(ChallengeRuns.State.RUNNING, run.state());

            Pos death = participant.getPosition().add(1.25, 0, 0.5).withView(123, -15);
            participant.teleport(death).join();
            participant.getAttribute(Attribute.MAX_HEALTH).setBaseValue(64);
            participant.setHealth(1);
            assertTrue(runs.death(participant));
            assertTrue(runs.skillRevivePending(participant));
            assertTrue(runs.claimSkillReviveNotice(participant));
            assertTrue(runs.death(participant));
            assertFalse(runs.claimSkillReviveNotice(participant));
            assertEquals(GameMode.SPECTATOR, participant.getGameMode());
            assertFalse(runs.reviveWithSkill(participant, death.add(0.25, 0, 0)));

            UUID account = modeAccount.getAndSet(UUID.randomUUID());
            assertFalse(runs.skillRevivePending(participant));
            assertFalse(runs.reviveWithSkill(participant, death));
            modeAccount.set(account);

            Pos spectator = death.add(0, 1, 0).withView(0, 0);
            participant.teleport(spectator).join();
            assertTrue(runs.reviveWithSkill(participant, death.asVec().asPos()));
            assertEquals(death, participant.getPosition());
            assertEquals(GameMode.ADVENTURE, participant.getGameMode());
            assertEquals(64f, participant.getHealth(), 0);
            assertFalse(runs.skillRevivePending(participant));
            assertFalse(runs.reviveWithSkill(participant, death));

            participant.teleport(spectator).join();
            participant.setHealth(23);
            for (int index = 0; index < 6; index++) runs.tick(run);
            assertEquals(spectator, participant.getPosition());
            assertEquals(23f, participant.getHealth(), 0);

            assertTrue(runs.death(participant));
            assertTrue(runs.claimSkillReviveNotice(participant));
            assertEquals(ChallengeRuns.State.RUNNING, run.state());
            for (int index = 0; index < 5; index++) runs.tick(run);
            assertEquals(GameMode.ADVENTURE, participant.getGameMode());
            assertEquals(20f, participant.getHealth(), 0);
            assertFalse(runs.reviveWithSkill(participant, spectator));

            assertTrue(runs.death(participant));
            assertFalse(runs.skillRevivePending(participant));
            assertFalse(runs.claimSkillReviveNotice(participant));
            assertEquals(List.of(ChallengeRuns.Outcome.DEFEAT), outcomes);
            var shutdown = runs.shutdown();
            await(process, shutdown::isDone);
            participant.remove();
            process.instance().unregisterInstance(lobby);
        } finally {
            process.stop();
        }
    }

    @Test
    public void reconnectCannotSpendTheOldConnectionsPendingSkillRevival() throws Exception {
        ServerProcess process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var lobby = process.instance().createInstanceContainer();
            var original = player("BeforeReconnect");
            original.setGameMode(GameMode.ADVENTURE);
            original.setInstance(lobby, new Pos(1, 64, 1)).join();
            var active = new java.util.concurrent.atomic.AtomicReference<>(original);
            UUID account = UUID.randomUUID();
            var runs = new ChallengeRuns(Path.of("."), null, new ChallengeRuns.Hooks() {
                @Override public boolean isCurrent(Player player) { return active.get() == player; }

                @Override public UUID accountId(Player player) { return account; }

                @Override public CompletableFuture<? extends Entity> spawn(
                        Instance instance, String mobId, int level, Pos position) {
                    var mob = new Entity(EntityType.ZOMBIE);
                    return mob.setInstance(instance, position).thenApply(ignored -> mob);
                }

                @Override public void resolved(ChallengeRuns.Run run, ChallengeRuns.Outcome outcome,
                                               List<Player> eligible) {}
            });
            var boss = new ChallengeCatalog.Definition(ChallengeType.BOSS, "test", "試験",
                    new ChallengeCatalog.Entrance("lobby", Pos.ZERO, 5), "astral_observatory",
                    new Pos(1, 64, 1), new Pos(6, 64, 6), 1, 2, 900, 1, 5, 1, new com.google.gson.JsonObject());
            var started = runs.start(boss, UUID.randomUUID(), List.of(original), original);
            await(process, started::isDone);
            var run = started.join();
            for (int index = 0; index < 10; index++) runs.tick(run);
            Pos death = original.getPosition();
            assertTrue(runs.death(original));
            assertTrue(runs.claimSkillReviveNotice(original));
            runs.disconnected(original);
            UUID playerId = original.getUuid();
            original.remove();

            var returned = player("AfterReconnect", playerId);
            active.set(returned);
            returned.setInstance(lobby, new Pos(2, 64, 2)).join();
            assertTrue(runs.reconnect(returned));
            await(process, () -> returned.getInstance() == run.instance());
            returned.setGameMode(GameMode.SPECTATOR);
            assertFalse(runs.skillRevivePending(returned));
            assertFalse(runs.claimSkillReviveNotice(returned));
            assertFalse(runs.reviveWithSkill(returned, death));
            for (int index = 0; index < 5; index++) runs.tick(run);
            assertEquals(GameMode.ADVENTURE, returned.getGameMode());
            assertEquals(20f, returned.getHealth(), 0);

            var shutdown = runs.shutdown();
            await(process, shutdown::isDone);
            returned.remove();
            process.instance().unregisterInstance(lobby);
        } finally {
            process.stop();
        }
    }

    @Test public void bossVictoryRevivesDownedMemberBeforeRewardsWithoutChangingOtherPlayers() throws Exception {
        ServerProcess process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var lobby = process.instance().createInstanceContainer();
            var fallen = player("FallenOnVictory");
            var attacker = player("BossVictor");
            fallen.setGameMode(GameMode.ADVENTURE);
            attacker.setGameMode(GameMode.ADVENTURE);
            fallen.setInstance(lobby, new Pos(1, 64, 1)).join();
            attacker.setInstance(lobby, new Pos(2, 64, 1)).join();
            var bossEntity = new java.util.concurrent.atomic.AtomicReference<Entity>();
            var rewards = new java.util.concurrent.atomic.AtomicBoolean();
            var runs = new ChallengeRuns(Path.of("."), null, new ChallengeRuns.Hooks() {
                public boolean isCurrent(Player player) { return true; }
                public CompletableFuture<Entity> spawn(Instance arena, String id, int level, Pos pos) {
                    var mob = new Entity(EntityType.ZOMBIE);
                    return mob.setInstance(arena, pos).thenApply(ignored -> { bossEntity.set(mob); return mob; });
                }
                public void resolved(ChallengeRuns.Run run, ChallengeRuns.Outcome outcome, List<Player> eligible) {
                    if (outcome != ChallengeRuns.Outcome.VICTORY) return;
                    assertTrue(eligible.contains(fallen));
                    assertEquals(GameMode.ADVENTURE, fallen.getGameMode());
                    assertEquals(GameMode.ADVENTURE, attacker.getGameMode());
                    assertEquals(1, run.victorySummary().deathsFor(fallen.getUuid()));
                    assertEquals(0, run.victorySummary().deathsFor(attacker.getUuid()));
                    rewards.set(true);
                }
            });
            var boss = new ChallengeCatalog.Definition(ChallengeType.BOSS, "test", "試験",
                    new ChallengeCatalog.Entrance("lobby", Pos.ZERO, 5), "astral_observatory",
                    new Pos(1, 64, 1), new Pos(6, 64, 6), 1, 2, 900, 3, 20, 1, new com.google.gson.JsonObject());
            var started = runs.start(boss, UUID.randomUUID(), List.of(fallen, attacker), attacker);
            await(process, started::isDone);
            var run = started.join();
            for (int index = 0; index < 10; index++) runs.tick(run);
            await(process, () -> bossEntity.get() != null);
            assertTrue(runs.death(fallen));
            assertEquals(GameMode.SPECTATOR, fallen.getGameMode());
            for (int second = 0; second < 20; second++) runs.tick(run);
            assertEquals(GameMode.ADVENTURE, fallen.getGameMode());
            assertTrue(runs.death(fallen));
            assertEquals(GameMode.SPECTATOR, fallen.getGameMode());
            assertTrue(runs.defeated(bossEntity.get(), attacker));
            await(process, rewards::get);
            assertTrue(run.finalRewardCandidate(bossEntity.get().getUuid()));
            assertEquals(bossEntity.get().getUuid(), run.victoryDefeatedMobId());
            assertEquals(ChallengeRuns.State.RESULT, run.state());
            assertFalse(runs.skillRevivePending(fallen));
            assertSame(run.instance(), fallen.getInstance());
            var shutdown = runs.shutdown();
            await(process, shutdown::isDone);
            assertSame(lobby, fallen.getInstance());
            fallen.remove();
            attacker.remove();
            process.instance().unregisterInstance(lobby);
        } finally {
            process.stop();
        }
    }

    @Test public void returnGateRetainsMembershipOnFailureAndAllowsRetryAndRejoin() throws Exception {
        ServerProcess process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var lobby = process.instance().createInstanceContainer();
            var attempts = new java.util.concurrent.atomic.AtomicInteger();
            var pendingFailure = new CompletableFuture<Void>();
            var rejectRejoin = new java.util.concurrent.atomic.AtomicBoolean();
            var first = new Player(connection(), new GameProfile(UUID.randomUUID(), "GateReturning")) {
                @Override public CompletableFuture<Void> setInstance(Instance instance, Pos pos) {
                    if (instance == lobby && getInstance() != null && getInstance() != lobby
                            && attempts.getAndIncrement() == 0) return pendingFailure;
                    if (instance != lobby && rejectRejoin.compareAndSet(true, false)) {
                        return CompletableFuture.failedFuture(new IllegalStateException("rejoin fixture failure"));
                    }
                    return super.setInstance(instance, pos);
                }
            };
            first.setHasPhysics(false);
            first.setNoGravity(true);
            var second = player("GateRemaining");
            first.setInstance(lobby, new Pos(1, 64, 1)).join();
            second.setInstance(lobby, new Pos(2, 64, 1)).join();
            var notices = new ArrayList<ChallengeRuns.Notice>();
            var runs = new ChallengeRuns(Path.of("."), null, new ChallengeRuns.Hooks() {
                public boolean isCurrent(Player player) { return true; }
                public CompletableFuture<Entity> spawn(Instance world, String id, int level, Pos pos) {
                    return new CompletableFuture<>();
                }
                public void resolved(ChallengeRuns.Run run, ChallengeRuns.Outcome outcome, List<Player> eligible) {}
                public void notice(Player player, ChallengeRuns.Notice notice, int value) {
                    if (player == first) notices.add(notice);
                }
            });
            var started = runs.start(definition(0, 1), UUID.randomUUID(), List.of(first, second), first);
            await(process, started::isDone);
            var run = started.join();
            for (int i = 0; i < 10; i++) runs.tick(run);
            assertEquals(ChallengeRuns.State.RUNNING, run.state());

            assertTrue(runs.returnGate(first));
            assertTrue(runs.returnGate(first));
            assertEquals(1, attempts.get());
            assertTrue(run.members().contains(first));
            pendingFailure.completeExceptionally(new IllegalStateException("return destination fixture failure"));
            await(process, () -> notices.contains(ChallengeRuns.Notice.RETURN_FAILED));
            assertSame(run.instance(), first.getInstance());
            assertTrue(run.members().contains(first));
            assertSame(run, runs.find(first).orElseThrow());

            assertTrue(runs.returnGate(first));
            await(process, () -> notices.contains(ChallengeRuns.Notice.RETURNED));
            assertSame(lobby, first.getInstance());
            assertEquals(2, attempts.get());
            assertFalse(run.members().contains(first));
            assertTrue(run.members().contains(second));
            assertEquals(ChallengeRuns.State.RUNNING, run.state());
            rejectRejoin.set(true);
            assertTrue(runs.rejoin(first, run, false));
            await(process, () -> notices.contains(ChallengeRuns.Notice.TRANSFER_FAILED));
            assertSame(lobby, first.getInstance());
            assertTrue(runs.find(first).isEmpty());

            assertTrue(runs.rejoin(first, run, false));
            await(process, () -> notices.contains(ChallengeRuns.Notice.GATE_REJOINED));
            assertSame(run.instance(), first.getInstance());
            assertTrue(run.members().contains(first));

            var stopped = runs.shutdown();
            await(process, stopped::isDone);
            first.remove();
            second.remove();
            process.instance().unregisterInstance(lobby);
        } finally {
            process.stop();
        }
    }

    @Test public void concurrentRoomsWaitForTheirOwnSpawnsAndUnlockOnlyTheirChildren() throws Exception {
        ServerProcess process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var lobby = process.instance().createInstanceContainer();
            var first = player("Left");
            var second = player("Right");
            first.setInstance(lobby, Pos.ZERO).join();
            second.setInstance(lobby, Pos.ZERO).join();
            var pending = new ArrayList<CompletableFuture<Entity>>();
            var counts = new ArrayList<Integer>();
            var runs = new ChallengeRuns(Path.of("."), null, new ChallengeRuns.Hooks() {
                public boolean isCurrent(Player p) { return true; }
                public CompletableFuture<Entity> spawn(Instance instance, String id, int level, Pos pos) {
                    var future = new CompletableFuture<Entity>();
                    pending.add(future);
                    return future;
                }
                public void progressed(ChallengeRuns.Run run, int clearedRooms) { counts.add(clearedRooms); }
                public void resolved(ChallengeRuns.Run run, ChallengeRuns.Outcome outcome, List<Player> players) {}
            });
            var def = definition(0, DungeonLayoutPlannerTest.master());
            var started = runs.start(def, new UUID(0, 194), List.of(first, second), first);
            await(process, started::isDone);
            var run = started.join();
            for (int i = 0; i < 10; i++) runs.tick(run);
            var map = runs.dungeonMap(first, run);
            var left = map.rooms().get(1);
            var right = map.rooms().get(3);
            runs.moved(first, left.center());
            runs.moved(second, right.center());
            runs.moved(first, left.center());
            assertEquals(4, pending.size());
            // 左の2体目が生成待ちの間に右を制圧する。
            var mob = new Entity(EntityType.ZOMBIE);
            pending.get(0).complete(mob);
            assertTrue(runs.defeated(run.instance(), mob, first));
            for (int n : List.of(2, 3)) {
                var enemy = new Entity(EntityType.ZOMBIE);
                pending.get(n).complete(enemy);
                assertTrue(runs.defeated(run.instance(), enemy, second));
            }
            await(process, () -> run.stage() == 2);
            map = runs.dungeonMap(first, run);
            assertEquals(DungeonMapRoomState.ACTIVE, map.rooms().get(1).state());
            assertEquals(DungeonMapRoomState.LOCKED, map.rooms().get(2).state());
            assertEquals(DungeonMapRoomState.CLEARED, map.rooms().get(3).state());
            assertEquals(DungeonMapRoomState.AVAILABLE, map.rooms().get(4).state());
            var emergency = runs.emergency(second, run, 1);
            await(process, emergency::isDone);
            assertTrue(emergency.join());
            assertEquals(4, pending.size());
            var last = new Entity(EntityType.ZOMBIE);
            pending.get(1).complete(last);
            assertTrue(runs.defeated(run.instance(), last, first));
            await(process, () -> run.stage() == 3);
            assertEquals(DungeonMapRoomState.AVAILABLE, runs.dungeonMap(first, run).rooms().get(2).state());
            assertEquals(List.of(1, 2, 3), counts);
            var stop = runs.shutdown();
            await(process, stop::isDone);
            first.remove();
            second.remove();
            process.instance().unregisterInstance(lobby);
        } finally {
            process.stop();
        }
    }

    @Test public void doorwayWallClosesAboveLowerCorridorRoof() {
        var process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var raw = DungeonLayoutPlannerTest.master();
            var generation = raw.getAsJsonObject("generation");
            generation.addProperty("roomHeight", 12);
            generation.addProperty("corridorHeight", 6);
            var rooms = new DungeonRooms(raw, 194, DungeonMobProfile::standard);
            var instance = process.instance().createInstanceContainer();
            instance.setGenerator(rooms::generate);
            for (var edge : rooms.layout.connections()) {
                var room = rooms.layout.rooms().get(edge.toRoomId());
                var entry = edge.centerLine().stream().filter(p -> room.contains(p.x(), p.z())).findFirst().orElseThrow();
                var landing = rooms.entranceLanding(room.id());
                assertEquals(entry.x(), landing.blockX());
                assertEquals(entry.z(), landing.blockZ());
                instance.loadChunk(landing).join();
                assertTrue(instance.getBlock(landing.sub(0, 1, 0)).solid());
                for (int h = 1; h <= 6; h++)
                    assertTrue(instance.getBlock(landing.withY(rooms.layout.baseY() + h)).air());
                for (int h = 7; h <= 11; h++)
                    assertTrue(instance.getBlock(landing.withY(rooms.layout.baseY() + h)).solid());
            }
        } finally {
            process.stop();
        }
    }

    @Test public void nullableMobScaleStartsRunAndActiveEntranceProtectsOnce() throws Exception {
        var process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var lobby = process.instance().createInstanceContainer();
            var first = player("FirstEntrant");
            var ally = player("LateEntrant");
            first.setInstance(lobby, Pos.ZERO).join();
            ally.setInstance(lobby, Pos.ZERO).join();
            var runs = testRuns();
            var master = JsonParser.parseString("""
                    {"id":"eriva_reed_archer","category":"ENEMY","entityType":"SKELETON",
                     "variant":{"age":"ADULT","scale":null}}
                    """).getAsJsonObject();
            var profile = DungeonMobProfile.resolve(master, 1);
            assertEquals(EntityType.SKELETON.width(), profile.width(), 0);
            assertEquals(EntityType.SKELETON.height(), profile.height(), 0);
            var def = definition();
            var started = runs.start(def, new UUID(0, 17), List.of(first, ally), first,
                    (id, level) -> DungeonMobProfile.resolve(master, level));
            await(process, started::isDone);
            var run = started.join();
            for (int i = 0; i < 10; i++) runs.tick(run);
            var rooms = new DungeonRooms(def.raw(), 17, DungeonMobProfile::standard);
            int normal = normalRoom(rooms);
            runs.moved(first, rooms.center(normal));
            assertTrue(runs.entryProtected(run, first));
            assertFalse(runs.entryProtected(run, ally));
            var line = rooms.layout.connections().stream().filter(e -> e.toRoomId() == normal)
                    .findFirst().orElseThrow().centerLine();
            var approach = line.stream().map(p -> new Pos(p.x() + .5, rooms.layout.baseY() + 1, p.z() + .5, 90, 15))
                    .filter(pos -> rooms.approach(pos) == normal).findFirst().orElseThrow();
            var landing = runs.moved(ally, approach);
            assertEquals(rooms.entranceLanding(normal).withView(90, 15), landing);
            assertFalse(rooms.center(normal).samePoint(landing));
            assertEquals(normal, rooms.roomAt(landing));
            assertTrue(run.instance().getBlock(landing.sub(0, 1, 0)).solid());
            assertTrue(run.instance().getBlock(landing).air());
            assertTrue(run.instance().getBlock(landing.add(0, 1, 0)).air());
            ally.teleport(landing).join();
            long entryTick = ally.getAliveTicks();
            for (int i = 0; i < 59; i++) {
                process.ticker().tick(System.nanoTime());
                runs.moved(ally, landing);
            }
            assertEquals(entryTick + 59, ally.getAliveTicks());
            assertTrue(runs.entryProtected(run, ally));
            process.ticker().tick(System.nanoTime());
            assertFalse(runs.entryProtected(run, ally));
            var stop = runs.shutdown();
            await(process, stop::isDone);
        } finally {
            process.stop();
        }
    }

    @Test public void stopDuringPreparationReleasesParticipantBeforeArenaCreation() throws Exception {
        var process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        var resume = new CompletableFuture<Void>();
        try {
            var lobby = process.instance().createInstanceContainer();
            var member = player("Preparation");
            member.setInstance(lobby, Pos.ZERO).join();
            var runs = testRuns();
            var preparing = new CompletableFuture<Void>();
            var def = definition();
            var start = runs.start(def, new UUID(0, 17), List.of(member), member, (id, level) -> {
                preparing.complete(null);
                resume.join();
                return DungeonMobProfile.standard(id, level);
            });
            await(process, preparing::isDone);
            var run = runs.find(member).orElseThrow();
            runs.stop(run);
            resume.complete(null);
            await(process, () -> runs.find(member).isEmpty());
            assertTrue(start.isCompletedExceptionally());
            assertEquals(ChallengeRuns.State.CLOSED, run.state());
            assertNull(run.instance());
            assertSame(lobby, member.getInstance());
            var restart = runs.start(def, run.id(), List.of(member), member);
            await(process, restart::isDone);
            assertEquals(ChallengeRuns.State.COUNTDOWN, restart.join().state());
            var stop = runs.shutdown();
            await(process, stop::isDone);
        } finally {
            resume.complete(null);
            process.stop();
        }
    }

    @Test public void wholeServerSlotStaysReservedUntilCancelledPreparationReclaimsIt() throws Exception {
        var process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        var resume = new CompletableFuture<Void>();
        try {
            var firstArea = process.instance().createInstanceContainer();
            var secondArea = process.instance().createInstanceContainer();
            var first = player("CapacityOne");
            var second = player("CapacityTwo");
            first.setInstance(firstArea, Pos.ZERO).join();
            second.setInstance(secondArea, Pos.ZERO).join();
            var runs = testRuns(ChallengeRuns.Limits.fromEnvironment(Map.of("ASTRAL_DUNGEON_RUN_LIMIT", "1")));
            var preparing = new CompletableFuture<Void>();
            var def = definition();
            runs.start(def, UUID.randomUUID(), List.of(first), first, (id, level) -> {
                preparing.complete(null);
                resume.join();
                return DungeonMobProfile.standard(id, level);
            });
            await(process, preparing::isDone);
            var occupied = runs.find(first).orElseThrow();
            var nextId = UUID.randomUUID();
            var before = assertThrows(java.util.concurrent.CompletionException.class,
                    () -> runs.start(def, nextId, List.of(second), second).join());
            assertTrue(before.getCause() instanceof ChallengeRuns.CapacityReached);
            runs.stop(occupied);
            assertEquals(ChallengeRuns.State.CLOSING, occupied.state());
            var closing = assertThrows(java.util.concurrent.CompletionException.class,
                    () -> runs.start(def, nextId, List.of(second), second).join());
            assertTrue(closing.getCause() instanceof ChallengeRuns.CapacityReached);
            assertTrue(runs.find(second).isEmpty());
            resume.complete(null);
            await(process, () -> occupied.state() == ChallengeRuns.State.CLOSED);
            var next = runs.start(def, nextId, List.of(second), second);
            await(process, next::isDone);
            assertEquals(nextId, next.join().id());
            var stop = runs.shutdown();
            await(process, stop::isDone);
        } finally {
            resume.complete(null);
            process.stop();
        }
    }

    @Test public void capacitySettingsAreOptionalAndRejectUnsafeValues() {
        assertTrue(ChallengeRuns.Limits.fromEnvironment(Map.of()).bosses().isEmpty());
        var configured = ChallengeRuns.Limits.fromEnvironment(Map.of(
                "ASTRAL_BOSS_RUN_LIMIT", "0", "ASTRAL_DUNGEON_RUN_LIMIT", " 10 "));
        assertEquals(0, configured.bosses().orElseThrow());
        assertEquals(10, configured.dungeons().orElseThrow());
        for (String bad : List.of("-1", "2.5", "", "2147483648")) {
            assertThrows(IllegalArgumentException.class,
                    () -> ChallengeRuns.Limits.fromEnvironment(Map.of("ASTRAL_BOSS_RUN_LIMIT", bad)));
        }
    }

    @Test public void synchronousPreparationRejectionRollsBackReservation() throws Exception {
        var process = MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var world = process.instance().createInstanceContainer();
            var member = player("RetryCapacity");
            member.setInstance(world, Pos.ZERO).join();
            var reject = new java.util.concurrent.atomic.AtomicBoolean(true);
            var runs = testRuns(ChallengeRuns.Limits.fromEnvironment(Map.of("ASTRAL_DUNGEON_RUN_LIMIT", "1")), work -> {
                if (reject.getAndSet(false)) throw new java.util.concurrent.RejectedExecutionException("fixture");
                return CompletableFuture.supplyAsync(work);
            });
            var id = UUID.randomUUID();
            var error = assertThrows(java.util.concurrent.CompletionException.class,
                    () -> runs.start(definition(), id, List.of(member), member).join());
            assertTrue(error.getCause() instanceof java.util.concurrent.RejectedExecutionException);
            assertTrue(runs.active().isEmpty());
            assertTrue(runs.find(member).isEmpty());
            var retried = runs.start(definition(), id, List.of(member), member);
            await(process, retried::isDone);
            assertEquals(ChallengeRuns.State.COUNTDOWN, retried.join().state());
            var stop = runs.shutdown();
            await(process, stop::isDone);
        } finally {
            process.stop();
        }
    }

    private static ChallengeRuns testRuns() {
        return testRuns(ChallengeRuns.Limits.fromEnvironment(Map.of()));
    }

    private static ChallengeRuns testRuns(ChallengeRuns.Limits limits) {
        return testRuns(limits, CompletableFuture::supplyAsync);
    }

    private static ChallengeRuns testRuns(ChallengeRuns.Limits limits,
            java.util.function.Function<java.util.function.Supplier<ChallengeArena>, CompletableFuture<ChallengeArena>> prepareArena) {
        return new ChallengeRuns(Path.of("."), null, new ChallengeRuns.Hooks() {
            public boolean isCurrent(Player p) { return true; }
            public CompletableFuture<Entity> spawn(Instance instance, String id, int level, Pos pos) {
                var mob = new Entity(EntityType.ZOMBIE);
                return mob.setInstance(instance, pos).thenApply(ignored -> mob);
            }
            public void resolved(ChallengeRuns.Run run, ChallengeRuns.Outcome outcome, List<Player> eligible) {}
        }, limits, prepareArena);
    }

    private record GateFixture(Pos visual, Pos barrier, Vec forward) {
        boolean blocks(Instance instance) {
            // 接続方向に横幅 0.6 のプレイヤー相当の箱を通す。
            var start = visual.add(.5, 0, .5).sub(forward);
            var result = CollisionUtils.handlePhysics(instance, instance.getChunkAt(start),
                    new BoundingBox(.6, 1.8, .6), start, forward.mul(3), null, false);
            return forward.x() == 0 ? result.collisionZ() : result.collisionX();
        }
    }

    private static int normalRoom(DungeonRooms rooms) {
        return rooms.layout.rooms().stream().filter(room -> room.role() == DungeonLayout.RoomRole.NORMAL)
                .findFirst().orElseThrow().id();
    }

    private static GateFixture gateOfFixture(DungeonRooms rooms) {
        var edge = rooms.layout.connections().stream().filter(e -> e.toRoomId() == rooms.layout.bossRoomId())
                .findFirst().orElseThrow();
        var plane = rooms.gatePlane(edge.id());
        var forward = new Vec(plane.dx(), 0, plane.dz());
        var visual = new Pos(plane.center().x(), rooms.layout.baseY() + 1, plane.center().z());
        return new GateFixture(visual, visual.add(forward), forward);
    }

    private static ChallengeCatalog.Definition definition() {
        return definition(0);
    }

    private static ChallengeCatalog.Definition definition(int deathLimit) {
        return definition(deathLimit, 1);
    }

    private static ChallengeCatalog.Definition definition(int deathLimit, int minimum) {
        var raw =
                JsonParser.parseString(
                                """
                                {"generation":{"roomCount":{"min":3,"max":3}},"encounter":{"mobsPerRoom":{"min":1,"max":1},
                                "normalMobPool":[{"mobId":"mob:test","level":1,"weight":1}],"bossMobId":"mob:boss","bossMobLevel":2}}
                                """)
                        .getAsJsonObject();
        return definition(deathLimit, minimum, raw);
    }

    private static ChallengeCatalog.Definition definition(int deathLimit, com.google.gson.JsonObject raw) {
        return definition(deathLimit, 1, raw);
    }

    private static ChallengeCatalog.Definition definition(int deathLimit, int minimum, com.google.gson.JsonObject raw) {
        return new ChallengeCatalog.Definition(
                ChallengeType.DUNGEON,
                "test",
                "試験",
                new ChallengeCatalog.Entrance("lobby", Pos.ZERO, 5),
                null,
                null,
                null,
                minimum,
                4,
                900,
                deathLimit,
                5,
                1,
                raw);
    }

    private static Player player(String name) {
        return player(name, UUID.randomUUID());
    }

    private static PlayerConnection connection() {
        var connection =
                new PlayerConnection() {
                    @Override
                    public void sendPacket(SendablePacket packet) {}

                    @Override
                    public SocketAddress getRemoteAddress() {
                        return new InetSocketAddress("127.0.0.1", 0);
                    }
                };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        return connection;
    }

    private static Player player(String name, UUID playerId) {
        Player p = new Player(connection(), new GameProfile(playerId, name));
        p.setHasPhysics(false);
        p.setNoGravity(true);
        return p;
    }

    private static void await(ServerProcess process, BooleanSupplier done) throws Exception {
        long deadline = System.nanoTime() + 20_000_000_000L;
        while (!done.getAsBoolean() && System.nanoTime() < deadline) {
            process.ticker().tick(System.nanoTime());
            Thread.sleep(2);
        }
        assertTrue("処理が期限までに完了しませんでした", done.getAsBoolean());
    }
}
