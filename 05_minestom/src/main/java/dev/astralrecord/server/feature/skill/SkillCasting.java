package dev.astralrecord.server.feature.skill;

import static dev.astralrecord.server.feature.skill.SkillDefinition.Resource.ENERGY;
import static dev.astralrecord.server.feature.skill.SkillDefinition.Resource.GUARD;
import static dev.astralrecord.server.feature.skill.SkillDefinition.Resource.MANA;

import dev.astralrecord.server.feature.skill.scripting.program.GuardConvertProgram;
import dev.astralrecord.server.feature.skill.scripting.program.MeditationProgram;
import dev.astralrecord.server.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.server.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SkillEffects.Execution;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.attribute.AttributeModifier;
import net.minestom.server.entity.attribute.AttributeOperation;

/** 1接続・1キャラクターの詠唱、残り時間、MP・ENGを保持する。 */
public final class SkillCasting {
    public enum Result { ACCEPTED, BUSY, COOLDOWN, NO_MANA, NO_ENERGY, NO_GUARD, CANCELLED, FAILED }
    public record Vitals(double mana, double maxMana, double energy, double maxEnergy) {}

    private final ToDoubleFunction<Player> hpRecoveryMultiplier;
    private final Predicate<Player> campfirePackReady;
    private long lastCampfireRecovery = -1;
    private long lastCampfireSound = -1;
    private static final Key CAMPFIRE_RECOVERY_SOUND = Key.key("astralrecord", "campfire.recover");

    public SkillCasting() { this(player -> 1d); }

    public SkillCasting(ToDoubleFunction<Player> hpRecoveryMultiplier) {
        this(hpRecoveryMultiplier, player -> false);
    }

    public SkillCasting(ToDoubleFunction<Player> hpRecoveryMultiplier,
                        Predicate<Player> campfirePackReady) {
        this.hpRecoveryMultiplier = hpRecoveryMultiplier;
        this.campfirePackReady = campfirePackReady;
    }

    private static final Key CAST_SLOW = Key.key("astralrecord", "skill_cast_slow");
    private static final Key MEDITATION_SPEED = Key.key("astralrecord", "meditation_speed");
    private static final Key CAST_FEEDBACK = Key.key("minecraft", "block.amethyst_block.chime");

    private record Attempt(SkillDefinition definition, Map<Resource, Double> costs, long cooldown,
                           long ends, long duration, BooleanSupplier valid, Supplier<Execution> effect,
                           Consumer<Result> completion) {}

    private record Cooldown(long ends, long duration) {}
    public record CooldownProgress(long remaining, long duration) {}
    private static final CooldownProgress READY = new CooldownProgress(0, 0);
    private final Map<String, Cooldown> cooldowns = new HashMap<>();
    private final Map<Resource, Double> current = new EnumMap<>(Resource.class);
    private long tick;
    private Attempt pending;
    private Component hudProgress = Component.empty();
    private double maxMana;
    private double maxEnergy;
    private double maxShield;
    private double shield;
    private double temporaryShield;
    private long temporaryShieldUntil;
    private static final int SHIELD_BREAK_DELAY_TICKS = 600;
    private enum ShieldRecharge { NONE, BROKEN, RETAINED }
    private ShieldRecharge shieldRecharge = ShieldRecharge.NONE;
    private int shieldBreakDelayTicks = SHIELD_BREAK_DELAY_TICKS;
    private int shieldRetainedDelayTicks = SHIELD_BREAK_DELAY_TICKS;
    private int shieldBaseRetainedDelayTicks = SHIELD_BREAK_DELAY_TICKS;
    private double shieldRechargePercent;
    private long shieldRechargeAt;
    private double maxGuard;
    private GuardConvertProgram guardProgram;
    private int guardBoundLevel;
    private long guardGainedAt;
    private long guardDecayedAt;
    private double guardDecay;
    private Map<Resource, Double> reserved = Map.of();
    private long sneakedAt = -1;
    private boolean meditationCompleted;
    private boolean meditationSpeedApplied;
    private MeditationProgram.Plan meditationPlan;

    public synchronized long remaining(String key) {
        var cooldown = cooldowns.get(key);
        return cooldown == null ? 0 : Math.max(0, cooldown.ends() - tick);
    }

