package io.github.maaasu.astralRecord.feature.account.model;

import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.List;

/** 職業とビルドに対応する戦闘検証用の進行プリセットです。 */
public record ProgressionPreset(String id, String name, String classId, String buildId, List<Checkpoint> levels) {
    public static final int MIN_LEVEL = 1;
    public static final int MAX_LEVEL = 50;

    /** レベル順のスナップショットを不変リストとして保持します。 */
    public ProgressionPreset {
        levels = List.copyOf(levels);
    }

    /**
     * 大文字と小文字を区別せず、ID が一致するプリセットを探します。
     * @param presets 読込済みのプリセット
     * @param id 入力されたプリセット ID
     * @return 一致するプリセット。見つからない場合は null
     */
    public static @Nullable ProgressionPreset findById(List<ProgressionPreset> presets, String id) {
        return presets.stream().filter(preset -> preset.id().equalsIgnoreCase(id)).findFirst().orElse(null);
    }

    /** @return レベル省略時に適用する最終チェックポイントのレベル */
    public int defaultLevel() {
        return levels.getLast().level();
    }

    /**
     * 指定レベル以下で最後に定義されたスナップショットを取得します。
     * @param level 適用するプレイヤーレベル（1〜50）
     * @return 適用する戦闘構成
     */
    public Checkpoint atLevel(int level) {
        if (level < MIN_LEVEL || level > MAX_LEVEL) throw new IllegalArgumentException("level: " + level);
        for (int index = levels.size() - 1; index >= 0; index--) {
            if (levels.get(index).level() <= level) return levels.get(index);
        }
        throw new IllegalStateException("Missing level 1: " + id);
    }

    /** 指定レベル以降の進行構成です。習得スキルが null の場合は旧形式のスキル枠から習得情報を決定します。 */
    public record Checkpoint(int level, int classLevel, List<Integer> nodes, List<Equipment> equipment,
                             @Nullable List<LearnedSkill> learnedSkills,
                             List<SkillBinding> skills, List<SkillBinding> passives,
                             List<Holding> hotbar, List<Holding> inventory, List<String> completedGuideIds) {
        /** リストを不変のスナップショットとして保持します。 */
        public Checkpoint {
            nodes = List.copyOf(nodes);
            equipment = List.copyOf(equipment);
            learnedSkills = learnedSkills == null ? null : List.copyOf(learnedSkills);
            skills = List.copyOf(skills);
            passives = List.copyOf(passives);
            hotbar = List.copyOf(hotbar);
            inventory = List.copyOf(inventory);
            completedGuideIds = List.copyOf(completedGuideIds);
        }
    }

    /** 1 始まりの配置枠、item: 参照、数量です。バッグの枠は省略できます。 */
    public record Holding(@Nullable Integer slot, String item, int amount) { }

    /** 装備先の枠、item: 参照、初期強化値、枠順の付与効果です。 */
    public record Equipment(String slot, String item, int enhanceLevel, List<Enchant> enchants) {
        /** 付与効果の一覧を不変のスナップショットとして保持します。 */
        public Equipment {
            enchants = List.copyOf(enchants);
        }
    }

    /** ランク0の装備へ付与する共通エンチャント効果と確定値です。 */
    public record Enchant(String enchantMasterId, String effectId, BigDecimal value) { }

    /** 習得する skill: 参照と任意の個体設定です。 */
    public record LearnedSkill(String skill, @Nullable SkillConfiguration configuration) { }

    /** 1始まりの設定枠、skill: 参照、旧形式でのみ指定できる個体設定です。 */
    public record SkillBinding(int slot, String skill, @Nullable SkillConfiguration configuration) { }

    /** 明示された個体レベルとシジルです。 */
    public record SkillConfiguration(int level, List<Sigil> sigils) {
        /** シジルを不変リストとして保持します。 */
        public SkillConfiguration {
            sigils = List.copyOf(sigils);
        }
    }

    /** スキル個体内の1始まりのシジル枠と item: 参照です。 */
    public record Sigil(int slot, String item) { }
}
