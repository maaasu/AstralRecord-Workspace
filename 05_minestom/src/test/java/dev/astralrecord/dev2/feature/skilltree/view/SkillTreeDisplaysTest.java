package dev.astralrecord.dev2.feature.skilltree.view;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.BlockDisplayMeta;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.packet.server.play.EntityMetaDataPacket;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import java.util.Map;
import net.minestom.server.coordinate.Pos;
import org.junit.Test;
import static dev.astralrecord.dev2.feature.skilltree.view.SkillTreeViewPlan.Presentation.*;
import static org.junit.Assert.*;

public class SkillTreeDisplaysTest {
    private static SkillTreeDisplays.Evaluated fixture(String generation, Map<String, SkillTreeViewPlan.Presentation> states) {
        var definition = new JsonObject();
        definition.addProperty("rootNodeId", "1");
        var nodes = new JsonArray();
        var positions = new JsonArray();
        for (int id = 1; id <= 52; id++) {
            var node = new JsonObject();
            node.addProperty("nodeId", Integer.toString(id));
            node.addProperty("name", "ノード " + id);
            node.addProperty("icon", "BOOK");
            if (id == 1) {
                var condition = new JsonObject();
                condition.addProperty("playerLevel", 12);
                node.add("unlockCondition", condition);
            }
            nodes.add(node);
            var point = new JsonObject();
            point.addProperty("nodeId", Integer.toString(id));
            point.addProperty("world", id == 52 ? "other-world" : "tree");
            point.addProperty("x", id == 51 ? 28 : 0);
            point.addProperty("y", 0);
            point.addProperty("z", 0);
            positions.add(point);
        }
        definition.add("nodes", nodes);
        definition.add("positions", positions);
        definition.add("edges", new JsonArray());
        return new SkillTreeDisplays.Evaluated(SkillTreeViewPlan.fromCanonicalDefinition("known", definition),
                new SkillTreeViewPlan.Viewer(generation, states));
    }

    @Test public void outsideWorldOrDistanceAndUnloadedOrUnverifiedAreNotRendered() {
        var active = fixture("known", Map.of("1", UNLOCKED, "51", AVAILABLE, "52", AVAILABLE));
        assertEquals(Map.of("1", UNLOCKED), SkillTreeDisplays.nearest(active, "tree", Pos.ZERO, p -> true).presentations());
        assertTrue(SkillTreeDisplays.nearest(active, "tree", Pos.ZERO, p -> false).presentations().isEmpty());
        assertTrue(SkillTreeDisplays.nearest(fixture("other", Map.of("1", AVAILABLE)), "tree", Pos.ZERO,
                p -> true).presentations().isEmpty());
    }

    @Test public void evenColocatedNodesCannotExceedPerViewerCap() {
        var states = new HashMap<String, SkillTreeViewPlan.Presentation>();
        for (int i = 1; i <= 50; i++) states.put(Integer.toString(i), BLOCKED);
        var active = fixture("known", states);
        var selected = SkillTreeDisplays.nearest(active, "tree", Pos.ZERO, p -> true);
        assertEquals(48, selected.presentations().size());
        assertEquals(selected, SkillTreeDisplays.nearest(active, "tree", Pos.ZERO, p -> true));
    }

    @Test public void displayPacketsArePrivateStableAndRemoved() {
        MinecraftServer.init();
        var owner = new Recorder("Owner");
        var neighbor = new Recorder("Neighbor");
        var cache = new HashMap<String, SkillTreeDisplays.Visual>();
        var position = new SkillTreeViewPlan.Position("tree", 2, 64, 3);
        var node = new SkillTreeViewPlan.Node("1", "メディテーション", "CAMPFIRE", position, AVAILABLE);
        SkillTreeDisplays.show(owner.player, cache, node);
        var spawns = owner.packets.stream().filter(SpawnEntityPacket.class::isInstance)
                .map(SpawnEntityPacket.class::cast).toList();
        assertEquals(List.of(EntityType.ITEM_DISPLAY, EntityType.TEXT_DISPLAY), spawns.stream().map(SpawnEntityPacket::type).toList());
        assertEquals(new Pos(2, 65.15, 3), spawns.getFirst().position());
        assertTrue(neighbor.packets.isEmpty());
        owner.packets.clear();
        SkillTreeDisplays.show(owner.player, cache,
                new SkillTreeViewPlan.Node("1", node.name(), node.icon(), position, UNLOCKED));
        assertFalse(owner.packets.stream().anyMatch(SpawnEntityPacket.class::isInstance));
        SkillTreeDisplays.hide(owner.player, cache.remove("1"));
        var destruction = owner.packets.stream().filter(DestroyEntitiesPacket.class::isInstance)
                .map(DestroyEntitiesPacket.class::cast).findFirst().orElseThrow();
        assertEquals(spawns.stream().map(SpawnEntityPacket::entityId).toList(), destruction.entityIds());
        assertTrue(neighbor.packets.isEmpty());
    }

