package dev.astralrecord.server.feature.mob;

import dev.astralrecord.server.feature.challenge.boss.BedrockBossBody;
import dev.astralrecord.server.feature.challenge.boss.selenea.SeleneaChallengeFight;
import dev.astralrecord.server.feature.challenge.boss.sunbird.SunbirdJavaBody;
import dev.astralrecord.server.feature.challenge.boss.morgras.MorgrasJavaBody;
import dev.astralrecord.server.feature.challenge.boss.morgras.MorgrasSlamFight;
import dev.astralrecord.server.feature.challenge.boss.morgras.MorgrasRitualFight;
import dev.astralrecord.server.feature.challenge.boss.sunbird.SunbirdArenaFight;
import dev.astralrecord.server.feature.combat.CombatLog;
import dev.astralrecord.server.feature.account.history.PlayerActivityEvents;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.feature.challenge.ChallengeLoot;
import dev.astralrecord.server.feature.combat.CombatDefense;
import dev.astralrecord.server.feature.combat.NormalAttack;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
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
import net.minestom.server.entity.pathfinding.PPath;
import net.minestom.server.network.packet.server.play.DamageEventPacket;
import net.minestom.server.network.packet.server.play.EntityHeadLookPacket;
import net.minestom.server.network.packet.server.play.EntityRotationPacket;
import net.minestom.server.property.ServerProperties;
import net.minestom.server.utils.PacketViewableUtils;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.ListenerHandle;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerDeathEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.EntityTracker;
import net.minestom.server.tag.Tag;
import net.minestom.server.item.ItemStack;

/** 配置から出現し、自身のtickで追跡と通常攻撃を行う戦闘Mob。 */
public final class CombatMob extends EntityCreature {
    public record AttackEvaded(Player player, CombatMob attacker) implements Event {}

    public interface PreviewPetTarget {
        Player owner();
        CombatDefense defense();
        void hit(CombatMob source, double damage);
        default void emberHit(CombatMob source, double damage, long frozenTicks, double frozenChance,
                              long burningTicks, double burningChance) { hit(source, damage); }

    }

    public static final Tag<PreviewPetTarget> PREVIEW_PET_TARGET = Tag.Transient("astralrecord.pet.preview.mob_target");
    public static final Tag<Boolean> PREVIEW_PET_WORLD =
            Tag.<Boolean>Transient("astralrecord.pet.preview.world").defaultValue(false);

    private static final Tag<Boolean> NORMAL_DAMAGE_REDUCTION_PENDING =
            Tag.<Boolean>Transient("astralrecord.mob.normal_damage_reduction_pending").defaultValue(false);

    public static boolean normalDamageReductionPending(Damage damage) {
        return damage.getAttacker() instanceof CombatMob && damage.getTag(NORMAL_DAMAGE_REDUCTION_PENDING);
    }

    private static final double PAPER_GROUND_DRAG = .6d * .91d;
    private static final int PATH_INTERVAL = 20;
    private static final double MAX_SPAWN_VERTICAL_DISTANCE = 8d;
    private static final int PATH_RESUME_INTERVAL = 3;
    private static final int OBSTRUCTED_PURSUIT_SPREAD_TICKS = 10;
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
    private Function<Player, Map<String, Double>> fieldSpellStats;
    private Function<Player, Map<String, Double>> fieldConditionStats;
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
    private boolean fieldLeashed;
    private java.util.concurrent.CompletableFuture<Void> verticalReturn;
    private boolean defeatClaimed;
    private boolean suppressNativeDeath;
    private long nextPath;
    private long pathStaleAt;
    private Pos lastPathDestination;
    private boolean retreating;
    private LivingEntity pathTarget;
    private boolean initialPursuit;
    private long pursuitNotBefore;
    private boolean updatingNativeMovement;
    private boolean orientingMob;
    private long wanderAt;
    private long wanderExpires;
    private boolean wandering;
    private long nextAttack;
    private long nextBowCast;
    private BowCast bowCast;
    private long nextGroveCast;
    private GroveCast groveCast;
    private boolean preferGrove;
    private SunbirdArenaFight sunbirdFight;
    private volatile ManagedMobFight managedFight;
    private volatile ManagedMobRetirement managedFightRetirement;
    private Consumer<RuntimeException> managedFightFailure;
    private enum ManagedFightState { UNMANAGED, RUNNING, STOPPED }
    // Normal attacks queued before opt-in can be evaluated on the victim's owner.
    private volatile ManagedFightState managedFightState = ManagedFightState.UNMANAGED;
    private SeleneaChallengeFight seleneaFight;
    private boolean seleneaSupportAnchor;
    private boolean seleneaSupportRemnant;
    private BedrockBossBody bedrockBossBody;
    private SunbirdJavaBody sunbirdJavaBody;
    private MorgrasJavaBody morgrasJavaBody;
    private MorgrasSlamFight morgrasSlam;
    private MorgrasRitualFight morgrasRitual;

    private record BowCast(LivingEntity target, Pos origin, Vec direction, long startTick, long releaseTick,
                           MobTelegraph.Lane lane) {}
    private record GroveCast(LivingEntity target, long startTick, long releaseTick) {}

    private final MobOverhead overhead = new MobOverhead();
    private final MobTelegraph telegraph = new MobTelegraph();
    private volatile Predicate<Player> combatCues = player -> false;
    private volatile boolean healthInBossBar;
    private final MobShield shield;
    private volatile Player tauntedBy;
    private volatile long tauntedUntil;

    private FishingCombatBinding fishingCombat;

    public record ShieldPortion(double health, double shield) {}

    CombatMob(MobMaster.FieldDefinition field, Pos home, Predicate<Player> eligible,
              Function<Player, CombatDefense> playerDefense) {
        this(field.mob(), home, eligible, playerDefense, false, field.loot(), null, 1, 1, 0, 0, null);
        category = field.category();
        experience = field.experience();
        drops = field.drops().deepCopy();
        field.equipment().project(this);
    }

    CombatMob(MobMaster.FieldDefinition field, Pos home, Predicate<Player> eligible,
              Function<Player, CombatDefense> playerDefense, Function<Player, Map<String, Double>> fieldSpellStats) {
        this(field, home, eligible, playerDefense);
        this.fieldSpellStats = fieldSpellStats;
    }

    private CombatMob(MobMaster.Definition definition, Pos home, Predicate<Player> eligible,
                      Function<Player, CombatDefense> playerDefense, boolean challenge, MobMaster.FieldDrops fieldLoot,
                      Supplier<CombatMob> core,
                      double healthScale, double attackScale, int retaliationTicks, double retaliationRange,
                      MobShield configuredShield) {
        super(definition.type());
        // 確定した命中情報を読み取れるよう同tickは残し、次のtickで死亡演出待ちをせず消す。
        setRemovalAnimationDelay(1);
        this.definition = definition;
        this.home = home;
        this.eligible = eligible;
        this.playerDefense = playerDefense;
        this.challenge = challenge;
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
        shield = configuredShield == null ? MobShield.from(null, definition.stats()) : configuredShield;
        var movement = getAttribute(Attribute.MOVEMENT_SPEED);
        movement.setBaseValue(groundMovementSpeed(movement.getBaseValue(), definition.behavior()));
        getNavigator().setNodeGenerator(MobGroundPath::new);
        getNavigator().setNodeFollower(() -> new MobGroundPath.Follower(this));
        heal();
    }

