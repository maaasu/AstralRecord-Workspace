package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.TrinityEdgeProgram;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.scripting.SwordmasterTrinityEdgePilot;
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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.InstanceContainer;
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

public class CompiledTrinityEdgeParityTest {
    private static final String JSON = """
            {"version":1,"operation":"instantCompoundMeleeCone","tuning":{"range":5.5,"angle":80,"maxTargets":6,"damageRatio":1.6,"conditionBonusRatio":0.2},"damage":{"first":"FIRE","second":"ICE","third":"LIGHTNING"},"conditions":{"first":"BURNING","second":"CHILLED","third":"SHOCKED"},"slashes":{"lower":{"y":-0.35,"scale":1,"particle":"FLAME","rising":true},"middle":{"y":0,"scale":0.85,"particle":"SNOWFLAKE","rising":false},"upper":{"y":0.35,"scale":0.7,"particle":"ELECTRIC_SPARK","rising":true}},"ring":{"radius":1.2,"points":20},"sound":{"volume":0.8,"pitch":1.5}}
            """;
    private static final Pos AT = new Pos(8.5,64,8.5);
    private static final List<SkillConditions.Type> STATES = List.of(SkillConditions.Type.BURNING,
            SkillConditions.Type.CHILLED, SkillConditions.Type.SHOCKED);

    @Test public void validatesPlanAndUsesMasterBeforeTheLegacyFallback() throws Exception {
        var parsed = TrinityEdgeProgram.parse(JSON);
        assertEquals(List.of(TrinityEdgeProgram.Element.FIRE, TrinityEdgeProgram.Element.ICE,
                TrinityEdgeProgram.Element.LIGHTNING), parsed.damage());
        assertEquals(List.of(true, false, true), parsed.slashes().stream().map(TrinityEdgeProgram.Slash::rising).toList());
        var params = JsonParser.parseString("""
            {"range":9,"angle":30,"maxTargets":2.5,"damageRatio":2.25,"conditionBonusRatio":0}
            """).getAsJsonObject();
        assertEquals(new TrinityEdgeProgram.Tuning(9,30,6,2.25,.2), parsed.resolve(params));
        for (var invalid : List.of(JSON + "{}", JSON.replace("\"version\":1", "\"version\":1,\"version\":1"),
                JSON.replace("\"third\":\"LIGHTNING\"", "\"third\":\"ICE\""),
                JSON.replace("\"second\":\"CHILLED\"", "\"second\":\"FROZEN\""),
                JSON.replace("\"rising\":false", "\"rising\":0"),
                JSON.replace("\"scale\":0.85", "\"scale\":0"))) {
            assertThrows(IOException.class, () -> TrinityEdgeProgram.parse(invalid));
        }
    }

    @Test(timeout=30_000) public void matchesLegacyTargetsStatesCuesAndCrest() throws Exception {
        var program = bundledProgram();
        for (var scenario : List.of("plain","one","two","three","cap","wall","narrow","resolved","immune",
                "crest","cancelled","unheld","noTarget")) {
            var actual = run(program, scenario);
            assertEquals(scenario, run(null, scenario), actual);
            var expected = switch (scenario) {
                case "cap", "wall" -> List.of("near");
                case "immune" -> List.of("side");
                case "crest" -> List.of("near","side","near");
                case "cancelled", "noTarget", "narrow" -> List.of();
                default -> List.of("near","side");
            };
            assertEquals(scenario, expected, actual.hits().stream().map(Hit::target).toList());
            assertEquals(scenario, !scenario.equals("cancelled"), actual.accepted());
            assertEquals(scenario, scenario.equals("crest") ? 1 : 0, actual.payments());
            assertEquals(scenario, scenario.equals("cancelled") ? 0 : 1,
                    actual.cues().stream().filter(Sound.class::isInstance).count());
            assertEquals(scenario, scenario.equals("cancelled") ? 0 : 75 + switch (scenario) {
                case "one","two","three","immune" -> 20;
                case "crest" -> 0;
                default -> 0;
            }, actual.cues().stream().filter(ParticlePacket.class::isInstance).count());
        }
        double plain = run(program,"plain").hits().getFirst().damage();
        double one = run(program,"one").hits().getFirst().damage();
        double two = run(program,"two").hits().getFirst().damage();
        double three = run(program,"three").hits().getFirst().damage();
        assertTrue(plain < one && one < two && two < three);
    }

