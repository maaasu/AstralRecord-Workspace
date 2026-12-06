package dev.astralrecord.dev2.feature.mob;

import dev.astralrecord.dev2.feature.combat.CombatLog;
import dev.astralrecord.dev2.feature.history.PlayerActivityEvents;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.dev2.feature.challenge.ChallengeLoot;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.combat.NormalAttack;
import dev.astralrecord.dev2.feature.skill.effect.SkillConditions;
import java.io.IOException;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.entity.damage.DamageType;
import net.minestom.server.entity.pathfinding.followers.GroundNodeFollower;
import net.minestom.server.network.packet.server.play.DamageEventPacket;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerDeathEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;

/** 配置から出現し、自身のtickで追跡と通常攻撃を行う戦闘Mob。 */
public final class CombatMob extends EntityCreature {
    private static final int PATH_INTERVAL = 20;
    private static final int PATH_RESUME_INTERVAL = 3;
    private static final double RANGED_RETREAT_BUFFER = .25;
    private static final double RANGED_VERTICAL_LIMIT = 1.25;
    private static final int SEARCH_INTERVAL = 10;
    private static final int THREAT_DECAY_INTERVAL = 100;
    private static final double THREAT_DECAY = .99d;
    private static final int PATH_STALE_TICKS = 60;
    private static final float BODY_TURN_PER_TICK = 10;
    private static final float HEAD_TURN_PER_TICK = 12;
    private static final int WANDER_PATH_TICKS = 100;

    private final MobMaster.Definition definition;
    private final Pos home;
    private final Predicate<Player> eligible;
    private final Function<Player, CombatDefense> playerDefense;
    private Function<Player, Map<String, Double>> conditionStats = ignored -> Map.of();
    private final boolean challenge;
    private final Supplier<CombatMob> core;
    private final double nativeScale;
    private final double attackScale;
    private final int retaliationTicks;
    private final double retaliationRange;
    private long retaliateUntil;
    private String category = "ENEMY";
    private long experience;
    private JsonObject drops = new JsonObject();
    private final MobMaster.FieldDrops fieldLoot;
    private final Map<UUID, Double> attackers = new LinkedHashMap<>();
    private boolean returningHome;
    private boolean defeatClaimed;
    private boolean suppressNativeDeath;
    private long nextPath;
    private long pathStaleAt;
    private Pos lastPathDestination;
    private boolean retreating;
    private LivingEntity pathTarget;
    private boolean updatingNativeMovement;
    private long wanderAt;
    private long wanderExpires;
    private boolean wandering;
    private long nextAttack;
    private long nextProjectileCast;
    private ProjectileCast projectileCast;

    private record ProjectileCast(Player target, Pos origin, Vec direction, long startTick, long releaseTick) {}

    private long displayedHealth = -1;
    private final FieldMobOverhead overhead;
    private final double maxShield;
    private double shield;
    private long rechargeShieldAt;
    private volatile Player tauntedBy;
    private volatile long tauntedUntil;

    public record ShieldPortion(double health, double shield) {}

    CombatMob(MobMaster.FieldDefinition field, Pos home, Predicate<Player> eligible,
              Function<Player, CombatDefense> playerDefense) {
        this(field.mob(), home, eligible, playerDefense, false, field.loot(), null, 1, 1, 0, 0);
        category = field.category();
        experience = field.experience();
        drops = field.drops().deepCopy();
        field.equipment().project(this);
    }

    CombatMob(MobMaster.FieldDefinition field, Pos home, Predicate<Player> eligible,
              Function<Player, CombatDefense> playerDefense, Function<Player, Map<String, Double>> conditionStats) {
        this(field, home, eligible, playerDefense);
        this.conditionStats = conditionStats;
    }

    String projectileCastName() {
        return definition.projectile() == null ? "" : definition.projectile().kind().castName;
    }

