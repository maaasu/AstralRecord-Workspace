package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.BundledAdventurerSkills;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class QuickShotInheritedCriticalTest {
    @Test(timeout = 25_000) public void bundledCastPublishesMasterResolvedNormalBowCriticalBonus() throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var at = new Pos(8.5, 64, 8.5);
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), "QuickCritical"));
        connection.setPlayer(player);
        player.setInstance(world, at).get(5, TimeUnit.SECONDS);
        var mastery = new Resolved(JsonParser.parseString("""
                {"inheritanceBuffs":[{"sourceSkillId":"skill:adventurer_quick_shot","durationConsumptionTicks":600,
                  "consumeSourceSkillResources":false}]}
                """).getAsJsonObject(), Map.of(), Set.of(), 0, 0, Map.of());
        var effects = new SkillEffects(ignored -> Map.of(), ignored -> false, new SkillEffects.Resources() {
            @Override public Resolved passive(Player owner, String id) {
                return id.equals(RangedMigrationEffects.MASTERY) ? mastery : null;
            }
        });
        var tuning = new JsonObject();
        tuning.addProperty("inheritanceCriticalRate", 23);
        var eye = at.add(0, player.getEyeHeight(), 0);
        try {
            assertEquals(0, effects.prepareNormalBow(player, eye, Map.of(), "BOW", () -> true,
                    () -> true, ignored -> true).criticalRateBonus(), .0001);
            assertTrue(effects.executeActive(player, BundledAdventurerSkills.quickShot(), tuning, Map.of(), Set.of(),
                    ignored -> {}, ignored -> {}, () -> true, "BOW", () -> true, true,
                    id -> id.equals(RangedMigrationEffects.MASTERY) ? mastery : null).accepted());
            assertEquals(23, effects.prepareNormalBow(player, eye, Map.of(), "BOW", () -> true,
                    () -> true, ignored -> true).criticalRateBonus(), .0001);
        } finally {
            player.remove();
            manager.unregisterInstance(world);
        }
    }
}