    private static double groundMovementSpeed(double nativeSpeed, MobMaster.Behavior behavior) {
        if (behavior.speed() <= 0) return 0;
        if (nativeSpeed == Attribute.MOVEMENT_SPEED.defaultValue()) {
            // 汎用属性値を使う種の地上歩行は、ゾンビの種別速度を基準にする。
            nativeSpeed = EntityType.ZOMBIE.defaultAttributes().get(Attribute.MOVEMENT_SPEED);
        }
        // Paper は地上経路全体で idle.speed を使い、同じ速度を前進入力と加速度の係数に使う。
        double pathMultiplier = Math.clamp(.9d * behavior.wanderSpeed() * behavior.speed() / 100d, .05d, 2.5d);
        double moveSpeed = nativeSpeed * pathMultiplier;
        // 通常の床での定常速度を、Minestom が直接進むブロック/tick に換算する。
        return moveSpeed * Math.min(moveSpeed, 1d) / (1d - PAPER_GROUND_DRAG);
    }

    public void enableBedrockBossBody() {
        if (challenge && bedrockBossBody == null) bedrockBossBody = BedrockBossBody.attach(definition.id(), this);
    }

    public void useVerifiedSeleneaBedrockPack(Predicate<Player> ready) {
        if (bedrockBossBody != null && "selenea_eclipse_witch".equals(mobId()))
            bedrockBossBody.useVerifiedSeleneaReadiness(ready);
    }

    public void enableSunbirdJavaBody(java.util.function.Predicate<Player> ready) {
        if (challenge && sunbirdJavaBody == null) sunbirdJavaBody = new SunbirdJavaBody(ready);
    }

    public void enableMorgrasJavaBody(java.util.function.Predicate<Player> ready) {
        if (challenge && morgrasJavaBody == null) morgrasJavaBody = new MorgrasJavaBody(ready);
    }

    public void attachMorgrasSlam(MorgrasSlamFight fight) {
        if (!challenge || morgrasSlam != null || managedFightState != ManagedFightState.UNMANAGED) throw new IllegalStateException("同じボスに複数の専用戦闘を接続できません");
        morgrasSlam = java.util.Objects.requireNonNull(fight);
    }

    public void attachSunbirdFight(SunbirdArenaFight fight) {
        if (!challenge || sunbirdFight != null || managedFightState != ManagedFightState.UNMANAGED)
            throw new IllegalStateException("同じボスに複数の専用戦闘を接続できません");
        sunbirdFight = java.util.Objects.requireNonNull(fight);
    }

    /**
     * Explicit owner-thread content controller. Callers select approved content before attaching.
     * The owner applies actions and visuals; closing or reporting failure must not record a defeat.
     */
    public interface ManagedMobFight {
        void tick(long tick);
        /**
         * Reads only an already-published volatile or atomic phase flag. May run off the owner
         * thread or while the mob monitor is held; must not block, evaluate scripts, mutate or throw.
         */
        default boolean immune() { return false; }
        default void onDamaged(double amount, UUID attackerId) {}
        void close();
    }

    /** Trusted content registration only, before the entity is exposed to any instance. */
    public void attachManagedFight(ManagedMobFight fight, Consumer<RuntimeException> onFailure) {
        if (!challenge || getInstance() != null || isDead() || isRemoved() || sunbirdFight != null
                || morgrasSlam != null || morgrasRitual != null || seleneaFight != null
                || managedFightState != ManagedFightState.UNMANAGED)
            throw new IllegalStateException("管理戦闘を接続できません");
        java.util.Objects.requireNonNull(fight);
        java.util.Objects.requireNonNull(onFailure);
        stopManagedFightMovement();
        managedFightFailure = onFailure;
        managedFight = fight;
        managedFightRetirement = new ManagedMobRetirement();
        managedFightState = ManagedFightState.RUNNING;
    }

    /** フィールド・ダンジョン・ボス共通で TypeScript コントローラを接続する。既存の専用ボス制御がある場合は接続しない。 */
    public boolean attachDynamicScript(ManagedMobFight fight) {
        if (isDead() || isRemoved() || sunbirdFight != null
                || morgrasSlam != null || morgrasRitual != null || seleneaFight != null
                || managedFightState != ManagedFightState.UNMANAGED) {
            return false;
        }
        java.util.Objects.requireNonNull(fight);
        stopManagedFightMovement();
        managedFightFailure = ignored -> {};
        managedFight = fight;
        managedFightRetirement = new ManagedMobRetirement();
        managedFightState = ManagedFightState.RUNNING;
        return true;
    }

    /** Nonblocking owner dispatch. A completed receipt is still usable after the entity scheduler stops. */
    public CompletionStage<Void> retireManagedFightOnOwner() {
        var retirement = managedFightRetirement;
        if (retirement == null)
            return CompletableFuture.failedStage(new IllegalStateException("管理戦闘の撤収証跡が未登録です"));
        return retirement.request(this::hasManagedFightOwner, scheduler()::scheduleNextTick, this::ownsManagedFightTick, this::remove);
    }

    private boolean hasManagedFightOwner() {
        return getInstance() != null && acquirable().assignedThread() != null;
    }

    private boolean ownsManagedFightTick() {
        // isLocal() treats an unassigned entity's creating thread as local; that isn't a tick owner.
        return Thread.currentThread() == acquirable().assignedThread();
    }

    private void stopManagedFightMovement() {
        clearPath();
        setTarget(null);
        pathTarget = null;
        tauntedBy = null;
        setVelocity(Vec.ZERO);
    }

    private boolean tickManagedFight(long tick) {
        if (managedFightState == ManagedFightState.STOPPED) return true;
        var fight = managedFight;
        if (fight == null) return false;
        var retirement = managedFightRetirement;
        if (retirement != null && (retirement.rejectedWithoutOwner() || !ownsManagedFightTick())) return true;
        try {
            fight.tick(tick);
        } catch (RuntimeException failed) {
            var report = managedFightFailure;
            // Retire before callbacks. Failure is not a kill: the run owns its outcome and reclamation.
            closeManagedFight(failed);
            stopManagedFightMovement();
            setNoGravity(true);
            System.getLogger(CombatMob.class.getName()).log(System.Logger.Level.WARNING,
                    "管理戦闘を安全停止しました", failed);
            if (report != null) {
                try {
                    report.accept(failed);
                } catch (RuntimeException reporting) {
                    System.getLogger(CombatMob.class.getName()).log(System.Logger.Level.WARNING,
                            "管理戦闘停止を通知できませんでした", reporting);
                }
            }
        }
        return true;
    }

    private void closeManagedFight(RuntimeException failure) {
        var fight = managedFight;
        if (fight == null) return;
        managedFightState = ManagedFightState.STOPPED;
        managedFight = null;
        managedFightFailure = null;
        var retirement = managedFightRetirement;
        try {
            fight.close();
            if (retirement != null) retirement.controllerClosed();
        } catch (RuntimeException closing) {
            if (retirement != null) retirement.controllerFailed(closing);
            if (failure != null && failure != closing) failure.addSuppressed(closing);
            else if (failure == null) System.getLogger(CombatMob.class.getName()).log(
                    System.Logger.Level.WARNING, "管理戦闘を解放できませんでした", closing);
        }
    }

    public void attachMorgrasRitual(MorgrasRitualFight ritual) {
        if (!challenge || morgrasRitual != null || managedFightState != ManagedFightState.UNMANAGED) throw new IllegalStateException("duplicate Morgras ritual");
        morgrasRitual = java.util.Objects.requireNonNull(ritual);
    }

    public void attachSeleneaFight(SeleneaChallengeFight fight) {
        if (!challenge || seleneaFight != null || managedFightState != ManagedFightState.UNMANAGED) throw new IllegalStateException("duplicate Selenea fight");
        seleneaFight = java.util.Objects.requireNonNull(fight);
    }