    @Test public void bedrockNodeGetsPrivateTapTargetAndAllPacketsAreRetired() {
        MinecraftServer.init();
        var owner = new Recorder(".Bedrock");
        var neighbor = new Recorder("Observer");
        var cache = new HashMap<String, SkillTreeDisplays.Visual>();
        var node = new SkillTreeViewPlan.Node("1047", "Root", "CAMPFIRE",
                new SkillTreeViewPlan.Position("tree", 1, 64, 1), AVAILABLE);
        SkillTreeDisplays.show(owner.player, cache, node);
        var spawns = owner.packets.stream().filter(SpawnEntityPacket.class::isInstance)
                .map(SpawnEntityPacket.class::cast).toList();
        assertEquals(List.of(EntityType.ITEM_DISPLAY, EntityType.TEXT_DISPLAY, EntityType.INTERACTION),
                spawns.stream().map(SpawnEntityPacket::type).toList());
        assertNotNull(cache.get("1047").interaction());
        assertTrue(neighbor.packets.isEmpty());
        SkillTreeDisplays.hide(owner.player, cache.remove("1047"));
        var removed = owner.packets.stream().filter(DestroyEntitiesPacket.class::isInstance)
                .map(DestroyEntitiesPacket.class::cast).findFirst().orElseThrow();
        assertEquals(spawns.stream().map(SpawnEntityPacket::entityId).toList(), removed.entityIds());
        assertTrue(neighbor.packets.isEmpty());
    }

    @Test public void nodeFacesViewerAndDisplaysLevelRequirementFromMaster() {
        MinecraftServer.init();
        var owner = new Recorder("Owner");
        var cache = new HashMap<String, SkillTreeDisplays.Visual>();
        var active = fixture("known", Map.of("1", CONDITION_BLOCKED));
        var node = active.plan().project("tree", ignored -> true, active.viewer()).orElseThrow().nodes().getFirst();
        SkillTreeDisplays.show(owner.player, cache, node);
        var display = cache.get("1");
        var item = (ItemDisplayMeta) display.icon().getEntityMeta();
        assertEquals(BillboardConstraints.CENTER, item.getBillboardRenderConstraints());
        assertEquals(ItemDisplayMeta.DisplayContext.FIXED, item.getDisplayContext());
        var text = (TextDisplayMeta) display.label().getEntityMeta();
        assertEquals(BillboardConstraints.CENTER, text.getBillboardRenderConstraints());
        assertEquals(160, text.getLineWidth());
        assertEquals(0, text.getBackgroundColor());
        assertTrue(text.isShadow());
        assertEquals("ノード 1\n未解放・必要条件未達\n必要レベル: 12",
                PlainTextComponentSerializer.plainText().serialize(text.getText()));
    }

    @Test public void javaEdgeSpawnsPrivateBlockUpdatesStateAndRetiresIt() {
        MinecraftServer.init();
        var owner = new Recorder("Owner");
        var neighbor = new Recorder("Neighbor");
        var cache = new HashMap<SkillTreeDisplays.EdgeKey, SkillTreeDisplays.JavaEdge>();
        var key = new SkillTreeDisplays.EdgeKey("left", "right");
        var from = new Pos(2, 64, 3);
        var to = new Pos(2, 64, 7);
        var locked = new SkillTreeDisplays.EdgePacket(from, to, SkillTreeViewPlan.Connection.LOCKED);
        SkillTreeDisplays.reconcileJavaEdges(owner.player, cache, Map.of(key, locked));
        var edge = owner.packets.stream().filter(SpawnEntityPacket.class::isInstance)
                .map(SpawnEntityPacket.class::cast).findFirst().orElseThrow();
        assertEquals(EntityType.BLOCK_DISPLAY, edge.type());
        assertEquals(from.add(0, .02, 0), edge.position());
        var meta = (BlockDisplayMeta) cache.get(key).display().getEntityMeta();
        assertEquals(4d, meta.getScale().x(), 0.00001);
        assertArrayEquals(new float[]{0, (float) -Math.sqrt(.5), 0, (float) Math.sqrt(.5)},
                meta.getLeftRotation(), .00001f);
        assertEquals(Block.RED_STAINED_GLASS, meta.getBlockStateId());
        assertTrue(neighbor.packets.isEmpty());

        owner.packets.clear();
        SkillTreeDisplays.reconcileJavaEdges(owner.player, cache, Map.of(key, locked));
        assertTrue(owner.packets.isEmpty());
        SkillTreeDisplays.reconcileJavaEdges(owner.player, cache, Map.of(key,
                new SkillTreeDisplays.EdgePacket(from, to, SkillTreeViewPlan.Connection.UNLOCKED)));
        assertEquals(edge.entityId(), cache.get(key).display().getEntityId());
        assertEquals(Block.LIME_STAINED_GLASS, meta.getBlockStateId());
        assertTrue(owner.packets.stream().allMatch(EntityMetaDataPacket.class::isInstance));
        assertFalse(owner.packets.isEmpty());

        owner.packets.clear();
        SkillTreeDisplays.reconcileJavaEdges(owner.player, cache, Map.of());
        assertTrue(cache.isEmpty());
        var removed = owner.packets.stream().filter(DestroyEntitiesPacket.class::isInstance)
                .map(DestroyEntitiesPacket.class::cast).findFirst().orElseThrow();
        assertEquals(List.of(edge.entityId()), removed.entityIds());
        assertTrue(neighbor.packets.isEmpty());
    }

