package dev.astralrecord.dev2.feature.skill.effect;

import dev.astralrecord.dev2.feature.combat.CombatLog;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import net.kyori.adventure.key.Key;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.attribute.AttributeModifier;
import net.minestom.server.entity.attribute.AttributeOperation;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.instance.Instance;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.TaskSchedule;

/** スキルの状態異常を対象のインスタンスと存命期間に結び付ける。 */
public final class SkillConditions {
    public enum Type {
        BURNING(100, 0.20), FROZEN(40, 0), CHILLED(100, 0), SHOCKED(100, 0.10),
        POISON(120, 0.16), BLINDNESS(100, 0), WEAKNESS(100, 0), HEALING_INHIBITION(100, 0);

        private final int duration;
        private final double coefficient;

        Type(int duration, double coefficient) {
            this.duration = duration;
            this.coefficient = coefficient;
        }

        private String statusKey() { return this == POISON ? "POISONED" : name(); }
    }

    private static final Tag<TargetState> STATE = Tag.Transient("astralrecord.skill.conditions");
    private static final Key MOVEMENT = Key.key("astralrecord", "condition_movement");

    private static final class TargetState {
        final Instance world;
        final Map<Type, Condition> conditions = new EnumMap<>(Type.class);
        double speed = 1d;
        double slow = 1d;
        long slowUntil;
        long boundUntil;

        TargetState(Instance world) { this.world = world; }
    }

    @FunctionalInterface
    interface DamageListener {
        void hit(LivingEntity target, float applied, double finalDamage);
    }

    private record Condition(LivingEntity source, long end, long nextDamage, long nextControl, long controlEnd,
                             double power, BooleanSupplier active, DamageListener onDamage) {}

    private SkillConditions() {}

    static boolean apply(Player source, LivingEntity target, Type type, double chance, long duration, double strength,
                         SkillDamage.Attack attack, Map<String, Double> sourceStats, Map<String, Double> targetStats,
                         BooleanSupplier active, DamageListener onDamage) {
        return applyFrom(source, target, type, chance, duration, strength, attack, sourceStats, targetStats, active, onDamage);
    }

    public static boolean applyMobWeakness(CombatMob source, Player target, double chance, long duration,
                                            Map<String, Double> sourceStats, Map<String, Double> targetStats) {
        return applyFrom(source, target, Type.WEAKNESS, chance, duration, 1.0d, null, sourceStats, targetStats,
                () -> true, (ignored, applied, finalDamage) -> {});
    }

    private static boolean applyFrom(LivingEntity source, LivingEntity target, Type type, double chance, long duration,
                                     double strength, SkillDamage.Attack attack, Map<String, Double> sourceStats,
                                     Map<String, Double> targetStats, BooleanSupplier active, DamageListener onDamage) {
        Instance world = target.getInstance();
        if (world == null || !aliveIn(target, world) || source.getInstance() != world || !active.getAsBoolean()) return false;
        String status = type.statusKey();
        double rate = chance * (1d + value(sourceStats, status + "_APPLY_CHANCE") / 100d)
                * (1d - value(targetStats, status + "_RESISTANCE") / 100d);
        if (!Double.isFinite(rate) || ThreadLocalRandom.current().nextDouble(100) >= rate) return false;
        long base = duration > 0 ? duration : type.duration;
        long length = Math.round(base * (1d + Math.max(0, value(sourceStats, "CONDITION_DURATION_INCREASE")) / 100d));
        if (length <= 0) return false;

        long now = target.getAliveTicks();
        var state = activeState(target, world);
        synchronized (state) {
            double power = dotPower(type, strength, attack, sourceStats, targetStats);
            var old = state.conditions.get(type);
            long end = now + Math.min(length, Long.MAX_VALUE - now);
            if (old == null) {
                long nextControl = type == Type.SHOCKED ? now + nextShockInterval() : Long.MAX_VALUE;
                state.conditions.put(type, new Condition(source, end, now + 20, nextControl, 0, power, active, onDamage));
            } else if (power > old.power() || !old.active().getAsBoolean()) {
                state.conditions.put(type, new Condition(source, Math.max(end, old.end()), old.nextDamage(),
                        old.nextControl(), old.controlEnd(), power, active, onDamage));
            } else {
                state.conditions.put(type, new Condition(old.source(), Math.max(end, old.end()), old.nextDamage(),
                        old.nextControl(), old.controlEnd(), old.power(), old.active(), old.onDamage()));
            }
            movement(target, state, now);
        }
        return true;
    }

