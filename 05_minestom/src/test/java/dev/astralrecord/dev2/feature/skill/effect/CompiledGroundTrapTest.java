package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.scripting.ActivePrograms;
import dev.astralrecord.dev2.feature.scripting.GroundTrapProgram;
import dev.astralrecord.dev2.feature.scripting.GroundTrapProgramTest;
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

public class CompiledGroundTrapTest {
    @Test(timeout = 20_000) public void inheritedTrapRequiresEffectiveHitAndPaymentAndPinsItsCenter() throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var level = manager.createInstanceContainer();
        var point = new Pos(8.5, 64, 2.5);
        level.loadChunk(point).get(5, TimeUnit.SECONDS);
        level.enableAutoChunkLoad(false);
        for (int z = 0; z < 16; z++) for (int x = 6; x <= 10; x++) level.setBlock(x, 63, z, Block.STONE);
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), "FrostGardenTest"));
        connection.setPlayer(player);
        var target = new LivingEntity(EntityType.ZOMBIE);
        target.getAttribute(Attribute.MAX_HEALTH).setBaseValue(500d);
        target.setHealth(500);
        var targetAt = point.add(0, 0, 10);
        var active = new AtomicBoolean(true);
        var funds = new AtomicBoolean(false);
        var calls = new AtomicInteger();
        var mastery = InheritanceBowTestFixture.bound();
        var cost = Map.of(Resource.MANA, 32d);
        var paid = new Resolved(new JsonObject(), Map.of(), Set.of(), 0, 0, cost);
        var payment = SkillEffects.ConditionEvents.withDeferredPayment(null, DeferredSkillPayment.capture(paid, Map.of()));
        var stats = Map.of("ATTACK", 100d, "DEXTERITY", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d);
        var effects = new SkillEffects(ignored -> Map.of(), victim -> victim == target, new SkillEffects.Resources() {
            @Override public boolean consume(Player owner, Map<Resource, Double> costs) {
                assertSame(player, owner);
                assertEquals(cost, costs);
                calls.incrementAndGet();
                return funds.get();
            }
        });
        var master = StorageTransportFixture.masterData().refresh();
        try {
            player.setInstance(level, point).get(5, TimeUnit.SECONDS);
            target.setInstance(level, targetAt).get(5, TimeUnit.SECONDS);
            var approved = GroundTrapProgramTest.program();
            var p = GroundTrapProgramTest.params();
            var forged = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                    master, "missing", GroundTrapProgram.ID, "a".repeat(64), ignored -> SkillEffects.Execution.ACCEPTED);
            assertFalse(effects.executeActive(player, forged, p, stats, Set.of(), ignored -> {}, ignored -> {},
                    active::get, "BOW", () -> true, true, false, ignored -> mastery, null, payment).accepted());
            assertNull(RangedState.current(player));
            assertFalse(effects.supports(GroundTrapProgram.ID));

            var real = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                    master, "frost-garden", GroundTrapProgram.ID, "b".repeat(64), call -> {
                        var first = call.executeGroundTrap(approved);
                        assertFalse(call.executeGroundTrap(approved).accepted());
                        return first;
                    });
            assertTrue(effects.executeActive(player, real, p, stats, Set.of(), ignored -> {}, ignored -> {},
                    active::get, "BOW", () -> true, true, false, ignored -> mastery, null, payment).accepted());
            var grant = RangedState.current(player).inheritance.get(GroundTrapProgram.ID);
            long expiry = grant.expires;
            assertEquals(.9, grant.groundTrapPlan.damage(), 0);
            p.addProperty("damageRatio", .1);
            assertEquals(.9, grant.groundTrapPlan.damage(), 0);

            var plan = InheritanceBowTestFixture.plan(GroundTrapProgram.ID, true, InheritanceBowTestFixture.EFFECTIVE);
            var eye = point.add(0, player.getEyeHeight(), 0);
            var dir = new Vec(0, 0, 1);
            java.util.function.Supplier<RangedNormalBow> shot = () -> effects.prepareCompiledNormalBow(
                    player, eye, stats, "BOW", active::get, () -> true, null, ignored -> mastery, plan, false);
            shot.get().impact(null, targetAt.asVec(), dir, false);
            shot.get().impact(target, targetAt.asVec(), dir, false);
            assertEquals(0, calls.get());
            shot.get().impact(target, targetAt.asVec(), dir, true);
            assertEquals(1, calls.get());
            assertEquals(expiry, grant.expires);

            funds.set(true);
            var first = shot.get();
            first.impact(target, targetAt.asVec(), dir, true);
            first.impact(target, targetAt.asVec(), dir, true);
            assertEquals(2, calls.get());
            assertEquals(expiry - 600, grant.expires);
            player.teleport(point.add(5, 0, 0)).join();
            for (int i = 0; i < 11; i++) level.scheduler().processTick();
            assertEquals(500f, target.getHealth(), 0);
            for (int i = 0; i < 3; i++) level.scheduler().processTick();
            assertEquals(455f, target.getHealth(), .01f);
            assertTrue(SkillConditions.has(target, SkillConditions.Type.FROZEN));

            shot.get().impact(target, targetAt.asVec(), dir, true);
            assertEquals(3, calls.get());
            active.set(false);
            for (int i = 0; i < 16; i++) level.scheduler().processTick();
            assertEquals(455f, target.getHealth(), .01f);

            // 直撃も視線先の足元で同じ待機時間を使うが、厳密に継承倍率は付けない。
            active.set(true);
            player.teleport(point).join();
            target.teleport(point.add(0, 0, 4)).join();
            target.setHealth(500f);
            SkillConditions.clear(target);
            assertTrue(effects.executeActive(player, real, GroundTrapProgramTest.params(), stats, Set.of(),
                    ignored -> {}, ignored -> {}, active::get, "BOW", () -> true, true, false,
                    ignored -> mastery, null, payment).accepted());
            for (int i = 0; i < 11; i++) level.scheduler().processTick();
            assertEquals(500f, target.getHealth(), 0f);
            for (int i = 0; i < 3; i++) level.scheduler().processTick();
            assertEquals(410f, target.getHealth(), .01f);
            assertTrue(SkillConditions.has(target, SkillConditions.Type.FROZEN));
            assertEquals("直撃は継承の再消費を呼ばない", 3, calls.get());
        } finally {
            target.remove();
            player.remove();
            manager.unregisterInstance(level);
        }
    }
}
