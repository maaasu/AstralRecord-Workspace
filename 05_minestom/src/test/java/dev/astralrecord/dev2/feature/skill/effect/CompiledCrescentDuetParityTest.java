package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.feature.scripting.CrescentDuetProgram;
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

public final class CompiledCrescentDuetParityTest {
    private static final String JSON = """
            {"version":1,"operation":"twoLiveAimSlashes","hit":{"range":"range","angle":"angle","limit":"maxTargets","damage":"damageRatio"},"first":{"delayTicks":1,"particle":"PORTAL","rise":0,"pitch":0.9},"follow":{"interval":"intervalTicks","multiplier":"criticalMultiplier","condition":"anyFirstStrikeCritical","normal":{"particle":"PORTAL","rise":1.1,"pitch":1.4},"empowered":{"particle":"CRIT","rise":1.1,"pitch":1.4}},"shape":{"bands":2,"segments":12,"halfAngle":65,"bandHeight":0.14,"volume":0.8}}
            """;
    private static final Pos AT = new Pos(8.5, 64, 8.5);

    @Test public void validatesBranchesAndUsesResolvedMasterParameters() throws Exception {
        var program = CrescentDuetProgram.parse(JSON);
        var p = program.resolve(JsonParser.parseString("""
            {"range":4.2,"angle":50,"maxTargets":2,"damageRatio":2.6,
             "intervalTicks":6,"criticalMultiplier":1.9}
            """).getAsJsonObject());
        assertEquals(4.2,p.range(),0);
        assertEquals(50,p.angle(),0);
        assertEquals(2,p.limit());
        assertEquals(2.6,p.damage(),0);
        assertEquals(1,p.firstDelay());
        assertEquals(6,p.interval());
        assertEquals(1.9,p.multiplier(),0);
        assertEquals(CrescentDuetProgram.Particle.CRIT,p.empowered().particle());
        var legacy = program.resolve(JsonParser.parseString("""
            {"maxTargets":1.25,"intervalTicks":0,"criticalMultiplier":"no"}
            """).getAsJsonObject());
        assertEquals(5,legacy.limit());
        assertEquals(4,legacy.interval());
        assertEquals(1.6,legacy.multiplier(),0);
        for (var invalid : List.of(JSON+"{}",JSON.replace("\"version\":1","\"version\":1,\"version\":1"),
                JSON.replace("\"delayTicks\":1","\"delayTicks\":0"),
                JSON.replace("\"CRIT\"","\"FIRE\""),
                JSON.replace("\"anyFirstStrikeCritical\"","\"always\""))) {
            assertThrows(IOException.class,() -> CrescentDuetProgram.parse(invalid));
        }
    }

    @Test(timeout=30_000) public void matchesActualWavesFacingCriticalShieldAndCancellation() throws Exception {
        var program = CrescentDuetProgram.parse(JSON);
        for (var mode : List.of("plain","critical","shieldCrit","immuneFirst","turn","missThenCrit","firstTurn",
                "wall","cancelFirst","cancelSecond","inactive","pin","master","cap","unheld")) {
            var actual = run(program, mode);
            assertEquals(mode, run(null, mode), actual);
            List<String> ids = switch (mode) {
                case "plain","critical","shieldCrit","pin","master","unheld","cap" -> List.of("north","north");
                case "turn" -> List.of("north","west");
                case "missThenCrit","immuneFirst" -> List.of("west");
                case "firstTurn" -> List.of("west","west");
                case "cancelSecond" -> List.of("north");
                default -> List.of();
            };
            assertEquals(mode, ids, actual.hits().stream().map(Hit::target).toList());
            boolean rejected = mode.equals("inactive");
            assertEquals(mode, rejected ? SkillCasting.Result.FAILED : SkillCasting.Result.ACCEPTED, actual.casting());
            assertEquals(mode, rejected ? 40 : 18, actual.energy(), 0);
            assertEquals(mode, rejected ? 0 : 100, actual.cooldown());
            List<Integer> waves = switch (mode) {
                case "inactive","cancelFirst" -> List.of();
                case "cancelSecond" -> List.of(1);
                case "master" -> List.of(1,7);
                default -> List.of(1,5);
            };
            assertEquals(mode,waves,actual.frames().stream().filter(frame -> frame.packets().stream()
                    .anyMatch(Sound.class::isInstance)).map(Frame::tick).toList());
            long critCues = actual.frames().stream().flatMap(frame -> frame.packets().stream())
                    .filter(packet -> packet instanceof ParticlePacket p && p.particle().equals(Particle.CRIT)).count();
            assertEquals(mode,Set.of("critical","shieldCrit").contains(mode) ? 26 : 0,critCues);
            if (mode.equals("critical")) assertEquals(22,actual.northHp(),.001);
            if (mode.equals("plain") || mode.equals("pin")) assertEquals(60,actual.northHp(),.001);
            if (mode.equals("shieldCrit")) {
                assertEquals(0,actual.hits().getFirst().finalDamage(),0);
                assertEquals(52,actual.northHp(),.001);
            }
            if (Set.of("missThenCrit","immuneFirst").contains(mode)) assertEquals(70,actual.westHp(),.001);
        }
    }