    private record Sound(String key, float volume, float pitch) {}
    private record Hit(String target, float applied, double damage) {}
    private record Observation(boolean accepted, List<Hit> hits, List<SkillConditions.Type> preserved,
                               List<Object> cues, List<Float> health, int payments) {}

    private static Observation run(TrinityEdgeProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        world.loadChunk(0,0).get(5,TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var cues = new ArrayList<Object>();
        var hits = new ArrayList<Hit>();
        var player = player(world,cues);
        player.setHealth(20);
        var near = target(world,AT.add(0,0,2.5));
        var side = target(world,AT.add(1.1,0,4));
        var outside = target(world,AT.add(4,0,1));
        var names = Map.of(near,"near",side,"side",outside,"outside");
        var payments = new AtomicInteger();
        var crest = new Resolved(JsonParser.parseString("""
                {"hitThreshold":1,"targetRange":10,"hitIntervalTicks":10,"damageRatio":0.35}
                """).getAsJsonObject(), Map.of(), Set.of(), 0, 0, Map.of());
        try {
            if (scenario.equals("wall")) world.setBlock(9,65,12,Block.STONE);
            var params = new JsonObject();
            if (scenario.equals("cap")) params.addProperty("maxTargets",1);
            if (scenario.equals("narrow")) params.addProperty("angle",15);
            if (scenario.equals("noTarget")) params.addProperty("range",1);
            if (scenario.equals("resolved")) {
                params.addProperty("damageRatio",2.25);
                params.addProperty("range",6);
                params.addProperty("maxTargets",2);
                params.addProperty("conditionBonusRatio",.35);
            }
            var resources = new SkillEffects.Resources() {
                @Override public void hit(Player source, LivingEntity target, float amount, double damage,
                                          boolean critical, boolean defeated) {
                    hits.add(new Hit(names.get(target), amount, damage));
                }
                @Override public Map<String, Double> targetStats(LivingEntity target) {
                    if (target != near) return Map.of();
                    if (scenario.equals("immune")) return Map.of("DAMAGE_REDUCTION_RATE",100d);
                    if (scenario.equals("resolved")) return Map.of("FIRE_RESISTANCE", 60d, "ICE_RESISTANCE", 20d);
                    return Map.of();
                }
                @Override public Resolved passive(Player owner, String id) {
                    return scenario.equals("crest") && id.equals("melee_dual_crest") ? crest : null;
                }
                @Override public boolean consume(Player owner, Map<Resource, Double> costs) {
                    payments.incrementAndGet();
                    return true;
                }
            };
            var forward = player.getPosition().direction().normalize();
            var stats = Map.of("ATTACK",10d,"STRENGTH",0d,"ACCURACY",100d,"CRITICAL_RATE",0d);
            var targeting = new SkillTargeting(names::containsKey);
            BooleanSupplier active = () -> !scenario.equals("cancelled");
            var cast = new SkillEffects.Cast(player,world,AT.asVec(),AT.asVec().add(0,player.getEyeHeight(),0),
                    forward,forward.cross(new Vec(0,1,0)).normalize(),params,stats,ignored -> {},ignored -> {},
                    active,ignored -> Map.of(),targeting,Set.of(),resources,
                    0,new MagicMigrationEffects(),"SWORD",() -> !scenario.equals("unheld"));
            int stateCount = switch (scenario) {
                case "one","immune" -> 1;
                case "two" -> 2;
                case "three" -> 3;
                default -> 0;
            };
            for (var type : STATES.subList(0,stateCount)) {
                assertTrue(type.name(), cast.condition(near, type, 100, 100, 1, SkillDamage.Attack.MELEE));
            }
            cues.clear();
            var outcome = program == null
                    ? cast.present() ? oldTrinityEdge(cast) : SkillEffects.Execution.FAILED
                    : CompiledTrinityEdgeEffect.execute(cast,program);
            var actualCues = List.copyOf(cues);
            var preserved = STATES.stream().filter(type -> cast.hasCondition(near,type)).toList();
            assertEquals(STATES.subList(0,stateCount), preserved);
            assertEquals(0,payments.get());
            if (scenario.equals("crest")) for (int i=0;i<4;i++) world.scheduler().processTick();
            return new Observation(outcome.accepted(), List.copyOf(hits), preserved, actualCues,
                    List.of(near.getHealth(),side.getHealth(),outside.getHealth()),payments.get());
        } finally {
            names.keySet().forEach(target -> { SkillConditions.clear(target); target.remove(); });
            player.remove();
            manager.unregisterInstance(world);
        }
    }

    /** 切替後も旧Javaとの挙動比較を行うための試験専用オラクル。 */
    private static SkillEffects.Execution oldTrinityEdge(SkillEffects.Cast cast) {
        double range = cast.positive("range", 5.5);
        oldSlash(cast, cast.eye().add(0, -0.35, 0), range, Particle.FLAME, true);
        oldSlash(cast, cast.eye(), range * 0.85, Particle.SNOWFLAKE, false);
        oldSlash(cast, cast.eye().add(0, 0.35, 0), range * 0.7, Particle.ELECTRIC_SPARK, true);
        for (var target : cast.targeting().cone(cast.instance(), cast.feet(), cast.eye(), cast.forward(),
                range, cast.positive("angle", 80), cast.positiveInt("maxTargets", 6))) {
            int count = 0;
            for (var type : STATES) if (cast.hasCondition(target,type)) count++;
            double ratio = cast.positive("damageRatio", 1.6) * (1 + count * cast.positive("conditionBonusRatio", 0.2));
            cast.strike(target, SkillDamage.Attack.MELEE, Map.of(SkillDamage.Element.FIRE, ratio,
                    SkillDamage.Element.ICE, ratio, SkillDamage.Element.LIGHTNING, ratio));
            if (count > 0) SkillVisuals.ring(cast.instance(), SkillTargeting.center(target), 1.2,20,Particle.END_ROD);
        }
        cast.sound(cast.eye(), "block.respawn_anchor.deplete", 0.8f,1.5f);
        return SkillEffects.Execution.ACCEPTED;
    }

    private static void oldSlash(SkillEffects.Cast cast, Vec center, double radius, Particle particle, boolean rising) {
        Vec horizontal = cast.forward().withY(0);
        horizontal = horizontal.lengthSquared() < 1.0e-8 ? new Vec(0,0,1) : horizontal.normalize();
        for (int i=0;i<=24;i++) {
            double step = i / 24d;
            Vec arm = horizontal.rotateAroundY(Math.toRadians(-45 + 90 * step)).mul(radius);
            SkillVisuals.point(cast.instance(), center.add(arm).add(0,(step - 0.5) * (rising ? 0.9 : -0.9),0),particle);
        }
    }

    private static LivingEntity target(InstanceContainer world, Pos at) throws Exception {
        var mob = new LivingEntity(EntityType.ZOMBIE);
        mob.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
        mob.setHealth(100);
        mob.setInstance(world,at).get(5,TimeUnit.SECONDS);
        return mob;
    }

    private static Player player(InstanceContainer world,List<Object> cues) throws Exception {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof ParticlePacket particle) cues.add(particle);
                if (packet instanceof SoundEffectPacket sound)
                    cues.add(new Sound(sound.soundEvent().key().asString(),sound.volume(),sound.pitch()));
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1",0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection,new GameProfile(UUID.randomUUID(),"TrinityTester"));
        connection.setPlayer(player);
        player.setInstance(world,AT).get(5,TimeUnit.SECONDS);
        return player;
    }
    private static TrinityEdgeProgram bundledProgram() throws Exception {
        var path = "/dev/astralrecord/dev2/feature/scripting/seed/bundles/"
                + "372fea7358107a5cec6b76a1d01dc623ca550e999d639906cb21d4b0b438df82.js";
        try (var stream = java.util.Objects.requireNonNull(CompiledTrinityEdgeParityTest.class.getResourceAsStream(path));
             var engine = Engine.create()) {
            byte[] bytes = stream.readAllBytes();
            var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            var entry = new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, TrinityEdgeProgram.ID, digest,
                    new String(bytes, StandardCharsets.UTF_8));
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            return new SwordmasterTrinityEdgePilot(engine, limits, ignored -> {})
                    .load(new ScriptBundle("trinity-edge-parity", List.of(entry)));
        }
    }

}
