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
import com.dfsek.terra.config.pack.ConfigPackImpl;
import com.dfsek.terra.api.entity.EntityType;
import com.dfsek.terra.api.event.events.platform.PlatformInitializationEvent;
import com.dfsek.terra.api.handle.ItemHandle;
import com.dfsek.terra.api.handle.WorldHandle;
import com.dfsek.terra.api.inventory.Item;
import com.dfsek.terra.api.inventory.ItemStack;
import com.dfsek.terra.api.inventory.item.Enchantment;
import com.dfsek.terra.api.inventory.item.ItemMeta;
import com.dfsek.terra.api.world.biome.PlatformBiome;
import dev.astralrecord.server.ServerExceptions;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import net.kyori.adventure.key.Key;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.Material;

/**
 * Minestom 26.3 向けに Terra の地形生成エンジンを初期化するプラットフォーム実装。
 * Terra 標準の Minestom アダプタは旧 Minestom API（BiomeEffects・Block.isAir 等）を参照するため、
 * WorldHandle / BlockState / BlockType / ItemHandle を Minestom 26.3 ネイティブ API で提供する。
 * また、ステラシードの開拓距離でバイオーム変化と見た目を一致させるため、同梱 Overworld パックから
 * バイオーム周期を縮小した専用パック（STELLA_SEED）を自動派生して使用する。
 */
public final class StellaSeedTerraPlatform extends AbstractPlatform {
    private static final String STELLA_PACK_ID = "STELLA_SEED";
    private static final String FALLBACK_PACK_ID = "OVERWORLD";
    private static final String PACK_VERSION_ENTRY = ".stella-seed-pack-version";
    private static final String PACK_VERSION = "v3-scale035-land065-nocaves-lite";
    private static final Pattern PACK_ID_PATTERN = Pattern.compile("(?m)^id:\\s*OVERWORLD\\b");
    private static final Pattern CAVE_FEATURES_PATTERN =
            Pattern.compile("(?m)^[ \\t]*-[ \\t]*(?:CAVE_ENTRANCES|CAVE_CARVERS)[ \\t]*\\r?\\n?");
    // 地下・構造物スクリプトなど地表から見えない重い生成ステージを除外し、1人分の生成で MSPT が跳ね上がるのを防ぐ。
    private static final Set<String> SKIPPED_STAGES = Set.of(
            "global-preprocessors", "structures", "ores", "deposits", "underwater-flora");

    private final File dataFolder;
    private final WorldHandle worldHandle = new Minestom26WorldHandle();
    private final ItemHandle itemHandle = new Minestom26ItemHandle();

    public StellaSeedTerraPlatform(Path dataFolder) {
        this.dataFolder = Objects.requireNonNull(dataFolder).toFile();
        // load() が同梱 Overworld.zip を展開した後に縮小パックを派生させ、
        // PlatformInitializationEvent 内で全パックを 1 回だけ読み込む。
        load();
        ensureStellaSeedPack();
        getEventManager().callEvent(new PlatformInitializationEvent());
    }

    /** ステラシード専用の縮小バイオームパック（未生成時は標準 Overworld パック）を返す。 */
    public ConfigPack overworldPack() {
        return getConfigRegistry().getByID(STELLA_PACK_ID)
                .or(() -> getConfigRegistry().getByID(FALLBACK_PACK_ID))
                .or(() -> getConfigRegistry().entries().stream().findFirst())
                .orElseThrow(() -> new IllegalStateException("Terra の設定パックを読み込めませんでした"));
    }

    /**
     * ステラシードで使用する単一パック（StellaSeed.zip、未生成時は Overworld.zip）のみを読み込む。
     * 未使用の ReimagEND.zip 等をロードしないため起動時間・メモリを削減し、外部パック由来のエラーも抑止する。
     */
    @Override
    protected boolean loadConfigPacks() {
        getRawConfigRegistry().clear();
        Path packsDir = dataFolder.toPath().resolve("packs");
        Path stellaZip = packsDir.resolve("StellaSeed.zip");
        Path fallbackZip = packsDir.resolve("Overworld.zip");
        Path target = Files.isRegularFile(stellaZip) ? stellaZip : fallbackZip;
        if (!Files.isRegularFile(target)) {
            return super.loadConfigPacks();
        }
        try {
            ConfigPack pack = new ConfigPackImpl(target, this);
            getRawConfigRegistry().registerChecked(pack.getRegistryKey(), pack);
            return true;
        } catch (IOException | RuntimeException failure) {
            ServerExceptions.report("StellaSeedTerraPlatform#loadConfigPacks:" + target.getFileName(), failure);
            return super.loadConfigPacks();
        }
    }

