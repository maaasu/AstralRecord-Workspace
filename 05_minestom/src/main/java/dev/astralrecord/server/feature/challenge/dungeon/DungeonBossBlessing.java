package dev.astralrecord.server.feature.challenge.dungeon;

import net.minestom.server.item.Material;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.random.RandomGenerator;

/**
 * エリート部屋討伐時に選択する、ダンジョン共通のボス強化祝福（逆選択バフ）定義です。
 */
public record DungeonBossBlessing(
        String id,
        String name,
        String description,
        Material icon,
        double hpScale,
        double attackScale,
        double defenseScale,
        double speedScale,
        double attackIntervalScale
) {
    /** ボスに適用する合算倍率。 */
    public record Modifiers(
            double hpScale,
            double attackScale,
            double defenseScale,
            double speedScale,
            double attackIntervalScale
    ) {
        public static final Modifiers IDENTITY = new Modifiers(1.0, 1.0, 1.0, 1.0, 1.0);

        public static Modifiers combine(List<DungeonBossBlessing> blessings) {
            double hp = 1.0, atk = 1.0, def = 1.0, spd = 1.0, interval = 1.0;
            for (var b : blessings) {
                hp *= b.hpScale();
                atk *= b.attackScale();
                def *= b.defenseScale();
                spd *= b.speedScale();
                interval *= b.attackIntervalScale();
            }
            return new Modifiers(hp, atk, def, spd, Math.max(0.4, interval));
        }
    }

    public static final List<DungeonBossBlessing> CATALOG = List.of(
            new DungeonBossBlessing("vital_pulse", "生命の脈動", "ボスの最大HP +25%", Material.GOLDEN_APPLE, 1.25, 1.0, 1.0, 1.0, 1.0),
            new DungeonBossBlessing("colossus_pact", "巨躯の契約", "ボスの最大HP +40% / 移動速度 -10%", Material.ANVIL, 1.40, 1.0, 1.0, 0.90, 1.0),
            new DungeonBossBlessing("fierce_crest", "猛攻の刻印", "ボスの攻撃力 +20%", Material.IRON_SWORD, 1.0, 1.20, 1.0, 1.0, 1.0),
            new DungeonBossBlessing("glass_executioner", "破滅の刃", "ボスの攻撃力 +35% / 最大HP -10%", Material.DIAMOND_AXE, 0.90, 1.35, 1.0, 1.0, 1.0),
            new DungeonBossBlessing("iron_bastion", "鉄壁の甲冑", "ボスの防御力 +30%", Material.IRON_CHESTPLATE, 1.0, 1.0, 1.30, 1.0, 1.0),
            new DungeonBossBlessing("immovable_wall", "不動の障壁", "ボスの防御力 +50% / 攻撃力 -10%", Material.SHIELD, 1.0, 0.90, 1.50, 1.0, 1.0),
            new DungeonBossBlessing("gale_stride", "疾風の足取り", "ボスの移動速度 +20%", Material.FEATHER, 1.0, 1.0, 1.0, 1.20, 1.0),
            new DungeonBossBlessing("frenzy_strikes", "狂乱の連撃", "ボスの攻撃頻度 +25%（攻撃間隔短縮）", Material.BLAZE_POWDER, 1.0, 1.0, 1.0, 1.0, 0.80),
            new DungeonBossBlessing("arcane_haste", "秘術の加速", "ボスの攻撃頻度 +18% / 移動速度 +10%", Material.AMETHYST_SHARD, 1.0, 1.0, 1.0, 1.10, 0.85),
            new DungeonBossBlessing("rampage_beat", "暴走の鼓動", "ボスの攻撃力 +15% / 攻撃頻度 +15%", Material.REDSTONE, 1.0, 1.15, 1.0, 1.0, 0.87),
            new DungeonBossBlessing("crushing_aura", "重圧のオーラ", "ボスの最大HP +15% / 攻撃力 +15%", Material.OBSIDIAN, 1.15, 1.15, 1.0, 1.0, 1.0),
            new DungeonBossBlessing("moss_regeneration", "深苔の護り", "ボスの最大HP +20% / 防御力 +15%", Material.MOSS_BLOCK, 1.20, 1.0, 1.15, 1.0, 1.0),
            new DungeonBossBlessing("swift_predator", "俊敏なる狩人", "ボスの移動速度 +15% / 攻撃力 +15%", Material.RABBIT_FOOT, 1.0, 1.15, 1.0, 1.15, 1.0),
            new DungeonBossBlessing("heavy_armor", "重装の誓い", "ボスの防御力 +25% / 移動速度 -10%", Material.NETHERITE_SCRAP, 1.0, 1.0, 1.25, 0.90, 1.0),
            new DungeonBossBlessing("relentless_tempo", "絶え間なき拍動", "ボスの攻撃頻度 +30% / 攻撃力 -10%", Material.CLOCK, 1.0, 0.90, 1.0, 1.0, 0.77),
            new DungeonBossBlessing("ancient_awakening", "古の覚醒", "ボスの全基本能力 +10%", Material.NETHER_STAR, 1.10, 1.10, 1.10, 1.10, 0.92)
    );

    public static DungeonBossBlessing byId(String id) {
        if (id == null) return null;
        for (var b : CATALOG) {
            if (b.id().equals(id)) return b;
        }
        return null;
    }

    /** 既選択を除外してランダムに最大 {@code count} 件の選択肢を返す。 */
    public static List<DungeonBossBlessing> pickChoices(RandomGenerator random, int count, Set<String> excludeIds) {
        List<DungeonBossBlessing> pool = new ArrayList<>();
        for (var b : CATALOG) {
            if (excludeIds == null || !excludeIds.contains(b.id())) pool.add(b);
        }
        if (pool.size() < count) pool = new ArrayList<>(CATALOG);
        Collections.shuffle(pool, new java.util.Random(random.nextLong()));
        return List.copyOf(pool.subList(0, Math.min(count, pool.size())));
    }
}
