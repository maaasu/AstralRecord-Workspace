package dev.astralrecord.server.feature.skill.effect;

import dev.astralrecord.server.feature.combat.CombatLog;
import dev.astralrecord.server.feature.mob.CombatMob;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleConsumer;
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
        public final Instance world;
        public final Map<Type, Condition> conditions = new EnumMap<>(Type.class);
        public final MobConditionVisuals.State visuals = new MobConditionVisuals.State();
        public double speed = 1d;
        public double slow = 1d;
        public long slowUntil;
        public long boundUntil;
        public long stunUntil;
        public long silenceUntil;
        public long nextVisualTick;

        public TargetState(Instance world) { this.world = world; }
    }

    @FunctionalInterface
    public interface DamageListener {
        void hit(LivingEntity target, float applied, double finalDamage);
    }

    private record Condition(LivingEntity source, long end, long nextDamage, long nextControl, long controlEnd,
                             double power, BooleanSupplier active, DamageListener onDamage, DoubleConsumer customDamage) {}

    public enum DurationPolicy { STANDARD, FROST_BALL }

    private SkillConditions() {}

    public static boolean apply(Player source, LivingEntity target, Type type, double chance, long duration, double strength,
                         SkillDamage.Attack attack, Map<String, Double> sourceStats, Map<String, Double> targetStats,
                         BooleanSupplier active, DamageListener onDamage) {
        return apply(source, target, type, chance, duration, strength, attack, sourceStats, targetStats, active, onDamage,
                DurationPolicy.STANDARD);
    }

    public static boolean apply(Player source, LivingEntity target, Type type, double chance, long duration, double strength,
                         SkillDamage.Attack attack, Map<String, Double> sourceStats, Map<String, Double> targetStats,
                         BooleanSupplier active, DamageListener onDamage, DurationPolicy durationPolicy) {
        return apply(source, target, type, chance, duration, strength, attack, sourceStats, targetStats, active, onDamage,
                null, durationPolicy);
    }

    public static boolean apply(Player source, LivingEntity target, Type type, double chance, long duration, double strength,
                         SkillDamage.Attack attack, Map<String, Double> sourceStats, Map<String, Double> targetStats,
                         BooleanSupplier active, DamageListener onDamage, DoubleConsumer customDamage,
                         DurationPolicy durationPolicy) {
        return applyFrom(source, target, type, chance, duration, strength, attack, sourceStats, targetStats, active, onDamage,
                customDamage, durationPolicy);
    }

    /** Physical web only inflicts weakness after a confirmed hit. */
    public static boolean applyMobWeakness(CombatMob source, Player target, double chance, long duration,
                                           Map<String, Double> sourceStats, Map<String, Double> targetStats) {
        return applyFrom(source, target, Type.WEAKNESS, chance, duration, 1.0d, null, sourceStats, targetStats,
                () -> true, (ignored, applied, finalDamage) -> {}, null);
    }

    /** Applies a magic condition after the caller confirms an effective hostile mob hit. */
    public static boolean applyMobMagic(CombatMob source, Player target, Type type, double chance, long duration,
                                        Map<String, Double> targetStats) {
        if (target.getInstance() == null || !aliveIn(source, target.getInstance())
                || !CombatMob.canReceiveFieldSpell(target)) return false;
        var world = target.getInstance();
        // Already inflicted conditions belong to this target and expire normally after the caster dies.
        return applyFrom(source, target, type, chance, duration, 0, SkillDamage.Attack.MAGIC,
                source.skillStats(), targetStats,
                () -> target.getInstance() == world && CombatMob.canReceiveFieldSpell(target),
                (victim, applied, finalDamage) -> dev.astralrecord.server.feature.account.history.PlayerActivityEvents.mobHit(
                        target, source.mobId(), source.historyName(), applied, target.isDead() || target.getHealth() <= 0), null);
    }

    /** Applies an already accepted preview pet hit without touching the native health of its visual entity. */
    public static boolean applyPreviewPetMagic(CombatMob source, LivingEntity target, Type type,
                                                double chance, long duration, DoubleConsumer damage) {
        var world = target.getInstance();
        if (world == null || !world.getTag(CombatMob.PREVIEW_PET_WORLD) || source.inChallenge() || !aliveIn(source, world)
                || (type != Type.FROZEN && type != Type.BURNING) || target instanceof Player || damage == null)
            return false;
        var binding = target.getTag(CombatMob.PREVIEW_PET_TARGET);
        var owner = binding == null ? null : binding.owner();
        if (owner == null || owner.getInstance() != world || !CombatMob.canReceiveFieldSpell(owner)) return false;
        return applyFrom(source, target, type, chance, duration, 0, SkillDamage.Attack.MAGIC,
                source.skillStats(), Map.of(),
                () -> world.getTag(CombatMob.PREVIEW_PET_WORLD) && target.getInstance() == world
                        && target.getTag(CombatMob.PREVIEW_PET_TARGET) == binding
                        && binding.owner() == owner && owner.getInstance() == world && CombatMob.canReceiveFieldSpell(owner),
                null, damage);
    }

    private static boolean applyFrom(LivingEntity source, LivingEntity target, Type type, double chance, long duration,
                                     double strength, SkillDamage.Attack attack, Map<String, Double> sourceStats,
                                     Map<String, Double> targetStats, BooleanSupplier active, DamageListener onDamage,
                                     DoubleConsumer customDamage) {
        return applyFrom(source, target, type, chance, duration, strength, attack, sourceStats, targetStats, active, onDamage,
                customDamage, DurationPolicy.STANDARD);
    }

    private static boolean applyFrom(LivingEntity source, LivingEntity target, Type type, double chance, long duration,
                                     double strength, SkillDamage.Attack attack, Map<String, Double> sourceStats,
                                     Map<String, Double> targetStats, BooleanSupplier active, DamageListener onDamage,
                                     DoubleConsumer customDamage, DurationPolicy durationPolicy) {
        Instance world = target.getInstance();
        if (world == null || !aliveIn(target, world) || source.getInstance() != world || !active.getAsBoolean()) return false;
        String status = type.statusKey();
        double rate = chance * (1d + value(sourceStats, status + "_APPLY_CHANCE") / 100d)
                * (1d - value(targetStats, status + "_RESISTANCE") / 100d);
        if (!Double.isFinite(rate) || ThreadLocalRandom.current().nextDouble(100) >= rate) return false;
        long base = duration > 0 ? duration : type.duration;
        long length = Math.round(base * (1d + Math.max(0, value(sourceStats, "CONDITION_DURATION_INCREASE")) / 100d));
        // Paper と同じ順序で丸め、0 に縮んだ場合はデフォルトへ戻さず不成立にする。
        if (durationPolicy == DurationPolicy.FROST_BALL && type == Type.FROZEN && target instanceof CombatMob mob
                && "BOSS".equalsIgnoreCase(mob.mobCategory().trim())) length = Math.round(length * 0.25d);
        if (length <= 0) return false;

        long now = target.getAliveTicks();
        var state = activeState(target, world);
        MobConditionVisuals.Snapshot visualSnapshot;
        synchronized (state) {
            double power = dotPower(type, strength, attack, sourceStats, targetStats);
            var old = state.conditions.get(type);
            long end = now + Math.min(length, Long.MAX_VALUE - now);
            if (old == null) {
                long nextControl = type == Type.SHOCKED ? now + nextShockInterval() : Long.MAX_VALUE;
                state.conditions.put(type, new Condition(source, end, now + 20, nextControl, 0, power, active, onDamage, customDamage));
            } else if (power > old.power() || !old.active().getAsBoolean()) {
                state.conditions.put(type, new Condition(source, Math.max(end, old.end()), old.nextDamage(),
                        old.nextControl(), old.controlEnd(), power, active, onDamage, customDamage));
            } else {
                state.conditions.put(type, new Condition(old.source(), Math.max(end, old.end()), old.nextDamage(),
                        old.nextControl(), old.controlEnd(), old.power(), old.active(), old.onDamage(), old.customDamage()));
            }
            movement(target, state, now);
            state.nextVisualTick = now + MobConditionVisuals.INTERVAL_TICKS;
            visualSnapshot = snapshot(state, now);
        }
        MobConditionVisuals.showApplied(target, state.visuals, visualSnapshot, type);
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
        if (target.getTag(STATE) != state) {
            MobConditionVisuals.clear(target, state.visuals, target.getTag(STATE) == null);
            return TaskSchedule.stop();
        }
        if (!aliveIn(target, state.world)) {
            clearState(target, state);
            return TaskSchedule.stop();
        }
        boolean stopped = false;
        boolean emitParticles = false;
        MobConditionVisuals.Snapshot visualSnapshot = null;
        synchronized (state) {
            if (target.getTag(STATE) != state) {
                stopped = true;
            } else {
                long now = target.getAliveTicks();
                boolean removed = false;
                var entries = state.conditions.entrySet().iterator();
                while (entries.hasNext()) {
                    var entry = entries.next();
                    var current = entry.getValue();
                    if (now >= current.end() || !current.active().getAsBoolean()) {
                        entries.remove();
                        removed = true;
                        continue;
                    }
                    long damageAt = current.nextDamage();
                    long controlAt = current.nextControl();
                    long controlEnd = current.controlEnd();
                    if (current.power() > 0d && now >= damageAt) {
                        var source = current.source();
                        double amount = current.power();
                        if (source instanceof CombatMob mob)
                            amount *= damageMultiplier(mob);
                        if (current.customDamage() != null) {
                            if (amount > 0 && Double.isFinite(amount)) current.customDamage().accept(amount);
                        } else {
                            var damage = source instanceof Player player
                                    ? Damage.fromPlayer(player, (float) Math.min(amount, Float.MAX_VALUE))
                                    : Damage.fromEntity(source, (float) Math.min(amount, Float.MAX_VALUE));
                            double before = CombatLog.health(target);
                            if (amount > 0 && Double.isFinite(amount) && target.damage(damage)) {
                                double after = CombatLog.health(target);
                                double applied = before - after;
                                if (applied > 0) {
                                    if (source instanceof Player player)
                                        CombatLog.UNKNOWN.hit(player, true, applied, false, before, after, CombatLog.maximum(target));
                                    double finalDamage = target instanceof CombatMob mob
                                            ? mob.toCombatHealth(damage.getAmount()) : damage.getAmount();
                                    current.onDamage().hit(target, (float) applied, finalDamage);
                                }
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
                                controlEnd, current.power(), current.active(), current.onDamage(), current.customDamage()));
                    }
                }
                if (state.conditions.isEmpty() && now >= state.slowUntil && now >= state.boundUntil
                        && now >= state.stunUntil && now >= state.silenceUntil) {
                    target.removeTag(STATE);
                    target.getAttribute(Attribute.MOVEMENT_SPEED).removeModifier(MOVEMENT);
                    stopped = true;
                } else {
                    movement(target, state, now);
                    if (now >= state.nextVisualTick) {
                        state.nextVisualTick = now + MobConditionVisuals.INTERVAL_TICKS;
                        emitParticles = true;
                        visualSnapshot = snapshot(state, now);
                    } else if (removed) {
                        visualSnapshot = snapshot(state, now);
                    }
                }
            }
        }
        if (stopped) {
            MobConditionVisuals.clear(target, state.visuals, target.getTag(STATE) == null);
            return TaskSchedule.stop();
        }
        if (visualSnapshot != null) MobConditionVisuals.sync(target, state.visuals, visualSnapshot, emitParticles);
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

    public static void slow(LivingEntity target, double amount, long duration) {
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

    public static boolean bind(LivingEntity target, long duration) {
        var world = target.getInstance();
        if (world == null || duration <= 0 || !aliveIn(target, world)) return false;
        var state = activeState(target, world);
        MobConditionVisuals.Snapshot visualSnapshot;
        synchronized (state) {
            long now = target.getAliveTicks();
            state.boundUntil = Math.max(state.boundUntil, now + Math.min(duration, Long.MAX_VALUE - now));
            movement(target, state, now);
            state.nextVisualTick = now + MobConditionVisuals.INTERVAL_TICKS;
            visualSnapshot = snapshot(state, now);
        }
        MobConditionVisuals.showCrowdControl(target, state.visuals, visualSnapshot, MobConditionVisuals.CrowdControl.BOUND);
        return true;
    }

    /** Clears only the bind-circle root. Other crowd control, slow and damage effects remain. */
    public static boolean releaseBinding(LivingEntity target) {
        var state = state(target);
        if (state == null) return false;
        MobConditionVisuals.Snapshot visualSnapshot;
        synchronized (state) {
            long now = target.getAliveTicks();
            if (state.boundUntil <= now) return false;
            state.boundUntil = 0;
            movement(target, state, now);
            visualSnapshot = snapshot(state, now);
        }
        MobConditionVisuals.sync(target, state.visuals, visualSnapshot, false);
        return true;
    }

    public static boolean bound(LivingEntity target) {
        var state = state(target);
        if (state == null) return false;
        synchronized (state) { return target.getAliveTicks() < state.boundUntil; }
    }

    public static boolean stun(LivingEntity target, long duration) {
        var world = target.getInstance();
        if (world == null || duration <= 0 || !aliveIn(target, world)) return false;
        var state = activeState(target, world);
        MobConditionVisuals.Snapshot visualSnapshot;
        synchronized (state) {
            long now = target.getAliveTicks();
            state.stunUntil = Math.max(state.stunUntil, now + Math.min(duration, Long.MAX_VALUE - now));
            movement(target, state, now);
            state.nextVisualTick = now + MobConditionVisuals.INTERVAL_TICKS;
            visualSnapshot = snapshot(state, now);
        }
        MobConditionVisuals.showCrowdControl(target, state.visuals, visualSnapshot, MobConditionVisuals.CrowdControl.STUNNED);
        return true;
    }

    public static boolean stunned(LivingEntity target) {
        var state = state(target);
        if (state == null) return false;
        synchronized (state) { return target.getAliveTicks() < state.stunUntil; }
    }

    public static boolean silence(LivingEntity target, long duration) {
        var world = target.getInstance();
        if (world == null || duration <= 0 || !aliveIn(target, world)) return false;
        var state = activeState(target, world);
        MobConditionVisuals.Snapshot visualSnapshot;
        synchronized (state) {
            long now = target.getAliveTicks();
            state.silenceUntil = Math.max(state.silenceUntil, now + Math.min(duration, Long.MAX_VALUE - now));
            state.nextVisualTick = now + MobConditionVisuals.INTERVAL_TICKS;
            visualSnapshot = snapshot(state, now);
        }
        MobConditionVisuals.showCrowdControl(target, state.visuals, visualSnapshot, MobConditionVisuals.CrowdControl.SILENCED);
        return true;
    }

    public static boolean silenced(LivingEntity target) {
        var state = state(target);
        if (state == null) return false;
        synchronized (state) { return target.getAliveTicks() < state.silenceUntil; }
    }

    public static boolean castBlocked(LivingEntity target) {
        return has(target, Type.FROZEN) || stunned(target) || silenced(target);
    }

    public static java.util.List<String> activeCrowdControls(LivingEntity target) {
        var state = state(target);
        if (state == null) return java.util.List.of();
        synchronized (state) {
            long now = target.getAliveTicks();
            var list = new java.util.ArrayList<String>(3);
            if (state.stunUntil > now) list.add("STUN");
            if (state.boundUntil > now) list.add("ROOT");
            if (state.silenceUntil > now) list.add("SILENCE");
            return list;
        }
    }

    public static int clearCrowdControls(LivingEntity target) {
        var state = state(target);
        if (state == null) return 0;
        int removed = 0;
        MobConditionVisuals.Snapshot visualSnapshot = null;
        synchronized (state) {
            long now = target.getAliveTicks();
            if (state.boundUntil > now) { state.boundUntil = 0; removed++; }
            if (state.stunUntil > now) { state.stunUntil = 0; removed++; }
            if (state.silenceUntil > now) { state.silenceUntil = 0; removed++; }
            if (removed > 0) {
                movement(target, state, now);
                visualSnapshot = snapshot(state, now);
            }
        }
        if (visualSnapshot != null) MobConditionVisuals.sync(target, state.visuals, visualSnapshot, false);
        return removed;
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
            long now = target.getAliveTicks();
            return state.boundUntil > now || state.stunUntil > now
                    || shock != null && shock.controlEnd() > now && shock.active().getAsBoolean();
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
        MobConditionVisuals.Snapshot visualSnapshot;
        synchronized (state) {
            if (state.conditions.remove(type) == null) return false;
            long now = target.getAliveTicks();
            movement(target, state, now);
            visualSnapshot = snapshot(state, now);
        }
        MobConditionVisuals.sync(target, state.visuals, visualSnapshot, false);
        return true;
    }

    public static void clear(LivingEntity target) {
        var state = target.getTag(STATE);
        if (state == null) return;
        clearState(target, state);
    }

    private static void clearState(LivingEntity target, TargetState state) {
        synchronized (state) {
            if (target.getTag(STATE) == state) {
                target.removeTag(STATE);
                target.getAttribute(Attribute.MOVEMENT_SPEED).removeModifier(MOVEMENT);
            }
        }
        MobConditionVisuals.clear(target, state.visuals, target.getTag(STATE) == null);
    }

    private static MobConditionVisuals.Snapshot snapshot(TargetState state, long now) {
        return MobConditionVisuals.Snapshot.copy(state.conditions.keySet(),
                state.boundUntil > now, state.stunUntil > now, state.silenceUntil > now);
    }

    private static void movement(LivingEntity target, TargetState state, long now) {
        var shock = state.conditions.get(Type.SHOCKED);
        boolean stopped = state.boundUntil > now || state.stunUntil > now || state.conditions.containsKey(Type.FROZEN)
                || shock != null && shock.controlEnd() > now;
        double speed = stopped ? 0d : state.conditions.containsKey(Type.CHILLED) ? 0.5d : 1d;
        if (state.slowUntil > now) speed = Math.min(speed, state.slow);
        // 静止済みの対象へ同じ速度を送り直さない（setVelocity は値が同じでもイベントとパケットを出す）。
        // 重力のあるMobは接地中も落下分の速度を持つため、省けるのは重力のない対象だけ。
        // プレイヤーの移動はクライアントが持つため、従来どおり毎tick止める。
        if (stopped && (target instanceof Player || target.getVelocity().lengthSquared() > 1e-8))
            target.setVelocity(Vec.ZERO);
        if (speed == state.speed) return;
        state.speed = speed;
        var attribute = target.getAttribute(Attribute.MOVEMENT_SPEED);
        attribute.removeModifier(MOVEMENT);
        if (speed < 1) attribute.addModifier(new AttributeModifier(MOVEMENT, speed - 1, AttributeOperation.ADD_MULTIPLIED_TOTAL));
    }
}
