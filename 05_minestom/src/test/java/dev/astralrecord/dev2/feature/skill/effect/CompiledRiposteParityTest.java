package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.scripting.RiposteProgram;
import dev.astralrecord.dev2.feature.scripting.RipostePilot;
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

public class CompiledRiposteParityTest {
    private static final String NORMAL = """
            {"version":1,"operation":"spendRiposteThenCone",
             "strike":{"range":"range","angle":"angle","limit":"maxTargets","damage":"damageRatio","multiplier":"riposteMultiplier"},
             "cooldown":{"policy":"none"},"finish":{"radius":0.8,"points":16},
             "sound":{"volume":0.8,"empoweredPitch":1.6,"normalPitch":1.1}}
            """;
    private static final String REVENGE = NORMAL.replace("{\"policy\":\"none\"}",
            "{\"policy\":\"onEmpoweredDamage\",\"first\":\"swordmaster_gale_reaper\",\"second\":\"swordmaster_crimson_drive\"}");

    @Test public void distinctDeclarationsShareMasterResolutionWithoutAllowingUnrelatedCooldownResets() throws Exception {
        assertThrows(IOException.class, () -> RiposteProgram.parse(RiposteProgram.NORMAL_ID, REVENGE));
        assertThrows(IOException.class, () -> RiposteProgram.parse(RiposteProgram.REVENGE_ID, NORMAL));
        assertThrows(IOException.class, () -> RiposteProgram.parse(RiposteProgram.REVENGE_ID,
                REVENGE.replace("swordmaster_gale_reaper", "other_skill")));
        var normal = RiposteProgram.parse(RiposteProgram.NORMAL_ID, NORMAL);
        var revenge = RiposteProgram.parse(RiposteProgram.REVENGE_ID, REVENGE);
        var params = JsonParser.parseString("""
                {"range":6,"angle":90,"maxTargets":3,"damageRatio":0.2,"riposteMultiplier":2.5}
                """).getAsJsonObject();
        var expected = new RiposteProgram.Plan(6, 90, 3, .2, 2.5, new RiposteProgram.Finish(.8, 16),
                new RiposteProgram.Sound(.8f, 1.6f, 1.1f), null);
        assertEquals(expected, normal.resolve(params));
        assertEquals(2.5, revenge.resolve(params).multiplier(), .001);
        assertEquals(new RiposteProgram.CooldownReset("swordmaster_gale_reaper", "swordmaster_crimson_drive"),
                revenge.resolve(params).reset());
        assertEquals(5.5, normal.resolve(new JsonObject()).range(), .001);
        assertEquals(4.5, revenge.resolve(new JsonObject()).range(), .001);
    }

    @Test(timeout = 30_000) public void sharedReserveIsConsumedBeforeTheStrikeAndResetOnlyFollowsEmpoweredDamage() throws Exception {
        for (boolean revenge : List.of(false, true)) {
            var program = loadProgram(revenge);
            for (String scenario : List.of("normal", "empowered", "miss", "blocked", "noDamage", "alreadyInactive")) {
                var result = run(program, revenge, scenario);
                assertEquals(scenario, run(null, revenge, scenario), result);
                boolean normal = scenario.equals("normal");
                boolean inactive = scenario.equals("alreadyInactive");
                assertEquals(scenario, inactive ? 2 : normal ? 0 : 1, result.remaining());
                assertEquals(scenario, !inactive, result.accepted());
                assertEquals(scenario, normal ? 80f : scenario.equals("empowered") ? 60f : 100f, result.health(), .01f);
                assertEquals(scenario, revenge && scenario.equals("empowered")
                        ? List.of("swordmaster_gale_reaper", "swordmaster_crimson_drive") : List.of(), result.resets());
                assertFalse("both attacks are immediate", result.delayed());
                if (!inactive) {
                    assertEquals(new Sound("minecraft:entity.player.attack.sweep", .8f, normal ? 1.1f : 1.6f),
                            result.events().get(25));
                } else assertTrue(result.events().isEmpty());
            }
        }
    }

    private record Observation(boolean accepted, float health, int remaining, List<String> resets, List<Object> events,
                               boolean delayed) {}
    private record Sound(String id, float volume, float pitch) {}

