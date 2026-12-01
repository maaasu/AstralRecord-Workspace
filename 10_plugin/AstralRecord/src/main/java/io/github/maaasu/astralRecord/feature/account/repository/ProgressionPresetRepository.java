package io.github.maaasu.astralRecord.feature.account.repository;

import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset;
import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset.Checkpoint;
import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset.Enchant;
import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset.Equipment;
import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset.Holding;
import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset.LearnedSkill;
import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset.Sigil;
import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset.SkillBinding;
import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset.SkillConfiguration;
import io.github.maaasu.astralRecord.feature.skill.model.SkillBindPreset;
import io.github.maaasu.astralRecord.infrastructure.api.RuntimeFilebaseSnapshot;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 戦闘検証用プリセットを実行用 Filebase から読み込みます。 */
public final class ProgressionPresetRepository {
    private static final String DIRECTORY = "90.shared.progression_preset";
    private static final String LEGACY_DIRECTORY = "36.features.progression_preset";
    private static final Pattern ID = Pattern.compile("[a-z0-9]+(?:_[a-z0-9]+)*");
    private static final Pattern ENCHANT_VALUE = Pattern.compile("-?(0|[1-9][0-9]{0,11})([.][0-9]{1,4})?");
    private static final BigDecimal MAX_ENCHANT_VALUE = new BigDecimal("100000000000");
    private static final Set<String> SKILL_CONFIGURATION_FIELDS = Set.of("skillLevel", "sigils");
    private static final Set<String> EQUIPMENT_SLOTS = Set.of(
        "MAIN_HAND", "OFF_HAND", "HEAD", "CHEST", "LEGS", "FEET", "SKILLBOOK",
        "AMULET", "TALISMAN_1", "TALISMAN_2", "CHARM_1", "CHARM_2", "CHARM_3",
        "CORE", "RELIC_1", "RELIC_2");

    private ProgressionPresetRepository() { }

    /**
     * 原稿の構造と一意性を検証し、公開可能な不変リストを返します。
     * @param snapshot APIから取得した実行用マスタ
     * @return ファイル順のプリセット一覧
     * @throws IllegalArgumentException 原稿の構造やIDが不正な場合
     */
    public static List<ProgressionPreset> load(RuntimeFilebaseSnapshot snapshot) {
        List<ProgressionPreset> presets = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        Set<String> builds = new HashSet<>();
        // 新旧APIが並行して返す場合も新カテゴリだけを採用し、重複適用しない。
        var entries = snapshot.files(DIRECTORY);
        if (entries.isEmpty()) entries = snapshot.files(LEGACY_DIRECTORY);
        for (var entry : entries) {
            try {
                ProgressionPreset preset = parse(entry.yaml().getValues(false));
                require(entry.name().equals("v1." + preset.id() + ".yml"), "file name does not match id");
                require(ids.add(preset.id()), "duplicate id: " + preset.id());
                require(builds.add(preset.classId() + ":" + preset.buildId()), "duplicate classId and buildId");
                presets.add(preset);
            } catch (RuntimeException failure) {
                throw new IllegalArgumentException("Invalid progression preset: " + entry.path() + ": " + failure.getMessage(), failure);
            }
        }
        return List.copyOf(presets);
    }

    private static ProgressionPreset parse(Map<String, Object> yaml) {
        fields(yaml, Set.of("schemaVersion", "type", "id", "name", "classId", "buildId", "levels"), Set.of());
        require(number(yaml.get("schemaVersion"), "schemaVersion") == 1, "schemaVersion must be 1");
        require("PROGRESSION_PRESET".equals(yaml.get("type")), "invalid type");
        String id = id(yaml, "id");
        String name = string(yaml.get("name"), "name");
        String classId = id(yaml, "classId");
        String buildId = id(yaml, "buildId");
        require(!"administrator".equals(classId), "administrator class is unavailable");

        List<Checkpoint> checkpoints = new ArrayList<>();
        int previous = 0;
        for (Object value : list(yaml.get("levels"), "levels")) {
            Checkpoint checkpoint = parseCheckpoint(map(value, "levels"));
            require(checkpoint.level() > previous && checkpoint.level() <= ProgressionPreset.MAX_LEVEL,
                "levels must be unique and ascending from 1 to 50");
            checkpoints.add(checkpoint);
            previous = checkpoint.level();
        }
        require(!checkpoints.isEmpty() && checkpoints.getFirst().level() == ProgressionPreset.MIN_LEVEL,
            "levels must start at 1");
        return new ProgressionPreset(id, name, classId, buildId, checkpoints);
    }

