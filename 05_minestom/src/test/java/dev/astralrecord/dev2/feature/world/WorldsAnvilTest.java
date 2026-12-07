package dev.astralrecord.dev2.feature.world;

import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;
import net.kyori.adventure.nbt.BinaryTagIO;
import net.kyori.adventure.nbt.BinaryTagTypes;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.nbt.ListBinaryTag;
import net.kyori.adventure.nbt.StringBinaryTag;
import net.minestom.server.MinecraftServer;
import net.minestom.server.instance.anvil.AnvilLoader;
import net.minestom.server.instance.block.Block;
import net.minestom.server.world.DimensionType;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** 26.3の実ローダーを使用。実ワールドやクライアントを使わない地形の回帰試験。 */
public final class WorldsAnvilTest {
    private static final int SECTOR = 4096;
    private static final String SIGN_MESSAGE = "エリヴァへ";
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test public void externalChunkConversionKeepsBlockPropertiesAndSignDataThroughWorldLoader()
            throws Exception {
        MinecraftServer.init();
        Path worldRoot = temporary.getRoot().toPath();
        var worldIds = Worlds.availableWorlds(worldRoot);
        var startup = new JsonObject();
        var worldDefs = new JsonArray();
        var front = CompoundBinaryTag.builder().put("messages", ListBinaryTag.builder(BinaryTagTypes.STRING)
                .add(StringBinaryTag.stringBinaryTag(SIGN_MESSAGE))
                .add(StringBinaryTag.stringBinaryTag(""))
                .add(StringBinaryTag.stringBinaryTag(""))
                .add(StringBinaryTag.stringBinaryTag("")).build()).build();

        for (String id : worldIds) {
            Path folder = Files.createDirectories(worldRoot.resolve(id));
            BinaryTagIO.writer().write(CompoundBinaryTag.empty(), folder.resolve("level.dat"),
                    BinaryTagIO.Compression.GZIP);
            var writer = new AnvilLoader(folder, DimensionType.OVERWORLD.key());
            var instance = MinecraftServer.getInstanceManager().createInstanceContainer(writer);
            try {
                var chunk = instance.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
                instance.setBlock(0, 64, 0, Block.STONE);
                if (id.equals(Worlds.FIRST_WORLD)) {
                    instance.setBlock(1, 64, 1, Block.OAK_STAIRS.withProperty("facing", "west"));
                    instance.setBlock(2, 64, 1, Block.OAK_LOG.withProperty("axis", "x"));
                    instance.setBlock(3, 65, 1, Block.SNOW.withProperty("layers", "5"));
                    instance.setBlock(4, 64, 1, Block.OAK_SIGN.withProperty("rotation", "9")
                            .withNbt(CompoundBinaryTag.builder().put("front_text", front).build()));
                }
                instance.saveChunkToStorage(chunk).get(5, TimeUnit.SECONDS);
            } finally {
                instance.unloadChunk(0, 0);
                MinecraftServer.getInstanceManager().unregisterInstance(instance);
            }
            JsonObject world = new JsonObject();
            world.addProperty("id", id);
            world.addProperty("x", 0);
            world.addProperty("y", 64);
            world.addProperty("z", 0);
            world.addProperty("yaw", 90);
            world.addProperty("pitch", 0);
            worldDefs.add(world);
        }

        Path regionDir = worldRoot.resolve(Worlds.FIRST_WORLD)
                .resolve("dimensions/minecraft/overworld/region");
        Path region = regionDir.resolve("r.0.0.mca");
        byte[] expectedNbt = externalizeFirstChunk(region);
        byte[] backupBytes = Files.readAllBytes(region);
        Path backup = Files.write(regionDir.resolve("r.backup.0.mca"), backupBytes);
        startup.add("worlds", worldDefs);
        startup.add("npcs", new JsonArray());

        var masters = worldDefs.deepCopy();
        for (var row : masters) {
            var world = row.getAsJsonObject();
            var id = world.get("id").getAsString();
            world.addProperty("baseWorldPath", id);
            world.addProperty("worldType", id.equals(Worlds.FIRST_WORLD) ? "BASE" : "HUB");
            world.addProperty("showSpawnParticle", id.equals(Worlds.FIRST_WORLD));
        }
        Worlds worlds = new Worlds(worldRoot, startup, masters);
        try {
            var first = worlds.instance(Worlds.FIRST_WORLD);
            assertEquals(worlds.spawn(Worlds.FIRST_WORLD), worlds.particleSpawn(first));
            assertNull(worlds.particleSpawn(worlds.instance("skill_tree")));
            masters.get(0).getAsJsonObject().addProperty("showSpawnParticle", false);
            worlds.replaceDefinitions(java.util.Map.of(), masters);
            assertNull(worlds.particleSpawn(first));
            assertEquals("west", first.getBlock(1, 64, 1).getProperty("facing"));
            assertEquals("x", first.getBlock(2, 64, 1).getProperty("axis"));
            assertEquals("5", first.getBlock(3, 65, 1).getProperty("layers"));
            Block sign = first.getBlock(4, 64, 1);
            assertEquals("9", sign.getProperty("rotation"));
            assertEquals(SIGN_MESSAGE, sign.nbtOrEmpty().getCompound("front_text")
                    .getList("messages", BinaryTagTypes.STRING).getString(0));
            byte[] normalized = Files.readAllBytes(region);
            assertArrayEquals(expectedNbt, readInternalZlib(normalized));
            assertEquals(0, AnvilCompatibility.prepare(regionDir));
            assertArrayEquals(normalized, Files.readAllBytes(region));
            assertArrayEquals("座標名ではない退避ファイルは変更しない", backupBytes, Files.readAllBytes(backup));
        } finally {
            for (String id : worldIds) {
                var instance = worlds.instance(id);
                instance.unloadChunk(0, 0);
                MinecraftServer.getInstanceManager().unregisterInstance(instance);
            }
        }
    }

