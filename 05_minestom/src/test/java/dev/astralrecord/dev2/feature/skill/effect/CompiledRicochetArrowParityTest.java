package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.RicochetArrowProgram;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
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

public final class CompiledRicochetArrowParityTest {
    private static final Pos AT = new Pos(5.5,64,4.5);
    private static final String JSON = """
            {"version":1,"operation":"rangedRicochet","shot":{"range":"range","speed":"projectileSpeed","padding":"projectileHitRadius","volume":0.9,"pitch":1.2},"bounce":{"damage":"damageRatio","radius":"bounceRadius","count":"bounceCount","decay":"bounceDecay"},"direct":{"delay":3,"candidates":10,"anchor":"FEET_PLUS_ONE","visibility":"DESTINATION","maxBounces":4,"capDecay":"ONE","spacing":0.25,"impact":"PARTICLE_AND_SOUND","volume":0.7,"pitchStep":0.15},"inherited":{"delay":3,"candidates":24,"anchor":"BODY_CENTER","visibility":"SPHERE","spacing":0.3,"impact":"NONE"}}
            """;

    @Test public void validatesTypedDeclarationAndDistinctResolvedBounds() throws Exception {
        var program=RicochetArrowProgram.parse(JSON);
        var params=JsonParser.parseString("""
            {"range":15,"projectileSpeed":2.2,"projectileHitRadius":0.75,
             "damageRatio":1.4,"bounceRadius":3.5,"bounceCount":8,"bounceDecay":1.4}
            """).getAsJsonObject();
        var resolved=program.resolve(params);
        assertEquals(15,resolved.direct().flight().range(),0);
        assertEquals(2.2,resolved.direct().flight().speed(),0);
        assertEquals(.75,resolved.direct().flight().padding(),0);
        assertEquals(1.4,resolved.direct().bounce().ratio(),0);
        assertEquals(3.5,resolved.inherited().bounce().radius(),0);
        assertEquals(4,resolved.direct().bounce().count());
        assertEquals(8,resolved.inherited().bounce().count());
        assertEquals(1,resolved.direct().bounce().decay(),0);
        assertEquals(1.4,resolved.inherited().bounce().decay(),0);
        assertEquals(10,resolved.direct().bounce().route().candidates());
        assertEquals(24,resolved.inherited().bounce().route().candidates());
        var missing=program.resolve(new JsonObject());
        assertEquals(.7,missing.direct().bounce().decay(),0);
        for (String invalid : List.of(JSON+"{}",JSON.replace("\"version\":1","\"version\":1,\"version\":1"),
                JSON.replace("\"delay\":3","\"delay\":0"),JSON.replace("\"SPHERE\"","\"DESTINATION\""),
                JSON.replace("\"maxBounces\":4","\"maxBounces\":100"))) {
            assertThrows(IOException.class,() -> RicochetArrowProgram.parse(invalid));
        }
    }

    @Test(timeout=30_000) public void comparesOwnedFlightAndBothRicochetRoutesWithLegacy() throws Exception {
        var program=RicochetArrowProgram.parse(JSON);
        for (boolean inherited : List.of(false,true)) {
            for (var mode : List.of("normal","tie","blockFirst","shieldedFirst","bounceWall","radius","caps","resolved",
                    "cancelBefore","cancelAfter","ownerWorld","unheld","pin")) {
                var actual=run(program,inherited,mode);
                var expected=run(null,inherited,mode);
                assertEquals(mode+"/"+inherited,expected,actual);
                var hits=actual.hits();
                assertEquals(mode+"/"+inherited,hits.size(),hits.stream().map(Hit::target).distinct().count());
                if (mode.equals("normal") || mode.equals("tie") || mode.equals("pin")) {
                    assertEquals(mode,3,hits.size());
                    assertEquals("first",hits.getFirst().target());
                    assertEquals("right",hits.get(1).target());
                    for (int i=1;i<hits.size();i++) {
                        assertEquals(3,hits.get(i).tick()-hits.get(i-1).tick());
                        assertEquals(hits.get(i-1).amount()*.7,hits.get(i).amount(),.001);
                    }
                    assertEquals(inherited ? 6 : 12,hits.getFirst().amount(),.001);
                    assertEquals(inherited ? 0 : 2,actual.wire().stream().flatMap(w -> w.packets().stream())
                            .filter(x -> x instanceof Sound sound && sound.key().equals("minecraft:entity.arrow.hit")).count());
                    if (inherited) assertEquals(0,actual.wire().stream().flatMap(w -> w.packets().stream()).filter(Sound.class::isInstance).count());
                }
                if (mode.equals("blockFirst") && !inherited || mode.equals("cancelBefore"))
                    assertTrue(mode,hits.isEmpty());
                if (mode.equals("shieldedFirst")) {
                    assertEquals(2,hits.size());
                    assertNotEquals("first",hits.getFirst().target());
                }
                if (Set.of("cancelAfter","ownerWorld","radius").contains(mode)) assertEquals(mode,1,hits.size());
                if (mode.equals("caps")) {
                    assertEquals(inherited ? 7 : 5,hits.size());
                    assertEquals(inherited ? 8.4 : 12,hits.get(1).amount(),.001);
                }
            }
        }
    }

