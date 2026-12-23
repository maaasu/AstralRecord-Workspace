package dev.astralrecord.server.feature.player.status;

import dev.astralrecord.server.feature.combat.CombatLog;
import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.skill.tree.view.SkillTreeViewEvaluation.Modifier;
import dev.astralrecord.server.feature.combat.CombatDefense;
import dev.astralrecord.server.feature.combat.NormalAttack;
import dev.astralrecord.server.feature.player.status.EquipmentHealth.Range;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.DoubleSupplier;
import java.util.function.Function;

/** キャラクターと同じ世代のマスターで計算した、持ち替えごとの戦闘ステータス。 */
public final class CharacterCombat {
    private static final Set<String> WORN_SLOTS = Set.of("HEAD", "CHEST", "LEGS", "FEET", "ACCESSORY", "SUBWEAPON", "OFF_HAND", "SKILLBOOK");
    private static final Set<String> STATS = Set.of(
            "ATTACK", "MELEE_ATTACK", "RANGED_ATTACK", "MAGIC_ATTACK", "STRENGTH", "DEXTERITY", "INTELLIGENCE",
            "ATTACK_SPEED", "AGILITY", "ATTACK_SPEED_RELATIVE_INCREASE",
            "COOLDOWN_REDUCTION", "COOLDOWN_REDUCTION_RELATIVE_INCREASE", "NORMAL_ATTACK_DEGRADATION_DELAY",
            "NORMAL_ATTACK_DAMAGE_INCREASE", "NONE_DAMAGE_INCREASE", "FIRE_DAMAGE_INCREASE", "ICE_DAMAGE_INCREASE",
            "FINAL_DAMAGE_MULTIPLIER", "FIXED_HEALTH_DAMAGE",
            "ACCURACY", "ACCURACY_RELATIVE_INCREASE", "LUCK", "CRITICAL_RATE", "CRITICAL_RATE_RELATIVE_INCREASE",
            "NORMAL_ATTACK_CRITICAL_RATE_RELATIVE_INCREASE", "CRITICAL_DAMAGE", "CRITICAL_DAMAGE_RELATIVE_INCREASE",
            "DEFENSE_PENETRATION_RATE", "MELEE_DEFENSE_PENETRATION_RATE", "RANGED_DEFENSE_PENETRATION_RATE",
            "MAGIC_DEFENSE_PENETRATION_RATE", "VITALITY", "EVASION", "DEFENSE", "MELEE_DEFENSE",
            "RANGED_DEFENSE", "MAGIC_DEFENSE", "EXPERIENCE_GAIN_RATE", "DROP_RATE_INCREASE",
            "CAST_DISTANCE", "FISHING_LEVEL", "GATHERING_LEVEL", "MINING_SPEED");

    public static final CharacterCombat EMPTY = new CharacterCombat(Map.of(), CombatDefense.NONE, Map.of(),
            stats(Map.of(), Map.of(), Map.of()), Map.of(), Map.of(), Map.of());

    private final Map<Integer, Weapon> weaponsByHeldSlot;
    private final CombatDefense defenseWithoutMainHand;
    private final Map<Integer, CombatDefense> defenseByHeldSlot;
    private final Map<String, Range> statsWithoutMainHand;
    private final Map<Integer, Map<String, Range>> rewardStatsByHeldSlot;
    private final Map<Integer, Rod> rodsByHeldSlot;
    private final Map<Integer, GatheringTool> gatheringByHeldSlot;

    private record Rod(UUID instance, Range level, Range distance, Range attack) {}
    private record GatheringTool(UUID instance, String tag, Range level, Range speed) {}
    public record GatheringStats(String tag, int level, int miningDamage) {}
    public record FishingStats(int level, double castDistance, double rodAttack) {}