    private CombatMob(MobMaster.Definition definition, Pos home, Predicate<Player> eligible,
                      Function<Player, CombatDefense> playerDefense, boolean challenge, MobMaster.FieldDrops fieldLoot,
                      Supplier<CombatMob> core,
                      double healthScale, double attackScale, int retaliationTicks, double retaliationRange) {
        super(definition.type());
        // 確定した命中情報を読み取れるよう同tickは残し、次のtickで死亡演出待ちをせず消す。
        setRemovalAnimationDelay(1);
        this.definition = definition;
        this.home = home;
        this.eligible = eligible;
        this.playerDefense = playerDefense;
        this.challenge = challenge;
        overhead = challenge ? null : new FieldMobOverhead();
        this.fieldLoot = fieldLoot;
        this.core = core;
        this.attackScale = attackScale;
        this.retaliationTicks = retaliationTicks;
        this.retaliationRange = retaliationRange;
        double hp = definition.health() * healthScale;
        if (!Double.isFinite(hp) || hp <= 0 || !Double.isFinite(attackScale) || attackScale < 0)
            throw new IllegalArgumentException("挑戦Mobの補正値が不正です");
        double visible = Math.min(hp, Attribute.MAX_HEALTH.maxValue());
        nativeScale = challenge ? hp / visible : 1;
        getAttribute(Attribute.MAX_HEALTH).setBaseValue(visible);
        maxShield = Math.max(0, definition.stats().getOrDefault("MAX_SHIELD", 0d));
        shield = maxShield;
        getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(.23d * definition.behavior().speed() / 100d);
        getNavigator().setNodeFollower(() -> new CombatGroundFollower(this));
        setCustomNameVisible(challenge);
        heal();
    }

    @Override
    public void kill() {
        if (challenge) {
            super.kill();
            return;
        }
        if (isDead() || isRemoved()) return;
        var instance = getInstance();
        var origin = getPosition();
        // Preserve native death state, last damage and the death event, but do not publish
        // terminal metadata or the native death status before removal on the next tick.
        suppressNativeDeath = true;
        metadata.setNotifyAboutChanges(false);
        super.kill();
        overhead.close();
        MobDeathPresentation.play(instance, origin);
    }

    @Override
    protected void remove(boolean permanent) {
        if (overhead != null) overhead.close();
        super.remove(permanent);
    }

    @Override
    public void triggerStatus(byte status) {
        if (!suppressNativeDeath || status != MobDeathPresentation.NATIVE_DEATH_STATUS) {
            super.triggerStatus(status);
        }
    }

    public static CombatMob challenge(JsonObject master, int level, Pos home, Predicate<Player> eligible,
                                      Function<Player, CombatDefense> defense, Supplier<CombatMob> core,
                                      double healthScale, double attackScale, int retaliationSeconds,
                                      double retaliationRange) {
        MobMaster.ChallengeDefinition parsed;
        try {
            parsed = MobMaster.challenge(master, level);
        } catch (IOException invalid) {
            throw new IllegalArgumentException("挑戦Mobの定義が不正です", invalid);
        }
        var mob = new CombatMob(parsed.mob(), home, eligible, defense, true, null, core, healthScale, attackScale,
                (int) Math.min(Integer.MAX_VALUE, retaliationSeconds * 20L), retaliationRange);
        JsonObject source = parsed.source();
        if (source.get("category") instanceof JsonPrimitive category)
            mob.category = category.getAsString();
        if (source.get("drops") instanceof JsonObject drops) {
            mob.drops = drops.deepCopy();
            if (drops.get("exp") instanceof JsonPrimitive exp) mob.experience = Math.max(0, exp.getAsLong());
        }
        mob.getAttribute(Attribute.SCALE).setBaseValue(parsed.scale());
        MobEquipment.from(source).project(mob);
        return mob;
    }

