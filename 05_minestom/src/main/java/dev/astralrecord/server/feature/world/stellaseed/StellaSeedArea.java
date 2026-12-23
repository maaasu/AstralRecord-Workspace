package dev.astralrecord.server.feature.world.stellaseed;

import com.dfsek.terra.api.world.biome.Biome;
import com.dfsek.terra.api.world.biome.PlatformBiome;
import com.dfsek.terra.api.world.biome.generation.BiomeProvider;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.Material;

/**
 * ステラシードの開拓セクターおよび挑戦マップのエリア種別定義。
 * Terra の地表バイオームに連動する 4 自然エリアと、深度・確率で出現する 2 特殊エリアを管理する。
 */
public enum StellaSeedArea {
    PLAINS(
            "plains",
            "平原・丘陵",
            "汎用・物理・移動系",
            Material.GRASS_BLOCK,
            NamedTextColor.AQUA,
            Block.STONE_BRICKS,
            Block.MOSSY_STONE_BRICKS,
            Block.SEA_LANTERN,
            Block.LIGHT_BLUE_STAINED_GLASS_PANE,
            0x66EEFF,
            false,
            List.of("midgard_grassboar", "midgard_moss_shell", "arneria_clay_sentinel", "arneria_wall_archer"),
            List.of("moss_tomb_elite_stalker", "moss_tomb_elite_warden")),
    FOREST(
            "forest",
            "森林・湿地",
            "自然・毒・持続・バフ系",
            Material.MOSS_BLOCK,
            NamedTextColor.GREEN,
            Block.MOSSY_COBBLESTONE,
            Block.DEEPSLATE_TILES,
            Block.VERDANT_FROGLIGHT,
            Block.LIME_STAINED_GLASS_PANE,
            0x6EEB83,
            false,
            List.of("midgard_moss_shell", "moss_tomb_moss_rusher", "moss_tomb_ruin_archer", "midgard_grassboar"),
            List.of("moss_tomb_elite_stalker", "moss_tomb_elite_warden")),
    DESERT(
            "desert",
            "砂漠・渓谷",
            "炎・爆発・投射物系",
            Material.SMOOTH_SANDSTONE,
            NamedTextColor.GOLD,
            Block.SMOOTH_SANDSTONE,
            Block.CUT_SANDSTONE,
            Block.OCHRE_FROGLIGHT,
            Block.ORANGE_STAINED_GLASS_PANE,
            0xFFB347,
            false,
            List.of("arneria_clay_sentinel", "arneria_wall_archer", "arneria_nightbone", "moss_tomb_ruin_guard"),
            List.of("moss_tomb_elite_warden", "moss_tomb_elite_stalker")),
    SNOW(
            "snow",
            "雪山・氷河",
            "氷・冷却・範囲制圧系",
            Material.PACKED_ICE,
            NamedTextColor.WHITE,
            Block.POLISHED_DIORITE,
            Block.CALCITE,
            Block.SEA_LANTERN,
            Block.WHITE_STAINED_GLASS_PANE,
            0xC8F4FF,
            false,
            List.of("arneria_nightbone", "arneria_wall_archer", "moss_tomb_ruin_guard", "moss_tomb_ruin_archer"),
            List.of("moss_tomb_elite_warden", "moss_tomb_elite_stalker")),
    RUINS(
            "ruins",
            "廃墟都市",
            "雷・詠唱速度・会心系",
            Material.CRACKED_STONE_BRICKS,
            NamedTextColor.LIGHT_PURPLE,
            Block.CRACKED_STONE_BRICKS,
            Block.DEEPSLATE_TILES,
            Block.PEARLESCENT_FROGLIGHT,
            Block.MAGENTA_STAINED_GLASS_PANE,
            0xD580FF,
            true,
            List.of("moss_tomb_ruin_guard", "moss_tomb_ruin_archer", "arneria_nightbone", "moss_tomb_moss_rusher"),
            List.of("moss_tomb_elite_stalker", "moss_tomb_elite_warden")),
    CRYSTAL_CAVE(
            "crystal_cave",
            "水晶洞窟",
            "スキル特化・高難度",
            Material.AMETHYST_CLUSTER,
            NamedTextColor.DARK_PURPLE,
            Block.COBBLED_DEEPSLATE,
            Block.AMETHYST_BLOCK,
            Block.AMETHYST_BLOCK,
            Block.PURPLE_STAINED_GLASS_PANE,
            0xA855F7,
            true,
            List.of("arneria_nightbone", "moss_tomb_ruin_guard", "moss_tomb_ruin_archer", "arneria_clay_sentinel"),
            List.of("moss_tomb_elite_warden", "moss_tomb_elite_stalker"));

