package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.feature.scripting.ActivePrograms;
import dev.astralrecord.dev2.feature.scripting.DefensePrograms;
import dev.astralrecord.dev2.feature.scripting.PaladinDefensePilot;
import dev.astralrecord.dev2.feature.scripting.PassiveDefenseProgram;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.feature.world.Worlds;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.api.SelfHealPilotTransport;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import net.kyori.adventure.nbt.BinaryTagIO;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.anvil.AnvilLoader;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.world.DimensionType;
import org.graalvm.polyglot.Engine;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class SharedFieldTravelTest {
    private static final String FIELD = "arneria_island";
    private static final String FIELD_PATH = "plugins/AstralRecord/worlds/overworld/field_fixture";
    private static final String HUB = "skyhaven_isle";

    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test(timeout = 30_000) public void simultaneousFieldTravelSharesOneWorldWithoutReplacingEitherPlayerState() throws Exception {
        try (var f = new Fixture(temporary.newFolder().toPath())) {
            var first = f.joinNew("FixtureA", Worlds.FIRST_WORLD, 7, 1, Material.STICK);
            var second = f.joinNew("FixtureB", HUB, 11, 3, Material.AMETHYST_SHARD);
            var a = first.capture();
            var b = second.capture();
            var field = f.worlds.instance(FIELD);
            assertSame(field, f.worlds.instance(FIELD_PATH.toUpperCase(java.util.Locale.ROOT).replace('/', '\\')));
            assertNotSame(first.player().getInstance(), second.player().getInstance());
            assertNotEquals(a.state().accountId(), b.state().accountId());
            assertNotEquals(a.lease(), b.lease());

            GameCommands.astral(f.sessions, null, null, f.worlds, first.api(), ignored -> "");
            var commands = MinecraftServer.getCommandManager();
            try {
                commands.execute(first.player(), "astral world " + FIELD);
                commands.execute(second.player(), "astral world " + FIELD);
                f.until(() -> arrived(first.player(), field, f.worlds.spawn(FIELD))
                        && arrived(second.player(), field, f.worlds.spawn(FIELD)));
                assertEquals(2, field.getPlayers().size());
                assertTrue(field.getPlayers().contains(first.player()));
                assertTrue(field.getPlayers().contains(second.player()));
                assertState(f, first, a);
                assertState(f, second, b);

                // 同一のインスタンス内の通常転送は、もう一人や死亡時の復帰地点に影響しない。
                var next = f.worlds.spawn(FIELD).add(3, 0, 2).withView(18f, 6f);
                var moved = f.worlds.moveWithinWorldGuarded(first.player(), FIELD_PATH, next,
                        () -> f.current(first, a));
                f.until(moved::isDone);
                moved.get(1, TimeUnit.SECONDS);
                assertEquals(next, first.player().getPosition());
                assertEquals(f.worlds.spawn(FIELD), first.player().getRespawnPoint());
                assertEquals(f.worlds.spawn(FIELD), second.player().getPosition());
                assertEquals(2, field.getPlayers().size());
                assertState(f, first, a);
                assertState(f, second, b);
            } finally {
                commands.unregister(commands.getCommand("astral"));
            }
        }
    }

    @Test(timeout = 30_000) public void sameUuidReconnectCannotInheritOrCancelThePreviousPlayersQueuedMove() throws Exception {
        try (var f = new Fixture(temporary.newFolder().toPath())) {
            var old = f.joinNew("FixtureA", Worlds.FIRST_WORLD, 7, 1, Material.STICK);
            var oldState = old.capture();
            var pending = f.worlds.travelGuarded(old.player(), FIELD, f.worlds.spawn(FIELD).add(6, 0, 6),
                    () -> f.current(old, oldState));
            assertFalse("次のtickを処理するまで旧移動は待機中", pending.isDone());
            f.depart(old);
            assertFalse(old.api().hasCharacterRuntime(old.player().getUuid(), oldState.state().accountId(), oldState.lease()));

            var again = f.join(old.api(), old.player().getUuid(), "FixtureA", HUB, 12, 4, Material.PAPER);
            var newState = again.capture();
            assertNotSame(old.player(), again.player());
            assertNotEquals(oldState.connection(), newState.connection());
            assertNotEquals(oldState.lease(), newState.lease());
            var replacement = f.worlds.travelFromSpawn(again.player(), FIELD_PATH, () -> f.current(again, newState));
            assertThrows(CancellationException.class, pending::join);
            f.until(replacement::isDone);
            replacement.get(1, TimeUnit.SECONDS);
            var field = f.worlds.instance(FIELD);
            assertTrue(arrived(again.player(), field, f.worlds.spawn(FIELD)));
            assertEquals(1, field.getPlayers().size());
            assertSame(again.player(), field.getPlayers().iterator().next());
            assertState(f, again, newState);
            assertTrue(old.player().isRemoved());
        }
    }

    @Test(timeout = 30_000) public void fieldTransferKeepsSpentManaEnergyAndCooldownButCancelsPendingCast() throws Exception {
        try (var f = new Fixture(temporary.newFolder().toPath())) {
            var joined = f.joinNew("FixtureA", Worlds.FIRST_WORLD, 7, 1, Material.STICK);
            var owner = joined.capture();
            var field = f.worlds.instance(FIELD);
            // 地形を待つ別ケースとは分け、20tickごとの自然回復が入る前に資源の変化だけを比較する。
            field.enableAutoChunkLoad(false);
            var skills = f.attachSkills(joined);
            var casting = caster(skills, joined.player());
            assertNotNull(skills.resourcePackVitals(joined.player()));
            assertTrue(casting.consume(Map.of(SkillDefinition.Resource.MANA, 3d, SkillDefinition.Resource.ENERGY, 20d)));
            var before = skills.resourcePackVitals(joined.player());
            casting.startCooldown("previous-use", 800);
            var definition = new SkillDefinition(JsonParser.parseString("""
                    {"id":"fixture_cast","implementationId":"fixture_cast","castTimeTicks":200}
                    """).getAsJsonObject());
            var learned = new CharacterState.Skill(definition.id(), 1, UUID.randomUUID(), 0, List.of());
            var finished = new AtomicReference<SkillCasting.Result>();
            assertEquals(SkillCasting.Result.ACCEPTED, casting.start(joined.player(), definition,
                    definition.resolve(learned, f.sharedMaster::item), Map.of(), () -> true, () -> {
                        throw new AssertionError("旧ワールドの詠唱が移動先で発動しました");
                    }, finished::set));
            assertTrue(skills.isCasting(joined.player()));

            var travel = f.worlds.travelFromSpawn(joined.player(), FIELD, () -> f.current(joined, owner));
            f.until(travel::isDone);
            travel.get(1, TimeUnit.SECONDS);
            assertTrue(arrived(joined.player(), field, f.worlds.spawn(FIELD)));
            assertState(f, joined, owner);
            assertSame(casting, caster(skills, joined.player()));
            assertEquals(before, skills.resourcePackVitals(joined.player()));
            assertTrue(casting.remaining("previous-use") > 780);
            assertEquals(0, casting.remaining(definition.cooldownId()));
            assertFalse(skills.isCasting(joined.player()));
            assertEquals(SkillCasting.Result.CANCELLED, finished.get());
        }
    }

    /** 通常の装備・入力チェックではなく、移動前の確定済み資源減少だけをセットアップする。 */
    private static SkillCasting caster(SkillActions actions, Player player) throws Exception {
        var players = SkillActions.class.getDeclaredField("players");
        players.setAccessible(true);
        var runtime = ((Map<?, ?>) players.get(actions)).get(player);
        var field = runtime.getClass().getDeclaredField("casting");
        field.setAccessible(true);
        return (SkillCasting) field.get(runtime);
    }

    private static boolean arrived(Player player, InstanceContainer instance, Pos spawn) {
        return player.getInstance() == instance && spawn.equals(player.getRespawnPoint())
                && spawn.samePoint(player.getPosition());
    }

    private static void assertState(Fixture f, Joined joined, Captured original) throws Exception {
        assertTrue(f.current(joined, original));
        assertSame(original.state(), joined.session().character);
        assertSame(original.bag(), joined.session().inventory.view());
        assertEquals(original.item(), joined.player().getInventory().getItemStack(original.slot()));
        assertEquals(original.slot(), joined.player().getHeldSlot());
        assertEquals(original.hp(), joined.player().getHealth(), 0f);
        assertEquals(original.state().accountId(), joined.session().leaseAccount);
        assertEquals(original.lease(), joined.session().leaseId);
        assertFalse(joined.session().transferring);
        assertSame(f.sharedMaster, joined.session().inventoryDefinitions);
        assertTrue(joined.api().hasCharacterRuntime(joined.player().getUuid(), original.state().accountId(), original.lease()));
    }

    private record Captured(CharacterState state, InventoryStore.View bag, UUID connection, UUID lease,
                            long generation, int slot, ItemStack item, float hp) {}

    private record Joined(Player player, PlayerSessions.Session session, AstralApi api) {
        Captured capture() {
            int slot = player.getHeldSlot();
            return new Captured(session.character, session.inventory.view(), session.connectionIdentity(), session.leaseId,
                    session.characterGeneration, slot, player.getInventory().getItemStack(slot), player.getHealth());
        }
    }

    private static final class Fixture implements AutoCloseable {
        private final Path root;
        private final MasterData masterSource = StorageTransportFixture.masterData();
        private final MasterData.Snapshot sharedMaster;
        private final Worlds worlds;
        private final PlayerSessions sessions = new PlayerSessions();
        private final List<Joined> players = new ArrayList<>();
        private final List<AstralApi> apis = new ArrayList<>();

        Fixture(Path root) throws Exception {
            MinecraftServer.init();
            this.root = root;
            sharedMaster = masterSource.refresh();
            var ground = Files.createDirectories(root.resolve("worlds"));
            var bootstrap = new JsonObject();
            var spawns = new JsonArray();
            var definitions = new JsonArray();
            for (String id : List.of(Worlds.FIRST_WORLD, "skill_tree", HUB, FIELD)) {
                var folder = Files.createDirectories(ground.resolve(id.equals(FIELD) ? "overworld/field_fixture" : id));
                BinaryTagIO.writer().write(CompoundBinaryTag.empty(), folder.resolve("level.dat"), BinaryTagIO.Compression.GZIP);
                var manager = MinecraftServer.getInstanceManager();
                var instance = manager.createInstanceContainer(new AnvilLoader(folder, DimensionType.OVERWORLD.key()));
                try {
                    var chunk = instance.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
                    instance.setBlock(1, 63, 1, Block.STONE);
                    instance.saveChunkToStorage(chunk).get(5, TimeUnit.SECONDS);
                } finally {
                    instance.unloadChunk(0, 0);
                    manager.unregisterInstance(instance);
                }
                var spawn = new JsonObject();
                spawn.addProperty("id", id);
                spawn.addProperty("x", 1.5);
                spawn.addProperty("y", 64);
                spawn.addProperty("z", 1.5);
                spawn.addProperty("yaw", 0);
                spawn.addProperty("pitch", 0);
                spawns.add(spawn);
                var definition = new JsonObject();
                definition.addProperty("id", id);
                definition.addProperty("baseWorldPath", id.equals(FIELD) ? FIELD_PATH : id);
                definition.addProperty("worldType", id.equals(FIELD) ? "OVERWORLD" : id.equals(Worlds.FIRST_WORLD) ? "BASE" : "HUB");
                definitions.add(definition);
            }
            bootstrap.add("worlds", spawns);
            bootstrap.add("npcs", new JsonArray());
            worlds = new Worlds(ground, bootstrap, definitions);
            // テストの初回接続はロード済みのスポーンへ直接置く。移動先のフィールドでは自動ロードを使う。
            worlds.instance(Worlds.FIRST_WORLD).enableAutoChunkLoad(false);
            worlds.instance(HUB).enableAutoChunkLoad(false);
        }

        Joined joinNew(String name, String world, float hp, int slot, Material marker) throws Exception {
            var transport = new StorageTransportFixture();
            var api = transport.connect(root.resolve("fake-api-" + apis.size()));
            api.startCharacterRuntime();
            apis.add(api);
            return join(api, transport.playerId(), name, world, hp, slot, marker);
        }

        Joined join(AstralApi api, UUID uuid, String name, String world, float hp, int slot, Material marker) throws Exception {
            var connection = new PlayerConnection() {
                @Override public void sendPacket(SendablePacket ignored) {}
                @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
            };
            connection.setClientState(ConnectionState.PLAY);
            connection.setServerState(ConnectionState.PLAY);
            var player = new Player(connection, new GameProfile(uuid, name));
            connection.setPlayer(player);
            player.setInstance(worlds.instance(world), worlds.spawn(world)).get(5, TimeUnit.SECONDS);
            var session = sessions.begin(player);
            var state = api.loadCharacter(uuid, sharedMaster).state();
            var joined = new Joined(player, session, api);
            players.add(joined);
            session.character = state;
            assertTrue(session.updateLease(api, state));
            var bag = new InventoryStore(api).load(uuid, state.accountId(), sharedMaster);
            session.inventoryDefinitions = sharedMaster;
            session.inventory.initialize(bag);
            session.joining = false;
            state.apply(player, true);
            player.setHealth(hp);
            player.setHeldItemSlot((byte) slot);
            player.getInventory().setItemStack(slot, ItemStack.of(marker));
            return joined;
        }

        SkillActions attachSkills(Joined joined) throws Exception {
            var key = PaladinDefensePilot.KEY;
            var script = new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, key.id(), "test-only", """
                    ({id:'paladin_defense_conversion',compileDefense(){return {
                        schemaVersion:1,phase:'incomingDefenseBeforeModifiers',sourceStat:'ATTACK',targetStat:'DEFENSE',
                        operation:'add_nonnegative_scaled',multiplier:0.2
                    };}})
                    """);
            final PassiveDefenseProgram defense;
            try (var engine = Engine.create()) {
                defense = new PaladinDefensePilot(engine, new GraalScriptRuntime.Limits(1, Duration.ofSeconds(5),
                        Duration.ofSeconds(2), 100_000, 1024, 1024)).load(new ScriptBundle("test-only", List.of(script)));
            }
            var compiled = new ScriptRegistry.Prepared<>("world-fixture",
                    new ScriptRegistry.Master<>(sharedMaster.revision(), sharedMaster, Set.of(key)),
                    Map.of(key, script.sha256()), defense);
            var incoming = new DefensePrograms.Snapshot(sharedMaster,
                    Map.of(key.id(), new PassiveDefenseProgram.Published<>(compiled)));
            var api = SelfHealPilotTransport.connect(root.resolve("fake-skills"), joined.session().character.accountId());
            var attacks = new AttackActions(sessions, ignored -> false, (who, what) -> {}, api.messages());
            var skills = new SkillActions(api, masterSource, sessions, null, false, false, attacks, ignored -> false,
                    () -> incoming, new ActivePrograms<>(Set.of(), ignored -> null), ignored -> null);
            skills.reload(joined.player(), joined.session(), joined.session().character);
            sessions.finish(joined.session(), () -> {}).get(5, TimeUnit.SECONDS);
            skills.register();
            MinecraftServer.getSchedulerManager().processTick();
            return skills;
        }

        boolean current(Joined joined, Captured original) {
            var session = joined.session();
            return sessions.gameplay(joined.player()) == session
                    && original.connection().equals(session.connectionIdentity())
                    && original.generation() == session.characterGeneration
                    && original.state().accountId().equals(session.character.accountId());
        }

        void depart(Joined joined) {
            sessions.remove(joined.player());
            joined.session().closeLease(joined.api());
            joined.player().remove();
            players.remove(joined);
        }

        void until(BooleanSupplier completed) {
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (System.nanoTime() < deadline) {
                MinecraftServer.getSchedulerManager().processTick();
                if (completed.getAsBoolean()) return;
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(2));
            }
            fail("予定した移動が制限時間内に完了しませんでした");
        }

        @Override public void close() {
            for (var joined : List.copyOf(players)) depart(joined);
            sessions.shutdown(ignored -> CompletableFuture.completedFuture(null));
            apis.forEach(AstralApi::stopCharacterRuntime);
            var manager = MinecraftServer.getInstanceManager();
            for (String id : worlds.names()) manager.unregisterInstance(worlds.instance(id));
        }
    }
}