    /** 同梱 Overworld.zip から、120〜200 ブロック周期でバイオームが切り替わる STELLA_SEED パックを派生生成する。 */
    private boolean ensureStellaSeedPack() {
        Path packsDir = dataFolder.toPath().resolve("packs");
        Path sourceZip = packsDir.resolve("Overworld.zip");
        if (!Files.isRegularFile(sourceZip)) return false;
        Path targetZip = packsDir.resolve("StellaSeed.zip");
        if (isCurrentStellaSeedPack(targetZip)) return true;

        Path tempZip = packsDir.resolve("StellaSeed.zip.tmp");
        try {
            Files.createDirectories(packsDir);
            try (ZipFile source = new ZipFile(sourceZip.toFile(), StandardCharsets.UTF_8);
                 ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(tempZip), StandardCharsets.UTF_8)) {
                Enumeration<? extends ZipEntry> entries = source.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    String name = entry.getName();
                    if (PACK_VERSION_ENTRY.equals(name)) continue;
                    ZipEntry copy = new ZipEntry(name);
                    out.putNextEntry(copy);
                    if (!entry.isDirectory()) {
                        if ("pack.yml".equals(name)) {
                            String yaml = readUtf8(source.getInputStream(entry));
                            String patched = PACK_ID_PATTERN.matcher(yaml).replaceFirst("id: " + STELLA_PACK_ID);
                            patched = stripHeavyStages(patched);
                            out.write(patched.getBytes(StandardCharsets.UTF_8));
                        } else if ("customization.yml".equals(name)) {
                            String yaml = readUtf8(source.getInputStream(entry));
                            String patched = patchCustomizationYaml(yaml);
                            out.write(patched.getBytes(StandardCharsets.UTF_8));
                        } else if ("biomes/abstract/carving/carving_sampler_template.yml".equals(name)) {
                            // 3D 洞窟カービングの閾値を上限以上に引き上げ、地表貫通洞窟や地下空洞の生成を抑止する。
                            String yaml = readUtf8(source.getInputStream(entry));
                            String patched = replaceYamlScalarIndented(yaml, "carvingThreshold", "1.5");
                            out.write(patched.getBytes(StandardCharsets.UTF_8));
                        } else if ("biomes/abstract/base.yml".equals(name)) {
                            // 地表の洞窟入口・カーバー構造物を除外し、歩行中に縦穴へ落下する事故を防ぐ。
                            String yaml = readUtf8(source.getInputStream(entry));
                            String patched = CAVE_FEATURES_PATTERN.matcher(yaml).replaceAll("");
                            out.write(patched.getBytes(StandardCharsets.UTF_8));
                        } else {
                            try (InputStream in = source.getInputStream(entry)) {
                                in.transferTo(out);
                            }
                        }
                    }
                    out.closeEntry();
                }
                out.putNextEntry(new ZipEntry(PACK_VERSION_ENTRY));
                out.write(PACK_VERSION.getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
            Files.move(tempZip, targetZip, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException failure) {
            ServerExceptions.report("StellaSeedTerraPlatform#ensureStellaSeedPack", failure);
            try {
                Files.deleteIfExists(tempZip);
            } catch (IOException ignored) {
                // 一時ファイル削除失敗は元の例外報告を優先する。
            }
            return false;
        }
    }

    private static boolean isCurrentStellaSeedPack(Path targetZip) {
        if (!Files.isRegularFile(targetZip)) return false;
        try (ZipFile zip = new ZipFile(targetZip.toFile(), StandardCharsets.UTF_8)) {
            ZipEntry versionEntry = zip.getEntry(PACK_VERSION_ENTRY);
            if (versionEntry == null) return false;
            return PACK_VERSION.equals(readUtf8(zip.getInputStream(versionEntry)).strip());
        } catch (IOException failure) {
            return false;
        }
    }

    private static String patchCustomizationYaml(String yaml) {
        // 2〜3 セクター開拓（約 120〜200 ブロック）でバイオームと地表の見た目が移り変わる周期へ調整する。
        String result = replaceYamlScalar(yaml, "global-scale", "0.35");
        result = replaceYamlScalar(result, "continental-offset", "0.65");
        result = replaceYamlScalar(result, "continental-scale", "1.0");
        result = replaceYamlScalar(result, "temperature-scale", "0.50");
        result = replaceYamlScalar(result, "precipitation-scale", "0.50");
        result = replaceYamlScalar(result, "variation-scale", "0.65");
        return result;
    }

    private static String stripHeavyStages(String yaml) {
        StringBuilder out = new StringBuilder(yaml.length());
        String[] lines = yaml.split("\\r?\\n", -1);
        boolean inStages = false;
        boolean skippingEntry = false;
        for (String line : lines) {
            if (!inStages) {
                out.append(line).append('\n');
                if (line.strip().equals("stages:")) inStages = true;
                continue;
            }
            if (!line.isEmpty() && !Character.isWhitespace(line.charAt(0)) && !line.startsWith("#")) {
                inStages = false;
                skippingEntry = false;
                out.append(line).append('\n');
                continue;
            }
            String trimmed = line.strip();
            if (trimmed.startsWith("- id:")) {
                String id = trimmed.substring(5).strip();
                skippingEntry = SKIPPED_STAGES.contains(id);
            }
            if (!skippingEntry) {
                out.append(line).append('\n');
            }
        }
        return out.toString();
    }

    private static String replaceYamlScalar(String yaml, String key, String value) {
        Pattern pattern = Pattern.compile("(?m)^(" + Pattern.quote(key) + ":\\s*)([^\\s#]+)");
        return pattern.matcher(yaml).replaceFirst("$1" + value);
    }

    private static String replaceYamlScalarIndented(String yaml, String key, String value) {
        Pattern pattern = Pattern.compile("(?m)^([ \\t]*" + Pattern.quote(key) + ":\\s*)([^\\s#]+)");
        return pattern.matcher(yaml).replaceFirst("$1" + value);
    }

    private static String readUtf8(InputStream in) throws IOException {
        try (InputStream stream = in) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** Minestom 26.3 の Block を Terra の BlockState へラップする。 */
    public static BlockState wrapBlock(Block block) {
        return Minestom26BlockState.wrap(block);
    }

    /** stateId からキャッシュ済みの Terra BlockState を直接取得する（ゼロアロケーション経路）。 */
    static BlockState wrapStateId(int stateId) {
        return Minestom26BlockState.wrapStateId(stateId);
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
        private static final int STATE_CACHE_LIMIT = 65536;
        private static final int TYPE_CACHE_LIMIT = 4096;
        private static final Minestom26BlockState[] STATE_CACHE = new Minestom26BlockState[STATE_CACHE_LIMIT];
        private static final Minestom26BlockType[] TYPE_CACHE = new Minestom26BlockType[TYPE_CACHE_LIMIT];
        static final Minestom26BlockState AIR = new Minestom26BlockState(Block.AIR);
        // Minecraft 1.21.9+ / 26.3 で改名されたブロック ID を Terra 同梱パックから解決するためのエイリアス。
        private static final Map<String, String> LEGACY_BLOCK_ALIASES = Map.of(
                "minecraft:chain", "minecraft:iron_chain",
                "chain", "minecraft:iron_chain",
                "minecraft:grass", "minecraft:short_grass",
                "grass", "minecraft:short_grass");

        private final Block block;
        private final Minestom26BlockType blockType;

        private Minestom26BlockState(Block block) {
            this.block = block == null ? Block.AIR : block;
            this.blockType = blockTypeFor(this.block);
        }

        private static Minestom26BlockType blockTypeFor(Block block) {
            int id = block.id();
            if (id >= 0 && id < TYPE_CACHE_LIMIT) {
                Minestom26BlockType cached = TYPE_CACHE[id];
                if (cached != null) return cached;
                Block base = Block.fromBlockId(id);
                Minestom26BlockType created = new Minestom26BlockType(base != null ? base : block);
                TYPE_CACHE[id] = created;
                return created;
            }
            return new Minestom26BlockType(block);
        }

        static Minestom26BlockState wrap(Block block) {
            if (block == null || block == Block.AIR) return AIR;
            int stateId = block.stateId();
            if (!block.hasNbt() && block.handler() == null && stateId >= 0 && stateId < STATE_CACHE_LIMIT) {
                Minestom26BlockState cached = STATE_CACHE[stateId];
                if (cached != null) return cached;
                Minestom26BlockState created = new Minestom26BlockState(block);
                STATE_CACHE[stateId] = created;
                return created;
            }
            return new Minestom26BlockState(block);
        }

        static Minestom26BlockState wrapStateId(int stateId) {
            if (stateId <= 0) return AIR;
            if (stateId < STATE_CACHE_LIMIT) {
                Minestom26BlockState cached = STATE_CACHE[stateId];
                if (cached != null) return cached;
            }
            Block block = Block.fromStateId(stateId);
            return block == null || block.air() ? AIR : wrap(block);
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
            return blockType;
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
