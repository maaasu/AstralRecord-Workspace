package dev.astralrecord.dev2.feature.mob;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.combat.NormalAttack;
import dev.astralrecord.dev2.feature.skill.effect.SkillConditions;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;
import static org.junit.Assert.*;

public class MobMagicConditionTest {
    @Test public void mobInflictedFreezeAndBurnUseSeparateResistanceAndOutliveTheCaster() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var instance = manager.createInstanceContainer();
        var spawn = new Pos(6.5, 70, 8.5);
        instance.loadChunk(spawn).join();
        instance.setBlock(6, 69, 8, Block.STONE);
        instance.setBlock(9, 69, 8, Block.STONE);
        var definition = new MobMaster.Definition("fixture", 1, EntityType.WITCH, Component.text("witch"), 20,
                CombatDefense.NONE, new MobMaster.Behavior(10, 15, 15, false, 100),
                new MobMaster.Offense(NormalAttack.Kind.MAGIC, 20, 100, 0, 1, 8, 0),
                Map.of("MAGIC_ATTACK", 20d), "witch");
        var field = new MobMaster.FieldDefinition(definition, "ENEMY", 0, new JsonObject(),
                new MobMaster.FieldDrops(List.of(), null, 0, 0), null, false);
        var mob = new CombatMob(field, spawn, ignored -> true, ignored -> CombatDefense.NONE);
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        var target = new Player(connection, new GameProfile(UUID.randomUUID(), "condition"));
        connection.setPlayer(target);
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        try {
            mob.setInstance(instance, spawn).join();
            target.setInstance(instance, spawn.add(3, 0, 0)).join();
            target.setGameMode(GameMode.ADVENTURE);
            target.getAttribute(net.minestom.server.entity.attribute.Attribute.MAX_HEALTH).setBaseValue(100);
            target.setHealth(100);
            assertFalse(SkillConditions.applyMobMagic(mob, target, SkillConditions.Type.FROZEN, 100, 20,
                    Map.of("FROZEN_RESISTANCE", 100d)));
            assertTrue(SkillConditions.applyMobMagic(mob, target, SkillConditions.Type.BURNING, 100, 60,
                    Map.of("FROZEN_RESISTANCE", 100d)));
            assertTrue(SkillConditions.applyMobMagic(mob, target, SkillConditions.Type.FROZEN, 100, 20, Map.of()));
            assertTrue(SkillConditions.movementBlocked(target));
            float health = target.getHealth();
            mob.remove();
            assertTrue(SkillConditions.has(target, SkillConditions.Type.BURNING));
            assertFalse(SkillConditions.applyMobMagic(mob, target, SkillConditions.Type.BURNING, 100, 60, Map.of()));
            long now = System.currentTimeMillis();
            for (int i = 1; i <= 25; i++) target.tick(now + i * 50L);
            assertFalse(SkillConditions.has(target, SkillConditions.Type.FROZEN));
            assertTrue(SkillConditions.has(target, SkillConditions.Type.BURNING));
            assertTrue("炎上の継続ダメージ", target.getHealth() < health);
            for (int i = 26; i <= 64; i++) target.tick(now + i * 50L);
            assertFalse(SkillConditions.has(target, SkillConditions.Type.BURNING));
        } finally {
            SkillConditions.clear(target);
            if (!target.isRemoved()) target.remove();
            if (!mob.isRemoved()) mob.remove();
            manager.unregisterInstance(instance);
        }
    }
}