    private record Hit(String target, int tick, float amount, double finalDamage, boolean critical) {}
    private record Sound(String key, float volume, float pitch) {}
    private record Frame(int tick, List<Object> packets) {}
    private record Observation(SkillCasting.Result casting, double energy, long cooldown,
                               List<Hit> hits, List<Frame> frames, float northHp, float westHp) {}

    private static Observation run(CrescentDuetProgram program,String mode) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        world.loadChunk(0,0).get(5,TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var wire = new ArrayList<Object>();
        var hits = new ArrayList<Hit>();
        var player = player(wire);
        player.setInstance(world, AT).get(5,TimeUnit.SECONDS);
        player.setHealth(20);
        var northAt = AT.add(0,0,3);
        var westAt = AT.add(-3,0,0);
        var secondAt = AT.add(0,0,4);
        var north = mob(player,northAt,mode.equals("shieldCrit") ? 30 : 0);
        var west = mob(player,westAt,0);
        var second = mob(player,secondAt,0);
        north.setInstance(world,northAt).get(5,TimeUnit.SECONDS);
        west.setInstance(world,westAt).get(5,TimeUnit.SECONDS);
        second.setInstance(world,secondAt).get(5,TimeUnit.SECONDS);
        var names = Map.of(north,"north",west,"west",second,"second");
        var active = new AtomicBoolean(!mode.equals("inactive"));
        var clock = new AtomicInteger();
        var params = new JsonObject();
        if (mode.equals("master")) {
            params.addProperty("intervalTicks",6);
            params.addProperty("damageRatio",1.5);
        }
        if (mode.equals("cap")) params.addProperty("maxTargets",1);
        if (mode.equals("wall")) for (int y=64; y<=66; y++) world.setBlock(8,y,10,Block.STONE);
        var stats = Map.of("ATTACK",10d,"STRENGTH",0d,"ACCURACY",100d,"CRITICAL_RATE",
                Set.of("critical","shieldCrit","immuneFirst","missThenCrit").contains(mode) ? 100d : 0d,
                "MAX_ENERGY",40d);
        var casting = new SkillCasting();
        casting.tick(player,stats,null);
        try {
            var resources = new SkillEffects.Resources() {
                @Override public Map<String,Double> targetStats(LivingEntity target) {
                    return mode.equals("immuneFirst") && target == north ? Map.of("DAMAGE_REDUCTION_RATE",100d) : Map.of();
                }
                @Override public void hit(Player source, LivingEntity target, float amount,
                                          double finalDamage, boolean critical, boolean defeated) {
                    hits.add(new Hit(names.get(target),clock.get(),amount,finalDamage,critical));
                    if (mode.equals("pin") && hits.size() == 1) {
                        params.addProperty("damageRatio",10);
                        params.addProperty("intervalTicks",25);
                    }
                }
            };
            var cast = new SkillEffects.Cast(player,world,AT.asVec(),AT.asVec().add(0,1.62,0),
                    new Vec(0,0,1),new Vec(1,0,0),params,stats,ignored -> {},ignored -> {},
                    active::get,ignored -> Map.of(),new SkillTargeting(victim -> names.containsKey(victim)
                    && (victim != second || mode.equals("cap"))),Set.of(),resources,1,new MagicMigrationEffects(),
                    "SWORD",() -> !mode.equals("unheld"));
            var definition = new SkillDefinition(JsonParser.parseString("""
                {"id":"swordmaster_crescent_duet","implementationId":"swordmaster_crescent_duet"}
                """).getAsJsonObject());
            var resolved = new Resolved(params,Map.of(),Set.of(),0,100,Map.of(Resource.ENERGY,22d));
            wire.clear();
            var result = casting.start(player,definition,resolved,stats,() -> true,
                    () -> program == null ? oldCrescentDuet(cast) : CompiledCrescentDuetEffect.execute(cast,program),
                    ignored -> {});
            assertTrue(wire.isEmpty());
            var frames = new ArrayList<Frame>();
            for (int tick=1;tick<=10;tick++) {
                clock.set(tick);
                if (tick == 1 && mode.equals("cancelFirst") || tick == 2 && mode.equals("cancelSecond")) active.set(false);
                if (tick == 1 && mode.equals("firstTurn")) player.refreshPosition(AT.add(.2,0,0).withView(90,0));
                if (tick == 1 && mode.equals("missThenCrit")) player.refreshPosition(AT.withView(180,0));
                if (tick == 2 && Set.of("turn","missThenCrit","immuneFirst").contains(mode)) {
                    player.refreshPosition(AT.add(.2,0,0).withView(90,0));
                }
                world.scheduler().processTick();
                frames.add(new Frame(tick,List.copyOf(wire)));
                wire.clear();
            }
            return new Observation(result,casting.vitals().energy(),casting.remaining(CrescentDuetProgram.ID),
                    List.copyOf(hits),List.copyOf(frames),north.currentHealth(),west.currentHealth());
        } finally {
            names.keySet().forEach(LivingEntity::remove);
            player.remove();
            manager.unregisterInstance(world);
        }
    }