    public synchronized CooldownProgress cooldownProgress(String key) {
        var cooldown = cooldowns.get(key);
        return cooldown == null || cooldown.ends() <= tick ? READY
                : new CooldownProgress(cooldown.ends() - tick, cooldown.duration());
    }

    public synchronized boolean isCasting() { return pending != null; }

    public synchronized Component hudProgress() { return hudProgress; }

    public synchronized Result preview(String key, Resolved definition, Map<String, Double> stats) {
        return preview(key, costs(definition, stats));
    }

    private Result preview(String key, Map<Resource, Double> costs) {
        if (pending != null) return Result.BUSY;
        if (remaining(key) > 0) return Result.COOLDOWN;
        return resources(costs);
    }

    private Result resources(Map<Resource, Double> costs) {
        if (available(MANA) + 1.0e-6 < costs.getOrDefault(MANA, 0d)) return Result.NO_MANA;
        if (available(ENERGY) + 1.0e-6 < costs.getOrDefault(ENERGY, 0d)) return Result.NO_ENERGY;
        if (available(GUARD) + 1.0e-6 < costs.getOrDefault(GUARD, 0d)) return Result.NO_GUARD;
        return Result.ACCEPTED;
    }

    public synchronized Result start(Player player, SkillDefinition definition, Resolved resolved,
                                     Map<String, Double> stats, BooleanSupplier valid,
                                     Supplier<Execution> effect, Consumer<Result> completion) {
        String key = definition.cooldownId();
        var costs = costs(resolved, stats);
        Result ready = preview(key, costs);
        if (ready != Result.ACCEPTED) return ready;
        interruptMeditation(player);
        long castTicks = (long) Math.ceil(duration(resolved.castTicks(), stats.getOrDefault("CAST_TIME_REDUCTION", 0d))
                * SkillConditions.castTimeMultiplier(player));
        long cooldown = duration(resolved.cooldownTicks(), stats.getOrDefault("COOLDOWN_REDUCTION", 0d));
        Attempt attempt = new Attempt(definition, costs, cooldown, tick + castTicks, castTicks, valid, effect, completion);
        if (castTicks == 0) {
            Result result = execute(player, attempt);
            if (result == Result.ACCEPTED) completion.accept(result);
            return result;
        }

        pending = attempt;
        player.getAttribute(Attribute.MOVEMENT_SPEED).addModifier(
                new AttributeModifier(CAST_SLOW, -0.5, AttributeOperation.ADD_MULTIPLIED_TOTAL));
        showProgress(player, attempt);
        return Result.ACCEPTED;
    }

    private Result execute(Player player, Attempt attempt) {
        if (!attempt.valid().getAsBoolean()) return Result.FAILED;
        Result sufficient = resources(attempt.costs());
        if (sufficient != Result.ACCEPTED) return sufficient;
        Execution result;
        reserved = attempt.costs();
        try {
            result = attempt.effect().get();
        } finally {
            reserved = Map.of();
        }
        if (!result.accepted()) return Result.FAILED;
        attempt.costs().forEach((type, cost) -> current.put(type, Math.max(0d, available(type) - cost)));
        long cooldown = result.cooldownOverrideTicks() > 0 ? result.cooldownOverrideTicks() : attempt.cooldown();
        startCooldown(attempt.definition().cooldownId(), cooldown);
        String sound = attempt.definition().sound();
        if (!result.suppressCastSound() && !sound.isEmpty())
            player.playSound(Sound.sound(Key.key(sound), Sound.Source.PLAYER, 1f, 1f));
        return Result.ACCEPTED;
    }

    /** 結合済み見本や外部呼び出し用。通常のオーナーtickでは組の割り当てを行わない。 */
    public record BoundMeditation(Resolved resolved, MeditationProgram program) {}

    public synchronized void tick(Player player, Map<String, Double> stats, BoundMeditation meditation) {
        tick(player, stats, meditation == null ? null : meditation.resolved(),
                meditation == null ? null : meditation.program());
    }

