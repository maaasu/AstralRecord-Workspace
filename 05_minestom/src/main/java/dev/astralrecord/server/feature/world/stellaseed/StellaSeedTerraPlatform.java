package dev.astralrecord.server.feature.world.stellaseed;

import ca.solostudios.strata.Versions;
import ca.solostudios.strata.version.Version;
import com.dfsek.tectonic.api.TypeRegistry;
import com.dfsek.terra.AbstractPlatform;
import com.dfsek.terra.api.addon.BaseAddon;
import com.dfsek.terra.api.block.BlockType;
import com.dfsek.terra.api.block.state.BlockState;
import com.dfsek.terra.api.block.state.properties.Property;
import com.dfsek.terra.api.config.ConfigPack;
import com.dfsek.terra.api.entity.EntityType;
import com.dfsek.terra.api.event.events.platform.PlatformInitializationEvent;
import com.dfsek.terra.api.handle.ItemHandle;
import com.dfsek.terra.api.handle.WorldHandle;
import com.dfsek.terra.api.inventory.Item;
import com.dfsek.terra.api.inventory.ItemStack;
import com.dfsek.terra.api.inventory.item.Enchantment;
import com.dfsek.terra.api.inventory.item.ItemMeta;
import com.dfsek.terra.api.world.biome.PlatformBiome;
import java.io.File;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import net.kyori.adventure.key.Key;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.Material;

/**
 * Minestom 26.3 向けに Terra の地形生成エンジンを初期化するプラットフォーム実装。
 * Terra 標準の Minestom アダプタは旧 Minestom API（BiomeEffects・Block.isAir 等）を参照するため、
 * WorldHandle / BlockState / BlockType / ItemHandle を Minestom 26.3 ネイティブ API で提供する。
 */
public final class StellaSeedTerraPlatform extends AbstractPlatform {
    private static final String DEFAULT_PACK_ID = "OVERWORLD";

    private final File dataFolder;
    private final WorldHandle worldHandle = new Minestom26WorldHandle();
    private final ItemHandle itemHandle = new Minestom26ItemHandle();

    public StellaSeedTerraPlatform(Path dataFolder) {
        this.dataFolder = Objects.requireNonNull(dataFolder).toFile();
        load();
        getEventManager().callEvent(new PlatformInitializationEvent());
    }

    /** 標準の Overworld パック（なければ先頭の登録済みパック）を返す。 */
    public ConfigPack overworldPack() {
        return getConfigRegistry().getByID(DEFAULT_PACK_ID)
                .or(() -> getConfigRegistry().entries().stream().findFirst())
                .orElseThrow(() -> new IllegalStateException("Terra の設定パックを読み込めませんでした"));
    }

    /** Minestom 26.3 の Block を Terra の BlockState へラップする。 */
    public static BlockState wrapBlock(Block block) {
        return Minestom26BlockState.wrap(block);
    }

    @Override
    public void register(TypeRegistry registry) {
        super.register(registry);
        registry.registerLoader(PlatformBiome.class, (type, object, loader, depth) -> {
            Key key = Key.key((String) object);
            return (PlatformBiome) () -> key;
        });
        registry.registerLoader(EntityType.class, (type, object, loader, depth) ->
                worldHandle.getEntity((String) object));
        registry.registerLoader(BlockState.class, (type, object, loader, depth) ->
                worldHandle.createBlockState((String) object));
    }

    @Override
    public boolean reload() {
        return true;
    }

    @Override
    public WorldHandle getWorldHandle() {
        return worldHandle;
    }

    @Override
    public ItemHandle getItemHandle() {
        return itemHandle;
    }

    @Override
    public String platformName() {
        return "AstralRecordMinestom";
    }

    @Override
    public File getDataFolder() {
        return dataFolder;
    }

    @Override
    protected Iterable<BaseAddon> platformAddon() {
        return List.of(new BaseAddon() {
            @Override
            public Version getVersion() {
                return Versions.getVersion(1, 0, 0);
            }

            @Override
            public String getID() {
                return "terra-minestom";
            }
        });
    }

    private static final class Minestom26WorldHandle implements WorldHandle {
        @Override
        public BlockState createBlockState(String data) {
            return Minestom26BlockState.parse(data);
        }

        @Override
        public BlockState air() {
            return Minestom26BlockState.AIR;
        }

        @Override
        public EntityType getEntity(String id) {
            net.minestom.server.entity.EntityType resolved = net.minestom.server.entity.EntityType.fromKey(id);
            return () -> resolved;
        }
    }

    private static final class Minestom26BlockState implements BlockState {
        static final Minestom26BlockState AIR = new Minestom26BlockState(Block.AIR);
        // Minecraft 1.21.9+ / 26.3 で改名されたブロック ID を Terra 同梱パックから解決するためのエイリアス。
        private static final Map<String, String> LEGACY_BLOCK_ALIASES = Map.of(
                "minecraft:chain", "minecraft:iron_chain",
                "chain", "minecraft:iron_chain",
                "minecraft:grass", "minecraft:short_grass",
                "grass", "minecraft:short_grass");

