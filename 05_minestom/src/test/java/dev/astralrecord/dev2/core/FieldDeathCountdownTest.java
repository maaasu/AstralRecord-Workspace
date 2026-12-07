package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerDeathEvent;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.client.play.ClientStatusPacket;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class FieldDeathCountdownTest {
    @Rule public final TemporaryFolder directory = new TemporaryFolder();

    @Test public void blocksNativeRespawnUntilTenSecondsAndNeverResumesAnotherCharacterOrArena() throws Exception {
        MinecraftServer.init();
        var fixture = new StorageTransportFixture();
        var api = fixture.connect(directory.getRoot().toPath());
        var sessions = new PlayerSessions();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var dead = new AtomicBoolean(false);
        var arena = new AtomicBoolean(false);
        var clock = new AtomicLong();
        var healed = new AtomicInteger();
        var accepted = new AtomicInteger();
        var titles = new ArrayList<Title>();
        var wire = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        wire.setClientState(ConnectionState.PLAY);
        wire.setServerState(ConnectionState.PLAY);
        var player = new Player(wire, new GameProfile(fixture.playerId(), "DeathFixture")) {
            @Override public boolean isDead() { return dead.get(); }
            @Override public void showTitle(Title title) { titles.add(title); }
        };
        wire.setPlayer(player);
        player.setInstance(world, new Pos(8.5, 64, 8.5)).join();
        var session = sessions.begin(player);
        try {
            api.startCharacterRuntime();
            session.character = api.loadCharacter(player.getUuid(), StorageTransportFixture.masterData().refresh()).state();
            session.joining = false;
            var countdown = new FieldDeathCountdown(sessions, new FieldDeathCountdown.Recovery() {
                @Override public boolean managed(Instance local) { return local == world; }
                @Override public void respawn(Player owner, Instance local, BooleanSupplier current) {
                    assertSame(player, owner);
                    assertSame(world, local);
                    assertTrue(current.getAsBoolean());
                    dead.set(false);
                    healed.incrementAndGet();
                }
            }, ignored -> arena.get(), MessageCatalog.load(Path.of("."), ""), clock::get)
                    .onAcceptedDeath(ignored -> accepted.incrementAndGet());
            var nativeDeath = Component.text("native");
            var death = new PlayerDeathEvent(player, nativeDeath, nativeDeath);
            countdown.died(death);
            countdown.died(new PlayerDeathEvent(player, nativeDeath, nativeDeath));
            assertEquals(1, accepted.get());
            assertNull(death.getDeathText());
            assertNull(death.getChatMessage());
            var head = world.getEntities().stream()
                    .filter(e -> e.getEntityType() == net.minestom.server.entity.EntityType.ITEM_DISPLAY)
                    .findFirst().orElseThrow();
            var label = world.getEntities().stream()
                    .filter(e -> e.getEntityType() == net.minestom.server.entity.EntityType.TEXT_DISPLAY)
                    .findFirst().orElseThrow();
            assertEquals(64.65, head.getPosition().y(), .001);
            assertEquals(65.35, label.getPosition().y(), .001);
            assertTrue(PlainTextComponentSerializer.plainText().serialize(
                    ((net.minestom.server.entity.metadata.display.TextDisplayMeta) label.getEntityMeta()).getText())
                    .endsWith("は死亡しました"));
            dead.set(true);
            var early = respawnPacket(player);
            countdown.input(early);
            assertTrue(early.isCancelled());
            clock.set(9_001_000_000L);
            countdown.tick(player);
            assertEquals(0, healed.get());
            assertTrue(PlainTextComponentSerializer.plainText().serialize(titles.getLast().subtitle()).contains("1 秒"));
            clock.set(10_000_000_000L);
            countdown.tick(player);
            countdown.tick(player);
            assertEquals(1, healed.get());
            assertTrue(head.isRemoved());
            assertTrue(label.isRemoved());
            assertEquals(List.of("死亡しました", "死亡しました"), titles.stream()
                    .map(t -> PlainTextComponentSerializer.plainText().serialize(t.title())).toList());

            arena.set(true);
            countdown.died(death = new PlayerDeathEvent(player, nativeDeath, nativeDeath));
            assertSame(nativeDeath, death.getDeathText());
            assertEquals(1, accepted.get());
            arena.set(false);
            countdown.died(new PlayerDeathEvent(player, nativeDeath, nativeDeath));
            dead.set(true);
            session.characterGeneration++;
            clock.addAndGet(10_000_000_000L);
            countdown.tick(player);
            var afterSwitch = respawnPacket(player);
            countdown.input(afterSwitch);
            assertFalse(afterSwitch.isCancelled());
            assertEquals(1, healed.get());
            assertTrue(world.getEntities().stream().noneMatch(e ->
                    e.getEntityType() == net.minestom.server.entity.EntityType.ITEM_DISPLAY
                            || e.getEntityType() == net.minestom.server.entity.EntityType.TEXT_DISPLAY));
            session.leaseId = java.util.UUID.randomUUID();
            var calls = new AtomicInteger();
            var actions = new FieldDeathExperienceActions(sessions, (id, account, lease, operation, current) -> {
                assertEquals(player.getUuid(), id);
                assertEquals(session.character.accountId(), account);
                assertEquals(session.leaseId, lease);
                assertTrue(current.getAsBoolean());
                calls.incrementAndGet();
                return java.util.Optional.of(new dev.astralrecord.dev2.infrastructure.api.AstralApi
                        .ConfirmedFieldDeathExperience(session.character.level(), 5, session.character.rebirth()));
            });
            var dispatch = new java.util.concurrent.CompletableFuture<Void>();
            assertTrue(sessions.submit(session, dispatch::join));
            actions.start(player);
            session.characterGeneration++;
            dispatch.complete(null);
            sessions.finish(session, () -> {}).get(5, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals("古いキャラクターへの保存は呼ばない", 0, calls.get());

            actions.start(player);
            sessions.finish(session, () -> {}).get(5, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals("現在のキャラクターの場合は保存を呼ぶ", 1, calls.get());
            MinecraftServer.getSchedulerManager().processTick();
            assertEquals("確認済みの経験値だけを表示に反映", 5, session.character.experience());

        } finally {
            sessions.shutdown(p -> java.util.concurrent.CompletableFuture.completedFuture(null));
            api.stopCharacterRuntime();
            player.remove();
            manager.unregisterInstance(world);
        }
    }

    @Test public void sameCharacterReloadDoesNotEraseFieldDeathOrDuplicateThePenalty() throws Exception {
        try (var players = new dev.astralrecord.dev2.feature.challenge.DungeonRunFixture()) {
            var storage = new StorageTransportFixture();
            var api = storage.connect(directory.getRoot().toPath());
            var sessions = new PlayerSessions();
            var dead = new AtomicBoolean(true);
            var player = players.join("ReloadDeath", storage.playerId(), ignored -> {},
                    (wire, profile) -> new Player(wire, profile) {
                        @Override public boolean isDead() { return dead.get(); }
                    });
            var world = player.getInstance();
            var clock = new AtomicLong();
            var fees = new AtomicInteger();
            var revives = new AtomicInteger();
            try {
                api.startCharacterRuntime();
                var session = sessions.begin(player);
                session.character = api.loadCharacter(player.getUuid(), StorageTransportFixture.masterData().refresh()).state();
                session.joining = false;
                var countdown = new FieldDeathCountdown(sessions, new FieldDeathCountdown.Recovery() {
                    @Override public boolean managed(Instance local) { return local == world; }
                    @Override public void respawn(Player owner, Instance local, BooleanSupplier current) {
                        assertTrue(current.getAsBoolean());
                        dead.set(false);
                        revives.incrementAndGet();
                    }
                }, ignored -> false, MessageCatalog.load(Path.of("."), ""), clock::get)
                        .onAcceptedDeath(ignored -> fees.incrementAndGet());
                countdown.died(new PlayerDeathEvent(player, Component.empty(), Component.empty()));
                clock.set(3_000_000_000L);
                session.reloading = true;
                session.characterGeneration++;
                countdown.tick(player);
                countdown.preserveOnCharacterReload(player);
                countdown.tick(player);
                var early = respawnPacket(player);
                countdown.input(early);
                assertTrue("再読み込み中も早期復活を防ぐ", early.isCancelled());
                assertEquals(0, revives.get());

                clock.set(10_000_000_000L);
                countdown.tick(player);
                assertEquals(0, revives.get());
                session.reloading = false;
                countdown.tick(player);
                countdown.tick(player);
                assertEquals(1, revives.get());
                assertEquals(1, fees.get());
            } finally {
                sessions.shutdown(p -> java.util.concurrent.CompletableFuture.completedFuture(null));
                api.stopCharacterRuntime();
            }
        }
    }

    @Test public void reconnectResumesTheOriginalCountdownWithoutAnotherExperienceCharge() throws Exception {
        try (var players = new dev.astralrecord.dev2.feature.challenge.DungeonRunFixture()) {
            var storage = new StorageTransportFixture();
            var api = storage.connect(directory.getRoot().toPath());
            var sessions = new PlayerSessions();
            var before = players.join("ReconnectDeath", storage.playerId());
            var world = before.getInstance();
            var clock = new AtomicLong();
            var fees = new AtomicInteger();
            var revives = new AtomicInteger();
            var fallback = new AtomicInteger();
            var atJoinSpawn = new AtomicBoolean();
            var position = new Pos(3.5, 64, 3.5);
            try {
                api.startCharacterRuntime();
                var character = api.loadCharacter(before.getUuid(), StorageTransportFixture.masterData().refresh()).state();
                var first = sessions.begin(before);
                first.character = character;
                first.joining = false;
                before.teleport(position).join();
                var countdown = new FieldDeathCountdown(sessions, new FieldDeathCountdown.Recovery() {
                    @Override public boolean managed(Instance local) { return local == world; }
                    @Override public boolean loginReady(Player player) { return atJoinSpawn.get(); }
                    @Override public void respawn(Player owner, Instance local, BooleanSupplier current) {
                        assertTrue(current.getAsBoolean());
                        owner.respawn();
                        revives.incrementAndGet();
                    }
                    @Override public java.util.concurrent.CompletableFuture<Void> restoreLocation(Player owner,
                            FieldDeathReconnectState.Detached death, BooleanSupplier permitted) {
                        assertTrue(permitted.getAsBoolean());
                        assertEquals(position, death.position());
                        return owner.teleport(death.position());
                    }
                }, ignored -> false, MessageCatalog.load(Path.of("."), ""), clock::get)
                        .onAcceptedDeath(ignored -> fees.incrementAndGet());
                countdown.register();
                before.kill();
                assertEquals(1, fees.get());
                sessions.remove(before);
                countdown.disconnected(before);
                before.remove();

                var after = players.join("ReconnectDeath", storage.playerId());
                var second = sessions.begin(after);
                second.character = character;
                second.joining = false;
                clock.set(6_000_000_000L);
                countdown.rejoin(after, fallback::incrementAndGet);
                assertTrue("復帰先の準備中は操作を止める", second.reloading);
                players.await(after::isDead);
                assertFalse(second.reloading);
                assertTrue(after.getPosition().sameBlock(position));
                assertEquals(1, fees.get());
                assertEquals(0, fallback.get());
                var premature = respawnPacket(after);
                countdown.input(premature);
                assertTrue(premature.isCancelled());

                clock.set(10_000_000_000L);
                countdown.tick(after);
                assertEquals(1, revives.get());
                assertEquals(1, fees.get());
                countdown.tick(after);
                assertEquals(0, fallback.get());
                atJoinSpawn.set(true);
                countdown.tick(after);
                countdown.tick(after);
                assertEquals("拠点復帰後に一度だけログイン表示を出す", 1, fallback.get());
            } finally {
                sessions.shutdown(p -> java.util.concurrent.CompletableFuture.completedFuture(null));
                api.stopCharacterRuntime();
            }
        }
    }

    @Test public void reconnectAfterTheDeadlineKeepsTheOrdinaryBaseSpawnAndInitialResources() throws Exception {
        try (var players = new dev.astralrecord.dev2.feature.challenge.DungeonRunFixture()) {
            var storage = new StorageTransportFixture();
            var api = storage.connect(directory.getRoot().toPath());
            var sessions = new PlayerSessions();
            var before = players.join("LateDeath", storage.playerId());
            var base = before.getInstance();
            var field = MinecraftServer.getInstanceManager().createInstanceContainer();
            var baseSpawn = new Pos(5.5, 64, 5.5);
            var clock = new AtomicLong();
            var fees = new AtomicInteger();
            var normalLogin = new AtomicInteger();
            try {
                api.startCharacterRuntime();
                var masters = StorageTransportFixture.masterData().refresh();
                var character = api.loadCharacter(before.getUuid(), masters).state();
                var first = sessions.begin(before);
                first.character = character;
                first.joining = false;
                before.setInstance(field, new Pos(3.5, 64, 3.5)).join();
                var countdown = new FieldDeathCountdown(sessions, new FieldDeathCountdown.Recovery() {
                    @Override public boolean managed(Instance instance) { return instance == field || instance == base; }
                    @Override public void respawn(Player player, Instance local, BooleanSupplier current) {
                        fail("期限切れの死亡はネイティブ復帰を重ねない");
                    }
                    @Override public java.util.concurrent.CompletableFuture<Void> restoreLocation(Player player,
                            FieldDeathReconnectState.Detached death, BooleanSupplier permitted) {
                        fail("期限切れの死亡地点には戻さない");
                        return java.util.concurrent.CompletableFuture.completedFuture(null);
                    }
                }, ignored -> false, MessageCatalog.load(Path.of("."), ""), clock::get)
                        .onAcceptedDeath(ignored -> fees.incrementAndGet());
                countdown.register();
                before.kill();
                assertEquals(1, fees.get());
                clock.set(4_000_000_000L);
                sessions.remove(before);
                countdown.disconnected(before);
                before.remove();

                var after = players.join("LateDeath", storage.playerId());
                // The real configuration event chooses Worlds.FIRST_WORLD and its configured spawn.
                after.teleport(baseSpawn).join();
                var second = sessions.begin(after);
                second.character = character;
                second.joining = false;
                after.setHealth(1);
                PlayerProfiles.projectCharacter(after, character, true, false);
                clock.set(11_000_000_000L);
                countdown.rejoin(after, normalLogin::incrementAndGet);
                countdown.tick(after);
                assertEquals(1, normalLogin.get());
                assertSame(base, after.getInstance());
                assertTrue(after.getPosition().samePoint(baseSpawn));
                assertFalse(after.isDead());
                assertEquals(after.getAttributeValue(net.minestom.server.entity.attribute.Attribute.MAX_HEALTH),
                        after.getHealth(), .001);
                assertEquals(1, fees.get());

                // The new connection creates fresh skill/footwork state before its first gameplay tick.
                var cast = new dev.astralrecord.dev2.feature.skill.SkillCasting();
                var footwork = new SkillFootwork();
                var stats = dev.astralrecord.dev2.feature.status.CharacterSkillStats
                        .from(character, after.getHeldSlot(), masters).values();
                cast.tick(after, stats, null);
                footwork.recharge(after.getAliveTicks(), stats.getOrDefault("DODGE_COUNT", 0d));
                var vitals = cast.vitals();
                assertTrue(vitals.maxMana() > 0 && vitals.maxEnergy() > 0);
                assertEquals(vitals.maxMana(), vitals.mana(), 0);
                assertEquals(vitals.maxEnergy(), vitals.energy(), 0);
                var dodge = footwork.chargeView(after.getAliveTicks());
                assertEquals(dodge.capacity(), dodge.current());
            } finally {
                sessions.shutdown(p -> java.util.concurrent.CompletableFuture.completedFuture(null));
                api.stopCharacterRuntime();
                MinecraftServer.getInstanceManager().unregisterInstance(field);
            }
        }
    }

    @Test public void nativeRespawnReturnsFromTheFieldToTheBaseAndRefillsExactlyOnce() throws Exception {
        MinecraftServer.init();
        var worldRoot = java.nio.file.Files.createDirectories(directory.getRoot().toPath().resolve("worlds"));
        var worldsData = new com.google.gson.JsonArray();
        var definitions = new com.google.gson.JsonArray();
        var manager = MinecraftServer.getInstanceManager();
        String fieldId = "arneria_island";
        var ids = new ArrayList<>(dev.astralrecord.dev2.feature.world.Worlds.availableWorlds(worldRoot));
        if (!ids.contains(fieldId)) ids.add(fieldId);
        for (String id : ids) {
            var path = java.nio.file.Files.createDirectories(worldRoot.resolve(id));
            var loader = new net.minestom.server.instance.anvil.AnvilLoader(path,
                    net.minestom.server.world.DimensionType.OVERWORLD.key());
            var seed = manager.createInstanceContainer(loader);
            try {
                seed.setTag(net.minestom.server.tag.Tag.String("fixture"), id);
                seed.loadChunk(0, 0).join();
                seed.setBlock(8, 63, 8, net.minestom.server.instance.block.Block.STONE);
                seed.saveChunksToStorage().join();
                seed.saveInstance().join();
            } finally {
                manager.unregisterInstance(seed);
            }
            var row = new com.google.gson.JsonObject();
            row.addProperty("id", id);
            row.addProperty("x", 8.5);
            row.addProperty("y", 64);
            row.addProperty("z", 8.5);
            row.addProperty("yaw", 0);
            row.addProperty("pitch", 0);
            worldsData.add(row);
            var definition = new com.google.gson.JsonObject();
            definition.addProperty("id", id);
            definition.addProperty("baseWorldPath", id);
            definition.addProperty("worldType", id.equals(fieldId) ? "OVERWORLD"
                    : id.equals(dev.astralrecord.dev2.feature.world.Worlds.FIRST_WORLD) ? "BASE" : "HUB");
            definitions.add(definition);
        }
        var boot = new com.google.gson.JsonObject();
        boot.add("worlds", worldsData);
        boot.add("npcs", new com.google.gson.JsonArray());
        var worlds = new dev.astralrecord.dev2.feature.world.Worlds(worldRoot, boot, definitions);
        var field = worlds.instance(fieldId);
        var base = worlds.instance(dev.astralrecord.dev2.feature.world.Worlds.FIRST_WORLD);
        var baseSpawn = worlds.spawn(dev.astralrecord.dev2.feature.world.Worlds.FIRST_WORLD);
        var fixture = new StorageTransportFixture();
        var api = fixture.connect(directory.getRoot().toPath());
        var sessions = new PlayerSessions();
        var wire = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        wire.setClientState(ConnectionState.PLAY);
        wire.setServerState(ConnectionState.PLAY);
        var player = new Player(wire, new GameProfile(fixture.playerId(), "FieldDeath"));
        wire.setPlayer(player);
        var session = sessions.begin(player);
        try {
            api.startCharacterRuntime();
            session.character = api.loadCharacter(player.getUuid(), StorageTransportFixture.masterData().refresh()).state();
            session.joining = false;
            player.setInstance(field, baseSpawn.add(1, 0, 0)).join();
            player.setRespawnPoint(baseSpawn.add(2, 0, 0));
            var clock = new AtomicLong();
            var refills = new AtomicInteger();
            var countdown = new FieldDeathCountdown(sessions, worlds, ignored -> false, api.messages(), clock::get,
                    ignored -> refills.incrementAndGet());
            player.kill();
            assertTrue(player.isDead());
            countdown.died(new PlayerDeathEvent(player, null, null));
            clock.set(10_000_000_000L);
            countdown.tick(player);
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
            while (System.nanoTime() < deadline && (player.getInstance() != base || !baseSpawn.equals(player.getRespawnPoint()))) {
                MinecraftServer.getSchedulerManager().processTick();
                Thread.sleep(5);
            }
            MinecraftServer.getSchedulerManager().processTick();
            countdown.tick(player);
            assertFalse(player.isDead());
            assertSame(base, player.getInstance());
            assertEquals(baseSpawn, player.getRespawnPoint());
            assertTrue(baseSpawn.samePoint(player.getPosition()));
            assertEquals(1, refills.get());
        } finally {
            sessions.shutdown(p -> java.util.concurrent.CompletableFuture.completedFuture(null));
            api.stopCharacterRuntime();
            player.remove();
            for (String id : worlds.names()) manager.unregisterInstance(worlds.instance(id));
        }
    }

    private static PlayerPacketEvent respawnPacket(Player player) {
        return new PlayerPacketEvent(player, new ClientStatusPacket(ClientStatusPacket.Action.PERFORM_RESPAWN));
    }
}
