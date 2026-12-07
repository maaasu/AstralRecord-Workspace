package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.scripting.PaladinShieldImpactPilot;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.scripting.ShieldImpactProgram;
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
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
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

public class CompiledShieldImpactParityTest {
    private static final Pos AT = new Pos(8.5, 64, 8.5);
    private static final JsonObject TARGET = JsonParser.parseString("""
            {"id":"target","category":"BOSS","entityType":"ZOMBIE","name":"Target","level":1,
             "baseStats":[{"status":"MAX_HEALTH","value":100}]}
            """).getAsJsonObject();

    @Test public void graalPlanPreservesDamageRangeDebuffParticlesAndSounds() throws Exception {
        var program = bundledProgram();
        assertEquals(new ShieldImpactProgram.Flash(1, -.85, 5, 12, 4), program.flash());
        assertEquals(new ShieldImpactProgram.Debuff(.9, -.4, .2), program.debuff());
        for (var scenario : List.of("default", "master", "zero", "invalid", "wall", "cancel")) {
            var candidate = run(program, scenario);
            assertEquals(scenario, run(null, scenario), candidate);
            assertEquals(scenario, !scenario.equals("cancel"), candidate.accepted());
            assertEquals(scenario, 100, candidate.farHp(), 0);
            if (scenario.equals("cancel")) {
                assertTrue(candidate.display().isEmpty());
                assertEquals(1, candidate.debuffs().getFirst(), 0);
            } else {
                assertTrue(candidate.nearHp() < 100);
                assertEquals(scenario.equals("master") ? .55 : scenario.equals("zero") ? 1 : .7,
                        candidate.debuffs().getFirst(), .001);
                assertEquals(1, candidate.debuffs().getLast(), 0);
            }
        }
    }

    @Test public void rejectsInvalidBindingOrOverbudgetPlan() {
        String good = """
            {"version":1,"operation":"shieldImpactDefenseDown","keys":{"radius":"radius","damage":"damageRatio","reduction":"defenseReductionRatio","duration":"defenseDebuffDurationTicks"},
             "flash":{"height":1,"ringHeight":-0.85,"rings":5,"ringBasePoints":12,"ringStepPoints":4},
             "debuff":{"top":0.9,"bottom":-0.4,"spacing":0.2},
             "sounds":{"strikeVolume":0.85,"strikePitch":0.85,"shieldVolume":0.75,"shieldPitch":0.8}}
            """;
        for (String bad : List.of(good + "{}", good.replace("\"version\":1", "\"version\":1,\"version\":1"),
                good.replace("\"damageRatio\"", "\"foreign\""), good.replace("\"rings\":5", "\"rings\":120"),
                good.replace("\"spacing\":0.2", "\"spacing\":0"), good.replace("\"top\":0.9", "\"top\":-2"))) {
            assertThrows(IOException.class, () -> ShieldImpactProgram.parse(bad));
        }
    }

    private record Observation(boolean accepted, float nearHp, float farHp, List<Double> debuffs, List<Object> display) {}
    private record Cue(String key, float volume, float pitch) {}

