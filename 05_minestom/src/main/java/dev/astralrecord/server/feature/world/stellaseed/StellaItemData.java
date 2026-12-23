package dev.astralrecord.server.feature.world.stellaseed;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.shared.item.ItemAppearance;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.component.DataComponents;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.CustomModelData;

/**
 * ステラシードの固有アイテム（観測盤・ステラの種・結実の観測盤）のデータ表現、
 * 拡張可能な能力土台、2 種類の生成経路（ゴールド購入型／ドロップ獲得型）、
 * およびクリア時の融合・成長判定を管理する。
 */
public final class StellaItemData {
    public static final String INSTANCE_TYPE = "STELLA_ITEM";
    public static final String ITEM_ID_OBSERVATION_DISC = "10a00423";
    public static final String ITEM_ID_STELLA_SEED = "10a00424";
    public static final String ITEM_ID_FRUITED_DISC = "10a00425";

    public static final int CMD_OBSERVATION_DISC = 220478;
    public static final int CMD_STELLA_SEED = 220479;
    public static final int CMD_FRUITED_DISC = 220480;

    public static final int MIN_GROWTH = 1;
    public static final int MAX_GROWTH = 10;

    // 成長度 1..9 から次段階へ上がる基本成功率（%）。
    // 1 個のみ（単体成長）は低く、2 個・3 個（融合）ほど高くなる。
    private static final int[] BASE_RATE_SOLO = {25, 18, 12, 9, 7, 5, 4, 3, 2};
    private static final int[] BASE_RATE_DUO = {50, 35, 22, 17, 13, 10, 7, 5, 4};
    private static final int[] BASE_RATE_TRIO = {70, 50, 30, 24, 18, 14, 10, 8, 5};
    private static final int MAX_FINAL_SUCCESS_RATE = 95;

    private StellaItemData() {}

    public enum Kind {
        OBSERVATION_DISC(ITEM_ID_OBSERVATION_DISC, "観測盤", Material.RECOVERY_COMPASS, CMD_OBSERVATION_DISC, NamedTextColor.AQUA),
        STELLA_SEED(ITEM_ID_STELLA_SEED, "ステラの種", Material.TORCHFLOWER_SEEDS, CMD_STELLA_SEED, NamedTextColor.GREEN),
        FRUITED_DISC(ITEM_ID_FRUITED_DISC, "結実の観測盤", Material.NETHER_STAR, CMD_FRUITED_DISC, NamedTextColor.GOLD);

        public final String itemId;
        public final String displayName;
        public final Material icon;
        public final int customModelData;
        public final NamedTextColor color;

        Kind(String itemId, String displayName, Material icon, int customModelData, NamedTextColor color) {
            this.itemId = itemId;
            this.displayName = displayName;
            this.icon = icon;
            this.customModelData = customModelData;
            this.color = color;
        }

        public boolean isDisc() {
            return this == OBSERVATION_DISC || this == FRUITED_DISC;
        }

        public static Kind fromItemId(String itemId) {
            if (itemId == null) return null;
            for (Kind k : values()) {
                if (k.itemId.equalsIgnoreCase(itemId.strip())) return k;
            }
            return null;
        }

        public static Kind parse(String raw) {
            if (raw == null || raw.isBlank()) return null;
            try {
                return valueOf(raw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                return null;
            }
        }
    }

    /** 生成経路の区別。SHOP_GOLD はドロップより控えめな数値範囲で抽選する。 */
    public enum SourceType {
        SHOP_GOLD("ゴールド購入"),
        DROP("ドロップ獲得"),
        FUSION("融合生成"),
        FRUITED("最大成長変化");

        public final String label;

        SourceType(String label) {
            this.label = label;
        }

        public static SourceType parse(String raw) {
            if (raw == null || raw.isBlank()) return DROP;
            try {
                return valueOf(raw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                return DROP;
            }
        }
    }

    /**
     * 拡張可能な能力土台。
     * すべての能力は「プレイヤーへの恩恵」と「敵の強化」を 1 セットで持つ。
     * 将来シジルタグ別のドロップ率増加などをここへ追加できる。
     */
    public enum AbilityType {
        // --- 観測盤向け（全体・分かりやすい強力効果） ---
        DISC_SIGIL_DROP_ALL(
                true,
                "シジル全体ドロップ率 +%d%%",
                "敵の最大HP +%d%%"),
        DISC_EXTRA_DEATHS(
                true,
                "許容死亡回数 +%d回",
                "敵の攻撃力 +%d%%"),