    public static CombatMob defenseCore(Pos point, Component name, double health, double defense) {
        var stats = new CombatDefense(0, defense, 0, 0, 0);
        var definition = new MobMaster.Definition("defense_objective", 1, EntityType.ARMOR_STAND, name, health, stats,
                new MobMaster.Behavior(0, 0, 0, true, 0),
                new MobMaster.Offense(NormalAttack.Kind.MELEE, 0, 0, 0, 1, 0, 0));
        var core = new CombatMob(definition, point, player -> false, ignored -> CombatDefense.NONE,
                true, null, null, 1, 1, 0, 0);
        core.setNoGravity(true);
        core.getAttribute(Attribute.KNOCKBACK_RESISTANCE).setBaseValue(1);
        return core;
    }

    public boolean inChallenge() { return challenge; }
    public String mobCategory() { return category; }
    public long experience() { return experience; }
    public JsonObject drops() { return drops.deepCopy(); }

    public List<ChallengeLoot.Reward> rollFieldLoot(double luck, DoubleSupplier dropRatePercent, RandomGenerator random) {
        if (challenge) throw new IllegalStateException("通常Mobの戦利品がありません");
        return ChallengeLoot.rollField(fieldLoot.items(), fieldLoot.table(), luck, dropRatePercent, random);
    }

    public long rollFieldGold(RandomGenerator random) {
        long min = fieldLoot.goldMin(), max = fieldLoot.goldMax();
        if (min == max) return min;
        if (max == Long.MAX_VALUE) return random.nextLong(min - 1, max) + 1;
        return random.nextLong(min, max + 1);
    }

    public synchronized void recordAttacker(UUID player, double damage) {
        if (!challenge && damage > 0d && Double.isFinite(damage)) attackers.merge(player, damage, Double::sum);
    }

    public synchronized void forgetAttacker(UUID player) {
        attackers.remove(player);
    }

    public static void registerThreatCleanup(EventNode<Event> events) {
        events.addListener(PlayerDeathEvent.class, event ->
                forgetAttackerEverywhere(event.getPlayer().getUuid()));
    }

    public static void forgetAttackerEverywhere(UUID player) {
        for (Instance instance : MinecraftServer.getInstanceManager().getInstances()) {
            for (Entity entity : instance.getEntities()) {
                if (entity instanceof CombatMob mob) mob.forgetAttacker(player);
            }
        }
    }

    public synchronized List<UUID> attackers() {
        return List.copyOf(attackers.keySet());
    }

    private synchronized void decayThreat() {
        attackers.replaceAll((player, threat) -> threat * THREAT_DECAY);
        attackers.values().removeIf(threat -> threat < 1d);
    }

    private synchronized void clearAttackers() {
        attackers.clear();
    }

    public synchronized boolean claimDefeat() {
        if (defeatClaimed) return false;
        defeatClaimed = true;
        return true;
    }

    public boolean canBeAttackedBy(Player player) { return !challenge || eligible.test(player); }
    public float currentHealth() { return (float) toCombatHealth(getHealth()); }
    public double maximumHealth() { return toCombatHealth(getAttributeValue(Attribute.MAX_HEALTH)); }

    /** Minestom の HP や命中処理後のダメージを、戦闘で使う尺度へ戻す。 */
    public double toCombatHealth(double nativeAmount) { return nativeAmount * nativeScale; }
    public double healthRatio() { return Math.clamp(getHealth() / getAttributeValue(Attribute.MAX_HEALTH), 0, 1); }

    @Override
    public boolean damage(Damage damage) {
        if (challenge) {
            if (damage.getAttacker() instanceof Player player && !canBeAttackedBy(player)) return false;
            damage.setAmount((float) (damage.getAmount() / nativeScale));
        }
        return super.damage(damage);
    }

    public String mobId() { return definition.id(); }
    public String historyName() { return definition.historyName(); }
    public int mobLevel() { return definition.level(); }
    public Component displayName() { return definition.name(); }
    public CombatDefense defense() { return definition.defense(); }
    public Map<String, Double> skillStats() { return definition.stats(); }

