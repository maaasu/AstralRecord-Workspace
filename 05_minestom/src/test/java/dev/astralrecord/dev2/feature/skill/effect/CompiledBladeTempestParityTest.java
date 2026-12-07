package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.feature.scripting.BladeTempestProgram;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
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

public final class CompiledBladeTempestParityTest {
    private static final String JSON = """
            {"version":1,"operation":"followingRotatingMeleePulses","hit":{"radius":"radius","limit":"maxTargets","damage":"damageRatio"},"cadence":{"count":"hitCount","interval":"intervalTicks"},"motion":{"centerHeight":0.8,"quarterTurns":1,"riseOn":"even"},"cues":{"sweepPoints":24,"criticalRadius":0.7,"criticalPoints":12},"slash":{"bands":2,"segments":12,"halfAngle":65,"bandHeight":0.14,"rise":1.1,"volume":0.8,"risingPitch":1.4,"flatPitch":0.9}}
            """;
    private static final Pos AT = new Pos(5.5,64,5.5);

    @Test public void resolvesMasterAndRejectsUnrecognisedOrUnboundedPresentation() throws Exception {
        var program = BladeTempestProgram.parse(JSON);
        var resolved = program.resolve(JsonParser.parseString("""
            {"radius":2.25,"damageRatio":1.7,"maxTargets":2,"hitCount":3,"intervalTicks":6}
            """).getAsJsonObject());
        assertEquals(2.25,resolved.radius(),0);
        assertEquals(1.7,resolved.damage(),0);
        assertEquals(2,resolved.limit());
        assertEquals(3,resolved.count());
        assertEquals(6,resolved.interval());
        assertTrue(resolved.motion().rising(0));
        assertFalse(resolved.motion().rising(1));
        var fallback = program.resolve(JsonParser.parseString("""
            {"radius":"2.25","damageRatio":0,"maxTargets":1.5,"hitCount":0,"intervalTicks":-5}
            """).getAsJsonObject());
        assertEquals(4,fallback.radius(),0);
        assertEquals(1.5,fallback.damage(),0);
        assertEquals(6,fallback.limit());
        assertEquals(4,fallback.count());
        assertEquals(4,fallback.interval());
        for (var invalid : List.of(JSON+"{}",JSON.replace("\"version\":1","\"version\":1,\"version\":1"),
                JSON.replace("\"quarterTurns\":1","\"quarterTurns\":1.5"),
                JSON.replace("\"even\"","\"unknown\""),JSON.replace("\"criticalPoints\":12","\"criticalPoints\":100"))) {
            assertThrows(IOException.class,() -> BladeTempestProgram.parse(invalid));
        }
    }

    @Test(timeout=30_000) public void comparesEveryPulseToLegacyIncludingRotationShieldAndLeaving() throws Exception {
        var program = BladeTempestProgram.parse(JSON);
        for (var mode : List.of("normal","move","turn","mobMoves","critical","shieldCrit","immune","wall",
                "cap","master","pin","cancel","worldExit","inactive","unheld")) {
            var actual = run(program,mode);
            assertEquals(mode,run(null,mode),actual);
            var expectedWaves = switch (mode) {
                case "inactive" -> List.of();
                case "cancel","worldExit" -> List.of(1);
                case "master" -> List.of(1,4);
                default -> List.of(1,5,9,13);
            };
            List<Frame> waves = actual.frames().stream()
                    .filter(frame -> frame.packets().stream().anyMatch(Sound.class::isInstance)).toList();
            assertEquals(mode,expectedWaves,waves.stream().map(Frame::tick).toList());
            for (int i=0;i<waves.size();i++) {
                var frame = waves.get(i);
                var sound = frame.packets().stream().filter(Sound.class::isInstance).map(Sound.class::cast).findFirst().orElseThrow();
                assertEquals(mode,new Sound("minecraft:entity.player.attack.sweep",.8f,i % 2 == 0 ? 1.4f : .9f),sound);
            }
            List<String> expectedTargets = switch (mode) {
                case "move" -> List.of("near","east","east","east");
                case "mobMoves","cancel","worldExit" -> List.of("near");
                case "master" -> List.of("near","near");
                case "immune","wall","inactive" -> List.of();
                default -> List.of("near","near","near","near");
            };
            assertEquals(mode,expectedTargets,actual.hits().stream().map(Hit::target).toList());
            boolean rejected = mode.equals("inactive");
            assertEquals(mode,rejected ? SkillCasting.Result.FAILED : SkillCasting.Result.ACCEPTED,actual.cast());
            assertEquals(mode,rejected ? 40 : 10,actual.energy(),0);
            assertEquals(mode,rejected ? 0 : 180,actual.cooldown());
            long critParticles = actual.frames().stream().flatMap(frame -> frame.packets().stream())
                    .filter(x -> x instanceof ParticlePacket p && p.particle().equals(Particle.CRIT)).count();
            assertEquals(mode,Set.of("critical","shieldCrit").contains(mode) ? 48 : 0,critParticles);
            if (mode.equals("critical")) assertEquals(10,actual.nearHp(),.001);
            if (mode.equals("shieldCrit")) {
                assertEquals(0,actual.hits().getFirst().finalDamage(),0);
                assertEquals(40,actual.nearHp(),.001);
            }
            if (mode.equals("normal") || mode.equals("pin")) assertEquals(40,actual.nearHp(),.001);
        }
    }

