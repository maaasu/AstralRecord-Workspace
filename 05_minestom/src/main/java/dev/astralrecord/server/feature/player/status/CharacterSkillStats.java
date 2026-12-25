package dev.astralrecord.server.feature.player.status;

import static dev.astralrecord.server.feature.player.status.EquipmentHealth.text;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.skill.tree.view.SkillTreeViewEvaluation.Modifier;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** スキルの使用許可、装備条件と、現在の武器を含む戦闘値を同じ選択キャラで解決する。 */
public record CharacterSkillStats(String weaponTag, Map<String, Double> values, Set<String> permissions) {
    private static final Map<String, Double> BASE = Map.ofEntries(
            Map.entry("STRENGTH", 5d), Map.entry("DEXTERITY", 5d), Map.entry("INTELLIGENCE", 5d),
            Map.entry("VITALITY", 5d), Map.entry("AGILITY", 5d), Map.entry("LUCK", 5d),
            Map.entry("ATTACK", 8d), Map.entry("ATTACK_SPEED", 100d), Map.entry("HP_REGEN", 1d), Map.entry("MP_REGEN", 0.5d),
            Map.entry("ENERGY_REGEN", 5d), Map.entry("MAX_MANA", 10d), Map.entry("MAX_ENERGY", 100d), Map.entry("MOVEMENT_SPEED", 100d),
            Map.entry("CRITICAL_RATE", 5d), Map.entry("CRITICAL_DAMAGE", 150d),
            Map.entry("SUPER_CRITICAL_DAMAGE", 30d), Map.entry("ACCURACY", 95d),
            Map.entry("FINAL_DAMAGE_MULTIPLIER", 100d));
    private static final Set<String> PRIMARY_STATS = Set.of(
            "STRENGTH", "DEXTERITY", "INTELLIGENCE", "VITALITY", "AGILITY", "LUCK");
    private static final Set<String> SKILL_STATS = Set.of(
            "STRENGTH", "DEXTERITY", "INTELLIGENCE", "VITALITY", "AGILITY", "LUCK",
            "ATTACK", "MELEE_ATTACK", "RANGED_ATTACK", "MAGIC_ATTACK", "ATTACK_SPEED", "ACCURACY",
            "CRITICAL_RATE", "CRITICAL_DAMAGE", "SUPER_CRITICAL_RATE", "SUPER_CRITICAL_DAMAGE",
            "SKILL_CRITICAL_RATE_RELATIVE_INCREASE", "SKILL_DAMAGE_INCREASE", "NONE_DAMAGE_INCREASE",
            "FIRE_DAMAGE_INCREASE", "ICE_DAMAGE_INCREASE",
            "LIGHTNING_DAMAGE_INCREASE", "FIRE_PENETRATION", "ICE_PENETRATION", "LIGHTNING_PENETRATION",
            "DEFENSE_PENETRATION_RATE", "MELEE_DEFENSE_PENETRATION_RATE", "RANGED_DEFENSE_PENETRATION_RATE",
            "MAGIC_DEFENSE_PENETRATION_RATE", "FINAL_DAMAGE_MULTIPLIER", "FIXED_HEALTH_DAMAGE",
            "MOVEMENT_SPEED", "MOVEMENT_SPEED_CAP",
            "MAX_MANA", "MAX_ENERGY", "HP_REGEN", "MP_REGEN", "ENERGY_REGEN", "MANA_COST_REDUCTION", "ENERGY_COST_REDUCTION",
            "CAST_TIME_REDUCTION", "COOLDOWN_REDUCTION", "SUPPORT_POWER", "HEALING_INCREASE");
    private static final String[] EMPTY_STRINGS = new String[0];
    private static final ClassRequirement[] EMPTY_CLASS_REQS = new ClassRequirement[0];
    private static final StatusRequirement[] EMPTY_STATUS_REQS = new StatusRequirement[0];
    private static final StatDef[] EMPTY_STAT_DEFS = new StatDef[0];
    private static final EnhanceLevel[] EMPTY_ENHANCE_LEVELS = new EnhanceLevel[0];
    private static final RuneStat[] EMPTY_RUNE_STATS = new RuneStat[0];
    private static final JsonArray EMPTY_JSON_ARRAY = new JsonArray();
    private static final double PRIMARY_BASE = 5d;
    @SuppressWarnings("unchecked")
    private static final MasterData.CacheKey<Set<String>> CLASS_PERMISSIONS_CACHE =
            new MasterData.CacheKey<>((Class<Set<String>>) (Class<?>) Set.class);
    private static final MasterData.CacheKey<ItemSpec> ITEM_SPEC_CACHE =
            new MasterData.CacheKey<>(ItemSpec.class);