    @Test public void failedLoadRetriesInSameVisitAndRetiredVisitCannotPublish() throws Exception {
        var load = new SkillTreeDisplays.PreviewLoad();
        var expected = fixture("known", Map.of("1", UNLOCKED));
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        SkillTreeDisplays.PreviewReader read = () -> {
            if (calls.incrementAndGet() == 1) throw new java.io.IOException("fixture");
            return java.util.Optional.of(expected);
        };
        assertTrue(load.poll(0, read).isEmpty());
        for (int spin = 0; spin < 400 && calls.get() < 1; spin++) Thread.sleep(5);
        assertEquals(1, calls.get());
        assertTrue(load.poll(199, read).isEmpty());
        assertEquals(1, calls.get());
        for (int spin = 0; spin < 400 && load.current().isEmpty(); spin++) {
            load.poll(200, read);
            Thread.sleep(5);
        }
        assertEquals(2, calls.get());
        assertEquals(java.util.Optional.of(expected), load.current());
        load.close();
        assertTrue(load.poll(1000, read).isEmpty());
        assertEquals(2, calls.get());
    }

    private static final class Recorder extends PlayerConnection {
        final List<SendablePacket> packets = new ArrayList<>();
        final Player player;
        Recorder(String name) { player = new Player(this, new GameProfile(UUID.randomUUID(), name)); }
        @Override public void sendPacket(SendablePacket packet) { packets.add(packet); }
        @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
    }

    @Test public void viewDefaultsOnButCanBeDisabledWithoutEnablingWrites() {
        var key = "astralrecord.skilltree.preview";
        var prior = System.getProperty(key);
        try {
            System.clearProperty(key);
            assertTrue(SkillTreeDisplays.previewEnabled());
            assertTrue(SkillTreeDisplays.displayEnabled(true));
            assertFalse(SkillTreeDisplays.unlockEnabled());
            System.setProperty(key, "false");
            assertFalse(SkillTreeDisplays.previewEnabled());
            assertFalse(SkillTreeDisplays.displayEnabled(true));
        } finally {
            if (prior == null) System.clearProperty(key);
            else System.setProperty(key, prior);
        }
    }
    @Test public void savedModifiersLoadByDefaultWithoutEnablingUnlockWrites() {
        var preview = "astralrecord.skilltree.preview";
        var modifiers = "astralrecord.skilltree.modifiers";
        var unlock = "astralrecord.skilltree.unlock";
        var keys = java.util.List.of(preview, modifiers, unlock);
        var prior = new java.util.HashMap<String, String>();
        for (var key : keys) prior.put(key, System.clearProperty(key));
        try {
            assertTrue(SkillTreeDisplays.modifiersEnabled());
            assertFalse(SkillTreeDisplays.unlockEnabled());
            System.setProperty(unlock, "true");
            assertFalse(SkillTreeDisplays.unlockEnabled());
            System.setProperty(preview, "false");
            assertTrue(SkillTreeDisplays.modifiersEnabled());
            assertFalse(SkillTreeDisplays.previewEnabled());
            assertFalse(SkillTreeDisplays.unlockEnabled());
            System.setProperty(preview, "true");
            assertTrue(SkillTreeDisplays.unlockEnabled());
            System.setProperty(modifiers, "false");
            assertFalse(SkillTreeDisplays.modifiersEnabled());
            assertFalse(SkillTreeDisplays.unlockEnabled());
        } finally {
            for (var key : keys) {
                var value = prior.get(key);
                if (value == null) System.clearProperty(key);
                else System.setProperty(key, value);
            }
        }
    }

}
