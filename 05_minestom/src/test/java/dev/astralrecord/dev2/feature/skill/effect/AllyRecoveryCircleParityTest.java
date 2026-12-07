package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.feature.scripting.AllyRecoveryCircleProgram;
import dev.astralrecord.dev2.feature.scripting.AllyRecoveryCircleProgram.Pool;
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

public final class AllyRecoveryCircleParityTest {
    private static final Pos AT = new Pos(8.5,64,8.5);
    private static final String CAP = AllyRecoveryCircleProgram.CAPABILITY;
    private static final String NEW_ID = "archmage_fixture_recovery_circle";
    private static final Map<String, Double> STATS = Map.of("MAX_SHIELD",100d,"MAX_ENERGY",100d,"SUPPORT_POWER",20d,
            "MAX_MANA",100d);
    private enum Example {
        AEGIS("archmage_aegis_circle",Pool.SHIELD,"ENCHANTED_HIT",.08,.01,160),
        RENEWAL("archmage_renewal_circle",Pool.HP,"HEART",.03,.005,120),
        VIGOR("archmage_vigor_circle",Pool.ENG,"END_ROD",.05,.01,140);

        final String id;
        final Pool pool;
        final String art;
        final double power;
        final double growth;
        final int duration;

        Example(String id,Pool pool,String art,double power,double growth,int duration) {
            this.id=id; this.pool=pool; this.art=art; this.power=power; this.growth=growth; this.duration=duration;
        }
        String declaration() { return "{\"capability\":\""+CAP+"\",\"pool\":\""+pool+"\",\"art\":\""+art+"\"}"; }
        ArchmageFieldEffects.Field legacy() { return ArchmageFieldEffects.Field.valueOf(name()); }
    }

    @Test public void validatesMatchingMasterAndGuestBeforeAUsablePlanExists() throws Exception {
        for (var e : Example.values()) {
            for (int level : List.of(1,5)) {
                var row = master(e,e.id, e.duration,20);
                var approved = approve(e,e.id,row);
                var actual = approved.resolve(resolve(row,level).params()).orElseThrow();
                assertEquals(e.power + (level - 1) * e.growth,actual.power(),1e-9);
                assertEquals(e.duration,actual.duration());
                assertEquals(20,actual.interval());
                assertEquals(e.name(),actual.binding().scope());
            }
        }
        var e=Example.AEGIS;
        var guest=AllyRecoveryCircleProgram.parseGuest(NEW_ID,e.declaration());
        var shield=master(e,NEW_ID,60,20);
        var hp=master(Example.RENEWAL,NEW_ID,60,20);
        assertEquals(CAP+":"+NEW_ID,guest.approve(AllyRecoveryCircleProgram.masterBinding(NEW_ID,shield)).binding().scope());
        assertThrows(IOException.class,() -> guest.approve(AllyRecoveryCircleProgram.masterBinding(NEW_ID,hp)));
        assertThrows(IOException.class,() -> guest.approve(AllyRecoveryCircleProgram.masterBinding(e.id,master(e,e.id,60,20))));
        assertThrows(IOException.class,() -> AllyRecoveryCircleProgram.parseGuest(e.id,Example.RENEWAL.declaration()));
        for (var invalid : List.of(e.declaration()+"{}",e.declaration().replace("\"SHIELD\"","\"OTHER\""),
                e.declaration().replace("\"ENCHANTED_HIT\"","\"HEART\""),
                e.declaration().replace("\"pool\":","\"pool\":\"SHIELD\",\"pool\":"))) {
            assertThrows(IOException.class,() -> AllyRecoveryCircleProgram.parseGuest(NEW_ID,invalid));
        }
        var invalid = master(e,NEW_ID,65,20);
        assertThrows(IOException.class,() -> AllyRecoveryCircleProgram.masterBinding(NEW_ID,invalid));
        var wrong = resolve(shield,1).params();
        wrong.remove(AllyRecoveryCircleProgram.BINDINGS);
        assertTrue(guest.approve(AllyRecoveryCircleProgram.masterBinding(NEW_ID,shield)).resolve(wrong).isEmpty());
        var legacyNamespace = shield.deepCopy();
        legacyNamespace.getAsJsonObject("params").add("scriptBinding",JsonParser.parseString(e.declaration()));
        assertThrows(IOException.class,() -> AllyRecoveryCircleProgram.masterBinding(NEW_ID,legacyNamespace));
    }