    public synchronized ShieldPortion absorbShield(double damage, double multiplier) {
        if (shield <= 0d || damage <= 0d || multiplier <= 0d || !Double.isFinite(multiplier))
            return new ShieldPortion(damage, 0d);
        double portion = Math.min(shield, damage * multiplier);
        shield -= portion;
        rechargeShieldAt = getAliveTicks() + 100;
        double healthDamage = Math.max(0d, damage - portion / multiplier);
        // HPダメージがある場合はMinestomが被弾を通知する。盾だけ減った場合も見た目を返す。
        if (healthDamage == 0d && portion > 0d && isActive() && !isDead()) {
            sendPacketToViewers(new DamageEventPacket(getEntityId(), DamageType.GENERIC, null, null, null));
        }
        return new ShieldPortion(healthDamage, portion);
    }

    public void taunt(Player player, long ticks) {
        if (ticks <= 0 || !canTarget(player, definition.behavior().deaggro())) return;
        tauntedBy = player;
        tauntedUntil = getAliveTicks() + Math.min(ticks, Long.MAX_VALUE - getAliveTicks());
        setTarget(player);
    }

    public void retaliateAgainst(Player player) {
        if (core != null) {
            if (retaliationTicks > 0 && canTarget(player, retaliationRange)) {
                setTarget(player);
                retaliateUntil = getAliveTicks() + retaliationTicks;
            }
        } else if (!inCombat() && canTarget(player, definition.behavior().deaggro())) setTarget(player);
    }

    boolean inCombat() {
        return getTarget() instanceof Player player && canTarget(player, definition.behavior().deaggro());
    }

    @Override
    public void setHealth(float health) {
        super.setHealth(health);
        if (definition == null || nativeScale == 0 || !challenge) return;
        long current = (long) Math.ceil(currentHealth());
        if (current == displayedHealth) return;
        displayedHealth = current;
        long maximum = (long) Math.ceil(maximumHealth());
        set(DataComponents.CUSTOM_NAME,
                displayName().append(Component.text("  HP " + current + "/" + maximum, NamedTextColor.RED)));
    }