    public static CharacterSkillStats from(CharacterState state, int heldSlot, MasterData.Snapshot masters) {
        return from(state, heldSlot, masters, state.treeBonuses());
    }

    public static CharacterSkillStats from(CharacterState state, int heldSlot, MasterData.Snapshot masters,
                                           Map<String, Modifier> tree) {
        var values = new HashMap<>(BASE);
        state.classBonuses().forEach((key, value) -> values.merge(key, value, Double::sum));
        var requirementBonuses = SkillTreeStatOverlay.requirementBonuses(state.classBonuses(), PRIMARY_BASE, tree);
        var permissions = new HashSet<String>();
        permissions.addAll(classPermissions(masters, state.classId()));
        var seen = new HashSet<UUID>();
        var main = state.hotbar().get(heldSlot + 1);
        var weapon = main == null ? null : itemSpec(masters, main.id()).equipment();
        var mainInstance = main == null ? null : main.instance();
        boolean mainAllowed = main != null && main.quantity() == 1 && weapon != null && weapon.mainHandSlot()
                && eligible(weapon, mainInstance, state, requirementBonuses);
        boolean weaponAllowed = mainAllowed && weapon.isWeapon();
        boolean twoHanded = weaponAllowed && weapon.isTwoHanded();
        if (mainAllowed) {
            addStats(values, mainInstance, weapon, masters);
            seen.add(main.instanceId());
        }
        for (var worn : state.equipment()) {
            var item = itemSpec(masters, worn.item().id()).equipment();
            var instance = worn.instance();
            if (!eligible(item, instance, state, requirementBonuses)
                    || (twoHanded && item.isSubOrOffHand())
                    || !seen.add(worn.item().instanceId())) continue;
            addStats(values, instance, item, masters);
            if (!item.isSkillbook()) continue;
            permissions.addAll(item.usableSkills());
            var books = array(instance, "nexusRegisteredBooks");
            for (int i = 0, n = books.size(); i < n; i++) {
                var registered = itemSpec(masters, text(books.get(i).getAsJsonObject(), "itemId")).equipment();
                if (registered != null && registered.isSkillbook()
                        && registered.allows(state.level(), state.classId(), state.classLevel(),
                                PRIMARY_BASE, requirementBonuses)) {
                    permissions.addAll(registered.usableSkills());
                }
            }
        }
        if (!tree.isEmpty()) {
            for (var stat : SKILL_STATS) {
                if ("MAX_HEALTH".equals(stat) || !tree.containsKey(stat)) continue;
                // Derived bonuses below can depend on the primary stats with a node's effect.
                values.put(stat, SkillTreeStatOverlay.apply(tree, stat, values.getOrDefault(stat, 0d)));
            }
        }
        double intelligence = values.get("INTELLIGENCE");
        values.merge("MAX_MANA", intelligence, Double::sum);
        values.merge("MP_REGEN", intelligence * 0.1d, Double::sum);
        values.merge("HP_REGEN", values.get("VITALITY") * 0.1d, Double::sum);
        values.merge("MOVEMENT_SPEED", values.get("AGILITY") * 0.1d, Double::sum);
        values.merge("CRITICAL_RATE", values.get("LUCK") * 0.1d, Double::sum);
        values.put("MAX_HEALTH", state.health().maximumHealth(heldSlot));
        return new CharacterSkillStats(weaponAllowed ? weapon.tag() : "", Map.copyOf(values), Set.copyOf(permissions));
    }