    private double seleneaIncomingFactor() { return seleneaFight == null ? 1 : seleneaFight.incomingDamageFactor(); }

    /** Minestom's SCALE attribute changes the client appearance, not the server bounding box. */
    public void setCombatPresentationScale(double next) {
        if(!Double.isFinite(next) || next<=0) throw new IllegalArgumentException("Invalid combat scale");
        var attribute=getAttribute(Attribute.SCALE);
        double old=attribute.getBaseValue();
        if(Double.compare(next,old)==0) return;
        double ratio=next/(old>0 && Double.isFinite(old) ? old : 1);
        var box=getBoundingBox();
        setBoundingBox(new net.minestom.server.collision.BoundingBox(
                box.relativeStart().mul(ratio),box.relativeEnd().mul(ratio)));
        attribute.setBaseValue(next);
    }

    /** Constructs a staged, anchored native page from its own master, without challenge foe registration. */
    public static CombatMob seleneaSupport(JsonObject master, int level, Pos anchor, Predicate<Player> eligible,
                                           Function<Player, CombatDefense> defense, double maximum, boolean remnant) {
        final MobMaster.ChallengeDefinition parsed;
        try {
            parsed = MobMaster.challenge(master,level);
        } catch (IOException ex) {
            throw new IllegalArgumentException("Invalid Selenea support master",ex);
        }
        String id=parsed.mob().id();
        if (!java.util.Set.of("selenea_ward_page","selenea_lunar_page","selenea_wrath_page","selenea_mercy_page").contains(id)
                || !(maximum>0) || !Double.isFinite(maximum) || !(parsed.mob().health()>0)) {
            throw new IllegalArgumentException("Not a valid Selenea page");
        }
        var actor=challenge(master,level,anchor,eligible,defense,null,maximum/parsed.mob().health(),1,0,0);
        actor.seleneaSupportAnchor=true;
        actor.seleneaSupportRemnant=remnant;
        actor.setAutoViewable(false);
        actor.setNoGravity(true);
        if (remnant) {
            actor.setCombatPresentationScale(.6);
            actor.collidesWithEntities=false;
            actor.setInvulnerable(true);
        }
        return actor;
    }

    /** Converts an accepted heal through the challenge mob's own HP scale. */
    public double restoreCombatHealth(double amount) {
        if (!(amount>0) || !Double.isFinite(amount) || isRemoved() || isDead() || getHealth()<=0) return 0;
        double before=currentHealth();
        float ceiling=(float)getAttributeValue(Attribute.MAX_HEALTH);
        setHealth((float)Math.min(ceiling,getHealth()+amount/nativeScale));
        return Math.max(0,currentHealth()-before);
    }

    private boolean phaseImmune() {
        var retirement = managedFightRetirement;
        var controller = managedFight;
        return managedFightState == ManagedFightState.STOPPED || (retirement != null && retirement.rejectedWithoutOwner())
                || (controller != null && controller.immune())
                || sunbirdFight != null && sunbirdFight.immune() || morgrasRitual != null && morgrasRitual.protectedNow()
                || seleneaSupportRemnant || seleneaIncomingFactor() == 0;
    }