    @Override
    public void update(long time) {
        var before = getPosition();
        updatingNativeMovement = true;
        try {
            super.update(time);
        } finally {
            updatingNativeMovement = false;
        }
        if (isDead() || getInstance() == null) return;
        var behavior = definition.behavior();
        long tick = getAliveTicks();
        // Minestom は update の後に生存 tick を加算する。
        if (!challenge && (tick + 1) % THREAT_DECAY_INTERVAL == 0) decayThreat();
        synchronized (this) {
            if (rechargeShieldAt <= tick && !SkillConditions.healingBlocked(this)) shield = maxShield;
            if (overhead != null) overhead.update(this, currentHealth(), maximumHealth(), shield, maxShield, projectileCastProgress(tick));
        }
        if (SkillConditions.movementBlocked(this)) {
            if (SkillConditions.bound(this) || SkillConditions.has(this, SkillConditions.Type.FROZEN)) projectileCast = null;
            clearPath();
            if (wandering) endWander(tick);
            return;
        }
        Player forced = tauntedBy;
        if (forced != null && (tauntedUntil <= tick || !canTarget(forced, behavior.deaggro()))) {
            tauntedBy = null;
            forced = null;
        }
        LivingEntity target;
        if (forced != null) target = forced;
        else if (core == null) {
            target = getTarget() instanceof Player player && canTarget(player, behavior.deaggro()) ? player : null;
        } else {
            target = getTarget() instanceof Player player && tick < retaliateUntil && canTarget(player, retaliationRange)
                    ? player : core.get();
            if (!canReachTarget(target)) target = null;
        }
        if (core == null && target == null && !behavior.retaliateOnly() && behavior.aggro() > 0d
                && tick % SEARCH_INTERVAL == Math.floorMod(getEntityId(), SEARCH_INTERVAL)) {
            target = getInstance().getPlayers().stream().filter(player -> canTarget(player, behavior.aggro()))
                    .min(Comparator.comparingDouble(player -> getPosition().distanceSquared(player.getPosition())))
                    .orElse(null);
        }
        boolean atHome = getPosition().distanceSquared(home) <= 1d;
        boolean wanders = core == null && behavior.wanderRadius() > 0 && behavior.wanderSpeed() > 0
                && behavior.speed() > 0;
        if (!challenge) {
            // Paper は帰還完了で脅威表を消す。徘徊する Mob は出現位置へ戻らないため、追跡をやめた時点で消す。
            boolean disengaged = target == null && getTarget() != null;
            if (disengaged && (wanders || atHome) || atHome && returningHome) {
                clearAttackers();
                if (target == null && !wanders) clearPath();
            }
            returningHome = target == null && !atHome && !wanders;
        }
        setTarget(target);
        orient(before, target);
        if (!challenge && definition.projectile() != null && projectileSkill(target, tick)) return;
        if (pathTarget != target) {
            if (pathTarget != null) clearPath();
            pathTarget = target;
            if (target != null) nextPath = tick;
        }
        if (target == null) {
            if (wanders) idleWander(tick, behavior);
            else if (tick >= nextPath && !atHome) follow(home, .5d, tick);
            return;
        }
        if (wandering) {
            endWander(tick);
            nextPath = tick;
        }

        var attack = definition.offense();
        var targetPosition = target.getPosition();
        double distanceSquared = getPosition().distanceSquared(targetPosition);
        boolean closeEnough = distanceSquared <= squared(attack.range());
        double spacingRange = challenge ? attack.range() : attack.preferredRange();
        boolean fieldRanged = !challenge
                && (attack.kind() == NormalAttack.Kind.RANGED || attack.kind() == NormalAttack.Kind.MAGIC);
        double holdRange = fieldRanged
                ? definition.projectile() == null ? spacingRange + RANGED_RETREAT_BUFFER : definition.projectile().activationRange()
                : attack.range();
        boolean canHold = fieldRanged && distanceSquared <= squared(holdRange);
        boolean visible = (closeEnough || canHold) && hasLineOfSight(target);
        Pos retreat = target instanceof Player && (fieldRanged || closeEnough && visible)
                ? rangedRetreat(targetPosition, attack, spacingRange) : null;
        if (retreat != null) {
            if (lastPathDestination != null && !retreating) stopCurrentPath(tick);
            if (tick >= nextPath && (!retreating || getNavigator().isComplete()
                    || retreat.distanceSquared(lastPathDestination) >= 1)) {
                follow(retreat, .25d, tick);
                retreating = true;
            }
        } else if (visible && (fieldRanged ? canHold : closeEnough)) {
            if (lastPathDestination != null) stopCurrentPath(tick);
        } else {
            if (retreating) stopCurrentPath(tick);
            if (tick >= nextPath && (lastPathDestination == null
                    || targetPosition.distanceSquared(lastPathDestination) >= 1
                    || getNavigator().isComplete() || tick >= pathStaleAt)) {
                follow(targetPosition, Math.max(.5d, holdRange * .75d), tick);
            }
        }
        if (closeEnough && visible && tick >= nextAttack && attack.interval() > 0 && attack.power() > 0) {
            nextAttack = tick + attack.interval();
            swingMainHand();
            LivingEntity victim = target;
            victim.scheduler().scheduleNextTick(() -> attack(victim, attack));
        }
    }