    public synchronized void tick(Player player, Map<String, Double> stats,
                                  Resolved meditation, MeditationProgram meditationProgram) {
        tick++;
        double mana = Math.max(0d, stats.getOrDefault("MAX_MANA", 0d));
        double energy = Math.max(0d, stats.getOrDefault("MAX_ENERGY", 0d));
        current.put(MANA, Math.min(mana, current.getOrDefault(MANA, mana)));
        current.put(ENERGY, Math.min(energy, current.getOrDefault(ENERGY, energy)));
        maxMana = mana;
        maxEnergy = energy;
        double previousMaxShield = maxShield;
        maxShield = Math.max(0d, stats.getOrDefault("MAX_SHIELD", 0d));
        double reduction = stats.getOrDefault("SHIELD_RECHARGE_REDUCTION", 0d);
        shieldBreakDelayTicks = (int) duration(SHIELD_BREAK_DELAY_TICKS, reduction);
        shieldRetainedDelayTicks = (int) duration(shieldBaseRetainedDelayTicks, reduction);
        shield = Math.min(maxShield, shield);
        if (tick >= temporaryShieldUntil) temporaryShield = 0d;
        if (maxShield <= 0d || shield >= maxShield) {
            shieldRecharge = ShieldRecharge.NONE;
        } else if (maxShield > previousMaxShield && shieldRecharge != ShieldRecharge.BROKEN) {
            if (shield <= 0d) {
                shieldRecharge = ShieldRecharge.BROKEN;
                shieldRechargeAt = tick + (tick == 1 ? 0 : shieldBreakDelayTicks);
            } else {
                startRetainedShieldRecharge();
            }
        }
        if (shieldRecharge != ShieldRecharge.NONE && tick >= shieldRechargeAt
                && !SkillConditions.healingBlocked(player)) {
            if (shieldRecharge == ShieldRecharge.BROKEN) {
                shield = maxShield;
            } else {
                shield = Math.min(maxShield, shield + maxShield * shieldRechargePercent / 100d);
                shieldRechargeAt = tick + 20;
            }
            if (shield >= maxShield) shieldRecharge = ShieldRecharge.NONE;
        }
        decayGuard();

        double regenMultiplier = meditationMultiplier(player, meditation, meditationProgram);
        if (tick % 20 == 0) {
            if (!SkillConditions.healingBlocked(player)) {
                double healthRecovery = stats.getOrDefault("HP_REGEN", 0d) / 5d;
                double supportMultiplier = supportRecoveryMultiplier(stats);
                double energyRecovery = stats.getOrDefault("ENERGY_REGEN", 0d) / 5d * regenMultiplier * supportMultiplier;
                boolean needsHealth = healthRecovery > 0d && player.getHealth() > 0d && !player.isDead()
                        && player.getHealth() < player.getAttributeValue(Attribute.MAX_HEALTH);
                boolean needsEnergy = energyRecovery > 0d && available(ENERGY) < energy;
                double campfire = (needsHealth || needsEnergy)
                        && CampfireRecovery.litNearby(player.getInstance(), player.getPosition()) ? 5d : 1d;
                double oldHealth = player.getHealth();
                double oldEnergy = available(ENERGY);
                if (needsHealth) restoreNaturalHealth(player, stats, healthRecovery * campfire);
                restore(MANA, stats.getOrDefault("MP_REGEN", 0d) / 5d * regenMultiplier * supportMultiplier, mana);
                restore(ENERGY, energyRecovery * campfire, energy);
                if (campfire > 1d && (player.getHealth() > oldHealth || available(ENERGY) > oldEnergy)) {
                    CampfireRecovery.present(player, campfirePackReady);
                    playCampfireRecovery(player);
                }
            }
            cooldowns.values().removeIf(value -> value.ends() <= tick);
        }

        int food = energy > 0d ? (int) Math.round(Math.clamp(available(ENERGY) / energy, 0d, 1d) * 20d) : 0;
        if (player.getFood() != food) player.setFood(food);

        Attempt attempt = pending;
        if (attempt == null) return;
        if (!attempt.valid().getAsBoolean()) {
            cancel(player);
            return;
        }
        if (tick >= attempt.ends()) {
            clearCast(player);
            attempt.completion().accept(execute(player, attempt));
        } else if ((attempt.ends() - tick) % 2 == attempt.duration() % 2) {
            showProgress(player, attempt);
        }
    }

    private void playCampfireRecovery(Player player) {
        if (!campfirePackReady.test(player)) {
            lastCampfireRecovery = -1;
            lastCampfireSound = -1;
            return;
        }
        boolean continuing = lastCampfireRecovery >= 0 && tick - lastCampfireRecovery <= 30;
        lastCampfireRecovery = tick;
        if (continuing && lastCampfireSound >= 0 && tick - lastCampfireSound < 80) return;
        lastCampfireSound = tick;
        var at = player.getPosition();
        player.playSound(Sound.sound(CAMPFIRE_RECOVERY_SOUND, Sound.Source.PLAYER, .15f, 1f),
                at.x(), at.y(), at.z());
    }