    private CharacterCombat(Map<Integer, Weapon> weaponsByHeldSlot, CombatDefense defenseWithoutMainHand,
                            Map<Integer, CombatDefense> defenseByHeldSlot, Map<String, Range> statsWithoutMainHand,
                            Map<Integer, Map<String, Range>> rewardStatsByHeldSlot, Map<Integer, Rod> rodsByHeldSlot,
                            Map<Integer, GatheringTool> gatheringByHeldSlot) {
        this.weaponsByHeldSlot = Map.copyOf(weaponsByHeldSlot);
        this.defenseWithoutMainHand = defenseWithoutMainHand;
        this.defenseByHeldSlot = Map.copyOf(defenseByHeldSlot);
        this.statsWithoutMainHand = statsWithoutMainHand;
        this.rewardStatsByHeldSlot = Map.copyOf(rewardStatsByHeldSlot);
        this.rodsByHeldSlot = Map.copyOf(rodsByHeldSlot);
        this.gatheringByHeldSlot = Map.copyOf(gatheringByHeldSlot);
    }

    public static CharacterCombat calculate(int mode, int level, String classId, int classLevel,
                                             Map<String, Double> classBonuses, List<JsonObject> loadout,
                                             Map<Integer, JsonObject> hotbar, Function<String, JsonObject> itemMaster) {
        return calculate(mode, level, classId, classLevel, classBonuses, loadout, hotbar, itemMaster, Map.of());
    }

    public static CharacterCombat calculate(int mode, int level, String classId, int classLevel,
                                             Map<String, Double> classBonuses, List<JsonObject> loadout,
                                             Map<Integer, JsonObject> hotbar, Function<String, JsonObject> itemMaster,
                                             Map<String, Modifier> tree) {
        if (mode != 0) return EMPTY;

        var requirements = new EquipmentHealth.Requirements(level, classId, classLevel, 5d,
                SkillTreeStatOverlay.requirementBonuses(classBonuses, 5d, tree));
        var worn = new HashMap<UUID, Equipped>();
        for (JsonObject instance : loadout) {
            Equipped piece = equipped(instance, requirements, itemMaster);
            if (piece != null && WORN_SLOTS.contains(piece.slot())) worn.putIfAbsent(piece.id(), piece);
        }
        var wornBonuses = new HashMap<String, Range>();
        worn.values().forEach(piece -> piece.bonus().forEach((stat, value) -> wornBonuses.merge(stat, value, Range::plus)));
        var baseStats = stats(classBonuses, wornBonuses, tree);
        CombatDefense baseDefense = defense(baseStats);
        var weapons = new HashMap<Integer, Weapon>();
        var defenseBySlot = new HashMap<Integer, CombatDefense>();
        var rewardsBySlot = new HashMap<Integer, Map<String, Range>>();
        var rods = new HashMap<Integer, Rod>();
        var gathering = new HashMap<Integer, GatheringTool>();
        for (var entry : hotbar.entrySet()) {
            int dbSlot = entry.getKey();
            if (dbSlot < 1 || dbSlot > 9) continue;
            Equipped main = equipped(entry.getValue(), requirements, itemMaster);
            if (main == null || (!"WEAPON".equals(main.slot()) && !"TOOL".equals(main.slot()))) continue;

            boolean weapon = "WEAPON".equals(main.slot());
            boolean twoHanded = weapon && "TWO".equalsIgnoreCase(EquipmentHealth.text(main.definition(), "handType").strip());
            var bonuses = new HashMap<>(main.bonus());
            for (Equipped piece : worn.values()) {
                if (main.id().equals(piece.id()) || twoHanded && ("SUBWEAPON".equals(piece.slot()) || "OFF_HAND".equals(piece.slot()))) continue;
                piece.bonus().forEach((stat, value) -> bonuses.merge(stat, value, Range::plus));
            }
            Map<String, Range> slotStats = stats(classBonuses, bonuses, tree);
            defenseBySlot.put(dbSlot - 1, defense(slotStats));
            rewardsBySlot.put(dbSlot - 1, slotStats);
            if ("TOOL".equals(main.slot()) && "FISHING_ROD".equalsIgnoreCase(EquipmentHealth.text(main.definition(), "tag")))
                rods.put(dbSlot - 1, new Rod(main.id(), main.bonus().getOrDefault("FISHING_LEVEL", Range.ZERO),
                        slotStats.get("CAST_DISTANCE"), main.bonus().getOrDefault("ATTACK", Range.ZERO)));
            if ("TOOL".equals(main.slot())) {
                gathering.put(dbSlot - 1, new GatheringTool(main.id(), EquipmentHealth.text(main.definition(), "tag"),
                        main.bonus().getOrDefault("GATHERING_LEVEL", Range.ZERO),
                        slotStats.getOrDefault("MINING_SPEED", Range.ZERO)));
            }
            NormalAttack attack = weapon ? NormalAttack.fromTag(EquipmentHealth.text(main.definition(), "tag")) : null;
            if (attack != null) weapons.put(dbSlot - 1, new Weapon(main.id(), attack, slotStats));
        }
        return new CharacterCombat(weapons, baseDefense, defenseBySlot, baseStats, rewardsBySlot, rods, gathering);
    }

