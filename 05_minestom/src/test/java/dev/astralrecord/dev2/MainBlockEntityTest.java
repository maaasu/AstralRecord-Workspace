package dev.astralrecord.dev2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.concurrent.TimeUnit;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.minestom.server.MinecraftServer;
import net.minestom.server.instance.anvil.AnvilLoader;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.block.BlockEntityType;
import net.minestom.server.instance.block.BlockHandler;
import net.minestom.server.utils.block.BlockUtils;
import net.minestom.server.world.DimensionType;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class MainBlockEntityTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test
    public void preservesAnvilBlockEntityDataWithoutSendingItsTagsToClients() throws Exception {
        MinecraftServer.init();
        var blocks = MinecraftServer.getBlockManager();
        Main.registerBlockEntityHandlers(blocks);
        for (var type : BlockEntityType.values()) {
            assertEquals(type.key(), blocks.getHandler(type.key().asString()).getKey());
        }

        var directory = temporary.newFolder().toPath();
        var manager = MinecraftServer.getInstanceManager();
        var data = CompoundBinaryTag.builder().putString("LootTable", "minecraft:chests/simple_dungeon").build();
        var original = manager.createInstanceContainer(new AnvilLoader(directory, DimensionType.OVERWORLD.key()));
        try {
            original.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
            BlockHandler fixtureHandler = BlockEntityType.BARREL::key;
            original.setBlock(1, 64, 1, Block.BARREL.withNbt(data).withHandler(fixtureHandler));
            original.saveChunksToStorage().get(5, TimeUnit.SECONDS);
        } finally {
            manager.unregisterInstance(original);
        }

        var reopened = manager.createInstanceContainer(new AnvilLoader(directory, DimensionType.OVERWORLD.key()));
        try {
            reopened.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
            Block barrel = reopened.getBlock(1, 64, 1);
            assertEquals(BlockEntityType.BARREL.key(), barrel.handler().getKey());
            assertEquals(data, barrel.nbt());
            assertTrue(BlockUtils.extractClientNbt(barrel).isEmpty());
        } finally {
            manager.unregisterInstance(reopened);
        }
    }
}
