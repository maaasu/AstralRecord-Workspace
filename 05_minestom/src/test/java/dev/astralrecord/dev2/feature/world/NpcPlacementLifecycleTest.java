package dev.astralrecord.dev2.feature.world;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Entity;
import net.minestom.server.instance.anvil.AnvilLoader;
import net.minestom.server.instance.block.Block;
import net.minestom.server.tag.Tag;
import net.minestom.server.world.DimensionType;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class NpcPlacementLifecycleTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test public void keepsBlockNpcInteractionThroughReloadAndRollsBackFailedReplacements() throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        Path root = temp.getRoot().toPath();
        var bootstrap = new JsonObject();
        var worlds = new JsonArray();
        for (String id : Worlds.availableWorlds(root)) {
            Path folder = Files.createDirectories(root.resolve(id));
            var original = manager.createInstanceContainer(new AnvilLoader(folder, DimensionType.OVERWORLD.key()));
            try {
                original.setTag(Tag.String("fixture"), id);
                original.loadChunk(0, 0).join();
                original.setBlock(1, 63, 1, Block.STONE);
                original.saveChunksToStorage().join();
                original.saveInstance().join();
            } finally {
                manager.unregisterInstance(original);
            }
            var world = coordinates();
            world.addProperty("id", id);
            world.addProperty("world_name", "plugins/AstralRecord/worlds/base/" + id);
            worlds.add(world);
        }
        bootstrap.add("worlds", worlds);
        var npc = npc("storage-1", "chest");
        var placements = new JsonArray();
        placements.add(npc);
        bootstrap.add("npcs", placements);
        var loaded = new Worlds(root, bootstrap);
        var instance = loaded.instance(Worlds.FIRST_WORLD);
        try {
            assertSame(instance, loaded.findInstance("plugins/AstralRecord/worlds/base/starlit_nox"));
            assertSame(instance, loaded.findInstance(".\\plugins\\AstralRecord\\worlds\\base\\starlit_nox"));
            assertEquals(1, loaded.npcPlacementCount());
            assertEquals(2, instance.getEntities().size());
            for (Entity entity : instance.getEntities()) assertNotNull(loaded.npc(entity));
            assertEquals(1, loaded.removeNpcEntities("storage"));
            assertEquals(1, loaded.npcPlacementCount());
            assertEquals(0, loaded.npcCount());
            assertEquals(0, instance.getEntities().size());
            loaded.prepareNpcs(placements);
            loaded.replaceNpcs(placements);
            assertEquals(2, instance.getEntities().size());

            var broken = new JsonArray();
            broken.add(npc("different-id", "villager"));
            broken.add(npc("different-id", "villager"));
            assertThrows(IllegalArgumentException.class, () -> loaded.replaceNpcs(broken));
            assertEquals(1, loaded.npcCount());
            assertEquals(2, instance.getEntities().size());
            for (Entity entity : instance.getEntities()) assertEquals(npc, loaded.npc(entity));
        } finally {
            loaded.replaceNpcs(new JsonArray());
            for (String id : loaded.names()) manager.unregisterInstance(loaded.instance(id));
        }
    }

    private static JsonObject npc(String id, String entityType) {
        var npc = coordinates();
        npc.addProperty("id", id);
        npc.addProperty("template", "storage");
        npc.addProperty("name", "倉庫");
        npc.addProperty("world_id", Worlds.FIRST_WORLD);
        npc.addProperty("entity_type", entityType);
        return npc;
    }

    private static JsonObject coordinates() {
        var row = new JsonObject();
        row.addProperty("x", 1);
        row.addProperty("y", 64);
        row.addProperty("z", 1);
        row.addProperty("yaw", 0);
        row.addProperty("pitch", 0);
        return row;
    }
}