    /** Minestomの選択中ホットバー枠は0から8。 */
    public Weapon weapon(int heldSlot) {
        return weaponsByHeldSlot.get(heldSlot);
    }

    public boolean canHoldFishingRod(int heldSlot, UUID instance) {
        var rod = rodsByHeldSlot.get(heldSlot);
        return rod != null && rod.instance().equals(instance) && rod.distance().max() > 0;
    }

    /** 距離は全装備、攻撃と釣りレベルは選択した竿だけから取る。 */
    public FishingStats fishingRod(int heldSlot, UUID instance, DoubleSupplier random) {
        var rod = rodsByHeldSlot.get(heldSlot);
        if (rod == null || !rod.instance().equals(instance)) return null;
        double distance = roll(rod.distance(), random);
        if (!Double.isFinite(distance) || distance <= 0) return null;
        double attack = roll(rod.attack(), random);
        double max = rod.level().max();
        int level = Double.isFinite(max) ? (int)Math.max(0, Math.min(Integer.MAX_VALUE, Math.floor(max))) : 0;
        return new FishingStats(level, distance, Double.isFinite(attack) && attack > 0 ? attack : 10d);
    }

    /** 検証済みの選択装備から採集レベルと採集速度を読む。装備が差し替わっていれば無効。 */
    public GatheringStats gatheringTool(int heldSlot, UUID instance, DoubleSupplier random) {
        var tool = gatheringByHeldSlot.get(heldSlot);
        if (tool == null || !tool.instance().equals(instance)) return null;
        double level = roll(tool.level(), random);
        double speed = roll(tool.speed(), random);
        return new GatheringStats(tool.tag(),
                Double.isFinite(level) ? (int) Math.clamp(Math.floor(level), 0d, Integer.MAX_VALUE) : 0,
                Double.isFinite(speed) ? (int) Math.clamp(Math.round(speed), 1L, Integer.MAX_VALUE) : 1);
    }

    public CombatDefense defense(int heldSlot) {
        return defenseByHeldSlot.getOrDefault(heldSlot, defenseWithoutMainHand);
    }

    /** 選択中の武器と装備から、討伐報酬に使う幸運と経験値獲得率を抽選する。 */
    public Map<String, Double> rollExperienceAndLuck(int heldSlot, DoubleSupplier random) {
        var values = rewardStats(heldSlot);
        return Map.of("LUCK", roll(values.get("LUCK"), random),
                "EXPERIENCE_GAIN_RATE", roll(values.get("EXPERIENCE_GAIN_RATE"), random));
    }

    public double rollDropRate(int heldSlot, DoubleSupplier random) {
        return roll(rewardStats(heldSlot).get("DROP_RATE_INCREASE"), random);
    }

    /** 装備条件と選択枠を反映した最大値。主人の統計を読むペット戦闘で使用する。 */
    public double maximumEquipmentStat(int heldSlot, String stat) {
        var value = rewardStats(heldSlot).get(stat);
        return value == null ? 0d : value.max();
    }

