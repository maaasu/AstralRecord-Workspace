package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.feature.scripting.ShieldDrainProgram;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.scripting.SwordsmanShieldDrainPilot;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import org.graalvm.polyglot.Engine;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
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
import org.junit.Test;

import static org.junit.Assert.*;

public final class CompiledShieldDrainParityTest {
    private static final String JSON = """
            {"version":1,"operation":"meleeShieldDrainCone","targets":{"range":"range","angle":"targetAngle","limit":"maxTargets"},"strike":{"ratio":"damageRatio","multiplier":"shieldBreakMultiplier","absorb":"shieldAbsorbRatio"},"fan":{"forwardOffset":0.35,"height":-0.25,"near":0.25,"inner":0.5,"outer":0.75,"far":1,"points":18},"transfer":{"frames":4,"height":1,"ringRadius":0.85,"ringPoints":18},"sounds":{"sweepVolume":1,"sweepPitch":1.1,"arrivalVolume":0.8,"arrivalPitch":1.2}}
            """;
    private static final Pos AT = new Pos(8.5, 64, 8.5);

    @Test public void validatesThePlanAndKeepsTheMasterReferencesAndAbsorptionCap() throws Exception {
        var program = ShieldDrainProgram.parse(JSON);
        var resolved = program.resolve(JsonParser.parseString("""
            {"range":6,"targetAngle":45,"maxTargets":2,"damageRatio":1.5,
             "shieldBreakMultiplier":2,"shieldAbsorbRatio":1.75}
            """).getAsJsonObject());
        assertEquals(6, resolved.range(), 0);
        assertEquals(45, resolved.angle(), 0);
        assertEquals(2, resolved.limit());
        assertEquals(1.5, resolved.ratio(), 0);
        assertEquals(2, resolved.shieldMultiplier(), 0);
        assertEquals(1, resolved.absorbRatio(), 0);
        var fallback = program.resolve(JsonParser.parseString("""
            {"range":0,"maxTargets":2.5,"shieldAbsorbRatio":"0","shieldBreakMultiplier":-3}
            """).getAsJsonObject());
        assertEquals(8, fallback.range(), 0);
        assertEquals(8, fallback.limit());
        assertEquals(.5, fallback.absorbRatio(), 0);
        assertEquals(3, fallback.shieldMultiplier(), 0);
        assertEquals(List.of(.25,.5,.75,1d), resolved.fan().sizeRatios());
        for (var invalid : List.of(JSON+"{}", JSON.replace("\"version\":1", "\"version\":1,\"version\":1"),
                JSON.replace("\"shieldAbsorbRatio\"", "\"guard\""),
                JSON.replace("\"outer\":0.75", "\"outer\":0.5"),
                JSON.replace("\"frames\":4", "\"frames\":0"))) {
            assertThrows(IOException.class, () -> ShieldDrainProgram.parse(invalid));
        }
    }

