package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.scripting.ActivePrograms;
import dev.astralrecord.dev2.feature.scripting.ArrowRainProgram;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.feature.scripting.HunterArrowRainPilot;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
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
import java.util.concurrent.atomic.AtomicInteger;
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

public class CompiledArrowRainParityTest {
    private static final String JSON = """
            {
              "version": 1,
              "operation": "openingAndInheritedRain",
              "parameters": {
                "openingSpeed": {
                  "key": "openingSpeed",
                  "fallback": 1.6
                },
                "range": {
                  "key": "range",
                  "fallback": 18
                },
                "openingPadding": {
                  "key": "openingHitRadius",
                  "fallback": 0.45
                },
                "radius": {
                  "key": "radius",
                  "fallback": 3
                },
                "arrows": {
                  "key": "arrowCount",
                  "fallback": 45
                },
                "padding": {
                  "key": "rainHitRadius",
                  "fallback": 0.75
                },
                "ratios": {
                  "key": "damageRatios",
                  "opening": 0.84,
                  "rain": 0.36
                }
              },
              "opening": {
                "gravity": 0.05,
                "ticks": 24,
                "volume": 1,
                "pitch": 0.8
              },
              "rain": {
                "gravity": 0.14,
                "arrowsPerTick": 3,
                "maximumArrows": 96,
                "sourceHeight": 5,
                "sourceRadius": 1.25,
                "minJitter": -0.45,
                "maxJitter": 0.46,
                "minFlight": 10,
                "maxFlightExclusive": 15,
                "groundAbove": 6,
                "groundBelow": 32,
                "ringHeight": 0.08,
                "ringMinimum": 16,
                "ringDensity": 8
              },
              "shieldMultiplier": 0.1
            }
            """;

    @Test public void validatesLimitsAndKeepsOpeningAndRainRatiosIndependent() throws Exception {
        for (String invalid : List.of(JSON.replace("openingAndInheritedRain", "anything"),
                JSON.replace("\"version\": 1", "\"version\": 1,\"version\": 1"),
                JSON.replace("\"maximumArrows\": 96", "\"maximumArrows\": 97"),
                JSON.replace("\"minFlight\": 10", "\"minFlight\": 15"),
                JSON.replace("\"fallback\": 45", "\"fallback\": 4.5"), JSON + "{}")) {
            assertThrows(IOException.class, () -> ArrowRainProgram.parse(invalid));
        }
        var program = ArrowRainProgram.parse(JSON);
        var raw = JsonParser.parseString("""
                {"damageRatios":[0.5,0.2],"arrowCount":200,"radius":2,"openingSpeed":2,
                 "openingHitRadius":0.2,"rainHitRadius":0.6}
                """).getAsJsonObject();
        var plan = program.resolve(raw);
        assertEquals(new ArrowRainProgram.Opening(2, .05, 24, 18, .2, .5, .1, 1f, .8f), plan.opening());
        assertEquals(.2, plan.rain().damage(), .001);
        assertEquals(96, plan.rain().arrows());
        assertEquals(2, plan.rain().radius(), .001);
        assertEquals(.6, plan.rain().padding(), .001);
        assertEquals(3, plan.rain().pattern().arrowsPerTick());
        raw.addProperty("radius", 8);
        assertEquals(2, plan.rain().radius(), .001);
    }

    @Test(timeout = 30_000) public void comparesThroughFirstRainFrameWithoutAssumingRandomFlightPaths() throws Exception {
        var program = loadProgram();
        for (String scenario : List.of("target", "wall", "flightEnd", "cancelled", "inheritance")) {
            var result = run(program, scenario);
            assertEquals(scenario, run(null, scenario), result);
            long rings = result.frames().stream().flatMap(List::stream).filter(p -> p instanceof ParticlePacket part
                    && part.particle().equals(Particle.ENCHANT)).count();
            assertEquals(scenario, List.of("target", "wall", "inheritance").contains(scenario) ? 24 : 0, rings);
            if (scenario.equals("inheritance")) {
                assertEquals(100f, result.health(), .01f);
                assertFalse(result.frames().stream().flatMap(List::stream).anyMatch(Sound.class::isInstance));
            } else {
                assertEquals(new Sound("minecraft:entity.arrow.shoot", 1f, .8f), result.frames().getFirst().getFirst());
                assertEquals(scenario, scenario.equals("target") ? 50f : 100f, result.health(), .01f);
            }
        }
    }

