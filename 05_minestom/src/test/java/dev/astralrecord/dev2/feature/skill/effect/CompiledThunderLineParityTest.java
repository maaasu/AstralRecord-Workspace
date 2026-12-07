package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.ThunderLineProgram;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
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

public class CompiledThunderLineParityTest {
    private static final String JSON = """
            {"version":1,"operation":"instantClippedThunderLine",
             "tuning":{"range":8,"hitRadius":1,"maxTargets":5,"damageRatio":4,
                       "conditionChance":70,"conditionTicks":100},
             "cues":{"spacing":0.22,"impactVolume":0.55,"impactPitch":1.6}}
            """;
    private static final Pos AT = new Pos(8.5,64,8.5);

    @Test public void validatesBoundedDeclarationAndPreservesMasterResolution() throws Exception {
        var verified = ThunderLineProgram.parse(JSON);
        var bonuses = JsonParser.parseString("""
            {"range":"bad","maxTargets":2.5,"hitRadius":0.75,"conditionChance":0,"conditionTicks":3}
            """).getAsJsonObject();
        assertEquals(new ThunderLineProgram.Tuning(8,.75,5,4,70,3), verified.resolve(bonuses));
        for (var invalid : List.of(JSON+"{}", JSON.replace("\"version\":1","\"version\":1,\"version\":1"),
                JSON.replace("instantClippedThunderLine","other"), JSON.replace("\"spacing\":0.22","\"spacing\":0"),
                JSON.replace("\"maxTargets\":5","\"maxTargets\":2.5"),
                JSON.replace("\"conditionChance\":70","\"conditionChance\":0"))) {
            assertThrows(IOException.class, () -> ThunderLineProgram.parse(invalid));
        }
    }

    @Test(timeout=30_000) public void comparesInstantShapeElementShockAndSharedCrestToCurrentJava() throws Exception {
        var program = ThunderLineProgram.parse(JSON);
        for (String scenario : List.of("normal","cap","wall","range","resistance","blocked","crest","resolved")) {
            var candidate = run(program, scenario);
            assertEquals(scenario, run(null, scenario), candidate);
            var expected = switch (scenario) {
                case "normal","resistance","resolved" -> List.of("near","far");
                case "crest" -> List.of("near","far","near");
                case "cap","wall" -> List.of("near");
                case "blocked" -> List.of("far");
                default -> List.of();
            };
            assertEquals(scenario, expected, candidate.hits());
            assertEquals(scenario, scenario.equals("crest") ? 2 : expected.size(), candidate.shocks().size());
            assertEquals(scenario, 1, candidate.cues().stream().filter(Sound.class::isInstance).count());
            assertEquals(scenario, scenario.equals("crest") ? 1 : 0, candidate.crestPayments());
            if (scenario.equals("resistance")) assertEquals(80f, candidate.health().getFirst(), .001f);
        }
    }

    /** 既存の線分とMELEE/LIGHTNING・SHOCKED付与を保存する比較専用オラクル。 */
    private static void oldThunderLine(SkillEffects.Cast cast) {
        double range = cast.positive("range", 8);
        var block = SkillTargeting.blockHit(cast.instance(), cast.eye(), cast.forward().mul(range));
        Vec end = block == null ? cast.eye().add(cast.forward().mul(range)) : block.position();
        SkillVisuals.line(cast.instance(), cast.eye(), end, 0.22, Particle.ELECTRIC_SPARK);
        cast.sound(end, "entity.lightning_bolt.impact", 0.55f, 1.6f);
        for (var contact : cast.targeting().line(cast.instance(), cast.eye(), cast.forward(), cast.eye().distance(end),
                 cast.positive("hitRadius", 1), block != null).limit(cast.positiveInt("maxTargets", 5)).toList()) {
            var target = contact.entity();
            var hit = cast.strike(target, SkillDamage.Attack.MELEE, SkillDamage.Element.LIGHTNING,
                    cast.positive("damageRatio", 4));
            if (hit.damaged()) cast.condition(target, SkillConditions.Type.SHOCKED, cast.positive("conditionChance",70),
                    cast.positiveInt("conditionTicks",100),1d,SkillDamage.Attack.MELEE);
        }
    }

