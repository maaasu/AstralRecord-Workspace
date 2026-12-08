package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.feature.scripting.ActivePrograms;
import dev.astralrecord.dev2.feature.scripting.RicochetArrowProgram;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

import static org.junit.Assert.*;

public final class CompiledRicochetGrantTest {
    private static final String JSON = """
            {"version":1,"operation":"rangedRicochet","shot":{"range":"range","speed":"projectileSpeed","padding":"projectileHitRadius","volume":0.9,"pitch":1.2},"bounce":{"damage":"damageRatio","radius":"bounceRadius","count":"bounceCount","decay":"bounceDecay"},"direct":{"delay":3,"candidates":10,"anchor":"FEET_PLUS_ONE","visibility":"DESTINATION","maxBounces":4,"capDecay":"ONE","spacing":0.25,"impact":"PARTICLE_AND_SOUND","volume":0.7,"pitchStep":0.15},"inherited":{"delay":3,"candidates":24,"anchor":"BODY_CENTER","visibility":"SPHERE","spacing":0.3,"impact":"NONE"}}
            """;

    @Test(timeout=20_000) public void acceptedPlanPinsDelayedNormalBowRicochetAndKeepsPaymentGates() throws Exception {
        MinecraftServer.init();
        var manager=MinecraftServer.getInstanceManager();
        var world=manager.createInstanceContainer();
        var at=new Pos(8.5,64,8.5);
        world.loadChunk(0,0).get(5,TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var source=player(at);
        var first=mob(source,at.add(0,0,3.5));
        var next=mob(source,at.add(2,0,4.1));
        var enough=new AtomicBoolean(false);
        var bound=new AtomicBoolean(true);
        var owner=new AtomicBoolean(true);
        var payments=new AtomicInteger();
        var mastery=InheritanceBowTestFixture.bound();
        var stats=Map.of("ATTACK",100d,"DEXTERITY",0d,"ACCURACY",100d,"CRITICAL_RATE",0d);
        var effects=new SkillEffects(ignored -> Map.of(), mob -> mob == first || mob == next, new SkillEffects.Resources() {
            @Override public boolean consume(Player player, Map<Resource, Double> costs) {
                InheritanceBowTestFixture.assertPayment(source, player, costs);
                payments.incrementAndGet();
                return enough.get();
            }

            @Override public Resolved passive(Player p,String id) {
                return bound.get() && id.equals(RangedMigrationEffects.MASTERY) ? mastery : null;
            }
        });
        var master=StorageTransportFixture.masterData().refresh();
        var p=JsonParser.parseString("""
            {"range":0.5,"projectileHitRadius":0.01,"inheritanceDurationTicks":1200,"damageRatio":0.2}
            """).getAsJsonObject();
        JsonObject later=p.deepCopy();
        later.addProperty("damageRatio",.6);
        var recipe=RicochetArrowProgram.parse(JSON);
        var refreshedRecipe=RicochetArrowProgram.parse(JSON.replace("\"spacing\":0.3","\"spacing\":0.45"));
        var wrong=new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                master,"ricochet-wrong","other","a".repeat(64),i -> i.executeRicochetArrow(recipe));
        var empty=new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                master,"ricochet-empty",RicochetArrowProgram.ID,"b".repeat(64),i -> SkillEffects.Execution.ACCEPTED);
        var v1=new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                master,"ricochet-1",RicochetArrowProgram.ID,"c".repeat(64),i -> {
                    var result=i.executeRicochetArrow(recipe);
                    assertFalse(i.executeRicochetArrow(recipe).accepted());
                    return result;
                });
        var v2=new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                master,"ricochet-2",RicochetArrowProgram.ID,"d".repeat(64),i -> i.executeRicochetArrow(refreshedRecipe));
        var eye=at.add(0,1.62,0);
        Supplier<RangedNormalBow> prepare=() -> effects.prepareCompiledNormalBow(source,eye,stats,"BOW",owner::get,() -> true,
                null, id -> bound.get() && id.equals(RangedMigrationEffects.MASTERY) ? mastery : null,
                InheritanceBowTestFixture.plan(RicochetArrowProgram.ID, true, InheritanceBowTestFixture.EFFECTIVE), false);
        try {
            source.setInstance(world,at).get(5,TimeUnit.SECONDS);
            first.setInstance(world,at.add(0,0,3.5)).get(5,TimeUnit.SECONDS);
            next.setInstance(world,at.add(2,0,4.1)).get(5,TimeUnit.SECONDS);
            assertFalse(effects.supports(RicochetArrowProgram.ID));
            for (var invalid : List.of(wrong,empty)) {
                assertFalse(effects.executeActive(source,invalid,p,stats,Set.of(),ignored -> {},ignored -> {},
                        owner::get,"BOW",() -> true,true,false,id -> mastery,null,
                    InheritanceBowTestFixture.payment()).accepted());
                assertNull(RangedState.current(source));
            }
            assertTrue(effects.executeActive(source,v1,p,stats,Set.of(),ignored -> {},ignored -> {},
                    owner::get,"BOW",() -> true,true,false,id -> mastery,null,
                    InheritanceBowTestFixture.payment()).accepted());
            var granted=RangedState.current(source).inheritance.get(RicochetArrowProgram.ID);
            assertEquals(.2,granted.ricochetArrowPlan.bounce().ratio(),0);
            p.addProperty("damageRatio",1.1);
            long until=granted.expires;
            Vec point=SkillTargeting.center(first);
            prepare.get().impact(null,point,new Vec(0,0,1),false);
            prepare.get().impact(first,point,new Vec(0,0,1),false);
            assertEquals(0,payments.get());
            prepare.get().impact(first,point,new Vec(0,0,1),true);
            assertEquals(1,payments.get());
            assertEquals(until,granted.expires);
            assertEquals(100,first.currentHealth(),.001);
            enough.set(true);
            var same=prepare.get();
            same.impact(first,point,new Vec(0,0,1),true);
            same.impact(first,point,new Vec(0,0,1),true);
            assertEquals(2,payments.get());
            assertEquals(until-600,granted.expires);
            assertEquals(90,first.currentHealth(),.001);
            var oldArrow=prepare.get();
            assertTrue(effects.executeActive(source,v2,later,stats,Set.of(),ignored -> {},ignored -> {},
                    owner::get,"BOW",() -> true,true,false,id -> mastery,null,
                    InheritanceBowTestFixture.payment()).accepted());
            var updated=RangedState.current(source).inheritance.get(RicochetArrowProgram.ID);
            assertNotSame(granted,updated);
            assertEquals(.6,updated.ricochetArrowPlan.bounce().ratio(),0);
            oldArrow.impact(first,point,new Vec(0,0,1),true);
            assertEquals(2,payments.get());
            for (int tick=0;tick<5;tick++) world.scheduler().processTick();
            assertEquals(93,next.currentHealth(),.001);
            prepare.get().impact(first,point,new Vec(0,0,1),true);
            assertEquals(3,payments.get());
            assertEquals(60,first.currentHealth(),.001);
            for (int tick=0;tick<5;tick++) world.scheduler().processTick();
            assertEquals(72,next.currentHealth(),.001);
            bound.set(false);
            prepare.get().impact(first,point,new Vec(0,0,1),true);
            assertEquals(3,payments.get());
        } finally {
            owner.set(false);
            first.remove();
            next.remove();
            source.remove();
            manager.unregisterInstance(world);
        }
    }

    private static Player player(Pos at) {
        var connection=new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1",0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var result=new Player(connection,new GameProfile(UUID.randomUUID(),"RicochetGrant"));
        result.setRespawnPoint(at);
        connection.setPlayer(result);
        return result;
    }

    private static CombatMob mob(Player source,Pos at) {
        var spec=JsonParser.parseString("""
            {"id":"target","category":"BOSS","entityType":"ZOMBIE","name":"Target","level":1,
             "baseStats":[{"status":"MAX_HEALTH","value":100}]}
            """).getAsJsonObject();
        return CombatMob.challenge(spec,1,at,p -> p == source,ignored -> CombatDefense.NONE,null,1,1,0,0);
    }
}
