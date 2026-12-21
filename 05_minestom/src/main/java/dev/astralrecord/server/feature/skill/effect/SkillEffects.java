package dev.astralrecord.server.feature.skill.effect;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.combat.CombatLog;
import dev.astralrecord.server.feature.combat.dummy.TrainingDummies;
import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.skill.SkillCasting;
import dev.astralrecord.server.feature.skill.SkillDefinition;
import dev.astralrecord.server.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.server.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.server.feature.skill.scripting.engine.ScriptSkillExecutor;
import dev.astralrecord.server.infrastructure.perf.Perf;
import dev.astralrecord.server.infrastructure.perf.PerfSection;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleConsumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.particle.Particle;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.TaskSchedule;

/** Java版・統合版の入力から共通に呼び出す TypeScript 駆動の汎用スキル実行入口。 */
public final class SkillEffects {

    /** RPGの戦闘Mobを登録した際にだけ true を設定する。 */
    public static final Tag<Boolean> HOSTILE = Tag.Transient("astralrecord.skill.hostile");
    /** 戦闘側で管理する感電状態。解除時にはタグも解除する。 */
    public static final Tag<Boolean> SHOCKED = Tag.Transient("astralrecord.skill.shocked");
    /** RPG戦闘側の確定済み防御力・回避・属性耐性。 */
    public static final Tag<Map<String, Double>> TARGET_STATS = Tag.Transient("astralrecord.skill.target_stats");
    /** RPG状態異常の移動制限と回復阻害を個別の効果から参照する。 */
    public static final Tag<Boolean> MOVEMENT_BLOCKED = Tag.Transient("astralrecord.skill.movement_blocked");
    public static final Tag<Boolean> HEALING_BLOCKED = Tag.Transient("astralrecord.skill.healing_blocked");

    private static final Vec UP = new Vec(0, 1, 0);
    private static final double EPSILON = 1.0E-6;
    private static final PerfSection PERF_PROJECTILE = Perf.section("skill.effect.projectile");
    private static final PerfSection PERF_LATER = Perf.section("skill.effect.later");
    private static final PerfSection PERF_REPEAT = Perf.section("skill.effect.repeat");
    private final Function<Player, Map<String, Double>> supportTargetStats;
    private final Predicate<LivingEntity> hostileTarget;
    private final Resources resources;
    private volatile ScriptSkillExecutor dynamicScripts;

    public void dynamicScripts(ScriptSkillExecutor executor) {
        this.dynamicScripts = executor;
    }

    public ScriptSkillExecutor dynamicScripts() {
        return dynamicScripts;
    }

    public boolean supportsDynamic(String implementationId) {
        var executor = this.dynamicScripts;
        return executor != null && executor.supports(implementationId);
    }

    public double hpRecoveryMultiplier(Player player) {
        return 1.0d;
    }

    /** 稼働中のキャラクターに属するリソースだけを参照・更新する。 */
    public interface Resources {
        Resources NONE = new Resources() {};

