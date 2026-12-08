package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.feature.scripting.DivineChaserProgram;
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
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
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
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.particle.Particle;
import net.minestom.server.timer.TaskSchedule;
import org.junit.Test;

import static org.junit.Assert.*;

public final class CompiledDivineChaserParityTest {
    private static final double EPSILON = 1.0e-8;
    private static final String JSON = """
            {"version":1,"operation":"holyHitHomingChaser","trigger":{"delayTicks":1,"resource":"BOUND_MANA","attackPower":"PALADIN_DEFENSE_STRENGTH"},"parameters":{"ratio":"damageRatio","sphereRadius":"sphereRadius","points":"spherePoints","speed":"projectileSpeed","padding":"projectileHitRadius"},"flight":{"aboveEye":2,"minimumRange":0.1,"trailSpacing":0.3}}
            """;
    private static final Pos AT = new Pos(8.5,64,6.5);
    private static final Map<String,Double> BASE=Map.of("ATTACK",999d,"MELEE_ATTACK",999d,"STRENGTH",100d,
            "MELEE_DEFENSE",10d,"MAGIC_DEFENSE",20d,"DEFENSE",20d,"ACCURACY",100d,"CRITICAL_RATE",0d);
    private static final Map<String,Double> LIVE=Map.of("ATTACK",999d,"MELEE_ATTACK",999d,"STRENGTH",50d,
            "MELEE_DEFENSE",20d,"MAGIC_DEFENSE",40d,"DEFENSE",40d,"ACCURACY",100d,"CRITICAL_RATE",0d,
            "MANA_COST_REDUCTION",25d);

    static DivineChaserProgram fixtureProgram() {
        try {
            return DivineChaserProgram.parse(JSON);
        } catch (IOException bad) {
            throw new AssertionError(bad);
        }
    }

    @Test public void resolvesBoundPassiveValuesAndRejectsAmbiguousGuestDeclarations() throws Exception {
        var program=DivineChaserProgram.parse(JSON);
        for (int level : List.of(1,5)) {
            var resolved=program.resolve(passive(level));
            assertEquals(2,resolved.manaCost(),0);
            assertEquals(.20,resolved.ratio(),0);
            assertEquals(.8,resolved.sphereRadius(),0);
            assertEquals(32,resolved.spherePoints());
            assertEquals(1.25,resolved.speed(),0);
            assertEquals(.35,resolved.padding(),0);
        }
        var override=new Resolved(JsonParser.parseString("""
            {"damageRatio":0,"sphereRadius":0.9,"spherePoints":5.5,"projectileSpeed":-2,"projectileHitRadius":-1}
            """).getAsJsonObject(),Map.of(),Set.of(),0,0,Map.of(Resource.MANA,3d));
        var altered=program.resolve(override);
        assertEquals(3,altered.manaCost(),0);
        assertEquals(.05,altered.speed(),0);
        assertEquals(0,altered.padding(),0);
        assertEquals(0,altered.ratio(),0);
        assertEquals(5,altered.spherePoints());
        for (String invalid : List.of(JSON+"{}",JSON.replace("\"version\":1","\"version\":1,\"version\":1"),
                JSON.replace("\"BOUND_MANA\"","\"GUARD\""),JSON.replace("\"delayTicks\":1","\"delayTicks\":0"),
                JSON.replace("\"sphereRadius\":\"sphereRadius\"","\"sphereRadius\":\"wrong\""))) {
            assertThrows(IOException.class,() -> DivineChaserProgram.parse(invalid));
        }
    }

    @Test(timeout=30_000) public void comparesPaidDelayedHomingAndOwnershipAgainstLegacy() throws Exception {
        var program=DivineChaserProgram.parse(JSON);
        for (var mode : List.of("normal","live","free","unbound","unboundAfter","cancelBefore","cancelAfter",
                "lostBefore","lostDuring","wall","outruns","noMana","two","onePayment","anotherWorld","unheld")) {
            var result=run(program,mode);
            assertEquals(mode,run(null,mode),result);
            var expected= switch (mode) {
                case "normal","live","free","unboundAfter","onePayment","unheld" -> List.of("first");
                case "two" -> List.of("first","second");
                default -> List.of();
            };
            assertEquals(mode,expected,result.hits().stream().map(Hit::who).toList());
            int paidAttempts= switch (mode) {
                case "unbound","cancelBefore","lostBefore","free" -> 0;
                case "two","onePayment" -> 2;
                default -> 1;
            };
            assertEquals(mode,paidAttempts,result.payments().size());
            if (!result.frames().isEmpty()) {
                assertEquals(mode,1,result.frames().getFirst().tick());
                long expectedRings=mode.equals("two") ? 64 : 32;
                assertEquals(mode,expectedRings,result.frames().getFirst().packets().stream()
                        .filter(p -> p.particle().equals(Particle.WAX_ON)).count());
            }
            if (mode.equals("normal")) assertEquals(92,result.hp(),.001);
            if (mode.equals("live")) {
                assertEquals(90,result.hp(),.001);
                assertEquals(1.5,result.payments().getFirst(),0);
            }
        }
    }

