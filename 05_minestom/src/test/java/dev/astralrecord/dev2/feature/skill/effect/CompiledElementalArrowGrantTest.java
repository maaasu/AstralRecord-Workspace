package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.scripting.ActivePrograms;
import dev.astralrecord.dev2.feature.scripting.ElementalArrowProgram;
import dev.astralrecord.dev2.feature.scripting.ElementalArrowProgramTest;
import dev.astralrecord.dev2.feature.scripting.InheritanceMasteryProgram;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.net.InetSocketAddress;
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
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public class CompiledElementalArrowGrantTest {
    @Test(timeout = 20_000) public void grantsBothElementsOnAcceptedCastAndConsumesOnlyOnTheFirstImpact() throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var level = manager.createInstanceContainer();
        var point = new Pos(8.5, 64, 8.5);
        level.loadChunk(point).get(5, TimeUnit.SECONDS);
        level.enableAutoChunkLoad(false);
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), "ElementalTester"));
        connection.setPlayer(player);
        var target = new LivingEntity(EntityType.ZOMBIE);
        target.getAttribute(Attribute.MAX_HEALTH).setBaseValue(500d);
        target.setHealth(500);
        var active = new AtomicBoolean(true);
        var payments = new AtomicInteger();
        var mastery = new Resolved(new JsonObject(), Map.of(), Set.of(), 0, 0, Map.of());
        var stats = Map.of("ATTACK", 100d, "DEXTERITY", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d);
        var effects = new SkillEffects(ignored -> Map.of(), victim -> victim == target, new SkillEffects.Resources() {
            @Override public boolean consume(Player player, Map<dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource, Double> costs) {
                payments.incrementAndGet();
                return true;
            }
        });
        var master = StorageTransportFixture.masterData().refresh();
        try {
            player.setInstance(level, point).get(5, TimeUnit.SECONDS);
            target.setInstance(level, point.add(0, 0, 3.5)).get(5, TimeUnit.SECONDS);
            var fire = ElementalArrowProgram.FIRE_ID;
            var ice = ElementalArrowProgram.ICE_ID;
            var params = ElementalArrowProgramTest.params();
            var forged = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                    master, "missing", fire, "a".repeat(64), ignored -> SkillEffects.Execution.ACCEPTED);
            assertFalse(effects.executeActive(player, forged, params, stats, Set.of(), ignored -> {}, ignored -> {},
                    active::get, "BOW", () -> true, true, ignored -> mastery).accepted());
            assertNull(RangedState.current(player));

            for (var id : List.of(fire, ice)) {
                var policy = ElementalArrowProgramTest.program(id.equals(ice));
                var real = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                        master, "elemental", id, "b".repeat(64), call -> {
                            var first = call.executeElementalArrow(policy);
                            assertFalse(call.executeElementalArrow(policy).accepted());
                            return first;
                        });
                assertFalse("退役したJavaルートは利用できない", effects.supports(id));
                assertTrue(effects.executeActive(player, real, params, stats, Set.of(), ignored -> {}, ignored -> {},
                        active::get, "BOW", () -> true, true, ignored -> mastery).accepted());
            }
            var state = RangedState.current(player);
            var fireGrant = state.inheritance.get(fire);
            var iceGrant = state.inheritance.get(ice);
            long initial = fireGrant.expires;
            var plan = new InheritanceMasteryProgram.Plan(1, .5, List.of(
                    new InheritanceMasteryProgram.Rule("fire", fire, 600, false, 0, 0, InheritanceMasteryProgram.ImpactGate.ANY_IMPACT),
                    new InheritanceMasteryProgram.Rule("ice", ice, 600, false, 0, 0, InheritanceMasteryProgram.ImpactGate.ANY_IMPACT)));
            var aim = new Vec(0, 0, 1);
            var eye = point.add(0, player.getEyeHeight(), 0);
            java.util.function.Supplier<RangedNormalBow> prepare = () -> effects.prepareCompiledNormalBow(player, eye, stats,
                    "BOW", active::get, () -> true, null, ignored -> mastery, plan, false);

            var missed = prepare.get();
            assertEquals(Set.of("FIRE", "ICE"), missed.elements());
            assertEquals(0, missed.extraCount());
            assertEquals(initial, fireGrant.expires);
            var block = prepare.get();
            for (int i = 0; i < 2; i++) block.impact(null, eye.asVec(), aim, false);
            assertEquals(initial - 600, fireGrant.expires);
            assertEquals(initial - 600, iceGrant.expires);
            assertFalse(SkillConditions.has(target, SkillConditions.Type.BURNING));
            prepare.get().impact(target, eye.asVec(), aim, false);
            assertEquals(initial - 1200, fireGrant.expires);
            assertFalse(SkillConditions.has(target, SkillConditions.Type.FROZEN));
            prepare.get().impact(target, eye.asVec(), aim, true);
            assertTrue(SkillConditions.has(target, SkillConditions.Type.BURNING));
            assertTrue(SkillConditions.has(target, SkillConditions.Type.FROZEN));
            assertEquals(initial - 1800, fireGrant.expires);
            assertEquals(initial - 1800, iceGrant.expires);
            assertEquals(0, payments.get());
            assertEquals(500f, target.getHealth(), .01f);

            assertEquals(1, level.getEntities().stream().filter(e -> e.getEntityType() == EntityType.BLOCK_DISPLAY).count());
            active.set(false);
            for (int tick = 0; tick < 4; tick++) level.scheduler().processTick();
            assertEquals(0, level.getEntities().stream().filter(e -> e.getEntityType() == EntityType.BLOCK_DISPLAY).count());

            // 発動側も実際の飛翔体と同じ座標で進め、命中・ブロックで表示を片付ける。
            active.set(true);
            SkillConditions.clear(target);
            target.teleport(point.add(0, 0, 7)).join();
            var iceProgram = ElementalArrowProgramTest.program(true);
            var direct = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                    master, "direct-ice", ice, "c".repeat(64), call -> call.executeElementalArrow(iceProgram));
            assertTrue(effects.executeActive(player, direct, params, stats, Set.of(), ignored -> {}, ignored -> {},
                    active::get, "BOW", () -> true, true, ignored -> mastery).accepted());
            var body = level.getEntities().stream().filter(e -> e.getEntityType() == EntityType.BLOCK_DISPLAY)
                    .findFirst().orElseThrow();
            for (int tick = 0; tick < 2; tick++) level.scheduler().processTick();
            assertFalse(body.isRemoved());
            assertTrue(body.getPosition().z() > point.z());
            for (int tick = 0; tick < 12; tick++) level.scheduler().processTick();
            assertTrue(body.isRemoved());
            assertTrue(target.getHealth() < 500);
            assertTrue(SkillConditions.has(target, SkillConditions.Type.FROZEN));

            SkillConditions.clear(target);
            float remaining = target.getHealth();
            level.setBlock(point.add(0, 1, 2), Block.STONE);
            assertTrue(effects.executeActive(player, direct, params, stats, Set.of(), ignored -> {}, ignored -> {},
                    active::get, "BOW", () -> true, true, ignored -> mastery).accepted());
            for (int tick = 0; tick < 12; tick++) level.scheduler().processTick();
            assertEquals(remaining, target.getHealth(), .01f);
            assertFalse(SkillConditions.has(target, SkillConditions.Type.FROZEN));
            assertEquals(0, level.getEntities().stream().filter(e -> e.getEntityType() == EntityType.BLOCK_DISPLAY).count());

        } finally {
            target.remove();
            player.remove();
            manager.unregisterInstance(level);
        }
    }
}
