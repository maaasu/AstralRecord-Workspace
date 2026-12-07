package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.scripting.FlameLotusProgram;
import dev.astralrecord.dev2.feature.scripting.SwordmasterFlameLotusPilot;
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

public class CompiledFlameLotusParityTest {
    private static final String JSON = """
            {"version":1,"operation":"anchoredBurningPulses",
             "pulse":{"radius":"radius","limit":"maxTargets","damage":"damageRatio","count":"hitCount","interval":"intervalTicks"},
             "condition":{"type":"BURNING","chance":"conditionChance","duration":"conditionTicks"},
             "rings":{"centerHeight":0.2,"openingPoints":40,"pulsePoints":28,"pulseHeight":0.3,"heightStep":0.25},
             "sound":{"volume":0.65,"basePitch":0.85,"pitchStep":0.2}}
            """;

    @Test public void validatesBurningPlanAndUsesResolvedMasterValues() throws Exception {
        for (String invalid : List.of(JSON.replace("BURNING", "FROZEN"), JSON.replace("hitCount", "arbitrary"),
                JSON.replace("\"pulsePoints\":28", "\"pulsePoints\":28.5"),
                JSON.replace("\"version\":1", "\"version\":1,\"version\":1"), JSON + "{}")) {
            assertThrows(IOException.class, () -> FlameLotusProgram.parse(invalid));
        }
        var program = FlameLotusProgram.parse(JSON);
        var plan = program.resolve(JsonParser.parseString("""
                {"radius":3.5,"maxTargets":3,"damageRatio":0.2,"hitCount":4,"intervalTicks":2,"conditionChance":75,"conditionTicks":40}
                """).getAsJsonObject());
        assertEquals(new FlameLotusProgram.Plan(3.5, 3, .2, 4, 2, 75, 40,
                new FlameLotusProgram.Rings(.2, 40, 28, .3, .25),
                new FlameLotusProgram.Sound(.65f, .85f, .2f)), plan);
    }

    @Test(timeout = 30_000) public void firstPulseIsImmediateAndLaterPulsesRemainAtTheOriginalPosition() throws Exception {
        var program = loadProgram();
        for (String scenario : List.of("normal", "moveCaster", "wall", "moveTarget", "stop", "noDamage")) {
            var observed = run(program, scenario);
            assertEquals(scenario, run(null, scenario), observed);
            var events = observed.frames().stream().flatMap(List::stream).toList();
            long expectedFirst = scenario.equals("wall") || scenario.equals("noDamage") ? 0 : scenario.equals("stop") ? 1 : 3;
            assertEquals(scenario, expectedFirst, events.stream().filter("first"::equals).count());
            assertEquals(scenario, scenario.equals("moveTarget") ? 2 : 0, events.stream().filter("second"::equals).count());
            assertEquals(scenario, expectedFirst > 0 && !scenario.equals("stop"), observed.firstBurning());
            assertEquals(scenario, scenario.equals("moveTarget"), observed.secondBurning());
            var soundTicks = java.util.stream.IntStream.range(0, observed.frames().size()).boxed()
                    .filter(i -> observed.frames().get(i).stream().anyMatch(Sound.class::isInstance)).toList();
            assertEquals(scenario, scenario.equals("stop") ? 1 : 3, soundTicks.size());
            assertEquals(0, soundTicks.getFirst().intValue());
            if (soundTicks.size() == 3) {
                assertEquals(6, soundTicks.getLast() - soundTicks.get(1));
                assertEquals(new Sound("minecraft:item.firecharge.use", .65f, .85f),
                        observed.frames().getFirst().stream().filter(Sound.class::isInstance).findFirst().orElseThrow());
            }
        }
    }

    private record Sound(String id, float volume, float pitch) {}
    private record Observation(float first, float second, boolean firstBurning, boolean secondBurning,
                               List<List<Object>> frames) {}

