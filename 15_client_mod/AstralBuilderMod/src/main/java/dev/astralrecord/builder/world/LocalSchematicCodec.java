package dev.astralrecord.builder.world;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;

/** ローカル統合サーバー（ServerLevel）と Sponge Schematic v3/v2 間でブロック・BlockEntity・装飾 Entity NBT を入出力するコーデック。 */
public final class LocalSchematicCodec {
    private static final long MAX_NBT_BYTES = 64L * 1024 * 1024;

    /** 建築チケットで送受信する装飾エンティティ種別（クッション・防具立て・額縁・絵画・ディスプレイ）。 */
    public static final Set<String> ALLOWED_DECORATION_ENTITIES = Set.of(
            "minecraft:cushion",
            "minecraft:item_frame",
            "minecraft:glow_item_frame",
            "minecraft:painting",
            "minecraft:armor_stand",
            "minecraft:block_display",
            "minecraft:item_display",
            "minecraft:text_display"
    );

    private static final Set<String> TRANSIENT_ENTITY_KEYS = Set.of(
            "UUID", "UUIDMost", "UUIDLeast", "Pos", "Motion", "OnGround", "FallDistance", "PortalCooldown", "Dimension"
    );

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

        importEntities(level, meta, schem.getListOrEmpty("Entities"));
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

        ListTag entities = exportEntities(level, meta);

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
        if (!entities.isEmpty()) {
            schematic.put("Entities", entities);
        }

