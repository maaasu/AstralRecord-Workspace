package dev.astralrecord.dev2.feature.builder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.feature.builder.BuilderEdits.Cell;
import dev.astralrecord.dev2.feature.builder.BuilderEdits.Direction;
import dev.astralrecord.dev2.feature.builder.BuilderEdits.Operation;
import dev.astralrecord.dev2.feature.builder.BuilderEdits.Options;
import dev.astralrecord.dev2.feature.builder.BuilderEdits.Region;
import dev.astralrecord.dev2.feature.builder.BuilderEdits.Request;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.zip.GZIPOutputStream;
import net.minestom.server.MinecraftServer;
import net.minestom.server.instance.Chunk;
import net.minestom.server.instance.anvil.AnvilLoader;
import net.minestom.server.instance.block.Block;
import net.minestom.server.world.DimensionType;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class BuilderEditsTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @BeforeClass public static void loadRegistries() {
        MinecraftServer.init();
    }

    @Test
    public void savesAcrossChunkBoundariesAndRejectsAnUndoOverNewerBlocks() throws Exception {
        var directory = temporary.newFolder().toPath();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer(new AnvilLoader(directory, DimensionType.OVERWORLD.key()));
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.loadChunk(1, 0).get(5, TimeUnit.SECONDS);
        Cell origin = new Cell(15, 70, 0);
        Region region = Region.between(origin, new Cell(16, 70, 0));
        var options = new Options(Block.OAK_PLANKS, Block.AIR, 3, 5, 1, Direction.EAST, true);
        var set = new Request(world, Operation.SET, region, origin, null, options, null);
        var cancelled = assertThrows(IllegalArgumentException.class, () -> BuilderEdits.execute(set, 100, () -> false));
        assertEquals("builder_stale", cancelled.getMessage());
        assertTrue(world.getBlock(15, 70, 0).air());
        assertTrue(world.getBlock(16, 70, 0).air());
        var placed = BuilderEdits.execute(set, 100, () -> true);
        assertEquals(2, placed.blocks());
        assertTrue(placed.saved());

        var reopened = manager.createInstanceContainer(new AnvilLoader(directory, DimensionType.OVERWORLD.key()));
        reopened.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        reopened.loadChunk(1, 0).get(5, TimeUnit.SECONDS);
        assertEquals(Block.OAK_PLANKS, reopened.getBlock(15, 70, 0));
        assertEquals(Block.OAK_PLANKS, reopened.getBlock(16, 70, 0));

        var undo = new Request(world, Operation.UNDO, null, origin, null, options, placed.edit());
        world.setBlock(16, 70, 0, Block.STONE);
        assertThrows(IllegalArgumentException.class, () -> BuilderEdits.execute(undo, 100, () -> true));
        assertEquals(Block.OAK_PLANKS, world.getBlock(15, 70, 0));
        assertEquals(Block.STONE, world.getBlock(16, 70, 0));

        world.setBlock(16, 70, 0, Block.OAK_PLANKS);
        assertTrue(BuilderEdits.execute(undo, 100, () -> true).saved());
        assertTrue(world.getBlock(15, 70, 0).air());
        assertTrue(world.getBlock(16, 70, 0).air());
    }

    @Test
    public void checksDiskWhenLoaderReturnsWithoutSaving() throws Exception {
        var directory = temporary.newFolder().toPath();
        var manager = MinecraftServer.getInstanceManager();
        var loader = new AnvilLoader(directory, DimensionType.OVERWORLD.key()) {
            @Override public void saveChunk(Chunk chunk) {
                // 固定版ローダーが書込例外を処理して正常終了する場合を再現する。
            }
        };
        var world = manager.createInstanceContainer(loader);
        try {
            world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
            Cell origin = new Cell(0, 70, 0);
            var options = new Options(Block.STONE, Block.AIR, 3, 5, 1, Direction.EAST, true);
            var request = new Request(world, Operation.SET, Region.between(origin, origin), origin, null, options, null);
            var logger = Logger.getLogger(BuilderEdits.class.getName());
            var previousFilter = logger.getFilter();
            var testThread = Thread.currentThread();
            var expectedWarnings = new ArrayList<LogRecord>();
            logger.setFilter(record -> {
                if (Thread.currentThread() == testThread && record.getLevel() == Level.WARNING
                        && "建築を地形ファイルに保存できませんでした。".equals(record.getMessage())
                        && record.getThrown() instanceof IllegalStateException failure
                        && "保存したチャンクを読み戻せません".equals(failure.getMessage())) {
                    expectedWarnings.add(record);
                    return false;
                }
                return previousFilter == null || previousFilter.isLoggable(record);
            });
            try {
                assertFalse(BuilderEdits.execute(request, 100, () -> true).saved());
                assertEquals(1, expectedWarnings.size());
            } finally {
                logger.setFilter(previousFilter);
            }
        } finally {
            manager.unregisterInstance(world);
        }
    }

    @Test
    public void validatesSpongeV3CoordinatesPaletteAndBlockCount() throws IOException {
        byte[] valid = schematic("minecraft:oak_log[axis=x]", new byte[] {0, 1});
        var clipboard = SchematicImportValidator.read(valid, 2);
        assertEquals(2, clipboard.cells().size());
        assertEquals(new Cell(-1, 0, 2), clipboard.cells().getFirst().offset());
        assertEquals("x", clipboard.cells().getFirst().block().getProperty("axis"));
        assertEquals(new Cell(0, 0, 2), clipboard.cells().getLast().offset());
        assertEquals(Block.STONE, clipboard.cells().getLast().block());
        assertThrows(IOException.class, () -> SchematicImportValidator.read(valid, 1));
        assertThrows(IOException.class, () -> SchematicImportValidator.read(
                schematic("minecraft:command_block", new byte[] {0, 1}), 2));
        assertThrows(IOException.class, () -> SchematicImportValidator.read(
                schematic("minecraft:oak_log[axis=unsupported]", new byte[] {0, 1}), 2));
        assertThrows(IOException.class, () -> SchematicImportValidator.read(
                schematic("minecraft:oak_log[axis=x]", new byte[] {0, 1, 1}), 2));
    }

    private static byte[] schematic(String firstState, byte[] data) throws IOException {
        var buffer = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(new GZIPOutputStream(buffer))) {
            tag(output, 10, "");
            tag(output, 10, "Schematic");
            tag(output, 3, "Version");
            output.writeInt(3);
            tag(output, 3, "DataVersion");
            output.writeInt(5000);
            tag(output, 2, "Width");
            output.writeShort(2);
            tag(output, 2, "Height");
            output.writeShort(1);
            tag(output, 2, "Length");
            output.writeShort(1);
            tag(output, 11, "Offset");
            output.writeInt(3);
            output.writeInt(-1);
            output.writeInt(0);
            output.writeInt(2);
            tag(output, 10, "Blocks");
            tag(output, 10, "Palette");
            tag(output, 3, firstState);
            output.writeInt(0);
            tag(output, 3, "minecraft:stone");
            output.writeInt(1);
            output.writeByte(0);
            tag(output, 7, "Data");
            output.writeInt(data.length);
            output.write(data);
            output.writeByte(0);
            output.writeByte(0);
            output.writeByte(0);
        }
        return buffer.toByteArray();
    }

    private static void tag(DataOutputStream output, int type, String name) throws IOException {
        output.writeByte(type);
        output.writeUTF(name);
    }
}