    private record Hit(String target,int tick,float amount) {}
    private record Sound(String key,float volume,float pitch) {}
    private record Wire(int tick,List<Object> packets) {}
    private record Observation(boolean accepted,List<Hit> hits,List<Wire> wire) {}
    private record Fixture(String name,Pos location) {}

    private static Observation run(RicochetArrowProgram program,boolean inherited,String mode) throws Exception {
        MinecraftServer.init();
        var manager=MinecraftServer.getInstanceManager();
        var world=manager.createInstanceContainer();
        var other=manager.createInstanceContainer();
        world.loadChunk(0,0).get(5,TimeUnit.SECONDS);
        other.loadChunk(0,0).get(5,TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        other.enableAutoChunkLoad(false);
        var wire=new ArrayList<Object>();
        var player=player(world,AT,null,66);
        var observer=player(world,AT.add(0,0,1),wire,67);
        var targets=new LinkedHashMap<LivingEntity,String>();
        var firstAt=AT.add(0,0,3);
        for (var point : List.of(new Fixture("first",firstAt),
                new Fixture("right",AT.add(2,0,3.9)),new Fixture("left",AT.add(-2,0,mode.equals("tie") ? 3.9 : 4.5)),
                new Fixture("bRight",AT.add(3,0,5.7)),new Fixture("bLeft",AT.add(-3,0,6.1)),
                new Fixture("fRight",AT.add(1.3,0,7.5)),new Fixture("fLeft",AT.add(-1.3,0,7.7)))) {
            var mob=new LivingEntity(EntityType.ZOMBIE,new UUID(0,targets.size()+1));
            mob.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
            mob.setHealth(100);
            mob.setInstance(world,point.location()).get(5,TimeUnit.SECONDS);
            targets.put(mob,point.name());
        }
        var first=targets.keySet().iterator().next();
        if (mode.equals("blockFirst")) for (int y=64;y<=66;y++) world.setBlock(5,y,6,Block.STONE);
        if (mode.equals("bounceWall")) for (int y=64;y<=66;y++) for (int z=7;z<=10;z++)
            world.setBlock(6,y,z,Block.STONE);
        var active=new AtomicBoolean(!mode.equals("cancelBefore"));
        var hits=new ArrayList<Hit>();
        var time=new AtomicInteger();
        var params=new JsonObject();
        if (mode.equals("radius")) params.addProperty("bounceRadius",.5);
        if (mode.equals("caps")) {
            params.addProperty("bounceCount",9);
            params.addProperty("bounceDecay",1.4);
        }
        if (mode.equals("resolved")) {
            params.addProperty("bounceCount",1);
            params.addProperty("bounceDecay",.5);
            params.addProperty("bounceRadius",3);
            params.addProperty("projectileSpeed",1.2);
            params.addProperty("damageRatio",1.6);
        }
        try {
            var resources=new SkillEffects.Resources() {
                @Override public Map<String,Double> targetStats(LivingEntity target) {
                    return target == first && mode.equals("shieldedFirst") ? Map.of("DAMAGE_REDUCTION_RATE",100d) : Map.of();
                }
                @Override public void hit(Player source,LivingEntity target,float applied,double total,boolean critical,boolean defeated) {
                    hits.add(new Hit(targets.get(target),time.get(),applied));
                    if (mode.equals("pin") && hits.size()==1) params.addProperty("damageRatio",8);
                }
            };
            var cast=new SkillEffects.Cast(player,world,AT.asVec(),AT.asVec().add(0,1.62,0),new Vec(0,0,1),new Vec(1,0,0),
                    params,Map.of("ATTACK",10d,"DEXTERITY",0d,"ACCURACY",100d,"CRITICAL_RATE",0d),
                    ignored -> {},ignored -> {},active::get,ignored -> Map.of(),new SkillTargeting(targets::containsKey),
                    Set.of(),resources,1,new MagicMigrationEffects(),"BOW",() -> !mode.equals("unheld"));
            wire.clear();
            boolean accepted;
            if (inherited) {
                accepted=cast.present();
                if (accepted) {
                    Vec impact=SkillTargeting.center(first);
                    if (program == null) oldInherited(cast,first,impact,.5);
                    else CompiledRicochetArrowEffect.inherited(cast,first,impact,.5,program.resolve(params).inherited());
                }
            } else {
                accepted=program == null ? cast.present() && oldDirect(cast)
                        : CompiledRicochetArrowEffect.execute(cast,program.resolve(params).direct()).accepted();
            }
            var frames=new ArrayList<Wire>();
            if (!wire.isEmpty()) frames.add(new Wire(0,List.copyOf(wire)));
            wire.clear();
            for (int tick=1;tick<=30;tick++) {
                time.set(tick);
                if (tick==3 && mode.equals("cancelAfter")) active.set(false);
                if (tick==3 && mode.equals("ownerWorld")) player.setInstance(other,AT).get(5,TimeUnit.SECONDS);
                if (tick==10 && mode.equals("ownerWorld")) player.setInstance(world,AT).get(5,TimeUnit.SECONDS);
                world.scheduler().processTick();
                if (!wire.isEmpty()) frames.add(new Wire(tick,List.copyOf(wire)));
                wire.clear();
            }
            return new Observation(accepted,List.copyOf(hits),frames);
        } finally {
            targets.keySet().forEach(LivingEntity::remove);
            observer.remove();
            player.remove();
            manager.unregisterInstance(world);
            manager.unregisterInstance(other);
        }
    }

    /** 旧直射との比較専用オラクル。遅延・候補段階は旧ルートのまま。 */
    private static boolean oldDirect(SkillEffects.Cast cast) {
        double range=cast.positive("range",19), speed=cast.positive("projectileSpeed",1.8);
        double padding=cast.positive("projectileHitRadius",.6), ratio=cast.positive("damageRatio",1.2);
        double radius=cast.positive("bounceRadius",5),decay=Math.min(1,cast.positive("bounceDecay",.7));
        int bounces=Math.min(4,cast.positiveInt("bounceCount",2));
        cast.sound(cast.eye(),"entity.arrow.shoot",.9f,1.2f);
        SkillEffects.projectile(cast,range,speed,padding,Particle.ELECTRIC_SPARK,Particle.ENCHANTED_HIT,
                (target,impact) -> {
                    var visited=new HashSet<UUID>();
                    visited.add(target.getUuid());
                    cast.hit(target,SkillDamage.Attack.RANGED,SkillDamage.Element.NONE,ratio);
                    oldJump(cast,impact,visited,ratio*decay,radius,decay,bounces,1,false);
                },null);
        return true;
    }

    private static void oldInherited(SkillEffects.Cast cast,LivingEntity first,Vec impact,double multiplier) {
        double ratio=cast.positive("damageRatio",1.2)*multiplier;
        cast.hit(first,SkillDamage.Attack.RANGED,SkillDamage.Element.NONE,ratio);
        var visited=new HashSet<UUID>();
        visited.add(first.getUuid());
        double decay=cast.positive("bounceDecay",.7);
        oldJump(cast,impact,visited,ratio*decay,5,decay,cast.positiveInt("bounceCount",2),1,true);
    }

    private static void oldJump(SkillEffects.Cast cast,Vec from,Set<UUID> visited,double ratio,double radius,
                                double decay,int remaining,int index,boolean inherited) {
        if (remaining <= 0) return;
        cast.later(3,() -> cast.targeting().sphere(cast.instance(),from,
                inherited ? cast.positive("bounceRadius",5) : radius,inherited ? 24 : 10).stream()
                .filter(target -> !visited.contains(target.getUuid())).filter(target -> {
                    if (inherited) return true;
                    Vec destination=target.getPosition().asVec().add(0,1,0);
                    return from.distanceSquared(destination)>1.0e-8 && SkillTargeting.visible(cast.instance(),from,destination);
                }).findFirst().ifPresent(target -> {
                    visited.add(target.getUuid());
                    Vec at=inherited ? SkillTargeting.center(target) : target.getPosition().asVec().add(0,1,0);
                    SkillVisuals.line(cast.instance(),from,at,inherited ? .3 : .25,Particle.ELECTRIC_SPARK);
                    if (!inherited) {
                        SkillVisuals.point(cast.instance(),at,Particle.ENCHANTED_HIT);
                        cast.sound(at,"entity.arrow.hit",.7f,1 + .15f*index);
                    }
                    cast.hit(target,SkillDamage.Attack.RANGED,SkillDamage.Element.NONE,ratio);
                    oldJump(cast,at,visited,ratio*decay,radius,decay,remaining-1,index+1,inherited);
                }));
    }

    private static Player player(InstanceContainer world,Pos at,List<Object> packets,int slot) throws Exception {
        var connection=new PlayerConnection() {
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
        var player=new Player(connection,new GameProfile(new UUID(0,slot),"Ricochet"+slot));
        player.setRespawnPoint(at);
        connection.setPlayer(player);
        player.setInstance(world,at).get(5,TimeUnit.SECONDS);
        player.setHealth(20);
        return player;
    }
}
