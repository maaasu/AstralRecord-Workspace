package dev.astralrecord.dev2.feature.challenge;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.challenge.ChallengeCatalog.Definition;
import dev.astralrecord.dev2.feature.challenge.ChallengeCatalog.Entrance;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.MetadataDef;
import net.minestom.server.entity.Player;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.player.PlayerChunkLoadEvent;
import net.minestom.server.event.player.PlayerChunkUnloadEvent;
import net.minestom.server.event.player.PlayerRespawnEvent;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.EntityMetaDataPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public final class BedrockReceptionDisplayTest {
    private static final long RECEPTION_TAG = 0x4153545245435054L;

    @Test public void onlySendsTheLegacyDungeonPairAfterTheBedrockViewerReceivesTheEntranceChunk() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var other = manager.createInstanceContainer();
        var java = new Viewer("JavaFixture");
        var bedrock = new Viewer(".BedrockFixture");
        var gatePosition = new Pos(8.25, 64, 8.75, -90.5f, 17);
        var gate = definition(ChallengeType.DUNGEON, "gate", gatePosition);
        var defense = definition(ChallengeType.DEFENSE, "defense", gatePosition);
        try (var display = new BedrockReceptionDisplay()) {
            display.start(() -> List.of(gate, defense), ignored -> world);
            world.loadChunk(0, 0).join();
            java.player.setInstance(world, gatePosition).join();
            bedrock.player.setInstance(world, gatePosition).join();
            EventDispatcher.call(new PlayerChunkUnloadEvent(bedrock.player, 0, 0));
            display.sync(List.of(gate, defense), ignored -> world);
            assertTrue(bedrock.models().isEmpty());
            EventDispatcher.call(new PlayerChunkLoadEvent(java.player, 0, 0));
            EventDispatcher.call(new PlayerChunkLoadEvent(bedrock.player, 0, 0));
            display.sync(List.of(gate, defense), ignored -> world);

            assertTrue(java.models().isEmpty());
            assertEquals(2, world.getEntities().size()); // 参加判定や障壁用の実体ではない
            var pair = bedrock.models();
            assertEquals(2, pair.size());
            assertFrame(pair.getFirst(), EntityType.TEXT_DISPLAY, gatePosition.withView(0, 0), 1, 2695);
            assertFrame(pair.getLast(), EntityType.ITEM, gatePosition.withView(0, 0).add(0, .7, 0), 1, 2695);
            assertEquals(Material.OBSIDIAN, bedrock.fallbackMeta(pair.getLast().entityId()).material());
            display.sync(List.of(gate, defense), ignored -> world);
            assertEquals(pair, bedrock.models()); // 同じ描画を再送しない

            bedrock.player.teleport(gatePosition.add(0, 48.01, 0)).join();
            display.sync(List.of(gate), ignored -> world);
            assertTrue(bedrock.destroyed(pair));
            bedrock.player.teleport(gatePosition.add(0, 48, 0)).join();
            display.sync(List.of(gate), ignored -> world);
            assertEquals(4, bedrock.models().size()); // 48ブロックちょうどは対象
            var second = bedrock.models().subList(2, 4);
            EventDispatcher.call(new PlayerChunkUnloadEvent(bedrock.player, 0, 0));
            display.sync(List.of(gate), ignored -> world);
            assertTrue(bedrock.destroyed(second));

            EventDispatcher.call(new PlayerChunkLoadEvent(bedrock.player, 0, 0));
            display.sync(List.of(gate), ignored -> world);
            var third = bedrock.models().subList(4, 6);
            bedrock.player.setInstance(other, gatePosition).join();
            display.sync(List.of(gate), ignored -> world);
            assertTrue(bedrock.destroyed(third));

            bedrock.player.setInstance(world, gatePosition).join();
            EventDispatcher.call(new PlayerChunkLoadEvent(bedrock.player, 0, 0));
            display.sync(List.of(gate), ignored -> world);
            var fourth = bedrock.models().subList(6, 8);
            EventDispatcher.call(new PlayerRespawnEvent(bedrock.player));
            assertTrue(bedrock.destroyed(fourth));
            display.sync(List.of(gate), ignored -> world);
            var fifth = bedrock.models().subList(8, 10);
            var rotated = definition(ChallengeType.DUNGEON, "gate", gatePosition.withYaw(450));
            display.sync(List.of(rotated), ignored -> world);
            assertTrue(bedrock.destroyed(fifth));
            var last = bedrock.models().subList(10, 12);
            assertFrame(last.getFirst(), EntityType.TEXT_DISPLAY, gatePosition.withView(0, 0), 1, 900);
            display.sync(List.of(), ignored -> world);
            assertTrue(bedrock.destroyed(last));
            assertTrue(java.models().isEmpty());
        } finally {
            java.player.remove();
            bedrock.player.remove();
            manager.unregisterInstance(world);
            manager.unregisterInstance(other);
        }
    }

    @Test public void bossUsesSwordFallbackAndOwnRangeEvenWithTheSameIdAsADungeon() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var viewer = new Viewer(".BossFixture");
        var at = new Pos(8, 64, 8, 181.5f, 25);
        var boss = definition(ChallengeType.BOSS, "same", at);
        var dungeon = definition(ChallengeType.DUNGEON, "same", at);
        try (var display = new BedrockReceptionDisplay()) {
            world.loadChunk(0, 0).join();
            viewer.player.setInstance(world, at).join();
            display.sync(List.of(boss, dungeon), ignored -> world);
            assertTrue(viewer.models().isEmpty());
            display.chunkSent(viewer.player, 0, 0);
            display.sync(List.of(boss, dungeon), ignored -> world);
            var models = viewer.models();
            assertEquals(4, models.size());
            var bossPair = models.subList(0, 2);
            var dungeonPair = models.subList(2, 4);
            assertFrame(bossPair.getFirst(), EntityType.TEXT_DISPLAY, at.withView(0, 0), 0, 1815);
            assertFrame(bossPair.getLast(), EntityType.ITEM, at.withView(0, 0).add(0, .7, 0), 0, 1815);
            assertEquals(Material.IRON_SWORD, viewer.fallbackMeta(bossPair.getLast().entityId()).material());
            assertEquals(Material.OBSIDIAN, viewer.fallbackMeta(dungeonPair.getLast().entityId()).material());

            viewer.player.teleport(at.add(0, 64, 0)).join();
            display.sync(List.of(boss, dungeon), ignored -> world);
            assertTrue(viewer.destroyed(dungeonPair));
            assertFalse(viewer.destroyed(bossPair));
            assertEquals(models, viewer.models());

            viewer.player.teleport(at.add(0, 64.01, 0)).join();
            display.sync(List.of(boss, dungeon), ignored -> world);
            assertTrue(viewer.destroyed(bossPair));
            assertEquals(1, world.getEntities().size());
        } finally {
            viewer.player.remove();
            manager.unregisterInstance(world);
        }
    }

    private static Definition definition(ChallengeType type, String id, Pos position) {
        return new Definition(type, id, id, new Entrance("world", position, 3), "field", position, position,
                1, 1, 60, 0, 0, 1, new JsonObject());
    }

    private static void assertFrame(SpawnEntityPacket packet, EntityType type, Pos pos, int style, int yawTenths) {
        assertEquals(type, packet.type());
        assertEquals(pos, packet.position());
        assertEquals(RECEPTION_TAG, packet.uuid().getMostSignificantBits());
        assertEquals(((long) yawTenths << 40) | ((long) style << 32) | Integer.toUnsignedLong(packet.entityId()),
                packet.uuid().getLeastSignificantBits());
    }

    private static final class Viewer extends PlayerConnection {
        private final Player player;
        private final List<SendablePacket> packets = new ArrayList<>();

        Viewer(String name) {
            player = new Player(this, new GameProfile(UUID.randomUUID(), name));
            setPlayer(player);
            setClientState(ConnectionState.PLAY);
            setServerState(ConnectionState.PLAY);
        }

        @Override public void sendPacket(SendablePacket packet) { packets.add(packet); }
        @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }

        List<SpawnEntityPacket> models() {
            return packets.stream().map(packet -> SendablePacket.extractServerPacket(ConnectionState.PLAY, packet))
                    .filter(SpawnEntityPacket.class::isInstance).map(SpawnEntityPacket.class::cast)
                    .filter(packet -> packet.uuid().getMostSignificantBits() == RECEPTION_TAG).toList();
        }

        boolean destroyed(List<SpawnEntityPacket> pair) {
            var ids = pair.stream().map(SpawnEntityPacket::entityId).toList();
            return packets.stream().map(packet -> SendablePacket.extractServerPacket(ConnectionState.PLAY, packet))
                    .filter(DestroyEntitiesPacket.class::isInstance).map(DestroyEntitiesPacket.class::cast)
                    .anyMatch(packet -> packet.entityIds().containsAll(ids));
        }

        ItemStack fallbackMeta(int fallbackId) {
            return packets.stream().map(packet -> SendablePacket.extractServerPacket(ConnectionState.PLAY, packet))
                    .filter(EntityMetaDataPacket.class::isInstance).map(EntityMetaDataPacket.class::cast)
                    .filter(packet -> packet.entityId() == fallbackId).map(packet ->
                            (ItemStack) packet.entries().get(MetadataDef.ItemEntity.ITEM.index()).value())
                    .findFirst().orElseThrow();
        }
    }
}
