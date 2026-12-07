package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.scripting.BlastArrowProgram;
import dev.astralrecord.dev2.feature.scripting.AdventurerBlastArrowPilot;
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

public class CompiledBlastArrowParityTest {
    private static final String JSON = """
            {"version":1,"operation":"impactAndInheritedBlast",
             "parameters":{"range":{"key":"range","fallback":14},"speed":{"key":"projectileSpeed","fallback":1.35},
               "padding":{"key":"projectileHitRadius","fallback":0.45},"radius":{"key":"radius","fallback":4.5},
               "damage":{"key":"damageRatio","fallback":1.74},"limit":{"key":"maxTargets","fallback":6}},
             "launch":{"volume":1.15,"pitch":0.9},
             "direct":{"points":18,"hitVolume":0.9,"hitPitch":0.85,"blastVolume":0.55,"blastPitch":1.65},
             "inherited":{"points":24,"blastVolume":0.9,"blastPitch":1}}
            """;

    @Test public void validatesDeclarationAndResolvesBothPlansAgainstOneMasterSnapshot() throws Exception {
        for (String invalid : List.of(JSON.replace("impactAndInheritedBlast", "anything"),
                JSON.replace("\"version\":1", "\"version\":1,\"version\":1"),
                JSON.replace("\"fallback\":6", "\"fallback\":6.5"), JSON.replace("\"points\":18", "\"points\":1"),
                JSON.replace("\"hitPitch\":0.85", "\"hitPitch\":1e999"), JSON + "{}")) {
            assertThrows(IOException.class, () -> BlastArrowProgram.parse(invalid));
        }
        var program = BlastArrowProgram.parse(JSON);
        var params = JsonParser.parseString("""
                {"radius":3.5,"damageRatio":0.75,"range":11,"maxTargets":2,"projectileSpeed":0}
                """).getAsJsonObject();
        var plan = program.resolve(params);
        assertEquals(11, plan.direct().range(), .001);
        assertEquals(1.35, plan.direct().speed(), .001);
        assertEquals(new BlastArrowProgram.Explosion(3.5, .75, 2), plan.direct().explosion());
        assertSame(plan.direct().explosion(), plan.inherited().explosion());
        assertEquals(18, plan.direct().presentation().points());
        assertEquals(24, plan.inherited().presentation().points());
        params.addProperty("radius", 99);
        assertEquals(3.5, plan.inherited().explosion().radius(), .001);
    }

    @Test(timeout = 30_000) public void matchesBodyWallRangeCancellationAndInheritedBlast() throws Exception {
        var program = loadProgram();
        for (String scenario : List.of("body", "limit", "wall", "range", "cancelled", "pinned", "inheritance")) {
            var observed = run(program, scenario);
            assertEquals(scenario, run(null, scenario), observed);
            var sounds = observed.frames().stream().flatMap(List::stream).filter(Sound.class::isInstance)
                    .map(Sound.class::cast).toList();
            var launch = new Sound("minecraft:entity.arrow.shoot", 1.15f, .90f);
            var hit = new Sound("minecraft:entity.arrow.hit", .9f, .85f);
            var blast = new Sound("minecraft:entity.generic.explode", .55f, 1.65f);
            if (scenario.equals("inheritance")) {
                assertEquals(List.of(new Sound("minecraft:entity.generic.explode", .9f, 1f)), sounds);
                assertTrue(observed.first() < 100 && observed.second() < 100);
                assertEquals(24, observed.frames().stream().flatMap(List::stream).filter(p -> p instanceof ParticlePacket part
                        && part.particle().equals(Particle.FLAME)).count());
            } else if (scenario.equals("range") || scenario.equals("cancelled")) {
                assertEquals(List.of(launch), sounds);
                assertEquals(100, observed.first(), .01);
                assertEquals(100, observed.second(), .01);
            } else {
                assertEquals(List.of(launch, hit, blast), sounds);
                assertEquals(List.of(launch), observed.frames().getFirst()); // Blast requires a projectile tick / collision.
                if (scenario.equals("wall")) {
                    assertEquals(100, observed.first(), .01);
                    assertEquals(100, observed.second(), .01);
                } else {
                    assertTrue(observed.first() < 100);
                    if (scenario.equals("limit")) assertEquals(100, observed.second(), .01);
                    else assertTrue(observed.second() < 100);
                }
                if (scenario.equals("pinned")) assertEquals(run(program, "body"), observed);
            }
        }
    }

    private record Observation(float first, float second, List<List<Object>> frames) {}
    private record Sound(String id, float volume, float pitch) {}

