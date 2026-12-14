package dev.astralrecord.server.feature.skill.effect;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.feature.skill.DeferredSkillPayment;
import dev.astralrecord.server.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.server.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.server.feature.skill.SkillCasting;
import dev.astralrecord.server.feature.skill.scripting.program.CurseWeavingProgram;
import dev.astralrecord.server.feature.skill.scripting.program.SpectralOrreryProgram;
import dev.astralrecord.server.infrastructure.scripting.ActivePrograms;
import dev.astralrecord.server.feature.skill.scripting.program.AstralEdgeProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ArrowRainProgram;
import dev.astralrecord.server.feature.skill.scripting.program.GaleReaperProgram;
import dev.astralrecord.server.feature.skill.scripting.program.HeartseekerProgram;
import dev.astralrecord.server.feature.skill.scripting.program.MirageRetreatProgram;
import dev.astralrecord.server.feature.skill.scripting.program.StarCleaveProgram;
import dev.astralrecord.server.feature.skill.scripting.program.BladeTempestProgram;
import dev.astralrecord.server.feature.skill.scripting.program.VortexEdgeProgram;
import dev.astralrecord.server.feature.skill.scripting.program.CrescentDuetProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ExeptStampProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ShieldDrainProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ShieldImpactProgram;
import dev.astralrecord.server.feature.skill.scripting.program.OverdriveProgram;
import dev.astralrecord.server.feature.skill.scripting.program.RiposteProgram;
import dev.astralrecord.server.feature.skill.scripting.program.FlameLotusProgram;
import dev.astralrecord.server.feature.skill.scripting.program.TrinityEdgeProgram;
import dev.astralrecord.server.feature.skill.scripting.program.CrimsonDriveProgram;
import dev.astralrecord.server.feature.skill.scripting.program.FrostBloomProgram;
import dev.astralrecord.server.feature.skill.scripting.program.FrostBlizzardProgram;
import dev.astralrecord.server.feature.skill.scripting.program.HealArrowProgram;
import dev.astralrecord.server.feature.skill.scripting.program.SereneMendProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ThunderLineProgram;
import dev.astralrecord.server.feature.skill.scripting.DynamicSkillBindings;
import dev.astralrecord.server.feature.skill.scripting.program.DivineChaserProgram;
import dev.astralrecord.server.feature.skill.scripting.program.WraithStepProgram;
import dev.astralrecord.server.feature.skill.scripting.program.MeleeDualCrestProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ConditionStrikeProgram;
import dev.astralrecord.server.feature.skill.scripting.program.PrismConditionProgram;
import dev.astralrecord.server.feature.skill.scripting.program.HolySmiteProgram;
import dev.astralrecord.server.feature.skill.scripting.program.BlastArrowProgram;
import dev.astralrecord.server.feature.skill.scripting.program.AllyRecoveryCircleProgram;
import dev.astralrecord.server.feature.skill.scripting.program.CrashArrowProgram;
import dev.astralrecord.server.feature.skill.scripting.program.PiercingLineProgram;
import dev.astralrecord.server.feature.skill.scripting.program.RicochetArrowProgram;
import dev.astralrecord.server.feature.skill.scripting.program.PhantomShotProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ElementalArrowProgram;
import dev.astralrecord.server.feature.skill.scripting.program.PhantomMarkArrowProgram;
import dev.astralrecord.server.feature.skill.scripting.program.GroundTrapProgram;
import dev.astralrecord.server.feature.skill.scripting.program.SplitElementImpactProgram;
import dev.astralrecord.server.feature.skill.scripting.program.SpreadExplosionProgram;
import dev.astralrecord.server.feature.skill.scripting.program.SelfHealProgram;
import dev.astralrecord.server.feature.skill.scripting.program.HealAuraProgram;
import dev.astralrecord.server.feature.skill.scripting.program.FireballProgram;
import dev.astralrecord.server.feature.skill.scripting.program.FrostBallProgram;
import dev.astralrecord.server.feature.skill.scripting.program.HolySmashProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ArcaneLanceProgram;
import dev.astralrecord.server.feature.skill.scripting.program.HunterBuildUpProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ArcaneOverloadProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ManaVeilProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ManaBurstProgram;
import dev.astralrecord.server.feature.skill.scripting.program.FlameRushProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ManaSiphonProgram;
import dev.astralrecord.server.feature.skill.scripting.program.PrismaticDartProgram;
import dev.astralrecord.server.feature.skill.scripting.program.AirShiftProgram;
import dev.astralrecord.server.feature.skill.scripting.program.RimeNovaProgram;
import dev.astralrecord.server.feature.skill.scripting.program.LightningBoltProgram;
import dev.astralrecord.server.feature.skill.scripting.program.FadeShotProgram;
import dev.astralrecord.server.feature.skill.scripting.program.QuickShotProgram;
import dev.astralrecord.server.feature.skill.scripting.program.SmashProgram;
import dev.astralrecord.server.feature.skill.scripting.program.StormChainProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ChallengingRoarProgram;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.Instance;
import net.minestom.server.particle.Particle;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.TaskSchedule;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledAirShiftEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledArcaneLanceEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledArcaneOverloadEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledArrowRainEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledAstralEdgeEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledBladeTempestEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledBlastArrowEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledChallengingRoarEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledCrashArrowEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledCrescentDuetEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledCrimsonDriveEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledElementalArrowEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledFadeShotEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledFireballEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledFlameLotusEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledFlameRushEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledFrostBallEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledFrostBlizzardEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledFrostBloomEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledGaleReaperEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledGroundTrapEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledHealArrowEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledHealAuraEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledHeartseekerEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledHolySmashEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledHolySmiteEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledHunterBuildUpEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledLightningBoltEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledManaBurstEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledManaSiphonEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledManaVeilEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledMeleeDualCrestEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledOverdriveEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledPhantomMarkArrowEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledPhantomShotEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledPiercingLineEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledPrismaticDartEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledQuickShotEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledRicochetArrowEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledRimeNovaEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledSelfHealEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledShieldDrainEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledShieldImpactEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledSmashEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledSplitElementImpactEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledSpreadExplosionEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledStormChainEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledThunderLineEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledTrinityEdgeEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledVortexEdgeEffect;
import dev.astralrecord.server.feature.skill.effect.legacy.DefensiveMigrationEffects;
import dev.astralrecord.server.feature.skill.effect.legacy.MagicMigrationEffects;
import dev.astralrecord.server.feature.skill.effect.legacy.MeleeMigrationEffects;
import dev.astralrecord.server.feature.skill.effect.legacy.PaladinFields;
import dev.astralrecord.server.feature.skill.effect.legacy.RangedMigrationEffects;
import dev.astralrecord.server.feature.skill.effect.legacy.SwordSkillEffects;
import dev.astralrecord.server.feature.skill.effect.legacy.SwordsmanMigrationEffects;
import dev.astralrecord.server.feature.skill.effect.legacy.WizardPassiveEffects;

