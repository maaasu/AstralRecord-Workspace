package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.scripting.HeartseekerProgram;
import dev.astralrecord.dev2.feature.scripting.SwordmasterHeartseekerPilot;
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
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.attribute.Attribute;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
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

public class CompiledHeartseekerParityTest {
    private static final String JSON = """
            {"version":1,"operation":"nearestVisibleExecute",
             "strike":{"range":"range","padding":"hitRadius","damage":"damageRatio","threshold":"executeThreshold","multiplier":"executeMultiplier"},
             "heal":{"trigger":"directDefeat","ratio":"healHpRatio"},
             "impact":{"height":0.9,"trailSpacing":0.23,"volume":0.85,"pitch":1.3}}
            """;

    @Test public void recipeMapsOnlyTheExistingMasterAndCapsFractions() throws Exception {
        for (String bad : List.of(JSON.replace("directDefeat", "eachHit"), JSON.replace("hitRadius", "other"),
                JSON.replace("\"trailSpacing\":0.23", "\"trailSpacing\":0"), JSON + "{}"))
            assertThrows(IOException.class, () -> HeartseekerProgram.parse(bad));
        var plan = HeartseekerProgram.parse(JSON).resolve(JsonParser.parseString("""
                {"range":5,"hitRadius":0.4,"damageRatio":0.20,"executeThreshold":2,"executeMultiplier":1.8,"healHpRatio":3}
                """).getAsJsonObject());
        assertEquals(new HeartseekerProgram.Plan(5, .4, .2, 1, 1.8, 1,
                new HeartseekerProgram.Impact(.9, .23, .85f, 1.3f)), plan);
    }

    @Test(timeout = 30_000) public void nearestTargetExecutionHealAndCastingSettlementMatchLegacy() throws Exception {
        var program = loadProgram();
        for (String scenario : List.of("high", "threshold", "above", "kill", "healingBlocked", "wall", "range", "zeroDamage")) {
            var actual = run(program, scenario);
            assertEquals(scenario, run(null, scenario), actual);
            boolean fail = scenario.equals("wall") || scenario.equals("range");
            assertEquals(scenario, fail ? SkillCasting.Result.FAILED : SkillCasting.Result.ACCEPTED, actual.result());
            assertEquals(scenario, fail ? 100 : 74, actual.energy(), .01);
            assertEquals(scenario, fail ? 0 : 140, actual.cooldown());
            assertEquals(scenario, 100f, actual.second(), .01f);
            assertEquals(scenario, scenario.equals("kill") ? 50f : 40f, actual.player(), .01f);
            assertEquals(scenario, scenario.equals("kill") ? List.of(10f) : List.of(), actual.healed());
            float expected = switch (scenario) {
                case "threshold" -> 5;
                case "above" -> 16;
                case "kill", "healingBlocked" -> 0;
                case "high" -> 80;
                default -> 100;
            };
            assertEquals(scenario, expected, actual.first(), .01f);
            if (fail) assertTrue(actual.events().isEmpty());
            else assertTrue(actual.events().contains(new Sound("minecraft:entity.player.attack.strong", .85f, 1.3f)));
        }
    }

    private record Sound(String id, float volume, float pitch) {}
    private record Observation(SkillCasting.Result result, double energy, long cooldown, float first, float second,
                               float player, List<Float> healed, List<Object> events) {}

