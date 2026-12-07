package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.scripting.FrostBloomProgram;
import dev.astralrecord.dev2.feature.scripting.SwordmasterFrostBloomPilot;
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

public class CompiledFrostBloomParityTest {
    private static final String JSON = """
            {"version":1,"operation":"instantFrostAndShockBurst",
             "strike":{"radius":"radius","limit":"maxTargets","damage":"damageRatio","bonus":"shockBonusRatio"},
             "condition":{"apply":"CHILLED","trigger":"SHOCKED","chance":"conditionChance","duration":"conditionTicks"},
             "bloom":{"height":0.6,"points":36,"volume":0.9,"pitch":0.7},
             "bonus":{"radius":0.8,"points":16}}
            """;

    @Test public void validatesRecipeAndUsesResolvedMasterValues() throws Exception {
        for (String invalid : List.of(JSON.replace("CHILLED", "FROZEN"), JSON.replace("SHOCKED", "BURNING"),
                JSON.replace("\"points\":36", "\"points\":36.2"),
                JSON.replace("\"version\":1", "\"version\":1,\"version\":1"), JSON + "{}")) {
            assertThrows(IOException.class, () -> FrostBloomProgram.parse(invalid));
        }
        var program = FrostBloomProgram.parse(JSON);
        var plan = program.resolve(JsonParser.parseString("""
                {"radius":3.5,"maxTargets":3,"damageRatio":0.2,"shockBonusRatio":0.1,"conditionChance":75,"conditionTicks":40}
                """).getAsJsonObject());
        assertEquals(new FrostBloomProgram.Plan(3.5, 3, .2, .1, 75, 40, new FrostBloomProgram.Bloom(.6, 36, .9f, .7f),
                new FrostBloomProgram.Bonus(.8, 16)), plan);
    }

    @Test(timeout = 30_000) public void onlyActualImmediateHitsChillAndTriggerTheShockFollowup() throws Exception {
        var program = loadProgram();
        for (String scenario : List.of("plain", "shocked", "resistsChill", "noDamage", "wall", "radius", "cap", "cancelled")) {
            var result = run(program, scenario);
            assertEquals(scenario, run(null, scenario), result);
            long hits = result.events().stream().filter("strike"::equals).count();
            boolean blocked = List.of("noDamage", "wall", "radius", "cancelled").contains(scenario);
            boolean shockedHit = List.of("shocked", "resistsChill").contains(scenario);
            assertEquals(scenario, blocked ? 0 : shockedHit ? 2 : 1, hits);
            assertEquals(scenario, !blocked && !scenario.equals("resistsChill"), result.chilled());
            assertFalse("CHILLED is not FROZEN", result.frozen());
            assertEquals(100f, result.secondHealth(), .01f);
            if (blocked) assertEquals(100f, result.health(), .01f);
            else assertTrue(result.health() < 100f);
            assertFalse("all effects are immediate", result.laterEvents());
            if (!scenario.equals("cancelled")) {
                assertEquals(new Sound("minecraft:block.glass.break", .9f, .7f), result.events().get(36));
                assertEquals(shockedHit ? 16 : 0, result.events().stream().filter(e -> e instanceof ParticlePacket part
                        && part.particle().equals(Particle.ELECTRIC_SPARK)).count());
            }
        }
    }

    private record Sound(String id, float volume, float pitch) {}
    private record Observation(float health, float secondHealth, boolean chilled, boolean frozen,
                               List<Object> events, boolean laterEvents) {}