    private record Hit(String target, int tick, float amount, double finalDamage, boolean critical) {}
    private record Sound(String key, float volume, float pitch) {}
    private record Frame(int tick,List<Object> packets) {}
    private record Observation(SkillCasting.Result cast,double energy,long cooldown,float nearHp,float eastHp,
                               List<Hit> hits,List<Frame> frames) {}

    private static Observation run(BladeTempestProgram program,String mode) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var elsewhere = manager.createInstanceContainer();
        world.loadChunk(0,0).get(5,TimeUnit.SECONDS);
        elsewhere.loadChunk(0,0).get(5,TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        elsewhere.enableAutoChunkLoad(false);
        var wire = new ArrayList<Object>();
        var hits = new ArrayList<Hit>();
        var source = player(world,AT,null,"TempestTester");
        var observer = player(world,AT.add(2,0,0),wire,"TempestView");
        var nearAt = AT.add(0,0,2.2);
        var eastAt = AT.add(8,0,0);
        var secondAt = AT.add(0,0,3.2);
        var near = mob(source,nearAt,mode.equals("shieldCrit") ? 30 : 0);
        var east = mob(source,eastAt,0);
        var second = mob(source,secondAt,0);
        near.setInstance(world,nearAt).get(5,TimeUnit.SECONDS);
        east.setInstance(world,eastAt).get(5,TimeUnit.SECONDS);
        second.setInstance(world,secondAt).get(5,TimeUnit.SECONDS);
        var names = Map.of(near,"near",east,"east",second,"second");
        var active = new AtomicBoolean(!mode.equals("inactive"));
        var clock = new AtomicInteger();
        var params = new JsonObject();
        if (mode.equals("master")) {
            params.addProperty("radius",3);
            params.addProperty("damageRatio",1.25);
            params.addProperty("hitCount",2);
            params.addProperty("intervalTicks",3);
        }
        if (mode.equals("cap")) params.addProperty("maxTargets",1);
        if (mode.equals("wall")) for (int y=64;y<=66;y++) world.setBlock(5,y,7,Block.STONE);
        var stats = Map.of("ATTACK",10d,"STRENGTH",0d,"ACCURACY",100d,"CRITICAL_RATE",
                Set.of("critical","shieldCrit","immune").contains(mode) ? 100d : 0d,"MAX_ENERGY",40d);
        var casting = new SkillCasting();
        casting.tick(source,stats,null);
        try {
            var resources = new SkillEffects.Resources() {
                @Override public Map<String,Double> targetStats(LivingEntity target) {
                    return mode.equals("immune") ? Map.of("DAMAGE_REDUCTION_RATE",100d) : Map.of();
                }
                @Override public void hit(Player owner,LivingEntity target,float amount,double finalDamage,
                                          boolean critical,boolean defeated) {
                    hits.add(new Hit(names.get(target),clock.get(),amount,finalDamage,critical));
                    if (mode.equals("pin") && hits.size() == 1) {
                        params.addProperty("hitCount",1);
                        params.addProperty("intervalTicks",25);
                        params.addProperty("damageRatio",5);
                    }
                }
            };
            var cast = new SkillEffects.Cast(source,world,AT.asVec(),AT.asVec().add(0,1.62,0),
                    new Vec(0,0,1),new Vec(1,0,0),params,stats,ignored -> {},ignored -> {},
                    active::get,ignored -> Map.of(),new SkillTargeting(victim -> names.containsKey(victim)
                    && (victim != second || mode.equals("cap"))),Set.of(),resources,1,new MagicMigrationEffects(),
                    "SWORD",() -> !mode.equals("unheld"));
            var definition = new SkillDefinition(JsonParser.parseString("""
                {"id":"swordmaster_blade_tempest","implementationId":"swordmaster_blade_tempest"}
                """).getAsJsonObject());
            var resolved = new Resolved(params,Map.of(),Set.of(),0,180,Map.of(Resource.ENERGY,30d));
            wire.clear();
            var result = casting.start(source,definition,resolved,stats,() -> true,
                    () -> program == null ? oldBladeTempest(cast) : CompiledBladeTempestEffect.execute(cast,program),
                    ignored -> {});
            assertTrue("発動時点ではなく次tickに初段",wire.isEmpty());
            var frames = new ArrayList<Frame>();
            for (int tick=1;tick<=16;tick++) {
                clock.set(tick);
                if (tick == 2 && mode.equals("move")) source.refreshPosition(AT.add(6,0,0).withView(90,0));
                if (tick == 2 && mode.equals("turn")) source.refreshPosition(AT.withView(140,-20));
                if (tick == 2 && mode.equals("mobMoves")) near.refreshPosition(nearAt.add(4,0,0));
                if (tick == 2 && mode.equals("cancel")) active.set(false);
                if (tick == 7 && mode.equals("cancel")) active.set(true);
                if (tick == 2 && mode.equals("worldExit")) source.setInstance(elsewhere,AT).get(5,TimeUnit.SECONDS);
                if (tick == 7 && mode.equals("worldExit")) source.setInstance(world,AT).get(5,TimeUnit.SECONDS);
                world.scheduler().processTick();
                frames.add(new Frame(tick,List.copyOf(wire)));
                wire.clear();
            }
            return new Observation(result,casting.vitals().energy(),casting.remaining(BladeTempestProgram.ID),
                    near.currentHealth(),east.currentHealth(),List.copyOf(hits),List.copyOf(frames));
        } finally {
            names.keySet().forEach(LivingEntity::remove);
            observer.remove();
            source.remove();
            manager.unregisterInstance(world);
            manager.unregisterInstance(elsewhere);
        }
    }

