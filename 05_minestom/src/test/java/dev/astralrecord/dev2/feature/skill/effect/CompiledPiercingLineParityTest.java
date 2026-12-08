package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.feature.scripting.ActivePrograms;
import dev.astralrecord.dev2.feature.scripting.PiercingLineProgram;
import dev.astralrecord.dev2.feature.scripting.GraalBundleLoader;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.particle.Particle;
import org.graalvm.polyglot.Engine;
import org.junit.Test;

public class CompiledPiercingLineParityTest {
    private static final String JSON = """
            {"version":1,"operation":"directAndInheritedPiercingLine",
              "parameters":{"range":{"key":"range","fallback":23},"speed":{"key":"projectileSpeed","fallback":2},
               "padding":{"key":"projectileHitRadius","fallback":0.55},"damage":{"key":"damageRatio","fallback":1.5},
               "decay":{"key":"pierceDecay","fallback":0.8},"maxHits":{"key":"maxHits","fallback":3}},
              "direct":{"volume":1,"pitch":0.8,"impactRadius":0.55,"impactPoints":12,"impactVolume":0.8,"pitchStep":0.13},
              "inherited":{"advance":0.1,"impactRadius":0.3,"impactPoints":8}}
            """;

    @Test public void strictDeclarationAndSeparateDirectAndInheritedPolicies() throws Exception {
        for (String bad : List.of(JSON.replace("directAndInheritedPiercingLine", "arbitrary"),
                JSON.replace("\"version\":1", "\"version\":1,\"version\":1"),
                JSON.replace("projectileSpeed", "other"),
                JSON.replace("\"fallback\":0.8", "\"fallback\":1e400"),
                JSON.replace("impactPoints\":12", "impactPoints\":12.5"), JSON + "{}")) {
            assertThrows(IOException.class, () -> PiercingLineProgram.parse(bad));
        }
        var program = PiercingLineProgram.parse(JSON);
        var p = JsonParser.parseString("""
                {"range":"never","projectileSpeed":1.75,"projectileHitRadius":null,"damageRatio":0,
                 "pierceDecay":1.2,"maxHits":7}
                """).getAsJsonObject();
        assertEquals(new PiercingLineProgram.Values(23, 1.75, .55, 1.5, 1, 6), program.directValues(p));
        assertEquals(new PiercingLineProgram.Values(23, 1.75, .55, 1.5, 1.2, 7), program.inheritedValues(p));
        p.addProperty("maxHits", 1);
        assertEquals(2, program.directValues(p).maxHits());
        assertEquals(1, program.inheritedValues(p).maxHits());
    }

    @Test(timeout = 30_000) public void comparesCurrentDirectAndInheritedDamageVisualsAndLifecycle() throws Exception {
        var artifact = System.getProperty("astralrecord.piercingLineGuest");
        var program = artifact != null ? compile(Files.readString(Path.of(artifact))) : compile(ScriptBundle.readBundled()
                .entries().stream().filter(entry -> entry.id().equals(PiercingLineProgram.ID)).findFirst().orElseThrow().source());
        for (String scenario : List.of("open", "wall", "range", "lateCancel", "inherited", "inheritedWall", "inheritedOne")) {
            var result = run(program, scenario);
            assertEquals(scenario, run(null, scenario), result);
            var expected = switch (scenario) {
                case "open" -> List.of(80f, 90f, 100f);
                case "wall", "range" -> List.of(80f, 100f, 100f);
                case "lateCancel" -> List.of(100f, 100f, 100f);
                case "inherited" -> List.of(90f, 95f, 97.5f);
                default -> List.of(90f, 100f, 100f);
            };
            assertEquals(scenario, expected, result.health());
            if (scenario.equals("wall")) {
                var sounds = result.frames().stream().flatMap(List::stream).filter(Sound.class::isInstance).toList();
                assertEquals(3, sounds.size()); // launch, first target and wall, not a second target.
            }
            if (scenario.equals("inherited")) {
                assertEquals(List.of("first"), result.frames().getFirst().stream().filter(String.class::isInstance).toList());
                var contacts = result.frames().stream().flatMap(List::stream).filter(String.class::isInstance).toList();
                assertEquals(List.of("first", "second", "third"), contacts);
            }
        }
    }