        default double manaRatio(Player player) { return 0d; }
        default double currentResource(Player player, Resource resource) { return 0d; }
        default double recover(Player player, Resource resource, double amount) { return 0d; }
        default double currentResourceMaximum(Player player, Resource resource) { return 0d; }
        default boolean consume(Player player, Map<Resource, Double> costs) { return false; }
        default double recoverShield(Player player, double amount) { return 0d; }
        default double currentShield(Player player) { return 0d; }
        default boolean consumeShield(Player player, double amount) { return false; }
        default void grantTemporaryShield(Player player, double amount, long ticks) {}
        default boolean sameParty(Player player, Player other) { return player == other; }
        default void taunt(Player player, LivingEntity target, long ticks) {}
        default void clearCooldown(Player player, String skillId) {}
        default void clearAllCooldowns(Player player) {}
        default void reduceCooldown(Player player, String skillId, long ticks) {}
        default void setCooldown(Player player, String skillId, long ticks) {}
        default int clearNegativeBuffs(Player player) { return 0; }
        default void conditionApplied(Player source, LivingEntity target, SkillConditions.Type condition) {}
        default Resolved passive(Player player, String skillId) { return null; }
        default Resolved maximum(String skillId) { return null; }
        default DeathAnchor deathAnchor(Player player) { return null; }
        default boolean revive(Player player, DeathAnchor anchor) { return false; }
        default Map<String, Double> targetStats(LivingEntity target) {
            var stats = target.getTag(TARGET_STATS);
            return stats == null ? Map.of() : stats;
        }
        default boolean isDummy(LivingEntity target) { return false; }
        default TrainingDummies dummies() { return null; }
        default boolean skillSoundReady(Player viewer) { return false; }
        default void healed(Player source, Player target, float amount) {}
        default void hit(Player source, LivingEntity target, float applied, double finalDamage,
                         boolean critical, boolean defeated) {}
        default void skillTelemetryHit(Player source, LivingEntity target, TelemetryMeta meta,
                                       SkillDamage.Attack attack, Map<SkillDamage.Element, Double> ratios,
                                       SkillDamage.Hit hit) {}
        default void dotTelemetryHit(Player source, LivingEntity target, TelemetryMeta meta,
                                     SkillConditions.Type type, float applied, double finalDamage,
                                     boolean defeated) {}
    }

    /** テレメトリ記録用のスキル発動メタデータ。 */
    public record TelemetryMeta(long castSeq, String skillId, String implementationId, int skillLevel,
                                List<String> sigils, long castTimeMs,
                                String resourceType, double resourceSpent) {
        public TelemetryMeta {
            sigils = sigils == null ? List.of() : List.copyOf(sigils);
        }
    }

    public record DeathAnchor(Instance instance, Vec position, UUID deathId) {}

    public SkillEffects() {
        this(player -> null);
    }

    /** ゲームプレイ中の回復対象だけステータスを返す。 */
    public SkillEffects(Function<Player, Map<String, Double>> supportTargetStats) {
        this(supportTargetStats, target -> Boolean.TRUE.equals(target.getTag(HOSTILE)));
    }

    /** 敵対対象の判定は探索と実際の命中の両方で用いる。 */
    public SkillEffects(Function<Player, Map<String, Double>> supportTargetStats,
                        Predicate<LivingEntity> hostileTarget) {
        this(supportTargetStats, hostileTarget, Resources.NONE);
    }

    public SkillEffects(Function<Player, Map<String, Double>> supportTargetStats,
                        Predicate<LivingEntity> hostileTarget, Resources resources) {
        this.supportTargetStats = Objects.requireNonNull(supportTargetStats);
        this.hostileTarget = Objects.requireNonNull(hostileTarget);
        this.resources = Objects.requireNonNull(resources);
    }

    public boolean supports(String implementationId) {
        return supportsDynamic(implementationId);
    }

    /** 成功時の固定CDは、正値のときだけ共通発動処理の計算済みCDを置き換える。 */
    public record Execution(boolean accepted, long cooldownOverrideTicks, boolean suppressCastSound) {
        public static final Execution ACCEPTED = new Execution(true, 0, false);
        public static final Execution ACCEPTED_WITH_SOUND = new Execution(true, 0, true);
        public static final Execution FAILED = new Execution(false, 0, false);

        public Execution(boolean accepted, long cooldownOverrideTicks) {
            this(accepted, cooldownOverrideTicks, false);
        }

        public static Execution of(boolean accepted) {
            return accepted ? ACCEPTED : FAILED;
        }
    }

    /** params と stats はスキルレベルとシジルを反映した発動時点の値。 */
    public boolean execute(Player player, String implementationId, JsonObject params, Map<String, Double> stats,
                           Set<String> sigils, DoubleConsumer recoverEnergyRatio, BooleanSupplier active) {
        return executeResult(player, implementationId, params, stats, sigils, recoverEnergyRatio, null,
                active, "", active, null).accepted();
    }

