package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.combat.NormalAttack;
import dev.astralrecord.dev2.feature.scripting.ActivePrograms;
import dev.astralrecord.dev2.feature.scripting.DefensePrograms;
import dev.astralrecord.dev2.feature.scripting.PaladinDefensePilot;
import dev.astralrecord.dev2.feature.scripting.PassiveDefenseProgram;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.scripting.ScriptGenerationPublisher;
import dev.astralrecord.dev2.feature.skill.effect.SkillBuffs;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import dev.astralrecord.dev2.infrastructure.api.DefensePilotTransport;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.graalvm.polyglot.Engine;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class SkillDefenseIntegrationTest {
    private static final ScriptRegistry.Key KEY = PaladinDefensePilot.KEY;
    private static final CombatDefense BASE = new CombatDefense(3, 50, 7, 11, 13);
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test(timeout = 30_000) public void actualSkillActionsReadsOnePairedProgramAndPreservesCombatEligibilityAndModifiers()
            throws Exception {
        MinecraftServer.init();
        var permit = new AtomicBoolean(true);
        var revision = new AtomicReference<>(UUID.randomUUID());
        var masters = masters(permit, revision);
        var original = masters.refresh();
        var source = new AtomicReference<>(new ScriptRegistry.Master<>(original.revision(), original, Set.of(KEY)));
        var active = new AtomicReference<DefensePrograms.Snapshot>();
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var sessions = new PlayerSessions();
        var bound = join(world, sessions, "BoundDefense", 25);
        var unbound = join(world, sessions, "UnboundDefense", 25);
        var below = join(world, sessions, "LowDefense", 1);
        var transport = new DefensePilotTransport();
        transport.configure(bound.session().character.accountId(), true);
        transport.configure(unbound.session().character.accountId(), false);
        transport.configure(below.session().character.accountId(), true);
        var api = transport.connect(temporary.newFolder().toPath());
        var attacks = new AttackActions(sessions, ignored -> false, (player, target) -> {}, api.messages());

        try (var engine = Engine.create();
             var stage = Executors.newSingleThreadExecutor();
             var registry = new ScriptRegistry<MasterData.Snapshot, PassiveDefenseProgram>(1, ignored -> {})) {
            assertThrows(NullPointerException.class, () ->
                    new SkillActions(api, masters, sessions, null, false, false, attacks, ignored -> false, active::get, new ActivePrograms<>(Set.of(), ignored -> null), ignored -> null));
            active.set(new DefensePrograms.Snapshot(original, Map.of()));
            assertThrows(IllegalStateException.class, () ->
                    new SkillActions(api, masters, sessions, null, false, false, attacks, ignored -> false, active::get, new ActivePrograms<>(Set.of(), ignored -> null), ignored -> null));

            var loader = new PaladinDefensePilot(engine, new GraalScriptRuntime.Limits(1, Duration.ofSeconds(5),
                    Duration.ofSeconds(2), 100_000, 1024, 1024));
            var publisher = new ScriptGenerationPublisher<>(registry, source::get, loader, ignored -> {});
            String artifact = System.getProperty("astralrecord.defensePilotArtifact");
            var real = artifact != null ? ScriptBundle.read(Path.of(artifact)) : fixture("0.2");
            publish(stage, registry, publisher, active, real);
            var skills = new SkillActions(api, masters, sessions, null, false, false, attacks, ignored -> false, active::get, new ActivePrograms<>(Set.of(), ignored -> null), ignored -> null);
            for (var target : List.of(bound, unbound, below)) {
                skills.reload(target.player(), target.session(), target.session().character);
                flush(sessions, target.session());
            }
            assertEquals(new CombatDefense(3, 70, 7, 11, 13), skills.defense(bound.player(), BASE));
            assertEquals(BASE, skills.defense(unbound.player(), BASE));
            assertEquals(BASE, skills.defense(below.player(), BASE));

            assertTrue(SkillBuffs.apply(bound.player(), "fixture", 200,
                    List.of(new SkillBuffs.Modifier("DEFENSE", SkillBuffs.Operation.SCALAR, .5)), false));
            var modified = skills.defense(bound.player(), BASE);
            assertEquals(new CombatDefense(3, 105, 7, 11, 13), modified);
            assertEquals(new CombatDefense(3, 105, 7, 11, 13).damageMultiplier(200, NormalAttack.Kind.MELEE, 0, 0),
                    modified.damageMultiplier(200, NormalAttack.Kind.MELEE, 0, 0), 0d);
            // 状態異常などが参照する通常の能力値に変換分は入らない。
            assertEquals(0d, skills.conditionStats(bound.player()).getOrDefault("DEFENSE", 0d), 0d);
            SkillBuffs.clear(bound.player());

            // Same loaded script still uses the paired earlier master until a refreshed pair is published.
            permit.set(false);
            revision.set(UUID.randomUUID());
            var denied = masters.refresh();
            assertNotSame(original, denied);
            assertEquals(70, skills.defense(bound.player(), BASE).general(), 0d);
            var oldProgram = active.get().required(KEY.id());
            assertThrows(IllegalArgumentException.class,
                    () -> new DefensePrograms.Snapshot(denied, Map.of(KEY.id(), oldProgram)));
            assertThrows(IllegalArgumentException.class,
                    () -> new DefensePrograms.Snapshot(original, Map.of("wrong_skill", oldProgram)));
            source.set(new ScriptRegistry.Master<>(denied.revision(), denied, Set.of(KEY)));
            publish(stage, registry, publisher, active, real);
            assertEquals(BASE, skills.defense(bound.player(), BASE));

            permit.set(true);
            revision.set(UUID.randomUUID());
            var restored = masters.refresh();
            source.set(new ScriptRegistry.Master<>(restored.revision(), restored, Set.of(KEY)));
            publish(stage, registry, publisher, active, fixture("0.45"));
            assertEquals(95, skills.defense(bound.player(), BASE).general(), 0d);
            transport.configure(bound.session().character.accountId(), false);
            skills.reload(bound.player(), bound.session(), bound.session().character);
            flush(sessions, bound.session());
            assertEquals(BASE, skills.defense(bound.player(), BASE));
            assertEquals(BASE, skills.defense(unbound.player(), BASE));
        } finally {
            sessions.shutdown(player -> CompletableFuture.completedFuture(null));
            for (var target : List.of(bound, unbound, below)) target.player().remove();
            MinecraftServer.getInstanceManager().unregisterInstance(world);
        }
    }

    private static void publish(java.util.concurrent.ExecutorService stage,
                                ScriptRegistry<MasterData.Snapshot, PassiveDefenseProgram> registry,
                                ScriptGenerationPublisher<MasterData.Snapshot, PassiveDefenseProgram> publisher,
                                AtomicReference<DefensePrograms.Snapshot> active, ScriptBundle bundle) throws Exception {
        stage.submit(() -> {
            publisher.publish(bundle);
            try (var lease = registry.acquire(KEY).orElseThrow()) {
                var plan = new PassiveDefenseProgram.Published<>(lease.prepared());
                active.set(new DefensePrograms.Snapshot(plan.masterSnapshot(), Map.of(KEY.id(), plan)));
            }
            return null;
        }).get(10, TimeUnit.SECONDS);
    }

    private static ScriptBundle fixture(String multiplier) {
        return new ScriptBundle("fixture:" + multiplier, List.of(new ScriptBundle.Entry(ScriptBundle.Kind.SKILL,
                KEY.id(), "fixture:" + multiplier, """
                ({id:'paladin_defense_conversion',compileDefense(){return {
                    schemaVersion:1,phase:'incomingDefenseBeforeModifiers',sourceStat:'ATTACK',
                    targetStat:'DEFENSE',operation:'add_nonnegative_scaled',multiplier:%s
                };}})
                """.formatted(multiplier))));
    }

    private static MasterData masters(AtomicBoolean permit, AtomicReference<UUID> revision) {
        return new MasterData(path -> {
            if (path.equals("master-data/health")) return JsonParser.parseString("""
                    {"lastSeedRunId":"%s","lastSeedRunStatus":"SUCCEEDED","lastSucceededAt":"2026-12-07T00:00:00Z"}
                    """.formatted(revision.get()));
            if (path.startsWith("Class/details?")) return JsonParser.parseString("""
                    {"generation":"fixture","total":1,"items":[{"master":{"schemaVersion":1,"id":"paladin","usableSkills":%s}}]}
                    """.formatted(permit.get() ? "[\"paladin_defense_conversion\"]" : "[]"));
            if (path.startsWith("Skill/details?")) return JsonParser.parseString("""
                    {"generation":"fixture","total":1,"items":[{"master":{"schemaVersion":1,"id":"paladin_defense_conversion",
                    "implementationId":"paladin_defense_conversion","requiredLevel":10,"passive":{"bindRequired":true}}}]}
                    """);
            if (path.startsWith("Item/details?")) return JsonParser.parseString("""
                    {"generation":"fixture","total":0,"items":[]}
                    """);
            if (path.equals("Mob?category=NPC")) return JsonParser.parseString("[]");
            if (path.equals("master-data/runtime-filebase"))
                return JsonParser.parseString("{\"schemaVersion\":1,\"files\":[]}");
            throw new AssertionError(path);
        });
    }

    private static Target join(InstanceContainer world, PlayerSessions sessions, String name, int level) throws Exception {
        var wire = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        wire.setClientState(ConnectionState.PLAY);
        wire.setServerState(ConnectionState.PLAY);
        var player = new Player(wire, new GameProfile(UUID.randomUUID(), name));
        wire.setPlayer(player);
        player.setInstance(world, new Pos(8, 64, 8)).get(5, TimeUnit.SECONDS);
        var session = sessions.begin(player);
        session.character = new CharacterState(player.getUuid(), UUID.randomUUID(), name, 0, 0, level, 0,
                "paladin", "fixture", 1, 0, 0, 0, 0, 0, false, Map.of("ATTACK", 92d), List.of(), Map.of(),
                List.of(), List.of(), new CharacterHealth(30, Map.of()));
        session.joining = false;
        return new Target(player, session);
    }

    private static void flush(PlayerSessions sessions, PlayerSessions.Session session) throws Exception {
        sessions.finish(session, () -> {}).get(5, TimeUnit.SECONDS);
        MinecraftServer.getSchedulerManager().processTick();
    }

    private record Target(Player player, PlayerSessions.Session session) {}
}