    private static Observation run(FlameLotusProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new Pos(8.5, 64, 8.5);
        var firstPos = origin.add(0, 0, 2.8);
        var secondPos = origin.add(0, 0, 6);
        var packets = new ArrayList<Object>();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var source = player(origin, packets);
        var first = mob(source, firstPos);
        var second = mob(source, secondPos);
        var active = new AtomicBoolean(true);
        try {
            source.setInstance(world, origin).get(5, TimeUnit.SECONDS);
            first.setInstance(world, firstPos).get(5, TimeUnit.SECONDS);
            second.setInstance(world, secondPos).get(5, TimeUnit.SECONDS);
            if (scenario.equals("wall")) {
                world.setBlock(8, 64, 10, Block.STONE);
                world.setBlock(8, 65, 10, Block.STONE);
            }
            var params = JsonParser.parseString("""
                    {"damageRatio":0.12,"conditionChance":100,"conditionTicks":14}
                    """).getAsJsonObject();
            var resources = new SkillEffects.Resources() {
                @Override public Map<String, Double> targetStats(LivingEntity target) {
                    return scenario.equals("noDamage") ? Map.of("DAMAGE_REDUCTION_RATE", 100d) : Map.of();
                }
                @Override public void hit(Player player, LivingEntity target, float amount, double damage,
                                          boolean critical, boolean defeated) {
                    if (amount > 0) packets.add(target == first ? "first" : "second");
                }
                @Override public void conditionApplied(Player player, LivingEntity target, SkillConditions.Type type) {
                    assertEquals(SkillConditions.Type.BURNING, type);
                    packets.add(type);
                }
            };
            var cast = new SkillEffects.Cast(source, world, origin.asVec(), origin.asVec().add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), params,
                    Map.of("ATTACK", 100d, "STRENGTH", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d),
                    ignored -> {}, ignored -> {}, active::get, ignored -> Map.of(),
                    new SkillTargeting(victim -> victim == first || victim == second), Set.of(), resources,
                    1, new MagicMigrationEffects(), "SWORD", () -> true);
            packets.clear();
            var result = program == null ? oldFlameLotus(cast) : CompiledFlameLotusEffect.execute(cast, program);
            assertTrue(result.accepted());
            var frames = new ArrayList<List<Object>>();
            for (int frame = 0; frame < 15; frame++) {
                frames.add(List.copyOf(packets));
                packets.clear();
                if (frame == 0 && scenario.equals("stop")) active.set(false);
                if (frame == 2 && scenario.equals("moveCaster"))
                    source.teleport(origin.add(6, 0, 0)).get(5, TimeUnit.SECONDS);
                if (frame == 2 && scenario.equals("moveTarget"))
                    second.teleport(origin.add(1, 0, 2)).get(5, TimeUnit.SECONDS);
                world.scheduler().processTick();
            }
            return new Observation(first.currentHealth(), second.currentHealth(),
                    SkillConditions.has(first, SkillConditions.Type.BURNING),
                    SkillConditions.has(second, SkillConditions.Type.BURNING), frames);
        } finally {
            first.remove();
            second.remove();
            source.remove();
            manager.unregisterInstance(world);
        }
    }

    private static SkillEffects.Execution oldFlameLotus(SkillEffects.Cast cast) {
        var center = cast.feet().add(0, .2, 0);
        double radius = cast.positive("radius", 4);
        SkillVisuals.ring(cast.instance(), center, radius, 40, Particle.FLAME);
        int count = cast.positiveInt("hitCount", 3);
        int spacing = cast.positiveInt("intervalTicks", 6);
        for (int frame = 0; frame < count; frame++) {
            int pulse = frame;
            cast.later(frame * spacing, () -> {
                SkillVisuals.ring(cast.instance(), center.add(0, .3 + pulse * .25, 0), radius, 28, Particle.FLAME);
                cast.sound(center, "item.firecharge.use", .65f, .85f + pulse * .2f);
                for (var target : cast.targeting().sphere(cast.instance(), center, radius, cast.positiveInt("maxTargets", 6))) {
                    var hit = cast.strike(target, SkillDamage.Attack.MELEE, SkillDamage.Element.FIRE, cast.positive("damageRatio", 1.6));
                    if (hit.damaged()) cast.condition(target, SkillConditions.Type.BURNING, cast.positive("conditionChance", 50),
                            cast.positiveInt("conditionTicks", 80), 1, SkillDamage.Attack.MELEE);
                }
            });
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
        var source = new Player(connection, new GameProfile(UUID.randomUUID(), "LotusTester"));
        source.setRespawnPoint(origin);
        connection.setPlayer(source);
        return source;
    }

    private static FlameLotusProgram loadProgram() throws Exception {
        var guest = System.getProperty("astralrecord.flameLotusGuest");
        if (guest == null) return FlameLotusProgram.parse(JSON);
        var source = Files.readString(Path.of(guest));
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("flame-lotus-fixture", List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, FlameLotusProgram.ID, digest, source)));
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
        try (var engine = Engine.create()) {
            return new SwordmasterFlameLotusPilot(engine, limits, ignored -> {}).load(bundle);
        }
    }
}