    private record Sound(String key, float volume, float pitch) {}
    private record Observation(List<String> hits, List<String> shocks, List<Object> cues, List<Float> health, int crestPayments) {}

    private static Observation run(ThunderLineProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        world.loadChunk(0,0).get(5,TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var cues = new ArrayList<Object>();
        var hits = new ArrayList<String>();
        var player = player(world,cues);
        var near = target(world,AT.add(0,0,3));
        var far = target(world,AT.add(0,0,5));
        var side = target(world,AT.add(2.2,0,4));
        var names = Map.of(near,"near",far,"far",side,"side");
        var chances = new ArrayList<String>();
        var payments = new AtomicInteger();
        var crest = new Resolved(JsonParser.parseString("""
                {"hitThreshold":1,"targetRange":10,"hitIntervalTicks":10,"damageRatio":0.35}
                """).getAsJsonObject(), Map.of(), Set.of(), 0, 0, Map.of());
        try {
            if (scenario.equals("wall")) world.setBlock(8,65,12,Block.STONE);
            var params = new JsonObject();
            params.addProperty("conditionChance",100);
            if (scenario.equals("cap")) params.addProperty("maxTargets",1);
            if (scenario.equals("range")) params.addProperty("range",1);
            if (scenario.equals("resolved")) {
                params.addProperty("range",6);
                params.addProperty("hitRadius",.4);
                params.addProperty("damageRatio",2.25);
                params.addProperty("conditionTicks",50);
            }
            var stats = Map.of("ATTACK",10d,"STRENGTH",0d,"ACCURACY",100d,"CRITICAL_RATE",0d);
            var resources = new SkillEffects.Resources() {
                @Override public void hit(Player source, LivingEntity target, float amount, double damage,
                                          boolean critical, boolean defeated) {
                    hits.add(names.get(target));
                }
                @Override public Map<String, Double> targetStats(LivingEntity target) {
                    if (target != near) return Map.of();
                    if (scenario.equals("resistance")) return Map.of("LIGHTNING_RESISTANCE",50d);
                    if (scenario.equals("blocked")) return Map.of("DAMAGE_REDUCTION_RATE",100d);
                    return Map.of();
                }
                @Override public void conditionApplied(Player source, LivingEntity target, SkillConditions.Type type) {
                    assertEquals(SkillConditions.Type.SHOCKED,type);
                    chances.add(names.get(target));
                }
                @Override public Resolved passive(Player owner, String id) {
                    return scenario.equals("crest") && id.equals("melee_dual_crest") ? crest : null;
                }
                @Override public boolean consume(Player owner, Map<Resource, Double> costs) {
                    payments.incrementAndGet();
                    return true;
                }
            };
            cues.clear();
            var forward = player.getPosition().direction().normalize();
            var cast = new SkillEffects.Cast(player,world,AT.asVec(),AT.asVec().add(0,player.getEyeHeight(),0),
                    forward,forward.cross(new Vec(0,1,0)).normalize(),params,stats,ignored -> {},ignored -> {},
                    () -> true,ignored -> Map.of(),new SkillTargeting(names::containsKey),Set.of(),resources,
                    0,new MagicMigrationEffects(),"SWORD",() -> true);
            if (program == null) oldThunderLine(cast);
            else assertTrue(CompiledThunderLineEffect.execute(cast,program).accepted());
            assertEquals(0,payments.get());
            for (int i=0;i<4;i++) world.scheduler().processTick();
            return new Observation(List.copyOf(hits), List.copyOf(chances), List.copyOf(cues),
                    List.of(near.getHealth(),far.getHealth(),side.getHealth()),payments.get());
        } finally {
            names.keySet().forEach(LivingEntity::remove);
            player.remove();
            manager.unregisterInstance(world);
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
        var player = new Player(connection,new GameProfile(UUID.randomUUID(),"LightningTester"));
        connection.setPlayer(player);
        player.setInstance(world,AT).get(5,TimeUnit.SECONDS);
        return player;
    }
}