        // --- ステラの種向け（融合・報酬・将来シジルタグ用の土台） ---
        SEED_FUSION_RATE(
                false,
                "種融合の成長成功率 +%d%%",
                "雑魚モブの防御力 +%d%%"),
        SEED_REWARD_BONUS(
                false,
                "クリア報酬ボーナス +%d%%",
                "エリートの最大HP +%d%%"),
        SEED_BOSS_BOUNTY(
                false,
                "ボス報酬ボーナス +%d%%",
                "ボスの攻撃力 +%d%%");

        public final boolean forDisc;
        private final String benefitFormat;
        private final String enemyFormat;

        AbilityType(boolean forDisc, String benefitFormat, String enemyFormat) {
            this.forDisc = forDisc;
            this.benefitFormat = benefitFormat;
            this.enemyFormat = enemyFormat;
        }

        public String formatBenefit(int value) {
            return String.format(Locale.ROOT, benefitFormat, value);
        }

        public String formatEnemy(int enemyValue) {
            return String.format(Locale.ROOT, enemyFormat, enemyValue);
        }

        public static AbilityType parse(String raw) {
            if (raw == null || raw.isBlank()) return null;
            try {
                return valueOf(raw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                return null;
            }
        }
    }

    /** 恩恵と敵強化が 1 セットになった能力エントリ。 */
    public record Ability(AbilityType type, int value, int enemyValue) {
        public Ability {
            Objects.requireNonNull(type);
            value = Math.max(1, value);
            enemyValue = Math.max(0, enemyValue);
        }

        JsonObject toJson() {
            JsonObject obj = new JsonObject();
            obj.addProperty("type", type.name());
            obj.addProperty("value", value);
            obj.addProperty("enemyValue", enemyValue);
            return obj;
        }

        static Ability fromJson(JsonObject obj) {
            if (obj == null) return null;
            AbilityType type = obj.has("type") ? AbilityType.parse(obj.get("type").getAsString()) : null;
            if (type == null) return null;
            int val = obj.has("value") ? obj.get("value").getAsInt() : 1;
            int enemyVal = obj.has("enemyValue") ? obj.get("enemyValue").getAsInt() : val;
            return new Ability(type, val, enemyVal);
        }
    }

