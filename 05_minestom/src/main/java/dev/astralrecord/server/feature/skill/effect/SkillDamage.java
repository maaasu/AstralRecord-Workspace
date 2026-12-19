package dev.astralrecord.server.feature.skill.effect;

import dev.astralrecord.server.feature.combat.CombatLog;
import dev.astralrecord.server.feature.combat.dummy.TrainingDummies;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;
import dev.astralrecord.server.feature.mob.CombatMob;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.damage.Damage;

public final class SkillDamage {
    private static final double DEFENSE_EXPONENT = Math.log(0.5) / Math.log(0.6);

    private SkillDamage() {}

    public enum Attack {
        MELEE("STRENGTH"), RANGED("DEXTERITY"), MAGIC("INTELLIGENCE");

        public final String primary;

        Attack(String primary) {
            this.primary = primary;
        }
    }

    public enum Element { NONE, FIRE, ICE, LIGHTNING, LIGHT, DARK, WIND, EARTH, WATER }

    public record Hit(boolean damaged, boolean critical, boolean killed, boolean evaded,
               float applied, float shieldDamage, double finalDamage, boolean superCritical) {
        public Hit(boolean damaged, boolean critical, boolean killed, boolean evaded,
                   float applied, float shieldDamage, double finalDamage) {
            this(damaged, critical, killed, evaded, applied, shieldDamage, finalDamage, false);
        }

        public static final Hit MISSED = new Hit(false, false, false, true, 0f, 0f, 0d, false);
        public static final Hit BLOCKED = new Hit(false, false, false, false, 0f, 0f, 0d, false);
    }

    public record Calculation(double amount, boolean critical, boolean evaded, CombatLog log) {
        private static final Calculation NO_DAMAGE = new Calculation(0, false, false, CombatLog.UNKNOWN);
    }

    public static Hit hit(SkillTargeting targeting, Player player, LivingEntity target, Map<String, Double> stats,
                   Attack attack, Element element, double ratio) {
        return hit(targeting, player, target, stats, attack, Map.of(element, ratio));
    }

    public static Hit hit(SkillTargeting targeting, Player player, LivingEntity target, Map<String, Double> stats,
                   Attack attack, Map<Element, Double> ratios) {
        Map<String, Double> defense = target.getTag(SkillEffects.TARGET_STATS);
        return hit(targeting, player, target, stats, attack, ratios, defense == null ? Map.of() : defense);
    }

    public static Hit hit(SkillTargeting targeting, Player player, LivingEntity target, Map<String, Double> stats,
                   Attack attack, Map<Element, Double> ratios, Map<String, Double> defense) {
        return hit(targeting, player, target, stats, attack, ratios, defense, 0d, 0d);
    }

    public static Hit hit(SkillTargeting targeting, Player player, LivingEntity target, Map<String, Double> stats,
                   Attack attack, Map<Element, Double> ratios, Map<String, Double> defense,
                   double defensePenetration, double bonusCritRate) {
        return hit(targeting, player, target, stats, attack, ratios, defense, defensePenetration, bonusCritRate,
                1.0d, 0.0d, false);
    }

    public static Hit hit(SkillTargeting targeting, Player player, LivingEntity target, Map<String, Double> stats,
                   Attack attack, Map<Element, Double> ratios, Map<String, Double> defense,
                   double defensePenetration, double bonusCritRate,
                   double shieldDamageMultiplier, double maxHealthDamageRatio, boolean guaranteedCrit) {
        return hit(targeting, player, target, stats, attack, ratios, defense, defensePenetration, bonusCritRate,
                shieldDamageMultiplier, maxHealthDamageRatio, guaranteedCrit, null);
    }

    public static Hit hit(SkillTargeting targeting, Player player, LivingEntity target, Map<String, Double> stats,
                   Attack attack, Map<Element, Double> ratios, Map<String, Double> defense,
                   double defensePenetration, double bonusCritRate,
                   double shieldDamageMultiplier, double maxHealthDamageRatio, boolean guaranteedCrit,
                   TrainingDummies dummies) {
        return hit(targeting, player, target, stats, attack, ratios, defense, defensePenetration, bonusCritRate,
                shieldDamageMultiplier, maxHealthDamageRatio, guaranteedCrit, 0.0d, dummies);
    }

