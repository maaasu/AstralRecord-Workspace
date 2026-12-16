package dev.astralrecord.server.feature.world.buildticket;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.infrastructure.api.BuildTicketApiClient.Bounds;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import net.kyori.adventure.nbt.BinaryTag;
import net.kyori.adventure.nbt.BinaryTagIO;
import net.kyori.adventure.nbt.BinaryTagTypes;
import net.kyori.adventure.nbt.ByteArrayBinaryTag;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.nbt.DoubleBinaryTag;
import net.kyori.adventure.nbt.FloatBinaryTag;
import net.kyori.adventure.nbt.IntArrayBinaryTag;
import net.kyori.adventure.nbt.ListBinaryTag;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.Chunk;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.batch.AbsoluteBlockBatch;
import net.minestom.server.instance.block.Block;
import net.minestom.server.tag.Tag;

/** Sponge Schematic v3（GZIP 圧縮 NBT）の切出し・適用コーデック（BlockEntity / 建築装飾 Entity 対応）。 */
public final class SpongeSchematicCodec {
    public static final int DATA_VERSION_26_3 = 4786;
    public static final long MAX_SELECTION_VOLUME = 2_000_000L;
    public static final int MAX_DIMENSION = 65_535;
    private static final long MAX_NBT_BYTES = 64L * 1024 * 1024;
    private static final Tag<Byte> BUILD_DECOR_TAG = Tag.Byte("astral_build_decor");

    /** 建築チケットで生成・差し替えを許可する装飾エンティティ種別。 */
    public static final Set<String> ALLOWED_DECORATION_ENTITIES = Set.of(
            "minecraft:item_frame",
            "minecraft:glow_item_frame",
            "minecraft:painting",
            "minecraft:armor_stand",
            "minecraft:block_display",
            "minecraft:item_display",
            "minecraft:text_display"
    );

    /** 未タグでも安全にバニラ装飾として扱えるエンティティ（サーバー管理の Display / ArmorStand は誤削除防止のため除外）。 */
    private static final Set<String> UNTAGGED_SAFE_DECORATIONS = Set.of(
            "minecraft:item_frame",
            "minecraft:glow_item_frame",
            "minecraft:painting"
    );

    public record ApplyResult(int changedBlocks, int appliedBlockEntities, int appliedEntities) {}

    private SpongeSchematicCodec() {}

    public static void validateBounds(Bounds bounds) throws IOException {
        if (bounds.minX() > bounds.maxX() || bounds.minY() > bounds.maxY() || bounds.minZ() > bounds.maxZ()) {
            throw new IOException("選択範囲の最小・最大座標が不正です。");
        }
        long sx = (long) bounds.maxX() - bounds.minX() + 1L;
        long sy = (long) bounds.maxY() - bounds.minY() + 1L;
        long sz = (long) bounds.maxZ() - bounds.minZ() + 1L;
        if (sx > MAX_DIMENSION || sy > MAX_DIMENSION || sz > MAX_DIMENSION) {
            throw new IOException("選択範囲の各辺は " + MAX_DIMENSION + " ブロック以内にしてください。");
        }
        long volume = sx * sy * sz;
        if (volume <= 0 || volume > MAX_SELECTION_VOLUME) {
            throw new IOException("選択範囲が大きすぎます（上限: " + MAX_SELECTION_VOLUME + " ブロック）。");
        }
    }

