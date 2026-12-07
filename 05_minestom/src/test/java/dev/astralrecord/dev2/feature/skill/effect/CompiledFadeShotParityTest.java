package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.scripting.FadeShotProgram;
import dev.astralrecord.dev2.feature.scripting.HunterFadeShotPilot;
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

public class CompiledFadeShotParityTest {
    private static final String JSON = """
            {"version":1,"operation":"fanThenBackstep",
             "parameters":{"range":{"key":"range","fallback":9},"speed":{"key":"projectileSpeed","fallback":1.8},
               "padding":{"key":"projectileHitRadius","fallback":0.3},"damage":{"key":"damageRatio","fallback":0.384},
               "spread":{"key":"spreadAngle","fallback":30},"pellets":{"key":"pelletCount","fallback":9},
               "backstep":{"key":"backstepVelocity","fallback":1.35}},
             "fan":{"maxSpread":60,"minPellets":3,"maxPellets":9},"trail":{"eyeOffset":1.47,"spacing":0.35},
             "sound":{"volume":1,"pitch":0.85}}
            """;

    @Test public void rejectsInvalidDeclarationsAndKeepsResolvedMasterPrecedence() throws Exception {
        for (String invalid : List.of(JSON.replace("fanThenBackstep", "anything"),
                JSON.replace("\"version\":1", "\"version\":1,\"version\":1"),
                JSON.replace("\"pelletCount\",\"fallback\":9", "\"pelletCount\",\"fallback\":8"),
                JSON.replace("projectileHitRadius", "other"),
                JSON.replace("\"spacing\":0.35", "\"spacing\":1e999"), JSON + "{}")) {
            assertThrows(IOException.class, () -> FadeShotProgram.parse(invalid));
        }
        var program = FadeShotProgram.parse(JSON);
        var values = program.resolve(JsonParser.parseString("""
                {"range":7,"projectileSpeed":2.25,"projectileHitRadius":"invalid","damageRatio":0.25,
                 "spreadAngle":100,"pelletCount":4,"backstepVelocity":1.75}
                """).getAsJsonObject());
        assertEquals(new FadeShotProgram.Values(7, 2.25, .3, .25, 60, 9, 1.75, 1.47, .35, 1f, .85f), values);
        for (int valid : List.of(3, 5, 7, 9)) {
            var p = new JsonObject();
            p.addProperty("pelletCount", valid);
            assertEquals(valid, program.resolve(p).pellets());
        }
    }

    @Test(timeout = 30_000) public void matchesDirectFanContactsBlockingRangeAndBackstep() throws Exception {
        var program = loadProgram();
        for (String scenario : List.of("nine", "three", "invalidCount", "wall", "range", "blocked", "cancelled")) {
            var observed = run(program, scenario);
            assertEquals(scenario, run(null, scenario), observed);
            int expectedHits = switch (scenario) {
                case "nine", "invalidCount", "blocked" -> 9;
                case "three" -> 3;
                default -> 0;
            };
            assertEquals(scenario, expectedHits, observed.frames().stream().flatMap(List::stream)
                    .filter("contact"::equals).count());
            assertEquals(scenario, 100f - 2f * expectedHits, observed.health(), .01f);
            if (scenario.equals("cancelled")) {
                assertTrue(observed.frames().stream().skip(1).flatMap(List::stream).noneMatch("contact"::equals));
            }
            var opening = observed.frames().getFirst();
            assertEquals(new Sound("minecraft:entity.arrow.shoot", 1f, .85f), opening.getLast());
            var clouds = opening.stream().filter(p -> p instanceof ParticlePacket packet
                    && packet.particle().equals(Particle.CLOUD)).count();
            if (scenario.equals("blocked")) {
                assertEquals(0, clouds);
                assertEquals(Vec.ZERO, observed.velocity());
            } else {
                assertTrue(clouds > 0);
                assertEquals(0, observed.velocity().y(), .0001);
                assertEquals(27, observed.velocity().length(), .0001);
                assertEquals(-27, observed.velocity().z(), .0001);
            }
        }
    }

    private record Observation(float health, Vec velocity, List<List<Object>> frames) {}
    private record Sound(String id, float volume, float pitch) {}