    private static Set<String> classPermissions(MasterData.Snapshot masters, String classId) {
        if (classId == null || masters.characterClassReadOnly(classId) == null) return Set.of();
        return masters.computeCached(CLASS_PERMISSIONS_CACHE, classId, (snapshot, id) ->
                parseUsableSkills(snapshot.characterClassReadOnly(id)));
    }

    private static ItemSpec itemSpec(MasterData.Snapshot masters, String itemId) {
        if (itemId == null || itemId.isEmpty() || masters.itemReadOnly(itemId) == null) return ItemSpec.EMPTY;
        return masters.computeCached(ITEM_SPEC_CACHE, itemId, (snapshot, id) ->
                parseItemSpec(snapshot.itemReadOnly(id)));
    }

    private static boolean eligible(EquipmentSpec item, JsonObject instance, CharacterState state,
                                    Map<String, Double> requirementBonuses) {
        return item != null && EquipmentHealth.instanceId(instance) != null
                && !"true".equalsIgnoreCase(text(instance, "isDeleted"))
                && EquipmentHealth.durable(instance)
                && item.allows(state.level(), state.classId(), state.classLevel(), PRIMARY_BASE, requirementBonuses);
    }

    private static void addStats(Map<String, Double> total, JsonObject instance, EquipmentSpec equipment,
                                 MasterData.Snapshot masters) {
        int enhanceLevel = integer(instance, "enhanceLevel", 0);
        JsonArray statRolls = array(instance, "statRolls");
        JsonArray enchants = array(instance, "enchants");
        JsonArray runes = array(instance, "runes");
        boolean hasEnhancements = enhanceLevel > 0 && equipment.enhanceLevels().length > 0;
        if (!hasEnhancements && statRolls.isEmpty() && enchants.isEmpty() && runes.isEmpty()) return;

        Map<String, Amounts> enhancements = hasEnhancements ? collectEnhancements(equipment, enhanceLevel) : null;
        Map<String, EquipmentHealth.Range> optionalMultipliers =
                enhancements != null && !enhancements.isEmpty() && equipment.optionalFlatSkillStats().length > 0
                        ? takeOptionalMultipliers(equipment.optionalFlatSkillStats(), enhancements) : null;
        var totals = new HashMap<String, Amounts>();
        for (int i = 0, n = statRolls.size(); i < n; i++) {
            JsonElement element = statRolls.get(i);
            if (!(element instanceof JsonObject roll)) continue;
            String status = text(roll, "status");
            String stat = statusName(status);
            if (!SKILL_STATS.contains(stat)) continue;

            StatDef definition = equipment.findDefinition(status, integer(roll, "sortOrder", 0));
            EquipmentHealth.Range range = new EquipmentHealth.Range(rollBound(roll, "min"), rollBound(roll, "max"));
            EquipmentHealth.Range multiplier = optionalMultipliers == null ? null : optionalMultipliers.get(stat);
            if (multiplier != null && definition != null && definition.optionalFlat()) {
                range = range.multiply(multiplier);
            }
            totals.computeIfAbsent(stat, ignored -> new Amounts())
                    .add(definition != null && definition.scalar(), range);
        }
        if (enhancements != null && !enhancements.isEmpty()) {
            enhancements.forEach((stat, amount) -> {
                Amounts bucket = totals.computeIfAbsent(stat, ignored -> new Amounts());
                if (amount.flat != null) bucket.add(false, amount.flat);
                if (amount.scalar != null) bucket.add(true, amount.scalar);
            });
        }
        for (int i = 0, n = enchants.size(); i < n; i++) {
            JsonElement element = enchants.get(i);
            if (!(element instanceof JsonObject enchant)) continue;
            String stat = statusName(text(enchant, "status"));
            if (!SKILL_STATS.contains(stat)) continue;
            Double value = number(text(enchant, "value"));
            double amount = value == null ? 0d : value;
            totals.computeIfAbsent(stat, ignored -> new Amounts())
                    .add(isScalar(text(enchant, "type")), new EquipmentHealth.Range(amount, amount));
        }
        for (int i = 0, n = runes.size(); i < n; i++) {
            JsonElement element = runes.get(i);
            if (!(element instanceof JsonObject attached)) continue;
            String runeId = text(attached, "itemId");
            if (runeId.isBlank()) continue;
            RuneStat[] runeStats = itemSpec(masters, runeId).runeStats();
            for (RuneStat runeStat : runeStats) {
                totals.computeIfAbsent(runeStat.stat(), ignored -> new Amounts())
                        .add(runeStat.scalar(), runeStat.range());
            }
        }
        totals.forEach((stat, amount) -> {
            EquipmentHealth.Range resolved = resolve(amount);
            total.merge(stat, resolved.average(), Double::sum);
        });
    }