    private final String id;
    private final String displayName;
    private final String sigilHint;
    private final Material icon;
    private final NamedTextColor accentColor;
    private final Block pedestalPrimary;
    private final Block pedestalSecondary;
    private final Block obeliskCore;
    private final Block obeliskPane;
    private final int particleRgb;
    private final boolean specialNode;
    private final List<String> enemyPool;
    private final List<String> elitePool;

    StellaSeedArea(
            String id,
            String displayName,
            String sigilHint,
            Material icon,
            NamedTextColor accentColor,
            Block pedestalPrimary,
            Block pedestalSecondary,
            Block obeliskCore,
            Block obeliskPane,
            int particleRgb,
            boolean specialNode,
            List<String> enemyPool,
            List<String> elitePool) {
        this.id = id;
        this.displayName = displayName;
        this.sigilHint = sigilHint;
        this.icon = icon;
        this.accentColor = accentColor;
        this.pedestalPrimary = pedestalPrimary;
        this.pedestalSecondary = pedestalSecondary;
        this.obeliskCore = obeliskCore;
        this.obeliskPane = obeliskPane;
        this.particleRgb = particleRgb;
        this.specialNode = specialNode;
        this.enemyPool = enemyPool;
        this.elitePool = elitePool;
    }

    public String id() { return id; }
    public String displayName() { return displayName; }
    public String sigilHint() { return sigilHint; }
    public Material icon() { return icon; }
    public NamedTextColor accentColor() { return accentColor; }
    public Block pedestalPrimary() { return pedestalPrimary; }
    public Block pedestalSecondary() { return pedestalSecondary; }
    public Block obeliskCore() { return obeliskCore; }
    public Block obeliskPane() { return obeliskPane; }
    public int particleRgb() { return particleRgb; }
    public boolean specialNode() { return specialNode; }

    /** 星標とステラマップで共有するエリアの特徴。追加の効果も実際の定義からこの一覧へ集約する。 */
    List<Component> features() {
        Component hint = Component.text("シジル傾向　" + sigilHint, NamedTextColor.YELLOW);
        return specialNode ? List.of(Component.text("特殊エリア", accentColor), hint) : List.of(hint);
    }

    public List<String> enemyPool() { return enemyPool; }
    public List<String> elitePool() { return elitePool; }

    /** ID 文字列から対応するエリア種別を復元する（未知・null は null）。 */
    public static StellaSeedArea fromId(String id) {
        if (id == null || id.isBlank()) return null;
        for (StellaSeedArea area : values()) {
            if (area.id.equals(id)) return area;
        }
        return null;
    }

    /** バイオーム計算なしで決定できる特殊エリア（水晶洞窟・廃墟都市）を返し、通常エリアは null を返す。 */
    static StellaSeedArea specialAreaOrNull(long seed, int sectorX, int sectorZ) {
        int depth = Math.abs(sectorX) + Math.abs(sectorZ);
        long mixed = mix(seed, sectorX, sectorZ);
        if (depth >= 3 && Math.floorMod(mixed, 8) == 0) {
            return CRYSTAL_CAVE;
        }
        if (depth >= 2 && Math.floorMod(mixed >>> 4, 9) == 0) {
            return RUINS;
        }
        return null;
    }