        CompoundTag root = new CompoundTag();
        root.put("Schematic", schematic);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        NbtIo.writeCompressed(root, out);
        return out.toByteArray();
    }

    private static void importEntities(ServerLevel level, TicketWorldMeta meta, ListTag entityList) {
        if (entityList.isEmpty()) return;
        var entityRegistry = level.registryAccess().lookupOrThrow(Registries.ENTITY_TYPE);
        for (int i = 0; i < entityList.size(); i++) {
            CompoundTag entry = entityList.getCompoundOrEmpty(i);
            CompoundTag rawData = entry.getCompound("Data").map(CompoundTag::copy).orElseGet(CompoundTag::new);
            String idStr = entry.getStringOr("Id", rawData.getStringOr("id", ""));
            if (!ALLOWED_DECORATION_ENTITIES.contains(idStr)) continue;

            Identifier parsedId = Identifier.tryParse(idStr);
            if (parsedId == null) continue;
            Optional<EntityType<?>> typeOpt = entityRegistry.getOptional(parsedId);
            if (typeOpt.isEmpty()) continue;

            ListTag posList = entry.getListOrEmpty("Pos");
            if (posList.size() < 3) continue;
            double absX = meta.minX() + posList.getDoubleOr(0, 0.0);
            double absY = meta.minY() + posList.getDoubleOr(1, 0.0);
            double absZ = meta.minZ() + posList.getDoubleOr(2, 0.0);

            ListTag rotList = entry.getListOrEmpty("Rotation");
            if (rotList.size() < 2) {
                rotList = rawData.getListOrEmpty("Rotation");
            }
            float yaw = rotList.size() >= 1 ? rotList.getFloatOr(0, 0f) : 0f;
            float pitch = rotList.size() >= 2 ? rotList.getFloatOr(1, 0f) : 0f;

            stripTransientTags(rawData);
            rawData.putString("id", idStr);
            ListTag absPosTag = new ListTag();
            absPosTag.add(DoubleTag.valueOf(absX));
            absPosTag.add(DoubleTag.valueOf(absY));
            absPosTag.add(DoubleTag.valueOf(absZ));
            rawData.put("Pos", absPosTag);

            ListTag absRotTag = new ListTag();
            absRotTag.add(FloatTag.valueOf(yaw));
            absRotTag.add(FloatTag.valueOf(pitch));
            rawData.put("Rotation", absRotTag);

            // クッション・額縁・絵画などのブロック付着エンティティは block_pos / TileX,Y,Z を絶対座標へ補正しズレを防ぐ
            boolean hasBlockPos = false;
            int[] relBlockPos = rawData.getIntArray("block_pos").orElse(null);
            if (relBlockPos != null && relBlockPos.length == 3) {
                rawData.putIntArray("block_pos", new int[] {
                        meta.minX() + relBlockPos[0],
                        meta.minY() + relBlockPos[1],
                        meta.minZ() + relBlockPos[2]
                });
                hasBlockPos = true;
            }
            if (rawData.contains("TileX") && rawData.contains("TileY") && rawData.contains("TileZ")) {
                rawData.putInt("TileX", meta.minX() + rawData.getIntOr("TileX", 0));
                rawData.putInt("TileY", meta.minY() + rawData.getIntOr("TileY", 0));
                rawData.putInt("TileZ", meta.minZ() + rawData.getIntOr("TileZ", 0));
                hasBlockPos = true;
            }
            if (!hasBlockPos && isBlockAttachedEntity(idStr)) {
                rawData.putIntArray("block_pos", new int[] {
                        (int) Math.floor(absX), (int) Math.floor(absY), (int) Math.floor(absZ)
                });
            }

            Entity created = EntityType.loadEntityRecursive(typeOpt.get(), rawData, level, EntitySpawnReason.COMMAND, loaded -> {
                // 絵画・額縁・クッションなど block_pos で位置を再計算するエンティティは NBT 側の block_pos を尊重する
                if (!isBlockAttachedEntity(idStr)) {
                    loaded.absSnapTo(absX, absY, absZ, yaw, pitch);
                }
                return loaded;
            });
            if (created != null) {
                level.addFreshEntityWithPassengers(created);
            }
        }
    }

    private static ListTag exportEntities(ServerLevel level, TicketWorldMeta meta) {
        ListTag out = new ListTag();
        AABB box = new AABB(
                meta.minX(), meta.minY(), meta.minZ(),
                meta.maxX() + 1.0, meta.maxY() + 1.0, meta.maxZ() + 1.0);
        var entityRegistry = level.registryAccess().lookupOrThrow(Registries.ENTITY_TYPE);
        List<Entity> candidates = level.getEntities((Entity) null, box, e -> !(e instanceof Player) && !e.isPassenger());
        for (Entity entity : candidates) {
            // 境界直外のエンティティ混入を防ぐため中心座標を半開区間 [min, max + 1) で厳密判定する
            if (entity.getX() < meta.minX() || entity.getX() >= meta.maxX() + 1.0
                    || entity.getY() < meta.minY() || entity.getY() >= meta.maxY() + 1.0
                    || entity.getZ() < meta.minZ() || entity.getZ() >= meta.maxZ() + 1.0) {
                continue;
            }
            Identifier typeId = entityRegistry.getKey(entity.getType());
            if (typeId == null) continue;
            String idStr = typeId.toString();
            if (!ALLOWED_DECORATION_ENTITIES.contains(idStr)) continue;

            TagValueOutput valueOut = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
            if (!entity.save(valueOut)) continue;
            CompoundTag data = valueOut.buildResult();
            stripTransientTags(data);

            int[] absBlockPos = data.getIntArray("block_pos").orElse(null);
            if (absBlockPos != null && absBlockPos.length == 3) {
                data.putIntArray("block_pos", new int[] {
                        absBlockPos[0] - meta.minX(),
                        absBlockPos[1] - meta.minY(),
                        absBlockPos[2] - meta.minZ()
                });
            }
            if (data.contains("TileX") && data.contains("TileY") && data.contains("TileZ")) {
                data.putInt("TileX", data.getIntOr("TileX", 0) - meta.minX());
                data.putInt("TileY", data.getIntOr("TileY", 0) - meta.minY());
                data.putInt("TileZ", data.getIntOr("TileZ", 0) - meta.minZ());
            }

            ListTag relPos = new ListTag();
            relPos.add(DoubleTag.valueOf(entity.getX() - meta.minX()));
            relPos.add(DoubleTag.valueOf(entity.getY() - meta.minY()));
            relPos.add(DoubleTag.valueOf(entity.getZ() - meta.minZ()));

            ListTag rot = new ListTag();
            rot.add(FloatTag.valueOf(entity.getYRot()));
            rot.add(FloatTag.valueOf(entity.getXRot()));

            CompoundTag entry = new CompoundTag();
            entry.putString("Id", idStr);
            entry.put("Pos", relPos);
            entry.put("Rotation", rot);
            entry.put("Data", data);
            out.add(entry);
        }
        return out;
    }

    private static void stripTransientTags(CompoundTag tag) {
        for (String key : TRANSIENT_ENTITY_KEYS) {
            tag.remove(key);
        }
        tag.getList("Passengers").ifPresent(list -> {
            for (int i = 0; i < list.size(); i++) {
                stripTransientTags(list.getCompoundOrEmpty(i));
            }
        });
    }

    private static boolean isBlockAttachedEntity(String id) {
        return "minecraft:cushion".equals(id)
                || "minecraft:item_frame".equals(id)
                || "minecraft:glow_item_frame".equals(id)
                || "minecraft:painting".equals(id);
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