    @Test(timeout=60_000) public void comparesAllPoolsAtBothLevelsAndPreservesCircleLifecycle() throws Exception {
        for (var e : Example.values()) {
            for (var mode : List.of("lv1","lv5","empty","full","blocked","eligibility","replace","portal","noGround")) {
                var candidate=run(e,mode,false,null);
                assertEquals(e.name()+"/"+mode,run(e,mode,true,null),candidate);
                if (mode.equals("noGround")) {
                    assertFalse(candidate.accepted());
                    assertEquals(0,candidate.circlesBefore());
                    assertTrue(candidate.frames().isEmpty());
                    continue;
                }
                assertTrue(candidate.accepted());
                assertEquals(1,candidate.circlesBefore());
                assertEquals(0,candidate.circlesAfter());
                assertEquals(0,candidate.frames().getFirst().tick());
                if (Set.of("empty","full").contains(mode) || mode.equals("blocked") && e.pool != Pool.ENG) {
                    assertTrue(candidate.chimes().isEmpty());
                } else {
                    assertEquals(1,candidate.chimes().getFirst().intValue());
                    for (int i=1;i<candidate.chimes().size();i++)
                        assertTrue(candidate.chimes().get(i)-candidate.chimes().get(i-1)>=40);
                }
                if (mode.equals("portal")) assertTrue(candidate.frames().stream().allMatch(frame -> frame.tick() < 21));
                if (!Set.of("portal").contains(mode)) assertTrue(candidate.frames().getLast().packets().stream().anyMatch(x ->
                        x instanceof ParticlePacket p && p.particle().equals(Particle.ENCHANT)));
                if (mode.equals("lv1") || mode.equals("lv5")) assertEquals(
                        List.of("owner","ally"),candidate.recovery().stream().filter(x -> x.tick()==1).map(Recovery::target).toList());
            }
        }
    }

    @Test(timeout=20_000) public void newIdsUseTheSameAdapterAndInvalidResolvedPlansCannotSpendOrStartCooldown() throws Exception {
        var example=Example.RENEWAL;
        var row=master(example,NEW_ID,60,20);
        var valid=run(example,"newId",false,approve(example,NEW_ID,row));
        var old=run(example,"newId",true,null);
        assertEquals(old,valid);
        var coexist=run(example,"coexist",false,approve(example,NEW_ID,row));
        assertTrue(coexist.accepted());
        assertEquals(2,coexist.circlesBefore());
        assertEquals(0,coexist.circlesAfter());
        assertEquals(4,coexist.recovery().stream().filter(x -> x.tick()==1).count());
        var invalid=run(example,"invalidResolved",false,approve(example,NEW_ID,row));
        assertFalse(invalid.accepted());
        assertEquals(100d,invalid.mana(),0);
        assertEquals(0,invalid.cooldown());
        assertTrue(invalid.frames().isEmpty());
        assertEquals(0,invalid.circlesBefore());
    }

    private static AllyRecoveryCircleProgram.Approved approve(Example e,String id,JsonObject row) throws IOException {
        return AllyRecoveryCircleProgram.parseGuest(id,e.declaration())
                .approve(AllyRecoveryCircleProgram.masterBinding(id,row));
    }

    private record Sound(String key,float volume,float pitch) {}
    private record Frame(int tick,List<Object> packets) {}
    private record Recovery(String target,int tick,double amount) {}
    private record Observation(boolean accepted,int circlesBefore,int circlesAfter,List<Boolean> affects,
                               double mana,long cooldown,List<Integer> chimes,List<Recovery> recovery,List<Frame> frames) {}