    private Map<String, Range> rewardStats(int heldSlot) {
        return rewardStatsByHeldSlot.getOrDefault(heldSlot, statsWithoutMainHand);
    }

    private static double roll(Range range, DoubleSupplier random) {
        return range.min() == range.max() ? range.min() : Math.clamp(
                Math.fma(range.max() - range.min(), random.getAsDouble(), range.min()), range.min(), range.max());
    }

    private static CombatDefense defense(Map<String, Range> stats) {
        double vitality = stats.get("VITALITY").average();
        return new CombatDefense(stats.get("EVASION").average() + stats.get("AGILITY").average() * .1d,
                stats.get("DEFENSE").average() + vitality, stats.get("MELEE_DEFENSE").average(),
                stats.get("RANGED_DEFENSE").average(), stats.get("MAGIC_DEFENSE").average() + vitality);
    }

    private static Equipped equipped(JsonObject instance, EquipmentHealth.Requirements requirements,
                                      Function<String, JsonObject> itemMaster) {
        UUID id = EquipmentHealth.instanceId(instance);
        if (id == null || "true".equalsIgnoreCase(EquipmentHealth.text(instance, "isDeleted"))
                || !EquipmentHealth.durable(instance)) return null;
        JsonObject definition = EquipmentHealth.definition(instance, itemMaster);
        if (definition == null || !requirements.allows(definition)) return null;
        String slot = EquipmentHealth.text(definition, "slot").strip().toUpperCase(Locale.ROOT);
        return new Equipped(id, slot, definition, EquipmentHealth.collectBonus(instance, definition, itemMaster, STATS));
    }

    private static Map<String, Range> stats(Map<String, Double> classes, Map<String, Range> equipment,
                                            Map<String, Modifier> tree) {
        var values = new HashMap<String, Range>();
        for (String stat : STATS) {
            double base = switch (stat) {
                case "ATTACK" -> 8d;
                case "STRENGTH", "DEXTERITY", "INTELLIGENCE", "VITALITY", "AGILITY", "LUCK",
                        "CRITICAL_RATE", "DEFENSE" -> 5d;
                case "EVASION", "MAGIC_DEFENSE" -> 3d;
                case "ACCURACY" -> 95d;
                case "ATTACK_SPEED", "FINAL_DAMAGE_MULTIPLIER", "EXPERIENCE_GAIN_RATE", "DROP_RATE_INCREASE" -> 100d;
                case "CRITICAL_DAMAGE" -> 150d;
                default -> 0d;
            } + classes.getOrDefault(stat, 0d);
            var equipped = new Range(base, base).plus(equipment.getOrDefault(stat, Range.ZERO));
            double a = SkillTreeStatOverlay.apply(tree, stat, equipped.min());
            double b = SkillTreeStatOverlay.apply(tree, stat, equipped.max());
            values.put(stat, new Range(Math.min(a, b), Math.max(a, b)));
        }
        values.merge("ATTACK_SPEED", values.get("AGILITY"), Range::plus);
        values.merge("CRITICAL_RATE", values.get("LUCK").multiply(new Range(0.1d, 0.1d)), Range::plus);
        for (String stat : List.of("ACCURACY", "ATTACK_SPEED", "COOLDOWN_REDUCTION", "CRITICAL_RATE", "CRITICAL_DAMAGE")) {
            Range increase = values.get(stat + "_RELATIVE_INCREASE");
            if ("CRITICAL_RATE".equals(stat)) increase = increase.plus(values.get("NORMAL_ATTACK_CRITICAL_RATE_RELATIVE_INCREASE"));
            Range value = values.get(stat);
            double lowFactor = factor(increase.min());
            double highFactor = factor(increase.max());
            values.put(stat, new Range(Math.min(value.min() * lowFactor, value.min() * highFactor),
                    Math.max(value.max() * lowFactor, value.max() * highFactor)));
        }
        return Map.copyOf(values);
    }

    private static double factor(double increase) {
        return Math.max(0d, 1d + increase / 100d);
    }

