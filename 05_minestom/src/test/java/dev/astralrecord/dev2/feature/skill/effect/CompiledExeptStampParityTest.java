package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.scripting.ExeptStampProgram;
import dev.astralrecord.dev2.feature.scripting.SwordsmanExeptStampPilot;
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

public class CompiledExeptStampParityTest {
    private static final String JSON = """
            {"version":1,"operation":"launchSneakDiveThenImpact",
             "movement":{"horizontal":"launchHorizontalVelocity","vertical":"launchVerticalVelocity","dive":"diveVelocity","timeout":"maxFlightTicks"},
             "flight":{"trigger":"airborneSneakPressed","impact":"groundAfterDive","timeoutWins":true},
             "impact":{"radius":"radius","damage":"damageRatio","slow":"movementSpeedReduction","slowTicks":"movementSpeedDebuffDurationTicks"},
             "trail":{"groundRise":2,"groundDrop":4,"floorGap":0.05,"cloudPoints":20,"critPoints":12,"critScale":0.65},
             "diveSound":{"volume":1,"pitch":0.55},"impactSound":{"volume":0.9,"pitch":0.67}}
            """;

    @Test public void validatesRecipeAndResolvesMovementAndImpactFromOneMaster() throws Exception {
        for (String invalid : List.of(JSON.replace("airborneSneakPressed", "anySneaking"),
                JSON.replace("\"timeoutWins\":true", "\"timeoutWins\":false"),
                JSON.replace("\"groundDrop\":4", "\"groundDrop\":0"), JSON + "{}")) {
            assertThrows(IOException.class, () -> ExeptStampProgram.parse(invalid));
        }
        var program = ExeptStampProgram.parse(JSON);
        var plan = program.resolve(JsonParser.parseString("""
                {"launchHorizontalVelocity":2,"launchVerticalVelocity":1.25,"diveVelocity":2.75,"maxFlightTicks":20,
                 "radius":2,"damageRatio":0.2,"movementSpeedReduction":8,"movementSpeedDebuffDurationTicks":60}
                """).getAsJsonObject());
        assertEquals(20, plan.timeout());
        assertEquals(2.75, plan.dive(), .001);
        assertEquals(2, plan.radius(), .001);
        assertEquals(.20, plan.damage(), .001);
        assertEquals(8, plan.slow(), .001);
        assertEquals(60, plan.slowTicks());
        assertEquals(new Vec(0, 25, 40), CompiledExeptStampEffect.launchVelocity(new Vec(0, 3, 0), new Vec(0, 0, 1), plan));
        assertEquals(new Vec(40, 25, 0), CompiledExeptStampEffect.launchVelocity(new Vec(1, 3, 0), new Vec(0, 0, 1), plan));
    }

    @Test public void flightOwnershipSneakEdgesAndTimeoutMatchTheOldStateMachine() throws Exception {
        var plan = ExeptStampProgram.parse(JSON).resolve(JsonParser.parseString("{\"maxFlightTicks\":6}").getAsJsonObject());
        for (int bits = 0; bits < 128; bits++) {
            var f = new Frame((bits & 1) != 0, (bits & 2) != 0, (bits & 4) != 0, (bits & 8) != 0, (bits & 16) != 0);
            var left = (bits & 32) != 0;
            var sneakingBefore = (bits & 64) != 0;
            for (var dived : List.of(false, true)) for (var elapsed : List.of(0, 5, 6)) {
                var before = new CompiledExeptStampEffect.Step(CompiledExeptStampEffect.Action.KEEP, elapsed, left, sneakingBefore, dived);
                assertEquals(oldStep(plan.timeout(), before, f), step(plan, before, f));
            }
        }
        var s = new CompiledExeptStampEffect.Step(CompiledExeptStampEffect.Action.KEEP, 0, false, true, false);
        s = step(plan, s, new Frame(true, true, false, true, false)); // Already held before takeoff: no dive.
        assertEquals(CompiledExeptStampEffect.Action.KEEP, s.action());
        s = step(plan, s, new Frame(true, true, false, false, false));
        s = step(plan, s, new Frame(true, true, false, true, true)); // Movement blocked on the rising edge.
        assertEquals(CompiledExeptStampEffect.Action.KEEP, s.action());
        s = step(plan, s, new Frame(true, true, false, true, false));
        assertEquals(CompiledExeptStampEffect.Action.KEEP, s.action());
        s = step(plan, s, new Frame(true, true, false, false, false));
        s = step(plan, s, new Frame(true, true, false, true, false));
        assertEquals(CompiledExeptStampEffect.Action.DIVE, s.action());
        s = step(plan, s, new Frame(true, true, true, true, false));
        assertEquals("timeout wins over landing", CompiledExeptStampEffect.Action.FINISH, s.action());
    }

    private record Frame(boolean own, boolean present, boolean grounded, boolean sneaking, boolean blocked) {}
    private record Sound(String id, float volume, float pitch) {}
    private record Impact(float health, double speed, List<Object> events) {}

    private static CompiledExeptStampEffect.Step step(ExeptStampProgram.Plan plan, CompiledExeptStampEffect.Step old, Frame f) {
        return CompiledExeptStampEffect.decide(plan, f.own(), f.present(), old.elapsed(), old.leftGround(),
                old.previousSneaking(), old.diving(), f.grounded(), f.sneaking(), f.blocked());
    }