    @Test(timeout = 20_000) public void onlyAcceptedVersionCanGrantInheritedRain() throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new Pos(8.5, 64, 8.5);
        var packets = new ArrayList<Object>();
        var source = player(origin, packets);
        var valid = new AtomicBoolean(true);
        var allowSpend = new AtomicBoolean(false);
        var charges = new AtomicInteger();
        var program = loadProgram();
        var master = StorageTransportFixture.masterData().refresh();
        var mastery = InheritanceBowTestFixture.bound();
        var effects = new SkillEffects(ignored -> Map.of(), victim -> false, new SkillEffects.Resources() {
            @Override public boolean consume(Player player, Map<Resource, Double> costs) {
                InheritanceBowTestFixture.assertPayment(source, player, costs);
                charges.incrementAndGet();
                return allowSpend.get();
            }

            @Override public Resolved passive(Player player, String id) {
                return id.equals(RangedMigrationEffects.MASTERY) ? mastery : null;
            }
        });
        var accepted = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                master, "rain-a", ArrowRainProgram.ID, "a".repeat(64), input -> input.executeArrowRain(program));
        var skipped = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                master, "rain-b", ArrowRainProgram.ID, "b".repeat(64), input -> SkillEffects.Execution.ACCEPTED);
        var params = new JsonObject();
        params.addProperty("inheritanceDurationTicks", 1200);
        params.addProperty("radius", 2);
        var eye = origin.add(0, 1.62, 0);
        var point = eye.asVec().add(0, 0, 3);
        java.util.function.Supplier<RangedNormalBow> bow = () -> effects.prepareCompiledNormalBow(
                source, eye, Map.of(), "BOW", valid::get, () -> true, null,
                id -> id.equals(RangedMigrationEffects.MASTERY) ? mastery : null,
                InheritanceBowTestFixture.plan(ArrowRainProgram.ID, true, InheritanceBowTestFixture.ANY), false);
        try {
            world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
            world.enableAutoChunkLoad(false);
            source.setInstance(world, origin).get(5, TimeUnit.SECONDS);
            assertFalse(effects.supports(ArrowRainProgram.ID));
            assertFalse(effects.executeActive(source, skipped, params, Map.of(), Set.of(), ignored -> {}, ignored -> {},
                    valid::get, "BOW", () -> true, true, false, id -> mastery, null,
                    InheritanceBowTestFixture.payment()).accepted());
            assertNull(RangedState.current(source));
            assertTrue(effects.executeActive(source, accepted, params, Map.of(), Set.of(), ignored -> {}, ignored -> {},
                    valid::get, "BOW", () -> true, true, false, id -> mastery, null,
                    InheritanceBowTestFixture.payment()).accepted());
            var plan = RangedState.current(source).inheritance.get(ArrowRainProgram.ID);
            assertNotNull(plan);
            params.addProperty("radius", 4);
            assertEquals(2, plan.arrowRainPlan.radius(), 0.0001);
            packets.clear();
            bow.get().impact(null, point, new Vec(0, 0, 1), false);
            assertEquals(1, charges.get());
            assertTrue(packets.isEmpty());
            allowSpend.set(true);
            var used = bow.get();
            used.impact(null, point, new Vec(0, 0, 1), false);
            used.impact(null, point, new Vec(0, 0, 1), false);
            assertEquals(2, charges.get());
            assertEquals(16L, packets.stream().filter(p -> p instanceof ParticlePacket particle
                    && particle.particle().equals(Particle.ENCHANT)).count());
            assertFalse(packets.stream().anyMatch(p -> p instanceof Sound));
        } finally {
            valid.set(false);
            source.remove();
            manager.unregisterInstance(world);
        }
    }

    private record Sound(String id, float volume, float pitch) {}
    private record Observation(float health, List<List<Object>> frames) {}

    private static Observation run(ArrowRainProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new Pos(8.5, 64, 8.5);
        var position = origin.add(0, 0, 3.5);
        var packets = new ArrayList<Object>();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var source = player(origin, packets);
        var target = mob(source, position);
        try {
            source.setInstance(world, origin).get(5, TimeUnit.SECONDS);
            target.setInstance(world, position).get(5, TimeUnit.SECONDS);
            if (scenario.equals("wall")) world.setBlock(8, 65, 10, Block.STONE);
            var params = JsonParser.parseString("""
                    {"damageRatios":[0.5,0.2],"arrowCount":4}
                    """).getAsJsonObject();
            if (scenario.equals("flightEnd")) params.addProperty("range", 1);
            var active = new AtomicBoolean(true);
            var cast = new SkillEffects.Cast(source, world, origin.asVec(), origin.asVec().add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), params,
                    Map.of("ATTACK", 100d, "DEXTERITY", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d),
                    ignored -> {}, ignored -> {}, active::get, ignored -> Map.of(),
                    new SkillTargeting(victim -> victim == target), Set.of(), SkillEffects.Resources.NONE,
                    1, new MagicMigrationEffects(), "BOW", () -> true);
            packets.clear();
            if (scenario.equals("inheritance")) {
                Vec center = cast.eye().add(0, 0, 2.8);
                if (program == null) LegacyArrowRainOracle.rain(cast, center, center.y(), .5);
                else CompiledArrowRainEffect.rain(cast, center, center.y(), .5, program.resolve(params).rain());
            } else if (program == null) {
                assertTrue(LegacyArrowRainOracle.arrowRain(cast));
            } else assertTrue(CompiledArrowRainEffect.execute(cast, program.resolve(params)).accepted());
            var frames = new ArrayList<List<Object>>();
            for (int frame = 0; frame < 12; frame++) {
                frames.add(List.copyOf(packets));
                boolean rainStarted = packets.stream().anyMatch(p -> p instanceof ParticlePacket part
                        && part.particle().equals(Particle.ENCHANT));
                if (rainStarted) break; // Stop before random rain projectiles emit their flight paths.
                packets.clear();
                if (frame == 0 && scenario.equals("cancelled")) active.set(false);
                world.scheduler().processTick();
            }
            return new Observation(target.currentHealth(), frames);
        } finally {
            target.remove();
            source.remove();
            manager.unregisterInstance(world);
        }
    }

    private static CombatMob mob(Player source, Pos position) {
        var spec = JsonParser.parseString("""
                {"id":"target","category":"BOSS","entityType":"ZOMBIE","name":"Target","level":1,
                 "baseStats":[{"status":"MAX_HEALTH","value":100}]}
                """).getAsJsonObject();
        return CombatMob.challenge(spec, 1, position, p -> p == source, ignored -> CombatDefense.NONE, null, 1, 1, 0, 0);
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
        var source = new Player(connection, new GameProfile(UUID.randomUUID(), "RainTester"));
        source.setRespawnPoint(origin);
        connection.setPlayer(source);
        return source;
    }

    private static ArrowRainProgram loadProgram() throws Exception {
        var guest = System.getProperty("astralrecord.arrowRainGuest");
        if (guest == null) return ArrowRainProgram.parse(JSON);
        var source = Files.readString(Path.of(guest));
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("arrow-rain-fixture", List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, ArrowRainProgram.ID, digest, source)));
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
        try (var engine = Engine.create()) {
            return new HunterArrowRainPilot(engine, limits, ignored -> {}).load(bundle);
        }
    }
}