    private static Map<String, Amounts> collectEnhancements(EquipmentSpec equipment, int enhanceLevel) {
        Map<String, Amounts> result = null;
        for (EnhanceLevel entry : equipment.enhanceLevels()) {
            if (entry.level() > enhanceLevel) continue;
            for (StatIncrease increase : entry.increases()) {
                if (result == null) result = new HashMap<>();
                result.computeIfAbsent(increase.stat(), ignored -> new Amounts())
                        .addEnhancement(increase.scalar(), increase.range());
            }
        }
        return result;
    }

    private static Map<String, EquipmentHealth.Range> takeOptionalMultipliers(
            String[] optionalFlatStats, Map<String, Amounts> enhancements) {
        Map<String, EquipmentHealth.Range> multipliers = null;
        for (String stat : optionalFlatStats) {
            Amounts amount = enhancements.get(stat);
            if (amount == null || amount.scalar == null) continue;
            if (multipliers == null) multipliers = new HashMap<>();
            multipliers.put(stat, amount.scalar);
            amount.scalar = null;
        }
        return multipliers;
    }

    private static ItemSpec parseItemSpec(MasterData.ReadOnlyJsonObject item) {
        if (item == null) return ItemSpec.EMPTY;
        var equipment = parseEquipmentSpec(item.object("equipment"));
        var runeStats = parseRuneStats(item.object("rune"));
        if (equipment == null && runeStats == EMPTY_RUNE_STATS) return ItemSpec.EMPTY;
        return new ItemSpec(equipment, runeStats);
    }