    private static Observation run(HeartseekerProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new Pos(8.5, 64, 8.5);
        var firstPos = origin.add(0, 0, 3);
        var secondPos = origin.add(0, 0, 5);
        var packets = new ArrayList<Object>();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var source = player(origin, packets);
        var first = mob(source, firstPos);
        var second = mob(source, secondPos);
        var healed = new ArrayList<Float>();
        var stats = Map.of("ATTACK", 100d, "STRENGTH", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d, "MAX_ENERGY", 100d);
        try {
            source.setInstance(world, origin).get(5, TimeUnit.SECONDS);
            source.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
            source.setHealth(40);
            first.setInstance(world, firstPos).get(5, TimeUnit.SECONDS);
            second.setInstance(world, secondPos).get(5, TimeUnit.SECONDS);
            if (scenario.equals("wall")) world.setBlock(8, 65, 10, Block.STONE);
            if (scenario.equals("threshold")) first.setHealth(35);
            if (scenario.equals("above")) first.setHealth(36);
            if (scenario.equals("kill") || scenario.equals("healingBlocked")) first.setHealth(15);
            if (scenario.equals("healingBlocked")) source.setTag(SkillEffects.HEALING_BLOCKED, true);
            var params = JsonParser.parseString("""
                    {"damageRatio":0.2,"executeThreshold":0.35,"executeMultiplier":1.5,"healHpRatio":0.10}
                    """).getAsJsonObject();
            if (scenario.equals("range")) params.addProperty("range", 1);
            var definition = new SkillDefinition(JsonParser.parseString("""
                    {"id":"swordmaster_heartseeker","implementationId":"swordmaster_heartseeker","resourceType":"ENERGY",
                     "resourceCost":26,"castTimeTicks":0,"cooldownTicks":140}
                    """).getAsJsonObject());
            var resolved = new SkillDefinition.Resolved(params, Map.of(), Set.of(), 0, 140,
                    Map.of(SkillDefinition.Resource.ENERGY, 26d));
            var resources = new SkillEffects.Resources() {
                @Override public Map<String, Double> targetStats(LivingEntity target) {
                    return scenario.equals("zeroDamage") ? Map.of("DAMAGE_REDUCTION_RATE", 100d) : Map.of();
                }
                @Override public void healed(Player caster, Player target, float amount) {
                    assertSame(source, caster);
                    assertSame(source, target);
                    healed.add(amount);
                }
            };
            var cast = new SkillEffects.Cast(source, world, origin.asVec(), origin.asVec().add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), params, stats, ignored -> {}, ignored -> {}, () -> true,
                    ignored -> Map.of(), new SkillTargeting(victim -> victim == first || victim == second),
                    Set.of(), resources, 1, new MagicMigrationEffects(), "SWORD", () -> true);
            var casting = new SkillCasting();
            casting.tick(source, stats, null);
            packets.clear();
            var result = casting.start(source, definition, resolved, stats, () -> true,
                    () -> program == null ? oldHeartseeker(cast) : CompiledHeartseekerEffect.execute(cast, program), ignored -> {});
            assertEquals("no movement", origin, source.getPosition());
            return new Observation(result, casting.vitals().energy(), casting.remaining(definition.cooldownId()),
                    first.currentHealth(), second.currentHealth(), source.getHealth(), List.copyOf(healed), List.copyOf(packets));
        } finally {
            first.remove();
            second.remove();
            source.remove();
            manager.unregisterInstance(world);
        }
    }

    private static SkillEffects.Execution oldHeartseeker(SkillEffects.Cast cast) {
        double range = cast.positive("range", 6);
        double padding = cast.positive("hitRadius", .8);
        var wall = SkillTargeting.blockHit(cast.instance(), cast.eye(), cast.forward().mul(range));
        var candidate = cast.targeting().firstHit(cast.instance(), cast.eye(), cast.forward(),
                wall == null ? range : wall.clearDistance(), padding, wall != null);
        if (candidate == null) return SkillEffects.Execution.FAILED;
        var target = candidate.entity();
        double threshold = Math.min(1, cast.positive("executeThreshold", .35));
        double ratio = cast.positive("damageRatio", 5.2);
        if (target.getHealth() / Math.max(1, target.getAttributeValue(Attribute.MAX_HEALTH)) <= threshold)
            ratio *= cast.positive("executeMultiplier", 1.5);
        var impact = target.getPosition().asVec().add(0, .9, 0);
        SkillVisuals.line(cast.instance(), cast.eye(), impact, .23, Particle.CRIT);
        cast.sound(impact, "entity.player.attack.strong", .85f, 1.3f);
        if (cast.strike(target, SkillDamage.Attack.MELEE, SkillDamage.Element.NONE, ratio).killed()) {
            double maximum = cast.player().getAttributeValue(Attribute.MAX_HEALTH);
            MagicSkillEffects.heal(cast, cast.player(), maximum * Math.min(1, cast.positive("healHpRatio", .04)), cast.stats());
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
        var source = new Player(connection, new GameProfile(UUID.randomUUID(), "HeartTester"));
        source.setRespawnPoint(origin);
        connection.setPlayer(source);
        return source;
    }

    private static HeartseekerProgram loadProgram() throws Exception {
        var guest = System.getProperty("astralrecord.heartseekerGuest");
        if (guest == null) return HeartseekerProgram.parse(JSON);
        var source = Files.readString(Path.of(guest));
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("heartseeker-fixture", List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, HeartseekerProgram.ID, digest, source)));
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
        try (var engine = Engine.create()) {
            return new SwordmasterHeartseekerPilot(engine, limits, ignored -> {}).load(bundle);
        }
    }
}