    private static Observation run(BlastArrowProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new Pos(8.5, 64, 8.5);
        var firstPosition = origin.add(0, 0, 3.5);
        var secondPosition = origin.add(0, 0, 5);
        var packets = new ArrayList<Object>();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.loadChunk(0, 1).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var source = player(origin, packets);
        var first = mob(source, firstPosition);
        var second = mob(source, secondPosition);
        try {
            source.setInstance(world, origin).get(5, TimeUnit.SECONDS);
            first.setInstance(world, firstPosition).get(5, TimeUnit.SECONDS);
            second.setInstance(world, secondPosition).get(5, TimeUnit.SECONDS);
            if (scenario.equals("wall")) {
                world.setBlock(8, 64, 10, Block.STONE);
                world.setBlock(8, 65, 10, Block.STONE);
            }
            var params = new JsonObject();
            params.addProperty("range", scenario.equals("range") ? 1 : 14);
            params.addProperty("projectileSpeed", 1);
            params.addProperty("damageRatio", .20);
            params.addProperty("maxTargets", scenario.equals("limit") ? 1 : 6);
            var active = new AtomicBoolean(true);
            var resources = new SkillEffects.Resources() {
                @Override public void hit(Player player, LivingEntity victim, float applied, double damage,
                                          boolean critical, boolean defeated) {
                    assertSame(source, player);
                    packets.add(victim == first ? "first" : "second");
                }
            };
            var cast = new SkillEffects.Cast(source, world, origin.asVec(), origin.asVec().add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), params,
                    Map.of("ATTACK", 100d, "DEXTERITY", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d),
                    ignored -> {}, ignored -> {}, active::get, ignored -> Map.of(),
                    new SkillTargeting(victim -> victim == first || victim == second), Set.of(), resources,
                    1, new MagicMigrationEffects(), "BOW", () -> true);
            packets.clear();
            if (scenario.equals("inheritance")) {
                var point = cast.eye().add(0, 0, 2.5);
                if (program == null) oldInherited(cast, point, .5);
                else CompiledBlastArrowEffect.inherited(cast, point, .5, program.resolve(params).inherited());
            } else if (program == null) oldDirect(cast);
            else assertTrue(CompiledBlastArrowEffect.execute(cast, program.resolve(params).direct()).accepted());
            if (scenario.equals("pinned")) {
                params.addProperty("damageRatio", .9);
                params.addProperty("radius", .5);
            }
            var frames = new ArrayList<List<Object>>();
            for (int frame = 0; frame < 16; frame++) {
                frames.add(List.copyOf(packets));
                packets.clear();
                if (frame == 1 && scenario.equals("cancelled")) active.set(false);
                world.scheduler().processTick();
            }
            return new Observation(first.currentHealth(), second.currentHealth(), frames);
        } finally {
            first.remove();
            second.remove();
            source.remove();
            manager.unregisterInstance(world);
        }
    }

    private static void oldDirect(SkillEffects.Cast cast) {
        double radius = cast.positive("radius", 4.5);
        double ratio = cast.positive("damageRatio", 1.74);
        int limit = cast.positiveInt("maxTargets", 6);
        SkillEffects.projectile(cast, cast.positive("range", 14), cast.positive("projectileSpeed", 1.35),
                cast.positive("projectileHitRadius", .45), Particle.FLAME, Particle.EXPLOSION,
                (target, impact) -> oldDetonate(cast, impact, impact, radius, ratio, limit),
                (impact, inside) -> oldDetonate(cast, impact, inside, radius, ratio, limit));
        cast.sound(cast.eye(), "entity.arrow.shoot", 1.15f, .90f);
    }

    private static void oldDetonate(SkillEffects.Cast cast, Vec display, Vec center, double radius, double ratio, int limit) {
        SkillVisuals.point(cast.instance(), display, Particle.EXPLOSION);
        SkillVisuals.ring(cast.instance(), display, radius, 18, Particle.FLAME);
        cast.targeting().radius(cast.instance(), center, radius, limit).forEach(target ->
                cast.hit(target, SkillDamage.Attack.RANGED, SkillDamage.Element.NONE, ratio));
        cast.sound(display, "entity.arrow.hit", .9f, .85f);
        cast.sound(display, "entity.generic.explode", .55f, 1.65f);
    }

    private static void oldInherited(SkillEffects.Cast cast, Vec point, double multiplier) {
        double radius = cast.positive("radius", 4.5);
        SkillVisuals.ring(cast.instance(), point, radius, 24, Particle.FLAME);
        cast.sound(point, "entity.generic.explode", .9f, 1f);
        cast.targeting().radius(cast.instance(), point, radius, cast.positiveInt("maxTargets", 6)).forEach(target ->
                cast.hit(target, SkillDamage.Attack.RANGED, SkillDamage.Element.NONE, cast.positive("damageRatio", 1.74) * multiplier));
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
        var source = new Player(connection, new GameProfile(UUID.randomUUID(), "BlastTester"));
        source.setRespawnPoint(origin);
        connection.setPlayer(source);
        return source;
    }

    private static BlastArrowProgram loadProgram() throws Exception {
        var guest = System.getProperty("astralrecord.blastArrowGuest");
        var source = guest == null ? ScriptBundle.readBundled().entries().stream()
                .filter(entry -> entry.id().equals(BlastArrowProgram.ID)).findFirst().orElseThrow().source()
                : Files.readString(Path.of(guest));
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("blast-arrow-fixture", List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, BlastArrowProgram.ID, digest, source)));
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
        try (var engine = Engine.create()) {
            return new AdventurerBlastArrowPilot(engine, limits, ignored -> {}).load(bundle);
        }
    }
}