    private static Checkpoint parseCheckpoint(Map<?, ?> row) {
        fields(row, Set.of("level", "classLevel", "nodes", "equipment", "skills"),
            Set.of("learnedSkills", "passives", "hotbar", "inventory", "completedGuideIds"));
        int level = number(row.get("level"), "level");
        int classLevel = number(row.get("classLevel"), "classLevel");
        List<Integer> nodes = list(row.get("nodes"), "nodes").stream().map(value -> number(value, "nodes")).toList();
        require(new HashSet<>(nodes).size() == nodes.size(), "duplicate node");

        Set<String> equipmentSlots = new HashSet<>();
        List<Equipment> equipment = new ArrayList<>();
        for (Object value : list(row.get("equipment"), "equipment")) {
            Map<?, ?> entry = map(value, "equipment");
            fields(entry, Set.of("slot", "item"), Set.of("enhanceLevel", "enchants"));
            String slot = string(entry.get("slot"), "equipment.slot");
            require(EQUIPMENT_SLOTS.contains(slot) && equipmentSlots.add(slot), "invalid or duplicate equipment slot: " + slot);
            int enhanceLevel = entry.containsKey("enhanceLevel")
                ? integer(entry.get("enhanceLevel"), "equipment.enhanceLevel", 0) : 0;
            List<Enchant> enchants = entry.containsKey("enchants") ? enchants(entry.get("enchants")) : List.of();
            equipment.add(new Equipment(slot, reference(entry, "item"), enhanceLevel, enchants));
        }
        require(equipmentSlots.contains("MAIN_HAND"), "MAIN_HAND equipment is required");
        Set<String> learnedReferences = row.containsKey("learnedSkills") ? new HashSet<>() : null;
        List<LearnedSkill> learnedSkills = learnedReferences == null
            ? null : learnedSkills(row.get("learnedSkills"), learnedReferences);
        List<SkillBinding> skills = bindings(row.get("skills"), "skills", SkillBindPreset.ACTION_RING_SLOT_COUNT,
            learnedReferences);
        List<SkillBinding> passives = row.containsKey("passives")
            ? bindings(row.get("passives"), "passives", SkillBindPreset.PASSIVE_SLOT_COUNT, learnedReferences)
            : List.of();
        List<Holding> hotbar = row.containsKey("hotbar") ? holdings(row.get("hotbar"), "hotbar", true) : List.of();
        List<Holding> inventory = row.containsKey("inventory")
            ? holdings(row.get("inventory"), "inventory", false) : List.of();
        List<String> completedGuideIds = row.containsKey("completedGuideIds")
            ? completedGuideIds(row.get("completedGuideIds")) : List.of();
        return new Checkpoint(level, classLevel, nodes, equipment, learnedSkills, skills, passives, hotbar, inventory,
            completedGuideIds);
    }

    private static List<String> completedGuideIds(Object value) {
        Set<String> seen = new HashSet<>();
        List<String> ids = new ArrayList<>();
        for (Object element : list(value, "completedGuideIds")) {
            String id = string(element, "completedGuideIds");
            require(ID.matcher(id).matches() && seen.add(id), "invalid or duplicate completed guide id: " + id);
            ids.add(id);
        }
        return ids;
    }

    private static List<Holding> holdings(Object value, String key, boolean hotbar) {
        Set<Integer> slots = new HashSet<>();
        List<Holding> result = new ArrayList<>();
        for (Object element : list(value, key)) {
            Map<?, ?> row = map(element, key);
            fields(row, hotbar ? Set.of("slot", "item") : Set.of("item"),
                hotbar ? Set.of("amount") : Set.of("slot", "amount"));
            Integer slot = row.containsKey("slot") ? holdingInteger(row.get("slot"), key + ".slot") : null;
            require(slot == null || ((!hotbar || slot >= 2 && slot <= 9) && slots.add(slot)),
                "invalid or duplicate " + key + " slot: " + slot);
            int amount = row.containsKey("amount") ? holdingInteger(row.get("amount"), key + ".amount") : 1;
            result.add(new Holding(slot, reference(row, "item"), amount));
        }
        return result;
    }

    private static int holdingInteger(Object value, String field) {
        require(value instanceof Integer || value instanceof Long, field + " must be an integer");
        return number(value, field);
    }

    /** 付与効果の参照と、個体の永続化で丸めずに保存できる確定値を読み込みます。 */
    private static List<Enchant> enchants(Object value) {
        Set<String> effects = new HashSet<>();
        List<Enchant> result = new ArrayList<>();
        for (Object element : list(value, "equipment.enchants")) {
            Map<?, ?> row = map(element, "equipment.enchants");
            fields(row, Set.of("enchantMasterId", "effectId", "value"), Set.of());
            String master = string(row.get("enchantMasterId"), "equipment.enchants.enchantMasterId");
            require(master.matches("enchant:[A-Za-z0-9_-]+"), "invalid enchant master reference");
            String effect = string(row.get("effectId"), "equipment.enchants.effectId");
            require(effect.length() <= 100 && effects.add(effect.trim().toLowerCase(Locale.ROOT)),
                "invalid or duplicate enchant effect");
            String text = string(row.get("value"), "equipment.enchants.value");
            require(ENCHANT_VALUE.matcher(text).matches(), "equipment.enchants.value must be a decimal string with up to 4 fractional digits");
            BigDecimal amount = new BigDecimal(text);
            require(amount.abs().compareTo(MAX_ENCHANT_VALUE) <= 0, "equipment.enchants.value exceeds the supported range");
            result.add(new Enchant(master, effect, amount));
        }
        return result;
    }

