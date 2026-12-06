package dev.astralrecord.dev2.feature.pet;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public final class PetPreviewPathfindingTest {
    @Test public void preferredEnemyBehindAWallGetsAGroundDetourNotAnImmediateHit() throws Exception {
        MinecraftServer.init();
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        for (int x = 1; x < 15; x++) for (int z = 1; z < 15; z++) world.setBlock(x, 63, z, Block.STONE);
        for (int y = 64; y <= 66; y++) for (int z = 6; z <= 10; z++) world.setBlock(8, y, z, Block.STONE);

        var conn = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        conn.setClientState(ConnectionState.PLAY);
        conn.setServerState(ConnectionState.PLAY);
        var owner = new Player(conn, new GameProfile(UUID.randomUUID(), "PetPathOwner"));
        conn.setPlayer(owner);
        var wolf = new EntityCreature(EntityType.WOLF);
        var start = new Pos(5.5, 64, 8.5);
        var end = new Pos(12.5, 64, 8.5);
        var raw = JsonParser.parseString("""
                {"id":"enemy","category":"BOSS","entityType":"ZOMBIE","name":"試験対象","level":1,
                 "baseStats":[{"status":"MAX_HEALTH","value":40}]}
                """).getAsJsonObject();
        var target = CombatMob.challenge(raw, 1, end, player -> player == owner,
                ignored -> CombatDefense.NONE, null, 1, 1, 0, 0);
        try {
            owner.setInstance(world, new Pos(4.5, 64, 8.5)).get(5, TimeUnit.SECONDS);
            wolf.setInstance(world, start).get(5, TimeUnit.SECONDS);
            target.setInstance(world, end).get(5, TimeUnit.SECONDS);
            assertFalse(wolf.hasLineOfSight(target));
            var master = PetData.Master.parse(JsonParser.parseString("""
                    {"species":[{"id":"wolf","entityType":"WOLF",
                                    "basicAttack":{"damageRatio":0.35,"cooldownSeconds":3,"range":3},
                                    "stats":{"POWER":{"inheritanceMin":1,"inheritanceMax":1}}}]}
                    """).getAsJsonObject());
            var pet = new PetData.Pet(UUID.randomUUID(), "wolf", "80a00001", false, 1, "犬", "", 1,
                    1, 1, false, "", "", 0);
            var state = new PetBasicAttackState();
            state.prefer(target);
            var controller = new PetBasicCombatPreview(
                    ignored -> key -> "ATTACK".equals(key) ? 100d : 0d, candidate -> candidate == target,
                    (origin, victim, damage, hp, critical, defeated) -> fail("視線が遮られた地点から直接攻撃しない"),
                    companion -> companion == wolf ? owner : null);
            assertTrue(controller.run(owner, wolf, master, master.species().get("wolf"), pet, state, true));
            var navigator = wolf.getNavigator();
            assertNotNull(navigator.getGoalPosition());
            for (int i = 0; i < 10 && navigator.getNodes().isEmpty(); i++) navigator.tick();
            var nodes = navigator.getNodes();
            assertFalse("パスが生成されていません", nodes.isEmpty());
            assertTrue(nodes.stream().anyMatch(node -> node.blockX() >= 9));
            assertFalse(nodes.stream().anyMatch(node -> node.blockX() == 8 && node.blockZ() >= 6 && node.blockZ() <= 10));
            assertEquals(40, target.currentHealth(), .001);
        } finally {
            wolf.remove();
            target.remove();
            owner.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(world);
        }
    }
}