    public Execution executeResult(Player player, String implementationId, JsonObject params, Map<String, Double> stats,
                                   Set<String> sigils, DoubleConsumer recoverEnergyRatio, DoubleConsumer recoverMana,
                                   BooleanSupplier active, String weaponTag, BooleanSupplier weaponStillHeld,
                                   TelemetryMeta telemetry) {
        return executeResult(player, implementationId, params, stats, sigils, List.of(), recoverEnergyRatio, recoverMana,
                active, weaponTag, weaponStillHeld, telemetry);
    }

    public Execution executeResult(Player player, String implementationId, JsonObject params, Map<String, Double> stats,
                                   Set<String> sigils, List<SkillDefinition.SigilBehavior> sigilBehaviors,
                                   DoubleConsumer recoverEnergyRatio, DoubleConsumer recoverMana,
                                   BooleanSupplier active, String weaponTag, BooleanSupplier weaponStillHeld,
                                   TelemetryMeta telemetry) {
        var dynamic = this.dynamicScripts;
        if (dynamic == null || !dynamic.supports(implementationId) || player.getInstance() == null) {
            return Execution.FAILED;
        }
        Objects.requireNonNull(sigils);
        var cast = createCast(player, params, stats, sigils, sigilBehaviors, recoverEnergyRatio, recoverMana,
                active, weaponTag, weaponStillHeld, id -> resources.passive(player, id), telemetry);
        if (!cast.present()) return Execution.FAILED;
        return dynamic.execute(implementationId, cast);
    }

    public Cast createCast(Player player, JsonObject params, Map<String, Double> stats, Set<String> sigils,
                           DoubleConsumer recoverEnergyRatio, DoubleConsumer recoverMana, BooleanSupplier active,
                           String weaponTag, BooleanSupplier weaponStillHeld, Function<String, Resolved> passiveLookup,
                           TelemetryMeta telemetry) {
        return createCast(player, params, stats, sigils, List.of(), recoverEnergyRatio, recoverMana,
                active, weaponTag, weaponStillHeld, passiveLookup, telemetry);
    }

    public Cast createCast(Player player, JsonObject params, Map<String, Double> stats, Set<String> sigils,
                           List<SkillDefinition.SigilBehavior> sigilBehaviors,
                           DoubleConsumer recoverEnergyRatio, DoubleConsumer recoverMana, BooleanSupplier active,
                           String weaponTag, BooleanSupplier weaponStillHeld, Function<String, Resolved> passiveLookup,
                           TelemetryMeta telemetry) {
        Vec feet = player.getPosition().asVec();
        Vec eye = feet.add(0, player.getEyeHeight(), 0);
        Vec forward = player.getPosition().direction().normalize();
        Vec right = forward.cross(UP);
        right = right.lengthSquared() > EPSILON ? right.normalize() : new Vec(1, 0, 0);
        var targeting = new SkillTargeting(target -> hostileTarget.test(target)
                && (!(target instanceof CombatMob mob) || mob.canBeAttackedBy(player)),
                resources::isDummy);
        return new Cast(player, player.getInstance(), feet, eye, forward, right,
                params == null ? new JsonObject() : params, Map.copyOf(stats), recoverEnergyRatio, recoverMana,
                active, supportTargetStats, targeting, Set.copyOf(sigils),
                sigilBehaviors == null ? List.of() : List.copyOf(sigilBehaviors),
                resources, resources.manaRatio(player),
                weaponTag == null ? "" : weaponTag, weaponStillHeld, passiveLookup, telemetry);
    }

    public void clear(Player player) {
        var dynamic = this.dynamicScripts;
        if (dynamic != null) {
            dynamic.clearPlayer(player);
        }
        SkillDefenseGuards.clear(player);
        ScriptEntityTags.clearAll(player);
    }

