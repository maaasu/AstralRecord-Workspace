package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.OverdriveProgram;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.scripting.SwordmasterOverdrivePilot;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import org.graalvm.polyglot.Engine;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.particle.Particle;
import org.junit.Test;

import static org.junit.Assert.*;

public final class CompiledOverdriveParityTest {
    private static final String JSON = """
            {"version":1,"operation":"selfFinalDamageBuffWithFollowingCues","buff":{"duration":"durationTicks","outgoing":"outgoingMultiplier","incoming":"incomingMultiplier"},"interval":10,"ring":{"height":0.35,"radius":0.75,"points":24},"slash":{"height":0.5,"radius":1,"sweep":90,"rise":0.9,"segments":24,"quarterTurns":1},"sound":{"height":0.7,"volume":0.6,"pitch":1.3}}
            """;
    private static final Pos AT = new Pos(8.5, 64, 8.5);
    private static final Map<String, Double> BASE = Map.of(
            "FINAL_DAMAGE_MULTIPLIER", 1d, "INCOMING_DAMAGE_MULTIPLIER", 1d, "ATTACK", 10d);

    @Test public void resolvesExistingMasterWithoutDuplicatingItsValuesInTypeScript() throws Exception {
        var program = OverdriveProgram.parse(JSON);
        var invalidParams = JsonParser.parseString("""
            {"durationTicks":2.5,"outgoingMultiplier":0,"incomingMultiplier":"1.9"}
            """).getAsJsonObject();
        var fallback = program.resolve(invalidParams);
        assertEquals(80, fallback.duration());
        assertEquals(1.2, fallback.outgoingMultiplier(), 0);
        assertEquals(1.15, fallback.incomingMultiplier(), 0);
        var resolved = program.resolve(JsonParser.parseString("""
            {"durationTicks":26,"outgoingMultiplier":1.35,"incomingMultiplier":1.3,"maxTargets":1000}
            """).getAsJsonObject());
        assertEquals(26, resolved.duration());
        assertEquals(1.35, resolved.outgoingMultiplier(), 0);
        assertEquals(1.3, resolved.incomingMultiplier(), 0);
        for (var invalid : List.of(JSON + "{}", JSON.replace("\"version\":1", "\"version\":1,\"version\":1"),
                JSON.replace("\"interval\":10", "\"interval\":0"),
                JSON.replace("\"durationTicks\"", "\"other\""),
                JSON.replace("\"quarterTurns\":1", "\"quarterTurns\":1.5"),
                JSON.replace("\"points\":24", "\"points\":200"))) {
            assertThrows(IOException.class, () -> OverdriveProgram.parse(invalid));
        }
    }

    @Test(timeout=30_000) public void comparesBuffLifecycleMovementRotationsAndCancellation() throws Exception {
        var program = bundledProgram();
        for (var scenario : List.of("normal", "resolved", "move", "stop", "resume", "purge", "unheld", "cancelled", "oneTick")) {
            var actual = run(program, scenario);
            assertEquals(scenario, run(null, scenario), actual);
            boolean cancelled = scenario.equals("cancelled");
            assertEquals(scenario, !cancelled, actual.accepted());
            assertEquals(scenario, cancelled ? 0 : 1, actual.frames().stream().flatMap(List::stream).filter(Sound.class::isInstance).count());
            long expected = switch (scenario) {
                case "normal", "unheld" -> 8;
                case "resolved", "move", "purge" -> 3;
                case "resume" -> 2;
                case "stop", "oneTick" -> 1;
                default -> 0;
            };
            assertEquals(scenario, expected, actual.frames().stream().filter(frame -> frame.stream().anyMatch(ParticlePacket.class::isInstance)).count());
            assertEquals(scenario, expected * 49,
                    actual.frames().stream().flatMap(List::stream).filter(ParticlePacket.class::isInstance).count());
            int ends = switch (scenario) {
                case "normal", "unheld" -> 80;
                case "resolved", "move", "stop", "resume" -> 26;
                case "purge" -> 1;
                case "oneTick" -> 1;
                default -> 0;
            };
            for (int i = 0; i < actual.buff().size(); i++) {
                var check = actual.buff().get(i);
                assertEquals(scenario + " tick " + i, i < ends, check.active());
                assertEquals(scenario, i < ends ? scenario.equals("resolved") ? 1.35 : 1.2 : 1d, check.outgoing(), 1e-9);
                assertEquals(scenario, i < ends ? scenario.equals("resolved") ? 1.3 : 1.15 : 1d, check.incoming(), 1e-9);
            }
        }
    }

    private record Sound(String key, float volume, float pitch) {}
    private record Buff(boolean active, double outgoing, double incoming) {}
    private record Observation(boolean accepted, List<Buff> buff, List<List<Object>> frames) {}

