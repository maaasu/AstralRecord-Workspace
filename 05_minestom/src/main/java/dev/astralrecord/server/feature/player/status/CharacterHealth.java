package dev.astralrecord.server.feature.player.status;

import dev.astralrecord.server.feature.skill.effect.SkillBuffs;
import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.skill.tree.view.SkillTreeViewEvaluation.Modifier;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;

/** ひとつの保存状態と同じ世代のマスターで確定した最大HP。 */
public record CharacterHealth(double maximumWithoutMainHand, Map<Integer, Double> maximumByHeldSlot) {
    public CharacterHealth {
        maximumByHeldSlot = Map.copyOf(maximumByHeldSlot);
    }

    public static CharacterHealth calculate(int mode, int level, String classId, int classLevel,
                                            Map<String, Double> classBonuses, List<JsonObject> loadout,
                                            Map<Integer, JsonObject> hotbar, Function<String, JsonObject> itemMaster) {
        return calculate(mode, level, classId, classLevel, classBonuses, loadout, hotbar, itemMaster, ignored -> null);
    }

    public static CharacterHealth calculate(int mode, int level, String classId, int classLevel,
                                            Map<String, Double> classBonuses, List<JsonObject> loadout,
                                            Map<Integer, JsonObject> hotbar, Function<String, JsonObject> itemMaster,
                                            Function<String, JsonObject> setMaster) {
        return calculate(mode, level, classId, classLevel, classBonuses, loadout, hotbar, itemMaster, setMaster, Map.of());
    }

    public static CharacterHealth calculate(int mode, int level, String classId, int classLevel,
                                            Map<String, Double> classBonuses, List<JsonObject> loadout,
                                            Map<Integer, JsonObject> hotbar, Function<String, JsonObject> itemMaster,
                                            Function<String, JsonObject> setMaster, Map<String, Modifier> tree) {
        double basePrimary = mode == 2 ? 10d : 5d;
        double classVitality = classBonuses.getOrDefault("VITALITY", 0d);
        double healthBonus = (mode == 2 ? 10d : 0d) + classBonuses.getOrDefault("MAX_HEALTH", 0d);
        if (mode != 0) {
            return new CharacterHealth(maximum(healthBonus, basePrimary, classVitality, EquipmentHealth.Bonus.ZERO, Map.of()), Map.of());
        }

        var requirements = new EquipmentHealth.Requirements(level, classId, classLevel, basePrimary,
                SkillTreeStatOverlay.requirementBonuses(classBonuses, basePrimary, tree));
        var worn = new LinkedHashMap<UUID, EquipmentHealth>();
        for (JsonObject instance : loadout) {
            EquipmentHealth item = EquipmentHealth.resolve(instance, requirements, itemMaster);
            if (item != null) worn.putIfAbsent(item.instanceId(), item);
        }
        EquipmentHealth.Bonus all = EquipmentHealth.Bonus.ZERO;
        EquipmentHealth.Bonus withoutSubweapon = EquipmentHealth.Bonus.ZERO;
        var allSets = new HashMap<String, Integer>();
        var setsWithoutSubweapon = new HashMap<String, Integer>();
        for (EquipmentHealth item : worn.values()) {
            all = all.plus(item.bonus());
            SetHealth.count(allSets, item);
            if (!item.subweapon()) {
                withoutSubweapon = withoutSubweapon.plus(item.bonus());
                SetHealth.count(setsWithoutSubweapon, item);
            }
        }
        var sets = new HashMap<String, JsonObject>();
        Function<String, JsonObject> lookup = id -> sets.computeIfAbsent(id, setMaster);
        double setBaseHp = 20 + healthBonus, setBaseVitality = basePrimary + classVitality;
        var stableSets = SetHealth.calculate(allSets, lookup, setBaseHp, setBaseVitality);
        var stableSetsWithoutSubweapon = allSets.equals(setsWithoutSubweapon) ? stableSets
                : SetHealth.calculate(setsWithoutSubweapon, lookup, setBaseHp, setBaseVitality);
        var bySlot = new HashMap<Integer, Double>();
        for (var entry : hotbar.entrySet()) {
            int dbSlot = entry.getKey();
            // DBの10番枠は副手のミラーで、集計元はロードアウトの副手。
            if (dbSlot < 1 || dbSlot > 9) continue;
            JsonObject definition = EquipmentHealth.definition(entry.getValue(), itemMaster);
            String slot = EquipmentHealth.text(definition, "slot").strip();
            if (!"WEAPON".equalsIgnoreCase(slot) && !"TOOL".equalsIgnoreCase(slot)) continue;
            EquipmentHealth main = EquipmentHealth.resolve(entry.getValue(), requirements, itemMaster);
            if (main == null) continue;
            EquipmentHealth.Bonus equipped = main.disablesSubweapon() ? withoutSubweapon : all;
            var setBonus = main.disablesSubweapon() ? stableSetsWithoutSubweapon : stableSets;
            if (!worn.containsKey(main.instanceId())) {
                equipped = equipped.plus(main.bonus());
                if (!main.setId().isEmpty()) {
                    var selectedSets = new HashMap<>(main.disablesSubweapon() ? setsWithoutSubweapon : allSets);
                    SetHealth.count(selectedSets, main);
                    setBonus = SetHealth.calculate(selectedSets, lookup, setBaseHp, setBaseVitality);
                }
            }
            bySlot.put(dbSlot - 1, maximum(healthBonus, basePrimary, classVitality, equipped.plus(setBonus), tree));
        }
        return new CharacterHealth(maximum(healthBonus, basePrimary, classVitality, all.plus(stableSets), tree), bySlot);
    }

    private static double maximum(double healthBonus, double baseVitality, double classVitality, EquipmentHealth.Bonus equipped,
                                  Map<String, Modifier> tree) {
        double minVitality = baseVitality + (classVitality + equipped.vitality().min());
        double maxVitality = baseVitality + (classVitality + equipped.vitality().max());
        double averageVitality = (minVitality + maxVitality) / 2d;
        double derivedHealth = SkillTreeStatOverlay.apply(tree, "VITALITY", averageVitality) * 2d;
        // Paper は直接の最大HPを補正してから、体力由来のHPを加える。
        double directHealth = SkillTreeStatOverlay.apply(tree, "MAX_HEALTH",
                20d + healthBonus + equipped.health().average());
        return directHealth + derivedHealth;
    }

    /** 選択中の物理枠は0から8。ゲーム上の計算値は小数のまま返す。 */
    public double maximumHealth(int heldSlot) {
        return maximumByHeldSlot.getOrDefault(heldSlot, maximumWithoutMainHand);
    }

    /** 現行セッションに属性を反映する。着脱などの更新では増えた上限分を回復しない。 */
    public void apply(Player player, boolean restore) {
        double maximum = maximumHealth(player.getHeldSlot());
        player.getAttribute(Attribute.MAX_HEALTH).setBaseValue(Math.clamp(maximum, 1d, 1024d));
        SkillBuffs.refreshAttributes(player);
        float projected = (float) player.getAttributeValue(Attribute.MAX_HEALTH);
        player.setHealth(restore ? projected : Math.min(player.getHealth(), projected));
    }
}
