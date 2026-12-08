package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.scripting.MirageRetreatProgram;
import dev.astralrecord.dev2.feature.scripting.SwordmasterMirageRetreatPilot;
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

public class CompiledMirageRetreatParityTest {
    private static final String JSON = """
            {"version":1,"operation":"retreatThenAnchoredEcho",
             "parameters":{"movement":"range","radius":"radius","limit":"maxTargets","damage":"damageRatio",
               "count":"hitCount","interval":"intervalTicks"},
             "echo":{"height":0.8,"trailSpacing":0.35,"stepsPerTurn":3,"ringPoints":32},
             "sound":{"volume":0.45,"pitch":1.7}}
            """;

    @Test public void validatesRecipeAndResolvesMasterInsteadOfRepeatingItInGuest() throws Exception {
        for (String invalid : List.of(JSON.replace("retreatThenAnchoredEcho", "dash"),
                JSON.replace("\"stepsPerTurn\":3", "\"stepsPerTurn\":0"), JSON.replace("hitCount", "other"),
                JSON.replace("\"version\":1", "\"version\":1,\"version\":1"), JSON + "{}"))
            assertThrows(IOException.class, () -> MirageRetreatProgram.parse(invalid));
        var params = JsonParser.parseString("""
                {"range":3,"radius":2.5,"maxTargets":2,"damageRatio":0.2,"hitCount":4,"intervalTicks":6}
                """).getAsJsonObject();
        assertEquals(new MirageRetreatProgram.Plan(3, 2.5, 2, .2, 4, 6,
                new MirageRetreatProgram.Echo(.8, .35, 3, 32), new MirageRetreatProgram.Sound(.45f, 1.7f)),
                MirageRetreatProgram.parse(JSON).resolve(params));
    }

    @Test(timeout = 30_000) public void realGuestMaintainsMovementFailureAndStartAnchoredDelayedPulses() throws Exception {
        var program = loadProgram();
        for (String scenario : List.of("normal", "wall", "noFloor", "blocked", "cancelled")) {
            var actual = run(program, scenario);
            assertEquals(scenario, run(null, scenario), actual);
            var events = actual.frames().stream().flatMap(List::stream).toList();
            var openings = actual.frames().getFirst();
            if (List.of("wall", "noFloor", "blocked").contains(scenario)) {
                assertFalse(actual.accepted());
                assertTrue(events.isEmpty());
                assertEquals(100f, actual.health(), .001f);
                assertEquals(8.5, actual.position().z(), .001);
            } else {
                assertTrue(actual.accepted());
                assertEquals(4.5, actual.position().z(), .001);
                assertEquals(new Sound("minecraft:entity.enderman.teleport", .45f, 1.7f), openings.getLast());
                assertFalse("the opening frame only moves and shows the trail", openings.contains("contact"));
                var contactFrames = java.util.stream.IntStream.range(0, actual.frames().size()).boxed()
                        .filter(i -> actual.frames().get(i).contains("contact")).toList();
                if (scenario.equals("cancelled")) {
                    assertEquals(1, contactFrames.size());
                    assertEquals(90f, actual.health(), .01f);
                } else {
                    assertEquals(3, contactFrames.size());
                    assertEquals(4, contactFrames.get(1) - contactFrames.get(0));
                    assertEquals(4, contactFrames.get(2) - contactFrames.get(1));
                    assertEquals(70f, actual.health(), .01f);
                }
            }
        }
    }

    private record Sound(String id, float volume, float pitch) {}
    private record Observation(boolean accepted, Pos position, float health, List<List<Object>> frames) {}

