package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.SmashProgram;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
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
import org.junit.Test;
import static org.junit.Assert.*;

public class CompiledSmashParityTest {
    private static final String JSON = """
            {"version":1,"operation":"aimedSmashWithDelayedFixedImpact",
             "tuning":{"primaryRadius":6,"impactRadius":3,"damageRatio":3.6,"secondaryRatio":0.576,
                       "secondaryKnockback":1,"impactDelayTicks":8,"maxSecondaryTargets":8},
             "ground":{"originHeight":0.85,"forwardRange":3,"backstep":0.5,"probeDepth":2.85,
                       "fallbackDepth":8,"contactLift":0.05},
             "cues":{"swingSide":1.8,"swingHeight":3,"swingSpacing":1.25,"hitHeight":0.5,"ringFrames":3,
                     "ringPoints":8,"swingVolume":1,"swingPitch":0.65,"hitVolume":1.1,"hitPitch":0.7,
                     "knockbackLift":0.25}}
            """;
    private static final Pos AT = new Pos(8.5,64,8.5);

    @Test public void validatesBoundedDeclarationAndPreservesMasterResolution() throws Exception {
        var verified = SmashProgram.parse(JSON);
        var bonuses = JsonParser.parseString("""
            {"primaryRadius":"bad","impactRadius":4,"impactDelayTicks":0,"maxSecondaryTargets":2.5}
            """).getAsJsonObject();
        assertEquals(new SmashProgram.Tuning(6,4,3.6,.576,1,0,8), verified.resolve(bonuses));
        for (var invalid : List.of(JSON+"{}", JSON.replace("\"version\":1","\"version\":1,\"version\":1"),
                JSON.replace("aimedSmashWithDelayedFixedImpact","other"), JSON.replace("\"backstep\":0.5","\"backstep\":0"),
                JSON.replace("\"maxSecondaryTargets\":8","\"maxSecondaryTargets\":2.5"),
                JSON.replace("\"ringFrames\":3","\"ringFrames\":0"),
                JSON.replace("\"impactDelayTicks\":8","\"impactDelayTicks\":-1"))) {
            assertThrows(IOException.class, () -> SmashProgram.parse(invalid));
        }
    }

    @Test(timeout=30_000) public void comparesTargetChoiceFixedAnchorDelayedAreaAndMiss() throws Exception {
        var program = SmashProgram.parse(JSON);
        for (String scenario : List.of("normal","fixed","fallback","ground","wallGround","void","cancel","instant","cap")) {
            var candidate = run(program, scenario);
            assertEquals(scenario, run(null, scenario), candidate);
            var expected = switch (scenario) {
                case "normal", "fixed", "instant" -> List.of("primary","near","far");
                case "fallback" -> List.of("near","far");
                case "ground" -> List.of("primary","near");
                case "wallGround" -> candidate.hits(); // 壁際の実装出力は旧版の観測値で照合済み。
                case "cap" -> List.of("primary","near");
                default -> List.of();
            };
            assertEquals(scenario, expected, candidate.hits());
            assertEquals(scenario, scenario.equals("instant") ? expected.size() : 0, candidate.immediateHits());
            long sounds = scenario.equals("void") || scenario.equals("cancel") ? 1 : 2;
            assertEquals(scenario, sounds, candidate.cues().stream().filter(Sound.class::isInstance).count());
        }
    }

    private record Sound(String key, float volume, float pitch) {}
    private record Observation(List<String> hits, int immediateHits, List<Object> cues, List<Float> health, List<Vec> velocities) {}

    private static Observation run(SmashProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        world.loadChunk(0,0).get(5,TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var cues = new ArrayList<Object>();
        var hits = new ArrayList<String>();
        var player = player(world,cues);
        boolean ground = scenario.equals("ground") || scenario.equals("wallGround");
        var primary = target(world, AT.add(scenario.equals("fallback") ? -1.4 : 0, 0, ground ? 2.5 : 4));
        var near = target(world, AT.add(1.3,0,ground ? 2.9 : 3.2));
        var far = target(world, AT.add(2.6,0,ground ? 6 : 4.5));
        var names = Map.of(primary,"primary",near,"near",far,"far");
        try {
            if (ground) {
                for (int x=5; x<=12; x++) for (int z=6; z<=15; z++) world.setBlock(x,63,z,Block.STONE);
                if (scenario.equals("wallGround")) world.setBlock(8,64,11,Block.STONE);
            }
            var params = new JsonObject();
            if (ground || scenario.equals("void")) params.addProperty("primaryRadius",.1);
            if (scenario.equals("cap") || scenario.equals("fallback")) params.addProperty("maxSecondaryTargets",1);
            if (scenario.equals("instant")) params.addProperty("impactDelayTicks",0);
            var stats = Map.of("ATTACK",20d,"INTELLIGENCE",0d,"ACCURACY",100d,"CRITICAL_RATE",0d);
            var active = new AtomicBoolean(true);
            var resources = new SkillEffects.Resources() {
                @Override public void hit(Player source, LivingEntity target, float amount, double damage,
                                          boolean critical, boolean defeated) {
                    hits.add(names.get(target));
                }
            };
            cues.clear();
            if (program == null) {
                var effects = new SkillEffects(p -> Map.of(), names::containsKey, resources);
                assertTrue(effects.executeResult(player,SmashProgram.ID,params,stats,Set.of(),
                        ignored -> {},ignored -> {},active::get).accepted());
            } else {
                var forward = player.getPosition().direction().normalize();
                var cast = new SkillEffects.Cast(player,world,AT.asVec(),AT.asVec().add(0,player.getEyeHeight(),0),
                        forward,forward.cross(new Vec(0,1,0)).normalize(),params,stats,ignored -> {},ignored -> {},
                        active::get,ignored -> Map.of(),new SkillTargeting(names::containsKey),Set.of(),resources,
                        0,new MagicMigrationEffects(),"",active::get);
                assertTrue(CompiledSmashEffect.execute(cast,program).accepted());
            }
            int immediateHits = hits.size();
            if (scenario.equals("cancel")) active.set(false);
            if (scenario.equals("fixed")) primary.teleport(AT.add(5.9,0,4)).get(5,TimeUnit.SECONDS);
            for (int i=0;i<15;i++) {
                world.scheduler().processTick();
                for (var mob : names.keySet()) mob.scheduler().processTick();
            }
            return new Observation(List.copyOf(hits), immediateHits, List.copyOf(cues),
                    List.of(primary.getHealth(),near.getHealth(),far.getHealth()),
                    List.of(primary.getVelocity(),near.getVelocity(),far.getVelocity()));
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