    private static Observation run(FrostBloomProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new Pos(8.5, 64, 8.5);
        var firstPos = origin.add(0, 0, 3);
        var secondPos = origin.add(0, 0, scenario.equals("cap") ? 4 : 6);
        var packets = new ArrayList<Object>();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var source = player(origin, packets);
        var first = mob(source, firstPos);
        var second = mob(source, secondPos);
        var stats = Map.of("ATTACK", 100d, "STRENGTH", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d);
        var active = new AtomicBoolean(!scenario.equals("cancelled"));
        try {
            source.setInstance(world, origin).get(5, TimeUnit.SECONDS);
            first.setInstance(world, firstPos).get(5, TimeUnit.SECONDS);
            second.setInstance(world, secondPos).get(5, TimeUnit.SECONDS);
            if (scenario.equals("wall")) {
                world.setBlock(8, 64, 10, Block.STONE);
                world.setBlock(8, 65, 10, Block.STONE);
            }
            if (List.of("shocked", "noDamage", "resistsChill").contains(scenario)) {
                assertTrue(SkillConditions.apply(source, first, SkillConditions.Type.SHOCKED, 100, 100, 1,
                        SkillDamage.Attack.MELEE, stats, Map.of(), active::get, (target, damage, total) -> {}));
            }
            var params = JsonParser.parseString("""
                    {"damageRatio":0.2,"shockBonusRatio":0.1,"conditionTicks":12}
                    """).getAsJsonObject();
            if (scenario.equals("radius")) params.addProperty("radius", 1);
            if (scenario.equals("cap")) params.addProperty("maxTargets", 1);
            var resources = new SkillEffects.Resources() {
                @Override public Map<String, Double> targetStats(LivingEntity target) {
                    return scenario.equals("resistsChill") ? Map.of("CHILLED_RESISTANCE", 100d)
                            : scenario.equals("noDamage") ? Map.of("DAMAGE_REDUCTION_RATE", 100d) : Map.of();
                }
                @Override public void hit(Player player, LivingEntity target, float amount, double damage,
                                          boolean critical, boolean defeated) {
                    if (amount > 0) packets.add("strike");
                }
                @Override public void conditionApplied(Player player, LivingEntity target, SkillConditions.Type type) {
                    assertEquals(SkillConditions.Type.CHILLED, type);
                    packets.add("chilled");
                }
            };
            var cast = new SkillEffects.Cast(source, world, origin.asVec(), origin.asVec().add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), params, stats, ignored -> {}, ignored -> {}, active::get,
                    ignored -> Map.of(), new SkillTargeting(victim -> victim == first || victim == second),
                    Set.of(), resources, 1, new MagicMigrationEffects(), "SWORD", () -> true);
            packets.clear();
            var result = program == null ? oldFrostBloom(cast) : CompiledFrostBloomEffect.execute(cast, program);
            assertEquals(!scenario.equals("cancelled"), result.accepted());
            var immediate = List.copyOf(packets);
            packets.clear();
            world.scheduler().processTick();
            return new Observation(first.currentHealth(), second.currentHealth(),
                    SkillConditions.has(first, SkillConditions.Type.CHILLED),
                    SkillConditions.has(first, SkillConditions.Type.FROZEN), immediate, !packets.isEmpty());
        } finally {
            first.remove();
            second.remove();
            source.remove();
            manager.unregisterInstance(world);
        }
    }

    private static SkillEffects.Execution oldFrostBloom(SkillEffects.Cast cast) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var center = cast.feet().add(0, .6, 0);
        double radius = cast.positive("radius", 4.5);
        SkillVisuals.ring(cast.instance(), center, radius, 36, Particle.SNOWFLAKE);
        cast.sound(center, "block.glass.break", .9f, .7f);
        for (var target : cast.targeting().sphere(cast.instance(), center, radius, cast.positiveInt("maxTargets", 6))) {
            boolean shocked = cast.hasCondition(target, SkillConditions.Type.SHOCKED);
            var first = cast.strike(target, SkillDamage.Attack.MELEE, SkillDamage.Element.ICE, cast.positive("damageRatio", 3.2));
            if (first.damaged()) cast.condition(target, SkillConditions.Type.CHILLED, cast.positive("conditionChance", 100),
                    cast.positiveInt("conditionTicks", 60), 1, SkillDamage.Attack.MELEE);
            if (shocked && first.damaged()) {
                SkillVisuals.ring(cast.instance(), SkillTargeting.center(target), .8, 16, Particle.ELECTRIC_SPARK);
                cast.hit(target, SkillDamage.Attack.MELEE, SkillDamage.Element.ICE, cast.positive("shockBonusRatio", 1.6));
            }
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
        var source = new Player(connection, new GameProfile(UUID.randomUUID(), "BloomTester"));
        source.setRespawnPoint(origin);
        connection.setPlayer(source);
        return source;
    }

    private static FrostBloomProgram loadProgram() throws Exception {
        var guest = System.getProperty("astralrecord.frostBloomGuest");
        if (guest == null) return FrostBloomProgram.parse(JSON);
        var source = Files.readString(Path.of(guest));
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("frost-bloom-fixture", List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, FrostBloomProgram.ID, digest, source)));
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
        try (var engine = Engine.create()) {
            return new SwordmasterFrostBloomPilot(engine, limits, ignored -> {}).load(bundle);
        }
    }
}
