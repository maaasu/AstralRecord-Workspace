package dev.astralrecord.dev2.feature.world;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import net.kyori.adventure.nbt.BinaryTagIO;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.instance.block.Block;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class WorldsPlacementTest {
    private static final Pos SPAWN = new Pos(1, 64, 1, 90, 0);
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @BeforeClass
    public static void registries() {
        MinecraftServer.init();
    }

    @Test
    public void loadsPaperRegionsAndKeepsPreviousNpcLayoutOnFailedReload() throws Exception {
        Path root = temporary.getRoot().toPath();
        var definitions = new JsonArray();
        for (String id : new String[]{"starlit_nox", "skyhaven_isle", "skill_tree", "server_record"}) {
            boolean legacy = id.equals("server_record");
            definitions.add(worldDefinition(id));
            createTerrain(Files.createDirectory(root.resolve(id)), legacy);
        }
        var spawns = new JsonArray();
        for (String id : Worlds.availableWorlds(root, definitions)) {
            var spawn = position(SPAWN);
            spawn.addProperty("id", id);
            spawns.add(spawn);
        }
        var bootstrap = new JsonObject();
        bootstrap.add("worlds", spawns);
        bootstrap.add("npcs", npcs(npc("storage", "chest", SPAWN)));

        Worlds worlds = new Worlds(root, bootstrap, definitions);
        try {
            assertEquals("server_record", worlds.resolve("plugins\\AstralRecord\\worlds\\base\\server_record"));
            assertTrue(worlds.isBase("server_record"));
            worlds.prepareChallengeEntrance("challenge_gate", SPAWN);
            assertFalse(worlds.contains("challenge_gate"));
            Path challengeFolder = Files.createDirectory(root.resolve("challenge_gate"));
            assertThrows(IOException.class, () -> worlds.prepareChallengeEntrance("challenge_gate", SPAWN));
            assertFalse(worlds.contains("challenge_gate"));
            createTerrain(challengeFolder, false);
            assertThrows(IllegalStateException.class,
                    () -> worlds.prepareChallengeEntrance("challenge_gate", SPAWN.add(32, 0, 0)));
            assertFalse(worlds.contains("challenge_gate"));
            worlds.prepareChallengeEntrance("challenge_gate", SPAWN);
            assertFalse(worlds.isFixedPlacementWorld("challenge_gate"));
            var changed = definitions.deepCopy();
            var recordDefinition = changed.get(3).getAsJsonObject();
            recordDefinition.addProperty("baseWorldPath", "plugins/AstralRecord/worlds/hub/records");
            recordDefinition.addProperty("worldType", "HUB");
            worlds.replaceDefinitions(Map.of("server_record", SPAWN.add(1, 0, 0)), changed);
            assertFalse(worlds.isBase("server_record"));
            assertEquals("plugins/AstralRecord/worlds/hub/records", worlds.paperWorldName("server_record"));
            assertEquals("server_record", worlds.resolve("plugins/AstralRecord/worlds/hub/records"));
            assertEquals(SPAWN.add(1, 0, 0), worlds.spawn("server_record"));
            assertEquals(SPAWN, worlds.spawn("challenge_gate"));
            assertFalse(worlds.playerTravelWorlds().contains("server_record"));
            var record = worlds.instance("server_record");
            assertEquals(Block.STONE, record.getBlock(1, 63, 1));
            Set<Entity> previous = Set.copyOf(record.getEntities());
            assertEquals(4, previous.size());

            Pos moved = SPAWN.add(2, 0, 0);
            var replacement = npc("storage", "chest", moved);
            assertThrows(IllegalArgumentException.class, () -> worlds.replaceNpcs(npcs(replacement,
                    npc("invalid", "missing_entity_type", moved))));
            assertEquals(previous, Set.copyOf(record.getEntities()));
            assertEquals(2, previous.stream().filter(entity -> worlds.npc(entity) != null).count());

            worlds.replaceNpcs(npcs(replacement));
            assertTrue(previous.stream().allMatch(Entity::isRemoved));
            for (Entity retired : previous) assertNull(worlds.npc(retired));
            assertEquals(1, worlds.npcCount());
            worlds.replaceNpcs(new JsonArray());
            assertTrue(record.getEntities().isEmpty());
        } finally {
            for (String id : worlds.names()) MinecraftServer.getInstanceManager().unregisterInstance(worlds.instance(id));
        }
    }

    private static JsonObject worldDefinition(String id) {
        var definition = new JsonObject();
        definition.addProperty("id", id);
        definition.addProperty("baseWorldPath", "plugins/AstralRecord/worlds/base/" + id);
        definition.addProperty("worldType", "BASE");
        return definition;
    }

    private static JsonObject position(Pos pos) {
        var data = new JsonObject();
        data.addProperty("x", pos.x());
        data.addProperty("y", pos.y());
        data.addProperty("z", pos.z());
        data.addProperty("yaw", pos.yaw());
        data.addProperty("pitch", pos.pitch());
        return data;
    }

    private static JsonObject npc(String id, String type, Pos pos) {
        var placement = position(pos);
        placement.addProperty("id", id);
        placement.addProperty("entity_type", type);
        placement.addProperty("world_id", "server_record");
        placement.addProperty("template", id);
        placement.addProperty("name", id);
        return placement;
    }

    private static JsonArray npcs(JsonObject... placements) {
        var entries = new JsonArray();
        for (JsonObject placement : placements) entries.add(placement);
        return entries;
    }

    private static void createTerrain(Path folder, boolean legacy) throws Exception {
        Files.createDirectories(folder.resolve(legacy ? "region" : "dimensions/minecraft/overworld/region"));
        BinaryTagIO.writer().write(CompoundBinaryTag.empty(), folder.resolve("level.dat"), BinaryTagIO.Compression.GZIP);
        var instance = MinecraftServer.getInstanceManager().createInstanceContainer(Worlds.anvilLoader(folder));
        try {
            instance.loadChunk(SPAWN).join();
            instance.setBlock(1, 63, 1, Block.STONE);
            instance.saveChunksToStorage().join();
        } finally {
            MinecraftServer.getInstanceManager().unregisterInstance(instance);
        }
    }
}
