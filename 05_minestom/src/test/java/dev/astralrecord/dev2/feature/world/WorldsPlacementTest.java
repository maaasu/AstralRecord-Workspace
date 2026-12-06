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
    public void loadsCategorizedTerrainByMasterIdAndKeepsFlatFallback() throws Exception {
        Path root = temporary.newFolder("worlds").toPath();
        var definitions = new JsonArray();
        definitions.add(worldDefinition("starlit_nox"));
        definitions.add(worldDefinition("skyhaven_isle", "hub/skyhaven_isle", "HUB"));
        definitions.add(worldDefinition("skill_tree", "hub/skill_tree", "HUB"));
        definitions.add(worldDefinition("builder_flat_world", "overworld/super_flat", "OVERWORLD"));
        definitions.add(worldDefinition("arena_template", "boss_field/arena_template", "BOSS_FIELD"));
        definitions.add(worldDefinition("arena_flat", "boss_field/arena_flat", "BOSS_FIELD"));
        definitions.add(worldDefinition("parent_segment", "overworld/../base/starlit_nox", "BASE"));
        definitions.add(worldDefinition("dot_segment", "base/./starlit_nox", "BASE"));
        var absolute = worldDefinition("absolute_path");
        absolute.addProperty("baseWorldPath", root.resolve("base/starlit_nox").toAbsolutePath().toString());
        definitions.add(absolute);

        createTerrain(root.resolve("base/starlit_nox"), false);
        createTerrain(root.resolve("hub/skyhaven_isle"), false);
        createTerrain(root.resolve("skill_tree"), false);
        createTerrain(root.resolve("builder_flat_world"), false);
        createTerrain(root.resolve("overworld/super_flat"), true, Block.GOLD_BLOCK);
        createTerrain(root.resolve("boss_field/arena_template"), true);
        createTerrain(root.resolve("boss_field/arena_flat"), true, Block.GOLD_BLOCK);
        createTerrain(root.resolve("arena_flat"), false);

        var available = Worlds.availableWorlds(root, definitions);
        assertEquals(Set.of("starlit_nox", "skyhaven_isle", "skill_tree", "builder_flat_world", "arena_flat"),
                Set.copyOf(available));
        var spawns = new JsonArray();
        for (String id : available) {
            var spawn = position(SPAWN);
            spawn.addProperty("id", id);
            spawns.add(spawn);
        }
        var bootstrap = new JsonObject();
        bootstrap.add("worlds", spawns);
        bootstrap.add("npcs", new JsonArray());

        var worlds = new Worlds(root, bootstrap, definitions);
        try {
            assertEquals("builder_flat_world", worlds.resolve("super_flat"));
            assertEquals(Block.GOLD_BLOCK, worlds.instance("builder_flat_world").getBlock(1, 63, 1));
            assertEquals(Block.STONE, worlds.instance("skill_tree").getBlock(1, 63, 1));
            assertEquals(Block.STONE, worlds.instance("arena_flat").getBlock(1, 63, 1));
            assertFalse(worlds.contains("arena_template"));
        } finally {
            for (String id : worlds.names()) MinecraftServer.getInstanceManager().unregisterInstance(worlds.instance(id));
        }

        definitions.add(worldDefinition("another_flat_world", "overworld/super_flat", "OVERWORLD"));
        assertThrows(IllegalArgumentException.class, () -> Worlds.availableWorlds(root, definitions));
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
        return worldDefinition(id, "base/" + id, "BASE");
    }

    private static JsonObject worldDefinition(String id, String path, String type) {
        var definition = new JsonObject();
        definition.addProperty("id", id);
        definition.addProperty("baseWorldPath", "plugins/AstralRecord/worlds/" + path);
        definition.addProperty("worldType", type);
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
        createTerrain(folder, legacy, Block.STONE);
    }

    private static void createTerrain(Path folder, boolean legacy, Block block) throws Exception {
        Files.createDirectories(folder.resolve(legacy ? "region" : "dimensions/minecraft/overworld/region"));
        BinaryTagIO.writer().write(CompoundBinaryTag.empty(), folder.resolve("level.dat"), BinaryTagIO.Compression.GZIP);
        var instance = MinecraftServer.getInstanceManager().createInstanceContainer(Worlds.anvilLoader(folder));
        try {
            instance.loadChunk(SPAWN).join();
            instance.setBlock(1, 63, 1, block);
            instance.saveChunksToStorage().join();
        } finally {
            MinecraftServer.getInstanceManager().unregisterInstance(instance);
        }
    }
}