    /**
     * セクター周辺の 5 点サンプリング（中心＋四方 12 ブロック）による多数決で Terra 地表バイオームを判定し、
     * 深度・確率条件と合わせて対象エリアを決定的に選定する。川 1 点による誤判定を防ぐ。
     */
    public static StellaSeedArea resolveForSector(
            BiomeProvider biomeProvider, long seed, int centerWorldX, int centerWorldZ, int seaLevel,
            int sectorX, int sectorZ) {
        StellaSeedArea special = specialAreaOrNull(seed, sectorX, sectorZ);
        if (special != null) return special;
        if (biomeProvider == null) return PLAINS;
        int[][] offsets = {{0, 0}, {12, 0}, {-12, 0}, {0, 12}, {0, -12}};
        Map<StellaSeedArea, Integer> counts = new EnumMap<>(StellaSeedArea.class);
        for (int[] offset : offsets) {
            Biome sample = biomeProvider.getBiome(centerWorldX + offset[0], seaLevel, centerWorldZ + offset[1], seed);
            StellaSeedArea area = classifyTerraBiome(sample);
            counts.merge(area, 1, Integer::sum);
        }
        StellaSeedArea best = PLAINS;
        int bestCount = -1;
        for (StellaSeedArea candidate : new StellaSeedArea[] {FOREST, DESERT, SNOW, PLAINS}) {
            int c = counts.getOrDefault(candidate, 0);
            if (c > bestCount) {
                bestCount = c;
                best = candidate;
            }
        }
        return best;
    }

    /**
     * セクター座標・ワールドシード・Terra の地表バイオームから対象エリアを決定的に選定する。
     */
    public static StellaSeedArea resolveForSector(Biome terraBiome, long seed, int sectorX, int sectorZ) {
        StellaSeedArea special = specialAreaOrNull(seed, sectorX, sectorZ);
        if (special != null) return special;
        return classifyTerraBiome(terraBiome);
    }

    /** Terra の Biome ID およびバニラ PlatformBiome キーから 4 自然エリアへ分類する。 */
    public static StellaSeedArea classifyTerraBiome(Biome terraBiome) {
        if (terraBiome == null) return PLAINS;
        StringBuilder tokens = new StringBuilder();
        String id = terraBiome.getID();
        if (id != null) tokens.append(id.toLowerCase(Locale.ROOT)).append(' ');
        PlatformBiome platformBiome = terraBiome.getPlatformBiome();
        if (platformBiome != null && platformBiome.getHandle() != null) {
            Object handle = platformBiome.getHandle();
            String keyStr = handle instanceof Key key ? key.value() : handle.toString();
            tokens.append(keyStr.toLowerCase(Locale.ROOT));
        }
        String text = tokens.toString();
        if (containsAny(text, "snow", "ice", "frozen", "glacier", "tundra", "polar", "frost", "arctic",
                "boreal_snowy", "jagged_peaks")) {
            return SNOW;
        }
        if (containsAny(text, "desert", "badlands", "mesa", "arid", "canyon", "red_sand", "hot_steppe",
                "arid_steppe", "dune", "oasis", "eroded", "savanna_dry")) {
            return DESERT;
        }
        if (containsAny(text, "forest", "taiga", "jungle", "swamp", "mangrove", "wood", "grove", "birch", "oak",
                "spruce", "rainforest", "monsoon", "bog", "marsh", "mire", "redwood", "pine", "sakura", "cherry",
                "bamboo", "lush", "pale_garden")) {
            return FOREST;
        }
        return PLAINS;
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String needle : needles) {
            if (haystack.contains(needle)) return true;
        }
        return false;
    }

    static long mix(long seed, int sx, int sz) {
        long h = seed ^ (sx * 0x9E3779B97F4A7C15L) ^ (sz * 0xBF58476D1CE4E5B9L);
        h ^= (h >>> 30);
        h *= 0xBF58476D1CE4E5B9L;
        h ^= (h >>> 27);
        h *= 0x94D049BB133111EBL;
        return h ^ (h >>> 31);
    }
}