    private static double dotPower(Type type, double strength, SkillDamage.Attack attack, Map<String, Double> source,
                                   Map<String, Double> target) {
        if (type.coefficient == 0) return 0d;
        double power = type == Type.POISON ? value(source, "SUPPORT_POWER") : SkillDamage.attackPower(source, attack);
        double coefficient = strength > 0 ? Math.min(strength, type.coefficient) : type.coefficient;
        String status = type.statusKey() + "_DAMAGE_";
        return Math.max(0d, power * coefficient)
                * Math.max(0d, 1d + value(source, status + "INCREASE") / 100d)
                * Math.max(0d, 1d - (value(target, status + "RESISTANCE") - value(source, status + "PENETRATION")) / 100d);
    }

    private static TaskSchedule tick(LivingEntity target, TargetState state) {
        if (target.getTag(STATE) != state) return TaskSchedule.stop();
        if (!aliveIn(target, state.world)) {
            clear(target);
            return TaskSchedule.stop();
        }
        synchronized (state) {
            long now = target.getAliveTicks();
            var entries = state.conditions.entrySet().iterator();
            while (entries.hasNext()) {
                var entry = entries.next();
                var current = entry.getValue();
                if (now >= current.end() || !current.active().getAsBoolean()) {
                    entries.remove();
                    continue;
                }
                long damageAt = current.nextDamage();
                long controlAt = current.nextControl();
                long controlEnd = current.controlEnd();
                if (current.power() > 0d && current.source() instanceof Player source && now >= damageAt) {
                    var damage = Damage.fromPlayer(source, (float) Math.min(current.power(), Float.MAX_VALUE));
                    double before = CombatLog.health(target);
                    if (target.damage(damage)) {
                        double after = CombatLog.health(target);
                        double applied = before - after;
                        if (applied > 0) {
                            CombatLog.UNKNOWN.hit(source, true, applied, false, before, after, CombatLog.maximum(target));
                            double finalDamage = target instanceof CombatMob mob
                                    ? mob.toCombatHealth(damage.getAmount()) : damage.getAmount();
                            current.onDamage().hit(target, (float) applied, finalDamage);
                        }
                    }
                    damageAt = now + 20;
                }
                if (now >= controlAt) {
                    controlEnd = now + 6;
                    controlAt = now + nextShockInterval();
                }
                if (damageAt != current.nextDamage() || controlAt != current.nextControl()) {
                    entry.setValue(new Condition(current.source(), current.end(), damageAt, controlAt,
                            controlEnd, current.power(), current.active(), current.onDamage()));
                }
            }
            if (state.conditions.isEmpty() && now >= state.slowUntil && now >= state.boundUntil) {
                clear(target);
                return TaskSchedule.stop();
            }
            movement(target, state, now);
        }
        return TaskSchedule.tick(1);
    }

    private static boolean aliveIn(LivingEntity entity, Instance world) {
        return entity.getInstance() == world && entity.isActive() && !entity.isRemoved() && !entity.isDead();
    }

    private static int nextShockInterval() { return ThreadLocalRandom.current().nextInt(16, 33); }

    private static double value(Map<String, Double> stats, String key) { return SkillDamage.value(stats, key, 0); }

    private static TargetState state(LivingEntity target) {
        var state = target.getTag(STATE);
        return state != null && target.getInstance() == state.world ? state : null;
    }

    private static TargetState activeState(LivingEntity target, Instance world) {
        var existing = state(target);
        if (existing != null) return existing;
        var state = new TargetState(world);
        target.setTag(STATE, state);
        target.scheduler().scheduleTask(() -> tick(target, state), TaskSchedule.tick(1));
        return state;
    }