    private static double supportRecoveryMultiplier(Map<String, Double> stats) {
        return 1d + Math.max(0d, stats.getOrDefault("SUPPORT_POWER", 0d)) / 100d;
    }

    private void restoreNaturalHealth(Player player, Map<String, Double> stats, double recovery) {
        double before = player.getHealth();
        double maximum = player.getAttributeValue(Attribute.MAX_HEALTH);
        double amount = recovery * supportRecoveryMultiplier(stats)
                * (1d + Math.max(0d, stats.getOrDefault("HEALING_INCREASE", 0d)) / 100d)
                * hpRecoveryMultiplier.applyAsDouble(player);
        if (amount > 0d && Double.isFinite(amount)) player.setHealth((float) Math.min(maximum, before + amount));
    }

    public synchronized void recoverEnergy(double ratio) { restore(ENERGY, maxEnergy * ratio, maxEnergy); }
    public synchronized void recoverMana(double amount) { restore(MANA, amount, maxMana); }

    public synchronized double manaRatio() { return maxMana > 0d ? available(MANA) / maxMana : 0d; }

    public synchronized double currentMana() { return available(MANA); }

    public synchronized Vitals vitals() {
        return tick == 0 ? null : new Vitals(available(MANA), maxMana, available(ENERGY), maxEnergy);
    }

    public synchronized void shieldPolicy(int delayTicks, double percent) {
        shieldBaseRetainedDelayTicks = Math.max(1, delayTicks);
        shieldRechargePercent = Math.max(0d, percent);
        if (shieldRechargePercent <= 0d && shieldRecharge == ShieldRecharge.RETAINED)
            shieldRecharge = ShieldRecharge.NONE;
    }

    public synchronized double recover(Resource resource, double amount) {
        double before = available(resource);
        double maximum = switch (resource) {
            case MANA -> maxMana;
            case ENERGY -> maxEnergy;
            case GUARD -> maxGuard;
        };
        restore(resource, amount, maximum);
        return available(resource) - before;
    }

    public synchronized double recoverShield(double amount) {
        double before = shield;
        if (amount > 0d) shield = Math.min(maxShield, shield + amount);
        return shield - before;
    }

    /** NPC の全回復。通常シールドだけを現在の上限に戻す。 */
    public synchronized boolean refillFromNpc() {
        if (tick == 0) return false;
        current.put(MANA, maxMana);
        current.put(ENERGY, maxEnergy);
        shield = maxShield;
        shieldRecharge = ShieldRecharge.NONE;
        return true;
    }

    /** 通常死亡からの復帰。死亡前の一時バフを含まない現在の上限を使う。 */
    public synchronized void refillAfterFieldDeath(Map<String, Double> stats, boolean shieldEnabled) {
        maxMana = Math.max(0d, stats.getOrDefault("MAX_MANA", 0d));
        maxEnergy = Math.max(0d, stats.getOrDefault("MAX_ENERGY", 0d));
        maxShield = shieldEnabled ? Math.max(0d, stats.getOrDefault("MAX_SHIELD", 0d)) : 0d;
        current.put(MANA, maxMana);
        current.put(ENERGY, maxEnergy);
        temporaryShield = 0d;
        temporaryShieldUntil = 0L;
        shield = maxShield;
        shieldRecharge = ShieldRecharge.NONE;
    }

    /** レベル上昇は戦闘状態を解除せず、現在の上限まで回復する。 */
    public synchronized void refillAfterLevelUp(Map<String, Double> stats, boolean shieldEnabled) {
        maxMana = Math.max(0d, stats.getOrDefault("MAX_MANA", 0d));
        maxEnergy = Math.max(0d, stats.getOrDefault("MAX_ENERGY", 0d));
        maxShield = shieldEnabled ? Math.max(0d, stats.getOrDefault("MAX_SHIELD", 0d)) : 0d;
        current.put(MANA, maxMana);
        current.put(ENERGY, maxEnergy);
        if (temporaryShield > 0d && tick < temporaryShieldUntil) return;
        temporaryShield = 0d;
        temporaryShieldUntil = 0L;
        shield = maxShield;
        shieldRecharge = ShieldRecharge.NONE;
    }