    @Test(timeout=30_000) public void comparesShieldHpCapKinematicsAndCancellations() throws Exception {
        var program = bundledProgram();
        for (var mode : List.of("normal","noShield","onlyShield","wall","full","healingBlocked","clamped",
                "immune","cancelled","cancelAfter","move","noTargets","master","crest")) {
            var result = run(program, mode);
            assertEquals(mode, run(null, mode), result);
            boolean cancelled = mode.equals("cancelled");
            assertEquals(mode, !cancelled, result.accepted());
            var expectedHits = switch (mode) {
                case "cancelled","immune","noTargets" -> List.of();
                case "crest" -> List.of("near","far","near");
                case "onlyShield","wall","clamped","master" -> List.of("near");
                default -> List.of("near","far");
            };
            assertEquals(mode, expectedHits, result.hits().stream().map(Hit::target).toList());
            long spark = result.frames().stream().flatMap(List::stream)
                    .filter(x -> x instanceof ParticlePacket p && p.particle().equals(Particle.ELECTRIC_SPARK)).count();
            assertEquals(mode, mode.equals("noShield") ? 0 : mode.equals("crest") ? 2 : expectedHits.size(), spark);
            int transfers = switch (mode) {
                case "normal","move","crest" -> 2;
                case "onlyShield","wall","clamped","master" -> 1;
                default -> 0;
            };
            long chime = result.frames().stream().flatMap(List::stream)
                    .filter(x -> x instanceof Sound s && s.key().equals("minecraft:block.amethyst_block.chime")).count();
            assertEquals(mode, transfers > 0 ? 1 : 0, chime);
            if (mode.equals("normal")) {
                assertEquals(34.625, result.selfShield(), .001);
                assertEquals(100, result.nearHp(), .001);
                assertEquals(20.75, result.nearShield(), .001);
                assertEquals(0, result.farShield(), .001);
                assertTrue(result.farHp() < 100 && result.farHp() > 96);
                assertEquals(0, result.hits().getFirst().finalDamage(), 0);
                assertEquals(0, result.hits().getLast().finalDamage(), 0);
            }
            if (mode.equals("noShield")) {
                assertTrue(result.nearHp() < 100 && result.farHp() < 100);
                assertTrue(result.hits().stream().allMatch(x -> x.finalDamage() > 0));
                assertTrue(result.requests().isEmpty());
                assertEquals(10, result.selfShield(), 0);
            }
            if (mode.equals("full") || mode.equals("healingBlocked")) {
                assertEquals(2, result.requests().size());
                assertEquals(mode.equals("full") ? 40 : 10, result.selfShield(), 0);
            }
            if (mode.equals("clamped")) assertEquals(39.25, result.selfShield(), .001);
            if (mode.equals("crest")) {
                assertEquals(1, result.crestPayments());
                assertEquals(2, result.requests().size()); // 追加の紋ダメージは吸収へ再訪しない。
                assertEquals(100, result.nearHp(), .001);
                assertEquals(10.25, result.nearShield(), .001);
            }
            if (mode.equals("cancelAfter")) assertTrue(result.selfShield() > 10);
        }
    }

    private record Sound(String key, float volume, float pitch) {}
    private record Hit(String target, float applied, double finalDamage) {}
    private record Observation(boolean accepted, double selfShield, float nearHp, float farHp,
                               double nearShield, double farShield, List<Double> requests, List<Hit> hits,
                               List<List<Object>> frames, int crestPayments) {}