    /** 習得する個体を読み込み、スキル参照の重複を拒否します。 */
    private static List<LearnedSkill> learnedSkills(Object value, Set<String> references) {
        List<LearnedSkill> result = new ArrayList<>();
        for (Object entry : list(value, "learnedSkills")) {
            Map<?, ?> skillRow = map(entry, "learnedSkills");
            fields(skillRow, Set.of("skill"), SKILL_CONFIGURATION_FIELDS);
            String skill = reference(skillRow, "skill");
            require(references.add(skill), "duplicate learned skill: " + skill);
            result.add(new LearnedSkill(skill, skillConfiguration(skillRow, "learnedSkills")));
        }
        return result;
    }

    /** スキル枠の範囲・重複・明示された習得一覧への参照を検証します。 */
    private static List<SkillBinding> bindings(Object value, String key, int max,
                                               @Nullable Set<String> learnedReferences) {
        Set<Integer> slots = new HashSet<>();
        Set<String> skills = new HashSet<>();
        List<SkillBinding> result = new ArrayList<>();
        for (Object entry : list(value, key)) {
            Map<?, ?> binding = map(entry, key);
            fields(binding, Set.of("slot", "skill"), learnedReferences == null ? SKILL_CONFIGURATION_FIELDS : Set.of());
            int slot = number(binding.get("slot"), key + ".slot");
            String skill = reference(binding, "skill");
            require(slot <= max && slots.add(slot), "invalid or duplicate " + key + " slot: " + slot);
            require(skills.add(skill), "duplicate " + key + " skill: " + skill);
            require(learnedReferences == null || learnedReferences.contains(skill),
                key + " references a skill missing from learnedSkills: " + skill);
            result.add(new SkillBinding(slot, skill, skillConfiguration(binding, key)));
        }
        return result;
    }

    /** 個体設定の省略と、既定値を含む明示設定を区別して読み込みます。 */
    private static @Nullable SkillConfiguration skillConfiguration(Map<?, ?> entry, String key) {
        if (!entry.containsKey("skillLevel") && !entry.containsKey("sigils")) return null;
        int level = entry.containsKey("skillLevel") ? number(entry.get("skillLevel"), key + ".skillLevel") : 1;
        List<Sigil> sigils = entry.containsKey("sigils") ? sigils(entry.get("sigils"), key) : List.of();
        return new SkillConfiguration(level, sigils);
    }

    private static List<Sigil> sigils(Object value, String key) {
        String field = key + ".sigils";
        Set<Integer> slots = new HashSet<>();
        List<Sigil> result = new ArrayList<>();
        for (Object element : list(value, field)) {
            Map<?, ?> sigil = map(element, field);
            fields(sigil, Set.of("slot", "item"), Set.of());
            int slot = number(sigil.get("slot"), field + ".slot");
            require(slots.add(slot), "duplicate " + field + " slot: " + slot);
            result.add(new Sigil(slot, reference(sigil, "item")));
        }
        return result;
    }

    private static void fields(Map<?, ?> value, Set<String> required, Set<String> optional) {
        require(value.keySet().containsAll(required), "required fields: " + required);
        for (Object key : value.keySet()) require(required.contains(key) || optional.contains(key), "unknown field: " + key);
    }

    private static String id(Map<?, ?> value, String key) {
        String result = string(value.get(key), key);
        require(ID.matcher(result).matches(), "invalid " + key + ": " + result);
        return result;
    }

    private static String reference(Map<?, ?> value, String key) {
        String result = string(value.get(key), key);
        String prefix = key + ":";
        require(result.startsWith(prefix) && ID.matcher(result.substring(prefix.length())).matches(),
            "invalid " + key + " reference: " + result);
        return result;
    }

    private static int number(Object value, String field) {
        return integer(value, field, 1);
    }

    private static int integer(Object value, String field, int minimum) {
        if (value instanceof Number number) {
            int integer = number.intValue();
            if (integer >= minimum && number.doubleValue() == integer) return integer;
        }
        throw new IllegalArgumentException(field + " must be an integer >= " + minimum);
    }

    private static String string(Object value, String field) {
        if (value instanceof String text && !text.isBlank()) return text;
        throw new IllegalArgumentException(field + " must be a non-blank string");
    }

    private static List<?> list(Object value, String field) {
        if (value instanceof List<?> list) return list;
        throw new IllegalArgumentException(field + " must be a list");
    }

    private static Map<?, ?> map(Object value, String field) {
        if (value instanceof Map<?, ?> map) return map;
        throw new IllegalArgumentException(field + " must be a mapping");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }
}