    private record Equipped(UUID id, String slot, JsonObject definition, Map<String, Range> bonus) {}

    public record DamageRoll(double damage, boolean critical, CombatLog log, boolean missed) {
        private static final DamageRoll NONE = new DamageRoll(0d, false, CombatLog.UNKNOWN, false);
    }

    public static final class Weapon {
        private final UUID instanceId;
        private final NormalAttack attack;
        private final Map<String, Range> stats;

        private Weapon(UUID instanceId, NormalAttack attack, Map<String, Range> stats) {
            this.instanceId = instanceId;
            this.attack = attack;
            this.stats = stats;
        }

        public UUID instanceId() { return instanceId; }
        public NormalAttack attack() { return attack; }

        /** 通常攻撃に固有の補正と、装備・敏捷性を反映した攻撃速度を表示する。 */
        public Map<String, Double> normalAttackValues() {
            var result = new HashMap<String, Double>();
            stats.forEach((stat, range) -> {
                if (stat.startsWith("NORMAL_ATTACK_") || "ATTACK_SPEED".equals(stat))
                    result.put(stat, range.average());
            });
            return Map.copyOf(result);
        }

        public double attackSpeed(DoubleSupplier random) { return roll("ATTACK_SPEED", random); }
        public double cooldownReduction(DoubleSupplier random) { return roll("COOLDOWN_REDUCTION", random); }
        public double degradationDelay() { return stats.get("NORMAL_ATTACK_DEGRADATION_DELAY").average(); }

        public double rollDamage(double ratio, double powerMultiplier, DoubleSupplier random) {
            return rollDamage(ratio, powerMultiplier, CombatDefense.NONE, random).damage();
        }

        /** 0以上1未満の抽選値を使い、命中・会心・防御貫通を含む通常攻撃を計算する。 */
        public DamageRoll rollDamage(double ratio, double powerMultiplier, CombatDefense target, DoubleSupplier random) {
            return rollDamage(ratio, powerMultiplier, target, 0d, Set.of("NONE"), Map.of(), random);
        }

        public DamageRoll rollDamage(double ratio, double powerMultiplier, CombatDefense target, double criticalBonus,
                                     Set<String> elements, Map<String, Double> resistances, DoubleSupplier random) {
            return rollDamage(ratio, powerMultiplier, target, criticalBonus, elements, resistances, Map.of(), random);
        }

        public DamageRoll rollDamage(double ratio, double powerMultiplier, CombatDefense target, double criticalBonus,
                                     Set<String> elements, Map<String, Double> resistances, Map<String, Double> modifiers,
                                     DoubleSupplier random) {
            return rollNormalDamage(ratio, powerMultiplier, target, criticalBonus,
                    elements, Set.of(), resistances, modifiers, random);
        }

        /** 継承の属性は通常矢の無属性基礎を置き換えず、増加分だけ加算する。 */
        public DamageRoll rollDamageWithInheritedElements(double ratio, double powerMultiplier, CombatDefense target,
                double criticalBonus, Set<String> inheritedElements, Map<String, Double> resistances,
                Map<String, Double> modifiers, DoubleSupplier random) {
            return rollNormalDamage(ratio, powerMultiplier, target, criticalBonus,
                    Set.of("NONE"), inheritedElements, resistances, modifiers, random);
        }