    private static EquipmentSpec parseEquipmentSpec(MasterData.ReadOnlyJsonObject equipment) {
        if (equipment == null) return null;
        String slot = equipment.string("slot", "");
        String strippedSlot = slot.strip();
        String handType = equipment.string("handType", "");
        String tag = equipment.string("tag", "");
        boolean isWeapon = "WEAPON".equalsIgnoreCase(slot);
        boolean mainHandSlot = "WEAPON".equalsIgnoreCase(strippedSlot) || "TOOL".equalsIgnoreCase(strippedSlot);
        boolean twoHanded = isWeapon && "TWO".equalsIgnoreCase(handType);
        boolean subOrOffHand = "SUBWEAPON".equalsIgnoreCase(strippedSlot) || "OFF_HAND".equalsIgnoreCase(strippedSlot);
        boolean skillbook = "SKILLBOOK".equalsIgnoreCase(slot);
        int requiredLevel = integer(equipment, "requiredLevel", 0);

        var classesArray = equipment.array("requiredClasses");
        ClassRequirement[] requiredClasses = EMPTY_CLASS_REQS;
        if (classesArray != null && !classesArray.isEmpty()) {
            var parsed = new ArrayList<ClassRequirement>(classesArray.size());
            for (int i = 0, n = classesArray.size(); i < n; i++) {
                if (classesArray.isString(i)) {
                    String reqClass = classesArray.string(i, "");
                    parsed.add(new ClassRequirement(reqClass, 0, false));
                } else if (classesArray.isObject(i)) {
                    var condition = classesArray.object(i);
                    String required = condition.string("classId", "");
                    if (required.isEmpty()) required = condition.string("class", "");
                    int minLevel = Math.max(1, integer(condition, "level", 1));
                    parsed.add(new ClassRequirement(required, minLevel, true));
                }
            }
            if (!parsed.isEmpty()) requiredClasses = parsed.toArray(ClassRequirement[]::new);
        }

        boolean statusRequirementsInvalid = false;
        StatusRequirement[] requiredStatuses = EMPTY_STATUS_REQS;
        var statusesArray = equipment.array("requiredStatuses");
        if (statusesArray != null && !statusesArray.isEmpty()) {
            var parsed = new ArrayList<StatusRequirement>(statusesArray.size());
            for (int i = 0, n = statusesArray.size(); i < n; i++) {
                if (!statusesArray.isObject(i)) {
                    statusRequirementsInvalid = true;
                    break;
                }
                var condition = statusesArray.object(i);
                String status = statusName(condition.string("status", ""));
                Double minimum = number(condition.string("value", ""));
                if (!PRIMARY_STATS.contains(status) || minimum == null) {
                    statusRequirementsInvalid = true;
                    break;
                }
                parsed.add(new StatusRequirement(status, minimum));
            }
            if (!statusRequirementsInvalid) requiredStatuses = parsed.toArray(StatusRequirement[]::new);
        }

        var statsArray = equipment.array("stats");
        StatDef[] statsByIndex = EMPTY_STAT_DEFS;
        String[] optionalFlatSkillStats = EMPTY_STRINGS;
        if (statsArray != null && !statsArray.isEmpty()) {
            int n = statsArray.size();
            statsByIndex = new StatDef[n];
            List<String> optionalList = null;
            for (int i = 0; i < n; i++) {
                var def = statsArray.object(i);
                if (def == null) continue;
                String statusStripped = def.string("status", "").strip();
                boolean scalar = isScalar(def.string("type", ""));
                var random = def.object("random");
                Double zeroChance = random == null ? null : number(random.string("zeroChance", ""));
                boolean optionalFlat = !scalar && zeroChance != null && zeroChance > 0;
                statsByIndex[i] = new StatDef(statusStripped, scalar, optionalFlat);
                if (optionalFlat) {
                    String normalized = statusName(statusStripped);
                    if (SKILL_STATS.contains(normalized)) {
                        if (optionalList == null) optionalList = new ArrayList<>();
                        optionalList.add(normalized);
                    }
                }
            }
            if (optionalList != null) optionalFlatSkillStats = optionalList.toArray(String[]::new);
        }

        EnhanceLevel[] enhanceLevels = EMPTY_ENHANCE_LEVELS;
        var enhance = equipment.object("enhance");
        var levelsArray = enhance == null ? null : enhance.array("levels");
        if (levelsArray != null && !levelsArray.isEmpty()) {
            List<EnhanceLevel> parsedLevels = null;
            for (int i = 0, n = levelsArray.size(); i < n; i++) {
                var levelObj = levelsArray.object(i);
                if (levelObj == null) continue;
                int level = integer(levelObj, "level", Integer.MAX_VALUE);
                var statIncrease = levelObj.array("statIncrease");
                if (statIncrease == null || statIncrease.isEmpty()) continue;
                List<StatIncrease> increases = null;
                for (int j = 0, m = statIncrease.size(); j < m; j++) {
                    var inc = statIncrease.object(j);
                    if (inc == null) continue;
                    String stat = statusName(inc.string("status", ""));
                    if (!SKILL_STATS.contains(stat)) continue;
                    EquipmentHealth.Range range = definitionRange(inc.string("value", ""));
                    if (increases == null) increases = new ArrayList<>();
                    increases.add(new StatIncrease(stat, isScalar(inc.string("type", "")),
                            range == null ? EquipmentHealth.Range.ZERO : range));
                }
                if (increases != null) {
                    if (parsedLevels == null) parsedLevels = new ArrayList<>();
                    parsedLevels.add(new EnhanceLevel(level, increases.toArray(StatIncrease[]::new)));
                }
            }
            if (parsedLevels != null) enhanceLevels = parsedLevels.toArray(EnhanceLevel[]::new);
        }

        Set<String> usableSkills = skillbook ? parseUsableSkills(equipment) : Set.of();
        return new EquipmentSpec(
                isWeapon, mainHandSlot, twoHanded, subOrOffHand, skillbook, tag,
                requiredLevel, !classesArrayEmpty(classesArray), requiredClasses,
                statusRequirementsInvalid, requiredStatuses,
                usableSkills, statsByIndex, optionalFlatSkillStats, enhanceLevels);
    }