    /** 比較専用。切替後の実運用には登録しない。 */
    private static SkillEffects.Execution oldCrescentDuet(SkillEffects.Cast cast) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        double range = cast.positive("range",4.5);
        double angle = cast.positive("angle",65);
        double ratio = cast.positive("damageRatio",2);
        double multiplier = cast.positive("criticalMultiplier",1.6);
        int max = cast.positiveInt("maxTargets",5);
        int interval = cast.positiveInt("intervalTicks",4);
        cast.later(1,() -> {
            boolean critical = oldSlash(cast,range,angle,max,ratio,false,false);
            cast.later(interval,() -> oldSlash(cast,range,angle,max,ratio * (critical ? multiplier : 1),true,critical));
        });
        return SkillEffects.Execution.ACCEPTED;
    }

    private static boolean oldSlash(SkillEffects.Cast cast,double range,double angle,int max,double ratio,
                                    boolean rising,boolean empowered) {
        var position = cast.player().getPosition();
        Vec feet = position.asVec();
        Vec eye = feet.add(0,cast.player().getEyeHeight(),0);
        Vec direction = position.direction().normalize();
        Vec flat = direction.withY(0);
        Vec forward = flat.lengthSquared() > 1.0e-8 ? flat.normalize() : new Vec(0,0,1);
        Vec right = new Vec(-forward.z(),0,forward.x());
        for (int band=0;band<2;band++) for (int sample=0;sample<=12;sample++) {
            double arc = Math.toRadians(-65 + sample * 130.0 / 12);
            Vec offset = forward.mul(Math.cos(arc) * range).add(right.mul(Math.sin(arc) * range));
            SkillVisuals.point(cast.instance(),eye.add(offset).add(0,band * .14 + (rising ? Math.sin(arc) * 1.1 : 0),0),
                    empowered ? Particle.CRIT : Particle.PORTAL);
        }
        cast.sound(eye,"entity.player.attack.sweep",.8f,rising ? 1.4f : .9f);
        boolean critical = false;
        for (var target : cast.targeting().cone(cast.instance(),feet,eye,direction,range,angle,max)) {
            critical |= cast.strike(target,SkillDamage.Attack.MELEE,SkillDamage.Element.NONE,ratio).critical();
        }
        return critical;
    }

    private static CombatMob mob(Player source,Pos at,int shield) {
        var spec = JsonParser.parseString("""
            {"id":"target","category":"BOSS","entityType":"ZOMBIE","name":"Target","level":1,
             "baseStats":[{"status":"MAX_HEALTH","value":100},{"status":"MAX_SHIELD","value":%d}]}
            """.formatted(shield)).getAsJsonObject();
        return CombatMob.challenge(spec,1,at,p -> p == source,ignored -> CombatDefense.NONE,null,1,1,0,0);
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
        var player = new Player(connection,new GameProfile(UUID.randomUUID(),"CrescentTester"));
        player.setRespawnPoint(AT);
        connection.setPlayer(player);
        return player;
    }
}