    private boolean projectileSkill(LivingEntity target, long tick) {
        var skill = definition.projectile();
        if (SkillConditions.bound(this) || SkillConditions.has(this, SkillConditions.Type.FROZEN)) {
            projectileCast = null;
            return false;
        }
        if (projectileCast == null && tick >= nextProjectileCast && target instanceof Player player
                && getPosition().distanceSquared(player.getPosition()) <= squared(skill.activationRange())
                && hasLineOfSight(player)) {
            var origin = getPosition().add(0, 1.35d, 0);
            var look = player.getPosition().add(0, player.getEyeHeight(), 0).sub(origin).asVec();
            if (look.lengthSquared() <= 1e-6) return false;
            long time = (long) Math.ceil(skill.castTicks() * SkillConditions.castTimeMultiplier(this));
            nextProjectileCast = tick + Math.min(Long.MAX_VALUE - tick, Math.max(1L, skill.cooldownTicks()));
            projectileCast = new ProjectileCast(player, origin, look.normalize(), tick, tick + Math.min(Long.MAX_VALUE - tick, time));
        }
        var cast = projectileCast;
        if (cast == null) return false;
        var instance = getInstance();
        if (!canProjectileHit(cast.target(), instance)) {
            projectileCast = null;
            return false;
        }
        if (lastPathDestination != null) stopCurrentPath(tick);
        if (tick >= cast.releaseTick()) {
            projectileCast = null;
            MobProjectileFlight.launch(this, instance, cast.origin(), cast.direction(), skill,
                    player -> canProjectileHit(player, instance), player -> {
                        if (applyAttack(player, definition.offense(), skill.damageRatio()) && skill.weaknessChance() > 0)
                            SkillConditions.applyMobWeakness(this, player, skill.weaknessChance(),
                                    skill.weaknessTicks(), skillStats(), conditionStats.apply(player));
                    });
        }
        return true;
    }

    private int projectileCastProgress(long tick) {
        var cast = projectileCast;
        if (cast == null || tick >= cast.releaseTick()) return -1;
        double progress = (tick - cast.startTick()) / (double) Math.max(1L, cast.releaseTick() - cast.startTick());
        return (int) Math.round(Math.clamp(progress, 0d, 1d) * 12d);
    }

    private boolean canProjectileHit(Player player, Instance instance) {
        return instance != null && player.getInstance() == instance && available(player) && eligible.test(player);
    }

    private void stopCurrentPath(long tick) {
        clearPath();
        // 完了した追跡の再探索間隔を引き継がない。射程端や遮蔽物で往復しても毎tickは探索しない。
        nextPath = Math.min(nextPath, tick + PATH_RESUME_INTERVAL);
    }

    private Pos rangedRetreat(Pos target, MobMaster.Offense attack, double spacingRange) {
        if (attack.kind() != NormalAttack.Kind.RANGED && attack.kind() != NormalAttack.Kind.MAGIC
                || definition.behavior().speed() <= 0) return null;
        Pos current = getPosition();
        if (Math.abs(current.y() - target.y()) > RANGED_VERTICAL_LIMIT) return null;
        double dx = current.x() - target.x(), dz = current.z() - target.z();
        double distance = Math.hypot(dx, dz);
        if (distance < .0001 || distance >= spacingRange - RANGED_RETREAT_BUFFER) return null;
        // Paper と同様に移動用の間合いを使い、現在地と同じ高さにある既ロード領域だけを使う。
        // 経路はブロック単位で終端を判定するため、終端を少し先に置いて射程帯へ入った時点で止める。
        double step = (spacingRange - distance + .75) / distance;
        var goal = current.add(dx * step, 0, dz * step);
        if (validRetreatGoal(goal)) return goal;
        step = (spacingRange - distance) / distance;
        goal = current.add(dx * step, 0, dz * step);
        return validRetreatGoal(goal) ? goal : null;
    }

    private boolean validRetreatGoal(Pos goal) {
        return goal.distanceSquared(home) <= squared(definition.behavior().leash()) && getInstance().isChunkLoaded(goal);
    }

    private static final class CombatGroundFollower extends GroundNodeFollower {
        private final CombatMob mob;

        CombatGroundFollower(CombatMob mob) {
            super(mob);
            this.mob = mob;
        }

        @Override
        public void jump(Point node, Point lookAt) {
            if (!mob.isOnGround()) return;
            Instance world = mob.getInstance();
            double rise = node.y() - mob.getPosition().y();
            if (world == null || rise <= 0 || rise > 1.01 || !world.isChunkLoaded(node)) {
                super.jump(node, lookAt);
                return;
            }
            // GroundNodeFollower は引数を2.5倍する。通常0.42、下段ハーフは0.32ブロック/tick。
            jump(isLowerSlabNode(node) ? 2.56f : 3.36f);
        }