    static void slow(LivingEntity target, double amount, long duration) {
        Instance world = target.getInstance();
        if (world == null || !aliveIn(target, world) || !Double.isFinite(amount) || amount <= 0d || duration <= 0) return;
        var stats = target.getTag(SkillEffects.TARGET_STATS);
        double base = stats == null ? 100d : SkillDamage.value(stats, "MOVEMENT_SPEED", 100d);
        if (base <= 0) return;
        var state = activeState(target, world);
        synchronized (state) {
            long now = target.getAliveTicks();
            double slow = Math.max(0, (base - amount) / base);
            state.slow = now >= state.slowUntil ? slow : Math.min(state.slow, slow);
            state.slowUntil = Math.max(state.slowUntil, now + Math.min(duration, Long.MAX_VALUE - now));
            movement(target, state, now);
        }
    }

    static boolean bind(LivingEntity target, long duration) {
        var world = target.getInstance();
        if (world == null || duration <= 0 || !aliveIn(target, world)) return false;
        var state = activeState(target, world);
        synchronized (state) {
            long now = target.getAliveTicks();
            state.boundUntil = Math.max(state.boundUntil, now + Math.min(duration, Long.MAX_VALUE - now));
            movement(target, state, now);
        }
        return true;
    }

    public static boolean bound(LivingEntity target) {
        var state = state(target);
        if (state == null) return false;
        synchronized (state) { return target.getAliveTicks() < state.boundUntil; }
    }

    public static boolean has(LivingEntity target, Type type) {
        var state = state(target);
        if (state == null) return type == Type.SHOCKED && Boolean.TRUE.equals(target.getTag(SkillEffects.SHOCKED));
        synchronized (state) {
            var entry = state.conditions.get(type);
            return entry != null && target.getAliveTicks() < entry.end() && entry.active().getAsBoolean();
        }
    }

    public static boolean hasAny(LivingEntity target) {
        for (Type type : Type.values()) if (has(target, type)) return true;
        return false;
    }

    public static boolean movementBlocked(LivingEntity target) {
        if (Boolean.TRUE.equals(target.getTag(SkillEffects.MOVEMENT_BLOCKED)) || has(target, Type.FROZEN)) return true;
        var state = state(target);
        if (state == null) return false;
        synchronized (state) {
            var shock = state.conditions.get(Type.SHOCKED);
            return state.boundUntil > target.getAliveTicks()
                    || shock != null && shock.controlEnd() > target.getAliveTicks() && shock.active().getAsBoolean();
        }
    }

    public static double castTimeMultiplier(LivingEntity target) { return has(target, Type.CHILLED) ? 2d : 1d; }

    public static double damageMultiplier(LivingEntity actor) { return has(actor, Type.WEAKNESS) ? 0.5d : 1d; }

    public static boolean healingBlocked(LivingEntity target) {
        return Boolean.TRUE.equals(target.getTag(SkillEffects.HEALING_BLOCKED)) || has(target, Type.HEALING_INHIBITION);
    }

    public static boolean remove(LivingEntity target, Type type) {
        var state = state(target);
        if (state == null) return false;
        synchronized (state) {
            if (state.conditions.remove(type) == null) return false;
            movement(target, state, target.getAliveTicks());
            return true;
        }
    }

    public static void clear(LivingEntity target) {
        var state = target.getTag(STATE);
        if (state == null) return;
        synchronized (state) {
            target.removeTag(STATE);
            target.getAttribute(Attribute.MOVEMENT_SPEED).removeModifier(MOVEMENT);
        }
    }

    private static void movement(LivingEntity target, TargetState state, long now) {
        var shock = state.conditions.get(Type.SHOCKED);
        boolean stopped = state.boundUntil > now || state.conditions.containsKey(Type.FROZEN)
                || shock != null && shock.controlEnd() > now;
        double speed = stopped ? 0d : state.conditions.containsKey(Type.CHILLED) ? 0.5d : 1d;
        if (state.slowUntil > now) speed = Math.min(speed, state.slow);
        if (stopped) target.setVelocity(Vec.ZERO);
        if (speed == state.speed) return;
        state.speed = speed;
        var attribute = target.getAttribute(Attribute.MOVEMENT_SPEED);
        attribute.removeModifier(MOVEMENT);
        if (speed < 1) attribute.addModifier(new AttributeModifier(MOVEMENT, speed - 1, AttributeOperation.ADD_MULTIPLIED_TOTAL));
    }
}