    private static Observation run(ShieldDrainProgram program, String mode) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        world.loadChunk(0,0).get(5,TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var packets = new ArrayList<Object>();
        var requests = new ArrayList<Double>();
        var hits = new ArrayList<Hit>();
        var crestPayments = new AtomicInteger();
        var player = player(packets);
        player.setInstance(world,AT).get(5,TimeUnit.SECONDS);
        player.setHealth(20);
        int nearShield = mode.equals("noShield") ? 0 : 50;
        int farShield = mode.equals("noShield") ? 0 : 20;
        var near = mob(player,AT.add(0,0,2.5),nearShield);
        var far = mob(player,AT.add(0,0,5.5),farShield);
        near.setInstance(world,AT.add(0,0,2.5)).get(5,TimeUnit.SECONDS);
        far.setInstance(world,AT.add(0,0,5.5)).get(5,TimeUnit.SECONDS);
        var active = new AtomicBoolean(!mode.equals("cancelled"));
        var casting = new SkillCasting();
        casting.tick(player, Map.of("MAX_SHIELD",40d,"MAX_MANA",20d,"MAX_ENERGY",20d), null);
        if (!mode.equals("full")) assertEquals(0, casting.shieldDamage(30), 0);
        if (mode.equals("healingBlocked")) player.setTag(SkillEffects.HEALING_BLOCKED, true);
        var params = new JsonObject();
        if (mode.equals("wall")) world.setBlock(8,65,12,Block.STONE);
        if (Set.of("onlyShield","clamped","master").contains(mode)) params.addProperty("maxTargets",1);
        if (mode.equals("clamped")) params.addProperty("shieldAbsorbRatio",2);
        if (mode.equals("noTargets")) params.addProperty("range",1);
        if (mode.equals("master")) {
            params.addProperty("targetAngle",90);
            params.addProperty("damageRatio",1.2);
            params.addProperty("shieldBreakMultiplier",2);
            params.addProperty("shieldAbsorbRatio",.25);
        }
        try {
            var crest = new Resolved(JsonParser.parseString("""
                    {"hitThreshold":1,"targetRange":10,"hitIntervalTicks":10,"damageRatio":0.35}
                    """).getAsJsonObject(), Map.of(), Set.of(), 0, 0, Map.of());
            var resources = new SkillEffects.Resources() {
                @Override public Resolved passive(Player owner,String id) {
                    return mode.equals("crest") && id.equals("melee_dual_crest") ? crest : null;
                }
                @Override public boolean consume(Player owner,Map<Resource,Double> costs) {
                    crestPayments.incrementAndGet();
                    return true;
                }
                @Override public double recover(Player owner, Resource resource, double amount) {
                    throw new AssertionError("シールド回復をガードなどに置き換えてはならない");
                }
                @Override public double recoverShield(Player owner,double amount) {
                    assertSame(player,owner);
                    requests.add(amount);
                    return SkillConditions.healingBlocked(owner) ? 0 : casting.recoverShield(amount);
                }
                @Override public void hit(Player owner, LivingEntity target, float applied, double finalDamage,
                                          boolean critical, boolean defeated) {
                    hits.add(new Hit(target == near ? "near" : "far",applied,finalDamage));
                }
                @Override public Map<String,Double> targetStats(LivingEntity target) {
                    return mode.equals("immune") ? Map.of("DAMAGE_REDUCTION_RATE",100d) : Map.of();
                }
            };
            var stats = Map.of("ATTACK",10d,"STRENGTH",0d,"ACCURACY",100d,"CRITICAL_RATE",0d,
                    "SHIELD_DAMAGE_MULTIPLIER",.25d);
            var cast = new SkillEffects.Cast(player,world,AT.asVec(),AT.asVec().add(0,1.62,0),
                    new Vec(0,0,1),new Vec(1,0,0),params,stats,ignored -> {},ignored -> {},
                    active::get,ignored -> Map.of(),new SkillTargeting(target -> target == near || target == far),
                    Set.of(),resources,1,new MagicMigrationEffects(),"SWORD",() -> true);
            packets.clear();
            boolean accepted = program == null ? cast.present() && oldShieldDrain(cast)
                    : CompiledShieldDrainEffect.execute(cast,program).accepted();
            assertEquals("発動前のステータスを汚染しない", .25, cast.stats().get("SHIELD_DAMAGE_MULTIPLIER"), 0);
            var frames = new ArrayList<List<Object>>();
            for (int tick = 0; tick < 8; tick++) {
                frames.add(List.copyOf(packets));
                packets.clear();
                if (tick == 1 && mode.equals("cancelAfter")) active.set(false);
                if (tick == 1 && mode.equals("move")) player.refreshPosition(AT.add(1.5,0,0));
                world.scheduler().processTick();
            }
            return new Observation(accepted, casting.currentShield(), near.currentHealth(), far.currentHealth(),
                    near.absorbShield(100,1).shield(), far.absorbShield(100,1).shield(),
                    List.copyOf(requests), List.copyOf(hits), frames, crestPayments.get());
        } finally {
            near.remove();
            far.remove();
            player.remove();
            manager.unregisterInstance(world);
        }
    }