        @Override
        public boolean isAtPoint(Point node) {
            if (super.isAtPoint(node)) return true;
            var at = mob.getPosition();
            // 下段ハーフの床はYが0.5下にある。着地したらノードを進め、同じ段を跳び直さない。
            return mob.isOnGround() && at.blockX() == node.blockX() && at.blockZ() == node.blockZ()
                    && Math.abs(at.y() - (node.y() - .5)) < .01 && isLowerSlabNode(node);
        }

        private boolean isLowerSlabNode(Point node) {
            Instance world = mob.getInstance();
            if (world == null || !world.isChunkLoaded(node)) return false;
            Block floor = world.getBlock(node.blockX(), node.blockY() - 1, node.blockZ());
            return floor.key().value().endsWith("_slab") && "bottom".equals(floor.getProperty("type"));
        }
    }

    /** GroundNodeFollower の位置更新と向き制御を分離し、移動パケットで頭の角度を上書きしない。 */
    @Override
    public void refreshPosition(Pos next) {
        if (updatingNativeMovement) super.refreshPosition(next, true);
        else super.refreshPosition(next);
    }

    private void orient(Pos before, LivingEntity target) {
        Pos now = getPosition();
        double dx = now.x() - before.x(), dz = now.z() - before.z();
        boolean moving = dx * dx + dz * dz > .000025;
        float body = now.yaw();
        if (moving)
            body = turn(body, before.withLookAt(now.withY(before.y())).yaw(), BODY_TURN_PER_TICK);
        float wantedHead = body, wantedPitch = 0;
        if (target != null) {
            Pos eyes = now.add(0, getEyeHeight(), 0);
            Pos targetEyes = target.getPosition().add(0, target.getEyeHeight(), 0);
            if (eyes.distanceSquared(targetEyes) > .000001) {
                var aim = eyes.withLookAt(targetEyes);
                wantedHead = aim.yaw();
                wantedPitch = aim.pitch();
            }
            if (!moving && Math.abs(Math.IEEEremainder(wantedHead - body, 360)) > 60)
                body = turn(body, wantedHead, BODY_TURN_PER_TICK);
        }
        float head = turn(getHeadRotation(), wantedHead, HEAD_TURN_PER_TICK);
        float pitch = now.pitch() + Math.clamp(wantedPitch - now.pitch(), -8f, 8f);
        if (Math.abs(Math.IEEEremainder(body - now.yaw(), 360)) >= .25 || Math.abs(pitch - now.pitch()) >= .25
                || Math.abs(Math.IEEEremainder(head - getHeadRotation(), 360)) >= .25)
            setView(body, pitch, head);
    }

    private static float turn(float from, float to, float limit) {
        return from + (float) Math.clamp(Math.IEEEremainder(to - from, 360), -limit, limit);
    }

    private void clearPath() {
        getNavigator().reset();
        lastPathDestination = null;
        retreating = false;
    }

    private void idleWander(long tick, MobMaster.Behavior behavior) {
        if (wandering) {
            if (tick >= wanderExpires || getNavigator().isComplete()) endWander(tick);
            return;
        }
        if (tick < wanderAt || tick < nextPath) return;
        var random = ThreadLocalRandom.current();
        double radius = Math.min(behavior.wanderRadius(), behavior.leash());
        double angle = random.nextDouble(2.0 * Math.PI);
        double distance = radius * random.nextDouble(.45, .9);
        Pos destination = home.add(Math.cos(angle) * distance, 0, Math.sin(angle) * distance);
        wanderAt = tick + random.nextInt(20, 61);
        // 徘徊のために未ロードチャンクを開かず、次の待機時に別の方向を試す。
        if (distance < .5 || !getInstance().isChunkLoaded(destination)) return;
        getNavigator().reset();
        if (getNavigator().setPathTo(destination, .5, Math.max(4, Math.min(64, radius * 2)), 6, null)) {
            getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(.23d * behavior.speed() * behavior.wanderSpeed() / 100d);
            wandering = true;
            wanderExpires = tick + WANDER_PATH_TICKS;
        }
    }