    private static boolean classesArrayEmpty(MasterData.ReadOnlyJsonArray array) {
        return array == null || array.isEmpty();
    }

    private static RuneStat[] parseRuneStats(MasterData.ReadOnlyJsonObject rune) {
        var statsArray = rune == null ? null : rune.array("stats");
        if (statsArray == null || statsArray.isEmpty()) return EMPTY_RUNE_STATS;
        List<RuneStat> parsed = null;
        for (int i = 0, n = statsArray.size(); i < n; i++) {
            var def = statsArray.object(i);
            if (def == null) continue;
            String stat = statusName(def.string("status", ""));
            if (!SKILL_STATS.contains(stat)) continue;
            EquipmentHealth.Range range = definitionRange(def.string("value", ""));
            if (range == null) continue;
            if (parsed == null) parsed = new ArrayList<>();
            parsed.add(new RuneStat(stat, isScalar(def.string("type", "")), range));
        }
        return parsed == null ? EMPTY_RUNE_STATS : parsed.toArray(RuneStat[]::new);
    }

    private static Set<String> parseUsableSkills(MasterData.ReadOnlyJsonObject master) {
        var array = master == null ? null : master.array("usableSkills");
        if (array == null || array.isEmpty()) return Set.of();
        var result = new HashSet<String>();
        for (int i = 0, n = array.size(); i < n; i++) {
            String raw = null;
            if (array.isObject(i)) {
                var obj = array.object(i);
                raw = obj == null ? null : obj.optionalString("ref");
            } else if (array.isPrimitive(i)) {
                raw = array.optionalString(i);
            }
            if (raw == null) {
                result.add("");
                continue;
            }
            String normalized = raw.strip().toLowerCase(Locale.ROOT);
            int colon = normalized.indexOf(':');
            result.add(colon >= 0 ? normalized.substring(colon + 1).strip() : normalized);
        }
        return Set.copyOf(result);
    }

    private static JsonArray array(JsonObject parent, String key) {
        return parent != null && parent.get(key) instanceof JsonArray array ? array : EMPTY_JSON_ARRAY;
    }

    private static boolean isScalar(String type) {
        return "SCALAR".equalsIgnoreCase(type.strip());
    }

    private static EquipmentHealth.Range definitionRange(String raw) {
        String[] values = raw.split("~", 2);
        Double first = number(values[0]);
        if (first == null) return null;
        Double second = values.length == 2 ? number(values[1]) : first;
        return new EquipmentHealth.Range(first, second == null ? first : second);
    }

    private static double rollBound(JsonObject roll, String key) {
        Double value = number(text(roll, key).split("~", 2)[0]);
        return value == null ? 0d : value;
    }