    @Override
    public void kill() {
        var retirement = managedFightRetirement;
        if (retirement != null) {
            if (retirement.rejectedWithoutOwner() || isDead() || isRemoved()) return;
            if (!ownsManagedFightTick()) {
                scheduler().scheduleNextTick(this::kill);
                return;
            }
        }
        if (bedrockBossBody != null) bedrockBossBody.close();
        if (sunbirdJavaBody != null) sunbirdJavaBody.close(this);
        if (morgrasJavaBody != null) morgrasJavaBody.close(this);
        if (morgrasSlam != null) morgrasSlam.close();
        if (morgrasRitual != null) morgrasRitual.close();
        if (sunbirdFight != null) sunbirdFight.close();
        closeManagedFight(null);
        if (seleneaFight != null) seleneaFight.close();
        if (challenge) {
            overhead.close();
            telegraph.dispose();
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
        telegraph.dispose();
        MobDeathPresentation.play(instance, origin);
    }

    @Override
    protected void remove(boolean permanent) {
        var retirement = managedFightRetirement;
        if (retirement == null) {
            removeMob(permanent);
            return;
        }
        if (isRemoved()) return;
        if (!ownsManagedFightTick()) {
            retirement.request(this::hasManagedFightOwner, scheduler()::scheduleNextTick, this::ownsManagedFightTick, () -> remove(permanent));
            return;
        }
        retirement.beginPhysicalRemoval();
        try {
            removeMob(permanent);
            retirement.physicalRemoval(isRemoved() && getInstance() == null);
        } catch (RuntimeException failure) {
            retirement.failed(failure);
            throw failure;
        }
    }

    private void removeMob(boolean permanent) {
        if (bedrockBossBody != null) bedrockBossBody.close();
        if (sunbirdJavaBody != null) sunbirdJavaBody.close(this);
        if (morgrasJavaBody != null) morgrasJavaBody.close(this);
        if (morgrasSlam != null) morgrasSlam.close();
        if (morgrasRitual != null) morgrasRitual.close();
        if (sunbirdFight != null) sunbirdFight.close();
        closeManagedFight(null);
        if (seleneaFight != null) seleneaFight.close();
        overhead.close();
        if (permanent) telegraph.dispose();
        else telegraph.close();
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
        JsonObject source = parsed.source();
        var mob = new CombatMob(parsed.mob(), home, eligible, defense, true, null, core, healthScale, attackScale,
                (int) Math.min(Integer.MAX_VALUE, retaliationSeconds * 20L), retaliationRange,
                MobShield.from(source.get("shield"), parsed.mob().stats()));
        if (source.get("category") instanceof JsonPrimitive category)
            mob.category = category.getAsString();
        if (source.get("drops") instanceof JsonObject drops) {
            mob.drops = drops.deepCopy();
            if (drops.get("exp") instanceof JsonPrimitive exp) mob.experience = Math.max(0, exp.getAsLong());
        }
        mob.setCombatPresentationScale(parsed.scale());
        MobEquipment.from(source).project(mob);
        return mob;
    }

    public static CombatMob defenseCore(Pos point, Component name, double health, double defense) {
        var stats = new CombatDefense(0, defense, 0, 0, 0);
        var definition = new MobMaster.Definition("defense_objective", 1, EntityType.ARMOR_STAND, name, health, stats,
                new MobMaster.Behavior(0, 0, 0, true, 0),
                new MobMaster.Offense(NormalAttack.Kind.MELEE, 0, 0, 0, 1, 0, 0));
        var core = new CombatMob(definition, point, player -> false, ignored -> CombatDefense.NONE,
                true, null, null, 1, 1, 0, 0, null);
        core.showHealthInBossBar();
        core.setNoGravity(true);
        core.getAttribute(Attribute.KNOCKBACK_RESISTANCE).setBaseValue(1);
        return core;
    }

    /** 釣り専用個体。移動・寿命は魚の Scene が管理し、通常報酬の対象にはしない。 */
    public static CombatMob fishing(EntityType type, Component name, double health, Pos home, Player owner,
                                    Function<Entity, Player> petOwner) {
        var definition = new MobMaster.Definition("fishing_catch", 1, type, name, health, CombatDefense.NONE,
                new MobMaster.Behavior(0, 0, 0, true, 0),
                new MobMaster.Offense(NormalAttack.Kind.MELEE, 0, 0, 0, 1, 0, 0));
        var mob = new CombatMob(definition, home, player -> player == owner, ignored -> CombatDefense.NONE,
                true, null, null, 1, 1, 0, 0, null);
        mob.fishingCombat = new FishingCombatBinding(owner, petOwner);
        mob.showHealthInBossBar();
        return mob;
    }

    public boolean isFishingMob() { return fishingCombat != null; }

    public Runnable registerFishingCombat(Player owner, BooleanSupplier hittable, DoubleConsumer health,
                                          Runnable defeated) {
        if (fishingCombat == null || isDead() || isRemoved())
            throw new IllegalStateException("釣りの戦闘個体ではありません");
        var token = fishingCombat.register(owner, hittable, health, defeated);
        try {
            health.accept(currentHealth());
        } catch (RuntimeException failure) {
            fishingCombat.close(token);
            throw failure;
        }
        return () -> fishingCombat.close(token);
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

    public boolean canBeAttackedBy(Player player) {
        if (fishingCombat != null) return fishingCombat.canAttack(player, this);
        return !phaseImmune() && (!challenge || eligible.test(player))
                && (seleneaFight==null || seleneaFight.canReceiveAttackFrom(player));
    }
    public float currentHealth() { return (float) toCombatHealth(getHealth()); }
    public double maximumHealth() { return toCombatHealth(getAttributeValue(Attribute.MAX_HEALTH)); }

    /** Minestom の HP や命中処理後のダメージを、戦闘で使う尺度へ戻す。 */
    public double toCombatHealth(double nativeAmount) { return nativeAmount * nativeScale; }
    public double healthRatio() { return Math.clamp(getHealth() / getAttributeValue(Attribute.MAX_HEALTH), 0, 1); }

    @Override
    public boolean damage(Damage damage) {
        if (fishingCombat != null && !fishingCombat.canAttack(damage.getAttacker(), this)) return false;
        if (phaseImmune()) return false;
        if (challenge) {
            if (damage.getAttacker() instanceof Player player && !canBeAttackedBy(player)) return false;
            double nativeDamage = damage.getAmount() / nativeScale * seleneaIncomingFactor();
            if (morgrasRitual != null && nativeDamage > 0) {
                nativeDamage = morgrasRitual.limitNativeDamage(nativeDamage);
                if (nativeDamage <= 0) return false;
            }
            damage.setAmount((float)nativeDamage);
        }
        float before = getHealth();
        boolean applied = super.damage(damage);
        if (applied && getHealth() < before) {
            MobHurtPresentation.playSound(this);
            if (!challenge && !isDead()) MobHurtPresentation.play(this);
            var fight = managedFight;
            if (fight != null && !isDead()) {
                double dealt = (before - getHealth()) * nativeScale;
                UUID attackerId = damage.getAttacker() != null ? damage.getAttacker().getUuid() : null;
                fight.onDamaged(dealt, attackerId);
            }
        }
        if (applied && fishingCombat != null) fishingCombat.hit(currentHealth(), isDead());
        if (applied && !isDead() && seleneaFight != null) seleneaFight.hurt(getAliveTicks());
        if (applied && !isDead() && sunbirdJavaBody != null) sunbirdJavaBody.hurt(getAliveTicks());
        if (applied && !isDead() && morgrasJavaBody != null) morgrasJavaBody.hurt(getAliveTicks());
        return applied;
    }

    public String mobId() { return definition.id(); }
    public String historyName() { return definition.historyName(); }
    public int mobLevel() { return definition.level(); }
    public Component displayName() { return definition.name(); }
    public CombatDefense defense() {
        var base=definition.defense();
        double factor=seleneaDefenseFactor();
        if(factor==1) return base;
        return new CombatDefense(base.evasion(),base.general()*factor,base.melee()*factor,base.ranged()*factor,base.magic()*factor);
    }
    public double seleneaDefenseFactor() { return seleneaFight==null ? 1 : seleneaFight.defenseFactor(); }
    public double seleneaOutgoingFactor() { return seleneaFight==null ? 1 : seleneaFight.outgoingFactor(); }
    public Map<String, Double> skillStats() { return definition.stats(); }
    public JsonObject scriptParams() { return definition.scriptParams().deepCopy(); }
    public double attackPower() {
        double base = Math.max(definition.offense().power(), definition.stats().getOrDefault("ATTACK", 10.0));
        return Math.max(1.0, base * attackScale);
    }

    public synchronized ShieldPortion absorbShield(double damage, double multiplier) {
        if (phaseImmune()) return new ShieldPortion(0d, 0d);
        double portion = shield.absorb(damage, multiplier, getAliveTicks());
        if (portion == 0d) return new ShieldPortion(damage, 0d);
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
        var target = getTarget();
        return target instanceof Player player ? canTarget(player, definition.behavior().deaggro())
                : target instanceof LivingEntity pet && canTargetPet(pet, definition.behavior().deaggro());
    }

    /** cues は細いゲージ・詠唱警告・地面の攻撃予告に対応したパックを適用済みの Java 接続。 */
    public void setOverheadPackReadiness(Predicate<Player> ready, Predicate<Player> cues) {
        overhead.setPackReadiness(ready, cues);
        combatCues = cues;
    }

    Predicate<Player> combatCueReadiness() {
        return combatCues;
    }

    public void showHealthInBossBar() {
        healthInBossBar = true;
    }

    @Override
    public void update(long time) {
        try {
            updateCombat(time);
        } finally {
            updateOverhead();
        }
    }

    private synchronized void updateOverhead() {
        if (isDead() || isRemoved() || getInstance() == null) return;
        int castProgress = challenge ? -1 : fieldCastProgress(getAliveTicks());
        String castName = castProgress < 0 ? null : groveCast != null ? "星角の樹光陣"
                : definition.bow() != null ? "狙いを定める" : definition.hex() != null ? "呪灯弾"
                : definition.ember() != null ? "灼氷弾" : "クモ糸射出";
        overhead.update(this, currentHealth(), maximumHealth(), shield.current(), shield.displayCapacity(),
                healthInBossBar, castProgress, castName);
        var cast = bowCast;
        long tick = getAliveTicks();
        telegraph.sync(getViewers(), getInstance(),
                challenge || cast == null || tick >= cast.releaseTick() ? null : cast.lane(), combatCues, tick);
    }

    private void updateCombat(long time) {
        var before = getPosition();
        updatingNativeMovement = true;
        try {
            super.update(time);
        } finally {
            updatingNativeMovement = false;
        }
        if (isDead() || getInstance() == null || fishingCombat != null) return;
        if (tickManagedFight(getAliveTicks())) return;
        if (seleneaSupportAnchor) {
            clearPath();
            if (getVelocity().lengthSquared()>1e-8) setVelocity(Vec.ZERO);
            if (getPosition().distanceSquared(home)>.01 && getInstance().isChunkLoaded(home)) teleport(home);
            return;
        }
        var behavior = definition.behavior();
        long tick = getAliveTicks();
        if (!challenge && Math.abs(getPosition().y() - home.y()) > MAX_SPAWN_VERTICAL_DISTANCE
                && !SkillConditions.movementBlocked(this)) {
            if (wandering) endWander(tick);
            clearPath();
            setTarget(null);
            pathTarget = null;
            tauntedBy = null;
            bowCast = null;
            groveCast = null;
            returningHome = true;
            setVelocity(Vec.ZERO);
            // 旧版の高低差帰還。待機中のモブのために出現チャンクを新規ロードしない。
            if (getInstance().isChunkLoaded(home) && (verticalReturn == null || verticalReturn.isDone()))
                verticalReturn = teleport(home.withView(getPosition()));
            return;
        }
        boolean heldBySelenea = false;
        if (seleneaFight != null) {
            try {
                heldBySelenea = seleneaFight.tick(tick);
                if (!heldBySelenea) seleneaFight = null;
            } catch (RuntimeException failed) {
                var previous = seleneaFight;
                seleneaFight = null;
                if (previous != null) previous.close();
                System.getLogger(CombatMob.class.getName()).log(System.Logger.Level.WARNING,
                        "セレネアの試験用戦闘を終了しました", failed);
            }
        }
        boolean heldBySunbird = false;
        if (sunbirdFight != null) {
            try {
                heldBySunbird = sunbirdFight.tick(tick);
            } catch (RuntimeException failed) {
                var failedFight = sunbirdFight;
                sunbirdFight = null;
                failedFight.close();
                System.getLogger(CombatMob.class.getName()).log(System.Logger.Level.WARNING,
                        "管理戦闘の専用戦闘を終了しました", failed);
            }
        }
        boolean heldByRitual = false;
        if (morgrasRitual != null) {
            try {
                heldByRitual = morgrasRitual.tick(tick);
            } catch (RuntimeException failed) {
                var previous = morgrasRitual;
                morgrasRitual = null;
                previous.close();
                System.getLogger(CombatMob.class.getName()).log(System.Logger.Level.WARNING,
                        "モルグラスの儀式を終了しました", failed);
            }
        }
        if (heldByRitual && morgrasSlam != null) morgrasSlam.interrupt();
        boolean heldByMorgras = false;
        if (!heldByRitual && morgrasSlam != null) {
            try {
                heldByMorgras = morgrasSlam.tick(tick);
            } catch (RuntimeException failed) {
                morgrasSlam.close();
                morgrasSlam = null;
                System.getLogger(CombatMob.class.getName()).log(System.Logger.Level.WARNING,
                        "モルグラスの専用技を終了しました", failed);
            }
        }
        if (bedrockBossBody != null || sunbirdJavaBody != null) {
            var fight = sunbirdFight;
            if (fight == null) {
                if (bedrockBossBody != null) bedrockBossBody.sync(this,
                        seleneaFight != null ? seleneaFight.motion() : morgrasSlam == null ? 0 : morgrasSlam.motion(tick),
                        seleneaFight != null ? seleneaIncomingFactor() == 0 : morgrasRitual != null && morgrasRitual.protectedNow());
                if (sunbirdJavaBody != null) sunbirdJavaBody.close(this);
            } else {
                var delta = getPosition().sub(before);
                var speed = getVelocity();
                boolean moving = delta.x() * delta.x() + delta.z() * delta.z() > .01
                        || speed.x() * speed.x() + speed.z() * speed.z() > 4;
                int motion = fight.motion(tick, moving);
                if (bedrockBossBody != null) bedrockBossBody.sync(this, motion, fight.immune());
                if (sunbirdJavaBody != null) sunbirdJavaBody.sync(this, tick, motion);
            }
        }
        if (morgrasJavaBody != null)
            morgrasJavaBody.sync(this, tick, morgrasSlam == null ? null : morgrasSlam.pose(tick));
        if (heldBySelenea || heldBySunbird || heldByMorgras || heldByRitual) {
            clearPath();
            return;
        }
        // Minestom は update の後に生存 tick を加算する。
        if (!challenge && (tick + 1) % THREAT_DECAY_INTERVAL == 0) decayThreat();
        synchronized (this) {
            shield.update(tick, !SkillConditions.healingBlocked(this));
        }
        if (SkillConditions.movementBlocked(this)) {
            if (SkillConditions.bound(this) || SkillConditions.has(this, SkillConditions.Type.FROZEN)) {
                bowCast = null;
                groveCast = null;
            }
            clearPath();
            if (wandering) endWander(tick);
            return;
        }
        if (!challenge && (fieldLeashed || getPosition().distanceSquared(home) > squared(behavior.leash()))) {
            if (!fieldLeashed) {
                if (wandering) endWander(tick);
                clearPath();
                pathTarget = null;
                bowCast = null;
                groveCast = null;
                fieldLeashed = true;
                nextPath = tick;
            }
            setTarget(null);
            tauntedBy = null;
            orient(before, null);
            if (getPosition().distanceSquared(home) <= 1d) {
                clearAttackers();
                clearPath();
                fieldLeashed = false;
                returningHome = false;
            } else if (shouldRefreshHomePath(tick)) {
                follow(home, .5d, tick);
            }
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
            target = getTarget() instanceof LivingEntity previous && canReachTarget(previous) ? previous : null;
        } else {
            target = getTarget() instanceof Player player && tick < retaliateUntil && canTarget(player, retaliationRange)
                    ? player : core.get();
            if (!canReachTarget(target)) target = null;
        }
        if (core == null && target == null && !behavior.retaliateOnly() && behavior.aggro() > 0d
                && tick % SEARCH_INTERVAL == Math.floorMod(getEntityId(), SEARCH_INTERVAL)) {
            target = nearestTarget(behavior.aggro());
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
        if (morgrasSlam != null && target instanceof Player castTarget && morgrasSlam.tryBegin(castTarget, tick)) {
            clearPath();
            setVelocity(getVelocity().withX(0).withZ(0));
            return;
        }
        if (!challenge && fieldSkill(target, tick)) return;
        if (pathTarget != target) {
            if (pathTarget != null) clearPath();
            pathTarget = target;
            pursuitNotBefore = tick;
            initialPursuit = target != null && !challenge && core == null;
            if (target != null) nextPath = tick;
        }
        if (target == null) {
            if (wanders) idleWander(tick, behavior);
            else if (!atHome && shouldRefreshHomePath(tick)) {
                follow(home, .5d, tick);
            }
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
        double holdRange = !fieldRanged ? attack.range() : definition.bow() != null
                ? definition.bow().activationRange() : definition.hex() != null
                        ? definition.hex().activationRange() : definition.ember() != null
                        ? definition.ember().activationRange() : definition.web() != null
                        ? definition.web().activationRange() : spacingRange + RANGED_RETREAT_BUFFER;
        boolean canHold = fieldRanged && distanceSquared <= squared(holdRange);
        boolean visible = (closeEnough || canHold) && hasLineOfSight(target);
        // 旧版では標的がプレイヤーでも有効な戦闘ペットでも、同じ間合いを取る。
        boolean canSpace = target instanceof Player || fieldRanged && canProjectileHit(target, getInstance());
        Pos retreat = canSpace && (fieldRanged || closeEnough && visible)
                ? rangedRetreat(targetPosition, attack, spacingRange) : null;
        if (retreat != null) {
            finishInitialPursuit(tick);
            if (lastPathDestination != null && !retreating) stopCurrentPath(tick);
            if (tick >= nextPath && (!retreating || getNavigator().isComplete()
                    || retreat.distanceSquared(lastPathDestination) >= 1)) {
                follow(retreat, .25d, tick);
                retreating = true;
            }
        } else if (visible && (fieldRanged ? canHold : closeEnough)) {
            finishInitialPursuit(tick);
            if (lastPathDestination != null) stopCurrentPath(tick);
            if (fieldRanged && canSpace) strafeAtRange(targetPosition, spacingRange, tick);
        } else {
            if (retreating) stopCurrentPath(tick);
            if (shouldRefreshPursuitPath(targetPosition, tick) && initialPursuitReady(target, tick)) {
                // 壁越しに攻撃距離へ入っても到着扱いにせず、視線が通るまで経路を探す。
                double stopDistance = !challenge && (closeEnough || canHold) && !visible
                        ? .5d : Math.max(.5d, holdRange * .75d);
                follow(targetPosition, stopDistance, tick);
            }
        }
        if (closeEnough && visible && tick >= nextAttack && attack.interval() > 0 && attack.power() > 0) {
            nextAttack = tick + attack.interval();
            swingMainHand();
            LivingEntity victim = target;
            victim.scheduler().scheduleNextTick(() -> attack(victim, attack));
        }
    }

    private boolean fieldSkill(LivingEntity target, long tick) {
        boolean ranged = definition.bow() != null || definition.hex() != null || definition.ember() != null || definition.web() != null;
        if (groveCast != null && groveSkill(target, tick)) return true;
        if (bowCast != null && rangedSkill(target, tick)) return true;
        if (preferGrove && definition.grove() != null && groveSkill(target, tick)) return true;
        if (ranged && rangedSkill(target, tick)) return true;
        return !preferGrove && definition.grove() != null && groveSkill(target, tick);
    }

    private boolean groveSkill(LivingEntity target, long tick) {
        var skill = definition.grove();
        var instance = getInstance();
        var cast = groveCast;
        if (cast != null) {
            if (!canProjectileHit(cast.target(), instance)) {
                groveCast = null;
                return false;
            }
            if (lastPathDestination != null) stopCurrentPath(tick);
            if (tick >= cast.releaseTick()) {
                groveCast = null;
                launchGrove(instance, cast.target(), skill);
            }
            return true;
        }
        if (tick < nextGroveCast || target == null || !canProjectileHit(target, instance)) return false;
        var from = getPosition();
        var to = target.getPosition();
        double x = from.x() - to.x(), z = from.z() - to.z();
        if (Math.abs(from.y() - to.y()) > 1.25 || x * x + z * z > squared(skill.activationRange())) return false;
        long castTicks = (long) Math.ceil(skill.castTicks() * SkillConditions.castTimeMultiplier(this));
        if (castTicks == 0) {
            if (!launchGrove(instance, target, skill)) return false;
        } else groveCast = new GroveCast(target, tick, tick + Math.min(Long.MAX_VALUE - tick, castTicks));
        if (lastPathDestination != null) stopCurrentPath(tick);
        nextGroveCast = tick + Math.min(Long.MAX_VALUE - tick, Math.max(1L, skill.cooldownTicks()));
        preferGrove = false;
        return true;
    }

    private boolean launchGrove(Instance instance, LivingEntity anchor, MobGroveSkill skill) {
        return MobGroveCircle.launch(this, instance, anchor.getPosition(), skill.radius(),
                victim -> canProjectileHit(victim, instance), victim -> {
                    if (victim instanceof Player player)
                        dev.astralrecord.server.feature.skill.effect.FieldMobMagicDamage.neutral(
                                this, player, spellStats(player), skill.damageRatio());
                    else {
                        var pet = victim.getTag(PREVIEW_PET_TARGET);
                        if (pet != null) dev.astralrecord.server.feature.skill.effect.FieldMobMagicDamage.petNeutral(
                                this, pet.defense(), skill.damageRatio(), amount -> pet.hit(this, amount));
                    }
                });
    }

    private boolean rangedSkill(LivingEntity target, long tick) {
        var arrow = definition.bow();
        var hex = definition.hex();
        var ember = definition.ember();
        var web = definition.web();
        boolean useWeb = arrow == null && hex == null && ember == null && web != null;
        if (useWeb && !(target instanceof Player)) {
            bowCast = null;
            return false;
        }
        double range = arrow != null ? arrow.activationRange() : hex != null ? hex.activationRange()
                : ember != null ? ember.activationRange() : web.activationRange();
        long cooldown = arrow != null ? arrow.cooldownTicks() : hex != null ? hex.cooldownTicks()
                : ember != null ? ember.cooldownTicks() : web.cooldownTicks();
        long castTicks = arrow != null ? arrow.castTicks() : hex != null ? hex.castTicks()
                : ember != null ? ember.castTicks() : web.castTicks();
        if (SkillConditions.bound(this) || SkillConditions.has(this, SkillConditions.Type.FROZEN)) {
            bowCast = null;
            return false;
        }
        var instance = getInstance();
        if (bowCast == null && tick >= nextBowCast && target != null && canProjectileHit(target, instance)
                && getPosition().distanceSquared(target.getPosition()) <= squared(range)
                && hasLineOfSight(target)) {
            var origin = getPosition().add(0, 1.35d, 0);
            var look = target.getPosition().add(0, target.getEyeHeight(), 0).sub(origin).asVec();
            if (look.lengthSquared() <= 1e-6) return false;
            long time = (long) Math.ceil(castTicks * SkillConditions.castTimeMultiplier(this));
            nextBowCast = tick + Math.min(Long.MAX_VALUE - tick, Math.max(1L, cooldown));
            long release = tick + Math.min(Long.MAX_VALUE - tick, time);
            // 発射時と同じ優先順（弓、呪灯弾、灼氷弾、クモ糸）で弾の当たり半径と最大到達距離を決める。
            double hitRadius = arrow != null ? arrow.hitRadius() : hex != null ? MobArrowFlight.HEX_HIT_RADIUS
                    : ember != null ? ember.hitRadius() : web.hitRadius();
            double reach = arrow != null ? MobArrowFlight.reach(arrow.projectileSpeed(), Double.POSITIVE_INFINITY)
                    : hex != null ? MobArrowFlight.hexReach()
                    : MobArrowFlight.reach(ember != null ? ember.speed() : web.projectileSpeed(), Double.POSITIVE_INFINITY);
            bowCast = new BowCast(target, origin, look.normalize(), tick, release,
                    castLane(getPosition(), target.getPosition(), range, reach, hitRadius, tick, release));
            preferGrove = definition.grove() != null;
        }
        var cast = bowCast;
        if (cast == null) return false;
        if (!canProjectileHit(cast.target(), instance)) {
            bowCast = null;
            return false;
        }
        if (lastPathDestination != null) stopCurrentPath(tick);
        if (tick >= cast.releaseTick()) {
            bowCast = null;
            if (arrow != null) MobArrowFlight.launch(this, instance, cast.origin(), cast.direction(), arrow,
                    victim -> canProjectileHit(victim, instance), victim -> applyAttack(victim, definition.offense(), arrow.damageRatio()));
            else if (hex != null) MobArrowFlight.launchHex(this, instance, cast.origin(), cast.direction(),
                    () -> getTarget() == cast.target() && canProjectileHit(cast.target(), instance)
                            && !SkillConditions.movementBlocked(this) && !SkillConditions.bound(this),
                    victim -> canProjectileHit(victim, instance), victim -> applyAttack(victim, definition.offense(), 1d));
            else if (ember != null) MobArrowFlight.launchEmber(this, instance, cast.origin(), cast.direction(), cast.target(), ember,
                    victim -> canProjectileHit(victim, instance), victim -> applyEmber(victim, ember));
            else MobArrowFlight.launchWeb(this, instance, cast.origin(), cast.direction(), web,
                    victim -> canProjectileHit(victim, instance), victim -> {
                        if (victim instanceof Player player && applyAttack(player, definition.offense(), web.damageRatio())
                                && web.weaknessChance() > 0)
                            SkillConditions.applyMobWeakness(this, player, web.weaknessChance(), web.weaknessTicks(),
                                    skillStats(), fieldConditionStats == null ? spellStats(player) : fieldConditionStats.apply(player));
                    });
        }
        return true;
    }

    private void applyEmber(LivingEntity target, MobEmberSkill skill) {
        if (!(target instanceof Player player)) {
            var pet = target.getTag(PREVIEW_PET_TARGET);
            if (pet != null) dev.astralrecord.server.feature.skill.effect.FieldMobMagicDamage.petFire(
                    this, pet.defense(), skill.damageRatio(), amount -> pet.emberHit(this, amount,
                            skill.frozenTicks(), skill.frozenChance(), skill.burningTicks(), skill.burningChance()));
            return;
        }
        var stats = spellStats(player);
        if (!dev.astralrecord.server.feature.skill.effect.FieldMobMagicDamage.fire(this, player, stats, skill.damageRatio())) return;
        SkillConditions.applyMobMagic(this, player, SkillConditions.Type.FROZEN,
                skill.frozenChance(), skill.frozenTicks(), stats);
        SkillConditions.applyMobMagic(this, player, SkillConditions.Type.BURNING,
                skill.burningChance(), skill.burningTicks(), stats);
    }

    void fieldConditionStats(Function<Player, Map<String, Double>> values) {
        this.fieldConditionStats = values;
    }

    private Map<String, Double> spellStats(Player player) {
        if (fieldSpellStats != null) return fieldSpellStats.apply(player);
        var defense = playerDefense.apply(player);
        return Map.of("EVASION", defense.evasion(), "DEFENSE", defense.general(), "MAGIC_DEFENSE", defense.magic());
    }

    /**
     * 詠唱開始時に固定した射線を、Mob の足元から標的の足元へ向けて地面に描く予告。弾は同じ向きで
     * 標的の先まで飛ぶため、標的距離と発動射程の大きい方より 4 ブロック先まで（弾の最大到達距離が上限）を示す。
     * 誘導弾では最初の狙いを示す。
     */
    private static MobTelegraph.Lane castLane(Pos feet, Pos targetFeet, double range, double reach,
                                              double hitRadius, long start, long release) {
        var span = targetFeet.sub(feet).asVec();
        double distance = span.length();
        if (Math.hypot(span.x(), span.z()) < .5 || release <= start || !(reach > 0) || !Double.isFinite(reach)
                || !Double.isFinite(range)) return null;
        double length = Math.clamp(Math.max(distance, range) + 4, Math.min(3, reach), reach);
        double width = Math.clamp(hitRadius * 2 + .6, .6, 2.4);
        return new MobTelegraph.Lane(feet, span.div(distance), length, width, start, release);
    }

    private int fieldCastProgress(long tick) {
        if (groveCast != null) return castProgress(tick, groveCast.startTick(), groveCast.releaseTick());
        if (bowCast != null) return castProgress(tick, bowCast.startTick(), bowCast.releaseTick());
        return -1;
    }

    private static int castProgress(long tick, long start, long release) {
        if (tick >= release) return -1;
        double progress = (tick - start) / (double) Math.max(1L, release - start);
        return (int) Math.round(Math.clamp(progress, 0d, 1d) * MobOverhead.CAST_STEPS);
    }

    private boolean canBowHit(Player player, Instance instance) {
        return instance != null && player.getInstance() == instance && available(player) && eligible.test(player);
    }

    private boolean canProjectileHit(LivingEntity victim, Instance instance) {
        if (victim instanceof Player player) return canBowHit(player, instance);
        if (instance == null || challenge || core != null || !instance.getTag(PREVIEW_PET_WORLD)
                || victim.getInstance() != instance || victim.isRemoved() || victim.isDead()) return false;
        var pet = victim.getTag(PREVIEW_PET_TARGET);
        var owner = pet == null ? null : pet.owner();
        return owner != null && canBowHit(owner, instance);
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
        if (distance >= spacingRange - RANGED_RETREAT_BUFFER) return null;
        double directionLength = distance;
        if (distance < (challenge ? .0001 : .001)) {
            if (challenge) return null;
            // 旧Paperは完全に重なったときも、東を代わりの退避方向に使う。
            dx = 1;
            dz = 0;
            directionLength = 1;
        }
        // Paper と同様に移動用の間合いを使い、現在地と同じ高さにある既ロード領域だけを使う。
        // 経路はブロック単位で終端を判定するため、終端を少し先に置いて射程帯へ入った時点で止める。
        double step = (spacingRange - distance + .75) / directionLength;
        var goal = current.add(dx * step, 0, dz * step);
        if (validRetreatGoal(goal)) return goal;
        step = (spacingRange - distance) / directionLength;
        goal = current.add(dx * step, 0, dz * step);
        return validRetreatGoal(goal) ? goal : null;
    }

    private void strafeAtRange(Pos target, double spacing, long tick) {
        if (!isOnGround() || Math.floorMod(tick + getEntityId(), 5) != 0) return;
        var at = getPosition();
        if (Math.abs(at.y() - target.y()) > RANGED_VERTICAL_LIMIT) return;
        double dx = at.x() - target.x(), dz = at.z() - target.z();
        double distance = Math.hypot(dx, dz);
        if (distance < .001 || distance < spacing - RANGED_RETREAT_BUFFER
                || distance > spacing + RANGED_RETREAT_BUFFER) return;
        var speed = getAttribute(Attribute.MOVEMENT_SPEED);
        double scale = speed.getBaseValue() <= 0 ? 0 : getAttributeValue(Attribute.MOVEMENT_SPEED) / speed.getBaseValue();
        double impulse = .16 * Math.clamp(definition.behavior().wanderSpeed(), 0, 2) * scale;
        if (!(impulse > 0) || !Double.isFinite(impulse)) return;
        long phase = Math.floorDiv(tick + Math.floorMod(getUuid().getLeastSignificantBits(), 80), 40);
        double side = (phase % 2 == 0 ? 1 : -1) * impulse / distance;
        double x = -dz * side, z = dx * side;
        var ahead = at.add(x, 0, z);
        var instance = getInstance();
        // Keep Minestom's collision physics and don't load terrain for a sideways step.
        if (!validRetreatGoal(ahead) || !instance.getBlock(ahead.sub(0, .15, 0)).solid()) return;
        double perSecond = net.minestom.server.property.ServerProperties.SERVER_TICKS_PER_SECOND.get();
        setVelocity(getVelocity().add(x * perSecond, 0, z * perSecond));
    }

    private boolean validRetreatGoal(Pos goal) {
        return goal.distanceSquared(home) <= squared(definition.behavior().leash()) && getInstance().isChunkLoaded(goal);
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
                || Math.abs(Math.IEEEremainder(head - getHeadRotation(), 360)) >= .25) {
            orientingMob = true;
            try {
                setView(body, pitch, head);
            } finally {
                orientingMob = false;
            }
        }
    }

    @Override
    protected void synchronizeView() {
        var chunk = getChunk();
        // The navigator already queued a position carrying the old pose. Queue this tick's final
        // view behind it instead of sending it immediately and then undoing it at chunk flush.
        if (!orientingMob || chunk == null || !ServerProperties.VIEWABLE_PACKET.get() || !hasPredictableViewers()) {
            super.synchronizeView();
            return;
        }
        var at = getPosition();
        PacketViewableUtils.prepareViewablePacket(chunk, new EntityHeadLookPacket(getEntityId(), getHeadRotation()), this);
        PacketViewableUtils.prepareViewablePacket(chunk,
                new EntityRotationPacket(getEntityId(), at.yaw(), at.pitch(), isOnGround()), this);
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
            wandering = true;
            wanderExpires = tick + WANDER_PATH_TICKS;
        }
    }

    private void endWander(long tick) {
        getNavigator().reset();
        wandering = false;
        wanderAt = tick + ThreadLocalRandom.current().nextInt(20, 61);
    }

    private void finishInitialPursuit(long tick) {
        initialPursuit = false;
        pursuitNotBefore = tick;
    }

    private boolean initialPursuitReady(LivingEntity target, long tick) {
        if (initialPursuit) {
            initialPursuit = false;
            int offset = Math.floorMod(getEntityId(), OBSTRUCTED_PURSUIT_SPREAD_TICKS);
            // 標的の選択・初撃は変えず、遮蔽物がある初回経路だけ最大9 tickに分散する。
            if (offset != 0 && !hasLineOfSight(target)) pursuitNotBefore = tick + offset;
        }
        return tick >= pursuitNotBefore;
    }

    private boolean shouldRefreshPursuitPath(Pos target, long tick) {
        boolean targetMoved = lastPathDestination != null && target.distanceSquared(lastPathDestination) >= 1;
        if (tick >= nextPath)
            return lastPathDestination == null || targetMoved || getNavigator().isComplete() || tick >= pathStaleAt;
        // 消化済みの経路の先に標的が移動した場合だけ追跡を早く再開し、同じ行き止まりは頻繁に探索しない。
        if (challenge || !targetMoved || tick < nextPath - PATH_INTERVAL + PATH_RESUME_INTERVAL) return false;
        var navigator = getNavigator();
        var state = navigator.getState();
        return navigator.isComplete() || state == PPath.State.INVALID || state == PPath.State.TERMINATED;
    }

    private boolean shouldRefreshHomePath(long tick) {
        return tick >= nextPath && (challenge || lastPathDestination == null
                || !home.samePoint(lastPathDestination) || getNavigator().isComplete() || tick >= pathStaleAt);
    }

    private void follow(Pos destination, double distance, long tick) {
        nextPath = tick + PATH_INTERVAL;
        pathStaleAt = tick + PATH_STALE_TICKS;
        lastPathDestination = destination;
        getNavigator().setPathTo(destination, distance, Math.max(PATH_INTERVAL, definition.behavior().leash()),
                12, null);
    }

    private void attack(LivingEntity target, MobMaster.Offense attack) {
        if (managedFightState != ManagedFightState.UNMANAGED) return;
        if (isDead() || isRemoved() || fieldLeashed || getTarget() != target
                || !canReachTarget(target) || !hasLineOfSight(target)
                || getPosition().distanceSquared(target.getPosition()) > squared(attack.range())) return;
        if (SkillConditions.bound(this) || SkillConditions.has(this, SkillConditions.Type.FROZEN)) return;
        applyAttack(target, attack, 1d);
    }

    private boolean applyAttack(LivingEntity target, MobMaster.Offense attack, double ratio) {
        var pet = target instanceof Player || target instanceof CombatMob ? null : target.getTag(PREVIEW_PET_TARGET);
        CombatDefense defense = target instanceof Player player ? playerDefense.apply(player)
                : target instanceof CombatMob mob ? mob.defense() : pet == null ? CombatDefense.NONE : pet.defense();
        var random = ThreadLocalRandom.current();
        double power = attack.power() * attackScale * ratio;
        double armor = defense.effective(attack.kind(), 0, 0);
        var log = CombatLog.attack(attack.kind(), java.util.List.of("NONE"), power, armor, armor, attack.accuracy(), defense.evasion());
        if (attackEvaded(target, defense, attack.accuracy(), random.nextDouble(100), log)) return false;
        double damage = power * defense.damageMultiplier(power, attack.kind(), 0d, 0d);
        damage *= SkillConditions.damageMultiplier(this);
        boolean critical = random.nextDouble(100) < attack.criticalRate();
        if (critical) damage *= attack.criticalMultiplier();
        if (damage > 0d && Double.isFinite(damage)) {
            if (pet != null) {
                pet.hit(this, damage);
                return false;
            }
            var eventDamage = Damage.fromEntity(this, (float) Math.min(damage, Float.MAX_VALUE));
            eventDamage.setTag(CombatLog.ATTACK, log);
            if (target instanceof Player) eventDamage.setTag(NORMAL_DAMAGE_REDUCTION_PENDING, true);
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

    boolean attackEvaded(LivingEntity target, CombatDefense defense, double accuracy, double roll, CombatLog log) {
        if (roll < defense.hitChance(accuracy)) return false;
        if (target instanceof Player player) {
            log.miss(player, false);
            // With no preview listener there is nothing to allocate or dispatch.
            ListenerHandle<AttackEvaded> handle = EventDispatcher.getHandle(AttackEvaded.class);
            if (handle.hasListener()) handle.call(new AttackEvaded(player, this));
        }
        return true;
    }

    private LivingEntity nearestTarget(double range) {
        var instance = getInstance();
        var origin = getPosition();
        double leashSquared = squared(definition.behavior().leash());
        double nearestDistance = squared(range);
        Player nearest = null;
        for (var player : instance.getPlayers()) {
            var position = player.getPosition();
            double distance = origin.distanceSquared(position);
            // Do not look up gameplay sessions for out-of-range or already outranked candidates.
            // Retain the original encounter order when two eligible players are equally far.
            if (!(distance <= nearestDistance) || nearest != null && distance == nearestDistance) continue;
            if (!canTargetWithinLeash(player, position, instance, leashSquared)) continue;
            nearest = player;
            nearestDistance = distance;
        }
        if (challenge || !instance.getTag(PREVIEW_PET_WORLD)) return nearest;
        var closest = new LivingEntity[]{nearest};
        var distance = new double[]{nearestDistance};
        instance.getEntityTracker().nearbyEntities(origin, range + 1d,
                EntityTracker.Target.ENTITIES, entity -> {
                    if (!(entity instanceof LivingEntity pet) || !canTargetPet(pet, range)) return;
                    double d = getDistanceSquared(pet);
                    if (d < distance[0] || (d == distance[0] && closest[0] == null)) {
                        distance[0] = d;
                        closest[0] = pet;
                    }
                });
        return closest[0];
    }

    private boolean canTargetPet(LivingEntity entity, double range) {
        if (challenge || core != null || entity == this || entity.isDead() || entity.isRemoved()
                || entity.getInstance() != getInstance()) return false;
        var actor = entity.getTag(PREVIEW_PET_TARGET);
        if (actor == null) return false;
        var owner = actor.owner();
        return owner != null && available(owner) && eligible.test(owner) && owner.getInstance() == getInstance()
                && getDistanceSquared(entity) <= squared(range)
                && entity.getPosition().distanceSquared(home) <= squared(definition.behavior().leash());
    }

    private boolean canReachTarget(LivingEntity entity) {
        if (entity == null || entity.isDead() || entity.isRemoved() || entity.getInstance() != getInstance()) return false;
        return entity instanceof Player player
                ? canTarget(player, core == null ? definition.behavior().deaggro() : retaliationRange)
                : core != null ? entity == core.get()
                : canTargetPet(entity, definition.behavior().deaggro());
    }

    private boolean canTarget(Player player, double range) {
        var position = player.getPosition();
        return position.distanceSquared(getPosition()) <= squared(range)
                && canTargetWithinLeash(player, position, getInstance(), squared(definition.behavior().leash()));
    }

    private boolean canTargetWithinLeash(Player player, Pos position, Instance instance, double leashSquared) {
        return player.getInstance() == instance && position.distanceSquared(home) <= leashSquared
                && available(player) && eligible.test(player);
    }

    public static boolean canReceiveFieldSpell(Player player) { return available(player); }

    static boolean available(Player player) {
        return player.isOnline() && player.isActive() && !player.isDead() && !player.isInvulnerable()
                && (player.getGameMode() == GameMode.SURVIVAL || player.getGameMode() == GameMode.ADVENTURE);
    }

    private static double squared(double value) { return value * value; }
}