    public static Hit hit(SkillTargeting targeting, Player player, LivingEntity target, Map<String, Double> stats,
                   Attack attack, Map<Element, Double> ratios, Map<String, Double> defense,
                   double defensePenetration, double bonusCritRate,
                   double shieldDamageMultiplier, double maxHealthDamageRatio, boolean guaranteedCrit,
                   double bonusSuperCritRate, TrainingDummies dummies) {
        if (!targeting.canHit(player.getInstance(), target)) return Hit.MISSED;
        double mitigation = 1d - Math.clamp(defensePenetration, 0d, 1d);
        double clampedShieldMult = Double.isFinite(shieldDamageMultiplier) && shieldDamageMultiplier > 0d
                ? Math.clamp(shieldDamageMultiplier, 0.05d, 10.0d) : 1.0d;
        double clampedMaxHpRatio = Double.isFinite(maxHealthDamageRatio)
                ? Math.clamp(maxHealthDamageRatio, 0.0d, 1.0d) : 0.0d;
        Map<String, Double> effectiveStats = stats;
        if (Math.abs(bonusCritRate) > 1.0e-6 || Math.abs(bonusSuperCritRate) > 1.0e-6 || guaranteedCrit) {
            var copy = new java.util.HashMap<>(stats);
            if (guaranteedCrit) {
                copy.put("CRITICAL_RATE", 1000d);
                copy.put("ACCURACY", Math.max(1000d, value(stats, "ACCURACY", 95d)));
            } else if (Math.abs(bonusCritRate) > 1.0e-6) {
                copy.put("CRITICAL_RATE", value(stats, "CRITICAL_RATE", 5d) + bonusCritRate);
            }
            if (Math.abs(bonusSuperCritRate) > 1.0e-6) {
                copy.put("SUPER_CRITICAL_RATE", value(stats, "SUPER_CRITICAL_RATE", 0d) + bonusSuperCritRate);
            }
            effectiveStats = copy;
        }
        var calculated = calculate(effectiveStats, SkillBuffs.values(target, defense), attack, ratios,
                mitigation, () -> ThreadLocalRandom.current().nextDouble(100));
        if (calculated.evaded) {
            calculated.log.miss(player, true);
            return Hit.MISSED;
        }
        var dummyVitals = dummies == null ? null : dummies.vitals(target);
        double targetMaxHp = dummyVitals != null
                ? dummyVitals.maximum()
                : target instanceof CombatMob mob
                        ? mob.maximumHealth()
                        : target.getAttributeValue(net.minestom.server.entity.attribute.Attribute.MAX_HEALTH);
        double bonusMaxHpDamage = clampedMaxHpRatio > 0d && targetMaxHp > 0d ? targetMaxHp * clampedMaxHpRatio : 0d;
        double damage = (calculated.amount + bonusMaxHpDamage) * SkillConditions.damageMultiplier(player);
        if (damage <= 0) return Hit.BLOCKED;
        if (dummyVitals != null) {
            var hitResult = dummies.hit(target, damage);
            float applied = hitResult.applied();
            if (applied <= 0f && hitResult.finalDamage() <= 0d) return Hit.BLOCKED;
            var after = dummies.vitals(target);
            double currentAfter = after == null ? dummyVitals.current() : after.current();
            if (applied > 0f) {
                calculated.log.hit(player, true, applied, 0f, calculated.critical,
                        dummyVitals.current(), currentAfter, dummyVitals.maximum());
            }
            return new Hit(true, calculated.critical || calculated.log.superCritical(), false, false,
                    applied, 0f, hitResult.finalDamage(), calculated.log.superCritical());
        }
        boolean shieldConsumed = false;
        float shieldDamage = 0f;
        if (target instanceof CombatMob mob) {
            var split = mob.absorbShield(damage, value(stats, "SHIELD_DAMAGE_MULTIPLIER", 1d) * clampedShieldMult);
            damage = split.health();
            shieldConsumed = split.shield() > 0d;
            shieldDamage = (float) split.shield();
            if (damage <= 0) {
                calculated.log.hit(player, true, 0, shieldDamage, calculated.critical, mob.currentHealth(), mob.currentHealth(), mob.maximumHealth());
                return new Hit(true, calculated.critical || calculated.log.superCritical(), false, false,
                        0f, shieldDamage, 0d, calculated.log.superCritical());
            }
        }
        float healthBefore = target instanceof CombatMob mob ? mob.currentHealth() : target.getHealth();
        var impact = Damage.fromPlayer(player, (float) Math.min(damage, Float.MAX_VALUE));
        if (!target.damage(impact)) return Hit.MISSED;
        double finalDamage = 0d;
        if (!shieldConsumed)
            finalDamage = target instanceof CombatMob mob ? mob.toCombatHealth(impact.getAmount()) : impact.getAmount();
        float applied = healthBefore - Math.max(0f, target instanceof CombatMob mob ? mob.currentHealth() : target.getHealth());
        if (applied > 0 || shieldDamage > 0)
            calculated.log.hit(player, true, applied, shieldDamage, calculated.critical, healthBefore, CombatLog.health(target), CombatLog.maximum(target));
        return applied > 0 || shieldDamage > 0
                ? new Hit(true, calculated.critical || calculated.log.superCritical(), target.isDead(), false,
                        applied, shieldDamage, finalDamage, calculated.log.superCritical()) : Hit.BLOCKED;
    }

