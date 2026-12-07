package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.feature.scripting.StarCleaveProgram;
import dev.astralrecord.dev2.feature.scripting.SwordmasterStarCleavePilot;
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

public class CompiledStarCleaveParityTest {
    private static final String JSON = """
            {"version":1,"operation":"firstCriticalAnchoredBurst",
             "strike":{"range":"range","angle":"angle","limit":"maxTargets","damage":"damageRatio"},
             "burst":{"radius":"burstRadius","damage":"burstRatio","trigger":"firstCriticalOnly","delay":1,
               "anchorHeight":0.8,"rayCount":8,"tipHeight":0.2,"raySpacing":0.5,"ringPoints":22},
             "sound":{"volume":1,"pitch":1.5}}
            """;

    @Test public void validatesSingleCriticalBurstAndUsesMasterValues() throws Exception {
        for (String invalid : List.of(JSON.replace("firstCriticalOnly", "everyCritical"),
                JSON.replace("\"delay\":1", "\"delay\":0"), JSON.replace("burstRatio", "other"), JSON + "{}")) {
            assertThrows(IOException.class, () -> StarCleaveProgram.parse(invalid));
        }
        var params = JsonParser.parseString("""
                {"range":4,"angle":65,"maxTargets":3,"damageRatio":0.2,"burstRadius":2.5,"burstRatio":0.15}
                """).getAsJsonObject();
        assertEquals(new StarCleaveProgram.Plan(4, 65, 3, .2, 2.5, .15,
                new StarCleaveProgram.Burst(1, .8, 8, .2, .5, 22), new StarCleaveProgram.Sound(1f, 1.5f)),
                StarCleaveProgram.parse(JSON).resolve(params));
    }

    @Test(timeout = 30_000) public void realGuestMaintainsOneDelayedBurstAtTheFirstCriticalSnapshot() throws Exception {
        var program = loadProgram();
        for (String scenario : List.of("bothCritical", "nonCritical", "moveFirst", "hiddenSide", "cancelled", "empty", "noDamage")) {
            var result = run(program, scenario);
            assertEquals(scenario, run(null, scenario), result);
            assertEquals(scenario, SkillCasting.Result.ACCEPTED, result.accepted());
            assertEquals(scenario, 76d, result.energy(), .01);
            assertEquals(scenario, 120, result.cooldown());
            var opening = result.frames().getFirst();
            assertFalse(opening.contains("side"));
            assertFalse(opening.contains(BURST));
            long burst = result.frames().stream().flatMap(List::stream).filter(BURST::equals).count();
            var contacts = result.frames().stream().flatMap(List::stream).filter(String.class::isInstance).toList();
            switch (scenario) {
                case "bothCritical" -> {
                    assertEquals(1, burst);
                    assertEquals(2, contacts.stream().filter("first"::equals).count());
                    assertEquals(2, contacts.stream().filter("second"::equals).count());
                    assertEquals(1, contacts.stream().filter("side"::equals).count());
                }
                case "moveFirst" -> {
                    assertEquals(1, burst);
                    assertEquals(1, contacts.stream().filter("first"::equals).count());
                    assertEquals(1, contacts.stream().filter("side"::equals).count());
                }
                case "hiddenSide" -> {
                    assertEquals(1, burst);
                    assertFalse(contacts.contains("side"));
                }
                case "cancelled", "nonCritical" -> {
                    assertEquals(0, burst);
                    assertEquals(List.of("first", "second"), contacts);
                }
                default -> {
                    assertEquals(0, burst);
                    assertTrue(contacts.isEmpty());
                }
            }
        }
    }

    private record Sound(String id, float volume, float pitch) {}
    private static final Sound BURST = new Sound("minecraft:block.amethyst_block.break", 1f, 1.5f);
    private record Observation(SkillCasting.Result accepted, double energy, long cooldown, List<Float> health,
                               List<List<Object>> frames) {}

