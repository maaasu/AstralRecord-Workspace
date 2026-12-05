package dev.astralrecord.dev2.feature.status;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.combat.NormalAttack;
import dev.astralrecord.dev2.feature.status.EquipmentHealth.Range;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.DoubleSupplier;
import java.util.function.Function;

/** キャラクターと同じ世代のマスターで計算した、主手ごとの通常攻撃ステータス。 */
public final class CharacterCombat {
    public static final CharacterCombat EMPTY = new CharacterCombat(Map.of());

    private static final Set<String> WORN_SLOTS = Set.of("HEAD", "CHEST", "LEGS", "FEET", "ACCESSORY", "SUBWEAPON");
    private static final Set<String> STATS = Set.of(
            "ATTACK", "MELEE_ATTACK", "RANGED_ATTACK", "MAGIC_ATTACK", "STRENGTH", "DEXTERITY", "INTELLIGENCE",
            "ATTACK_SPEED", "AGILITY", "ATTACK_SPEED_RELATIVE_INCREASE",
            "COOLDOWN_REDUCTION", "COOLDOWN_REDUCTION_RELATIVE_INCREASE", "NORMAL_ATTACK_DEGRADATION_DELAY",
            "NORMAL_ATTACK_DAMAGE_INCREASE", "NONE_DAMAGE_INCREASE", "FINAL_DAMAGE_MULTIPLIER", "FIXED_HEALTH_DAMAGE",
            "ACCURACY", "ACCURACY_RELATIVE_INCREASE", "LUCK", "CRITICAL_RATE", "CRITICAL_RATE_RELATIVE_INCREASE",
            "NORMAL_ATTACK_CRITICAL_RATE_RELATIVE_INCREASE", "CRITICAL_DAMAGE", "CRITICAL_DAMAGE_RELATIVE_INCREASE");

    private final Map<Integer, Weapon> weaponsByHeldSlot;

    private CharacterCombat(Map<Integer, Weapon> weaponsByHeldSlot) {
        this.weaponsByHeldSlot = Map.copyOf(weaponsByHeldSlot);
    }

    public static CharacterCombat calculate(int mode, int level, String classId, int classLevel,
                                             Map<String, Double> classBonuses, List<JsonObject> loadout,
                                             Map<Integer, JsonObject> hotbar, Function<String, JsonObject> itemMaster) {
        if (mode != 0 || hotbar.isEmpty()) return EMPTY;

        var requirements = new EquipmentHealth.Requirements(level, classId, classLevel, 5d, classBonuses);
        var worn = new HashMap<UUID, Equipped>();
        for (JsonObject instance : loadout) {
            Equipped piece = equipped(instance, requirements, itemMaster);
            if (piece != null && WORN_SLOTS.contains(piece.slot())) worn.putIfAbsent(piece.id(), piece);
        }
        var weapons = new HashMap<Integer, Weapon>();
        for (var entry : hotbar.entrySet()) {
            int dbSlot = entry.getKey();
            if (dbSlot < 1 || dbSlot > 9) continue;
            Equipped main = equipped(entry.getValue(), requirements, itemMaster);
            if (main == null || !"WEAPON".equals(main.slot())) continue;
            NormalAttack attack = NormalAttack.fromTag(EquipmentHealth.text(main.definition(), "tag"));
            if (attack == null) continue;

            boolean twoHanded = "TWO".equalsIgnoreCase(EquipmentHealth.text(main.definition(), "handType").strip());
            var bonuses = new HashMap<>(main.bonus());
            for (Equipped piece : worn.values()) {
                if (main.id().equals(piece.id()) || twoHanded && "SUBWEAPON".equals(piece.slot())) continue;
                piece.bonus().forEach((stat, value) -> bonuses.merge(stat, value, Range::plus));
            }
            weapons.put(dbSlot - 1, new Weapon(main.id(), attack, stats(classBonuses, bonuses)));
        }
        return weapons.isEmpty() ? EMPTY : new CharacterCombat(weapons);
    }

    /** Minestomの選択中ホットバー枠は0から8。 */
    public Weapon weapon(int heldSlot) {
        return weaponsByHeldSlot.get(heldSlot);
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

    private static Map<String, Range> stats(Map<String, Double> classes, Map<String, Range> equipment) {
        var values = new HashMap<String, Range>();
        for (String stat : STATS) {
            double base = switch (stat) {
                case "ATTACK" -> 8d;
                case "STRENGTH", "DEXTERITY", "INTELLIGENCE", "AGILITY", "LUCK", "CRITICAL_RATE" -> 5d;
                case "ACCURACY" -> 95d;
                case "ATTACK_SPEED", "FINAL_DAMAGE_MULTIPLIER" -> 100d;
                case "CRITICAL_DAMAGE" -> 150d;
                default -> 0d;
            } + classes.getOrDefault(stat, 0d);
            values.put(stat, new Range(base, base).plus(equipment.getOrDefault(stat, Range.ZERO)));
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

        public double attackSpeed(DoubleSupplier random) { return roll("ATTACK_SPEED", random); }
        public double cooldownReduction(DoubleSupplier random) { return roll("COOLDOWN_REDUCTION", random); }
        public double degradationDelay() { return stats.get("NORMAL_ATTACK_DEGRADATION_DELAY").average(); }

        /** 0以上1未満の抽選値を使い、通常の敵への命中・会心・ステータス範囲を解決する。 */
        public double rollDamage(double ratio, double powerMultiplier, DoubleSupplier random) {
            if (!(ratio > 0d) || !(powerMultiplier > 0d)) return 0d;
            double accuracy = Math.clamp(roll("ACCURACY", random), 1d, 100d);
            if (accuracy < 100d && random.getAsDouble() * 100d >= accuracy) return 0d;
            String typed = switch (attack.kind()) {
                case MELEE -> "MELEE_ATTACK";
                case RANGED -> "RANGED_ATTACK";
                case MAGIC -> "MAGIC_ATTACK";
            };
            String primary = switch (attack.kind()) {
                case MELEE -> "STRENGTH";
                case RANGED -> "DEXTERITY";
                case MAGIC -> "INTELLIGENCE";
            };
            double attackPower = (roll("ATTACK", random) + roll(typed, random)) * (1d + roll(primary, random) / 100d);
            double damage = Math.max(0d, attackPower) * ratio * powerMultiplier
                    * factor(roll("NORMAL_ATTACK_DAMAGE_INCREASE", random));
            double criticalChance = Math.clamp(roll("CRITICAL_RATE", random), 0d, 100d);
            if (damage > 0d && criticalChance > 0d && random.getAsDouble() * 100d < criticalChance) {
                double critical = roll("CRITICAL_DAMAGE", random);
                damage *= critical > 0d ? critical / 100d : 1.5d;
            }
            double total = damage * factor(roll("NONE_DAMAGE_INCREASE", random))
                    * Math.max(0d, roll("FINAL_DAMAGE_MULTIPLIER", random)) / 100d
                    + Math.max(0d, roll("FIXED_HEALTH_DAMAGE", random));
            return Double.isFinite(total) ? total : 0d;
        }

        private double roll(String stat, DoubleSupplier random) {
            Range range = stats.get(stat);
            return range.min() == range.max() ? range.min() : Math.clamp(
                    Math.fma(range.max() - range.min(), random.getAsDouble(), range.min()), range.min(), range.max());
        }
    }
}