    private static Observation run(RiposteProgram program, boolean revenge, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new Pos(8.5, 64, 8.5);
        var targetPos = origin.add(0, 0, scenario.equals("miss") ? 6 : 3.5);
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var packets = new ArrayList<Object>();
        var source = player(origin, packets);
        var target = mob(source, targetPos);
        var charges = new AtomicInteger(scenario.equals("normal") ? 0 : 2);
        var resets = new ArrayList<String>();
        java.util.function.BooleanSupplier take = () -> charges.getAndUpdate(n -> Math.max(0, n - 1)) > 0;
        try {
            source.setInstance(world, origin).get(5, TimeUnit.SECONDS);
            target.setInstance(world, targetPos).get(5, TimeUnit.SECONDS);
            if (scenario.equals("blocked")) {
                world.setBlock(8, 64, 10, Block.STONE);
                world.setBlock(8, 65, 10, Block.STONE);
            }
            var params = JsonParser.parseString("""
                    {"range":5,"damageRatio":0.2,"riposteMultiplier":2}
                    """).getAsJsonObject();
            var resources = new SkillEffects.Resources() {
                @Override public Map<String, Double> targetStats(LivingEntity victim) {
                    return scenario.equals("noDamage") ? Map.of("DAMAGE_REDUCTION_RATE", 100d) : Map.of();
                }
                @Override public void clearCooldown(Player player, String skillId) { resets.add(skillId); }
                @Override public void hit(Player player, LivingEntity victim, float amount, double damage,
                                          boolean critical, boolean defeated) {
                    if (amount > 0) assertEquals("the reserve was consumed before first damage", scenario.equals("normal") ? 0 : 1, charges.get());
                }
            };
            var cast = new SkillEffects.Cast(source, world, origin.asVec(), origin.asVec().add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), params,
                    Map.of("ATTACK", 100d, "STRENGTH", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d),
                    ignored -> {}, ignored -> {}, () -> !scenario.equals("alreadyInactive"), ignored -> Map.of(),
                    new SkillTargeting(victim -> victim == target), Set.of(), resources, 1, new MagicMigrationEffects(),
                    "SWORD", () -> true);
            packets.clear();
            var result = program == null ? oldRiposte(cast, revenge, take)
                    : CompiledRiposteEffect.execute(cast, program, take, (range, kind, rising) -> slash(cast, range, kind, rising));
            var immediate = List.copyOf(packets);
            packets.clear();
            world.scheduler().processTick();
            return new Observation(result.accepted(), target.currentHealth(), charges.get(), List.copyOf(resets),
                    immediate, !packets.isEmpty());
        } finally {
            target.remove();
            source.remove();
            manager.unregisterInstance(world);
        }
    }

    private static SkillEffects.Execution oldRiposte(SkillEffects.Cast cast, boolean revenge,
                                                      java.util.function.BooleanSupplier take) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        boolean empowered = take.getAsBoolean();
        double range = cast.positive("range", revenge ? 4.5 : 5.5);
        slash(cast, range, empowered ? Particle.END_ROD : Particle.SWEEP_ATTACK, empowered);
        cast.sound(cast.eye(), "entity.player.attack.sweep", .8f, empowered ? 1.6f : 1.1f);
        double ratio = cast.positive("damageRatio", revenge ? 2.8 : 4)
                * (empowered ? cast.positive("riposteMultiplier", revenge ? 1.5 : 2) : 1);
        boolean landed = false;
        for (var target : cast.targeting().cone(cast.instance(), cast.feet(), cast.eye(), cast.forward(), range,
                cast.positive("angle", revenge ? 65 : 80), cast.positiveInt("maxTargets", revenge ? 5 : 6))) {
            if (cast.hit(target, SkillDamage.Attack.MELEE, SkillDamage.Element.NONE, ratio) && empowered) {
                landed = true;
                SkillVisuals.ring(cast.instance(), SkillTargeting.center(target), .8, 16, Particle.END_ROD);
            }
        }
        if (revenge && landed) {
            cast.clearCooldown("swordmaster_gale_reaper");
            cast.clearCooldown("swordmaster_crimson_drive");
        }
        return SkillEffects.Execution.ACCEPTED;
    }

    private static void slash(SkillEffects.Cast cast, double radius, Particle particle, boolean rising) {
        Vec horizontal = cast.forward().withY(0);
        horizontal = horizontal.lengthSquared() < 1.0e-8 ? new Vec(0, 0, 1) : horizontal.normalize();
        for (int i = 0; i <= 24; i++) {
            double step = i / 24d;
            Vec arm = horizontal.rotateAroundY(Math.toRadians(-45 + 90 * step)).mul(radius);
            double y = (step - 0.5) * (rising ? .9 : -.9);
            SkillVisuals.point(cast.instance(), cast.eye().add(arm).add(0, y, 0), particle);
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
        var source = new Player(connection, new GameProfile(UUID.randomUUID(), "RiposteTester"));
        source.setRespawnPoint(origin);
        connection.setPlayer(source);
        return source;
    }

    private static RiposteProgram loadProgram(boolean revenge) throws Exception {
        var key = revenge ? RipostePilot.REVENGE_KEY : RipostePilot.NORMAL_KEY;
        var guest = System.getProperty(revenge ? "astralrecord.revengeAccelGuest" : "astralrecord.riposteGuest");
        if (guest == null) return RiposteProgram.parse(key.id(), revenge ? REVENGE : NORMAL);
        var source = Files.readString(Path.of(guest));
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("riposte-fixture", List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, key.id(), digest, source)));
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
        try (var engine = Engine.create()) {
            return new RipostePilot(key, engine, limits, ignored -> {}).load(bundle);
        }
    }
}