    @Test public void singleNonAirStatePaletteLoadsFrom26_3Anvil() throws Exception {
        MinecraftServer.init();
        Path worldRoot = temporary.getRoot().toPath();
        BinaryTagIO.writer().write(CompoundBinaryTag.empty(), worldRoot.resolve("level.dat"),
                BinaryTagIO.Compression.GZIP);

        var manager = MinecraftServer.getInstanceManager();
        var writer = manager.createInstanceContainer(new AnvilLoader(worldRoot, DimensionType.OVERWORLD.key()));
        try {
            var chunk = writer.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
            // Create a non-air section so the reader result cannot silently look like
            // a valid empty section when the palette entry shape is mishandled.
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    for (int y = 0; y < 16; y++) {
                        writer.setBlock(x, 64 + y, z, Block.STONE);
                    }
                }
            }
            writer.saveChunkToStorage(chunk).get(5, TimeUnit.SECONDS);
        } finally {
            writer.unloadChunk(0, 0);
            manager.unregisterInstance(writer);
        }

        Path region = worldRoot.resolve("dimensions/minecraft/overworld/region/r.0.0.mca");
        var chunkNbt = BinaryTagIO.reader().read(new ByteArrayInputStream(readInternalZlib(
                Files.readAllBytes(region))));
        var sections = ListBinaryTag.builder(BinaryTagTypes.COMPOUND);
        boolean patched = false;
        for (var rawSection : chunkNbt.getList("sections", BinaryTagTypes.COMPOUND)) {
            var section = (CompoundBinaryTag) rawSection;
            if (section.getByte("Y") == 4) {
                var blockStates = section.getCompound("block_states");
                assertEquals(1, blockStates.getList("palette").size());
                var stringPalette = ListBinaryTag.builder(BinaryTagTypes.STRING)
                        .add(StringBinaryTag.stringBinaryTag("minecraft:stone")).build();
                var legacyStates = withTag(blockStates, "palette", stringPalette);
                legacyStates = withoutTag(legacyStates, "data");
                var legacySection = withTag(section, "block_states", legacyStates);
                sections.add(legacySection);
                patched = true;
            } else {
                sections.add(section);
            }
        }
        assertTrue("expected to patch the all-stone section", patched);
        writeRegionChunk(region, withTag(chunkNbt, "sections", sections.build()));

        var rewritten = BinaryTagIO.reader().read(new ByteArrayInputStream(readInternalZlib(Files.readAllBytes(region))));
        var stoneSection = rewritten.getList("sections", BinaryTagTypes.COMPOUND).stream()
                .map(tag -> (CompoundBinaryTag) tag)
                .filter(section -> section.getByte("Y") == 4)
                .findFirst().orElseThrow();
        assertTrue("fixture must emulate the 26.3 string block-state palette",
                stoneSection.getCompound("block_states").getList("palette").get(0) instanceof StringBinaryTag);

        var reader = manager.createInstanceContainer(new AnvilLoader(worldRoot, DimensionType.OVERWORLD.key()));
        try {
            reader.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
            assertEquals(Block.STONE, reader.getBlock(8, 72, 8));
        } finally {
            reader.unloadChunk(0, 0);
            manager.unregisterInstance(reader);
        }
    }

    @Test public void canonicalNegativeRegionNameStillReportsDamagedHeader() throws Exception {
        var root = temporary.getRoot().toPath();
        var damaged = Files.write(root.resolve("r.-1.0.mca"), new byte[] {1});
        var failure = assertThrows(java.io.IOException.class, () -> AnvilCompatibility.prepare(root));
        assertTrue(failure.getMessage(), failure.getMessage().contains(damaged.getFileName().toString()));
        assertArrayEquals(new byte[] {1}, Files.readAllBytes(damaged));
    }

    @Test public void emptyOptionalSpawnDoesNotCloseOtherWorlds() throws Exception {
        checkMissingSpawn("arneria_island");
    }

    @Test public void emptyRequiredSpawnStillFailsStartupAndReleasesLoadedWorlds() throws Exception {
        checkMissingSpawn("skill_tree");
    }

    private void checkMissingSpawn(String empty) throws Exception {
        MinecraftServer.init();
        Path root = temporary.getRoot().toPath();
        var startup = new JsonObject();
        var definitions = new JsonArray();
        for (String id : java.util.List.of(Worlds.FIRST_WORLD, "skill_tree", "skyhaven_isle", "arneria_island")) {
            Path terrain = Files.createDirectories(root.resolve(id));
            BinaryTagIO.writer().write(CompoundBinaryTag.empty(), terrain.resolve("level.dat"),
                    BinaryTagIO.Compression.GZIP);
            Files.createDirectories(terrain.resolve("dimensions/minecraft/overworld/region"));
            if (!id.equals(empty)) writeSpawn(terrain);
            JsonObject row = new JsonObject();
            row.addProperty("id", id);
            row.addProperty("baseWorldPath", id);
            row.addProperty("worldType", id.equals("arneria_island") ? "OVERWORLD" : "HUB");
            row.addProperty("x", 0);
            row.addProperty("y", 64);
            row.addProperty("z", 0);
            row.addProperty("yaw", 90);
            row.addProperty("pitch", 0);
            definitions.add(row);
        }
        startup.add("worlds", definitions);
        startup.add("npcs", new JsonArray());
        var manager = MinecraftServer.getInstanceManager();
        var original = java.util.Set.copyOf(manager.getInstances());
        try {
            if (empty.equals("skill_tree")) {
                var failure = assertThrows(IllegalStateException.class,
                        () -> new Worlds(root, startup, definitions));
                assertTrue(failure.getMessage().contains("skill_tree"));
                assertEquals(original.size(), manager.getInstances().size());
            } else {
                var worlds = new Worlds(root, startup, definitions);
                assertFalse(worlds.contains("arneria_island"));
                assertEquals(3, worlds.names().size());
                assertEquals(original.size() + 3, manager.getInstances().size());
            }
        } finally {
            for (var instance : java.util.List.copyOf(manager.getInstances())) {
                if (!original.contains(instance)) manager.unregisterInstance(instance);
            }
        }
    }

    private static void writeSpawn(Path folder) throws Exception {
        var manager = MinecraftServer.getInstanceManager();
        var instance = manager.createInstanceContainer(new AnvilLoader(folder, DimensionType.OVERWORLD.key()));
        try {
            var chunk = instance.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
            instance.setBlock(0, 64, 0, Block.STONE);
            instance.saveChunkToStorage(chunk).get(5, TimeUnit.SECONDS);
        } finally {
            instance.unloadChunk(0, 0);
            manager.unregisterInstance(instance);
        }
    }

    private static byte[] externalizeFirstChunk(Path file) throws Exception {
        byte[] original = Files.readAllBytes(file);
        byte[] expected = readInternalZlib(original);
        ByteBuffer bytes = ByteBuffer.wrap(original);
        int offset = (bytes.getInt(0) >>> 8) * SECTOR;
        int size = bytes.getInt(offset);
        Files.write(file.resolveSibling("c.0.0.mcc"),
                java.util.Arrays.copyOfRange(original, offset + 5, offset + 4 + size));
        bytes.putInt(offset, 1);
        bytes.put(offset + 4, (byte) (0x80 | 2));
        Files.write(file, original);
        return expected;
    }

    private static byte[] readInternalZlib(byte[] original) throws Exception {
        ByteBuffer bytes = ByteBuffer.wrap(original);
        int offset = (bytes.getInt(0) >>> 8) * SECTOR;
        int size = bytes.getInt(offset);
        assertEquals(2, bytes.get(offset + 4));
        try (var input = new InflaterInputStream(new ByteArrayInputStream(original, offset + 5, size - 1))) {
            return input.readAllBytes();
        }
    }

    private static void writeRegionChunk(Path region, CompoundBinaryTag chunk) throws Exception {
        var raw = new ByteArrayOutputStream();
        BinaryTagIO.writer().write(chunk, raw);
        var compressed = new ByteArrayOutputStream();
        try (var deflater = new DeflaterOutputStream(compressed)) {
            deflater.write(raw.toByteArray());
        }
        int sectors = Math.ceilDiv(compressed.size() + 5, SECTOR);
        byte[] bytes = new byte[(2 + sectors) * SECTOR];
        var buffer = ByteBuffer.wrap(bytes);
        buffer.putInt(0, (2 << 8) | sectors);
        buffer.putInt(SECTOR, 0);
        int offset = 2 * SECTOR;
        buffer.putInt(offset, compressed.size() + 1);
        bytes[offset + 4] = 2;
        System.arraycopy(compressed.toByteArray(), 0, bytes, offset + 5, compressed.size());
        Files.write(region, bytes);
    }

    private static CompoundBinaryTag withTag(CompoundBinaryTag source, String key, net.kyori.adventure.nbt.BinaryTag value) {
        var builder = CompoundBinaryTag.builder();
        for (var entry : source) {
            if (!entry.getKey().equals(key)) builder.put(entry.getKey(), entry.getValue());
        }
        return builder.put(key, value).build();
    }

    private static CompoundBinaryTag withoutTag(CompoundBinaryTag source, String key) {
        var builder = CompoundBinaryTag.builder();
        for (var entry : source) {
            if (!entry.getKey().equals(key)) builder.put(entry.getKey(), entry.getValue());
        }
        return builder.build();
    }
}