    public static Map<String, Double> modifiers(Player player, Map<String, Double> base) {
        return SkillBuffs.values(player, base);
    }

    public static void projectile(Cast cast, Vec origin, Vec aim, Projectile shot, int maximumHits,
                           BiConsumer<LivingEntity, Vec> hit, BiConsumer<Vec, Vec> blockImpact,
                           java.util.function.Consumer<Vec> moveVisual, Runnable closeVisual,
                           Set<Player> visualViewers) {
        cast.instance.scheduler().scheduleTask(PERF_PROJECTILE.wrapSupplier(new Supplier<TaskSchedule>() {
            private Vec current = origin;
            private double remaining = shot.range;
            private final Set<UUID> struck = new HashSet<>();

            @Override public TaskSchedule get() {
                try {
                    return advance();
                } catch (RuntimeException | Error failed) {
                    if (closeVisual != null) closeVisual.run();
                    throw failed;
                }
            }

            private TaskSchedule stop() {
                if (closeVisual != null) closeVisual.run();
                return TaskSchedule.stop();
            }

            private TaskSchedule advance() {
                if (!cast.present()) return stop();
                double step = Math.min(remaining, shot.speed);
                var block = SkillTargeting.blockHit(cast.instance, current, aim.mul(step));
                double clear = block == null ? step : Math.min(step, current.distance(block.position()));
                var contacts = cast.targeting.line(cast.instance, current, aim, clear, shot.padding, block != null)
                        .filter(contact -> !struck.contains(contact.entity().getUuid()))
                        .limit(maximumHits - struck.size()).toList();
                for (var target : contacts) {
                    struck.add(target.entity().getUuid());
                    Vec next = current.add(aim.mul(target.distance()));
                    SkillVisuals.point(cast.instance, next, shot.impact, visualViewers);
                    hit.accept(target.entity(), next);
                    if (struck.size() == maximumHits) {
                        trailStep(cast.instance, current, next, shot.trail, visualViewers);
                        return stop();
                    }
                }
                double visible = block == null ? step : Math.max(0, clear - 0.1);
                Vec next = current.add(aim.mul(visible));
                trailStep(cast.instance, current, next, shot.trail, visualViewers);
                if (block != null) {
                    if (blockImpact != null) blockImpact.accept(block.position(), next);
                    else SkillVisuals.point(cast.instance, block.position(), shot.impact, visualViewers);
                    return stop();
                }
                current = next;
                remaining -= step;
                if (remaining <= EPSILON) return stop();
                if (moveVisual != null) moveVisual.accept(next);
                return TaskSchedule.nextTick();
            }
        }), TaskSchedule.nextTick());
    }

    private static void trailStep(Instance instance, Vec start, Vec end, Particle trail, Set<Player> visualViewers) {
        var endPacket = new net.minestom.server.network.packet.server.play.ParticlePacket(trail, end, Vec.ZERO, 0f, 1);
        var javaFallback = new java.util.ArrayList<Player>();
        for (Player viewer : instance.getPlayers()) {
            if (viewer.getPosition().distanceSquared(end) > 32 * 32) continue;
            if (BedrockInventoryBridge.isBedrock(viewer)) {
                viewer.sendPacket(endPacket);
            } else if (!visualViewers.contains(viewer)) {
                javaFallback.add(viewer);
            }
        }
        if (javaFallback.isEmpty()) return;
        int steps = Math.max(1, (int) Math.ceil(start.distance(end) / 0.65));
        for (int i = 1; i <= steps; i++) {
            var packet = new net.minestom.server.network.packet.server.play.ParticlePacket(
                    trail, start.lerp(end, i / (double) steps), Vec.ZERO, 0f, 1);
            for (Player viewer : javaFallback) viewer.sendPacket(packet);
        }
    }

    public record Projectile(double range, double speed, double padding, Particle trail, Particle impact) {}