    private static Observation run(OverdriveProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var packets = new ArrayList<Object>();
        var clock = new AtomicLong();
        var player = player(clock, packets);
        player.setInstance(world, AT).get(5, TimeUnit.SECONDS);
        player.setHealth(20);
        var active = new AtomicBoolean(!scenario.equals("cancelled"));
        var params = new JsonObject();
        if (!Set.of("normal", "unheld", "cancelled").contains(scenario))
            params.addProperty("durationTicks", scenario.equals("oneTick") ? 1 : 26);
        if (scenario.equals("resolved")) {
            params.addProperty("outgoingMultiplier", 1.35);
            params.addProperty("incomingMultiplier", 1.3);
        }
        var resources = new SkillEffects.Resources() {
            @Override public void hit(Player source, LivingEntity target, float amount, double damage,
                                      boolean critical, boolean defeated) { fail("自己強化に直接の命中はありません"); }
        };
        try {
            var cast = new SkillEffects.Cast(player, world, AT.asVec(), AT.asVec().add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), params, BASE, ignored -> {}, ignored -> {},
                    active::get, ignored -> Map.of(), new SkillTargeting(target -> {
                        fail("自己強化に対象検索はありません");
                        return false;
                    }), Set.of(), resources, 1, new MagicMigrationEffects(), "SWORD", () -> !scenario.equals("unheld"));
            packets.clear();
            var result = program == null ? oldOverdrive(cast) : CompiledOverdriveEffect.execute(cast, program);
            assertEquals(0, result.cooldownOverrideTicks());
            assertEquals(0, SkillBuffs.clearNegative(player));
            var frames = new ArrayList<List<Object>>();
            var buffs = new ArrayList<Buff>();
            for (int tick = 0; tick < 83; tick++) {
                if (tick == 1 && scenario.equals("purge")) assertTrue(SkillBuffs.remove(player, OverdriveProgram.ID));
                if (tick == 2 && scenario.equals("move")) player.refreshPosition(AT.add(1.5, 0, 1).withView(90, 0));
                if (tick == 4 && Set.of("stop", "resume").contains(scenario)) active.set(false);
                if (tick == 15 && scenario.equals("resume")) active.set(true);
                var stats = SkillBuffs.values(player, BASE);
                assertEquals(scenario, 10, stats.get("ATTACK"), 0);
                buffs.add(new Buff(SkillBuffs.has(player, OverdriveProgram.ID),
                        stats.get("FINAL_DAMAGE_MULTIPLIER"), stats.get("INCOMING_DAMAGE_MULTIPLIER")));
                frames.add(List.copyOf(packets));
                packets.clear();
                clock.incrementAndGet();
                world.scheduler().processTick();
                player.scheduler().processTick();
            }
            return new Observation(result.accepted(), buffs, frames);
        } finally {
            SkillBuffs.clear(player);
            player.remove();
            manager.unregisterInstance(world);
        }
    }

    /** 旧経路の削除後にも残る比較専用オラクル。 */
    private static SkillEffects.Execution oldOverdrive(SkillEffects.Cast cast) {
        int duration = cast.positiveInt("durationTicks", 80);
        boolean applied = cast.buff(cast.player(), "swordmaster_overdrive", duration, List.of(
                new SkillBuffs.Modifier("FINAL_DAMAGE_MULTIPLIER", SkillBuffs.Operation.FINAL_SCALAR,
                        cast.positive("outgoingMultiplier", 1.2) - 1),
                new SkillBuffs.Modifier("INCOMING_DAMAGE_MULTIPLIER", SkillBuffs.Operation.FINAL_SCALAR,
                        cast.positive("incomingMultiplier", 1.15) - 1)), false);
        if (!applied) return SkillEffects.Execution.FAILED;
        cast.sound(cast.feet().add(0, .7, 0), "entity.blaze.shoot", .6f, 1.3f);
        for (int offset = 0; offset < duration; offset += 10) {
            int frame = offset / 10;
            cast.later(offset, () -> {
                Vec point = cast.player().getPosition().asVec().add(0, .35, 0);
                SkillVisuals.ring(cast.instance(), point, .75, 24, Particle.FLAME);
                var center = point.add(0, .5, 0);
                Vec horizontal = cast.forward().rotateAroundY(frame * Math.PI / 2).withY(0);
                horizontal = horizontal.lengthSquared() < 1.0e-8 ? new Vec(0, 0, 1) : horizontal.normalize();
                for (int i = 0; i <= 24; i++) {
                    double step = i / 24d;
                    Vec arm = horizontal.rotateAroundY(Math.toRadians(-45 + 90 * step)).mul(1);
                    SkillVisuals.point(cast.instance(), center.add(arm).add(0, (step - .5) * .9, 0), Particle.END_ROD);
                }
            });
        }
        return SkillEffects.Execution.ACCEPTED;
    }

    private static Player player(AtomicLong clock, List<Object> packets) {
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
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), "OverdriveTester")) {
            @Override public long getAliveTicks() { return clock.get(); }
        };
        player.setRespawnPoint(AT);
        connection.setPlayer(player);
        return player;
    }
    private static OverdriveProgram bundledProgram() throws Exception {
        var path = "/dev/astralrecord/dev2/feature/scripting/seed/bundles/"
                + "1bda93083acdd91557d3b6b12ea322ccd1bbcd3801511562022b144d3b15d1f3.js";
        try (var stream = java.util.Objects.requireNonNull(CompiledOverdriveParityTest.class.getResourceAsStream(path));
             var engine = Engine.create()) {
            byte[] bytes = stream.readAllBytes();
            var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            var entry = new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, OverdriveProgram.ID, digest,
                    new String(bytes, StandardCharsets.UTF_8));
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            return new SwordmasterOverdrivePilot(engine, limits, ignored -> {})
                    .load(new ScriptBundle("overdrive-parity", List.of(entry)));
        }
    }

}
