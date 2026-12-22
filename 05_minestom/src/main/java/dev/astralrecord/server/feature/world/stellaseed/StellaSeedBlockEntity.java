package dev.astralrecord.server.feature.world.stellaseed;

import com.dfsek.seismic.type.vector.Vector3;
import com.dfsek.terra.api.block.entity.BlockEntity;
import com.dfsek.terra.api.block.state.BlockState;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.block.BlockEntityType;
import net.minestom.server.instance.block.BlockHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Terra の {@link BlockEntity#applyState(String)} 呼び出しを Minestom 26.3 の
 * {@link Block#withNbt(CompoundBinaryTag)} および {@link BlockHandler} へ反映するアダプタ。
 * 主に Terra パックの構造物スクリプトが設定するモブスポナー（{@code type=...} 等）を扱う。
 */
final class StellaSeedBlockEntity implements BlockEntity {
    private static final Logger LOGGER = LoggerFactory.getLogger(StellaSeedBlockEntity.class);
    private static final Map<String, String> SPAWNER_SHORT_TAGS = Map.of(
            "delay", "Delay",
            "min_spawn_delay", "MinSpawnDelay",
            "max_spawn_delay", "MaxSpawnDelay",
            "spawn_count", "SpawnCount",
            "max_nearby_entities", "MaxNearbyEntities",
            "required_player_range", "RequiredPlayerRange",
            "spawn_range", "SpawnRange");

    private final int x;
    private final int y;
    private final int z;
    private final Supplier<Block> reader;
    private final Consumer<Block> writer;

    StellaSeedBlockEntity(int x, int y, int z, Supplier<Block> reader, Consumer<Block> writer) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.reader = reader;
        this.writer = writer;
    }

    @Override
    public boolean update(boolean applyPhysics) {
        Block current = reader.get();
        if (current == null || current.air()) {
            return false;
        }
        writer.accept(current);
        return true;
    }

    @Override
    public void applyState(String state) {
        if (state == null || state.isBlank()) {
            return;
        }
        Block current = reader.get();
        if (current == null || current.air()) {
            return;
        }
        Map<String, String> properties = parseState(state);
        if (properties.isEmpty()) {
            return;
        }
        Block updated = current;
        if (current.compare(Block.SPAWNER)) {
            updated = applySpawnerState(current, properties);
        }
        if (updated != current) {
            writer.accept(ensureBlockEntityHandler(updated));
        }
    }

    private Block applySpawnerState(Block spawner, Map<String, String> properties) {
        CompoundBinaryTag.Builder nbt = spawner.hasNbt() && spawner.nbt() != null
                ? CompoundBinaryTag.builder().put(spawner.nbt())
                : CompoundBinaryTag.builder();
        boolean changed = false;

        String rawType = properties.get("type");
        if (rawType != null && !rawType.isBlank()) {
            EntityType entityType = resolveEntityType(rawType);
            if (entityType != null) {
                CompoundBinaryTag entityTag = CompoundBinaryTag.builder()
                        .putString("id", entityType.key().asString())
                        .build();
                CompoundBinaryTag spawnData = CompoundBinaryTag.builder()
                        .put("entity", entityTag)
                        .build();
                nbt.put("SpawnData", spawnData);
                changed = true;
            } else {
                LOGGER.warn("スポナーの未対応エンティティ種別を無視しました: '{}' at ({}, {}, {})",
                        rawType, x, y, z);
            }
        }

        for (var entry : SPAWNER_SHORT_TAGS.entrySet()) {
            String rawValue = properties.get(entry.getKey());
            if (rawValue == null || rawValue.isBlank()) {
                continue;
            }
            try {
                nbt.putShort(entry.getValue(), Short.parseShort(rawValue));
                changed = true;
            } catch (NumberFormatException failure) {
                LOGGER.warn("スポナーの数値プロパティ '{}' の値が不正です: '{}' at ({}, {}, {})",
                        entry.getKey(), rawValue, x, y, z);
            }
        }

        return changed ? spawner.withNbt(nbt.build()) : spawner;
    }

    private static EntityType resolveEntityType(String raw) {
        String normalized = raw.strip().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return null;
        }
        String key = normalized.contains(":") ? normalized : "minecraft:" + normalized;
        return EntityType.fromKey(key);
    }

    private static Block ensureBlockEntityHandler(Block block) {
        if (block.handler() != null || MinecraftServer.process() == null) {
            return block;
        }
        BlockEntityType blockEntityType = block.blockEntityType();
        if (blockEntityType == null) {
            return block;
        }
        BlockHandler handler = MinecraftServer.getBlockManager().getHandler(blockEntityType.key().asString());
        return handler == null ? block : block.withHandler(handler);
    }

    static Map<String, String> parseState(String state) {
        Map<String, String> result = new LinkedHashMap<>();
        for (String entry : state.split(",")) {
            int eq = entry.indexOf('=');
            if (eq <= 0 || eq >= entry.length() - 1) {
                continue;
            }
            String key = entry.substring(0, eq).strip().toLowerCase(Locale.ROOT);
            String value = entry.substring(eq + 1).strip();
            if (!key.isEmpty() && !value.isEmpty()) {
                result.put(key, value);
            }
        }
        return result;
    }

    @Override
    public Vector3 getPosition() {
        return Vector3.of(x, y, z);
    }

    @Override
    public int getX() {
        return x;
    }

    @Override
    public int getY() {
        return y;
    }

    @Override
    public int getZ() {
        return z;
    }

    @Override
    public BlockState getBlockState() {
        return StellaSeedTerraPlatform.wrapBlock(reader.get());
    }

    @Override
    public Object getHandle() {
        return reader.get();
    }
}
