package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.scripting.ActivePrograms;
import dev.astralrecord.dev2.feature.scripting.SpreadExplosionProgram;
import dev.astralrecord.dev2.feature.scripting.SpreadExplosionProgramTest;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class CompiledSpreadExplosionTest {
    @Test(timeout = 20_000) public void excludesTheDirectTargetFromItsOwnSplashAndInheritsOnlyTheOrdinarySpread() throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var start = new Pos(8.5, 64, 2.5);
        world.loadChunk(start).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var source = new Player(connection, new GameProfile(UUID.randomUUID(), "VerdantTester"));
        connection.setPlayer(source);
        var direct = mob();
        var nearby = mob();
        var shotsPaid = new AtomicInteger();
        var stats = Map.of("ATTACK", 100d, "DEXTERITY", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d);
        var mastery = InheritanceBowTestFixture.bound();
        var effects = new SkillEffects(ignored -> Map.of(), victim -> victim == direct || victim == nearby,
                new SkillEffects.Resources() {
                    @Override public boolean consume(Player player, Map<Resource, Double> costs) {
                        shotsPaid.incrementAndGet();
                        return true;
                    }
                });
        var master = StorageTransportFixture.masterData().refresh();
        try {
            source.setInstance(world, start).get(5, TimeUnit.SECONDS);
            direct.setInstance(world, start.add(0, 0, 5)).get(5, TimeUnit.SECONDS);
            nearby.setInstance(world, start.add(1.8, 0, 5)).get(5, TimeUnit.SECONDS);
            assertTrue(SkillConditions.apply(source, direct, SkillConditions.Type.FROZEN, 100d, 100, 1,
                    SkillDamage.Attack.RANGED, stats, Map.of(), () -> true, null));

            var p = SpreadExplosionProgramTest.params();
            var forged = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                    master, "missing", SpreadExplosionProgram.ID, "a".repeat(64), ignored -> SkillEffects.Execution.ACCEPTED);
            assertFalse(effects.executeActive(source, forged, p, stats, Set.of(), ignored -> {}, ignored -> {},
                    () -> true, "BOW", () -> true, true, ignored -> mastery).accepted());
            assertNull(RangedState.current(source));
            assertFalse(effects.supports(SpreadExplosionProgram.ID));
            var program = SpreadExplosionProgramTest.program();
            var real = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                    master, "verdant", SpreadExplosionProgram.ID, "b".repeat(64), call -> {
                        var first = call.executeSpreadExplosion(program);
                        assertFalse(call.executeSpreadExplosion(program).accepted());
                        return first;
                    });
            assertTrue(effects.executeActive(source, real, p, stats, Set.of(), ignored -> {}, ignored -> {},
                    () -> true, "BOW", () -> true, true, ignored -> mastery).accepted());
            for (int i = 0; i < 8; i++) world.scheduler().processTick();
            assertEquals("状態異常中の直撃のみ", 100f, direct.getHealth(), .01f);
            assertEquals("直撃でない敵へは爆発のみ", 400f, nearby.getHealth(), .01f);
            var grant = RangedState.current(source).inheritance.get(SpreadExplosionProgram.ID);
            long startExpiry = grant.expires;
            var plan = InheritanceBowTestFixture.plan(SpreadExplosionProgram.ID, false, InheritanceBowTestFixture.ANY);
            var eye = start.add(0, source.getEyeHeight(), 0);
            var bow = effects.prepareCompiledNormalBow(source, eye, stats, "BOW", () -> true, () -> true,
                    null, ignored -> mastery, plan, false);
            assertEquals(5, bow.spreadCount());
            assertEquals(20d, bow.spreadAngle(), 0d);
            assertEquals(0, bow.extraCount());
            assertEquals(startExpiry, grant.expires);
            for (int i = 0; i < 2; i++) bow.impact(null, start.asVec(), new Vec(0, 0, 1), false);
            assertEquals(startExpiry - 600, grant.expires);
            assertEquals(0, shotsPaid.get());
            assertEquals(100f, direct.getHealth(), .01f);
            assertEquals(400f, nearby.getHealth(), .01f);
        } finally {
            nearby.remove();
            direct.remove();
            source.remove();
            manager.unregisterInstance(world);
        }
    }

    private static LivingEntity mob() {
        var target = new LivingEntity(EntityType.ZOMBIE);
        target.getAttribute(Attribute.MAX_HEALTH).setBaseValue(500d);
        target.setHealth(500);
        return target;
    }
}