    private static Observation run(Example e,String mode,boolean old,AllyRecoveryCircleProgram.Approved override) throws Exception {
        MinecraftServer.init();
        var manager=MinecraftServer.getInstanceManager();
        var world=manager.createInstanceContainer();
        var elsewhere=manager.createInstanceContainer();
        world.loadChunk(0,0).get(5,TimeUnit.SECONDS);
        elsewhere.loadChunk(0,0).get(5,TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        elsewhere.enableAutoChunkLoad(false);
        if (!mode.equals("noGround")) world.setBlock(8,63,8,Block.STONE);
        var wire=new ArrayList<Object>();
        var recovery=new ArrayList<Recovery>();
        var clock=new AtomicInteger();
        var owner=player(world,AT,null,1);
        var ally=player(world,AT.add(1.3,0,0),null,2);
        var outside=player(world,AT.add(3.5,0,0),null,3);
        var high=player(world,AT.add(0,3,1),null,4);
        var noStats=player(world,AT.add(0,0,1),wire,5);
        var players=List.of(owner,ally,outside,high,noStats);
        var names=Map.of(owner,"owner",ally,"ally",outside,"outside",high,"high",noStats,"noStats");
        var state=new java.util.HashMap<Player,SkillCasting>();
        try {
            for (var target : players) {
                var casting=new SkillCasting();
                casting.tick(target,STATS,null);
                state.put(target,casting);
                if (!mode.equals("full")) {
                    assertTrue(casting.consume(Map.of(Resource.ENERGY,85d)));
                    casting.shieldDamage(85);
                    target.setHealth(4);
                }
                if (mode.equals("blocked")) target.setTag(SkillEffects.HEALING_BLOCKED,true);
            }
            var resources=new SkillEffects.Resources() {
                @Override public double recover(Player target,Resource resource,double amount) {
                    assertEquals(Resource.ENERGY,resource);
                    double result=state.get(target).recover(resource,amount);
                    if (result > 0) recovery.add(new Recovery(names.get(target),clock.get(),result));
                    return result;
                }
                @Override public double recoverShield(Player target,double amount) {
                    double result=SkillConditions.healingBlocked(target) ? 0 : state.get(target).recoverShield(amount);
                    if (result > 0) recovery.add(new Recovery(names.get(target),clock.get(),result));
                    return result;
                }
                @Override public void healed(Player source,Player target,float amount) {
                    recovery.add(new Recovery(names.get(target),clock.get(),amount));
                }
            };
            String id=override == null ? e.id : NEW_ID;
            int duration=Set.of("lv1","lv5").contains(mode) ? e.duration : 60;
            var row=master(e,id,duration,20);
            var resolved=resolve(row, mode.equals("lv5") ? 5 : 1);
            if (mode.equals("invalidResolved")) resolved.params().addProperty("pulseTicks",15);
            var sourceStats=mode.equals("empty") ? Map.of("MAX_SHIELD",0d,"MAX_ENERGY",0d) : STATS;
            if (mode.equals("empty") && e.pool == Pool.HP) owner.setHealth(20);
            var cast=new SkillEffects.Cast(owner,world,AT.asVec(),AT.asVec().add(0,1.62,0),
                    new Vec(0,-1,0),new Vec(1,0,0),resolved.params(),sourceStats,ignored -> {},ignored -> {},
                    () -> true,target -> mode.equals("empty") || target == noStats ? null
                            : Map.of("MAX_SHIELD",100d,"MAX_ENERGY",100d,"HEALING_INCREASE",25d),
                    new SkillTargeting(ignored -> false),Set.of(),resources,1,new MagicMigrationEffects(),"WAND",() -> true);
            var circles=new MagicCircles();
            var legacy=new ArchmageFieldEffects(circles);
            var program=override == null ? approve(e,id,row) : override;
            wire.clear();
            // 旧陣を設置した同一ワールドで、同scopeの新旧いずれかに張り替える。
            if (Set.of("replace","coexist").contains(mode)) assertTrue(legacy.field(cast,e.legacy()));
            var castResult=state.get(owner).start(owner,new SkillDefinition(row),resolved,STATS,() -> true,
                    () -> old ? SkillEffects.Execution.of(legacy.field(cast,e.legacy()))
                            : AllyRecoveryCircleEffect.execute(cast,circles,program),
                    ignored -> {});
            boolean accepted=castResult==SkillCasting.Result.ACCEPTED;
            int before=circles.count(cast);
            var influence=players.stream().map(p -> circles.affects(cast,p)).toList();
            if (mode.equals("eligibility")) assertEquals(List.of(true,true,false,false,false),influence);
            var frames=new ArrayList<Frame>();
            if (!wire.isEmpty()) frames.add(new Frame(0,List.copyOf(wire)));
            wire.clear();
            for (int tick=1;tick<=duration+3;tick++) {
                clock.set(tick);
                if (tick==15 && mode.equals("portal")) owner.setInstance(elsewhere,AT).get(5,TimeUnit.SECONDS);
                if (tick==25 && mode.equals("portal")) owner.setInstance(world,AT).get(5,TimeUnit.SECONDS);
                world.scheduler().processTick();
                if (!wire.isEmpty()) frames.add(new Frame(tick,List.copyOf(wire)));
                wire.clear();
            }
            var chimes=frames.stream().filter(frame -> frame.packets().stream().anyMatch(x ->
                    x instanceof Sound s && s.key().equals("minecraft:block.amethyst_block.chime"))).map(Frame::tick).toList();
            return new Observation(accepted,before,circles.count(cast),influence,state.get(owner).currentMana(),
                    state.get(owner).remaining(id),chimes,recovery,frames);
        } finally {
            players.forEach(Player::remove);
            manager.unregisterInstance(world);
            manager.unregisterInstance(elsewhere);
        }
    }

    private static JsonObject master(Example e,String id,int duration,int interval) {
        return JsonParser.parseString("""
            {"id":"%1$s","type":"SKILL","implementationId":"%1$s","resourceType":"MANA","resourceCost":50,
             "castTimeTicks":0,"cooldownTicks":240,"levels":[
                {"level":2,"paramDeltas":{"power":%4$s}},{"level":3,"paramDeltas":{"power":%4$s}},
                {"level":4,"paramDeltas":{"power":%4$s}},{"level":5,"paramDeltas":{"power":%4$s}}],
             "params":{"range":16,"radius":3,"durationTicks":%2$d,"pulseTicks":%3$d,
                      "power":%5$s,"scriptBindingsV2":{"allyRecoveryCircle":%6$s}}}
            """.formatted(id,duration,interval,e.growth,e.power,e.declaration())).getAsJsonObject();
    }

    private static SkillDefinition.Resolved resolve(JsonObject row,int level) {
        var definition=new SkillDefinition(row);
        return definition.resolve(new CharacterState.Skill(definition.id(),level,UUID.randomUUID(),0,List.of()),ignored -> null);
    }

    private static Player player(InstanceContainer world,Pos at,List<Object> wire,int slot) throws Exception {
        var connection=new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (wire == null) return;
                if (packet instanceof ParticlePacket particle) wire.add(particle);
                if (packet instanceof SoundEffectPacket sound)
                    wire.add(new Sound(sound.soundEvent().key().asString(),sound.volume(),sound.pitch()));
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1",0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var result=new Player(connection,new GameProfile(new UUID(0,slot),"CirclePlayer"+slot));
        result.setRespawnPoint(at);
        connection.setPlayer(result);
        result.setInstance(world,at).get(5,TimeUnit.SECONDS);
        result.setHealth(20);
        return result;
    }
}
