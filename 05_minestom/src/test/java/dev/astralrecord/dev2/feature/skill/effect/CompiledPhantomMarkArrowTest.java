package dev.astralrecord.dev2.feature.skill.effect;

import dev.astralrecord.dev2.feature.scripting.ActivePrograms;
import dev.astralrecord.dev2.feature.scripting.PhantomMarkArrowProgram;
import dev.astralrecord.dev2.feature.scripting.PhantomMarkArrowProgramTest;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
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

import static org.junit.Assert.*;

public class CompiledPhantomMarkArrowTest {
    @Test(timeout = 20_000) public void soulPierceUsesItsOwnersMarkAndWeaknessWithoutConsumingOtherOwners() throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var start = new Pos(8.5, 64, 2.5);
        world.loadChunk(start).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var first = shooter("FirstArcher");
        var second = shooter("SecondArcher");
        var target = new LivingEntity(EntityType.ZOMBIE);
        var behind = new LivingEntity(EntityType.ZOMBIE);
        for (var mob : new LivingEntity[]{target, behind}) {
            mob.getAttribute(Attribute.MAX_HEALTH).setBaseValue(500);
            mob.setHealth(500);
        }
        var stats = Map.of("ATTACK", 20d, "DEXTERITY", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d);
        var effects = new SkillEffects(ignored -> Map.of(), victim -> victim == target || victim == behind);
        var master = StorageTransportFixture.masterData().refresh();
        String shadow = PhantomMarkArrowProgram.SHADOW;
        String soul = PhantomMarkArrowProgram.SOUL;
        var shadowPlan = PhantomMarkArrowProgramTest.fixture(shadow);
        var soulPlan = PhantomMarkArrowProgramTest.fixture(soul);
        var mark = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                master, "fixture", shadow, "a".repeat(64), call -> call.executePhantomMarkArrow(shadowPlan));
        var pierce = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                master, "fixture", soul, "b".repeat(64), call -> call.executePhantomMarkArrow(soulPlan));
        var shadowParams = PhantomMarkArrowProgramTest.fixtureParams(shadow);
        shadowParams.addProperty("conditionChance", 100);
        var soulParams = PhantomMarkArrowProgramTest.fixtureParams(soul);
        try {
            first.setInstance(world, start).get(5, TimeUnit.SECONDS);
            second.setInstance(world, start).get(5, TimeUnit.SECONDS);
            target.setInstance(world, start.add(0, 0, 4)).get(5, TimeUnit.SECONDS);
            behind.setInstance(world, start.add(0, 0, 9)).get(5, TimeUnit.SECONDS);
            world.setBlock(8, 65, 9, Block.STONE);
            assertFalse(effects.supports(shadow));
            assertFalse(effects.supports(soul));
            assertTrue(cast(effects, first, mark, shadowParams, stats).accepted());
            assertTrue(cast(effects, second, mark, shadowParams, stats).accepted());
            for (int i = 0; i < 8; i++) world.scheduler().processTick();
            assertEquals(396f, target.getHealth(), .01f);
            assertTrue(SkillConditions.has(target, SkillConditions.Type.WEAKNESS));
            assertTrue(cast(effects, first, pierce, soulParams, stats).accepted());
            for (int i = 0; i < 8; i++) world.scheduler().processTick();
            assertEquals(299.4f, target.getHealth(), .01f);
            assertTrue(cast(effects, first, pierce, soulParams, stats).accepted());
            assertTrue(cast(effects, second, pierce, soulParams, stats).accepted());
            for (int i = 0; i < 8; i++) world.scheduler().processTick();
            assertEquals(124.4f, target.getHealth(), .01f);
            assertEquals(500f, behind.getHealth(), .01f);
        } finally {
            behind.remove();
            target.remove();
            second.remove();
            first.remove();
            manager.unregisterInstance(world);
        }
    }

    private static SkillEffects.Execution cast(SkillEffects effects, Player source,
            ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution> bound,
            com.google.gson.JsonObject params, Map<String, Double> stats) {
        return effects.executeActive(source, bound, params, stats, Set.of(), ignored -> {}, ignored -> {},
                () -> true, "BOW", () -> true, true, ignored -> null);
    }

    private static Player shooter(String name) {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        Player player = new Player(connection, new GameProfile(UUID.randomUUID(), name));
        connection.setPlayer(player);
        return player;
    }
}