    private void endWander(long tick) {
        getNavigator().reset();
        getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(.23d * definition.behavior().speed() / 100d);
        wandering = false;
        wanderAt = tick + ThreadLocalRandom.current().nextInt(20, 61);
    }

    private void follow(Pos destination, double distance, long tick) {
        nextPath = tick + PATH_INTERVAL;
        pathStaleAt = tick + PATH_STALE_TICKS;
        lastPathDestination = destination;
        getNavigator().setPathTo(destination, distance, Math.max(PATH_INTERVAL, definition.behavior().leash()),
                12, null);
    }

    private void attack(LivingEntity target, MobMaster.Offense attack) {
        if (isDead() || isRemoved() || !canReachTarget(target) || !hasLineOfSight(target)
                || getPosition().distanceSquared(target.getPosition()) > squared(attack.range())) return;
        if (SkillConditions.bound(this) || SkillConditions.has(this, SkillConditions.Type.FROZEN)) return;
        applyAttack(target, attack, 1d);
    }

    private boolean applyAttack(LivingEntity target, MobMaster.Offense attack, double ratio) {
        CombatDefense defense = target instanceof Player player ? playerDefense.apply(player)
                : target instanceof CombatMob mob ? mob.defense() : CombatDefense.NONE;
        var random = ThreadLocalRandom.current();
        double power = attack.power() * attackScale * ratio;
        double armor = defense.effective(attack.kind(), 0, 0);
        var log = CombatLog.attack(attack.kind(), java.util.List.of("NONE"), power, armor, armor, attack.accuracy(), defense.evasion());
        if (random.nextDouble(100) >= defense.hitChance(attack.accuracy())) {
            if (target instanceof Player viewer) log.miss(viewer, false);
            return false;
        }
        double damage = power * defense.damageMultiplier(power, attack.kind(), 0d, 0d);
        damage *= SkillConditions.damageMultiplier(this);
        boolean critical = random.nextDouble(100) < attack.criticalRate();
        if (critical) damage *= attack.criticalMultiplier();
        if (damage > 0d && Double.isFinite(damage)) {
            var eventDamage = Damage.fromEntity(this, (float) Math.min(damage, Float.MAX_VALUE));
            eventDamage.setTag(CombatLog.ATTACK, log);
            double before = target.getHealth();
            boolean hit = target.damage(eventDamage);
            if (hit && target instanceof Player victim && target.getHealth() < before)
                PlayerActivityEvents.mobHit(victim, definition.id(), definition.historyName(),
                        before - Math.max(0, target.getHealth()), target.isDead() || target.getHealth() <= 0);
            double absorbed = eventDamage.getTag(CombatLog.ABSORBED);
            if ((hit || absorbed > 0) && target instanceof Player viewer)
                log.hit(viewer, false, Math.max(0, before - target.getHealth()), absorbed, critical,
                        before, target.getHealth(), CombatLog.maximum(target));
            return (hit && target.getHealth() < before) || absorbed > 0;
        }
        return false;
    }

    private boolean canReachTarget(LivingEntity entity) {
        if (entity == null || entity.isDead() || entity.isRemoved() || entity.getInstance() != getInstance()) return false;
        return entity instanceof Player player
                ? canTarget(player, core == null ? definition.behavior().deaggro() : retaliationRange)
                : core != null && entity == core.get();
    }

    private boolean canTarget(Player player, double range) {
        return available(player) && eligible.test(player) && player.getInstance() == getInstance()
                && player.getPosition().distanceSquared(getPosition()) <= squared(range)
                && player.getPosition().distanceSquared(home) <= squared(definition.behavior().leash());
    }

    static boolean available(Player player) {
        return player.isOnline() && player.isActive() && !player.isDead() && !player.isInvulnerable()
                && (player.getGameMode() == GameMode.SURVIVAL || player.getGameMode() == GameMode.ADVENTURE);
    }

    private static double squared(double value) { return value * value; }
}