        private final Block block;

        private Minestom26BlockState(Block block) {
            this.block = block == null ? Block.AIR : block;
        }

        static Minestom26BlockState wrap(Block block) {
            if (block == null || block == Block.AIR) return AIR;
            return new Minestom26BlockState(block);
        }

        private static Block resolveBlock(String key) {
            Block resolved = Block.fromKey(key);
            if (resolved != null) return resolved;
            String alias = LEGACY_BLOCK_ALIASES.get(key);
            return alias == null ? null : Block.fromKey(alias);
        }

        static Minestom26BlockState parse(String spec) {
            if (spec == null || spec.isBlank()) return AIR;
            String trimmed = spec.strip();
            int bracket = trimmed.indexOf('[');
            if (bracket < 0) {
                Block base = resolveBlock(trimmed);
                if (base == null) {
                    throw new IllegalArgumentException("未対応のブロックキーです: " + trimmed);
                }
                return wrap(base);
            }
            String keyPart = trimmed.substring(0, bracket).strip();
            int end = trimmed.endsWith("]") ? trimmed.length() - 1 : trimmed.length();
            String propsPart = trimmed.substring(bracket + 1, end);
            Block base = resolveBlock(keyPart);
            if (base == null) {
                throw new IllegalArgumentException("未対応のブロックキーです: " + keyPart);
            }
            if (propsPart.isBlank()) {
                return wrap(base);
            }
            Map<String, String> props = new HashMap<>();
            for (String entry : propsPart.split(",")) {
                int eq = entry.indexOf('=');
                if (eq <= 0 || eq >= entry.length() - 1) continue;
                props.put(entry.substring(0, eq).strip(), entry.substring(eq + 1).strip());
            }
            return wrap(base.withProperties(props));
        }

        @Override
        public boolean matches(BlockState other) {
            return other != null && other.getHandle() instanceof Block otherBlock && block.compare(otherBlock);
        }

        @Override
        public <T extends Comparable<T>> boolean has(Property<T> property) {
            return false;
        }

        @Override
        public <T extends Comparable<T>> T get(Property<T> property) {
            return null;
        }

        @Override
        public <T extends Comparable<T>> BlockState set(Property<T> property, T value) {
            return this;
        }

        @Override
        public BlockType getBlockType() {
            return new Minestom26BlockType(block);
        }

        @Override
        public String getAsString(boolean properties) {
            String key = block.key().asString();
            if (!properties || block.properties().isEmpty()) {
                return key;
            }
            String joined = block.properties().entrySet().stream()
                    .map(e -> e.getKey() + "=" + e.getValue())
                    .collect(Collectors.joining(","));
            return key + "[" + joined + "]";
        }

        @Override
        public boolean isAir() {
            return block.air();
        }

        @Override
        public Object getHandle() {
            return block;
        }

        @Override
        public int hashCode() {
            return Integer.hashCode(block.stateId());
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof Minestom26BlockState other && block.stateId() == other.block.stateId();
        }

        @Override
        public String toString() {
            return getAsString(true);
        }
    }

    private static final class Minestom26BlockType implements BlockType {
        private final Block block;

        private Minestom26BlockType(Block block) {
            this.block = block == null ? Block.AIR : block;
        }

        @Override
        public BlockState getDefaultState() {
            Block base = Block.fromBlockId(block.id());
            return Minestom26BlockState.wrap(base == null ? block : base);
        }

        @Override
        public boolean isSolid() {
            return block.solid();
        }

        @Override
        public boolean isWater() {
            return block.compare(Block.WATER) || block.compare(Block.BUBBLE_COLUMN);
        }

        @Override
        public Object getHandle() {
            return block;
        }

        @Override
        public int hashCode() {
            return Integer.hashCode(block.id());
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof Minestom26BlockType other && block.id() == other.block.id();
        }
    }

    private static final class Minestom26ItemHandle implements ItemHandle {
        @Override
        public Item createItem(String data) {
            Material material = Material.fromKey(data);
            return new Item() {
                @Override
                public ItemStack newItemStack(int amount) {
                    Item self = this;
                    return new ItemStack() {
                        private int count = amount;
                        @Override public int getAmount() { return count; }
                        @Override public void setAmount(int next) { count = next; }
                        @Override public Item getType() { return self; }
                        @Override public ItemMeta getItemMeta() { return null; }
                        @Override public void setItemMeta(ItemMeta meta) {}
                        @Override public Object getHandle() { return material; }
                    };
                }

                @Override
                public double getMaxDurability() {
                    return 0;
                }

                @Override
                public Object getHandle() {
                    return material;
                }
            };
        }

        @Override
        public Enchantment getEnchantment(String id) {
            return new Enchantment() {
                @Override public boolean canEnchantItem(ItemStack itemStack) { return false; }
                @Override public boolean conflictsWith(Enchantment other) { return false; }
                @Override public String getID() { return id; }
                @Override public int getMaxLevel() { return 1; }
                @Override public Object getHandle() { return id; }
            };
        }

        @Override
        public Set<Enchantment> getEnchantments() {
            return Set.of();
        }
    }
}