    /** 旧ルートを切り替えても残す比較専用オラクル。 */
    private static boolean oldShieldDrain(SkillEffects.Cast cast) {
        double range = cast.positive("range",8);
        double angle = cast.positive("targetAngle",110);
        var targets = cast.targeting().cone(cast.instance(),cast.feet(),cast.eye(),cast.forward(),range,angle,
                cast.positiveInt("maxTargets",8));
        Vec origin = cast.eye().add(cast.forward().mul(.35)).add(0,-.25,0);
        for (double radius : List.of(.25,.5,.75,1d)) {
            SkillVisuals.arc(cast.instance(),origin,cast.forward(),cast.right(),range * radius,
                    -angle / 2, angle / 2,18,Particle.ENCHANT);
        }
        cast.sound(origin,"entity.player.attack.sweep",1f,1.1f);
        double ratio = cast.positive("damageRatio",.975);
        double absorb = Math.min(1d,cast.positive("shieldAbsorbRatio",.5));
        var stats = new HashMap<>(cast.stats());
        stats.put("SHIELD_DAMAGE_MULTIPLIER",cast.positive("shieldBreakMultiplier",3));
        var strike = RangedProjectiles.withStats(cast,stats);
        var recovered = new ArrayList<Vec>();
        for (var target : targets) {
            Vec point = SkillTargeting.center(target);
            float damage = strike.strike(target,SkillDamage.Attack.MELEE,SkillDamage.Element.NONE,ratio).shieldDamage();
            if (damage <= 0) continue;
            SkillVisuals.point(cast.instance(),point,Particle.ELECTRIC_SPARK);
            if (cast.recoverShield(cast.player(),damage * absorb) > 0) recovered.add(point);
        }
        if (!recovered.isEmpty()) cast.repeat(4,frame -> {
            Vec arrival = cast.player().getPosition().asVec().add(0,1,0);
            for (var point : recovered) SkillVisuals.point(cast.instance(),point.lerp(arrival,(frame + 1d) / 4),Particle.END_ROD);
            if (frame == 3) {
                SkillVisuals.ring(cast.instance(),arrival,.85,18,Particle.END_ROD);
                cast.sound(arrival,"block.amethyst_block.chime",.8f,1.2f);
            }
        });
        return true;
    }

    private static CombatMob mob(Player source, Pos at, int shield) {
        var data = JsonParser.parseString("""
            {"id":"test_mob","category":"BOSS","entityType":"ZOMBIE","name":"Test","level":1,
             "baseStats":[{"status":"MAX_HEALTH","value":100},{"status":"MAX_SHIELD","value":%d}]}
            """.formatted(shield)).getAsJsonObject();
        return CombatMob.challenge(data,1,at,player -> player == source,ignored -> CombatDefense.NONE,null,1,1,0,0);
    }

    private static Player player(List<Object> packets) {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof ParticlePacket particle) packets.add(particle);
                if (packet instanceof SoundEffectPacket sound)
                    packets.add(new Sound(sound.soundEvent().key().asString(),sound.volume(),sound.pitch()));
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1",0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection,new GameProfile(UUID.randomUUID(),"DrainTester"));
        player.setRespawnPoint(AT);
        connection.setPlayer(player);
        return player;
    }
    private static ShieldDrainProgram bundledProgram() throws Exception {
        var path = "/dev/astralrecord/dev2/feature/scripting/seed/bundles/"
                + "4176fecbf7d41dcf86fc83d8ed4f0f46f35623257bb367ab04bbf1bccaf89641.js";
        try (var stream = java.util.Objects.requireNonNull(CompiledShieldDrainParityTest.class.getResourceAsStream(path));
             var engine = Engine.create()) {
            byte[] bytes = stream.readAllBytes();
            var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            var entry = new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, ShieldDrainProgram.ID, digest,
                    new String(bytes, StandardCharsets.UTF_8));
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            return new SwordsmanShieldDrainPilot(engine, limits, ignored -> {})
                    .load(new ScriptBundle("shield-drain-parity", List.of(entry)));
        }
    }

}
