package dev.astralrecord.dev2.feature.status;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.skill.effect.SkillBuffs;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.DoubleSupplier;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.BeforeClass;
import org.junit.Test;

public class CharacterCombatLuckTest {
    private static final DoubleSupplier NO_ROLL = () -> {
        throw new AssertionError("固定値または未読込の幸運には乱数を使わない");
    };

    @BeforeClass public static void registries() { MinecraftServer.init(); }

    @Test public void rollsTheSelectedSlotOnceAndFallsBackToWornEquipment() {
        var player = player();
        var masters = Map.of(
                "helm", equipment("HEAD"),
                "weapon", equipment("WEAPON"));
        var combat = CharacterCombat.calculate(0, 1, "", 1, Map.of("LUCK", 2d),
                List.of(instance("helm", 3, 3)), Map.of(3, instance("weapon", 4, 8)), masters::get);

        assertEquals(10d, CharacterCombat.rollLuck(player, combat, NO_ROLL), 0d);
        player.setHeldItemSlot((byte) 2);
        var calls = new AtomicInteger();
        assertEquals(15d, CharacterCombat.rollLuck(player, combat, () -> {
            calls.incrementAndGet();
            return 0.25d;
        }), 0d);
        assertEquals(1, calls.get());
        assertEquals(14d, CharacterCombat.rollLuck(player, combat, () -> 0d), 0d);
        assertEquals(18d, CharacterCombat.rollLuck(player, combat, () -> Math.nextDown(1d)), 1e-12);
    }

    @Test public void returnsZeroForNegativeOrMissingStatus() {
        var player = player();
        var negative = CharacterCombat.calculate(0, 1, "", 1, Map.of("LUCK", -10d),
                List.of(), Map.of(), id -> null);

        assertEquals(0d, CharacterCombat.rollLuck(player, negative, NO_ROLL), 0d);
        assertEquals(0d, CharacterCombat.rollLuck(player, null, NO_ROLL), 0d);
        assertEquals(0d, CharacterCombat.rollLuck(player, CharacterCombat.EMPTY, NO_ROLL), 0d);
    }

    @Test public void includesActiveLuckBuffsBeforeClamping() {
        var player = player();
        var instances = MinecraftServer.getInstanceManager();
        var world = instances.createInstanceContainer();
        player.setInstance(world, new Pos(0, 64, 0)).join();
        try {
            var combat = CharacterCombat.calculate(0, 1, "", 1, Map.of("LUCK", -10d),
                    List.of(), Map.of(), id -> null);
            assertTrue(SkillBuffs.apply(player, "luck_test", 20,
                    List.of(new SkillBuffs.Modifier("LUCK", SkillBuffs.Operation.FLAT, 12d)), false));

            assertEquals(7d, CharacterCombat.rollLuck(player, combat, NO_ROLL), 0d);
            assertEquals(0d, CharacterCombat.rollLuck(player, null, NO_ROLL), 0d);
            SkillBuffs.remove(player, "luck_test");
            assertEquals(0d, CharacterCombat.rollLuck(player, combat, NO_ROLL), 0d);
        } finally {
            player.remove();
            instances.unregisterInstance(world);
        }
    }

    private static JsonObject equipment(String slot) {
        return JsonParser.parseString("""
                {"equipment":{"slot":"%s","stats":[{"status":"LUCK","type":"FLAT"}]}}
                """.formatted(slot)).getAsJsonObject();
    }

    private static JsonObject instance(String id, int min, int max) {
        return JsonParser.parseString("""
                {"equipmentInstanceId":"%s","itemId":"%s","statRolls":[{"status":"LUCK","min":%d,"max":%d}]}
                """.formatted(UUID.randomUUID(), id, min, max)).getAsJsonObject();
    }

    private static Player player() {
        return new Player(new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        }, new GameProfile(UUID.randomUUID(), "fixture"));
    }
}