    /** 正規登録を切り替えた後にも利用する比較オラクル。 */
    private static SkillEffects.Execution oldBladeTempest(SkillEffects.Cast cast) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        double radius = cast.positive("radius",4);
        double ratio = cast.positive("damageRatio",1.5);
        int max = cast.positiveInt("maxTargets",6);
        int hits = cast.positiveInt("hitCount",4);
        int interval = cast.positiveInt("intervalTicks",4);
        cast.repeat(hits,interval,frame -> {
            var position = cast.player().getPosition();
            Vec center = position.asVec().add(0,.8,0);
            SkillVisuals.ring(cast.instance(),center,radius,24,Particle.SWEEP_ATTACK);
            Vec direction = position.direction().rotateAroundY(frame * Math.PI / 2);
            Vec flat = direction.withY(0);
            Vec forward = flat.lengthSquared() > 1.0e-8 ? flat.normalize() : new Vec(0,0,1);
            Vec right = new Vec(-forward.z(),0,forward.x());
            boolean rising = frame % 2 == 0;
            for (int band=0;band<2;band++) for (int sample=0;sample<=12;sample++) {
                double angle = Math.toRadians(-65 + sample * 130.0 / 12);
                Vec offset = forward.mul(Math.cos(angle) * radius).add(right.mul(Math.sin(angle) * radius));
                SkillVisuals.point(cast.instance(),center.add(offset)
                        .add(0,band * .14 + (rising ? Math.sin(angle) * 1.1 : 0),0),Particle.PORTAL);
            }
            cast.sound(center,"entity.player.attack.sweep",.8f,rising ? 1.4f : .9f);
            for (var target : cast.targeting().sphere(cast.instance(),center,radius,max)) {
                if (cast.strike(target,SkillDamage.Attack.MELEE,SkillDamage.Element.NONE,ratio).critical()) {
                    SkillVisuals.ring(cast.instance(),SkillTargeting.center(target),.7,12,Particle.CRIT);
                }
            }
        });
        return SkillEffects.Execution.ACCEPTED;
    }

    private static CombatMob mob(Player source,Pos at,int shield) {
        var spec = JsonParser.parseString("""
            {"id":"target","category":"BOSS","entityType":"ZOMBIE","name":"Target","level":1,
             "baseStats":[{"status":"MAX_HEALTH","value":100},{"status":"MAX_SHIELD","value":%d}]}
            """.formatted(shield)).getAsJsonObject();
        return CombatMob.challenge(spec,1,at,p -> p == source,ignored -> CombatDefense.NONE,null,1,1,0,0);
    }

    private static Player player(InstanceContainer world,Pos at,List<Object> packets,String name) throws Exception {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packets == null) return;
                if (packet instanceof ParticlePacket particle) packets.add(particle);
                if (packet instanceof SoundEffectPacket sound)
                    packets.add(new Sound(sound.soundEvent().key().asString(),sound.volume(),sound.pitch()));
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1",0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection,new GameProfile(UUID.randomUUID(),name));
        player.setRespawnPoint(at);
        connection.setPlayer(player);
        player.setInstance(world,at).get(5,TimeUnit.SECONDS);
        player.setHealth(20);
        return player;
    }
}
