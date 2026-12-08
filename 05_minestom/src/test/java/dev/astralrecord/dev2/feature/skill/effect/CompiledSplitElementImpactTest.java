package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.scripting.ActivePrograms;
import dev.astralrecord.dev2.feature.scripting.SplitElementImpactProgram;
import dev.astralrecord.dev2.feature.scripting.SplitElementImpactProgramTest;
import dev.astralrecord.dev2.feature.skill.DeferredSkillPayment;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.net.InetSocketAddress;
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
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class CompiledSplitElementImpactTest {
    @Test(timeout = 20_000) public void checksBothStatusesAtImpactWithoutDoublingTheBonusOrInheritingOnABlock() throws Exception {
        MinecraftServer.init();
        var worlds = MinecraftServer.getInstanceManager();
        var world = worlds.createInstanceContainer();
        var origin = new Pos(8.5, 64, 2.5);
        world.loadChunk(origin).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var source = new Player(connection, new GameProfile(UUID.randomUUID(), "ParadoxTester"));
        connection.setPlayer(source);
        var target = new LivingEntity(EntityType.ZOMBIE);
        target.getAttribute(Attribute.MAX_HEALTH).setBaseValue(500d);
        target.setHealth(500);
        var targetAt = origin.add(0, 0, 4.5);
        var stats = Map.of("ATTACK", 100d, "DEXTERITY", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d);
        var allowed = new AtomicBoolean(false);
        var paid = new AtomicInteger();
        var cost = Map.of(Resource.MANA, 26d);
        var payment = SkillEffects.ConditionEvents.withDeferredPayment(null,
                DeferredSkillPayment.capture(new Resolved(new JsonObject(), Map.of(), Set.of(), 0, 0, cost), Map.of()));
        var mastery = InheritanceBowTestFixture.bound();
        var effects = new SkillEffects(ignored -> Map.of(), victim -> victim == target, new SkillEffects.Resources() {
            @Override public boolean consume(Player player, Map<Resource, Double> actual) {
                assertSame(source, player);
                assertEquals(cost, actual);
                paid.incrementAndGet();
                return allowed.get();
            }
        });
        var master = StorageTransportFixture.masterData().refresh();
        try {
            source.setInstance(world, origin).get(5, TimeUnit.SECONDS);
            target.setInstance(world, targetAt).get(5, TimeUnit.SECONDS);
            var compiled = SplitElementImpactProgramTest.program();
            var p = SplitElementImpactProgramTest.params();
            var fake = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                    master, "missing", SplitElementImpactProgram.ID, "a".repeat(64), ignored -> SkillEffects.Execution.ACCEPTED);
            assertFalse(effects.executeActive(source, fake, p, stats, Set.of(), ignored -> {}, ignored -> {},
                    () -> true, "BOW", () -> true, true, false, ignored -> mastery, null, payment).accepted());
            assertNull(RangedState.current(source));
            assertFalse(effects.supports(SplitElementImpactProgram.ID));
            var real = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                    master, "paradox", SplitElementImpactProgram.ID, "b".repeat(64), call -> {
                        var first = call.executeSplitElementImpact(compiled);
                        assertFalse(call.executeSplitElementImpact(compiled).accepted());
                        return first;
                    });
            Runnable cast = () -> assertTrue(effects.executeActive(source, real, p, stats, Set.of(), ignored -> {},
                    ignored -> {}, () -> true, "BOW", () -> true, true, false, ignored -> mastery, null, payment).accepted());
            cast.run();
            for (int i = 0; i < 6; i++) world.scheduler().processTick();
            assertEquals(380f, target.getHealth(), .01f);

            target.setHealth(500);
            cast.run();
            for (var state : new SkillConditions.Type[]{SkillConditions.Type.BURNING, SkillConditions.Type.FROZEN}) {
                assertTrue(SkillConditions.apply(source, target, state, 100, 100, 1,
                        SkillDamage.Attack.RANGED, stats, Map.of(), () -> true, null));
            }
            for (int i = 0; i < 6; i++) world.scheduler().processTick();
            assertEquals("炎上と凍結が重なっても特効は1回", 290f, target.getHealth(), .01f);

            target.setHealth(500);
            world.setBlock(origin.add(0, 1, 2), Block.STONE);
            cast.run();
            for (int i = 0; i < 6; i++) world.scheduler().processTick();
            assertEquals("壁越しには命中しない", 500f, target.getHealth(), .01f);
            var grant = RangedState.current(source).inheritance.get(SplitElementImpactProgram.ID);
            long expiry = grant.expires;
            var plan = InheritanceBowTestFixture.plan(SplitElementImpactProgram.ID, true, InheritanceBowTestFixture.EFFECTIVE);
            var eye = origin.add(0, source.getEyeHeight(), 0);
            var heading = new Vec(0, 0, 1);
            java.util.function.Supplier<RangedNormalBow> prepare = () -> effects.prepareCompiledNormalBow(
                    source, eye, stats, "BOW", () -> true, () -> true, null, ignored -> mastery, plan, false);
            prepare.get().impact(null, targetAt.asVec(), heading, false);
            prepare.get().impact(target, targetAt.asVec(), heading, false);
            assertEquals(0, paid.get());
            prepare.get().impact(target, targetAt.asVec(), heading, true);
            assertEquals(1, paid.get());
            assertEquals(expiry, grant.expires);
            assertEquals(500f, target.getHealth(), .01f);

            world.setBlock(origin.add(0, 1, 2), Block.AIR);
            allowed.set(true);
            var arrow = prepare.get();
            arrow.impact(target, targetAt.asVec(), heading, true);
            arrow.impact(target, targetAt.asVec(), heading, true);
            assertEquals(2, paid.get());
            assertEquals(expiry - 600, grant.expires);
            assertEquals("確定済みの継承倍率", 395f, target.getHealth(), .01f);
        } finally {
            target.remove();
            source.remove();
            worlds.unregisterInstance(world);
        }
    }
}
