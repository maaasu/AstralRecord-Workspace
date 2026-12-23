package dev.astralrecord.server.feature.player.status;

import static dev.astralrecord.server.feature.player.status.EquipmentHealth.text;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.skill.SkillDefinition;
import dev.astralrecord.server.feature.skill.tree.view.SkillTreeViewEvaluation.Modifier;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.util.HashMap;
import java.util.HashSet;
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

    public static CharacterSkillStats from(CharacterState state, int heldSlot, MasterData.Snapshot masters) {
        return from(state, heldSlot, masters, state.treeBonuses());
    }

    public static CharacterSkillStats from(CharacterState state, int heldSlot, MasterData.Snapshot masters,
                                           Map<String, Modifier> tree) {
        var values = new HashMap<>(BASE);
        state.classBonuses().forEach((key, value) -> values.merge(key, value, Double::sum));
        var requirements = new EquipmentHealth.Requirements(state.level(), state.classId(), state.classLevel(),
                5, SkillTreeStatOverlay.requirementBonuses(state.classBonuses(), 5, tree));
        var permissions = new HashSet<String>();
        addReferences(permissions, masters.characterClass(state.classId()));
        var seen = new HashSet<UUID>();
        var main = state.hotbar().get(heldSlot + 1);
        var weapon = main == null ? null : equipment(masters, main.id());
        var mainInstance = main == null ? null : main.instance();
        boolean mainAllowed = main != null && main.quantity() == 1 && mainHandSlot(weapon)
                && eligible(weapon, mainInstance, requirements);
        boolean weaponAllowed = mainAllowed && "WEAPON".equalsIgnoreCase(text(weapon, "slot"));
        boolean twoHanded = weaponAllowed && "TWO".equalsIgnoreCase(text(weapon, "handType"));
        if (mainAllowed) {
            addStats(values, mainInstance, weapon, masters);
            seen.add(main.instanceId());
        }
        for (var worn : state.equipment()) {
            var item = equipment(masters, worn.item().id());
            var instance = worn.instance();
            String wornSlot = text(item, "slot").strip();
            if (!eligible(item, instance, requirements)
                    || (twoHanded && ("SUBWEAPON".equalsIgnoreCase(wornSlot) || "OFF_HAND".equalsIgnoreCase(wornSlot)))
                    || !seen.add(worn.item().instanceId())) continue;
            addStats(values, instance, item, masters);
            if (!"SKILLBOOK".equalsIgnoreCase(text(item, "slot"))) continue;
            addReferences(permissions, item);
            for (var book : array(instance, "nexusRegisteredBooks")) {
                var registered = equipment(masters, text(book.getAsJsonObject(), "itemId"));
                if ("SKILLBOOK".equalsIgnoreCase(text(registered, "slot"))
                        && requirements.allows(registered)) {
                    addReferences(permissions, registered);
                }
            }
        }
        for (var stat : SKILL_STATS) {
            if ("MAX_HEALTH".equals(stat) || !tree.containsKey(stat)) continue;
            // Derived bonuses below can depend on the primary stats with a node's effect.
            values.put(stat, SkillTreeStatOverlay.apply(tree, stat, values.getOrDefault(stat, 0d)));
        }
        double intelligence = values.get("INTELLIGENCE");
        values.merge("MAX_MANA", intelligence, Double::sum);
        values.merge("MP_REGEN", intelligence * 0.1d, Double::sum);
        values.merge("HP_REGEN", values.get("VITALITY") * 0.1d, Double::sum);
        values.merge("MOVEMENT_SPEED", values.get("AGILITY") * 0.1d, Double::sum);
        values.merge("CRITICAL_RATE", values.get("LUCK") * 0.1d, Double::sum);
        values.put("MAX_HEALTH", state.health().maximumHealth(heldSlot));
        return new CharacterSkillStats(weaponAllowed ? text(weapon, "tag") : "", Map.copyOf(values), Set.copyOf(permissions));
    }

    private static void addStats(Map<String, Double> total, JsonObject instance, JsonObject equipment, MasterData.Snapshot masters) {
        EquipmentHealth.collectBonus(instance, equipment, masters::item, SKILL_STATS).forEach(
                (name, range) -> total.merge(name, range.average(), Double::sum));
    }

    private static boolean mainHandSlot(JsonObject equipment) {
        String slot = text(equipment, "slot").strip();
        return "WEAPON".equalsIgnoreCase(slot) || "TOOL".equalsIgnoreCase(slot);
    }

    private static boolean eligible(JsonObject item, JsonObject instance, EquipmentHealth.Requirements requirements) {
        return item != null && EquipmentHealth.instanceId(instance) != null
                && !"true".equalsIgnoreCase(text(instance, "isDeleted"))
                && EquipmentHealth.durable(instance) && requirements.allows(item);
    }

    private static JsonObject equipment(MasterData.Snapshot masters, String itemId) {
        var raw = masters.item(itemId);
        return raw != null && raw.get("equipment") instanceof JsonObject row ? row : null;
    }

    private static void addReferences(Set<String> permissions, JsonObject master) {
        for (var value : array(master, "usableSkills")) permissions.add(SkillDefinition.reference(value));
    }

    private static JsonArray array(JsonObject parent, String key) {
        return parent != null && parent.get(key) instanceof JsonArray array ? array : new JsonArray();
    }

}