    public record Cast(Player player, Instance instance, Vec feet, Vec eye, Vec forward, Vec right,
                JsonObject params, Map<String, Double> stats, DoubleConsumer recoverEnergyRatio, DoubleConsumer recoverMana,
                BooleanSupplier active, Function<Player, Map<String, Double>> supportTargetStats, SkillTargeting targeting,
                Set<String> sigils, List<SkillDefinition.SigilBehavior> sigilBehaviors, Resources resources, double manaRatio,
                String weaponTag, BooleanSupplier retainedWeapon, Function<String, Resolved> passiveLookup,
                TelemetryMeta telemetry) {

        public boolean present() {
            return player.isOnline() && !player.isDead() && player.getInstance() == instance && active.getAsBoolean();
        }

        public boolean weaponStillHeld() { return present() && retainedWeapon.getAsBoolean(); }

        public Resolved passive(String skillId) { return present() ? passiveLookup.apply(skillId) : null; }

        public boolean hit(LivingEntity target, SkillDamage.Attack attack, SkillDamage.Element element, double ratio) {
            return strike(target, attack, element, ratio).damaged();
        }

        public SkillDamage.Hit strike(LivingEntity target, SkillDamage.Attack attack, SkillDamage.Element element, double ratio) {
            return strike(target, attack, Map.of(element, ratio), 0d, 0d);
        }

        public SkillDamage.Hit strike(LivingEntity target, SkillDamage.Attack attack, SkillDamage.Element element, double ratio,
                                      double defensePenetration, double bonusCritRate) {
            return strike(target, attack, Map.of(element, ratio), defensePenetration, bonusCritRate);
        }

        public SkillDamage.Hit strike(LivingEntity target, SkillDamage.Attack attack, Map<SkillDamage.Element, Double> ratios) {
            return strike(target, attack, ratios, 0d, 0d);
        }

        public SkillDamage.Hit strike(LivingEntity target, SkillDamage.Attack attack, Map<SkillDamage.Element, Double> ratios,
                                      double defensePenetration, double bonusCritRate) {
            return strike(target, attack, ratios, defensePenetration, bonusCritRate, 1.0d, 0.0d, false);
        }

        public SkillDamage.Hit strike(LivingEntity target, SkillDamage.Attack attack, SkillDamage.Element element, double ratio,
                                      double defensePenetration, double bonusCritRate,
                                      double shieldDamageMultiplier, double maxHealthDamageRatio, boolean guaranteedCrit) {
            return strike(target, attack, Map.of(element, ratio), defensePenetration, bonusCritRate,
                    shieldDamageMultiplier, maxHealthDamageRatio, guaranteedCrit, 0.0d);
        }

        public SkillDamage.Hit strike(LivingEntity target, SkillDamage.Attack attack, SkillDamage.Element element, double ratio,
                                      double defensePenetration, double bonusCritRate,
                                      double shieldDamageMultiplier, double maxHealthDamageRatio, boolean guaranteedCrit,
                                      double bonusSuperCritRate) {
            return strike(target, attack, Map.of(element, ratio), defensePenetration, bonusCritRate,
                    shieldDamageMultiplier, maxHealthDamageRatio, guaranteedCrit, bonusSuperCritRate);
        }

        public SkillDamage.Hit strike(LivingEntity target, SkillDamage.Attack attack, Map<SkillDamage.Element, Double> ratios,
                                      double defensePenetration, double bonusCritRate,
                                      double shieldDamageMultiplier, double maxHealthDamageRatio, boolean guaranteedCrit) {
            return strike(target, attack, ratios, defensePenetration, bonusCritRate,
                    shieldDamageMultiplier, maxHealthDamageRatio, guaranteedCrit, 0.0d);
        }

        public SkillDamage.Hit strike(LivingEntity target, SkillDamage.Attack attack, Map<SkillDamage.Element, Double> ratios,
                                      double defensePenetration, double bonusCritRate,
                                      double shieldDamageMultiplier, double maxHealthDamageRatio, boolean guaranteedCrit,
                                      double bonusSuperCritRate) {
            if (!present()) return SkillDamage.Hit.MISSED;
            var hit = SkillDamage.hit(targeting, player, target, stats, attack, ratios,
                    resources.targetStats(target), defensePenetration, bonusCritRate,
                    shieldDamageMultiplier, maxHealthDamageRatio, guaranteedCrit, bonusSuperCritRate, resources.dummies());
            if (hit.damaged() || hit.evaded()) {
                resources.skillTelemetryHit(player, target, telemetry, attack, ratios, hit);
            }
            reportHit(target, hit);
            return hit;
        }

        public void reportHit(LivingEntity target, SkillDamage.Hit hit) {
            if (hit.damaged())
                resources.hit(player, target, hit.applied() + hit.shieldDamage(), hit.finalDamage(), hit.critical(), hit.killed());
        }

        public boolean condition(LivingEntity target, SkillConditions.Type type, double chance, long duration, double strength) {
            return condition(target, type, chance, duration, strength, SkillDamage.Attack.MAGIC);
        }

        public boolean condition(LivingEntity target, SkillConditions.Type type, double chance, long duration,
                          double strength, SkillDamage.Attack attack) {
            if (!present() || !targeting.canHit(instance, target)) return false;
            var dummies = resources.dummies();
            DoubleConsumer dummyDamage = dummies != null && resources.isDummy(target) ? amount -> {
                var before = dummies.vitals(target);
                var hit = dummies.hit(target, amount);
                if (hit.applied() > 0f || hit.finalDamage() > 0d) {
                    var after = dummies.vitals(target);
                    if (before != null && after != null && hit.applied() > 0f) {
                        CombatLog.UNKNOWN.hit(player, true, hit.applied(), false,
                                before.current(), after.current(), before.maximum());
                    }
                    resources.dotTelemetryHit(player, target, telemetry, type, hit.applied(), hit.finalDamage(), false);
                    resources.hit(player, target, hit.applied(), hit.finalDamage(), false, false);
                }
            } : null;
            boolean applied = SkillConditions.apply(player, target, type, chance, duration, strength, attack, stats,
                    resources.targetStats(target), () -> present() && targeting.canHit(instance, target),
                    (victim, appliedDamage, finalDamage) -> {
                        boolean dead = victim.isDead();
                        resources.dotTelemetryHit(player, victim, telemetry, type, appliedDamage, finalDamage, dead);
                        resources.hit(player, victim, appliedDamage, finalDamage, false, dead);
                    },
                    dummyDamage,
                    SkillConditions.DurationPolicy.STANDARD);
            if (applied) {
                resources.conditionApplied(player, target, type);
            }
            return applied;
        }

        public boolean hasCondition(LivingEntity target, SkillConditions.Type type) { return SkillConditions.has(target, type); }

        public boolean hasCondition(LivingEntity target) { return SkillConditions.hasAny(target); }

        public boolean clearCondition(LivingEntity target, SkillConditions.Type type) { return SkillConditions.remove(target, type); }

        public void slow(LivingEntity target, double flatReduction, long duration) {
            if (present() && targeting.canHit(instance, target)) SkillConditions.slow(target, flatReduction, duration);
        }

        public boolean bind(LivingEntity target, long duration) {
            return present() && targeting.canHit(instance, target) && SkillConditions.bind(target, duration);
        }

        public int clearNegativeEffects(Player target) {
            if (!present() || target.getInstance() != instance) return 0;
            int removed = resources.clearNegativeBuffs(target) + SkillBuffs.clearNegative(target)
                    + SkillConditions.clearCrowdControls(target);
            for (var type : SkillConditions.Type.values()) if (SkillConditions.remove(target, type)) removed++;
            return removed;
        }

        public boolean buff(LivingEntity target, String id, long duration, List<SkillBuffs.Modifier> modifiers, boolean negative) {
            return present() && target.getInstance() == instance && SkillBuffs.apply(target, id, duration, modifiers, negative);
        }

        public double recoverMana(Player target, double amount) { return restore(target, Resource.MANA, amount); }

        public double recoverEnergy(Player target, double amount) { return restore(target, Resource.ENERGY, amount); }

        public double hpRecoveryMultiplier() { return 1.0d; }

        public boolean consume(Resolved skill) {
            return present() && resources.consume(player, SkillCasting.costs(skill, stats));
        }

        public double recoverShield(Player target, double amount) {
            return present() && target.getInstance() == instance ? resources.recoverShield(target, amount) : 0d;
        }

        private double restore(Player target, Resource resource, double amount) {
            return present() && target.getInstance() == instance ? resources.recover(target, resource, amount) : 0d;
        }

        public void clearCooldown(String skillId) {
            if (present()) resources.clearCooldown(player, skillId);
        }

        public void clearAllCooldowns() {
            if (present()) resources.clearAllCooldowns(player);
        }

        public void reduceCooldown(String skillId, long ticks) {
            if (present()) resources.reduceCooldown(player, skillId, ticks);
        }

        public void setCooldown(String skillId, long ticks) {
            if (present()) resources.setCooldown(player, skillId, ticks);
        }

        public void sound(Vec point, String sound, float volume, float pitch) {
            SkillVisuals.sound(instance, point, sound, volume, pitch);
        }

        public void later(int ticks, Runnable action) {
            if (ticks == 0) {
                if (present()) action.run();
                return;
            }
            instance.scheduler().scheduleTask(PERF_LATER.wrap(() -> {
                if (present()) action.run();
            }), TaskSchedule.tick(ticks), TaskSchedule.stop());
        }

        public void repeat(int frames, IntConsumer action) {
            repeat(frames, 1, action);
        }

        public void repeat(int frames, int interval, IntConsumer action) {
            repeat(frames, interval, action, () -> {});
        }

        public void repeat(int frames, int interval, IntConsumer action, Runnable finished) {
            instance.scheduler().scheduleTask(PERF_REPEAT.wrapSupplier(new Supplier<TaskSchedule>() {
                private int frame;

                @Override public TaskSchedule get() {
                    if (present()) {
                        try {
                            action.accept(frame++);
                        } catch (RuntimeException | Error failure) {
                            finished.run();
                            throw failure;
                        }
                        if (frame < frames) return TaskSchedule.tick(interval);
                    }
                    finished.run();
                    return TaskSchedule.stop();
                }
            }), TaskSchedule.nextTick());
        }

        public double positive(String key, double fallback) {
            double value = numeric(params.get(key), fallback);
            return value > 0 ? value : fallback;
        }

        public double nonnegative(String key, double fallback) {
            double value = numeric(params.get(key), fallback);
            return value >= 0 ? value : fallback;
        }

        public int positiveInt(String key, int fallback) {
            double value = numeric(params.get(key), fallback);
            return value >= 1 && value <= Integer.MAX_VALUE && value == Math.rint(value) ? (int) value : fallback;
        }

        public int nonnegativeInt(String key, int fallback) {
            return numeric(params.get(key), fallback) == 0 ? 0 : positiveInt(key, fallback);
        }

        public double ratioAt(String key, int index, double fallback) {
            var values = params.get(key);
            if (values == null || !values.isJsonArray() || index >= values.getAsJsonArray().size()) return fallback;
            double value = numeric(values.getAsJsonArray().get(index), fallback);
            return value > 0 ? value : fallback;
        }

        private static double numeric(JsonElement value, double fallback) {
            if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return fallback;
            double number = value.getAsDouble();
            return Double.isFinite(number) ? number : fallback;
        }
    }
}