    private static Observation run(FadeShotProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new Pos(8.5, 64, 8.5);
        var targetPos = origin.add(0, 0, 3.5);
        var packets = new ArrayList<Object>();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var source = player(origin, packets);
        var spec = JsonParser.parseString("""
                {"id":"target","category":"BOSS","entityType":"ZOMBIE","name":"Target","level":1,
                 "baseStats":[{"status":"MAX_HEALTH","value":100}]}
                """).getAsJsonObject();
        var target = CombatMob.challenge(spec, 1, targetPos, p -> p == source,
                ignored -> CombatDefense.NONE, null, 1, 1, 0, 0);
        try {
            source.setInstance(world, origin).get(5, TimeUnit.SECONDS);
            target.setInstance(world, targetPos).get(5, TimeUnit.SECONDS);
            if (scenario.equals("wall")) world.setBlock(8, 65, 10, Block.STONE);
            if (scenario.equals("blocked")) source.setTag(SkillEffects.MOVEMENT_BLOCKED, true);
            var params = new JsonObject();
            params.addProperty("range", scenario.equals("range") ? 1 : 9);
            params.addProperty("spreadAngle", 1);
            params.addProperty("projectileSpeed", 1);
            params.addProperty("damageRatio", .02);
            if (scenario.equals("three")) params.addProperty("pelletCount", 3);
            if (scenario.equals("invalidCount")) params.addProperty("pelletCount", 4);
            var active = new AtomicBoolean(true);
            var resources = new SkillEffects.Resources() {
                @Override public void hit(Player player, LivingEntity victim, float applied, double damage,
                                          boolean critical, boolean defeated) {
                    assertSame(source, player);
                    assertSame(target, victim);
                    packets.add("contact");
                }
            };
            var cast = new SkillEffects.Cast(source, world, origin.asVec(), origin.asVec().add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), params,
                    Map.of("ATTACK", 100d, "DEXTERITY", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d),
                    ignored -> {}, ignored -> {}, active::get, ignored -> Map.of(), new SkillTargeting(victim -> victim == target),
                    Set.of(), resources, 1, new MagicMigrationEffects(), "BOW", () -> true);
            packets.clear();
            var result = program == null ? SkillEffects.Execution.of(fadeShot(cast))
                    : CompiledFadeShotEffect.execute(cast, program);
            assertTrue(result.accepted());
            var velocity = source.getVelocity();
            var frames = new ArrayList<List<Object>>();
            for (int frame = 0; frame < 14; frame++) {
                frames.add(List.copyOf(packets));
                packets.clear();
                if (frame == 1 && scenario.equals("cancelled")) active.set(false);
                world.scheduler().processTick();
            }
            return new Observation(target.currentHealth(), velocity, frames);
        } finally {
            target.remove();
            source.remove();
            manager.unregisterInstance(world);
        }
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
        var source = new Player(connection, new GameProfile(UUID.randomUUID(), "FadeTester"));
        source.setRespawnPoint(origin);
        connection.setPlayer(source);
        return source;
    }

    private static FadeShotProgram loadProgram() throws Exception {
        var guest = System.getProperty("astralrecord.fadeShotGuest");
        if (guest == null) return FadeShotProgram.parse(JSON);
        var source = Files.readString(Path.of(guest));
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("fade-shot-fixture", List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, FadeShotProgram.ID, digest, source)));
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
        try (var engine = Engine.create()) {
            return new HunterFadeShotPilot(engine, limits, ignored -> {}).load(bundle);
        }
    }
    private static boolean fadeShot(SkillEffects.Cast cast) {
        double range = cast.positive("range", 9);
        double ratio = cast.positive("damageRatio", 0.384);
        double spread = Math.min(60, cast.positive("spreadAngle", 30));
        double speed = cast.positive("projectileSpeed", 1.8);
        double padding = cast.positive("projectileHitRadius", 0.30);
        int configured = cast.positiveInt("pelletCount", 9);
        int pellets = configured >= 3 && configured <= 9 && (configured & 1) == 1 ? configured : 9;
        var shot = new SkillEffects.Projectile(range, speed, padding, Particle.CRIT, Particle.ENCHANTED_HIT);
        for (int index = 0; index < pellets; index++) {
            double angle = Math.toRadians(-spread / 2 + spread * index / (pellets - 1));
            Vec aim = cast.forward().mul(Math.cos(angle)).add(cast.right().mul(Math.sin(angle))).normalize();
            SkillEffects.projectile(cast, cast.eye(), aim, shot, 1,
                    (target, impact) -> cast.hit(target, SkillDamage.Attack.RANGED, SkillDamage.Element.NONE, ratio), null);
        }
        Vec step = SkillMovement.backstepVelocity(cast, cast.positive("backstepVelocity", 1.35));
        if (step != null) {
            Vec start = cast.eye().add(0, -1.47, 0);
            SkillVisuals.line(cast.instance(), start, start.add(step), 0.35, Particle.CLOUD);
        }
        cast.sound(cast.eye(), "entity.arrow.shoot", 1, 0.85f);
        return true;
    }

}
