package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.combat.MobHitKnockback;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.feature.scripting.VortexEdgeProgram;
import dev.astralrecord.dev2.feature.scripting.SwordmasterVortexEdgePilot;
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

public class CompiledVortexEdgeParityTest {
    private static final String JSON = """
            {"version":1,"operation":"damageThenPullSurvivors",
             "parameters":{"radius":"radius","limit":"maxTargets","damage":"damageRatio","pull":"pullStrength","stop":"stopDistance"},
             "pull":{"cap":1.5,"convergence":0.5,"lift":0.08,"trailSpacing":0.3},
             "vortex":{"centerHeight":0.8,"arms":3,"intervals":12,"turns":1.5,"taper":0.85,"lift":0.45,"ringPoints":24},
             "sound":{"volume":1,"pitch":0.65}}
            """;

    @Test public void bindsMasterAndRetainsPullStrengthClamp() throws Exception {
        for (String bad : List.of(JSON.replace("damageThenPullSurvivors", "other"), JSON.replace("stopDistance", "other"),
                JSON.replace("\"cap\":1.5", "\"cap\":1.6"), JSON.replace("\"intervals\":12", "\"intervals\":0"), JSON + "{}"))
            assertThrows(IOException.class, () -> VortexEdgeProgram.parse(bad));
        var plan = VortexEdgeProgram.parse(JSON).resolve(JsonParser.parseString("""
                {"range":99,"radius":4.5,"damageRatio":0.2,"maxTargets":2,"pullStrength":9,"stopDistance":1.1}
                """).getAsJsonObject());
        assertEquals(new VortexEdgeProgram.Plan(4.5, 2, .2, 1.5, 1.1,
                new VortexEdgeProgram.Pull(1.5, .5, .08, .3), new VortexEdgeProgram.Vortex(.8, 3, 12, 1.5, .85, .45, 24),
                new VortexEdgeProgram.Sound(1f, .65f)), plan);
    }

    @Test(timeout = 30_000) public void realGuestKeepsImmediatePullResistanceAndCastingSettlement() throws Exception {
        var program = loadProgram();
        for (String scenario : List.of("normal", "resistant", "immune", "recent", "wall", "noDamage", "defeated", "empty", "inactive")) {
            var result = run(program, scenario);
            assertEquals(scenario, run(null, scenario), result);
            boolean inactive = scenario.equals("inactive");
            assertEquals(scenario, inactive ? SkillCasting.Result.FAILED : SkillCasting.Result.ACCEPTED, result.accepted());
            assertEquals(scenario, inactive ? 100d : 78d, result.energy(), .01);
            assertEquals(scenario, inactive ? 0 : 160, result.cooldown());
            assertEquals(Vec.ZERO, result.nearVelocity());
            assertFalse(result.delayed());
            if (!inactive) assertEquals(new Sound("minecraft:entity.player.attack.sweep", 1f, .65f), result.events().get(63));
            else assertTrue(result.events().isEmpty());
            switch (scenario) {
                case "normal" -> { assertEquals(-14, result.farVelocity().z(), .001); assertEquals(1.6, result.farVelocity().y(), .001); }
                case "resistant" -> { assertEquals(-7, result.farVelocity().z(), .001); assertEquals(.8, result.farVelocity().y(), .001); }
                case "recent" -> assertEquals(new Vec(4, 0, 0), result.farVelocity());
                default -> assertEquals(Vec.ZERO, result.farVelocity());
            }
            if (scenario.equals("immune")) assertTrue("shared resistance rejects motion but old pull trail still displays", result.events().size() > 64);
            if (scenario.equals("noDamage") || scenario.equals("empty") || scenario.equals("wall"))
                assertEquals(100f, result.farHealth(), .01);
            else if (scenario.equals("defeated")) assertEquals(0f, result.farHealth(), .01);
        }
    }

    private record Sound(String id, float volume, float pitch) {}
    private record Observation(SkillCasting.Result accepted, double energy, long cooldown, float farHealth,
                               float nearHealth, Vec farVelocity, Vec nearVelocity, List<Object> events, boolean delayed) {}