    /** 対象範囲内の未ロードチャンクを非同期で一括ロードする（AI自動反映・無人時の適用に対応）。 */
    public static CompletableFuture<Void> loadChunksAsync(Instance instance, Bounds bounds) {
        int minCx = bounds.minX() >> 4;
        int maxCx = bounds.maxX() >> 4;
        int minCz = bounds.minZ() >> 4;
        int maxCz = bounds.maxZ() >> 4;
        List<CompletableFuture<?>> futures = new ArrayList<>();
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                if (instance.getChunk(cx, cz) == null) {
                    futures.add(instance.loadChunk(cx, cz));
                }
            }
        }
        return futures.isEmpty()
                ? CompletableFuture.completedFuture(null)
                : CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]));
    }

    private static void ensureChunksLoaded(Instance instance, Bounds bounds) throws IOException {
        int minCx = bounds.minX() >> 4;
        int maxCx = bounds.maxX() >> 4;
        int minCz = bounds.minZ() >> 4;
        int maxCz = bounds.maxZ() >> 4;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                if (instance.getChunk(cx, cz) == null) {
                    throw new IOException("対象範囲のチャンク (" + cx + ", " + cz + ") が読み込まれていません。近づいて読み込んでから再実行してください。");
                }
            }
        }
    }

    private static boolean isManagedBuildDecoration(Entity entity) {
        String id = entity.getEntityType().name();
        if (!ALLOWED_DECORATION_ENTITIES.contains(id)) return false;
        return entity.hasTag(BUILD_DECOR_TAG) || UNTAGGED_SAFE_DECORATIONS.contains(id);
    }

    public static byte[] exportRegion(Instance instance, Bounds bounds) throws IOException {
        validateBounds(bounds);
        ensureChunksLoaded(instance, bounds);

        int sizeX = bounds.sizeX();
        int sizeY = bounds.sizeY();
        int sizeZ = bounds.sizeZ();

        Map<String, Integer> palette = new LinkedHashMap<>();
        int initialCapacity = (int) Math.min(262_144L, (long) sizeX * sizeY * sizeZ);
        ByteArrayOutputStream blockData = new ByteArrayOutputStream(initialCapacity);
        List<BinaryTag> blockEntities = new ArrayList<>();

        for (int y = 0; y < sizeY; y++) {
            int wy = bounds.minY() + y;
            for (int z = 0; z < sizeZ; z++) {
                int wz = bounds.minZ() + z;
                for (int x = 0; x < sizeX; x++) {
                    int wx = bounds.minX() + x;
                    Block block = instance.getBlock(wx, wy, wz);
                    String stateString = formatBlockState(block);
                    int paletteId = palette.computeIfAbsent(stateString, ignored -> palette.size());
                    writeVarInt(blockData, paletteId);

                    if (block.hasNbt()) {
                        CompoundBinaryTag nbt = block.nbt();
                        if (nbt != null && !nbt.keySet().isEmpty()) {
                            CompoundBinaryTag beTag = CompoundBinaryTag.builder()
                                    .put("Pos", IntArrayBinaryTag.intArrayBinaryTag(x, y, z))
                                    .putString("Id", block.name())
                                    .put("Data", nbt)
                                    .build();
                            blockEntities.add(beTag);
                        }
                    }
                }
            }
        }

        List<BinaryTag> entities = new ArrayList<>();
        for (Entity entity : instance.getEntities()) {
            if (!isManagedBuildDecoration(entity)) continue;
            Pos pos = entity.getPosition();
            if (pos.x() < bounds.minX() || pos.x() > bounds.maxX() + 1.0
                    || pos.y() < bounds.minY() || pos.y() > bounds.maxY() + 1.0
                    || pos.z() < bounds.minZ() || pos.z() > bounds.maxZ() + 1.0) {
                continue;
            }
            CompoundBinaryTag entityTag = CompoundBinaryTag.builder()
                    .putString("Id", entity.getEntityType().name())
                    .put("Pos", ListBinaryTag.listBinaryTag(BinaryTagTypes.DOUBLE, List.of(
                            DoubleBinaryTag.doubleBinaryTag(pos.x() - bounds.minX()),
                            DoubleBinaryTag.doubleBinaryTag(pos.y() - bounds.minY()),
                            DoubleBinaryTag.doubleBinaryTag(pos.z() - bounds.minZ()))))
                    .put("Rotation", ListBinaryTag.listBinaryTag(BinaryTagTypes.FLOAT, List.of(
                            FloatBinaryTag.floatBinaryTag(pos.yaw()),
                            FloatBinaryTag.floatBinaryTag(pos.pitch()))))
                    .build();
            entities.add(entityTag);
        }

        CompoundBinaryTag.Builder paletteBuilder = CompoundBinaryTag.builder();
        for (var entry : palette.entrySet()) {
            paletteBuilder.putInt(entry.getKey(), entry.getValue());
        }

        CompoundBinaryTag.Builder blocksBuilder = CompoundBinaryTag.builder()
                .put("Palette", paletteBuilder.build())
                .put("Data", ByteArrayBinaryTag.byteArrayBinaryTag(blockData.toByteArray()));
        if (!blockEntities.isEmpty()) {
            blocksBuilder.put("BlockEntities", ListBinaryTag.listBinaryTag(BinaryTagTypes.COMPOUND, blockEntities));
        }

        CompoundBinaryTag.Builder schematicBuilder = CompoundBinaryTag.builder()
                .putInt("Version", 3)
                .putInt("DataVersion", DATA_VERSION_26_3)
                .putShort("Width", (short) sizeX)
                .putShort("Height", (short) sizeY)
                .putShort("Length", (short) sizeZ)
                .put("Offset", IntArrayBinaryTag.intArrayBinaryTag(bounds.minX(), bounds.minY(), bounds.minZ()))
                .put("Blocks", blocksBuilder.build());
        if (!entities.isEmpty()) {
            schematicBuilder.put("Entities", ListBinaryTag.listBinaryTag(BinaryTagTypes.COMPOUND, entities));
        }

        CompoundBinaryTag root = CompoundBinaryTag.builder()
                .put("Schematic", schematicBuilder.build())
                .build();

        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        BinaryTagIO.writer().write(root, compressed, BinaryTagIO.Compression.GZIP);
        return compressed.toByteArray();
    }

    public static ApplyResult applyRegion(Instance instance, Bounds bounds, byte[] schemBytes) throws IOException {
        validateBounds(bounds);
        ensureChunksLoaded(instance, bounds);

        CompoundBinaryTag root = BinaryTagIO.reader(MAX_NBT_BYTES).read(
                new ByteArrayInputStream(schemBytes), BinaryTagIO.Compression.GZIP);
        CompoundBinaryTag schematic = root.get("Schematic") instanceof CompoundBinaryTag inner ? inner : root;

        int width = Short.toUnsignedInt(schematic.getShort("Width"));
        int height = Short.toUnsignedInt(schematic.getShort("Height"));
        int length = Short.toUnsignedInt(schematic.getShort("Length"));
        if (width != bounds.sizeX() || height != bounds.sizeY() || length != bounds.sizeZ()) {
            throw new IOException("Schematic のサイズ (" + width + "×" + height + "×" + length
                    + ") がチケットの範囲 (" + bounds.sizeX() + "×" + bounds.sizeY() + "×" + bounds.sizeZ() + ") と一致しません。");
        }

        CompoundBinaryTag blocksTag = schematic.getCompound("Blocks");
        if (blocksTag.keySet().isEmpty()) {
            blocksTag = schematic;
        }
        CompoundBinaryTag paletteTag = blocksTag.getCompound("Palette");
        Map<Integer, Block> paletteById = new HashMap<>();
        for (String stateStr : paletteTag.keySet()) {
            int id = paletteTag.getInt(stateStr);
            paletteById.put(id, parseBlockState(stateStr));
        }

        byte[] dataBytes = blocksTag.getByteArray("Data");
        if (dataBytes.length == 0) {
            dataBytes = blocksTag.getByteArray("BlockData");
        }

        Map<Long, CompoundBinaryTag> blockEntityMap = new HashMap<>();
        ListBinaryTag beList = blocksTag.getList("BlockEntities", BinaryTagTypes.COMPOUND);
        for (int i = 0; i < beList.size(); i++) {
            CompoundBinaryTag be = beList.getCompound(i);
            int[] pos = be.getIntArray("Pos");
            if (pos.length == 3) {
                CompoundBinaryTag data = be.get("Data") instanceof CompoundBinaryTag d ? d : be;
                blockEntityMap.put(packLocal(pos[0], pos[1], pos[2]), data);
            }
        }

        AbsoluteBlockBatch batch = new AbsoluteBlockBatch();
        int cursor = 0;
        int changedBlocks = 0;
        int appliedBlockEntities = 0;
        Set<Long> touchedChunks = new HashSet<>();

        for (int y = 0; y < height; y++) {
            int wy = bounds.minY() + y;
            for (int z = 0; z < length; z++) {
                int wz = bounds.minZ() + z;
                for (int x = 0; x < width; x++) {
                    int wx = bounds.minX() + x;
                    int[] next = readVarInt(dataBytes, cursor);
                    int paletteId = next[0];
                    cursor = next[1];

                    Block target = paletteById.getOrDefault(paletteId, Block.AIR);
                    CompoundBinaryTag beNbt = blockEntityMap.get(packLocal(x, y, z));
                    if (beNbt != null) {
                        target = target.withNbt(beNbt);
                        appliedBlockEntities++;
                    }
                    Block current = instance.getBlock(wx, wy, wz);
                    if (!current.equals(target)) {
                        batch.setBlock(wx, wy, wz, target);
                        changedBlocks++;
                        touchedChunks.add(packChunk(wx >> 4, wz >> 4));
                    }
                }
            }
        }

        batch.apply(instance, ignored -> {
            for (long chunkKey : touchedChunks) {
                int cx = (int) (chunkKey >> 32);
                int cz = (int) chunkKey;
                Chunk chunk = instance.getChunk(cx, cz);
                if (chunk != null) {
                    instance.saveChunkToStorage(chunk);
                }
            }
        });

        // 範囲内の建築装飾エンティティ（専用タグ付き、または安全なバニラ装飾）のみを差し替え
        List<Entity> toRemove = new ArrayList<>();
        for (Entity entity : instance.getEntities()) {
            if (!isManagedBuildDecoration(entity)) continue;
            Pos pos = entity.getPosition();
            if (pos.x() >= bounds.minX() && pos.x() <= bounds.maxX() + 1.0
                    && pos.y() >= bounds.minY() && pos.y() <= bounds.maxY() + 1.0
                    && pos.z() >= bounds.minZ() && pos.z() <= bounds.maxZ() + 1.0) {
                toRemove.add(entity);
            }
        }
        toRemove.forEach(Entity::remove);

        int appliedEntities = 0;
        ListBinaryTag entityList = schematic.getList("Entities", BinaryTagTypes.COMPOUND);
        for (int i = 0; i < entityList.size(); i++) {
            CompoundBinaryTag eTag = entityList.getCompound(i);
            String id = eTag.getString("Id");
            if (!ALLOWED_DECORATION_ENTITIES.contains(id)) continue;
            EntityType type = EntityType.fromKey(id);
            if (type == null) continue;
            ListBinaryTag posTag = eTag.getList("Pos", BinaryTagTypes.DOUBLE);
            if (posTag.size() != 3) continue;
            double ex = bounds.minX() + posTag.getDouble(0);
            double ey = bounds.minY() + posTag.getDouble(1);
            double ez = bounds.minZ() + posTag.getDouble(2);
            float yaw = 0f;
            float pitch = 0f;
            ListBinaryTag rotTag = eTag.getList("Rotation", BinaryTagTypes.FLOAT);
            if (rotTag.size() == 2) {
                yaw = rotTag.getFloat(0);
                pitch = rotTag.getFloat(1);
            }
            Entity entity = new Entity(type);
            entity.setTag(BUILD_DECOR_TAG, (byte) 1);
            entity.setNoGravity(true);
            ServerExceptions.observe("SpongeSchematicCodec#applyRegion",
                    entity.setInstance(instance, new Pos(ex, ey, ez, yaw, pitch)));
            appliedEntities++;
        }

        return new ApplyResult(changedBlocks, appliedBlockEntities, appliedEntities);
    }

    private static String formatBlockState(Block block) {
        Map<String, String> props = block.properties();
        if (props.isEmpty()) return block.name();
        var sorted = new TreeMap<>(props);
        StringBuilder sb = new StringBuilder(block.name()).append('[');
        boolean first = true;
        for (var entry : sorted.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return sb.append(']').toString();
    }

    private static Block parseBlockState(String stateString) {
        int bracket = stateString.indexOf('[');
        String name = bracket < 0 ? stateString : stateString.substring(0, bracket);
        Block block = Block.fromKey(name);
        if (block == null) return Block.AIR;
        if (bracket < 0 || !stateString.endsWith("]")) return block;
        String propBody = stateString.substring(bracket + 1, stateString.length() - 1);
        if (propBody.isEmpty()) return block;
        Map<String, String> props = new HashMap<>();
        for (String pair : propBody.split(",")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && eq < pair.length() - 1) {
                props.put(pair.substring(0, eq), pair.substring(eq + 1));
            }
        }
        try {
            return block.withProperties(props);
        } catch (IllegalArgumentException ignored) {
            // 未対応のブロックプロパティは既定状態へフォールバックする。
            return block;
        }
    }

    private static void writeVarInt(ByteArrayOutputStream out, int value) {
        int v = value;
        while ((v & ~0x7F) != 0) {
            out.write((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out.write(v);
    }

    private static int[] readVarInt(byte[] data, int offset) throws IOException {
        int value = 0;
        int position = 0;
        int index = offset;
        while (true) {
            if (index >= data.length) throw new IOException("Schematic のブロックデータが途中で途切れています。");
            byte current = data[index++];
            value |= (current & 0x7F) << position;
            if ((current & 0x80) == 0) break;
            position += 7;
            if (position >= 32) throw new IOException("Schematic の VarInt が不正です。");
        }
        return new int[] {value, index};
    }

    private static long packLocal(int x, int y, int z) {
        return (((long) x & 0xFFFFFL) << 40) | (((long) y & 0xFFFFFL) << 20) | ((long) z & 0xFFFFFL);
    }

    private static long packChunk(int cx, int cz) {
        return (((long) cx) << 32) | (cz & 0xFFFFFFFFL);
    }
}