/** Java版・統合版の入力から共通に呼び出す発動スキルの効果。 */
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
    private final Function<Player, Map<String, Double>> supportTargetStats;
    private final Predicate<LivingEntity> hostileTarget;
    private final Resources resources;
    private final MagicMigrationEffects magic = new MagicMigrationEffects();
    private volatile dev.astralrecord.server.feature.skill.scripting.engine.ScriptSkillExecutor dynamicScripts;

    public void dynamicScripts(dev.astralrecord.server.feature.skill.scripting.engine.ScriptSkillExecutor executor) {
        this.dynamicScripts = executor;
    }

    public boolean supportsDynamic(String implementationId) {
        var executor = this.dynamicScripts;
        return executor != null && executor.supports(implementationId);
    }

    public double hpRecoveryMultiplier(Player player) {
        return hpRecoveryMultiplier(magic, player);
    }

    private static double hpRecoveryMultiplier(MagicMigrationEffects magic, Player player) {
        return magic.phoenixSnapshot(player).current() > 0 ? 0.5d : 1d;
    }

    /** 稼働中のキャラクターに属するリソースだけを参照・更新する。 */
    public interface Resources {
        Resources NONE = new Resources() {};

        default double manaRatio(Player player) { return 0d; }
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
        default Set<Player> showHealArrowImpact(Player source, Vec center, String implementationId) { return Set.of(); }

        default void showSpectralAttunementImpact(Player source, Vec center) {}

        default Set<Player> showBlastArrowWallImpact(Player source, Vec center) { return Set.of(); }
        default Set<Player> showAstralEdgeSprite(Player source, Vec center, int phase, double width) { return Set.of(); }
        default Set<Player> showAstralEdgeSweep(Player source, Vec eye, Vec forward, double reach) { return Set.of(); }
        default Set<Player> showAstralEdgeHit(Player source, Vec center) { return Set.of(); }
        default Set<Player> showAstralEdgeThrust(Player source, Vec eye, Vec impact) { return Set.of(); }
        default Set<Player> showSmashSwing(Player source, Vec origin, Vec direction, double reach) { return Set.of(); }
        default Set<Player> showSmashImpact(Player source, Vec impact, double radius) { return Set.of(); }
        default ProjectileVisual launchQuickShot(Player source, Vec origin, Vec aim) { return ProjectileVisual.NONE; }
        default Set<Player> showQuickShotImpact(Player source, Vec impact) { return Set.of(); }
        default ProjectileVisual launchBlastArrow(Player source, Vec origin, Vec aim) { return ProjectileVisual.NONE; }
        default Set<Player> showBlastArrowExplosion(Player source, Vec center, double radius) { return Set.of(); }
        default Set<Player> showManaBurst(Player source, Vec origin, Vec forward, double extent) { return Set.of(); }
        default Set<Player> showManaBurstHit(Player source, Vec center) { return Set.of(); }
        default ProjectileVisual launchLightningBolt(Player source, Vec origin, Vec aim) { return ProjectileVisual.NONE; }
        default Set<Player> showLightningBoltImpact(Player source, Vec impact) { return Set.of(); }
        default Set<Player> showLightningBoltChain(Player source, Vec from, Vec to) { return Set.of(); }
        default boolean skillSoundReady(Player viewer) { return false; }
        default boolean adventurerSkillSoundReady(Player viewer) { return false; }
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
                                java.util.List<String> sigils, long castTimeMs,
                                String resourceType, double resourceSpent) {
        public TelemetryMeta {
            sigils = sigils == null ? java.util.List.of() : java.util.List.copyOf(sigils);
        }
    }

    public record DeathAnchor(Instance instance, Vec position, UUID deathId) {}

    public record ProjectileInterception(double distance, Runnable onHit) {}

    public interface ProjectileVisual {
        ProjectileVisual NONE = new ProjectileVisual() {};
        default Set<Player> viewers() { return Set.of(); }
        default void move(Vec point) {}
        default void close() {}
    }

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
        return implementationId != null && (supportsDynamic(implementationId)
                || RangedMigrationEffects.supports(implementationId)
                || MagicMigrationEffects.supports(implementationId)
                || DefensiveMigrationEffects.supports(implementationId));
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
        return executeResult(player, implementationId, params, stats, sigils, recoverEnergyRatio, null, active).accepted();
    }

    /** recoverMana は割合ではなく、命中後に回復する固定MP量を受け取る。 */
    public Execution executeResult(Player player, String implementationId, JsonObject params, Map<String, Double> stats,
                                   Set<String> sigils, DoubleConsumer recoverEnergyRatio, DoubleConsumer recoverMana,
                                   BooleanSupplier active) {
        return executeResult(player, implementationId, params, stats, sigils, recoverEnergyRatio, recoverMana,
                active, "", active);
    }

    public Execution executeResult(Player player, String implementationId, JsonObject params, Map<String, Double> stats,
                                   Set<String> sigils, DoubleConsumer recoverEnergyRatio, DoubleConsumer recoverMana,
                                   BooleanSupplier active, String weaponTag, BooleanSupplier weaponStillHeld) {
        return executeResult(player, implementationId, params, stats, sigils, recoverEnergyRatio, recoverMana,
                active, weaponTag, weaponStillHeld, false);
    }

    public Execution executeResult(Player player, String implementationId, JsonObject params, Map<String, Double> stats,
                                   Set<String> sigils, DoubleConsumer recoverEnergyRatio, DoubleConsumer recoverMana,
                                   BooleanSupplier active, String weaponTag, BooleanSupplier weaponStillHeld,
                                   boolean rangedAttack) {
        return executeResult(player, implementationId, params, stats, sigils, recoverEnergyRatio, recoverMana,
                active, weaponTag, weaponStillHeld, rangedAttack, null, () -> null);
    }

    public Execution executeResult(Player player, String implementationId, JsonObject params, Map<String, Double> stats,
                                   Set<String> sigils, DoubleConsumer recoverEnergyRatio, DoubleConsumer recoverMana,
                                   BooleanSupplier active, String weaponTag, BooleanSupplier weaponStillHeld,
                                   boolean rangedAttack, DivineChaserProgram chaser, Supplier<Resolved> chaserBinding) {
        return executeResult(player, implementationId, params, stats, sigils, recoverEnergyRatio, recoverMana,
                active, weaponTag, weaponStillHeld, rangedAttack, chaser, null, id ->
                        chaser != null && DivineChaserProgram.ID.equals(id) ? chaserBinding.get() : resources.passive(player, id));
    }

    public Execution executeResult(Player player, String implementationId, JsonObject params, Map<String, Double> stats,
                                   Set<String> sigils, DoubleConsumer recoverEnergyRatio, DoubleConsumer recoverMana,
                                   BooleanSupplier active, String weaponTag, BooleanSupplier weaponStillHeld,
                                   boolean rangedAttack, DivineChaserProgram chaser,
                                   ConditionEvents conditionEvents, Function<String, Resolved> passiveLookup) {
        return executeResult(player, implementationId, params, stats, sigils, recoverEnergyRatio, recoverMana,
                active, weaponTag, weaponStillHeld, rangedAttack, chaser, conditionEvents, passiveLookup, null);
    }

    public Execution executeResult(Player player, String implementationId, JsonObject params, Map<String, Double> stats,
                                   Set<String> sigils, DoubleConsumer recoverEnergyRatio, DoubleConsumer recoverMana,
                                   BooleanSupplier active, String weaponTag, BooleanSupplier weaponStillHeld,
                                   boolean rangedAttack, DivineChaserProgram chaser,
                                   ConditionEvents conditionEvents, Function<String, Resolved> passiveLookup,
                                   TelemetryMeta telemetry) {
        if (!supports(implementationId) || player.getInstance() == null) return Execution.FAILED;
        Objects.requireNonNull(sigils);
        var cast = snapshot(player, params, stats, sigils, recoverEnergyRatio, recoverMana,
                active, weaponTag, weaponStillHeld, passiveLookup, chaser, conditionEvents, telemetry);
        if (!cast.present()) return Execution.FAILED;
        Execution result;
        var dynamic = this.dynamicScripts;
        if (dynamic != null && dynamic.supports(implementationId))
            result = dynamic.execute(implementationId, cast);
        else if (RangedMigrationEffects.supports(implementationId))
            result = Execution.of(RangedMigrationEffects.execute(implementationId, cast));
        else if (MagicMigrationEffects.supports(implementationId)) result = magic.execute(implementationId, cast);
        else if (DefensiveMigrationEffects.supports(implementationId)) result = DefensiveMigrationEffects.execute(implementationId, cast);
        else return Execution.FAILED;
        return recordAccepted(implementationId, cast, result);
    }

    /** 検証済みのプログラムが使える、戦闘スレッド内の操作。プレイヤーやレジストリは公開しない。 */
    public static final class ActiveInvocation {
        private final Cast cast;
        private final boolean prismTagged;
        private final String implementationId;
        private CrashArrowProgram.Values crashArrowPlan;
        private PiercingLineProgram.LaunchPlan piercingLinePlan;
        private BlastArrowProgram.InheritedPlan blastArrowPlan;
        private ArrowRainProgram.RainPlan arrowRainPlan;
        private RicochetArrowProgram.InheritedPlan ricochetArrowPlan;
        private boolean phantomShotStarted;
        private ElementalArrowProgram.Inherited elementalArrowPlan;
        private boolean phantomMarkArrowStarted;
        private GroundTrapProgram.Plan groundTrapPlan;
        private SplitElementImpactProgram.Plan splitElementImpactPlan;
        private SpreadExplosionProgram.Inherited spreadExplosionPlan;

        private ActiveInvocation(Cast cast, boolean prismTagged, String implementationId) {
            this.cast = cast;
            this.prismTagged = prismTagged;
            this.implementationId = implementationId;
        }

        public Execution executeAllyRecoveryCircle(AllyRecoveryCircleProgram.Approved plan) {
            return Objects.requireNonNull(plan).binding().implementationId().equals(implementationId)
                    ? cast.magic().executeAllyRecoveryCircle(cast, plan) : Execution.FAILED;
        }

        public Execution executeSpreadExplosion(SpreadExplosionProgram program) {
            if (!SpreadExplosionProgram.ID.equals(implementationId) || spreadExplosionPlan != null || !cast.present())
                return Execution.FAILED;
            var plan = Objects.requireNonNull(program).resolve(cast.params());
            if (!CompiledSpreadExplosionEffect.start(cast, plan)) return Execution.FAILED;
            spreadExplosionPlan = plan.inherited();
            return Execution.of(true);
        }

        public Execution executeSplitElementImpact(SplitElementImpactProgram program) {
            if (!SplitElementImpactProgram.ID.equals(implementationId) || splitElementImpactPlan != null || !cast.present())
                return Execution.FAILED;
            var plan = Objects.requireNonNull(program).resolve(cast.params());
            if (!CompiledSplitElementImpactEffect.start(cast, plan)) return Execution.FAILED;
            splitElementImpactPlan = plan;
            return Execution.of(true);
        }

        public Execution executeGroundTrap(GroundTrapProgram program) {
            if (!GroundTrapProgram.ID.equals(implementationId) || groundTrapPlan != null || !cast.present())
                return Execution.FAILED;
            var plan = Objects.requireNonNull(program).resolve(cast.params());
            if (!CompiledGroundTrapEffect.start(cast, plan)) return Execution.FAILED;
            groundTrapPlan = plan;
            return Execution.of(true);
        }

        public Execution executeElementalArrow(ElementalArrowProgram program) {
            if (!Objects.requireNonNull(program).id().equals(implementationId) || elementalArrowPlan != null || !cast.present())
                return Execution.FAILED;
            var plan = program.resolve(cast.params());
            if (!CompiledElementalArrowEffect.start(cast, plan)) return Execution.FAILED;
            elementalArrowPlan = plan.inherited();
            return Execution.of(true);
        }

        public Execution executePhantomMarkArrow(PhantomMarkArrowProgram program) {
            if (!Objects.requireNonNull(program).id().equals(implementationId) || phantomMarkArrowStarted || !cast.present())
                return Execution.FAILED;
            if (!CompiledPhantomMarkArrowEffect.start(cast, program.resolve(cast.params()))) return Execution.FAILED;
            phantomMarkArrowStarted = true;
            return Execution.of(true);
        }

        public Execution executePhantomShot(PhantomShotProgram program) {
            if (!PhantomShotProgram.ID.equals(implementationId) || phantomShotStarted || !cast.present())
                return Execution.FAILED;
            var plan = Objects.requireNonNull(program).resolve(cast.params());
            phantomShotStarted = CompiledPhantomShotEffect.start(cast, plan);
            return Execution.of(phantomShotStarted);
        }

        public Execution executeRicochetArrow(RicochetArrowProgram program) {
            if (!RicochetArrowProgram.ID.equals(implementationId) || ricochetArrowPlan != null || !cast.present())
                return Execution.FAILED;
            var plan = Objects.requireNonNull(program).resolve(cast.params());
            var result = CompiledRicochetArrowEffect.execute(cast, plan.direct());
            if (result.accepted()) ricochetArrowPlan = plan.inherited();
            return result;
        }

        public Execution executeCrashArrow(CrashArrowProgram program) {
            if (!CrashArrowProgram.ID.equals(implementationId) || crashArrowPlan != null || !cast.present())
                return Execution.FAILED;
            var plan = Objects.requireNonNull(program).resolve(cast.params());
            var result = CompiledCrashArrowEffect.execute(cast, plan, program.launch());
            if (result.accepted()) crashArrowPlan = plan;
            return result;
        }

        /** 直射本体と通常矢へ渡す追撃計画を同じ受理時点で解決する。 */
        public Execution executePiercingLine(PiercingLineProgram program) {
            if (!PiercingLineProgram.ID.equals(implementationId) || piercingLinePlan != null || !cast.present())
                return Execution.FAILED;
            var resolved = Objects.requireNonNull(program).launchPlan(cast.params());
            var result = CompiledPiercingLineEffect.execute(cast, program, resolved);
            if (result.accepted()) piercingLinePlan = resolved;
            return result;
        }

        public Execution executeBlastArrow(BlastArrowProgram program) {
            if (!BlastArrowProgram.ID.equals(implementationId) || blastArrowPlan != null || !cast.present())
                return Execution.FAILED;
            var plan = Objects.requireNonNull(program).resolve(cast.params());
            var result = CompiledBlastArrowEffect.execute(cast, plan.direct());
            if (result.accepted()) blastArrowPlan = plan.inherited();
            return result;
        }

        public Execution executeHolySmite(HolySmiteProgram program) {
            return HolySmiteProgram.ID.equals(implementationId)
                    ? CompiledHolySmiteEffect.execute(cast, Objects.requireNonNull(program), PaladinFields::startCompiledHolySmite)
                    : Execution.FAILED;
        }

        public Execution executeCrimsonDrive(CrimsonDriveProgram program) {
            return CrimsonDriveProgram.ID.equals(implementationId)
                    ? CompiledCrimsonDriveEffect.execute(cast, Objects.requireNonNull(program)) : Execution.FAILED;
        }

        public Execution executeFrostBloom(FrostBloomProgram program) {
            return FrostBloomProgram.ID.equals(implementationId)
                    ? CompiledFrostBloomEffect.execute(cast, Objects.requireNonNull(program)) : Execution.FAILED;
        }

        public Execution executeFlameLotus(FlameLotusProgram program) {
            return FlameLotusProgram.ID.equals(implementationId)
                    ? CompiledFlameLotusEffect.execute(cast, Objects.requireNonNull(program)) : Execution.FAILED;
        }

        public Execution executeTrinityEdge(TrinityEdgeProgram program) {
            return TrinityEdgeProgram.ID.equals(implementationId)
                    ? CompiledTrinityEdgeEffect.execute(cast, Objects.requireNonNull(program)) : Execution.FAILED;
        }

        public Execution executeExeptStamp(ExeptStampProgram program) {
            return ExeptStampProgram.ID.equals(implementationId)
                    ? SwordsmanMigrationEffects.executeStamp(cast, Objects.requireNonNull(program)) : Execution.FAILED;
        }

        public Execution executeShieldDrain(ShieldDrainProgram program) {
            return ShieldDrainProgram.ID.equals(implementationId)
                    ? CompiledShieldDrainEffect.execute(cast, Objects.requireNonNull(program)) : Execution.FAILED;
        }

        public Execution executeOverdrive(OverdriveProgram program) {
            return OverdriveProgram.ID.equals(implementationId)
                    ? CompiledOverdriveEffect.execute(cast, Objects.requireNonNull(program)) : Execution.FAILED;
        }

        public Execution executeRiposte(RiposteProgram program) {
            return implementationId.equals(Objects.requireNonNull(program).implementationId())
                    ? MeleeMigrationEffects.executeRiposte(cast, program) : Execution.FAILED;
        }

        public Execution executeGaleReaper(GaleReaperProgram program) {
            return GaleReaperProgram.ID.equals(implementationId)
                    ? CompiledGaleReaperEffect.execute(cast, Objects.requireNonNull(program)) : Execution.FAILED;
        }

        public Execution executeStarCleave(StarCleaveProgram program) {
            return StarCleaveProgram.ID.equals(implementationId)
                    ? SwordSkillEffects.executeStarCleave(cast, Objects.requireNonNull(program)) : Execution.FAILED;
        }

        public Execution executeShieldImpact(ShieldImpactProgram program) {
            return ShieldImpactProgram.ID.equals(implementationId)
                    ? CompiledShieldImpactEffect.execute(cast, Objects.requireNonNull(program)) : Execution.FAILED;
        }

        public Execution executeFrostBlizzard(FrostBlizzardProgram program) {
            return FrostBlizzardProgram.ID.equals(implementationId)
                    ? CompiledFrostBlizzardEffect.execute(cast, Objects.requireNonNull(program)) : Execution.FAILED;
        }

        public Execution executeVortexEdge(VortexEdgeProgram program) {
            return VortexEdgeProgram.ID.equals(implementationId)
                    ? CompiledVortexEdgeEffect.execute(cast, Objects.requireNonNull(program)) : Execution.FAILED;
        }

        public Execution executeBladeTempest(BladeTempestProgram program) {
            return BladeTempestProgram.ID.equals(implementationId)
                    ? CompiledBladeTempestEffect.execute(cast, Objects.requireNonNull(program)) : Execution.FAILED;
        }

        public Execution executeCrescentDuet(CrescentDuetProgram program) {
            return CrescentDuetProgram.ID.equals(implementationId)
                    ? CompiledCrescentDuetEffect.execute(cast, Objects.requireNonNull(program)) : Execution.FAILED;
        }

        public Execution executeMirageRetreat(MirageRetreatProgram program) {
            return MirageRetreatProgram.ID.equals(implementationId)
                    ? SwordSkillEffects.executeMirageRetreat(cast, Objects.requireNonNull(program)) : Execution.FAILED;
        }

        public Execution executeHeartseeker(HeartseekerProgram program) {
            return HeartseekerProgram.ID.equals(implementationId)
                    ? CompiledHeartseekerEffect.execute(cast, Objects.requireNonNull(program)) : Execution.FAILED;
        }

        public Execution executeSereneMend(SereneMendProgram program) {
            return SereneMendProgram.ID.equals(implementationId)
                    ? MeleeMigrationEffects.executeSereneMend(cast, Objects.requireNonNull(program)) : Execution.FAILED;
        }

        public Execution executeThunderLine(ThunderLineProgram program) {
            return ThunderLineProgram.ID.equals(implementationId)
                    ? CompiledThunderLineEffect.execute(cast, Objects.requireNonNull(program)) : Execution.FAILED;
        }

        /** 共有回復能力はマスター解決値だけを使い、不正値では発動しない。 */
        public Execution executeSharedHeal(String authorizedId, DynamicSkillBindings.HealPlan plan) {
            if (!implementationId.equals(authorizedId) || !cast.present()) return Execution.FAILED;
            var percent = Objects.requireNonNull(plan).resolvedPercent(cast.params());
            if (percent.isEmpty()) return Execution.FAILED;
            var player = cast.player();
            double maximum = player.getAttributeValue(Attribute.MAX_HEALTH);
            if (!Double.isFinite(maximum) || maximum <= 0d) return Execution.FAILED;
            MagicSkillEffects.heal(cast, player, maximum * percent.getAsDouble() / 100d, cast.stats());
            return Execution.ACCEPTED;
        }

        public Execution executeHealArrow(HealArrowProgram program) {
            return implementationId.equals(Objects.requireNonNull(program).implementationId())
                    ? CompiledHealArrowEffect.execute(cast, program) : Execution.FAILED;
        }

        public Execution executeArrowRain(ArrowRainProgram program) {
            if (!ArrowRainProgram.ID.equals(implementationId) || arrowRainPlan != null || !cast.present())
                return Execution.FAILED;
            var plan = Objects.requireNonNull(program).resolve(cast.params());
            var result = CompiledArrowRainEffect.execute(cast, plan);
            if (result.accepted()) arrowRainPlan = plan.rain();
            return result;
        }

        public Execution executeSelfHeal(SelfHealProgram program) {
            return CompiledSelfHealEffect.execute(cast, Objects.requireNonNull(program));
        }

        public Execution executeHealAura(HealAuraProgram program) {
            return CompiledHealAuraEffect.execute(cast, Objects.requireNonNull(program));
        }

        public Execution executePrismaticDart(PrismaticDartProgram program) {
            return CompiledPrismaticDartEffect.execute(cast, Objects.requireNonNull(program), prismTagged);
        }

        public Execution executeFireball(FireballProgram program) {
            return CompiledFireballEffect.execute(cast, Objects.requireNonNull(program), prismTagged);
        }

        public Execution executeManaSiphon(ManaSiphonProgram program) {
            return CompiledManaSiphonEffect.execute(cast, Objects.requireNonNull(program));
        }

        public Execution executeFrostBall(FrostBallProgram program) {
            return CompiledFrostBallEffect.execute(cast, Objects.requireNonNull(program));
        }

        public Execution executeHolySmash(HolySmashProgram program) {
            return CompiledHolySmashEffect.execute(cast, Objects.requireNonNull(program));
        }

        public Execution executeArcaneLance(ArcaneLanceProgram program) {
            return CompiledArcaneLanceEffect.execute(cast, Objects.requireNonNull(program));
        }

        public Execution executeHunterBuildUp(HunterBuildUpProgram program) {
            return CompiledHunterBuildUpEffect.execute(cast, Objects.requireNonNull(program));
        }

        public Execution executeManaBurst(ManaBurstProgram program) {
            return CompiledManaBurstEffect.execute(cast, Objects.requireNonNull(program));
        }

        public Execution executeFlameRush(FlameRushProgram program) {
            return CompiledFlameRushEffect.execute(cast, Objects.requireNonNull(program));
        }

        public Execution executeRimeNova(RimeNovaProgram program) {
            if (!"wizard_rime_nova".equals(implementationId)) return Execution.FAILED;
            return CompiledRimeNovaEffect.execute(cast, Objects.requireNonNull(program));
        }

        public Execution executeLightningBolt(LightningBoltProgram program) {
            if (!LightningBoltProgram.ID.equals(implementationId)) return Execution.FAILED;
            return CompiledLightningBoltEffect.execute(cast, Objects.requireNonNull(program));
        }

        public Execution executeStormChain(StormChainProgram program) {
            if (!StormChainProgram.ID.equals(implementationId)) return Execution.FAILED;
            return CompiledStormChainEffect.execute(cast, Objects.requireNonNull(program));
        }

        public Execution executeChallengingRoar(ChallengingRoarProgram program) {
            if (!ChallengingRoarProgram.ID.equals(implementationId)) return Execution.FAILED;
            return CompiledChallengingRoarEffect.execute(cast, Objects.requireNonNull(program));
        }

        public Execution executeQuickShot(QuickShotProgram program) {
            if (!QuickShotProgram.ID.equals(implementationId)) return Execution.FAILED;
            return CompiledQuickShotEffect.execute(cast, Objects.requireNonNull(program));
        }

        public Execution executeAstralEdge(AstralEdgeProgram program) {
            if (!AstralEdgeProgram.ID.equals(implementationId)) return Execution.FAILED;
            return CompiledAstralEdgeEffect.execute(cast, Objects.requireNonNull(program));
        }

        public Execution executeSmash(SmashProgram program) {
            if (!SmashProgram.ID.equals(implementationId)) return Execution.FAILED;
            return CompiledSmashEffect.execute(cast, Objects.requireNonNull(program));
        }

        public Execution executeFadeShot(FadeShotProgram program) {
            if (!FadeShotProgram.ID.equals(implementationId)) return Execution.FAILED;
            return CompiledFadeShotEffect.execute(cast, Objects.requireNonNull(program));
        }

        public Execution executeManaVeil(ManaVeilProgram program) {
            return CompiledManaVeilEffect.execute(cast, Objects.requireNonNull(program));
        }

        public Execution executeArcaneOverload(ArcaneOverloadProgram program) {
            return CompiledArcaneOverloadEffect.execute(cast, Objects.requireNonNull(program));
        }

    }

    /** キュー投入時に取得した型付きプログラムだけを使い、共通の発動成立処理を同じ順序で行う。 */
    public Execution executeActive(Player player, ActivePrograms.Program<ActiveInvocation, Execution> program,
                                   JsonObject params, Map<String, Double> stats, Set<String> sigils,
                                   DoubleConsumer recoverEnergyRatio, DoubleConsumer recoverMana, BooleanSupplier active,
                                   String weaponTag, BooleanSupplier weaponStillHeld, boolean rangedAttack,
                                   Function<String, Resolved> passiveLookup) {
        return executeActive(player, program, params, stats, sigils, recoverEnergyRatio, recoverMana,
                active, weaponTag, weaponStillHeld, rangedAttack, false, passiveLookup);
    }

    public Execution executeActive(Player player, ActivePrograms.Program<ActiveInvocation, Execution> program,
                                   JsonObject params, Map<String, Double> stats, Set<String> sigils,
                                   DoubleConsumer recoverEnergyRatio, DoubleConsumer recoverMana, BooleanSupplier active,
                                   String weaponTag, BooleanSupplier weaponStillHeld, boolean rangedAttack,
                                   boolean prismTagged, Function<String, Resolved> passiveLookup) {
        return executeActive(player, program, params, stats, sigils, recoverEnergyRatio, recoverMana, active,
                weaponTag, weaponStillHeld, rangedAttack, prismTagged, passiveLookup, null);
    }

    public Execution executeActive(Player player, ActivePrograms.Program<ActiveInvocation, Execution> program,
                                   JsonObject params, Map<String, Double> stats, Set<String> sigils,
                                   DoubleConsumer recoverEnergyRatio, DoubleConsumer recoverMana, BooleanSupplier active,
                                   String weaponTag, BooleanSupplier weaponStillHeld, boolean rangedAttack,
                                   boolean prismTagged, Function<String, Resolved> passiveLookup,
                                   DivineChaserProgram chaser) {
        return executeActive(player, program, params, stats, sigils, recoverEnergyRatio, recoverMana, active,
                weaponTag, weaponStillHeld, rangedAttack, prismTagged, passiveLookup, chaser, null);
    }

    public Execution executeActive(Player player, ActivePrograms.Program<ActiveInvocation, Execution> program,
                                   JsonObject params, Map<String, Double> stats, Set<String> sigils,
                                   DoubleConsumer recoverEnergyRatio, DoubleConsumer recoverMana, BooleanSupplier active,
                                   String weaponTag, BooleanSupplier weaponStillHeld, boolean rangedAttack,
                                   boolean prismTagged, Function<String, Resolved> passiveLookup,
                                   DivineChaserProgram chaser, ConditionEvents conditionEvents) {
        return executeActive(player, program, params, stats, sigils, recoverEnergyRatio, recoverMana, active,
                weaponTag, weaponStillHeld, rangedAttack, prismTagged, passiveLookup, chaser, conditionEvents, null);
    }

    public Execution executeActive(Player player, ActivePrograms.Program<ActiveInvocation, Execution> program,
                                   JsonObject params, Map<String, Double> stats, Set<String> sigils,
                                   DoubleConsumer recoverEnergyRatio, DoubleConsumer recoverMana, BooleanSupplier active,
                                   String weaponTag, BooleanSupplier weaponStillHeld, boolean rangedAttack,
                                   boolean prismTagged, Function<String, Resolved> passiveLookup,
                                   DivineChaserProgram chaser, ConditionEvents conditionEvents,
                                   TelemetryMeta telemetry) {
        Objects.requireNonNull(program);
        Objects.requireNonNull(passiveLookup);
        if (player.getInstance() == null) return Execution.FAILED;
        var cast = snapshot(player, params, stats, sigils, recoverEnergyRatio, recoverMana, active,
                weaponTag, weaponStillHeld, passiveLookup, chaser, conditionEvents, telemetry);
        if (!cast.present()) return Execution.FAILED;
        var invocation = new ActiveInvocation(cast, prismTagged, program.implementationId());
        var result = Objects.requireNonNull(program.handler().execute(invocation));
        // 承認済みの射撃で固定値を得られなければ、従来の継承効果だけを発行しない。
        if (result.accepted() && CrashArrowProgram.ID.equals(program.implementationId()) && invocation.crashArrowPlan == null)
            return Execution.FAILED;
        if (result.accepted() && PiercingLineProgram.ID.equals(program.implementationId()) && invocation.piercingLinePlan == null)
            return Execution.FAILED;
        if (result.accepted() && BlastArrowProgram.ID.equals(program.implementationId()) && invocation.blastArrowPlan == null)
            return Execution.FAILED;
        if (result.accepted() && ArrowRainProgram.ID.equals(program.implementationId()) && invocation.arrowRainPlan == null)
            return Execution.FAILED;
        if (result.accepted() && RicochetArrowProgram.ID.equals(program.implementationId())
                && invocation.ricochetArrowPlan == null) return Execution.FAILED;
        if (result.accepted() && PhantomShotProgram.ID.equals(program.implementationId())
                && !invocation.phantomShotStarted) return Execution.FAILED;
        if (result.accepted() && (PhantomMarkArrowProgram.SHADOW.equals(program.implementationId())
                || PhantomMarkArrowProgram.SOUL.equals(program.implementationId()))
                && !invocation.phantomMarkArrowStarted) return Execution.FAILED;
        if (result.accepted() && (ElementalArrowProgram.FIRE_ID.equals(program.implementationId())
                || ElementalArrowProgram.ICE_ID.equals(program.implementationId()))) {
            if (invocation.elementalArrowPlan == null) return Execution.FAILED;
            RangedNormalBow.grantElementalArrow(program.implementationId(), cast, invocation.elementalArrowPlan);
        }
        if (result.accepted() && GroundTrapProgram.ID.equals(program.implementationId())) {
            if (invocation.groundTrapPlan == null) return Execution.FAILED;
            RangedNormalBow.grantGroundTrap(cast, invocation.groundTrapPlan);
        }
        if (result.accepted() && SplitElementImpactProgram.ID.equals(program.implementationId())) {
            if (invocation.splitElementImpactPlan == null) return Execution.FAILED;
            RangedNormalBow.grantSplitElementImpact(cast, invocation.splitElementImpactPlan);
        }
        if (result.accepted() && SpreadExplosionProgram.ID.equals(program.implementationId())) {
            if (invocation.spreadExplosionPlan == null) return Execution.FAILED;
            RangedNormalBow.grantSpreadExplosion(cast, invocation.spreadExplosionPlan);
        }
        return recordAccepted(program.implementationId(), cast, result, invocation.crashArrowPlan,
                invocation.piercingLinePlan, invocation.blastArrowPlan, invocation.arrowRainPlan, invocation.ricochetArrowPlan);
    }

    private static Execution recordAccepted(String implementationId, Cast cast, Execution result) {
        return recordAccepted(implementationId, cast, result, null, null, null, null, null);
    }

    private static Execution recordAccepted(String implementationId, Cast cast, Execution result,
                                            CrashArrowProgram.Values crashArrowPlan) {
        return recordAccepted(implementationId, cast, result, crashArrowPlan, null, null, null, null);
    }

    private static Execution recordAccepted(String implementationId, Cast cast, Execution result,
                                            CrashArrowProgram.Values crashArrowPlan,
                                            PiercingLineProgram.LaunchPlan piercingLinePlan,
                                            BlastArrowProgram.InheritedPlan blastArrowPlan,
                                            ArrowRainProgram.RainPlan arrowRainPlan,
                                            RicochetArrowProgram.InheritedPlan ricochetArrowPlan) {
        if (result.accepted()) {
            if (crashArrowPlan != null) RangedNormalBow.grant(implementationId, cast, crashArrowPlan);
            else if (piercingLinePlan != null) RangedNormalBow.grantPiercingLine(implementationId, cast, piercingLinePlan.inherited());
            else if (blastArrowPlan != null) RangedNormalBow.grantBlastArrow(implementationId, cast, blastArrowPlan);
            else if (arrowRainPlan != null) RangedNormalBow.grantArrowRain(implementationId, cast, arrowRainPlan);
            else if (ricochetArrowPlan != null) RangedNormalBow.grantRicochetArrow(implementationId, cast, ricochetArrowPlan);
            else RangedMigrationEffects.recordAccepted(implementationId, cast);
            MagicArcaneFlow.record(cast.player(), implementationId, cast.passive("mage_arcane_flow"));
        }
        return result;
    }

    public RangedNormalBow prepareCompiledNormalBow(Player player, Pos eye, Map<String, Double> stats, String weaponTag,
            BooleanSupplier active, BooleanSupplier held, ConditionEvents conditionEvents,
            Function<String, Resolved> passiveLookup,
            dev.astralrecord.server.feature.skill.scripting.program.InheritanceMasteryProgram.Plan plan, boolean extraVolley) {
        return RangedNormalBow.prepareCompiled(normalCast(player, eye, stats, weaponTag, active, held,
                conditionEvents, passiveLookup), plan, extraVolley);
    }

    private Cast normalCast(Player player, Pos eye, Map<String, Double> stats, String weaponTag,
                            BooleanSupplier active, BooleanSupplier held) {
        return normalCast(player, eye, stats, weaponTag, active, held, null, id -> resources.passive(player, id));
    }

    private Cast normalCast(Player player, Pos eye, Map<String, Double> stats, String weaponTag,
                            BooleanSupplier active, BooleanSupplier held, ConditionEvents conditionEvents,
                            Function<String, Resolved> passiveLookup) {
        var cast = snapshot(player, new JsonObject(), stats, Set.of(), ignored -> {}, null, active, weaponTag, held,
                passiveLookup, null, conditionEvents);
        Vec forward = eye.direction().normalize();
        Vec right = forward.cross(UP);
        return new Cast(player, cast.instance(), cast.feet(), eye.asVec(), forward,
                right.lengthSquared() > EPSILON ? right.normalize() : new Vec(1, 0, 0), cast.params(), cast.stats(),
                cast.recoverEnergyRatio(), cast.recoverMana(), active, supportTargetStats, cast.targeting(),
                cast.sigils(), resources, cast.manaRatio(), magic, weaponTag, held, passiveLookup, null, conditionEvents);
    }

    public void normalHit(Player player, LivingEntity target, Pos eye, Map<String, Double> stats, String weaponTag,
                          boolean melee, BooleanSupplier active, BooleanSupplier held) {
        normalHit(player, target, eye, stats, weaponTag, melee, active, held, null, id -> resources.passive(player, id));
    }

    public void normalHit(Player player, LivingEntity target, Pos eye, Map<String, Double> stats, String weaponTag,
                          boolean melee, BooleanSupplier active, BooleanSupplier held,
                          ConditionEvents conditionEvents, Function<String, Resolved> passiveLookup) {
        var cast = normalCast(player, eye, stats, weaponTag, active, held, conditionEvents, passiveLookup);
        if (!cast.present()) return;
        if (melee) CompiledMeleeDualCrestEffect.directHit(cast, target);
        magic.onDirectMobHit(cast, target, true, () -> resources.maximum("wizard_meteor"));
    }

    public boolean armCounter(Player player, Pos eye, Map<String, Double> stats, String weaponTag,
                              BooleanSupplier active, BooleanSupplier held) {
        return MeleeMigrationEffects.armCounter(normalCast(player, eye, stats, weaponTag, active, held));
    }

    public boolean counter(Player player, LivingEntity attacker) { return MeleeMigrationEffects.counter(player, attacker); }

    public static boolean orreryInProgress(Player player) {
        return WizardPassiveEffects.orreryInProgress(player);
    }

    public static void revokeOrreryChain(Player player) {
        WizardPassiveEffects.revokeOrreryChain(player);
    }

    public void clear(Player player) {
        MeleeMigrationEffects.clear(player);
        clearDualCrestMarks(player);
        DefensiveMigrationEffects.clear(player);
        MagicArcaneFlow.clear(player);
        magic.clear(player);
        RangedMigrationEffects.landed(player);
        clearWraithStep(player);
    }

    public boolean hasDualCrestMarks(Player player) { return CompiledMeleeDualCrestEffect.active(player); }

    public void clearDualCrestMarks(Player player) { CompiledMeleeDualCrestEffect.clearMarks(player); }

    public void forgetDualCrest(Player player) { CompiledMeleeDualCrestEffect.forget(player); }

    public boolean hasWraithStepReservation(Player player) {
        var state = RangedState.current(player);
        return state != null && state.phantomArrow.get() != null;
    }

    public void clearWraithStep(Player player) { RangedState.clearWraith(player); }

    public boolean tryAirShift(Player player, AirShiftProgram.Plan plan, Map<String, Double> stats, Vec worldInput,
                               BooleanSupplier active, BooleanSupplier spend, Runnable justDodge) {
        return CompiledAirShiftEffect.apply(snapshot(player, new JsonObject(), stats, Set.of(), ignored -> {}, null,
                active, "", active), plan, worldInput, spend, justDodge);
    }

    public static Map<String, Double> modifiers(Player player, Map<String, Double> base) {
        return RangedMigrationEffects.modifyStats(player, SkillBuffs.values(player, base));
    }

    public static double cooldownMultiplier(Player player, String id) {
        return RangedMigrationEffects.cooldownMultiplier(player, id);
    }

    private Cast snapshot(Player player, JsonObject params, Map<String, Double> stats, Set<String> sigils,
                          DoubleConsumer recoverEnergyRatio, DoubleConsumer recoverMana, BooleanSupplier active,
                          String weaponTag, BooleanSupplier weaponStillHeld) {
        return snapshot(player, params, stats, sigils, recoverEnergyRatio, recoverMana, active, weaponTag,
                weaponStillHeld, id -> resources.passive(player, id));
    }

    private Cast snapshot(Player player, JsonObject params, Map<String, Double> stats, Set<String> sigils,
                          DoubleConsumer recoverEnergyRatio, DoubleConsumer recoverMana, BooleanSupplier active,
                          String weaponTag, BooleanSupplier weaponStillHeld, Function<String, Resolved> passiveLookup) {
        return snapshot(player, params, stats, sigils, recoverEnergyRatio, recoverMana, active, weaponTag,
                weaponStillHeld, passiveLookup, null, null);
    }

    private Cast snapshot(Player player, JsonObject params, Map<String, Double> stats, Set<String> sigils,
                          DoubleConsumer recoverEnergyRatio, DoubleConsumer recoverMana, BooleanSupplier active,
                          String weaponTag, BooleanSupplier weaponStillHeld, Function<String, Resolved> passiveLookup,
                          DivineChaserProgram chaser, ConditionEvents conditionEvents) {
        return snapshot(player, params, stats, sigils, recoverEnergyRatio, recoverMana, active, weaponTag,
                weaponStillHeld, passiveLookup, chaser, conditionEvents, null);
    }

    private Cast snapshot(Player player, JsonObject params, Map<String, Double> stats, Set<String> sigils,
                          DoubleConsumer recoverEnergyRatio, DoubleConsumer recoverMana, BooleanSupplier active,
                          String weaponTag, BooleanSupplier weaponStillHeld, Function<String, Resolved> passiveLookup,
                          DivineChaserProgram chaser, ConditionEvents conditionEvents, TelemetryMeta telemetry) {
        Vec feet = player.getPosition().asVec();
        Vec eye = feet.add(0, player.getEyeHeight(), 0);
        Vec forward = player.getPosition().direction().normalize();
        Vec right = forward.cross(UP);
        right = right.lengthSquared() > EPSILON ? right.normalize() : new Vec(1, 0, 0);
        var targeting = new SkillTargeting(target -> hostileTarget.test(target)
                && (!(target instanceof CombatMob mob) || mob.canBeAttackedBy(player)));
        return new Cast(player, player.getInstance(), feet, eye, forward, right,
                params, Map.copyOf(stats), recoverEnergyRatio, recoverMana, active, supportTargetStats,
                targeting, Set.copyOf(sigils), resources, resources.manaRatio(player), magic, weaponTag, weaponStillHeld, passiveLookup, chaser, conditionEvents, telemetry);
    }

    public static void projectile(Cast cast, double range, double speed, double padding,
                           Particle trail, Particle impactParticle, BiConsumer<LivingEntity, Vec> hit,
                           BiConsumer<Vec, Vec> blockImpact) {
        projectile(cast, cast.eye, cast.forward, new Projectile(range, speed, padding, trail, impactParticle),
                1, hit, blockImpact);
    }

    public static void projectile(Cast cast, Vec origin, Vec aim, Projectile shot, int maximumHits,
                           BiConsumer<LivingEntity, Vec> hit, BiConsumer<Vec, Vec> blockImpact) {
        projectile(cast, origin, aim, shot, maximumHits, hit, blockImpact, null, null);
    }

    public static void projectile(Cast cast, Vec origin, Vec aim, Projectile shot, int maximumHits,
                           BiConsumer<LivingEntity, Vec> hit, BiConsumer<Vec, Vec> blockImpact,
                           java.util.function.Consumer<Vec> moveVisual, Runnable closeVisual) {
        projectile(cast, origin, aim, shot, maximumHits, hit, blockImpact, moveVisual, closeVisual, Set.of());
    }

    public static void projectile(Cast cast, Vec origin, Vec aim, Projectile shot, int maximumHits,
                           BiConsumer<LivingEntity, Vec> hit, BiConsumer<Vec, Vec> blockImpact,
                           java.util.function.Consumer<Vec> moveVisual, Runnable closeVisual,
                           Set<Player> visualViewers) {
        cast.instance.scheduler().scheduleTask(new Supplier<>() {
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
                var intercepted = shot.prismElement == null ? null
                        : cast.magic.prismIntercept(cast, shot.prismElement, current, aim, clear, shot.padding);
                boolean prismFirst = intercepted != null && intercepted.distance() >= 0
                        && (block == null ? intercepted.distance() <= clear : intercepted.distance() < clear);
                if (prismFirst) clear = intercepted.distance();
                var contacts = cast.targeting.line(cast.instance, current, aim, clear, shot.padding, block != null || prismFirst)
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
                if (prismFirst) {
                    trailStep(cast.instance, current, current.add(aim.mul(clear)), shot.trail, visualViewers);
                    intercepted.onHit().run();
                    return stop();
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
        }, TaskSchedule.nextTick());
    }

    private static void trailStep(Instance instance, Vec start, Vec end, Particle trail, Set<Player> visualViewers) {
        // 統合版は周囲のJava閲覧者の有無に関わらず常に終端1点の最小限パーティクル、
        // 非対応Java閲覧者へは従来の線分パーティクル、3D表示中のJava閲覧者へは粒子を送らない。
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

    public record Projectile(double range, double speed, double padding, Particle trail, Particle impact,
                      SkillDamage.Element prismElement) {
        public Projectile(double range, double speed, double padding, Particle trail, Particle impact) {
            this(range, speed, padding, trail, impact, null);
        }
    }

    /** パッシブを追加しても、発動・通常攻撃・複製に同じ一組の情報だけを渡す。 */
    public record ConditionEvents(ConditionStrikeProgram.Pair strikes, Supplier<PrismConditionProgram.Plan> prism,
                                  SpectralOrreryProgram orrery, Object orreryPublication,
                                  BooleanSupplier orreryMasterCurrent, BooleanSupplier orreryPublicationCurrent, WraithStepEvents wraithStep,
                                  CurseWeavingEvents curseWeaving, DualCrestEvents dualCrest,
                                  DeferredSkillPayment deferredPayment) {
        public ConditionEvents(ConditionStrikeProgram.Pair strikes, Supplier<PrismConditionProgram.Plan> prism,
                               SpectralOrreryProgram orrery, Object publication, BooleanSupplier masterCurrent,
                               BooleanSupplier publicationCurrent, WraithStepEvents wraithStep, CurseWeavingEvents curseWeaving,
                               DualCrestEvents dualCrest) {
            this(strikes, prism, orrery, publication, masterCurrent, publicationCurrent, wraithStep, curseWeaving, dualCrest, null);
        }

        public static ConditionEvents withDeferredPayment(ConditionEvents existing, DeferredSkillPayment payment) {
            Objects.requireNonNull(payment);
            var current = existing == null ? new ConditionEvents(null, () -> null) : existing;
            return new ConditionEvents(current.strikes, current.prism, current.orrery, current.orreryPublication,
                    current.orreryMasterCurrent, current.orreryPublicationCurrent, current.wraithStep,
                    current.curseWeaving, current.dualCrest, payment);
        }

        public ConditionEvents(ConditionStrikeProgram.Pair strikes, Supplier<PrismConditionProgram.Plan> prism,
                               SpectralOrreryProgram orrery, Object publication, BooleanSupplier masterCurrent,
                               BooleanSupplier publicationCurrent, WraithStepEvents wraithStep, CurseWeavingEvents curseWeaving) {
            this(strikes, prism, orrery, publication, masterCurrent, publicationCurrent, wraithStep, curseWeaving, null);
        }
        public ConditionEvents(ConditionStrikeProgram.Pair strikes, Supplier<PrismConditionProgram.Plan> prism,
                               SpectralOrreryProgram orrery, Object publication, BooleanSupplier masterCurrent,
                               BooleanSupplier publicationCurrent, WraithStepEvents wraithStep) {
            this(strikes, prism, orrery, publication, masterCurrent, publicationCurrent, wraithStep, null);
        }
        public ConditionEvents(ConditionStrikeProgram.Pair strikes, Supplier<PrismConditionProgram.Plan> prism,
                               WraithStepEvents wraithStep, CurseWeavingEvents curseWeaving) {
            this(strikes, prism, null, null, () -> false, () -> false, wraithStep, curseWeaving);
        }
        public ConditionEvents(ConditionStrikeProgram.Pair strikes, Supplier<PrismConditionProgram.Plan> prism) {
            this(strikes, prism, null, null, () -> false, () -> false, null);
        }
        public ConditionEvents(ConditionStrikeProgram.Pair strikes, Supplier<PrismConditionProgram.Plan> prism,
                               WraithStepEvents wraithStep) {
            this(strikes, prism, null, null, () -> false, () -> false, wraithStep);
        }
        public ConditionEvents(ConditionStrikeProgram.Pair strikes, Supplier<PrismConditionProgram.Plan> prism,
                               SpectralOrreryProgram orrery, Object publication,
                               BooleanSupplier masterCurrent, BooleanSupplier publicationCurrent) {
            this(strikes, prism, orrery, publication, masterCurrent, publicationCurrent, null);
        }
        public ConditionEvents {
            Objects.requireNonNull(prism);
            if (orrery != null) Objects.requireNonNull(orreryPublication);
            Objects.requireNonNull(orreryMasterCurrent);
            Objects.requireNonNull(orreryPublicationCurrent);
        }
    }

    public record CurseWeavingEvents(Supplier<CurseWeavingProgram.Plan> current) {
        public CurseWeavingEvents { Objects.requireNonNull(current); }
    }

    public record DualCrestEvents(Object owner, MeleeDualCrestProgram.Published rules,
                                  Supplier<MeleeDualCrestProgram.Plan> plan, BooleanSupplier currentGeneration,
                                  BooleanSupplier bound, java.util.function.DoubleSupplier energyReduction) {
        public DualCrestEvents {
            Objects.requireNonNull(owner);
            Objects.requireNonNull(rules);
            Objects.requireNonNull(plan);
            Objects.requireNonNull(currentGeneration);
            Objects.requireNonNull(bound);
            Objects.requireNonNull(energyReduction);
        }
    }

    public record WraithStepEvents(Supplier<WraithStepProgram.ArmPlan> armPlan, BooleanSupplier bound) {
        public WraithStepEvents { Objects.requireNonNull(armPlan); Objects.requireNonNull(bound); }
    }

    public record Cast(Player player, Instance instance, Vec feet, Vec eye, Vec forward, Vec right,
                JsonObject params, Map<String, Double> stats, DoubleConsumer recoverEnergyRatio, DoubleConsumer recoverMana,
                BooleanSupplier active, Function<Player, Map<String, Double>> supportTargetStats, SkillTargeting targeting,
                Set<String> sigils, Resources resources, double manaRatio, MagicMigrationEffects magic,
                String weaponTag, BooleanSupplier retainedWeapon, Function<String, Resolved> passiveLookup,
                DivineChaserProgram divineChaser, ConditionEvents conditionEvents, TelemetryMeta telemetry) {
        public Cast(Player player, Instance instance, Vec feet, Vec eye, Vec forward, Vec right,
             JsonObject params, Map<String, Double> stats, DoubleConsumer recoverEnergyRatio, DoubleConsumer recoverMana,
             BooleanSupplier active, Function<Player, Map<String, Double>> supportTargetStats, SkillTargeting targeting,
             Set<String> sigils, Resources resources, double manaRatio, MagicMigrationEffects magic,
             String weaponTag, BooleanSupplier retainedWeapon, Function<String, Resolved> passiveLookup,
             DivineChaserProgram divineChaser, ConditionEvents conditionEvents) {
            this(player, instance, feet, eye, forward, right, params, stats, recoverEnergyRatio, recoverMana,
                    active, supportTargetStats, targeting, sigils, resources, manaRatio, magic, weaponTag, retainedWeapon,
                    passiveLookup, divineChaser, conditionEvents, null);
        }
        public Cast(Player player, Instance instance, Vec feet, Vec eye, Vec forward, Vec right,
             JsonObject params, Map<String, Double> stats, DoubleConsumer recoverEnergyRatio, DoubleConsumer recoverMana,
             BooleanSupplier active, Function<Player, Map<String, Double>> supportTargetStats, SkillTargeting targeting,
             Set<String> sigils, Resources resources, double manaRatio, MagicMigrationEffects magic,
             String weaponTag, BooleanSupplier retainedWeapon, Function<String, Resolved> passiveLookup,
             DivineChaserProgram divineChaser) {
            this(player, instance, feet, eye, forward, right, params, stats, recoverEnergyRatio, recoverMana,
                    active, supportTargetStats, targeting, sigils, resources, manaRatio, magic, weaponTag, retainedWeapon,
                    passiveLookup, divineChaser, null);
        }

        public Cast(Player player, Instance instance, Vec feet, Vec eye, Vec forward, Vec right,
             JsonObject params, Map<String, Double> stats, DoubleConsumer recoverEnergyRatio, DoubleConsumer recoverMana,
             BooleanSupplier active, Function<Player, Map<String, Double>> supportTargetStats, SkillTargeting targeting,
             Set<String> sigils, Resources resources, double manaRatio, MagicMigrationEffects magic,
             String weaponTag, BooleanSupplier retainedWeapon, Function<String, Resolved> passiveLookup) {
            this(player, instance, feet, eye, forward, right, params, stats, recoverEnergyRatio, recoverMana,
                    active, supportTargetStats, targeting, sigils, resources, manaRatio, magic, weaponTag, retainedWeapon,
                    passiveLookup, null);
        }

        public Cast(Player player, Instance instance, Vec feet, Vec eye, Vec forward, Vec right,
             JsonObject params, Map<String, Double> stats, DoubleConsumer recoverEnergyRatio, DoubleConsumer recoverMana,
             BooleanSupplier active, Function<Player, Map<String, Double>> supportTargetStats, SkillTargeting targeting,
             Set<String> sigils, Resources resources, double manaRatio, MagicMigrationEffects magic,
             String weaponTag, BooleanSupplier retainedWeapon) {
            this(player, instance, feet, eye, forward, right, params, stats, recoverEnergyRatio, recoverMana,
                    active, supportTargetStats, targeting, sigils, resources, manaRatio, magic, weaponTag, retainedWeapon,
                    id -> resources.passive(player, id));
        }

        public boolean present() {
            return player.isOnline() && !player.isDead() && player.getInstance() == instance && active.getAsBoolean();
        }

        public boolean weaponStillHeld() { return present() && retainedWeapon.getAsBoolean(); }

        public Resolved passive(String skillId) { return present() ? passiveLookup.apply(skillId) : null; }

        public Cast withDivineChaser(DivineChaserProgram policy) {
            return new Cast(player, instance, feet, eye, forward, right, params, stats, recoverEnergyRatio, recoverMana,
                    active, supportTargetStats, targeting, sigils, resources, manaRatio, magic, weaponTag, retainedWeapon,
                    passiveLookup, policy, conditionEvents, telemetry);
        }

        public boolean hit(LivingEntity target, SkillDamage.Attack attack, SkillDamage.Element element, double ratio) {
            return strike(target, attack, element, ratio).damaged();
        }

        public SkillDamage.Hit strike(LivingEntity target, SkillDamage.Attack attack, SkillDamage.Element element, double ratio) {
            return strike(target, attack, Map.of(element, ratio));
        }

        public SkillDamage.Hit strike(LivingEntity target, SkillDamage.Attack attack, Map<SkillDamage.Element, Double> ratios) {
            if (!present()) return SkillDamage.Hit.MISSED;
            var hit = SkillDamage.hit(targeting, player, target, stats, attack, ratios, resources.targetStats(target));
            if (hit.damaged() || hit.evaded()) {
                resources.skillTelemetryHit(player, target, telemetry, attack, ratios, hit);
            }
            reportHit(target, hit);
            if (hit.damaged() && attack == SkillDamage.Attack.MAGIC)
                magic.onMagicHit(this, target, ratios, this::consume);
            if (hit.damaged()) {
                if (attack == SkillDamage.Attack.MELEE) CompiledMeleeDualCrestEffect.directHit(this, target);
                magic.onDirectMobHit(this, target, false, () -> resources.maximum("wizard_meteor"));
            }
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
            return condition(target, type, chance, duration, strength, attack, SkillConditions.DurationPolicy.STANDARD);
        }

        public boolean frostBallFreeze(LivingEntity target, double chance, long duration) {
            return condition(target, SkillConditions.Type.FROZEN, chance, duration, 1, SkillDamage.Attack.MAGIC,
                    SkillConditions.DurationPolicy.FROST_BALL);
        }

        private boolean condition(LivingEntity target, SkillConditions.Type type, double chance, long duration,
                                  double strength, SkillDamage.Attack attack, SkillConditions.DurationPolicy durationPolicy) {
            if (!present() || !targeting.canHit(instance, target)) return false;
            boolean applied = SkillConditions.apply(player, target, type, chance, duration, strength, attack, stats,
                    resources.targetStats(target), () -> present() && targeting.canHit(instance, target),
                    (victim, appliedDamage, finalDamage) -> {
                        boolean dead = victim.isDead();
                        resources.dotTelemetryHit(player, victim, telemetry, type, appliedDamage, finalDamage, dead);
                        resources.hit(player, victim, appliedDamage, finalDamage, false, dead);
                    },
                    durationPolicy);
            if (applied) {
                resources.conditionApplied(player, target, type);
                magic.onConditionApplied(this, target, type, this::consume);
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
            int removed = resources.clearNegativeBuffs(target) + SkillBuffs.clearNegative(target);
            for (var type : SkillConditions.Type.values()) if (SkillConditions.remove(target, type)) removed++;
            return removed;
        }

        public boolean buff(LivingEntity target, String id, long duration, List<SkillBuffs.Modifier> modifiers, boolean negative) {
            return present() && target.getInstance() == instance && SkillBuffs.apply(target, id, duration, modifiers, negative);
        }

        public double recoverMana(Player target, double amount) { return restore(target, Resource.MANA, amount); }

        public double recoverEnergy(Player target, double amount) { return restore(target, Resource.ENERGY, amount); }

        public double hpRecoveryMultiplier() {
            return SkillEffects.hpRecoveryMultiplier(magic, player);
        }

        public DeferredSkillPayment deferredPayment() {
            return conditionEvents == null ? null : conditionEvents.deferredPayment();
        }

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

        public void sound(Vec point, String sound, float volume, float pitch) {
            SkillVisuals.sound(instance, point, sound, volume, pitch);
        }

        public void later(int ticks, Runnable action) {
            if (ticks == 0) {
                if (present()) action.run();
                return;
            }
            instance.scheduler().scheduleTask(() -> {
                if (present()) action.run();
            }, TaskSchedule.tick(ticks), TaskSchedule.stop());
        }

        public void repeat(int frames, IntConsumer action) {
            repeat(frames, 1, action);
        }

        public void repeat(int frames, int interval, IntConsumer action) {
            repeat(frames, interval, action, () -> {});
        }

        public void repeat(int frames, int interval, IntConsumer action, Runnable finished) {
            instance.scheduler().scheduleTask(new Supplier<>() {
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
            }, TaskSchedule.nextTick());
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