    private static Observation run(VortexEdgeProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new Pos(8.5, 64, 8.5);
        var farPos = origin.add(0, 0, 3);
        var nearPos = origin.add(.7, 0, 0);
        var packets = new ArrayList<Object>();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var source = player(origin, packets);
        var far = mob(source, farPos);
        var near = mob(source, nearPos);
        try {
            source.setInstance(world, origin).get(5, TimeUnit.SECONDS);
            far.setInstance(world, farPos).get(5, TimeUnit.SECONDS);
            near.setInstance(world, nearPos).get(5, TimeUnit.SECONDS);
            if (scenario.equals("wall")) {
                world.setBlock(8, 64, 10, Block.STONE);
                world.setBlock(8, 65, 10, Block.STONE);
            }
            if (scenario.equals("resistant") || scenario.equals("immune"))
                far.setTag(SkillEffects.TARGET_STATS, Map.of("KNOCKBACK_RESISTANCE", scenario.equals("immune") ? 100d : 50d));
            if (scenario.equals("recent")) assertTrue(MobHitKnockback.apply(world, far, new Vec(.2, 0, 0), 0));
            if (scenario.equals("defeated")) far.setHealth(10);
            var params = JsonParser.parseString("{\"damageRatio\":0.20}").getAsJsonObject();
            var resources = new SkillEffects.Resources() {
                @Override public Map<String, Double> targetStats(LivingEntity target) {
                    return scenario.equals("noDamage") ? Map.of("DAMAGE_REDUCTION_RATE", 100d)
                            : SkillEffects.Resources.super.targetStats(target);
                }
            };
            var stats = Map.of("ATTACK", 100d, "STRENGTH", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d, "MAX_ENERGY", 100d);
            var cast = new SkillEffects.Cast(source, world, origin.asVec(), origin.asVec().add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), params, stats, ignored -> {}, ignored -> {},
                    () -> !scenario.equals("inactive"), ignored -> Map.of(),
                    new SkillTargeting(victim -> !scenario.equals("empty") && (victim == far || victim == near)),
                    Set.of(), resources, 1, new MagicMigrationEffects(), "SWORD", () -> true);
            var casting = new SkillCasting();
            casting.tick(source, stats, null);
            var definition = new SkillDefinition(JsonParser.parseString("""
                    {"id":"swordmaster_vortex_edge","implementationId":"swordmaster_vortex_edge"}
                    """).getAsJsonObject());
            var resolved = new SkillDefinition.Resolved(params, Map.of(), Set.of(), 0, 160,
                    Map.of(SkillDefinition.Resource.ENERGY, 22d));
            packets.clear();
            var result = casting.start(source, definition, resolved, stats, () -> true,
                    () -> program == null ? legacy(cast) : CompiledVortexEdgeEffect.execute(cast, program), ignored -> {});
            var events = List.copyOf(packets);
            var farVelocity = far.getVelocity();
            var nearVelocity = near.getVelocity();
            packets.clear();
            world.scheduler().processTick();
            return new Observation(result, casting.vitals().energy(), casting.remaining(definition.cooldownId()),
                    far.currentHealth(), near.currentHealth(), farVelocity, nearVelocity, events, !packets.isEmpty());
        } finally {
            far.remove();
            near.remove();
            source.remove();
            manager.unregisterInstance(world);
        }
    }

    private static SkillEffects.Execution legacy(SkillEffects.Cast cast) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        double radius = cast.positive("radius", 5);
        double ratio = cast.positive("damageRatio", 3.2);
        double strength = Math.min(1.5, cast.positive("pullStrength", .85));
        double stop = cast.positive("stopDistance", 1.6);
        int maximum = cast.positiveInt("maxTargets", 6);
        Vec center = cast.feet().add(0, .8, 0);
        for (int arm = 0; arm < 3; arm++) {
            for (int point = 0; point <= 12; point++) {
                double progress = point / 12.0;
                double angle = arm * Math.PI * 2 / 3 + progress * Math.PI * 1.5;
                double sweepRadius = radius * (1 - progress * .85);
                SkillVisuals.point(cast.instance(), center.add(Math.cos(angle) * sweepRadius,
                        Math.sin(progress * Math.PI) * .45, Math.sin(angle) * sweepRadius), Particle.PORTAL);
            }
        }
        SkillVisuals.ring(cast.instance(), center, radius, 24, Particle.SWEEP_ATTACK);
        cast.sound(center, "entity.player.attack.sweep", 1, .65f);
        for (var target : cast.targeting().sphere(cast.instance(), center, radius, maximum)) {
            var hit = cast.strike(target, SkillDamage.Attack.MELEE, SkillDamage.Element.NONE, ratio);
            if (!hit.damaged() || hit.killed()) continue;
            Vec toward = center.sub(target.getPosition()).withY(0);
            double distance = toward.length();
            if (distance <= stop) continue;
            double speed = Math.min(strength, (distance - stop) * .5);
            SkillMovement.applyMobVelocity(cast, target, toward.mul(speed / distance).withY(.08));
            SkillVisuals.line(cast.instance(), target.getPosition().asVec().add(0, .8, 0), center, .3, Particle.PORTAL);
        }
        return SkillEffects.Execution.ACCEPTED;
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
        var source = new Player(connection, new GameProfile(UUID.randomUUID(), "VortexTester"));
        source.setRespawnPoint(origin);
        connection.setPlayer(source);
        return source;
    }

    private static VortexEdgeProgram loadProgram() throws Exception {
        var artifact = System.getProperty("astralrecord.vortexEdgeGuest");
        var base64 = System.getProperty("astralrecord.vortexEdgeGuestBase64");
        var source = artifact != null ? Files.readString(Path.of(artifact))
                : base64 != null ? new String(java.util.Base64.getDecoder().decode(base64), StandardCharsets.UTF_8)
                : "({id:'swordmaster_vortex_edge',compileVortexEdge(){return " + JSON + ";}})";
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("vortex-edge-fixture", List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, VortexEdgeProgram.ID, digest, source)));
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
        try (var engine = Engine.create()) {
            return new SwordmasterVortexEdgePilot(engine, limits, ignored -> {}).load(bundle);
        }
    }
}