    /** ステラアイテム個体のメモリ表現。 */
    public record Instance(
            UUID instanceId,
            Kind kind,
            int growthLevel,
            SourceType sourceType,
            List<Ability> abilities) {
        public Instance {
            Objects.requireNonNull(instanceId);
            Objects.requireNonNull(kind);
            Objects.requireNonNull(sourceType);
            abilities = abilities == null ? List.of() : List.copyOf(abilities);
            growthLevel = kind == Kind.STELLA_SEED ? Math.clamp(growthLevel, MIN_GROWTH, MAX_GROWTH) : 0;
        }

        public boolean isPlainDisc() {
            return kind == Kind.OBSERVATION_DISC && abilities.isEmpty();
        }

        public int allowedDeaths() {
            int total = 0;
            for (Ability a : abilities) {
                if (a.type() == AbilityType.DISC_EXTRA_DEATHS) total += a.value();
            }
            return total;
        }

        public int fusionRateBonusPct() {
            int total = 0;
            for (Ability a : abilities) {
                if (a.type() == AbilityType.SEED_FUSION_RATE) total += a.value();
            }
            return total;
        }

        public String toDetailsJson() {
            JsonObject root = new JsonObject();
            root.addProperty("kind", kind.name());
            root.addProperty("growthLevel", growthLevel);
            root.addProperty("sourceType", sourceType.name());
            JsonArray arr = new JsonArray();
            for (Ability a : abilities) arr.add(a.toJson());
            root.add("abilities", arr);
            return root.toString();
        }

        /** API の PlayerStateSnapshotSaveRequest.StellaItems 要素を構築する。 */
        public JsonObject toSnapshotPayload() {
            JsonObject obj = new JsonObject();
            obj.addProperty("instanceId", instanceId.toString());
            obj.addProperty("isNew", true);
            obj.addProperty("itemId", kind.itemId);
            obj.addProperty("itemKind", kind.name());
            obj.addProperty("growthLevel", growthLevel);
            obj.addProperty("sourceType", sourceType.name());
            obj.addProperty("detailsJson", toDetailsJson());
            return obj;
        }

        /** 表示用 ItemStack を生成する（GUI・アイコン表示用）。 */
        public ItemStack toDisplayStack() {
            String titleText = kind == Kind.STELLA_SEED
                    ? kind.displayName + " [成長度 " + growthLevel + "]"
                    : (isPlainDisc() ? "無印の観測盤" : kind.displayName);
            List<Component> lore = new ArrayList<>();
            if (kind == Kind.STELLA_SEED) {
                lore.add(Component.text("成長度: " + growthLevel + " / " + MAX_GROWTH + "（" + sourceType.label + "）", NamedTextColor.GRAY));
            } else {
                lore.add(Component.text("許容死亡回数: " + (allowedDeaths() == 0 ? "0回（1回死亡で失敗）" : allowedDeaths() + "回"),
                        allowedDeaths() == 0 ? NamedTextColor.RED : NamedTextColor.YELLOW));
                lore.add(Component.text("入手経路: " + sourceType.label, NamedTextColor.DARK_GRAY));
            }
            if (abilities.isEmpty()) {
                lore.add(Component.text("特殊能力: なし", NamedTextColor.DARK_GRAY));
            } else {
                lore.add(Component.empty());
                for (Ability a : abilities) {
                    lore.add(Component.text("+ " + a.type().formatBenefit(a.value()), NamedTextColor.GREEN));
                    if (a.enemyValue() > 0) {
                        lore.add(Component.text("- " + a.type().formatEnemy(a.enemyValue()), NamedTextColor.RED));
                    }
                }
            }
            return ItemAppearance.hideVanillaTooltip(ItemStack.of(kind.icon)
                    .with(DataComponents.CUSTOM_NAME, Component.text(titleText, kind.color, TextDecoration.BOLD)
                            .decoration(TextDecoration.ITALIC, false))
                    .with(DataComponents.LORE, lore.stream()
                            .map(c -> c.decoration(TextDecoration.ITALIC, false)).toList())
                    .with(DataComponents.CUSTOM_MODEL_DATA,
                            new CustomModelData(List.of((float) kind.customModelData), List.of(), List.of(), List.of()))
                    .with(DataComponents.MAX_STACK_SIZE, 1));
        }
    }

    /** 通常バッグ・倉庫・ゴミ箱で生成された ItemStack に、STELLA_ITEM の個体情報（成長度・能力・許容死亡回数）を追記する。 */
    public static ItemStack decorateItemStack(ItemStack base, InventoryStore.Entry row) {
        if (row == null) return base;
        return decorateItemStack(base, row.instanceId(), row.instanceType(), row.itemId(), row.metadata());
    }