    private record Hit(String who,int tick,float amount,double finalDamage) {}
    private record Frame(int tick,List<ParticlePacket> packets) {}
    private record Observation(float hp,List<Hit> hits,List<Double> payments,List<Frame> frames) {}

    private static Observation run(DivineChaserProgram program,String mode) throws Exception {
        MinecraftServer.init();
        var manager=MinecraftServer.getInstanceManager();
        var world=manager.createInstanceContainer();
        var elsewhere=manager.createInstanceContainer();
        world.loadChunk(0,0).get(5,TimeUnit.SECONDS);
        elsewhere.loadChunk(0,0).get(5,TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        elsewhere.enableAutoChunkLoad(false);
        var wire=new ArrayList<ParticlePacket>();
        var payments=new ArrayList<Double>();
        var hits=new ArrayList<Hit>();
        var source=player(world,AT,null,1);
        var viewer=player(world,AT.add(1,0,0),wire,2);
        var first=target(world,AT.add(0,0,5),3);
        var second=target(world,AT.add(2,0,6.2),4);
        var active=new AtomicBoolean(true);
        var bound=new AtomicBoolean(!mode.equals("unbound"));
        var live=new AtomicReference<Map<String,Double>>();
        if (mode.equals("free")) {
            var free=new HashMap<>(BASE);
            free.put("MANA_COST_REDUCTION",100d);
            live.set(free);
        }
        var clock=new AtomicInteger();
        var charges=new AtomicInteger(mode.equals("noMana") ? 0 : mode.equals("onePayment") ? 1 : 3);
        var passive=passive(1);
        var resources=new SkillEffects.Resources() {
            @Override public Resolved passive(Player player,String id) {
                assertEquals("近接紋や追撃自身を再照会しない",DivineChaserProgram.ID,id);
                return bound.get() ? passive : null;
            }
            @Override public boolean consume(Player p,Map<Resource,Double> costs) {
                assertSame(source,p);
                assertEquals(Set.of(Resource.MANA),costs.keySet());
                payments.add(costs.get(Resource.MANA));
                return charges.getAndUpdate(n -> Math.max(0,n-1))>0;
            }
            @Override public void hit(Player p,LivingEntity t,float applied,double finalDamage,boolean critical,boolean defeated) {
                hits.add(new Hit(t == first ? "first" : "second",clock.get(),applied,finalDamage));
            }
        };
        try {
            if (mode.equals("wall")) for (int z=8;z<=9;z++) for (int y=64;y<=69;y++) world.setBlock(8,y,z,Block.STONE);
            var cast=new SkillEffects.Cast(source,world,AT.asVec(),AT.asVec().add(0,1.62,0),
                    new Vec(0,0,1),new Vec(1,0,0),new JsonObject(),BASE,ignored -> {},ignored -> {},
                    active::get,ignored -> live.get(),new SkillTargeting(t -> t == first || t == second),
                    Set.of(),resources,1,new MagicMigrationEffects(),"SWORD",() -> !mode.equals("unheld"));
            wire.clear();
            queue(program,cast,first);
            if (Set.of("two","onePayment").contains(mode)) queue(program,cast,second);
            assertTrue(wire.isEmpty());
            assertTrue(payments.isEmpty());
            var frames=new ArrayList<Frame>();
            for (int tick=1;tick<=22;tick++) {
                clock.set(tick);
                if (tick==1) {
                    if (mode.equals("cancelBefore")) active.set(false);
                    if (mode.equals("lostBefore")) first.remove();
                    if (mode.equals("unboundAfter")) bound.set(false);
                    if (mode.equals("live")) live.set(LIVE);
                }
                if (tick==2) {
                    if (mode.equals("cancelAfter")) active.set(false);
                    if (mode.equals("lostDuring")) first.remove();
                    if (mode.equals("anotherWorld")) source.setInstance(elsewhere,AT).get(5,TimeUnit.SECONDS);
                    if (mode.equals("outruns")) first.refreshPosition(AT.add(0,0,8.5));
                    if (mode.equals("live")) live.set(BASE);
                }
                if (tick==10 && mode.equals("anotherWorld")) source.setInstance(world,AT).get(5,TimeUnit.SECONDS);
                world.scheduler().processTick();
                if (!wire.isEmpty()) frames.add(new Frame(tick,List.copyOf(wire)));
                wire.clear();
            }
            return new Observation(first.getHealth(),hits,payments,frames);
        } finally {
            first.remove();
            second.remove();
            viewer.remove();
            source.remove();
            manager.unregisterInstance(world);
            manager.unregisterInstance(elsewhere);
        }
    }

    private static void queue(DivineChaserProgram program,SkillEffects.Cast cast,LivingEntity target) {
        var bound=cast.passive(DivineChaserProgram.ID);
        if (bound == null) return;
        if (program == null) cast.later(1,() -> oldDivineChaser(cast,target,bound));
        else CompiledDivineChaserEffect.schedule(cast,target,program.resolve(bound));
    }

    private static void oldDivineChaser(SkillEffects.Cast cast, LivingEntity target, Resolved passive) {
        if (!cast.present() || !cast.targeting().canHit(cast.instance(), target)) return;
        var stats = cast.supportTargetStats().apply(cast.player());
        if (stats == null) stats = cast.stats();
        double cost = passive.costs().getOrDefault(Resource.MANA, 2d)
                * (1 - Math.clamp(SkillDamage.value(stats, "MANA_COST_REDUCTION", 0), 0, 100) / 100);
        if (cost > 0 && !cast.resources().consume(cast.player(), Map.of(Resource.MANA, cost))) return;
        double strength = SkillDamage.value(stats, "STRENGTH", 0);
        double power = (SkillDamage.value(stats, "MELEE_DEFENSE", 0) + SkillDamage.value(stats, "MAGIC_DEFENSE", 0))
                * (strength / 100) + SkillDamage.value(stats, "DEFENSE", 0) / 2;
        var attackStats = new HashMap<>(stats);
        attackStats.put("MELEE_ATTACK", 0d);
        attackStats.put("ATTACK", Math.max(0, power) / Math.max(0.01, 1 + strength / 100));
        var params = passive.params();
        double speed = Math.max(0.05, value(params, "projectileSpeed", 1.25));
        double padding = Math.max(0, value(params, "projectileHitRadius", 0.35));
        double ratio = Math.max(0, value(params, "damageRatio", 0.20));
        Vec source = cast.player().getPosition().asVec().add(0, cast.player().getEyeHeight() + 2, 0);
        SkillVisuals.ring(cast.instance(), source, value(params, "sphereRadius", 0.8),
                Math.clamp((int) value(params, "spherePoints", 32), 1, 256), Particle.WAX_ON);
        cast.instance().scheduler().scheduleTask(new Supplier<>() {
            private Vec position = source;
            private double remaining = Math.max(0.1, SkillTargeting.center(target).distance(source));

            @Override public TaskSchedule get() {
                if (!cast.present() || !cast.targeting().canHit(cast.instance(), target) || remaining <= EPSILON)
                    return TaskSchedule.stop();
                Vec offset = SkillTargeting.center(target).sub(position);
                if (offset.lengthSquared() <= EPSILON) {
                    hit();
                    return TaskSchedule.stop();
                }
                Vec direction = offset.normalize();
                double step = Math.min(speed, remaining);
                var wall = SkillTargeting.blockHit(cast.instance(), position, direction.mul(step));
                double distance = wall == null ? step : Math.min(step, position.distance(wall.position()));
                Vec end = position.add(direction.mul(distance));
                SkillVisuals.line(cast.instance(), position, end, 0.30, Particle.END_ROD);
                if (cast.targeting().line(cast.instance(), position, direction, distance, padding, wall != null)
                        .anyMatch(hit -> hit.entity() == target)) {
                    hit();
                    return TaskSchedule.stop();
                }
                if (wall != null) return TaskSchedule.stop();
                position = end;
                remaining -= step;
                return TaskSchedule.nextTick();
            }

            private void hit() {
                cast.reportHit(target, SkillDamage.hit(cast.targeting(), cast.player(), target, attackStats, SkillDamage.Attack.MELEE,
                        Map.of(SkillDamage.Element.NONE, ratio), cast.resources().targetStats(target)));
            }
        }, TaskSchedule.nextTick());
    }


    private static double value(JsonObject params,String key,double fallback) {
        var raw=params.get(key);
        if (!(raw instanceof com.google.gson.JsonPrimitive number) || !number.isNumber()) return fallback;
        double result=number.getAsDouble();
        return Double.isFinite(result) ? result : fallback;
    }

    private static Resolved passive(int level) {
        var definition=new SkillDefinition(JsonParser.parseString("""
            {"id":"paladin_divine_chaser","implementationId":"paladin_divine_chaser","resourceType":"MANA",
             "resourceCost":2,"cooldownTicks":0,"passive":{"bindRequired":true},
             "params":{"damageRatio":0.2,"sphereRadius":0.8,"spherePoints":32,
                       "projectileSpeed":1.25,"projectileHitRadius":0.35}}
            """).getAsJsonObject());
        return definition.resolve(new CharacterState.Skill(definition.id(),level,UUID.randomUUID(),0,List.of()),ignored -> null);
    }

    private static LivingEntity target(InstanceContainer world,Pos pos,int slot) throws Exception {
        var target=new LivingEntity(EntityType.ZOMBIE,new UUID(0,slot));
        target.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
        target.setHealth(100);
        target.setInstance(world,pos).get(5,TimeUnit.SECONDS);
        return target;
    }

    private static Player player(InstanceContainer world,Pos at,List<ParticlePacket> wire,int slot) throws Exception {
        var connection=new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (wire != null && packet instanceof ParticlePacket p) wire.add(p);
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1",0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var result=new Player(connection,new GameProfile(new UUID(0,slot),"Chaser"+slot));
        result.setRespawnPoint(at);
        connection.setPlayer(result);
        result.setInstance(world,at).get(5,TimeUnit.SECONDS);
        result.setHealth(20);
        return result;
    }
}