    private static Observation run(MirageRetreatProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new Pos(8.5, 64, 8.5);
        var targetAt = origin.add(0, 0, 1.75);
        var packets = new ArrayList<Object>();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        if (!scenario.equals("noFloor"))
            for (int z = 3; z <= 10; z++) world.setBlock(8, 63, z, Block.STONE);
        if (scenario.equals("wall")) {
            world.setBlock(8, 64, 7, Block.STONE);
            world.setBlock(8, 65, 7, Block.STONE);
        }
        var source = player(origin, packets);
        var target = mob(source, targetAt);
        var active = new AtomicBoolean(true);
        try {
            source.setInstance(world, origin).get(5, TimeUnit.SECONDS);
            target.setInstance(world, targetAt).get(5, TimeUnit.SECONDS);
            if (scenario.equals("blocked")) source.setTag(SkillEffects.MOVEMENT_BLOCKED, true);
            var params = JsonParser.parseString("{\"damageRatio\":0.1}").getAsJsonObject();
            var resources = new SkillEffects.Resources() {
                @Override public void hit(Player player, LivingEntity victim, float applied, double damage,
                                          boolean critical, boolean defeated) {
                    if (applied > 0) packets.add("contact");
                }
            };
            var cast = new SkillEffects.Cast(source, world, origin.asVec(), origin.asVec().add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), params,
                    Map.of("ATTACK", 100d, "STRENGTH", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d),
                    ignored -> {}, ignored -> {}, active::get, ignored -> Map.of(),
                    new SkillTargeting(victim -> victim == target), Set.of(), resources,
                    1, new MagicMigrationEffects(), "SWORD", () -> true);
            packets.clear();
            var result = program == null ? oldMirageRetreat(cast) : CompiledMirageRetreatEffect.execute(cast, program,
                    (center, direction, radius, particle, rising) -> slash(cast, center, direction, radius, particle, rising));
            var position = source.getPosition();
            var frames = new ArrayList<List<Object>>();
            for (int frame = 0; frame < 13; frame++) {
                var recorded = List.copyOf(packets);
                frames.add(recorded);
                packets.clear();
                if (scenario.equals("cancelled") && recorded.contains("contact")) active.set(false);
                world.scheduler().processTick();
            }
            return new Observation(result.accepted(), position, target.currentHealth(), frames);
        } finally {
            target.remove();
            source.remove();
            manager.unregisterInstance(world);
        }
    }

    private static SkillEffects.Execution oldMirageRetreat(SkillEffects.Cast cast) {
        double range = cast.positive("range", 4);
        double radius = cast.positive("radius", 2.8);
        double ratio = cast.positive("damageRatio", 1.35);
        int maximum = cast.positiveInt("maxTargets", 5);
        int hits = cast.positiveInt("hitCount", 3);
        int interval = cast.positiveInt("intervalTicks", 4);
        Vec end = SkillMovement.backstep(cast, range);
        if (end == null) return SkillEffects.Execution.FAILED;
        Vec echo = cast.feet().add(0, .8, 0);
        SkillVisuals.line(cast.instance(), echo, end.add(0, .8, 0), .35, Particle.PORTAL);
        cast.sound(echo, "entity.enderman.teleport", .45f, 1.7f);
        cast.repeat(hits, interval, frame -> {
            slash(cast, echo, cast.forward().rotateAroundY(frame * Math.PI * 2 / 3), radius,
                    Particle.PORTAL, frame % 2 == 0);
            SkillVisuals.ring(cast.instance(), echo, radius, 32, Particle.SWEEP_ATTACK);
            cast.targeting().sphere(cast.instance(), echo, radius, maximum).forEach(target ->
                    cast.strike(target, SkillDamage.Attack.MELEE, SkillDamage.Element.NONE, ratio));
        });
        return SkillEffects.Execution.ACCEPTED;
    }

    private static void slash(SkillEffects.Cast cast, Vec center, Vec direction, double radius, Particle particle, boolean rising) {
        Vec flat = direction.withY(0);
        Vec forward = flat.lengthSquared() > 1e-8 ? flat.normalize() : new Vec(0, 0, 1);
        Vec right = new Vec(-forward.z(), 0, forward.x());
        for (int band = 0; band < 2; band++) {
            for (int sample = 0; sample <= 12; sample++) {
                double angle = Math.toRadians(-65 + sample * 130.0 / 12);
                Vec offset = forward.mul(Math.cos(angle) * radius).add(right.mul(Math.sin(angle) * radius));
                SkillVisuals.point(cast.instance(), center.add(offset)
                        .add(0, band * .14 + (rising ? Math.sin(angle) * 1.1 : 0), 0), particle);
            }
        }
        cast.sound(center, "entity.player.attack.sweep", .8f, rising ? 1.4f : .9f);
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
        var source = new Player(connection, new GameProfile(UUID.randomUUID(), "MirageTester"));
        source.setRespawnPoint(origin);
        connection.setPlayer(source);
        return source;
    }

    private static MirageRetreatProgram loadProgram() throws Exception {
        var artifact = System.getProperty("astralrecord.mirageRetreatGuest");
        var base64 = System.getProperty("astralrecord.mirageRetreatGuestBase64");
        var source = artifact != null ? Files.readString(Path.of(artifact))
                : base64 != null ? new String(java.util.Base64.getDecoder().decode(base64), StandardCharsets.UTF_8)
                : "({id:'swordmaster_mirage_retreat',compileMirageRetreat(){return " + JSON + ";}})";
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("mirage-retreat-fixture", List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, MirageRetreatProgram.ID, digest, source)));
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
        try (var engine = Engine.create()) {
            return new SwordmasterMirageRetreatPilot(engine, limits, ignored -> {}).load(bundle);
        }
    }
}