    public static ItemStack decorateItemStack(
            ItemStack base, UUID instanceId, String instanceType, String itemId, String metadata) {
        if (base == null || instanceId == null) return base;
        if (!INSTANCE_TYPE.equalsIgnoreCase(Objects.toString(instanceType, ""))) return base;
        Instance item = parseFromMetadata(instanceId, itemId, metadata);
        if (item == null) return base;
        String suffix = item.kind() == Kind.STELLA_SEED
                ? " [成長度 " + item.growthLevel() + "]"
                : (item.isPlainDisc() ? "（無印）" : "");
        Component currentName = base.get(DataComponents.CUSTOM_NAME);
        Component decoratedName = currentName != null && !suffix.isEmpty()
                ? currentName.append(Component.text(suffix, item.kind().color).decoration(TextDecoration.ITALIC, false))
                : currentName;
        List<Component> lore = new ArrayList<>(base.get(DataComponents.LORE, List.of()));
        lore.add(Component.empty());
        if (item.kind() == Kind.STELLA_SEED) {
            lore.add(Component.text("成長度: " + item.growthLevel() + " / " + MAX_GROWTH
                    + "（" + item.sourceType().label + "）", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
        } else {
            lore.add(Component.text("許容死亡回数: "
                            + (item.allowedDeaths() == 0 ? "0回（1回死亡で失敗）" : item.allowedDeaths() + "回"),
                    item.allowedDeaths() == 0 ? NamedTextColor.RED : NamedTextColor.YELLOW)
                    .decoration(TextDecoration.ITALIC, false));
            lore.add(Component.text("入手経路: " + item.sourceType().label, NamedTextColor.DARK_GRAY)
                    .decoration(TextDecoration.ITALIC, false));
        }
        if (item.abilities().isEmpty()) {
            lore.add(Component.text("特殊能力: なし", NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false));
        } else {
            for (Ability a : item.abilities()) {
                lore.add(Component.text("+ " + a.type().formatBenefit(a.value()), NamedTextColor.GREEN)
                        .decoration(TextDecoration.ITALIC, false));
                if (a.enemyValue() > 0) {
                    lore.add(Component.text("- " + a.type().formatEnemy(a.enemyValue()), NamedTextColor.RED)
                            .decoration(TextDecoration.ITALIC, false));
                }
            }
        }
        ItemStack updated = base.with(DataComponents.LORE, lore);
        if (decoratedName != null) updated = updated.with(DataComponents.CUSTOM_NAME, decoratedName);
        return updated;
    }

    /** metadata_json から個体情報を復元する。 */
    public static Instance parseFromMetadata(UUID instanceId, String itemId, String metadataJson) {
        Kind fallbackKind = Kind.fromItemId(itemId);
        if (instanceId == null || fallbackKind == null) return null;
        if (metadataJson == null || metadataJson.isBlank()) {
            return new Instance(instanceId, fallbackKind, fallbackKind == Kind.STELLA_SEED ? 1 : 0, SourceType.DROP, List.of());
        }
        try {
            JsonElement parsed = JsonParser.parseString(metadataJson);
            if (!parsed.isJsonObject()) {
                return new Instance(instanceId, fallbackKind, fallbackKind == Kind.STELLA_SEED ? 1 : 0, SourceType.DROP, List.of());
            }
            JsonObject obj = parsed.getAsJsonObject();
            Kind kind = obj.has("kind") ? Kind.parse(obj.get("kind").getAsString()) : fallbackKind;
            if (kind == null) kind = fallbackKind;
            int growth = obj.has("growthLevel") ? obj.get("growthLevel").getAsInt() : (kind == Kind.STELLA_SEED ? 1 : 0);
            SourceType source = obj.has("sourceType") ? SourceType.parse(obj.get("sourceType").getAsString()) : SourceType.DROP;
            List<Ability> abilities = new ArrayList<>();
            if (obj.has("abilities") && obj.get("abilities").isJsonArray()) {
                for (JsonElement el : obj.getAsJsonArray("abilities")) {
                    if (!el.isJsonObject()) continue;
                    Ability a = Ability.fromJson(el.getAsJsonObject());
                    if (a != null) abilities.add(a);
                }
            }
            return new Instance(instanceId, kind, growth, source, abilities);
        } catch (RuntimeException ignored) {
            return new Instance(instanceId, fallbackKind, fallbackKind == Kind.STELLA_SEED ? 1 : 0, SourceType.DROP, List.of());
        }
    }

    // ==================== 2種類の生成経路 ====================

    /** ゴールド交換用の無印観測盤（効果なし・許容死亡 0 回）を生成する。 */
    public static Instance createPlainDisc() {
        return new Instance(UUID.randomUUID(), Kind.OBSERVATION_DISC, 0, SourceType.SHOP_GOLD, List.of());
    }

    /**
     * ゴールド購入型のステラの種を生成する。
     * ドロップ型よりも弱い数値範囲（能力 0〜1 個、値 10〜30%）で抽選する。
     */
    public static Instance rollSeedFromGoldShop(Random rng) {
        List<Ability> abilities = new ArrayList<>();
        // 30% は無能力の素の種、70% は控えめな能力 1 個付き。
        if (rng.nextInt(100) >= 30) {
            abilities.add(rollSeedAbility(rng, 10, 30));
        }
        return new Instance(UUID.randomUUID(), Kind.STELLA_SEED, 1, SourceType.SHOP_GOLD, abilities);
    }

    /**
     * ドロップ獲得型のステラの種を生成する。
     * ゴールド購入型より強い数値範囲（能力 1〜2 個、値 25〜90%）で抽選する。
     */
    public static Instance rollSeedFromDrop(int baseGrowth, Random rng) {
        int growth = Math.clamp(baseGrowth, MIN_GROWTH, Math.min(5, MAX_GROWTH));
        int count = rng.nextInt(100) < 40 ? 2 : 1;
        Map<AbilityType, Ability> picked = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            Ability a = rollSeedAbility(rng, 25, 90);
            picked.putIfAbsent(a.type(), a);
        }
        return new Instance(UUID.randomUUID(), Kind.STELLA_SEED, growth, SourceType.DROP, List.copyOf(picked.values()));
    }

    /** ボス・ダンジョンのレアドロップ用：効果付き観測盤を生成する。 */
    public static Instance rollDiscFromDrop(Random rng) {
        List<Ability> abilities = new ArrayList<>();
        int sigilPct = 20 + rng.nextInt(7) * 10; // 20%..80%
        abilities.add(new Ability(AbilityType.DISC_SIGIL_DROP_ALL, sigilPct, sigilPct));
        if (rng.nextInt(100) < 60) {
            int extraDeaths = rng.nextInt(100) < 25 ? 2 : 1;
            abilities.add(new Ability(AbilityType.DISC_EXTRA_DEATHS, extraDeaths, extraDeaths * 15));
        }
        return new Instance(UUID.randomUUID(), Kind.OBSERVATION_DISC, 0, SourceType.DROP, abilities);
    }

    /** 種が最大成長度（10）に到達したときに変化する「結実の観測盤」を生成する。 */
    public static Instance createFruitedDisc(Random rng) {
        int sigilPct = 100 + rng.nextInt(6) * 20; // 100%..200%
        int extraDeaths = 1 + rng.nextInt(2); // 1..2
        List<Ability> abilities = List.of(
                new Ability(AbilityType.DISC_SIGIL_DROP_ALL, sigilPct, sigilPct),
                new Ability(AbilityType.DISC_EXTRA_DEATHS, extraDeaths, extraDeaths * 15));
        return new Instance(UUID.randomUUID(), Kind.FRUITED_DISC, 0, SourceType.FRUITED, abilities);
    }

    private static Ability rollSeedAbility(Random rng, int minPct, int maxPct) {
        AbilityType[] pool = {AbilityType.SEED_FUSION_RATE, AbilityType.SEED_REWARD_BONUS, AbilityType.SEED_BOSS_BOUNTY};
        AbilityType type = pool[rng.nextInt(pool.length)];
        int steps = Math.max(1, (maxPct - minPct) / 5 + 1);
        int value = minPct + rng.nextInt(steps) * 5;
        return new Ability(type, value, value);
    }

    // ==================== ティア算出・敵強化・融合判定 ====================

    /** セットした種の成長度平均から挑戦ティア（1..10）を算出する。種なしは Tier 1。 */
    public static int computeTier(List<Instance> seeds) {
        if (seeds == null || seeds.isEmpty()) return 1;
        int sum = 0;
        for (Instance s : seeds) sum += Math.max(1, s.growthLevel());
        return Math.clamp(Math.round((float) sum / seeds.size()), 1, MAX_GROWTH);
    }

    /** 種の個数（1=単体成長 / 2=2種融合 / 3=3種融合）に応じた基本成功率（%）を返す。 */
    public static int baseSuccessRatePct(int seedCount, int maxGrowth) {
        if (seedCount <= 0 || maxGrowth >= MAX_GROWTH) return 0;
        int idx = Math.clamp(maxGrowth - 1, 0, BASE_RATE_SOLO.length - 1);
        return switch (seedCount) {
            case 1 -> BASE_RATE_SOLO[idx];
            case 2 -> BASE_RATE_DUO[idx];
            default -> BASE_RATE_TRIO[idx];
        };
    }

    /** 種の融合成功率補正を加えた最終成功率（%）を返す。 */
    public static int finalSuccessRatePct(List<Instance> seeds) {
        if (seeds == null || seeds.isEmpty()) return 0;
        int maxGrowth = seeds.stream().mapToInt(Instance::growthLevel).max().orElse(1);
        if (maxGrowth >= MAX_GROWTH) return 0;
        int base = baseSuccessRatePct(seeds.size(), maxGrowth);
        int bonus = seeds.stream().mapToInt(Instance::fusionRateBonusPct).sum();
        return Math.clamp(base + bonus, 1, MAX_FINAL_SUCCESS_RATE);
    }

    /** 挑戦時に敵ステータスや許容死亡回数へ適用する合算ロードアウト。 */
    public record RunLoadout(
            Instance disc,
            List<Instance> seeds,
            int tier,
            int allowedDeaths,
            double allEnemyHpMultiplier,
            double allEnemyAtkMultiplier,
            double normalDefMultiplier,
            double eliteHpMultiplier,
            double bossAtkMultiplier,
            int sigilDropAllBonusPct,
            int rewardBonusPct,
            int bossBountyBonusPct) {
        public static RunLoadout of(Instance disc, List<Instance> seeds) {
            Objects.requireNonNull(disc);
            List<Instance> safeSeeds = seeds == null ? List.of() : List.copyOf(seeds);
            int tier = computeTier(safeSeeds);
            int allowedDeaths = disc.allowedDeaths();
            int allHpPct = 0;
            int allAtkPct = 0;
            int normalDefPct = 0;
            int eliteHpPct = 0;
            int bossAtkPct = 0;
            int sigilAllPct = 0;
            int rewardPct = 0;
            int bossBountyPct = 0;

            for (Ability a : disc.abilities()) {
                switch (a.type()) {
                    case DISC_SIGIL_DROP_ALL -> { sigilAllPct += a.value(); allHpPct += a.enemyValue(); }
                    case DISC_EXTRA_DEATHS -> allAtkPct += a.enemyValue();
                    default -> {}
                }
            }
            for (Instance seed : safeSeeds) {
                for (Ability a : seed.abilities()) {
                    switch (a.type()) {
                        case SEED_FUSION_RATE -> normalDefPct += a.enemyValue();
                        case SEED_REWARD_BONUS -> { rewardPct += a.value(); eliteHpPct += a.enemyValue(); }
                        case SEED_BOSS_BOUNTY -> { bossBountyPct += a.value(); bossAtkPct += a.enemyValue(); }
                        default -> {}
                    }
                }
            }
            return new RunLoadout(
                    disc, safeSeeds, tier, allowedDeaths,
                    1.0 + allHpPct / 100.0,
                    1.0 + allAtkPct / 100.0,
                    1.0 + normalDefPct / 100.0,
                    1.0 + eliteHpPct / 100.0,
                    1.0 + bossAtkPct / 100.0,
                    sigilAllPct, rewardPct, bossBountyPct);
        }
    }

    /** クリア時の融合・成長結果。失敗時は produced が null（種はすべて消滅）。 */
    public record FusionOutcome(boolean attempted, boolean succeeded, int ratePct, Instance produced) {}

    /**
     * クリア時にセットしていた種（1〜3 個）を融合・成長判定する。
     * 成功時は各種からランダムに 1 能力ずつ継承し、成長度 = max + 1（10 到達で結実の観測盤へ変化）。
     * 失敗時は種はすべて消滅する。
     */
    public static FusionOutcome resolveFusion(List<Instance> seeds, Random rng) {
        if (seeds == null || seeds.isEmpty()) {
            return new FusionOutcome(false, false, 0, null);
        }
        int maxGrowth = seeds.stream().mapToInt(Instance::growthLevel).max().orElse(1);
        int ratePct = finalSuccessRatePct(seeds);
        boolean success = maxGrowth < MAX_GROWTH && rng.nextInt(100) < ratePct;
        if (!success) {
            return new FusionOutcome(true, false, ratePct, null);
        }
        int nextGrowth = maxGrowth + 1;
        if (nextGrowth >= MAX_GROWTH) {
            return new FusionOutcome(true, true, ratePct, createFruitedDisc(rng));
        }
        Map<AbilityType, Ability> inherited = new LinkedHashMap<>();
        for (Instance seed : seeds) {
            if (seed.abilities().isEmpty()) continue;
            Ability picked = seed.abilities().get(rng.nextInt(seed.abilities().size()));
            inherited.merge(picked.type(), picked, (oldA, newA) -> newA.value() > oldA.value() ? newA : oldA);
        }
        Instance fused = new Instance(
                UUID.randomUUID(),
                Kind.STELLA_SEED,
                nextGrowth,
                SourceType.FUSION,
                List.copyOf(inherited.values()));
        return new FusionOutcome(true, true, ratePct, fused);
    }
}
