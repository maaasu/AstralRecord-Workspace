package dev.astralrecord.builder.world;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** ローカル統合サーバー（ServerLevel）と Sponge Schematic v3/v2 間でブロック・BlockEntity を入出力するコーデック。 */
public final class LocalSchematicCodec {
    private static final long MAX_NBT_BYTES = 64L * 1024 * 1024;

    private LocalSchematicCodec() {}

    public static int importIntoLevel(ServerLevel level, TicketWorldMeta meta, byte[] schemBytes) throws IOException {
        CompoundTag root;
        try (var in = new ByteArrayInputStream(schemBytes)) {
            root = NbtIo.readCompressed(in, NbtAccounter.create(MAX_NBT_BYTES));
        }
        CompoundTag schem = root.getCompound("Schematic").orElse(root);
        int width = Short.toUnsignedInt(schem.getShortOr("Width", (short) 0));
        int height = Short.toUnsignedInt(schem.getShortOr("Height", (short) 0));
        int length = Short.toUnsignedInt(schem.getShortOr("Length", (short) 0));
        if (width <= 0 || height <= 0 || length <= 0) {
            throw new IOException("source.schem のサイズが不正です。");
        }
        CompoundTag blocksTag = schem.getCompound("Blocks").orElse(schem);
        CompoundTag paletteTag = blocksTag.getCompoundOrEmpty("Palette");
        byte[] data = blocksTag.getByteArray("Data")
                .or(() -> blocksTag.getByteArray("BlockData"))
                .orElseThrow(() -> new IOException("source.schem にブロックデータが含まれていません。"));

        Map<Integer, BlockState> palette = new HashMap<>();
        for (String key : paletteTag.keySet()) {
            int id = paletteTag.getIntOr(key, -1);
            if (id < 0) continue;
            palette.put(id, parseBlockState(key));
        }

        int[] indices = decodeVarInts(data, width * height * length);
        int placed = 0;
        for (int y = 0; y < height; y++) {
            for (int z = 0; z < length; z++) {
                for (int x = 0; x < width; x++) {
                    int idx = (y * length + z) * width + x;
                    BlockState state = palette.getOrDefault(indices[idx], Blocks.AIR.defaultBlockState());
                    if (state.isAir()) continue;
                    BlockPos pos = new BlockPos(meta.minX() + x, meta.minY() + y, meta.minZ() + z);
                    level.setBlock(pos, state, Block.UPDATE_CLIENTS, 0);
                    placed++;
                }
            }
        }

        ListTag beList = blocksTag.getListOrEmpty("BlockEntities");
        for (int i = 0; i < beList.size(); i++) {
            CompoundTag entry = beList.getCompoundOrEmpty(i);
            int[] relPos = entry.getIntArray("Pos").orElse(null);
            if (relPos == null || relPos.length < 3) continue;
            BlockPos pos = new BlockPos(meta.minX() + relPos[0], meta.minY() + relPos[1], meta.minZ() + relPos[2]);
            BlockState state = level.getBlockState(pos);
            CompoundTag dataTag = entry.getCompound("Data").orElse(entry).copy();
            String idStr = entry.getStringOr("Id", dataTag.getStringOr("id", ""));
            if (!idStr.isEmpty()) {
                dataTag.putString("id", idStr);
            }
            dataTag.putInt("x", pos.getX());
            dataTag.putInt("y", pos.getY());
            dataTag.putInt("z", pos.getZ());
            BlockEntity be = BlockEntity.loadStatic(pos, state, dataTag, level.registryAccess());
            if (be != null) {
                level.setBlockEntity(be);
            }
        }
        return placed;
    }

    public static byte[] exportFromLevel(ServerLevel level, TicketWorldMeta meta) throws IOException {
        int width = meta.maxX() - meta.minX() + 1;
        int height = meta.maxY() - meta.minY() + 1;
        int length = meta.maxZ() - meta.minZ() + 1;
        if (width <= 0 || height <= 0 || length <= 0) {
            throw new IOException("チケットの座標範囲が不正です。");
        }

        Map<String, Integer> palette = new LinkedHashMap<>();
        ByteArrayOutputStream blockData = new ByteArrayOutputStream(width * height * length);
        ListTag blockEntities = new ListTag();

        for (int y = 0; y < height; y++) {
            for (int z = 0; z < length; z++) {
                for (int x = 0; x < width; x++) {
                    BlockPos pos = new BlockPos(meta.minX() + x, meta.minY() + y, meta.minZ() + z);
                    BlockState state = level.getBlockState(pos);
                    String serialized = BlockStateParser.serialize(state);
                    int paletteId = palette.computeIfAbsent(serialized, ignored -> palette.size());
                    writeVarInt(blockData, paletteId);

                    BlockEntity be = level.getBlockEntity(pos);
                    if (be != null) {
                        Identifier typeId = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(be.getType());
                        if (typeId != null) {
                            CompoundTag beEntry = new CompoundTag();
                            beEntry.putString("Id", typeId.toString());
                            beEntry.putIntArray("Pos", new int[] { x, y, z });
                            beEntry.put("Data", be.saveWithoutMetadata(level.registryAccess()));
                            blockEntities.add(beEntry);
                        }
                    }
                }
            }
        }

        CompoundTag paletteTag = new CompoundTag();
        for (var e : palette.entrySet()) {
            paletteTag.putInt(e.getKey(), e.getValue());
        }

        CompoundTag blocksTag = new CompoundTag();
        blocksTag.put("Palette", paletteTag);
        blocksTag.putByteArray("Data", blockData.toByteArray());
        blocksTag.put("BlockEntities", blockEntities);

        CompoundTag metadata = new CompoundTag();
        metadata.putString("AstralTicketId", meta.shortId());

        CompoundTag schematic = new CompoundTag();
        schematic.putInt("Version", 3);
        schematic.putInt("DataVersion", SharedConstants.getCurrentVersion().dataVersion().version());
        schematic.putShort("Width", (short) width);
        schematic.putShort("Height", (short) height);
        schematic.putShort("Length", (short) length);
        schematic.putIntArray("Offset", new int[] { 0, 0, 0 });
        schematic.put("Metadata", metadata);
        schematic.put("Blocks", blocksTag);

        CompoundTag root = new CompoundTag();
        root.put("Schematic", schematic);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        NbtIo.writeCompressed(root, out);
        return out.toByteArray();
    }

    private static BlockState parseBlockState(String spec) {
        try {
            return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, spec, false).blockState();
        } catch (CommandSyntaxException ignored) {
            int bracket = spec.indexOf('[');
            String baseId = bracket >= 0 ? spec.substring(0, bracket) : spec;
            Identifier id = Identifier.tryParse(baseId);
            if (id != null) {
                return BuiltInRegistries.BLOCK.getOptional(id).map(Block::defaultBlockState).orElse(Blocks.AIR.defaultBlockState());
            }
            return Blocks.AIR.defaultBlockState();
        }
    }

    private static int[] decodeVarInts(byte[] bytes, int expectedCount) {
        int[] out = new int[expectedCount];
        int pos = 0;
        int i = 0;
        while (pos < bytes.length && i < expectedCount) {
            int value = 0;
            int shift = 0;
            while (pos < bytes.length) {
                byte b = bytes[pos++];
                value |= (b & 0x7F) << shift;
                if ((b & 0x80) == 0) break;
                shift += 7;
            }
            out[i++] = value;
        }
        return out;
    }

    private static void writeVarInt(ByteArrayOutputStream out, int value) {
        int v = value;
        while ((v & ~0x7F) != 0) {
            out.write((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out.write(v);
    }
}