    private static Double number(String value) {
        if (value.isBlank()) return null;
        try {
            double parsed = Double.parseDouble(value.strip());
            return Double.isFinite(parsed) ? parsed : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static int integer(JsonObject object, String key, int fallback) {
        return parseIntOrDefault(text(object, key), fallback);
    }

    private static int integer(MasterData.ReadOnlyJsonObject object, String key, int fallback) {
        return parseIntOrDefault(object.string(key, ""), fallback);
    }

    private static int parseIntOrDefault(String value, int fallback) {
        try {
            return value.isEmpty() ? fallback : Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static String statusName(String raw) {
        return raw.strip().replace(' ', '_').replace('-', '_').toUpperCase(Locale.ROOT);
    }

    private static EquipmentHealth.Range resolve(Amounts amount) {
        if (amount == null || amount.flat == null) return EquipmentHealth.Range.ZERO;
        return amount.scalar == null ? amount.flat : amount.flat.multiply(amount.scalar);
    }

    private static final class Amounts {
        private EquipmentHealth.Range flat;
        private EquipmentHealth.Range scalar;

        void add(boolean isScalar, EquipmentHealth.Range value) {
            EquipmentHealth.Range ordered = value.ordered();
            if (isScalar) scalar = ordered;
            else flat = flat == null ? ordered : flat.plus(ordered);
        }

        void addEnhancement(boolean isScalar, EquipmentHealth.Range value) {
            if (isScalar) scalar = scalar == null ? value : scalar.plus(value);
            else flat = flat == null ? value : flat.plus(value);
        }
    }

    private record ItemSpec(EquipmentSpec equipment, RuneStat[] runeStats) {
        static final ItemSpec EMPTY = new ItemSpec(null, EMPTY_RUNE_STATS);
    }

    private record ClassRequirement(String classId, int minLevel, boolean checkLevel) {}

    private record StatusRequirement(String status, double minimum) {}

    private record StatDef(String statusStripped, boolean scalar, boolean optionalFlat) {}

    private record StatIncrease(String stat, boolean scalar, EquipmentHealth.Range range) {}

    private record EnhanceLevel(int level, StatIncrease[] increases) {}

    private record RuneStat(String stat, boolean scalar, EquipmentHealth.Range range) {}

    private record EquipmentSpec(
            boolean isWeapon,
            boolean mainHandSlot,
            boolean isTwoHanded,
            boolean isSubOrOffHand,
            boolean isSkillbook,
            String tag,
            int requiredLevel,
            boolean hasRequiredClasses,
            ClassRequirement[] requiredClasses,
            boolean statusRequirementsInvalid,
            StatusRequirement[] requiredStatuses,
            Set<String> usableSkills,
            StatDef[] statsByIndex,
            String[] optionalFlatSkillStats,
            EnhanceLevel[] enhanceLevels) {

        boolean allows(int level, String classId, int classLevel, double primaryBase,
                       Map<String, Double> classBonuses) {
            if (level < requiredLevel) return false;
            if (hasRequiredClasses && !matchesClass(classId, classLevel)) return false;
            if (statusRequirementsInvalid) return false;
            for (StatusRequirement req : requiredStatuses) {
                if (primaryBase + classBonuses.getOrDefault(req.status(), 0d) < req.minimum()) return false;
            }
            return true;
        }

        private boolean matchesClass(String classId, int classLevel) {
            for (ClassRequirement req : requiredClasses) {
                if (classId.equalsIgnoreCase(req.classId())
                        && (!req.checkLevel() || classLevel >= req.minLevel())) {
                    return true;
                }
            }
            return false;
        }

        StatDef findDefinition(String status, int sortOrder) {
            String stripped = status.strip();
            if (0 <= sortOrder && sortOrder < statsByIndex.length) {
                StatDef candidate = statsByIndex[sortOrder];
                if (candidate != null && stripped.equalsIgnoreCase(candidate.statusStripped())) return candidate;
            }
            for (StatDef candidate : statsByIndex) {
                if (candidate != null && stripped.equalsIgnoreCase(candidate.statusStripped())) return candidate;
            }
            return null;
        }
    }
}