    @Test(timeout = 20_000) public void acceptedCastPinsInheritedPlanUntilNormalArrowConsumesThatGrant() throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new Pos(8, 64, 8);
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var packets = new ArrayList<Object>();
        var source = player(origin, packets);
        var first = mob(source, origin.add(0, 0, 3));
        var mastery = InheritanceBowTestFixture.bound();
        var bound = new AtomicBoolean(true);
        var effects = new SkillEffects(ignored -> Map.of(), target -> target == first, new SkillEffects.Resources() {
            @Override public boolean consume(Player player, Map<Resource, Double> costs) {
                InheritanceBowTestFixture.assertPayment(source, player, costs);
                return true;
            }
            @Override public Resolved passive(Player player, String id) {
                return bound.get() && id.equals(RangedMigrationEffects.MASTERY) ? mastery : null;
            }
        });
        var stats = Map.of("ATTACK", 100d, "DEXTERITY", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d);
        var master = StorageTransportFixture.masterData().refresh();
        var plan = PiercingLineProgram.parse(JSON);
        var newer = PiercingLineProgram.parse(JSON.replace("\"key\":\"damageRatio\",\"fallback\":1.5",
                "\"key\":\"damageRatio\",\"fallback\":0.6"));
        var program = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                master, "piercing-generation-a", PiercingLineProgram.ID, "a".repeat(64), invocation ->
                invocation.executePiercingLine(plan));
        var replacement = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                master, "piercing-generation-b", PiercingLineProgram.ID, "b".repeat(64), invocation ->
                invocation.executePiercingLine(newer));
        var active = new AtomicBoolean(true);
        var params = new JsonObject();
        params.addProperty("damageRatio", .20);
        params.addProperty("pierceDecay", .5);
        params.addProperty("maxHits", 3);
        params.addProperty("inheritanceDurationTicks", 1200);
        try {
            source.setInstance(world, origin).get(5, TimeUnit.SECONDS);
            first.setInstance(world, origin.add(0, 0, 3)).get(5, TimeUnit.SECONDS);
            assertTrue(effects.executeActive(source, program, params, stats, Set.of(), ignored -> {}, ignored -> {},
                    active::get, "BOW", () -> true, true, false, id -> mastery, null,
                    InheritanceBowTestFixture.payment()).accepted());
            var grant = RangedState.current(source).inheritance.get(PiercingLineProgram.ID);
            assertNotNull(grant);
            assertEquals(.20, grant.piercingLinePlan.values().damage(), .0001);
            assertEquals(.5, grant.piercingLinePlan.values().decay(), .0001);
            assertEquals(3, grant.piercingLinePlan.values().maxHits());
            assertEquals(.1, grant.piercingLinePlan.visual().advance(), .0001);
            params.addProperty("damageRatio", .99);
            assertEquals(.20, grant.piercingLinePlan.values().damage(), .0001);

            var bow = effects.prepareCompiledNormalBow(source, origin.add(0, 1.62, 0), stats, "BOW", active::get,
                    () -> true, null, id -> bound.get() && id.equals(RangedMigrationEffects.MASTERY) ? mastery : null,
                    InheritanceBowTestFixture.plan(PiercingLineProgram.ID, true, InheritanceBowTestFixture.EFFECTIVE), false);
            bow.hit(first, true);
            assertEquals("first inherited hit still uses the approved cast plan", 90f, first.currentHealth(), .01f);

            var nextParams = new JsonObject();
            nextParams.addProperty("damageRatio", .60);
            nextParams.addProperty("inheritanceDurationTicks", 1200);
            assertTrue(effects.executeActive(source, replacement, nextParams, stats, Set.of(), ignored -> {}, ignored -> {},
                    active::get, "BOW", () -> true, true, false, id -> mastery, null,
                    InheritanceBowTestFixture.payment()).accepted());
            var refreshed = RangedState.current(source).inheritance.get(PiercingLineProgram.ID);
            assertNotSame(grant, refreshed);
            assertEquals(.60, refreshed.piercingLinePlan.values().damage(), .0001);
            bow.hit(first, true); // A prepared arrow cannot consume a replaced grant.
            assertEquals(90f, first.currentHealth(), .01f);
            effects.prepareCompiledNormalBow(source, origin.add(0, 1.62, 0), stats, "BOW", active::get,
                    () -> true, null, id -> bound.get() && id.equals(RangedMigrationEffects.MASTERY) ? mastery : null,
                    InheritanceBowTestFixture.plan(PiercingLineProgram.ID, true, InheritanceBowTestFixture.EFFECTIVE), false).hit(first, true);
            assertEquals("new arrows use the newly accepted plan", 60f, first.currentHealth(), .01f);
        } finally {
            bound.set(false);
            first.remove();
            source.remove();
            manager.unregisterInstance(world);
        }
    }

    private record Observation(List<Float> health, List<List<Object>> frames) {}
    private record Sound(String id, float volume, float pitch) {}

    private static Observation run(PiercingLineProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new Pos(8.5, 64, 8.5);
        var packets = new ArrayList<Object>();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var source = player(origin, packets);
        var first = mob(source, origin.add(0, 0, 3));
        var second = mob(source, origin.add(0, 0, 5));
        var third = mob(source, origin.add(0, 0, 6.5));
        try {
            source.setInstance(world, origin).get(5, TimeUnit.SECONDS);
            first.setInstance(world, origin.add(0, 0, 3)).get(5, TimeUnit.SECONDS);
            second.setInstance(world, origin.add(0, 0, 5)).get(5, TimeUnit.SECONDS);
            third.setInstance(world, origin.add(0, 0, 6.5)).get(5, TimeUnit.SECONDS);
            if (scenario.toLowerCase(java.util.Locale.ROOT).endsWith("wall")) world.setBlock(8, 65, 12, Block.STONE);
            var params = new JsonObject();
            params.addProperty("range", scenario.equals("range") ? 3.8 : 12);
            params.addProperty("projectileSpeed", 1);
            params.addProperty("damageRatio", .20);
            params.addProperty("pierceDecay", .50);
            params.addProperty("maxHits", scenario.equals("inheritedOne") ? 1 : scenario.startsWith("inherited") ? 3 : 2);
            var active = new AtomicBoolean(true);
            var resources = new SkillEffects.Resources() {
                @Override public void hit(Player player, LivingEntity target, float applied, double damage,
                                          boolean critical, boolean defeated) {
                    assertSame(source, player);
                    packets.add(target == first ? "first" : target == second ? "second" : "third");
                }
            };
            var cast = new SkillEffects.Cast(source, world, origin.asVec(), origin.asVec().add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), params,
                    Map.of("ATTACK", 100d, "DEXTERITY", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d),
                    ignored -> {}, ignored -> {}, active::get, ignored -> Map.of(), new SkillTargeting(target -> true),
                    Set.of(), resources, 1, new MagicMigrationEffects(), "BOW", () -> true);
            packets.clear();
            if (scenario.startsWith("inherited")) {
                var impact = cast.eye().add(0, 0, 2.8);
                if (program == null) SharpshooterMigrationEffects.inheritedPierce(cast, first, impact, cast.forward(), .5);
                else CompiledPiercingLineEffect.inherited(cast, first, impact, cast.forward(), .5,
                        program.inheritedValues(cast.params()), program.inherited());
            } else {
                var accepted = program == null ? SkillEffects.Execution.of(LegacyPiercingLineEffect.piercingLine(cast))
                        : CompiledPiercingLineEffect.execute(cast, program);
                assertTrue(accepted.accepted());
            }
            var frames = new ArrayList<List<Object>>();
            for (int tick = 0; tick < 16; tick++) {
                frames.add(List.copyOf(packets));
                packets.clear();
                if (tick == 1 && scenario.equals("lateCancel")) active.set(false);
                world.scheduler().processTick();
            }
            return new Observation(List.of(first.currentHealth(), second.currentHealth(), third.currentHealth()), frames);
        } finally {
            first.remove();
            second.remove();
            third.remove();
            source.remove();
            manager.unregisterInstance(world);
        }
    }

    private static CombatMob mob(Player source, Pos at) {
        var spec = JsonParser.parseString("""
                {"id":"target","category":"BOSS","entityType":"ZOMBIE","name":"Target","level":1,
                 "baseStats":[{"status":"MAX_HEALTH","value":100}]}
                """).getAsJsonObject();
        return CombatMob.challenge(spec, 1, at, p -> p == source, ignored -> CombatDefense.NONE, null, 1, 1, 0, 0);
    }

    private static Player player(Pos origin, List<Object> packets) {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof ParticlePacket particle) packets.add(particle);
                if (packet instanceof SoundEffectPacket sound)
                    packets.add(new Sound(sound.soundEvent().key().asString(), sound.volume(), sound.pitch()));
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var source = new Player(connection, new GameProfile(UUID.randomUUID(), "PiercingTester"));
        source.setRespawnPoint(origin);
        connection.setPlayer(source);
        return source;
    }

    private static PiercingLineProgram compile(String source) throws Exception {
        var key = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, PiercingLineProgram.ID);
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("piercing-line-fixture", List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, PiercingLineProgram.ID, digest, source)));
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
        try (var engine = Engine.create()) {
            var loader = new GraalBundleLoader(engine, limits, Map.of(ScriptRegistry.Kind.SKILL, Set.of(PiercingLineProgram.HOOK)),
                    ignored -> {});
            var runtime = loader.load(bundle);
            try {
                return PiercingLineProgram.parse(runtime.invoke(key, PiercingLineProgram.HOOK, "{}")
                        .toCompletableFuture().get(10, TimeUnit.SECONDS));
            } finally {
                runtime.close();
                runtime.termination().toCompletableFuture().get(10, TimeUnit.SECONDS);
            }
        }
    }
}