    private static Observation run(StarCleaveProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new Pos(8.5, 64, 8.5);
        var firstPos = origin.add(0, 0, 2);
        var secondPos = origin.add(0, 0, 4);
        var sidePos = origin.add(2.6, 0, .8);
        var packets = new ArrayList<Object>();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var source = player(origin, packets);
        var first = mob(source, firstPos);
        var second = mob(source, secondPos);
        var side = mob(source, sidePos);
        var active = new AtomicBoolean(true);
        try {
            source.setInstance(world, origin).get(5, TimeUnit.SECONDS);
            first.setInstance(world, firstPos).get(5, TimeUnit.SECONDS);
            second.setInstance(world, secondPos).get(5, TimeUnit.SECONDS);
            side.setInstance(world, sidePos).get(5, TimeUnit.SECONDS);
            if (scenario.equals("hiddenSide")) {
                for (int z = 9; z <= 11; z++) {
                    world.setBlock(9, 64, z, Block.STONE);
                    world.setBlock(9, 65, z, Block.STONE);
                }
            }
            var params = JsonParser.parseString("{\"damageRatio\":0.2,\"burstRatio\":0.1}").getAsJsonObject();
            if (scenario.equals("empty")) params.addProperty("range", 1);
            var resources = new SkillEffects.Resources() {
                @Override public Map<String, Double> targetStats(LivingEntity target) {
                    return scenario.equals("noDamage") ? Map.of("DAMAGE_REDUCTION_RATE", 100d) : Map.of();
                }
                @Override public void hit(Player player, LivingEntity victim, float applied, double damage,
                                          boolean critical, boolean defeated) {
                    if (applied > 0) packets.add(victim == first ? "first" : victim == second ? "second" : "side");
                }
            };
            var stats = Map.of("ATTACK", 100d, "STRENGTH", 0d, "ACCURACY", 100d,
                    "CRITICAL_RATE", scenario.equals("nonCritical") ? 0d : 100d, "MAX_ENERGY", 100d);
            var cast = new SkillEffects.Cast(source, world, origin.asVec(), origin.asVec().add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), params, stats, ignored -> {}, ignored -> {}, active::get,
                    ignored -> Map.of(), new SkillTargeting(victim -> victim == first || victim == second || victim == side),
                    Set.of(), resources, 1, new MagicMigrationEffects(), "SWORD", () -> true);
            var casting = new SkillCasting();
            casting.tick(source, stats, null);
            var definition = new SkillDefinition(JsonParser.parseString("""
                    {"id":"swordmaster_star_cleave","implementationId":"swordmaster_star_cleave"}
                    """).getAsJsonObject());
            var resolved = new SkillDefinition.Resolved(params, Map.of(), Set.of(), 0, 120,
                    Map.of(SkillDefinition.Resource.ENERGY, 24d));
            packets.clear();
            var result = casting.start(source, definition, resolved, stats, active::get,
                    () -> program == null ? oldStarCleave(cast) : CompiledStarCleaveEffect.execute(cast, program,
                            (center, direction, radius, particle, rising) -> slash(cast, center, direction, radius, particle, rising)), ignored -> {});
            var frames = new ArrayList<List<Object>>();
            frames.add(List.copyOf(packets));
            packets.clear();
            if (scenario.equals("moveFirst")) first.teleport(origin.add(5, 0, 2)).get(5, TimeUnit.SECONDS);
            if (scenario.equals("cancelled")) active.set(false);
            for (int frame = 0; frame < 4; frame++) {
                world.scheduler().processTick();
                frames.add(List.copyOf(packets));
                packets.clear();
            }
            return new Observation(result, casting.vitals().energy(), casting.remaining(definition.cooldownId()),
                    List.of(first.currentHealth(), second.currentHealth(), side.currentHealth()), frames);
        } finally {
            first.remove();
            second.remove();
            side.remove();
            source.remove();
            manager.unregisterInstance(world);
        }
    }

    private static SkillEffects.Execution oldStarCleave(SkillEffects.Cast cast) {
        double range = cast.positive("range", 5);
        double angle = cast.positive("angle", 70);
        double ratio = cast.positive("damageRatio", 3.8);
        double burstRadius = cast.positive("burstRadius", 3);
        double burstRatio = cast.positive("burstRatio", 1.4);
        int maximum = cast.positiveInt("maxTargets", 5);
        slash(cast, cast.eye(), cast.forward(), range, Particle.CRIT, true);
        Vec center = null;
        for (var target : cast.targeting().cone(cast.instance(), cast.feet(), cast.eye(), cast.forward(), range, angle, maximum)) {
            Vec impact = target.getPosition().asVec().add(0, .8, 0);
            if (cast.strike(target, SkillDamage.Attack.MELEE, SkillDamage.Element.NONE, ratio).critical() && center == null) center = impact;
        }
        if (center != null) {
            Vec burstCenter = center;
            cast.later(1, () -> {
                for (int ray = 0; ray < 8; ray++) {
                    double arm = ray * Math.PI / 4;
                    Vec tip = burstCenter.add(burstRadius * Math.cos(arm), .2, burstRadius * Math.sin(arm));
                    SkillVisuals.line(cast.instance(), burstCenter, tip, .5, Particle.CRIT);
                }
                SkillVisuals.ring(cast.instance(), burstCenter, burstRadius, 22, Particle.CRIT);
                cast.sound(burstCenter, "block.amethyst_block.break", 1, 1.5f);
                cast.targeting().sphere(cast.instance(), burstCenter, burstRadius, maximum).forEach(target ->
                        cast.strike(target, SkillDamage.Attack.MELEE, SkillDamage.Element.NONE, burstRatio));
            });
        }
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
        var source = new Player(connection, new GameProfile(UUID.randomUUID(), "CleaveTester"));
        source.setRespawnPoint(origin);
        connection.setPlayer(source);
        return source;
    }

    private static StarCleaveProgram loadProgram() throws Exception {
        var artifact = System.getProperty("astralrecord.starCleaveGuest");
        var base64 = System.getProperty("astralrecord.starCleaveGuestBase64");
        var source = artifact != null ? Files.readString(Path.of(artifact))
                : base64 != null ? new String(java.util.Base64.getDecoder().decode(base64), StandardCharsets.UTF_8)
                : "({id:'swordmaster_star_cleave',compileStarCleave(){return " + JSON + ";}})";
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("star-cleave-fixture", List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, StarCleaveProgram.ID, digest, source)));
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
        try (var engine = Engine.create()) {
            return new SwordmasterStarCleavePilot(engine, limits, ignored -> {}).load(bundle);
        }
    }
}