    private static CompiledExeptStampEffect.Step oldStep(int limit, CompiledExeptStampEffect.Step old, Frame f) {
        var action = CompiledExeptStampEffect.Action.KEEP;
        int elapsed = old.elapsed();
        boolean leftGround = old.leftGround(), previous = old.previousSneaking(), diving = old.diving();
        if (!f.own()) action = CompiledExeptStampEffect.Action.SUPERSEDED;
        else if (!f.present() || elapsed++ == limit) action = CompiledExeptStampEffect.Action.FINISH;
        else {
            if (!f.grounded()) {
                leftGround = true;
                if (!diving && f.sneaking() && !previous && !f.blocked()) {
                    action = CompiledExeptStampEffect.Action.DIVE;
                    diving = true;
                }
            } else if (leftGround) action = diving ? CompiledExeptStampEffect.Action.LAND : CompiledExeptStampEffect.Action.FINISH;
            if (action == CompiledExeptStampEffect.Action.KEEP || action == CompiledExeptStampEffect.Action.DIVE) previous = f.sneaking();
        }
        return new CompiledExeptStampEffect.Step(action, elapsed, leftGround, previous, diving);
    }

    @Test(timeout = 30_000) public void landingUsesTheSharedGroundProbeAndSlowsOnlyActualDamage() throws Exception {
        var program = loadProgram();
        for (var blockedDamage : List.of(false, true)) {
            var actual = impact(program, blockedDamage);
            assertEquals(impact(null, blockedDamage), actual);
            assertEquals(blockedDamage ? 100f : 80f, actual.health(), .01f);
            assertEquals(20, actual.events().stream().filter(p -> p instanceof ParticlePacket part
                    && part.particle().equals(Particle.CLOUD)).count());
            assertEquals(12, actual.events().stream().filter(p -> p instanceof ParticlePacket part
                    && part.particle().equals(Particle.CRIT)).count());
            assertEquals(new Sound("minecraft:entity.generic.explode", .9f, .67f), actual.events().getLast());
        }
    }

    private static Impact impact(ExeptStampProgram program, boolean blockedDamage) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new Pos(8.5, 64, 8.5);
        var at = origin.add(0, 0, .7);
        var packets = new ArrayList<Object>();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var source = player(origin, packets);
        var target = mob(source, at);
        try {
            world.setBlock(8, 63, 8, Block.STONE);
            source.setInstance(world, origin).get(5, TimeUnit.SECONDS);
            target.setInstance(world, at).get(5, TimeUnit.SECONDS);
            var params = JsonParser.parseString("{\"damageRatio\":0.2,\"radius\":1.5}").getAsJsonObject();
            var resources = new SkillEffects.Resources() {
                @Override public Map<String, Double> targetStats(LivingEntity victim) {
                    return blockedDamage ? Map.of("DAMAGE_REDUCTION_RATE", 100d) : Map.of();
                }
            };
            var cast = new SkillEffects.Cast(source, world, origin.asVec(), origin.asVec().add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), params,
                    Map.of("ATTACK", 100d, "STRENGTH", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d),
                    ignored -> {}, ignored -> {}, () -> true, ignored -> Map.of(), new SkillTargeting(victim -> victim == target),
                    Set.of(), resources, 1, new MagicMigrationEffects(), "SWORD", () -> true);
            packets.clear();
            if (program == null) oldLand(cast);
            else CompiledExeptStampEffect.land(cast, program.resolve(params));
            return new Impact(target.currentHealth(), target.getAttributeValue(Attribute.MOVEMENT_SPEED), List.copyOf(packets));
        } finally {
            target.remove();
            source.remove();
            manager.unregisterInstance(world);
        }
    }

    private static void oldLand(SkillEffects.Cast cast) {
        var feet = cast.player().getPosition().asVec();
        var ground = SkillTargeting.blockHit(cast.instance(), feet.add(0, 2, 0), new Vec(0, -4, 0));
        var impact = ground == null ? feet : ground.position().add(0, .05, 0);
        double radius = cast.positive("radius", 1);
        for (var target : cast.targeting().radius(cast.instance(), impact, radius, radius, Integer.MAX_VALUE, true)) {
            if (cast.hit(target, SkillDamage.Attack.MELEE, SkillDamage.Element.NONE, cast.positive("damageRatio", 1.1))) {
                cast.slow(target, cast.positive("movementSpeedReduction", 10),
                        cast.positiveInt("movementSpeedDebuffDurationTicks", 100));
            }
        }
        SkillVisuals.ring(cast.instance(), impact, radius, 20, Particle.CLOUD);
        SkillVisuals.ring(cast.instance(), impact, radius * .65, 12, Particle.CRIT);
        cast.sound(impact, "entity.generic.explode", .9f, .67f);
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
        var source = new Player(connection, new GameProfile(UUID.randomUUID(), "StampTester"));
        source.setRespawnPoint(origin);
        connection.setPlayer(source);
        return source;
    }

    private static ExeptStampProgram loadProgram() throws Exception {
        var guest = System.getProperty("astralrecord.exeptStampGuest");
        if (guest == null) return ExeptStampProgram.parse(JSON);
        var source = Files.readString(Path.of(guest));
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("exept-stamp-fixture", List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, ExeptStampProgram.ID, digest, source)));
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
        try (var engine = Engine.create()) {
            return new SwordsmanExeptStampPilot(engine, limits, ignored -> {}).load(bundle);
        }
    }
}