    public synchronized double currentShield() { return shield + temporaryShield; }

    public synchronized boolean consumeShield(double amount) {
        if (!Double.isFinite(amount) || amount < 0d || currentShield() + 1.0e-6 < amount) return false;
        removeShield(amount, false);
        return true;
    }

    public synchronized void grantTemporaryShield(double amount, long duration) {
        if (amount > 0d && Double.isFinite(amount) && duration > 0) {
            temporaryShield = amount;
            temporaryShieldUntil = tick + Math.min(duration, Long.MAX_VALUE - tick);
        }
    }

    public synchronized void clearCooldown(String cooldownId) { cooldowns.remove(cooldownId); }

    public synchronized void startCooldown(String cooldownId, long ticks) {
        if (ticks > 0) {
            long duration = Math.min(ticks, Long.MAX_VALUE - tick);
            cooldowns.put(cooldownId, new Cooldown(tick + duration, duration));
        }
    }

    public synchronized boolean consume(Map<Resource, Double> costs) {
        for (var item : costs.entrySet()) {
            double remaining = available(item.getKey()) - reserved.getOrDefault(item.getKey(), 0d);
            if (!Double.isFinite(item.getValue()) || item.getValue() < 0d || remaining + 1e-6 < item.getValue()) return false;
        }
        costs.forEach((type, amount) -> current.put(type, Math.max(0d, available(type) - amount)));
        return true;
    }

    /** 最大ガードは有効なガードコンバートの最高レベルから更新する。 */
    public synchronized void guardLevel(int level, GuardConvertProgram next) {
        if (level <= 0 || next == null) {
            if (guardProgram != null) {
                current.put(GUARD, 0d);
                maxGuard = 0d;
                guardDecay = 0d;
                guardProgram = null;
                guardBoundLevel = 0;
            }
            return;
        }
        if (next == guardProgram && level == guardBoundLevel) return;
        var plan = next.maximum(level, available(GUARD));
        if (plan == null) return;
        guardProgram = next;
        guardBoundLevel = level;
        maxGuard = plan.maximum();
        current.put(GUARD, plan.current());
    }

    public synchronized double shieldDamage(double incoming) {
        if (incoming <= 0d || Double.isNaN(incoming)) return incoming;
        double absorbed = Math.min(currentShield(), incoming);
        removeShield(absorbed, true);
        return incoming - absorbed;
    }

    /** 一時シールドだけの変化や通常シールド破壊後の追撃では時計を動かさない。 */
    private void removeShield(double amount, boolean incomingDamage) {
        double used = Math.min(temporaryShield, amount);
        temporaryShield -= used;
        double before = shield;
        shield = Math.max(0d, shield - (amount - used));
        if (shield >= before) return;
        if (shield > 0d) {
            startRetainedShieldRecharge();
        } else if (incomingDamage && shieldRecharge != ShieldRecharge.BROKEN) {
            shieldRecharge = ShieldRecharge.BROKEN;
            shieldRechargeAt = tick + shieldBreakDelayTicks;
        } else if (shieldRecharge == ShieldRecharge.RETAINED) {
            // スキルで全量を使い切っても、被弾による通常破壊として扱わない。
            shieldRecharge = ShieldRecharge.NONE;
        }
    }

    private void startRetainedShieldRecharge() {
        if (shieldRechargePercent > 0d) {
            shieldRecharge = ShieldRecharge.RETAINED;
            shieldRechargeAt = tick + shieldRetainedDelayTicks;
        }
    }

    public synchronized void recordGuardDamage(double raw, double healthDamage, double maxHealth,
                                               GuardConvertProgram expected) {
        // バインドを検証済みのものと同じプランだけ。新しい世代を古い上限で処理しない。
        if (expected == null || expected != guardProgram) return;
        var plan = expected.gain(available(GUARD), maxGuard, raw, healthDamage, maxHealth, tick);
        if (plan == null) return;
        current.put(GUARD, plan.current());
        guardGainedAt = plan.lastGainTick();
        guardDecayedAt = plan.lastDecayTick();
        guardDecay = plan.decayAmount();
    }