    private static Observation run(ShieldImpactProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        PaladinDefenseDebuffs.install(MinecraftServer.getGlobalEventHandler());
        world.loadChunk(0, 0).join();
        var display = new ArrayList<Object>();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof ParticlePacket p) display.add(p);
                if (packet instanceof SoundEffectPacket s) display.add(new Cue(s.soundEvent().key().asString(), s.volume(), s.pitch()));
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var source = new Player(connection, new GameProfile(UUID.randomUUID(), "ShieldImpact"));
        connection.setPlayer(source);
        var nearAt = AT.add(0, 0, 2.5);
        var farAt = AT.add(0, 0, 7);
        var near = mob(source, nearAt);
        var far = mob(source, farAt);
        try {
            source.setInstance(world, AT).join();
            near.setInstance(world, nearAt).join();
            far.setInstance(world, farAt).join();
            if (scenario.equals("wall")) {
                world.setBlock(8, 64, 10, Block.STONE);
                world.setBlock(8, 65, 10, Block.STONE);
            }
            JsonObject params = switch (scenario) {
                case "master" -> JsonParser.parseString("""
                        {"radius":4,"damageRatio":0.3,"defenseReductionRatio":45,"defenseDebuffDurationTicks":3}
                        """).getAsJsonObject();
                case "zero" -> JsonParser.parseString("{\"defenseReductionRatio\":0}").getAsJsonObject();
                case "invalid" -> JsonParser.parseString("""
                        {"radius":0,"damageRatio":"2.5","defenseReductionRatio":-10,"defenseDebuffDurationTicks":2.5}
                        """).getAsJsonObject();
                default -> new JsonObject();
            };
            var cast = new SkillEffects.Cast(source, world, AT.asVec(), AT.asVec().add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), params,
                    Map.of("ATTACK", 100d, "ACCURACY", 100d, "CRITICAL_RATE", 0d),
                    ignored -> {}, ignored -> {}, () -> !scenario.equals("cancel"), ignored -> Map.of(),
                    new SkillTargeting(target -> target == near || target == far), Set.of(), new SkillEffects.Resources() {},
                    1, new MagicMigrationEffects(), "SHIELD", () -> true);
            display.clear();
            boolean accepted = program == null ? cast.present() && legacy(cast)
                    : CompiledShieldImpactEffect.execute(cast, program).accepted();
            var debuffs = new ArrayList<Double>();
            debuffs.add(PaladinDefenseDebuffs.multiplier(near));
            for (int tick = 0; tick <= 100; tick++) {
                world.scheduler().processTick();
                debuffs.add(PaladinDefenseDebuffs.multiplier(near));
            }
            return new Observation(accepted, near.currentHealth(), far.currentHealth(), debuffs, List.copyOf(display));
        } finally {
            near.remove();
            far.remove();
            source.remove();
            manager.unregisterInstance(world);
        }
    }

    /** Exact pre-migration effect, used only as the comparison oracle. */
    private static boolean legacy(SkillEffects.Cast cast) {
        double radius = cast.positive("radius", 6);
        double ratio = cast.positive("damageRatio", 0.55);
        double reduction = cast.nonnegative("defenseReductionRatio", 30);
        int duration = cast.positiveInt("defenseDebuffDurationTicks", 100);
        Vec center = cast.feet().add(0, 1, 0);
        cast.sound(center, "entity.player.attack.strong", 0.85f, 0.85f);
        cast.sound(center, "item.shield.block", 0.75f, 0.8f);
        for (int ring = 1; ring <= 5; ring++)
            SkillVisuals.ring(cast.instance(), center.add(0, -0.85, 0), radius * ring / 5, 12 + 4 * ring, Particle.CRIT);
        SkillVisuals.point(cast.instance(), center, Particle.EXPLOSION);
        for (var target : cast.targeting().radius(cast.instance(), center, radius, radius, Integer.MAX_VALUE, false)) {
            var visit = PaladinDefenseDebuffs.capture(target, cast.instance());
            var hit = cast.strike(target, SkillDamage.Attack.MELEE, SkillDamage.Element.NONE, ratio);
            if (hit.evaded()) continue;
            PaladinDefenseDebuffs.apply(cast, target, visit, hit, PaladinDefenseDebuffs.Source.SHIELD_IMPACT, reduction, duration);
            Vec point = SkillTargeting.center(target);
            SkillVisuals.line(cast.instance(), point.add(0, 0.9, 0), point.add(0, -0.4, 0), 0.2, Particle.SMOKE);
        }
        return true;
    }

    private static CombatMob mob(Player source, Pos position) {
        return CombatMob.challenge(TARGET.deepCopy(), 1, position, p -> p == source,
                ignored -> CombatDefense.NONE, null, 1, 1, 0, 0);
    }

    static boolean executeBundled(SkillEffects.Cast cast) throws Exception {
        return CompiledShieldImpactEffect.execute(cast, bundledProgram()).accepted();
    }

    private static ShieldImpactProgram bundledProgram() throws Exception {
        var guest = System.getProperty("astralrecord.shieldImpactGuest");
        var source = guest == null ? ScriptBundle.readBundled().entries().stream()
                .filter(entry -> entry.id().equals(ShieldImpactProgram.ID)).findFirst().orElseThrow().source()
                : Files.readString(Path.of(guest));
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("shield-impact-fixture", List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, ShieldImpactProgram.ID, digest, source)));
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
        try (var engine = Engine.create()) {
            return new PaladinShieldImpactPilot(engine, limits, ignored -> {}).load(bundle);
        }
    }
}