    public static Calculation calculate(Map<String, Double> stats, Map<String, Double> defense, Attack attack,
                                 Element element, double ratio, double defenseMultiplier, DoubleSupplier roll) {
        return calculate(stats, defense, attack, Map.of(element, ratio), defenseMultiplier, roll);
    }

    public static Calculation calculate(Map<String, Double> stats, Map<String, Double> defense, Attack attack,
                                 Map<Element, Double> ratios, double defenseMultiplier, DoubleSupplier roll) {
        if (ratios.isEmpty()) return Calculation.NO_DAMAGE;
        double accuracy = Math.max(0, value(stats, "ACCURACY", 95));
        double evasion = Math.max(0, value(defense, "EVASION", 0));
        double hitChance = Math.clamp(accuracy - evasion, 1, 100);
        if (hitChance < 100 && roll.getAsDouble() >= hitChance)
            return new Calculation(0, false, true, CombatLog.attack(attack, ratios.keySet(), 0, 0, 0, accuracy, evasion));

        double power = attackPower(stats, attack);
        double damage = power * increase(stats, "SKILL_DAMAGE_INCREASE");
        double criticalChance = value(stats, "CRITICAL_RATE", 5)
                * increase(stats, "SKILL_CRITICAL_RATE_RELATIVE_INCREASE");
        boolean critical = criticalChance > 0 && roll.getAsDouble() < criticalChance;
        if (critical) {
            damage *= criticalMultiplier(stats, "CRITICAL_DAMAGE", 150);
        }
        double superCriticalChance = value(stats, "SUPER_CRITICAL_RATE", 0);
        boolean superCritical = superCriticalChance > 0 && roll.getAsDouble() < superCriticalChance;
        if (superCritical) {
            damage *= 1 + criticalMultiplier(stats, "SUPER_CRITICAL_DAMAGE", 30);
        }

        double armor = (defenseValue(stats, defense, "DEFENSE")
                + defenseValue(stats, defense, attack + "_DEFENSE")) * defenseMultiplier;
        double afterDefense = power > 0 ? Math.pow(Math.max(0, 1 - armor / (2.5 * power)), DEFENSE_EXPONENT) : 0;
        var resistances = new java.util.ArrayList<CombatLog.Resistance>();
        double elementalRatio = 0d;
        for (var entry : ratios.entrySet()) {
            Element element = entry.getKey();
            double resistance = Math.min(value(defense, element + "_RESISTANCE", 0),
                    value(defense, element + "_RESISTANCE_CAP", element == Element.NONE ? 50 : 75));
            double penetration = element == Element.NONE ? 0 : value(stats, element + "_PENETRATION", 0);
            resistances.add(new CombatLog.Resistance(element.name(), value(defense, element + "_RESISTANCE", 0), resistance - penetration));
            double modifier = increase(stats, element + "_DAMAGE_INCREASE")
                    * Math.max(0, 1 - (resistance - penetration) / 100);
            elementalRatio += Math.max(0, entry.getValue()) * modifier;
        }
        double finalMultiplier = Math.max(0, value(stats, "FINAL_DAMAGE_MULTIPLIER", 100)) / 100;
        double incomingMultiplier = 1 - Math.clamp(value(defense, "DAMAGE_REDUCTION_RATE", 0), 0, 100) / 100;
        double result = damage * afterDefense * elementalRatio
                * finalMultiplier * incomingMultiplier + Math.max(0, value(stats, "FIXED_HEALTH_DAMAGE", 0));
        return Double.isFinite(result) && result > 0
                ? new Calculation(result, critical, false, CombatLog.attack(attack, ratios.keySet(), power,
                        value(defense, "DEFENSE", 0) + value(defense, attack + "_DEFENSE", 0), armor, accuracy, evasion, resistances, superCritical)) : Calculation.NO_DAMAGE;
    }

    private static double defenseValue(Map<String, Double> attacker, Map<String, Double> victim, String key) {
        double penetration = Math.clamp(value(attacker, key + "_PENETRATION_RATE", 0), 0, 100);
        return Math.max(0, value(victim, key, 0)) * (1 - penetration / 100);
    }

    public static double attackPower(Map<String, Double> stats, Attack attack) {
        return Math.max(0, (value(stats, "ATTACK", 8) + value(stats, attack + "_ATTACK", 0))
                * (1 + value(stats, attack.primary, 5) / 100));
    }

    private static double criticalMultiplier(Map<String, Double> stats, String key, double fallback) {
        double percent = value(stats, key, fallback);
        return (percent > 0 ? percent : fallback) / 100;
    }

    private static double increase(Map<String, Double> stats, String key) {
        return Math.max(0, 1 + value(stats, key, 0) / 100);
    }

    public static double value(Map<String, Double> stats, String key, double fallback) {
        double stat = stats.getOrDefault(key, fallback);
        return Double.isFinite(stat) ? stat : fallback;
    }
}