        private DamageRoll rollNormalDamage(double ratio, double powerMultiplier, CombatDefense target,
                double criticalBonus, Set<String> elements, Set<String> inheritedElements,
                Map<String, Double> resistances, Map<String, Double> modifiers, DoubleSupplier random) {
            if (!(ratio > 0d) || !(powerMultiplier > 0d)) return DamageRoll.NONE;
            double accuracy = roll("ACCURACY", random, modifiers);
            double chance = target.hitChance(accuracy);
            if (chance < 100d && random.getAsDouble() * 100d >= chance)
                return new DamageRoll(0, false, CombatLog.attack(attack.kind(), elements, 0, 0, 0, accuracy, target.evasion()), true);
            String kind = attack.kind().name();
            String primary = switch (attack.kind()) {
                case MELEE -> "STRENGTH";
                case RANGED -> "DEXTERITY";
                case MAGIC -> "INTELLIGENCE";
            };
            double attackPower = (roll("ATTACK", random, modifiers) + roll(kind + "_ATTACK", random, modifiers))
                    * (1d + roll(primary, random, modifiers) / 100d);
            double damage = Math.max(0d, attackPower) * ratio * powerMultiplier
                    * factor(roll("NORMAL_ATTACK_DAMAGE_INCREASE", random, modifiers));
            double criticalChance = Math.clamp(roll("CRITICAL_RATE", random, modifiers)
                    * factor(modifiers.getOrDefault("NORMAL_ATTACK_CRITICAL_RATE_RELATIVE_INCREASE", 0d)) + criticalBonus, 0d, 100d);
            boolean critical = damage > 0d && criticalChance > 0d && random.getAsDouble() * 100d < criticalChance;
            if (critical) {
                double criticalDamage = roll("CRITICAL_DAMAGE", random, modifiers);
                damage *= criticalDamage > 0d ? criticalDamage / 100d : 1.5d;
            }
            double penetration = roll("DEFENSE_PENETRATION_RATE", random, modifiers);
            double typedPenetration = roll(kind + "_DEFENSE_PENETRATION_RATE", random, modifiers);
            damage *= target.damageMultiplier(attackPower, attack.kind(), penetration, typedPenetration);
            var resistance = new java.util.ArrayList<CombatLog.Resistance>();
            double affinity = 0d;
            for (String element : elements) {
                double resist = resistanceMultiplier(element, resistances, resistance);
                affinity += factor(roll(element + "_DAMAGE_INCREASE", random, modifiers)) * resist;
            }
            affinity = elements.isEmpty() ? 1d : affinity / elements.size();
            Set<String> loggedElements = elements;
            if (!inheritedElements.isEmpty()) {
                var accounted = new java.util.LinkedHashSet<>(elements);
                for (String element : inheritedElements.stream().sorted().toList()) {
                    if ("NONE".equals(element)) continue;
                    double increase = roll(element + "_DAMAGE_INCREASE", random, modifiers);
                    if (!(increase > 0d)) continue;
                    affinity += (increase / 100d) * resistanceMultiplier(element, resistances, resistance);
                    accounted.add(element);
                }
                loggedElements = Set.copyOf(accounted);
            }
            double total = damage * affinity
                    * Math.max(0d, roll("FINAL_DAMAGE_MULTIPLIER", random, modifiers)) / 100d
                    + Math.max(0d, roll("FIXED_HEALTH_DAMAGE", random, modifiers));
            return Double.isFinite(total) && total > 0d ? new DamageRoll(total, critical,
                    CombatLog.attack(attack.kind(), loggedElements, attackPower, target.effective(attack.kind(), 0, 0),
                            target.effective(attack.kind(), penetration, typedPenetration), accuracy, target.evasion(), resistance, false), false) : DamageRoll.NONE;
        }

        private static double resistanceMultiplier(String element, Map<String, Double> resistances,
                List<CombatLog.Resistance> report) {
            double cap = resistances.getOrDefault(element + "_RESISTANCE_CAP", "NONE".equals(element) ? 50d : 75d);
            double raw = resistances.getOrDefault(element + "_RESISTANCE", 0d);
            double resist = Math.min(cap, raw);
            report.add(new CombatLog.Resistance(element, raw, resist));
            return Math.max(0d, 1d - resist / 100d);
        }

        private double roll(String stat, DoubleSupplier random, Map<String, Double> modifiers) {
            return (stats.containsKey(stat) ? roll(stat, random) : 0d) + modifiers.getOrDefault(stat, 0d);
        }

        private double roll(String stat, DoubleSupplier random) {
            return CharacterCombat.roll(stats.get(stat), random);
        }
    }
}