    private void decayGuard() {
        if (guardProgram == null) return;
        var plan = guardProgram.decay(available(GUARD), tick, guardGainedAt, guardDecayedAt, guardDecay);
        if (plan == null) return;
        current.put(GUARD, plan.current());
        guardDecayedAt = plan.lastDecayTick();
        guardDecay = plan.decayAmount();
    }

    private double available(Resource type) { return current.getOrDefault(type, 0d); }

    private void restore(Resource type, double amount, double maximum) {
        if (amount > 0) current.put(type, Math.min(maximum, available(type) + amount));
    }

    public synchronized void interruptMeditation(Player player) {
        clearMeditationSpeed(player);
        sneakedAt = -1;
        meditationCompleted = false;
        meditationPlan = null;
    }

    private double meditationMultiplier(Player player, Resolved meditation, MeditationProgram program) {
        if (meditation == null || program == null || !player.isSneaking() || pending != null) {
            interruptMeditation(player);
            return 1d;
        }
        if (meditationCompleted) return 1d;
        if (sneakedAt < 0) {
            meditationPlan = program.resolve(meditation.params());
            sneakedAt = tick;
        }
        var plan = meditationPlan;
        long elapsed = tick - sneakedAt - plan.chargeTicks();
        if (elapsed < 0) return 1d;
        if (elapsed == 0) {
            player.getAttribute(Attribute.MOVEMENT_SPEED).addModifier(new AttributeModifier(
                    MEDITATION_SPEED, plan.movementBonus(), AttributeOperation.ADD_MULTIPLIED_TOTAL));
            meditationSpeedApplied = true;
        }
        if (elapsed >= plan.durationTicks()) {
            clearMeditationSpeed(player);
            if (plan.refillMana()) current.put(MANA, maxMana);
            if (plan.refillEnergy()) current.put(ENERGY, maxEnergy);
            meditationCompleted = true;
            meditationPlan = null;
            return 1d;
        }
        return plan.multiplier(elapsed);
    }

    public synchronized void cancel(Player player) {
        Attempt previous = pending;
        if (previous != null) {
            clearCast(player);
            previous.completion().accept(Result.FAILED);
        }
    }

    public synchronized void close(Player player) {
        var previous = pending;
        if (previous != null) {
            clearCast(player);
            previous.completion().accept(Result.CANCELLED);
        }
        interruptMeditation(player);
    }

    private void clearMeditationSpeed(Player player) {
        if (!meditationSpeedApplied) return;
        player.getAttribute(Attribute.MOVEMENT_SPEED).removeModifier(MEDITATION_SPEED);
        meditationSpeedApplied = false;
    }

    private void clearCast(Player player) {
        pending = null;
        player.getAttribute(Attribute.MOVEMENT_SPEED).removeModifier(CAST_SLOW);
        hudProgress = Component.empty();
    }

    private void showProgress(Player player, Attempt attempt) {
        long remaining = attempt.ends() - tick;
        double progress = 1d - (double) remaining / attempt.duration();
        int filled = (int) Math.round(progress * 24);
        hudProgress = Component.text("詠唱中 ", NamedTextColor.AQUA).append(attempt.definition().name())
                .append(Component.text(String.format(Locale.ROOT, " %.1f秒 ", remaining / 20d), NamedTextColor.YELLOW))
                .append(Component.text("█".repeat(filled), NamedTextColor.GREEN))
                .append(Component.text("█".repeat(24 - filled), NamedTextColor.GRAY));
        if ((attempt.duration() - remaining) % 10 == 0)
            player.playSound(Sound.sound(CAST_FEEDBACK, Sound.Source.PLAYER, 0.35f, (float) (0.8 + 0.8 * progress)));
    }

    static long duration(long ticks, double reduction) {
        return (long) Math.ceil(ticks * (1d - Math.clamp(reduction, 0d, 50d) / 100d));
    }

    public static Map<Resource, Double> costs(Resolved definition, Map<String, Double> stats) {
        var result = new EnumMap<Resource, Double>(Resource.class);
        definition.costs().forEach((type, cost) -> {
            String reduction = type == ENERGY ? "ENERGY_COST_REDUCTION" : "MANA_COST_REDUCTION";
            result.put(type, type == GUARD ? cost : cost * (1d - Math.clamp(stats.getOrDefault(reduction, 0d), 0d, 100d) / 100d));
        });
        return result;
    }
}
