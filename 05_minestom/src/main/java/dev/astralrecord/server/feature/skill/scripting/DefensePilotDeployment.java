package dev.astralrecord.server.feature.skill.scripting;

import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.feature.skill.SkillDefinition;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.infrastructure.scripting.GraalScriptRuntime;
import dev.astralrecord.server.infrastructure.scripting.ScriptRegistry;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.graalvm.polyglot.Engine;
import dev.astralrecord.server.feature.skill.scripting.pilot.AdministratorShieldRechargePilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.AdventurerAstralEdgePilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.AdventurerBlastArrowPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.AdventurerLightningBoltPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.AdventurerManaBurstPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.AdventurerMeditationPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.AdventurerQuickShotPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.AdventurerSmashPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.ArcherAirShiftPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.BastionStrikePilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.ConditionStrikePilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.ElementalArrowPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.GroundTrapPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.HealArrowPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.HunterArrowRainPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.HunterBuildUpPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.HunterCrashArrowPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.HunterFadeShotPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.HunterPiercingLinePilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.HunterSpellStepPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.InheritanceMasteryPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.MageArcaneFlowPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.MageFireballPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.MageFrostBallPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.MageFrostBlizzardPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.MageHealAuraPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.MeleeDualCrestPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.PaladinDefensePilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.PaladinDivineChaserPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.PaladinGuardConvertPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.PaladinHolySmashPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.PaladinHolySmitePilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.PaladinShieldImpactPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.PhantomArcherCurseWeavingPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.PhantomArcherSpectralAttunementPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.PhantomArcherWraithStepPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.PhantomMarkArrowPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.PhantomShotPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.RipostePilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.SharpshooterRicochetArrowPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.SplitElementImpactPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.SpreadExplosionPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.StarweaveFollowupPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.SwordmasterBladeTempestPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.SwordmasterCrescentDuetPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.SwordmasterCrimsonDrivePilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.SwordmasterFlameLotusPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.SwordmasterFrostBloomPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.SwordmasterGaleReaperPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.SwordmasterHeartseekerPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.SwordmasterMirageRetreatPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.SwordmasterOverdrivePilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.SwordmasterSereneMendPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.SwordmasterStarCleavePilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.SwordmasterThunderLinePilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.SwordmasterTrinityEdgePilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.SwordmasterVortexEdgePilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.SwordsmanChallengingRoarPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.SwordsmanExeptStampPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.SwordsmanFlameRushPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.SwordsmanShieldDrainPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.WizardArcaneLancePilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.WizardArcaneOverloadPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.WizardManaSiphonPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.WizardManaVeilPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.WizardPrismConditionPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.WizardPrismaticDartPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.WizardRimeNovaPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.WizardSelfHealPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.WizardSpectralOrreryPilot;
import dev.astralrecord.server.feature.skill.scripting.pilot.WizardStormChainPilot;
import dev.astralrecord.server.feature.skill.scripting.program.AirShiftProgram;
import dev.astralrecord.server.feature.skill.scripting.program.AllyRecoveryCircleProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ArcaneFlowProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ArcaneLanceProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ArcaneOverloadProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ArrowRainProgram;
import dev.astralrecord.server.feature.skill.scripting.program.AstralEdgeProgram;
import dev.astralrecord.server.feature.skill.scripting.program.BastionStrikeProgram;
import dev.astralrecord.server.feature.skill.scripting.program.BladeTempestProgram;
import dev.astralrecord.server.feature.skill.scripting.program.BlastArrowProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ChallengingRoarProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ConditionStrikeProgram;
import dev.astralrecord.server.feature.skill.scripting.program.CrashArrowProgram;
import dev.astralrecord.server.feature.skill.scripting.program.CrescentDuetProgram;
import dev.astralrecord.server.feature.skill.scripting.program.CrimsonDriveProgram;
import dev.astralrecord.server.feature.skill.scripting.program.CurseWeavingProgram;
import dev.astralrecord.server.feature.skill.scripting.program.DivineChaserProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ElementalArrowProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ExeptStampProgram;
import dev.astralrecord.server.feature.skill.scripting.program.FadeShotProgram;
import dev.astralrecord.server.feature.skill.scripting.program.FireballProgram;
import dev.astralrecord.server.feature.skill.scripting.program.FlameLotusProgram;
import dev.astralrecord.server.feature.skill.scripting.program.FlameRushProgram;
import dev.astralrecord.server.feature.skill.scripting.program.FrostBallProgram;
import dev.astralrecord.server.feature.skill.scripting.program.FrostBlizzardProgram;
import dev.astralrecord.server.feature.skill.scripting.program.FrostBloomProgram;
import dev.astralrecord.server.feature.skill.scripting.program.GaleReaperProgram;
import dev.astralrecord.server.feature.skill.scripting.program.GroundTrapProgram;
import dev.astralrecord.server.feature.skill.scripting.program.GuardConvertProgram;
import dev.astralrecord.server.feature.skill.scripting.program.HealArrowProgram;
import dev.astralrecord.server.feature.skill.scripting.program.HealAuraProgram;
import dev.astralrecord.server.feature.skill.scripting.program.HeartseekerProgram;
import dev.astralrecord.server.feature.skill.scripting.program.HolySmashProgram;
import dev.astralrecord.server.feature.skill.scripting.program.HolySmiteProgram;
import dev.astralrecord.server.feature.skill.scripting.program.HunterBuildUpProgram;
import dev.astralrecord.server.feature.skill.scripting.program.HunterSpellStepProgram;
import dev.astralrecord.server.feature.skill.scripting.program.InheritanceMasteryProgram;
import dev.astralrecord.server.feature.skill.scripting.program.LightningBoltProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ManaBurstProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ManaSiphonProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ManaVeilProgram;
import dev.astralrecord.server.feature.skill.scripting.program.MeditationProgram;
import dev.astralrecord.server.feature.skill.scripting.program.MeleeDualCrestProgram;
import dev.astralrecord.server.feature.skill.scripting.program.MirageRetreatProgram;
import dev.astralrecord.server.feature.skill.scripting.program.OverdriveProgram;
import dev.astralrecord.server.feature.skill.scripting.program.PassiveDefenseProgram;
import dev.astralrecord.server.feature.skill.scripting.program.PhantomMarkArrowProgram;
import dev.astralrecord.server.feature.skill.scripting.program.PhantomShotProgram;
import dev.astralrecord.server.feature.skill.scripting.program.PiercingLineProgram;
import dev.astralrecord.server.feature.skill.scripting.program.PrismConditionProgram;
import dev.astralrecord.server.feature.skill.scripting.program.PrismaticDartProgram;
import dev.astralrecord.server.feature.skill.scripting.program.QuickShotProgram;
import dev.astralrecord.server.feature.skill.scripting.program.RicochetArrowProgram;
import dev.astralrecord.server.feature.skill.scripting.program.RimeNovaProgram;
import dev.astralrecord.server.feature.skill.scripting.program.RiposteProgram;
import dev.astralrecord.server.feature.skill.scripting.program.SelfHealProgram;
import dev.astralrecord.server.feature.skill.scripting.program.SereneMendProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ShieldActivationProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ShieldDrainProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ShieldImpactProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ShieldRechargeProgram;
import dev.astralrecord.server.feature.skill.scripting.program.SmashProgram;
import dev.astralrecord.server.feature.skill.scripting.program.SpectralAttunementProgram;
import dev.astralrecord.server.feature.skill.scripting.program.SpectralOrreryProgram;
import dev.astralrecord.server.feature.skill.scripting.program.SplitElementImpactProgram;
import dev.astralrecord.server.feature.skill.scripting.program.SpreadExplosionProgram;
import dev.astralrecord.server.feature.skill.scripting.program.StarCleaveProgram;
import dev.astralrecord.server.feature.skill.scripting.program.StarweaveFollowupProgram;
import dev.astralrecord.server.feature.skill.scripting.program.StormChainProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ThunderLineProgram;
import dev.astralrecord.server.feature.skill.scripting.program.TrinityEdgeProgram;
import dev.astralrecord.server.feature.skill.scripting.program.VortexEdgeProgram;
import dev.astralrecord.server.feature.skill.scripting.program.WraithStepProgram;
import dev.astralrecord.server.infrastructure.scripting.ActivePrograms;
import dev.astralrecord.server.infrastructure.scripting.ScriptBundle;
import dev.astralrecord.server.infrastructure.scripting.ScriptBundleWatcher;
import dev.astralrecord.server.infrastructure.scripting.ScriptCapabilityCompiler;
import dev.astralrecord.server.infrastructure.scripting.ScriptDeploymentSettings;
import dev.astralrecord.server.infrastructure.scripting.ScriptDeploymentStatus;
import dev.astralrecord.server.infrastructure.scripting.ScriptEngineBootstrap;

/** Isolated cutover. Combat consumes only an immutable validated TypeScript rule. */
public final class DefensePilotDeployment implements AutoCloseable {
    private static final ScriptRegistry.Key KEY = PaladinDefensePilot.KEY;
    private static final String SEED_FINGERPRINT =
            "7eda53ee736d10811d00a14680a363c9930bb1ac5052a6b31f7f612dc78aa521";
    private final Optional<ScriptEngineBootstrap.TestDeployment> deployment;
    private static final String GAMEPLAY_SEED_FINGERPRINT =
            "33a3e103a987709541e5f69b21ee8f6e2c614142b7af0831863ed8bfdc101871";
    private final boolean gameplay;
    private static final String REUSE_CONTRACT = "declaration-host-v1";
    private static final Map<String, String> AUDITED_REUSE = auditedReuse();
    private final ScriptCapabilityCompiler.PlanCache planCache = new ScriptCapabilityCompiler.PlanCache(64);

    private static Map<String, String> auditedReuse() {
        var values = new java.util.Properties();
        try (var stream = DefensePilotDeployment.class.getResourceAsStream("audited-plan-reuse-v1.properties")) {
            if (stream == null) return Map.of();
            values.load(stream);
        } catch (IOException | IllegalArgumentException invalid) {
            return Map.of(); // キャッシュが無効でも検証と承認には影響しない。
        }
        return values.stringPropertyNames().stream()
                .filter(id -> id.matches("[a-z0-9_]+") && values.getProperty(id).matches("[a-f0-9]{64}"))
                .collect(Collectors.toUnmodifiableMap(Function.identity(), values::getProperty));
    }
    private static final Set<String> ACTIVE_MANAGED = Set.of(WizardSelfHealPilot.KEY.id(), MageHealAuraPilot.KEY.id(),
            WizardPrismaticDartPilot.KEY.id(), MageFireballPilot.KEY.id(), WizardManaSiphonPilot.KEY.id(),
            MageFrostBallPilot.KEY.id(), PaladinHolySmashPilot.KEY.id(), WizardArcaneLancePilot.KEY.id(), HunterBuildUpPilot.KEY.id(), WizardArcaneOverloadPilot.KEY.id(), WizardManaVeilPilot.KEY.id(), HunterCrashArrowPilot.KEY.id(), AdventurerManaBurstPilot.KEY.id(), SwordsmanFlameRushPilot.KEY.id(), WizardRimeNovaPilot.KEY.id(), PiercingLineProgram.ID, AdventurerLightningBoltPilot.KEY.id(), HunterFadeShotPilot.KEY.id(), WizardStormChainPilot.KEY.id(), SwordsmanChallengingRoarPilot.KEY.id(), AdventurerQuickShotPilot.KEY.id(), AdventurerSmashPilot.KEY.id(), AdventurerAstralEdgePilot.KEY.id(), AdventurerBlastArrowPilot.KEY.id(), HunterArrowRainPilot.KEY.id(), PaladinHolySmitePilot.KEY.id(), HealArrowPilot.NORMAL_KEY.id(), HealArrowPilot.ALPHA_KEY.id(), SwordmasterSereneMendPilot.KEY.id(), SwordmasterThunderLinePilot.KEY.id(), SwordmasterCrimsonDrivePilot.KEY.id(), SwordmasterFrostBloomPilot.KEY.id(), SwordmasterFlameLotusPilot.KEY.id(), SwordmasterTrinityEdgePilot.KEY.id(), SwordmasterOverdrivePilot.KEY.id(), RipostePilot.NORMAL_KEY.id(), RipostePilot.REVENGE_KEY.id(), SwordsmanExeptStampPilot.KEY.id(), SwordsmanShieldDrainPilot.KEY.id(), SwordmasterGaleReaperPilot.KEY.id(), SwordmasterHeartseekerPilot.KEY.id(), SwordmasterMirageRetreatPilot.KEY.id(), SwordmasterCrescentDuetPilot.KEY.id(), SwordmasterStarCleavePilot.KEY.id(), SwordmasterBladeTempestPilot.KEY.id(), SwordmasterVortexEdgePilot.KEY.id(), PaladinShieldImpactPilot.KEY.id(), SharpshooterRicochetArrowPilot.KEY.id(), PhantomShotPilot.KEY.id(), ElementalArrowPilot.FIRE_KEY.id(), ElementalArrowPilot.ICE_KEY.id(), PhantomMarkArrowPilot.SHADOW.id(), PhantomMarkArrowPilot.SOUL.id(), GroundTrapPilot.KEY.id(), SplitElementImpactPilot.KEY.id(), SpreadExplosionPilot.KEY.id(), MageFrostBlizzardPilot.KEY.id());
    /** 命令受付の一回の読み取りで、発動効果と詠唱ポリシーを同じ世代に固定する。 */
    public record CastRules(ActivePrograms.Snapshot<SkillEffects.ActiveInvocation, SkillEffects.Execution> active,
            ArcaneFlowProgram.Published arcaneFlow, GuardConvertProgram.Published guardConvert,
            HunterSpellStepPublication spellStep, MeditationProgram.Published meditation,
            DivineChaserProgram.Published divineChaser, SpectralAttunementProgram.Published spectralAttunement,
            PrismConditionProgram.Published prismCondition, ConditionStrikeProgram.Published conditionStrikes,
            AirShiftProgram.Published airShift, BastionStrikeProgram.Published bastionStrike,
            SpectralOrreryProgram.Published spectralOrrery, WraithStepProgram.Published wraithStep,
            ShieldRechargeProgram.Published shieldRecharge, CurseWeavingProgram.Published curseWeaving,
            MeleeDualCrestProgram.Published dualCrest, StarweaveFollowupProgram.Published starweaveFollowup,
            InheritanceMasteryProgram.Published inheritanceMastery) {
        public CastRules(ActivePrograms.Snapshot<SkillEffects.ActiveInvocation, SkillEffects.Execution> active,
                         ArcaneFlowProgram.Published arcaneFlow, GuardConvertProgram.Published guardConvert,
                         HunterSpellStepPublication spellStep, MeditationProgram.Published meditation,
                         DivineChaserProgram.Published divineChaser, SpectralAttunementProgram.Published spectralAttunement,
                         PrismConditionProgram.Published prismCondition, ConditionStrikeProgram.Published conditionStrikes,
                         AirShiftProgram.Published airShift, BastionStrikeProgram.Published bastionStrike,
                         SpectralOrreryProgram.Published spectralOrrery, WraithStepProgram.Published wraithStep,
                         ShieldRechargeProgram.Published shieldRecharge, CurseWeavingProgram.Published curseWeaving,
                         MeleeDualCrestProgram.Published dualCrest, StarweaveFollowupProgram.Published starweaveFollowup) {
            this(active, arcaneFlow, guardConvert, spellStep, meditation, divineChaser, spectralAttunement,
                    prismCondition, conditionStrikes, airShift, bastionStrike, spectralOrrery, wraithStep,
                    shieldRecharge, curseWeaving, dualCrest, starweaveFollowup, null);
        }
        public CastRules(ActivePrograms.Snapshot<SkillEffects.ActiveInvocation, SkillEffects.Execution> active,
                         ArcaneFlowProgram.Published arcaneFlow, GuardConvertProgram.Published guardConvert,
                         HunterSpellStepPublication spellStep, MeditationProgram.Published meditation,
                         DivineChaserProgram.Published divineChaser, SpectralAttunementProgram.Published spectralAttunement,
                         PrismConditionProgram.Published prismCondition, ConditionStrikeProgram.Published conditionStrikes,
                         AirShiftProgram.Published airShift, BastionStrikeProgram.Published bastionStrike,
                         SpectralOrreryProgram.Published spectralOrrery, WraithStepProgram.Published wraithStep,
                         ShieldRechargeProgram.Published shieldRecharge, CurseWeavingProgram.Published curseWeaving,
                         MeleeDualCrestProgram.Published dualCrest) {
            this(active, arcaneFlow, guardConvert, spellStep, meditation, divineChaser, spectralAttunement,
                    prismCondition, conditionStrikes, airShift, bastionStrike, spectralOrrery, wraithStep,
                    shieldRecharge, curseWeaving, dualCrest, null);
        }
        public CastRules(ActivePrograms.Snapshot<SkillEffects.ActiveInvocation, SkillEffects.Execution> active,
                         ArcaneFlowProgram.Published arcaneFlow, GuardConvertProgram.Published guardConvert,
                         HunterSpellStepPublication spellStep, MeditationProgram.Published meditation,
                         DivineChaserProgram.Published divineChaser, SpectralAttunementProgram.Published spectralAttunement,
                         PrismConditionProgram.Published prismCondition, ConditionStrikeProgram.Published conditionStrikes,
                         AirShiftProgram.Published airShift, BastionStrikeProgram.Published bastionStrike,
                         SpectralOrreryProgram.Published spectralOrrery, WraithStepProgram.Published wraithStep,
                         ShieldRechargeProgram.Published shieldRecharge, CurseWeavingProgram.Published curseWeaving) {
            this(active, arcaneFlow, guardConvert, spellStep, meditation, divineChaser, spectralAttunement,
                    prismCondition, conditionStrikes, airShift, bastionStrike, spectralOrrery, wraithStep, shieldRecharge, curseWeaving, null);
        }
        public CastRules(ActivePrograms.Snapshot<SkillEffects.ActiveInvocation, SkillEffects.Execution> active,
                         ArcaneFlowProgram.Published arcaneFlow, GuardConvertProgram.Published guardConvert,
                         HunterSpellStepPublication spellStep, MeditationProgram.Published meditation,
                         DivineChaserProgram.Published divineChaser, SpectralAttunementProgram.Published spectralAttunement,
                         PrismConditionProgram.Published prismCondition, ConditionStrikeProgram.Published conditionStrikes,
                         AirShiftProgram.Published airShift, BastionStrikeProgram.Published bastionStrike,
                         SpectralOrreryProgram.Published spectralOrrery, WraithStepProgram.Published wraithStep,
                         ShieldRechargeProgram.Published shieldRecharge) {
            this(active, arcaneFlow, guardConvert, spellStep, meditation, divineChaser, spectralAttunement,
                    prismCondition, conditionStrikes, airShift, bastionStrike, spectralOrrery, wraithStep, shieldRecharge, null);
        }
        public CastRules(ActivePrograms.Snapshot<SkillEffects.ActiveInvocation, SkillEffects.Execution> active,
                         ArcaneFlowProgram.Published arcaneFlow, GuardConvertProgram.Published guardConvert,
                         HunterSpellStepPublication spellStep, MeditationProgram.Published meditation,
                         DivineChaserProgram.Published divineChaser, SpectralAttunementProgram.Published spectralAttunement,
                         PrismConditionProgram.Published prismCondition, ConditionStrikeProgram.Published conditionStrikes,
                         AirShiftProgram.Published airShift, BastionStrikeProgram.Published bastionStrike,
                         SpectralOrreryProgram.Published spectralOrrery, WraithStepProgram.Published wraithStep) {
            this(active, arcaneFlow, guardConvert, spellStep, meditation, divineChaser, spectralAttunement,
                    prismCondition, conditionStrikes, airShift, bastionStrike, spectralOrrery, wraithStep, null);
        }
        public CastRules(ActivePrograms.Snapshot<SkillEffects.ActiveInvocation, SkillEffects.Execution> active,
                         ArcaneFlowProgram.Published arcaneFlow, GuardConvertProgram.Published guardConvert,
                         HunterSpellStepPublication spellStep, MeditationProgram.Published meditation,
                         DivineChaserProgram.Published divineChaser, SpectralAttunementProgram.Published spectralAttunement,
                         PrismConditionProgram.Published prismCondition, ConditionStrikeProgram.Published conditionStrikes,
                         AirShiftProgram.Published airShift, BastionStrikeProgram.Published bastionStrike) {
            this(active, arcaneFlow, guardConvert, spellStep, meditation, divineChaser, spectralAttunement,
                    prismCondition, conditionStrikes, airShift, bastionStrike, null, null);
        }
        public CastRules(ActivePrograms.Snapshot<SkillEffects.ActiveInvocation, SkillEffects.Execution> active,
                         ArcaneFlowProgram.Published arcaneFlow, GuardConvertProgram.Published guardConvert,
                         HunterSpellStepPublication spellStep, MeditationProgram.Published meditation,
                         DivineChaserProgram.Published divineChaser, SpectralAttunementProgram.Published spectralAttunement,
                         PrismConditionProgram.Published prismCondition, ConditionStrikeProgram.Published conditionStrikes) {
            this(active, arcaneFlow, guardConvert, spellStep, meditation, divineChaser, spectralAttunement,
                    prismCondition, conditionStrikes, null, null);
        }
        public CastRules(ActivePrograms.Snapshot<SkillEffects.ActiveInvocation, SkillEffects.Execution> active,
                         ArcaneFlowProgram.Published arcaneFlow, GuardConvertProgram.Published guardConvert,
                         HunterSpellStepPublication spellStep, MeditationProgram.Published meditation,
                         DivineChaserProgram.Published divineChaser, SpectralAttunementProgram.Published spectralAttunement) {
            this(active, arcaneFlow, guardConvert, spellStep, meditation, divineChaser, spectralAttunement, null, null);
        }
        public CastRules(ActivePrograms.Snapshot<SkillEffects.ActiveInvocation, SkillEffects.Execution> active,
                         ArcaneFlowProgram.Published arcaneFlow, GuardConvertProgram.Published guardConvert,
                         HunterSpellStepPublication spellStep, MeditationProgram.Published meditation,
                         DivineChaserProgram.Published divineChaser) {
            this(active, arcaneFlow, guardConvert, spellStep, meditation, divineChaser, null);
        }
        public CastRules(ActivePrograms.Snapshot<SkillEffects.ActiveInvocation, SkillEffects.Execution> active,
                         ArcaneFlowProgram.Published arcaneFlow, GuardConvertProgram.Published guardConvert,
                         HunterSpellStepPublication spellStep) {
            this(active, arcaneFlow, guardConvert, spellStep, null, null);
        }

        public CastRules(ActivePrograms.Snapshot<SkillEffects.ActiveInvocation, SkillEffects.Execution> active,
                         ArcaneFlowProgram.Published arcaneFlow, GuardConvertProgram.Published guardConvert) {
            this(active, arcaneFlow, guardConvert, null);
        }
        public CastRules(ActivePrograms.Snapshot<SkillEffects.ActiveInvocation, SkillEffects.Execution> active,
                         ArcaneFlowProgram.Published arcaneFlow) {
            this(active, arcaneFlow, null);
        }
        public CastRules {
            Objects.requireNonNull(active);
            if (arcaneFlow != null && !arcaneFlow.matches(active.master(), active.generation()))
                throw new IllegalArgumentException("Arcane Flow and active effect generation do not match");
            if (guardConvert != null && !guardConvert.matches(active.master(), active.generation()))
                throw new IllegalArgumentException("Guard Convert and active effect generation do not match");
            if (spellStep != null && !spellStep.matches(active.master(), active.generation()))
                throw new IllegalArgumentException("Spell Step and active effect generation do not match");
            if (meditation != null && !meditation.matches(active.master(), active.generation()))
                throw new IllegalArgumentException("Meditation and active effect generation do not match");
            if (divineChaser != null && !divineChaser.matches(active.master(), active.generation()))
                throw new IllegalArgumentException("Divine Chaser and active effect generation do not match");
            if (spectralAttunement != null && !spectralAttunement.matches(active.master(), active.generation()))
                throw new IllegalArgumentException("Spectral Attunement and active effect generation do not match");
            if (prismCondition != null && !prismCondition.matches(active.master(), active.generation()))
                throw new IllegalArgumentException("Prism Condition and active effect generation do not match");
            if (conditionStrikes != null && !conditionStrikes.matches(active.master(), active.generation()))
                throw new IllegalArgumentException("Condition Strikes and active effect generation do not match");
            if (spectralOrrery != null && !spectralOrrery.matches(active.master(), active.generation()))
                throw new IllegalArgumentException("Spectral Orrery and active effect generation do not match");
            if (airShift != null && !airShift.matches(active.master(), active.generation()))
                throw new IllegalArgumentException("Air Shift and active effect generation do not match");
            if (bastionStrike != null && !bastionStrike.matches(active.master(), active.generation()))
                throw new IllegalArgumentException("Bastion Strike and active effect generation do not match");
            if (curseWeaving != null && !curseWeaving.matches(active.master(), active.generation()))
                throw new IllegalArgumentException("Curse Weaving and active effect generation do not match");
            if (wraithStep != null && !wraithStep.matches(active.master(), active.generation()))
                throw new IllegalArgumentException("Wraith Step and active effect generation do not match");
            if (shieldRecharge != null && !shieldRecharge.matches(active.master(), active.generation()))
                throw new IllegalArgumentException("Shield Recharge and active effect generation do not match");
            if (dualCrest != null && !dualCrest.matches(active.master(), active.generation()))
                throw new IllegalArgumentException("Dual Crest and active effect generation do not match");
            if (starweaveFollowup != null && !starweaveFollowup.matches(active.master(), active.generation()))
                throw new IllegalArgumentException("Starweave and active effect generation do not match");
            if (inheritanceMastery != null && !inheritanceMastery.matches(active.master(), active.generation()))
                throw new IllegalArgumentException("Inheritance Mastery and active effect generation do not match");
        }
    }
    private record Rules(DefensePrograms.Snapshot defense, CastRules casts,
            ShieldActivationProgram.Published shieldActivation, ScriptBundle source, boolean requireLiveReceipt,
            ScriptDeploymentStatus.Source origin, ScriptCapabilityCompiler.Generation compiled) {
        public Rules withSource(ScriptBundle bundle, ScriptDeploymentStatus.Source from) {
            return new Rules(defense, casts, shieldActivation, bundle, false, from, compiled);
        }
        public Rules recheckReceipt() { return new Rules(defense, casts, shieldActivation, source, true, origin, compiled); }
    }
    private record LoadedActive(String implementationId, String sourceDigest,
            ActivePrograms.Handler<SkillEffects.ActiveInvocation, SkillEffects.Execution> handler) {}
    private record Active(AtomicReference<Rules> rules, ActivePrograms.Declarations declarations) {}
    private final MasterData.AttachmentKey<Active> key = new MasterData.AttachmentKey<>(Active.class);
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Object publication = new Object();
    private ScriptBundleWatcher watcher;
    // Guarded by the same monitor that serializes MasterData.refresh.
    private ScriptBundle pending;
    private final AtomicReference<ScriptDeploymentStatus> status =
            new AtomicReference<>(ScriptDeploymentStatus.initial(Instant.now()));

    public ScriptDeploymentStatus status() { return status.get(); }

    private void recordStatus(java.util.function.UnaryOperator<ScriptDeploymentStatus> record) {
        ScriptDeploymentStatus before;
        ScriptDeploymentStatus after;
        do {
            before = status.get();
            after = record.apply(before);
            if (after.outcome() == before.outcome() && after.reason() == before.reason()
                    && after.candidate().equals(before.candidate()) && after.active().equals(before.active())) return;
        } while (!status.compareAndSet(before, after));
        System.out.println(after.structuredLine());
    }

    private void observePublished(MasterData.Snapshot master, Rules rules) {
        // 実公開が成立した後にだけ準備用キャッシュを入れ替える。
        planCache.acceptPublished(rules.compiled());
        var version = new ScriptDeploymentStatus.Version(rules.source().fingerprint(),
                new ScriptDeploymentStatus.RestVersion(master.revision(), master.generation()));
        recordStatus(before -> before.published(Instant.now(), version, rules.origin()));
    }

    private void rejection(ScriptDeploymentStatus.Reason reason, ScriptDeploymentStatus.Candidate candidate) {
        recordStatus(before -> before.rejected(Instant.now(), reason, candidate));
    }

    public DefensePilotDeployment(ScriptEngineBootstrap.TestDeployment deployment) {
        this(Optional.of(deployment));
    }

    public DefensePilotDeployment(Optional<ScriptEngineBootstrap.TestDeployment> deployment) {
        this(deployment, false);
    }

    private DefensePilotDeployment(Optional<ScriptEngineBootstrap.TestDeployment> deployment, boolean gameplay) {
        this.deployment = Objects.requireNonNull(deployment);
        this.gameplay = gameplay;
    }

    /** 通常サーバーには移植済みの全プログラムが必要。単独入口は隔離比較試験に限る。 */
    public static DefensePilotDeployment gameplay(Optional<ScriptEngineBootstrap.TestDeployment> deployment) {
        return new DefensePilotDeployment(deployment, true);
    }

    public MasterData createMasterData(MasterData.Source source) {
        var owner = new AtomicReference<MasterData>();
        var loader = new MasterData(source, key, master -> {
            var dynamic = dynamic(master);
            var declared = dynamic == null ? Set.<String>of() : dynamic.keys().stream()
                    .map(ScriptRegistry.Key::id).collect(Collectors.toUnmodifiableSet());
            try {
                return new Active(new AtomicReference<>(prepare(master, previousRules(owner.get()))),
                        new ActivePrograms.Declarations(master, declared, Set.of()));
            } catch (IOException rejected) {
                rejection(previousRules(owner.get()) == null ? ScriptDeploymentStatus.Reason.NO_AUTHORIZED_BOOT_PAIR
                                : ScriptDeploymentStatus.Reason.INCOMPATIBLE_PAIR,
                        ScriptDeploymentStatus.Candidate.unknown());
                throw rejected;
            }
        }, (master, staged) -> {
            var rules = staged.rules().get();
            if (!rules.requireLiveReceipt()) return;
            var receipt = deployment.orElseThrow().trustedRoot().resolve("approved-current.sha256");
            if (!approvedDigestMatches(receipt, rules.source().fingerprint())) {
                rejection(ScriptDeploymentStatus.Reason.APPROVAL_CHANGED, ScriptDeploymentStatus.Candidate.artifact(
                        rules.source().fingerprint(), rules.origin()));
                throw new IOException("Dynamic script approval changed before publication");
            }
        }, (master, published) -> observePublished(master, published.rules().get()));
        owner.set(loader);
        return loader;
    }

    private Rules previousRules(MasterData owner) {
        try {
            return owner.snapshot().attachment(key).map(state -> state.rules().get()).orElse(null);
        } catch (IllegalStateException beforeFirstPublication) {
            return null;
        }
    }

    public DefensePrograms programs(MasterData masters) {
        return () -> active(masters.snapshot()).rules().get().defense();
    }

    public ActivePrograms<SkillEffects.ActiveInvocation, SkillEffects.Execution> activePrograms() {
        return new ActivePrograms<>(gameplay ? ACTIVE_MANAGED : Set.of(),
                master -> {
                    var rules = castRules(master);
                    return rules == null ? null : rules.active();
                }, master -> master.attachment(key).map(Active::declarations).orElse(null));
    }

    public CastRules castRules(MasterData.Snapshot master) {
        return master.attachment(key).map(a -> a.rules().get().casts()).orElse(null);
    }

    public ShieldActivationProgram.Published shieldActivation(MasterData.Snapshot master) {
        return master.attachment(key).map(a -> a.rules().get().shieldActivation()).orElse(null);
    }

    private Active active(MasterData.Snapshot master) {
        return master.attachment(key).orElseThrow(
                () -> new IllegalStateException("Validated TypeScript defense rule is unavailable"));
    }

    /** The independent approved receipt must be in place before replacing current/current.json. */
    public synchronized void watch(MasterData masters, Consumer<Exception> report) throws IOException {
        if (watcher != null || closed.get()) throw new IllegalStateException("Script watcher already used");
        if (deployment.isEmpty()) return; // 同梱の初期版は変更しない。
        watcher = new ScriptBundleWatcher(deployment.orElseThrow().trustedRoot().resolve("current"), Duration.ofMillis(150),
                next -> refresh(masters, next), failure -> {
                    var observed = status.get();
                    if (observed.outcome() != ScriptDeploymentStatus.Outcome.RETAINED
                            && observed.outcome() != ScriptDeploymentStatus.Outcome.FAILED)
                        rejection(ScriptDeploymentStatus.Reason.INVALID_MANIFEST, ScriptDeploymentStatus.Candidate.unknown());
                    report.accept(failure);
                });
    }

    private void refresh(MasterData masters, ScriptBundle next) throws Exception {
        synchronized (masters) {
            if (closed.get()) return;
            var master = masters.snapshot();
            var previous = active(master).rules().get().source();
            // 現在と同じ成果物は何も公開しない。起動直後の監視通知にも承認ファイルを要求しない。
            if (previous != null && previous.fingerprint().equals(next.fingerprint())) return;
            var external = deployment.orElseThrow();
            Path receipt = external.trustedRoot().resolve("approved-current.sha256");
            var attempt = ScriptDeploymentStatus.Candidate.artifact(next.fingerprint(), ScriptDeploymentStatus.Source.HOT_UPDATE);
            if (!approvedDigestMatches(receipt, next.fingerprint())) {
                rejection(ScriptDeploymentStatus.Reason.APPROVAL_MISMATCH, attempt);
                throw new IOException("Unapproved defense script update");
            }
            var required = identity(master).required();
            var received = keys(next);
            if (gameplay && !received.equals(required)) {
                var fixed = new java.util.HashSet<>(required);
                fixed.removeAll(dynamic(master).keys());
                if (!received.containsAll(fixed)) {
                    rejection(ScriptDeploymentStatus.Reason.INCOMPATIBLE_PAIR, attempt);
                    throw new IOException("Script capability manifest does not match exactly");
                }
                // 新しい ID 集合は外部の候補だけ先に届く場合がある。ここでは旧組を保持する。
                pending = next;
                recordStatus(before -> before.waitingForPair(Instant.now(), attempt));
                masters.refreshIfChanged();
                return;
            }
            pending = null;
            Rules prepared;
            try {
                prepared = compile(master, next);
            } catch (Exception failure) {
                rejection(ScriptDeploymentStatus.Reason.PROGRAM_REJECTED, attempt);
                throw failure;
            }
            synchronized (publication) {
                if (closed.get()) return;
                if (!approvedDigestMatches(receipt, next.fingerprint())) {
                    rejection(ScriptDeploymentStatus.Reason.APPROVAL_CHANGED, attempt);
                    throw new IOException("Defense script approval changed while preparing the update");
                }
                active(master).rules().set(prepared);
                observePublished(master, prepared);
            }
        }
    }

    private static boolean approvedDigestMatches(Path path, String expected) throws IOException {
        return ScriptDeploymentSettings.readApprovedCurrent(path).filter(expected::equals).isPresent();
    }

    private static Set<ScriptRegistry.Key> keys(ScriptBundle bundle) {
        return bundle.entries().stream().map(entry -> new ScriptRegistry.Key(
                ScriptRegistry.Kind.valueOf(entry.kind().name()), entry.id())).collect(Collectors.toUnmodifiableSet());
    }

    private Rules prepare(MasterData.Snapshot master, Rules previous) throws IOException {
        try {
            if (closed.get()) throw new IOException("Script deployment is closed");
            if (pending != null && keys(pending).equals(identity(master).required())) {
                var receipt = deployment.orElseThrow().trustedRoot().resolve("approved-current.sha256");
                if (approvedDigestMatches(receipt, pending.fingerprint())) {
                    var ready = compile(master, pending);
                    if (!approvedDigestMatches(receipt, pending.fingerprint()))
                        throw new IOException("Dynamic script approval changed while preparing the master");
                    return ready.recheckReceipt();
                }
            }
            return previous == null ? boot(master) : compile(master, previous.source()).withSource(previous.source(), previous.origin());
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            throw new IOException("Defense script preparation interrupted", cancelled);
        } catch (Exception rejected) {
            throw new IOException("Unable to validate an approved TypeScript defense rule for the master", rejected);
        }
    }

    private Rules compile(MasterData.Snapshot master, ScriptBundle next) throws Exception {
        var identity = identity(master);
        try (var resources = new Resources(master, gameplay, dynamic(master), planCache, ignored -> {})) {
            var program = resources.load(next);
            var entries = new java.util.HashMap<ScriptRegistry.Key, String>();
            identity.required().forEach(key -> entries.put(key, next.fingerprint()));
            if (program.inheritanceMastery() != null) {
                var digest = next.entries().stream().filter(entry -> entry.kind() == ScriptBundle.Kind.SKILL
                        && InheritanceMasteryProgram.ID.equals(entry.id())).findFirst().orElseThrow().sha256();
                entries.put(InheritanceMasteryPilot.KEY, digest);
            }
            var prepared = new ScriptRegistry.Prepared<>(next.fingerprint(), identity, entries, program);
            return snapshot(master, prepared).withSource(next, ScriptDeploymentStatus.Source.HOT_UPDATE);
        }
    }

    private Rules boot(MasterData.Snapshot master) throws Exception {
        var declarations = dynamic(master);
        var selectedSource = new AtomicReference<ScriptBundle>();
        var bootstrap = ScriptEngineBootstrap.startEnabled(deployment,
                gameplay ? GAMEPLAY_SEED_FINGERPRINT : SEED_FINGERPRINT, identity(master),
                () -> new Resources(master, gameplay, declarations, planCache, selectedSource::set));
        try (bootstrap; var lease = bootstrap.acquire(KEY).orElseThrow()) {
            var source = selectedSource.get();
            if (source == null || !source.entries().stream().collect(Collectors.toUnmodifiableMap(
                    entry -> new ScriptRegistry.Key(ScriptRegistry.Kind.valueOf(entry.kind().name()), entry.id()),
                    ScriptBundle.Entry::sha256)).equals(lease.prepared().entries()))
                throw new IOException("Validated script package source was not retained");
            boolean currentReceipt = bootstrap.bootedFrom() == ScriptEngineBootstrap.Slot.CURRENT
                    && deployment.filter(ScriptEngineBootstrap.TestDeployment::currentFromReceipt).isPresent();
            var origin = switch (bootstrap.bootedFrom()) {
                case BUNDLED -> ScriptDeploymentStatus.Source.BUNDLED;
                case CURRENT -> currentReceipt ? ScriptDeploymentStatus.Source.CURRENT_RECEIPT : ScriptDeploymentStatus.Source.CURRENT_PIN;
                case LAST_KNOWN_GOOD -> ScriptDeploymentStatus.Source.LAST_KNOWN_GOOD;
            };
            var ready = snapshot(master, lease.prepared()).withSource(source, origin);
            return currentReceipt ? ready.recheckReceipt() : ready;
        } finally {
            bootstrap.termination().toCompletableFuture().get(15, TimeUnit.SECONDS);
        }
    }

    private static Rules snapshot(MasterData.Snapshot master,
            ScriptRegistry.Prepared<MasterData.Snapshot, Loaded> prepared) {
        var pair = prepared.environment();
        var defense = new ScriptRegistry.Prepared<>(prepared.version(), prepared.master(), prepared.entries(), pair.defense());
        var sourceDigests = pair.active().stream().collect(Collectors.toUnmodifiableMap(
                LoadedActive::implementationId, LoadedActive::sourceDigest));
        var programs = pair.active().stream().collect(Collectors.toUnmodifiableMap(LoadedActive::implementationId,
                entry -> new ActivePrograms.Program<>(master, prepared.version(), entry.implementationId(),
                        entry.sourceDigest(), entry.handler())));
        var active = new ActivePrograms.Snapshot<>(master, prepared.version(), sourceDigests.keySet(), sourceDigests, programs);
        var arcane = pair.arcaneFlow() == null ? null
                : new ArcaneFlowProgram.Published(master, prepared.version(), pair.arcaneFlow());
        var guard = pair.guardConvert() == null ? null
                : new GuardConvertProgram.Published(master, prepared.version(), pair.guardConvert());
        return new Rules(new DefensePrograms.Snapshot(master, Map.of(KEY.id(), new PassiveDefenseProgram.Published<>(defense))),
                new CastRules(active, arcane, guard, pair.spellStep() == null ? null
                        : new HunterSpellStepPublication(master, prepared.version(), pair.spellStep()),
                        pair.meditation() == null ? null
                                : new MeditationProgram.Published(master, prepared.version(), pair.meditation()),
                        pair.divineChaser() == null ? null
                                : new DivineChaserProgram.Published(master, prepared.version(), pair.divineChaser()),
                        pair.spectralAttunement() == null ? null
                                : new SpectralAttunementProgram.Published(master, prepared.version(), pair.spectralAttunement()),
                        pair.prismCondition() == null ? null
                                : new PrismConditionProgram.Published(master, prepared.version(), pair.prismCondition()),
                        pair.conditionStrikes() == null ? null
                                : new ConditionStrikeProgram.Published(master, prepared.version(), pair.conditionStrikes()),
                        pair.airShift() == null ? null : new AirShiftProgram.Published(master, prepared.version(), pair.airShift()),
                        pair.bastionStrike() == null ? null
                                : new BastionStrikeProgram.Published(master, prepared.version(), pair.bastionStrike()),
                        pair.spectralOrrery() == null ? null
                                : new SpectralOrreryProgram.Published(master, prepared.version(), pair.spectralOrrery()),
                        pair.wraithStep() == null ? null : new WraithStepProgram.Published(master, prepared.version(), pair.wraithStep()),
                        pair.shieldRecharge() == null ? null
                                : new ShieldRechargeProgram.Published(master, prepared.version(), pair.shieldRecharge()),
                        pair.curseWeaving() == null ? null
                                : new CurseWeavingProgram.Published(master, prepared.version(), pair.curseWeaving()),
                        pair.dualCrest() == null ? null : new MeleeDualCrestProgram.Published(master, prepared.version(), pair.dualCrest()),
                        pair.starweaveFollowup() == null ? null : new StarweaveFollowupProgram.Published(master,
                                prepared.version(), pair.starweaveFollowup()),
                        pair.inheritanceMastery() == null ? null : new InheritanceMasteryProgram.Published(master,
                                prepared.version(), pair.inheritanceMastery())),
                pair.shieldActivation() == null ? null : new ShieldActivationProgram.Published(master, pair.shieldActivation()), null, false, null, pair.compiled());
    }

    private ScriptRegistry.Master<MasterData.Snapshot> identity(MasterData.Snapshot master) throws IOException {
        validateSkill(master, KEY, true);
        if (gameplay) {
            validateSkill(master, WizardSelfHealPilot.KEY, false);
            validateSkill(master, MageHealAuraPilot.KEY, false);
            validateSkill(master, WizardPrismaticDartPilot.KEY, false);
            validateSkill(master, MageFireballPilot.KEY, false);
            validateSkill(master, WizardManaSiphonPilot.KEY, false);
            validateSkill(master, MageFrostBallPilot.KEY, false);
            validateSkill(master, PaladinHolySmashPilot.KEY, false);
            validateSkill(master, WizardArcaneLancePilot.KEY, false);
            validateSkill(master, HunterBuildUpPilot.KEY, false);
            validateSkill(master, WizardArcaneOverloadPilot.KEY, false);
            validateSkill(master, WizardManaVeilPilot.KEY, false);
            validateSkill(master, HunterCrashArrowPilot.KEY, false);
            validateSkill(master, AdventurerManaBurstPilot.KEY, false);
            validateSkill(master, SwordsmanFlameRushPilot.KEY, false);
            validateSkill(master, WizardRimeNovaPilot.KEY, false);
            validateSkill(master, HunterPiercingLinePilot.KEY, false);
            validateSkill(master, AdventurerLightningBoltPilot.KEY, false);
            validateSkill(master, HunterFadeShotPilot.KEY, false);
            validateSkill(master, WizardStormChainPilot.KEY, false);
            validateSkill(master, SwordsmanChallengingRoarPilot.KEY, false);
            validateSkill(master, AdventurerQuickShotPilot.KEY, false);
            validateSkill(master, AdventurerSmashPilot.KEY, false);
            validateSkill(master, AdventurerAstralEdgePilot.KEY, false);
            validateSkill(master, AdventurerBlastArrowPilot.KEY, false);
            validateSkill(master, HunterArrowRainPilot.KEY, false);
            validateSkill(master, PaladinHolySmitePilot.KEY, false);
            validateSkill(master, HealArrowPilot.NORMAL_KEY, false);
            validateSkill(master, HealArrowPilot.ALPHA_KEY, false);
            validateSkill(master, SwordmasterSereneMendPilot.KEY, false);
            validateSkill(master, SwordmasterThunderLinePilot.KEY, false);
            validateSkill(master, SwordmasterCrimsonDrivePilot.KEY, false);
            validateSkill(master, SwordmasterFrostBloomPilot.KEY, false);
            validateSkill(master, SwordmasterFlameLotusPilot.KEY, false);
            validateSkill(master, SwordmasterTrinityEdgePilot.KEY, false);
            validateSkill(master, SwordmasterOverdrivePilot.KEY, false);
            validateSkill(master, RipostePilot.NORMAL_KEY, false);
            validateSkill(master, RipostePilot.REVENGE_KEY, false);
            validateSkill(master, SwordsmanExeptStampPilot.KEY, false);
            validateSkill(master, SwordsmanShieldDrainPilot.KEY, false);
            validateSkill(master, SwordmasterGaleReaperPilot.KEY, false);
            validateSkill(master, SwordmasterHeartseekerPilot.KEY, false);
            validateSkill(master, SwordmasterMirageRetreatPilot.KEY, false);
            validateSkill(master, SwordmasterCrescentDuetPilot.KEY, false);
            validateSkill(master, SwordmasterStarCleavePilot.KEY, false);
            validateSkill(master, SwordmasterBladeTempestPilot.KEY, false);
            validateSkill(master, SwordmasterVortexEdgePilot.KEY, false);
            validateSkill(master, PaladinShieldImpactPilot.KEY, false);
            validateSkill(master, SharpshooterRicochetArrowPilot.KEY, false);
            validateSkill(master, PhantomShotPilot.KEY, false);
            validateSkill(master, ElementalArrowPilot.FIRE_KEY, false);
            validateSkill(master, ElementalArrowPilot.ICE_KEY, false);
            validateSkill(master, PhantomMarkArrowPilot.SHADOW, false);
            validateSkill(master, PhantomMarkArrowPilot.SOUL, false);
            validateSkill(master, GroundTrapPilot.KEY, false);
            validateSkill(master, SplitElementImpactPilot.KEY, false);
            validateSkill(master, SpreadExplosionPilot.KEY, false);
            validateSkill(master, MageFrostBlizzardPilot.KEY, false);
            validateSkill(master, ShieldActivationLoader.KEY, true);
            validateSkill(master, MageArcaneFlowPilot.KEY, true);
            validateSkill(master, PaladinGuardConvertPilot.KEY, true);
            if (!new SkillDefinition(master.skill(PaladinGuardConvertPilot.KEY.id())).bindRequired())
                throw new IOException("Guard Convert requires a bound passive in the REST master");
            validateSkill(master, HunterSpellStepPilot.KEY, true);
            validateSkill(master, AdventurerMeditationPilot.KEY, true);
            validateSkill(master, PaladinDivineChaserPilot.KEY, true);
            validateSkill(master, PhantomArcherSpectralAttunementPilot.KEY, true);
            validateSkill(master, ArcherAirShiftPilot.KEY, true);
            validateSkill(master, BastionStrikePilot.KEY, true);
            validateSkill(master, AdministratorShieldRechargePilot.KEY, true);
            if (!new SkillDefinition(master.skill(ShieldRechargeProgram.ID)).bindRequired())
                throw new IOException("Shield Recharge requires a bound passive in the REST master");
            validateSkill(master, PhantomArcherCurseWeavingPilot.KEY, true);
            if (!CurseWeavingProgram.validMaster(master.skill(CurseWeavingProgram.ID)))
                throw new IOException("Curse Weaving requires a bound level-one passive and positive finite markBonusRatio");
            validateSkill(master, PhantomArcherWraithStepPilot.KEY, true);
            validateSkill(master, MeleeDualCrestPilot.KEY, true);
            validateSkill(master, StarweaveFollowupPilot.KEY, true);
            validateSkill(master, InheritanceMasteryPilot.KEY, true);
            var wraithMaster = master.skill(WraithStepProgram.ID);
            if (!new SkillDefinition(wraithMaster).bindRequired() || !WraithStepProgram.validMaster(wraithMaster))
                throw new IOException("Wraith Step requires a bound passive and valid REST parameters");
            if (new SkillDefinition(master.skill(AirShiftProgram.ID)).bindRequired()
                    || !new SkillDefinition(master.skill(BastionStrikeProgram.ID)).bindRequired())
                throw new IOException("Air Shift must be unbound and Bastion Strike must be bound");
            validateSkill(master, WizardSpectralOrreryPilot.KEY, true);
            SpectralOrreryProgram.validateMaster(master.skill(SpectralOrreryProgram.ID));
            for (var key : List.of(WizardPrismConditionPilot.KEY, ConditionStrikePilot.BURN_METEOR, ConditionStrikePilot.LIGHTNING)) {
                validateSkill(master, key, true);
                if (!new SkillDefinition(master.skill(key.id())).bindRequired())
                    throw new IOException("Condition skills require bound passives in the REST master: " + key.id());
            }
            var attunement = new SkillDefinition(master.skill(SpectralAttunementProgram.ID));
            if (!attunement.bindRequired() || attunement.maxLevel() != 1 || attunement.sigilSlots(1) != 0)
                throw new IOException("Spectral Attunement requires a bound passive without sigil slots");
            if (!new SkillDefinition(master.skill(AdventurerMeditationPilot.KEY.id())).bindRequired()
                    || !new SkillDefinition(master.skill(PaladinDivineChaserPilot.KEY.id())).bindRequired())
                throw new IOException("Meditation and Divine Chaser require bound passives in the REST master");
            if (!new SkillDefinition(master.skill(HunterSpellStepPilot.KEY.id())).bindRequired())
                throw new IOException("Spell Step requires a bound passive in the REST master");
        }
        var fixed = gameplay ? Set.of(KEY, WizardSelfHealPilot.KEY, ShieldActivationLoader.KEY, MageArcaneFlowPilot.KEY, MageHealAuraPilot.KEY, WizardPrismaticDartPilot.KEY, PaladinGuardConvertPilot.KEY,
                        MageFireballPilot.KEY, WizardManaSiphonPilot.KEY, HunterSpellStepPilot.KEY, AdventurerMeditationPilot.KEY, PaladinDivineChaserPilot.KEY, PhantomArcherSpectralAttunementPilot.KEY, WizardPrismConditionPilot.KEY, ConditionStrikePilot.BURN_METEOR, ConditionStrikePilot.LIGHTNING, ArcherAirShiftPilot.KEY, BastionStrikePilot.KEY, WizardSpectralOrreryPilot.KEY, PhantomArcherWraithStepPilot.KEY, MeleeDualCrestPilot.KEY, StarweaveFollowupPilot.KEY, InheritanceMasteryPilot.KEY, AdministratorShieldRechargePilot.KEY, PhantomArcherCurseWeavingPilot.KEY,
                        MageFrostBallPilot.KEY, PaladinHolySmashPilot.KEY, WizardArcaneLancePilot.KEY,
                        HunterBuildUpPilot.KEY, WizardArcaneOverloadPilot.KEY, WizardManaVeilPilot.KEY, HunterCrashArrowPilot.KEY, AdventurerManaBurstPilot.KEY, SwordsmanFlameRushPilot.KEY, WizardRimeNovaPilot.KEY, HunterPiercingLinePilot.KEY, AdventurerLightningBoltPilot.KEY, HunterFadeShotPilot.KEY, WizardStormChainPilot.KEY, SwordsmanChallengingRoarPilot.KEY, AdventurerQuickShotPilot.KEY, AdventurerSmashPilot.KEY, AdventurerAstralEdgePilot.KEY, AdventurerBlastArrowPilot.KEY, HunterArrowRainPilot.KEY, PaladinHolySmitePilot.KEY, HealArrowPilot.NORMAL_KEY, HealArrowPilot.ALPHA_KEY, SwordmasterSereneMendPilot.KEY, SwordmasterThunderLinePilot.KEY, SwordmasterCrimsonDrivePilot.KEY, SwordmasterFrostBloomPilot.KEY, SwordmasterFlameLotusPilot.KEY, SwordmasterTrinityEdgePilot.KEY, SwordmasterOverdrivePilot.KEY, RipostePilot.NORMAL_KEY, RipostePilot.REVENGE_KEY, SwordsmanExeptStampPilot.KEY, SwordsmanShieldDrainPilot.KEY, SwordmasterGaleReaperPilot.KEY, SwordmasterHeartseekerPilot.KEY, SwordmasterMirageRetreatPilot.KEY, SwordmasterCrescentDuetPilot.KEY, SwordmasterStarCleavePilot.KEY, SwordmasterBladeTempestPilot.KEY, SwordmasterVortexEdgePilot.KEY, PaladinShieldImpactPilot.KEY, SharpshooterRicochetArrowPilot.KEY, PhantomShotPilot.KEY, ElementalArrowPilot.FIRE_KEY, ElementalArrowPilot.ICE_KEY, PhantomMarkArrowPilot.SHADOW, PhantomMarkArrowPilot.SOUL, GroundTrapPilot.KEY, SplitElementImpactPilot.KEY, SpreadExplosionPilot.KEY, MageFrostBlizzardPilot.KEY) : Set.of(KEY);
        var required = new java.util.HashSet<>(fixed);
        var dynamic = dynamic(master);
        if (dynamic != null) for (var candidate : dynamic.keys()) {
            if (!required.add(candidate)) throw new IOException("Duplicate active script capability: " + candidate.id());
        }
        return new ScriptRegistry.Master<>(master.revision() + ":" + master.generation(), master, Set.copyOf(required));
    }

    private DynamicSkillBindings.MasterCandidate dynamic(MasterData.Snapshot master) throws IOException {
        return gameplay ? DynamicSkillBindings.MasterCandidate.fromRest(master) : null;
    }

    private static void validateSkill(MasterData.Snapshot master, ScriptRegistry.Key key, boolean passive) throws IOException {
        var row = master.skill(key.id());
        if (row == null) throw new IOException("Required script skill is absent from the REST master: " + key.id());
        var def = new SkillDefinition(row);
        if (def.passive() != passive || !key.id().equals(def.id()) || !key.id().equals(def.implementationId())) {
            throw new IOException("Required rule does not match the REST master: " + key.id());
        }
    }

    @Override public synchronized void close() throws IOException {
        synchronized (publication) {
            if (!closed.compareAndSet(false, true)) return;
        }
        if (watcher != null) watcher.close();
    }

    private record Loaded(PassiveDefenseProgram defense, List<LoadedActive> active,
            ShieldActivationProgram shieldActivation, ArcaneFlowProgram arcaneFlow, GuardConvertProgram guardConvert,
            HunterSpellStepProgram spellStep, MeditationProgram meditation, DivineChaserProgram divineChaser,
            SpectralAttunementProgram spectralAttunement, PrismConditionProgram prismCondition,
            ConditionStrikeProgram.Pair conditionStrikes, AirShiftProgram airShift, BastionStrikeProgram bastionStrike,
            SpectralOrreryProgram spectralOrrery,
            WraithStepProgram wraithStep, ShieldRechargeProgram shieldRecharge, CurseWeavingProgram curseWeaving,
            MeleeDualCrestProgram dualCrest, StarweaveFollowupProgram starweaveFollowup,
            InheritanceMasteryProgram.Plan inheritanceMastery, ScriptCapabilityCompiler.Generation compiled) {}

    private static final class Resources implements ScriptEngineBootstrap.Resources<Loaded> {
        private final Engine engine = Engine.create();
        private final ArrayList<GraalScriptRuntime> allocated = new ArrayList<>();
        private final GraalScriptRuntime.Limits limits =
                new GraalScriptRuntime.Limits(2, Duration.ofSeconds(12), Duration.ofSeconds(3), 100_000, 4096, 4096);
        private final ScriptCapabilityCompiler.Capability<PassiveDefenseProgram> defense =
                ScriptCapabilityCompiler.Capability.inert(KEY, PassiveDefenseProgram.class,
                        new PaladinDefensePilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<SelfHealProgram> healing =
                ScriptCapabilityCompiler.Capability.inert(WizardSelfHealPilot.KEY, SelfHealProgram.class,
                        new WizardSelfHealPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<HealAuraProgram> healAura =
                ScriptCapabilityCompiler.Capability.inert(MageHealAuraPilot.KEY, HealAuraProgram.class,
                        new MageHealAuraPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<PrismaticDartProgram> prismaticDart =
                ScriptCapabilityCompiler.Capability.inert(WizardPrismaticDartPilot.KEY, PrismaticDartProgram.class,
                        new WizardPrismaticDartPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<FireballProgram> fireball =
                ScriptCapabilityCompiler.Capability.inert(MageFireballPilot.KEY, FireballProgram.class,
                        new MageFireballPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<ManaSiphonProgram> manaSiphon =
                ScriptCapabilityCompiler.Capability.inert(WizardManaSiphonPilot.KEY, ManaSiphonProgram.class,
                        new WizardManaSiphonPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<ShieldActivationProgram> shield =
                new ShieldActivationLoader(engine, limits, allocated::add).capability();
        private final ScriptCapabilityCompiler.Capability<ArcaneFlowProgram> arcane =
                ScriptCapabilityCompiler.Capability.inert(MageArcaneFlowPilot.KEY, ArcaneFlowProgram.class,
                        new MageArcaneFlowPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<GuardConvertProgram> guardConvert =
                ScriptCapabilityCompiler.Capability.inert(PaladinGuardConvertPilot.KEY, GuardConvertProgram.class,
                        new PaladinGuardConvertPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<HunterSpellStepProgram> spellStep =
                ScriptCapabilityCompiler.Capability.inert(HunterSpellStepPilot.KEY, HunterSpellStepProgram.class,
                        new HunterSpellStepPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<FrostBallProgram> frostBall =
                ScriptCapabilityCompiler.Capability.inert(MageFrostBallPilot.KEY, FrostBallProgram.class,
                        new MageFrostBallPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<HolySmashProgram> holySmash =
                ScriptCapabilityCompiler.Capability.inert(PaladinHolySmashPilot.KEY, HolySmashProgram.class,
                        new PaladinHolySmashPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<ArcaneLanceProgram> arcaneLance =
                ScriptCapabilityCompiler.Capability.inert(WizardArcaneLancePilot.KEY, ArcaneLanceProgram.class,
                        new WizardArcaneLancePilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<HunterBuildUpProgram> hunterBuildUp =
                ScriptCapabilityCompiler.Capability.inert(HunterBuildUpPilot.KEY, HunterBuildUpProgram.class,
                        new HunterBuildUpPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<ArcaneOverloadProgram> arcaneOverload =
                ScriptCapabilityCompiler.Capability.inert(WizardArcaneOverloadPilot.KEY, ArcaneOverloadProgram.class,
                        new WizardArcaneOverloadPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<ManaVeilProgram> manaVeil =
                ScriptCapabilityCompiler.Capability.inert(WizardManaVeilPilot.KEY, ManaVeilProgram.class,
                        new WizardManaVeilPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<CrashArrowProgram> crashArrow =
                ScriptCapabilityCompiler.Capability.inert(HunterCrashArrowPilot.KEY, CrashArrowProgram.class,
                        new HunterCrashArrowPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<ManaBurstProgram> manaBurst =
                ScriptCapabilityCompiler.Capability.inert(AdventurerManaBurstPilot.KEY, ManaBurstProgram.class,
                        new AdventurerManaBurstPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<FlameRushProgram> flameRush =
                ScriptCapabilityCompiler.Capability.inert(SwordsmanFlameRushPilot.KEY, FlameRushProgram.class,
                        new SwordsmanFlameRushPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<RimeNovaProgram> rimeNova =
                ScriptCapabilityCompiler.Capability.inert(WizardRimeNovaPilot.KEY, RimeNovaProgram.class,
                        new WizardRimeNovaPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<PiercingLineProgram> piercingLine =
                ScriptCapabilityCompiler.Capability.inert(HunterPiercingLinePilot.KEY, PiercingLineProgram.class,
                        new HunterPiercingLinePilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<LightningBoltProgram> lightningBolt =
                ScriptCapabilityCompiler.Capability.inert(AdventurerLightningBoltPilot.KEY, LightningBoltProgram.class,
                        new AdventurerLightningBoltPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<FadeShotProgram> fadeShot =
                ScriptCapabilityCompiler.Capability.inert(HunterFadeShotPilot.KEY, FadeShotProgram.class,
                        new HunterFadeShotPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<StormChainProgram> stormChain =
                ScriptCapabilityCompiler.Capability.inert(WizardStormChainPilot.KEY, StormChainProgram.class,
                        new WizardStormChainPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<ChallengingRoarProgram> challengingRoar =
                ScriptCapabilityCompiler.Capability.inert(SwordsmanChallengingRoarPilot.KEY, ChallengingRoarProgram.class,
                        new SwordsmanChallengingRoarPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<QuickShotProgram> quickShot =
                ScriptCapabilityCompiler.Capability.inert(AdventurerQuickShotPilot.KEY, QuickShotProgram.class,
                        new AdventurerQuickShotPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<SmashProgram> smash =
                ScriptCapabilityCompiler.Capability.inert(AdventurerSmashPilot.KEY, SmashProgram.class,
                        new AdventurerSmashPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<AstralEdgeProgram> astralEdge =
                ScriptCapabilityCompiler.Capability.inert(AdventurerAstralEdgePilot.KEY, AstralEdgeProgram.class,
                        new AdventurerAstralEdgePilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<HolySmiteProgram> holySmite =
                ScriptCapabilityCompiler.Capability.inert(PaladinHolySmitePilot.KEY, HolySmiteProgram.class,
                        new PaladinHolySmitePilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<HealArrowProgram> healArrow =
                ScriptCapabilityCompiler.Capability.inert(HealArrowPilot.NORMAL_KEY, HealArrowProgram.class,
                        new HealArrowPilot(HealArrowPilot.NORMAL_KEY, engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<HealArrowProgram> healArrowAlpha =
                ScriptCapabilityCompiler.Capability.inert(HealArrowPilot.ALPHA_KEY, HealArrowProgram.class,
                        new HealArrowPilot(HealArrowPilot.ALPHA_KEY, engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<SereneMendProgram> sereneMend =
                ScriptCapabilityCompiler.Capability.inert(SwordmasterSereneMendPilot.KEY, SereneMendProgram.class,
                        new SwordmasterSereneMendPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<ThunderLineProgram> thunderLine =
                ScriptCapabilityCompiler.Capability.inert(SwordmasterThunderLinePilot.KEY, ThunderLineProgram.class,
                        new SwordmasterThunderLinePilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<CrimsonDriveProgram> crimsonDrive =
                ScriptCapabilityCompiler.Capability.inert(SwordmasterCrimsonDrivePilot.KEY, CrimsonDriveProgram.class,
                        new SwordmasterCrimsonDrivePilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<FrostBloomProgram> frostBloom =
                ScriptCapabilityCompiler.Capability.inert(SwordmasterFrostBloomPilot.KEY, FrostBloomProgram.class,
                        new SwordmasterFrostBloomPilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<FlameLotusProgram> flameLotus =
                ScriptCapabilityCompiler.Capability.inert(SwordmasterFlameLotusPilot.KEY, FlameLotusProgram.class,
                        new SwordmasterFlameLotusPilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<TrinityEdgeProgram> trinityEdge =
                ScriptCapabilityCompiler.Capability.inert(SwordmasterTrinityEdgePilot.KEY, TrinityEdgeProgram.class,
                        new SwordmasterTrinityEdgePilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<OverdriveProgram> overdrive =
                ScriptCapabilityCompiler.Capability.inert(SwordmasterOverdrivePilot.KEY, OverdriveProgram.class,
                        new SwordmasterOverdrivePilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<RiposteProgram> riposte =
                ScriptCapabilityCompiler.Capability.inert(RipostePilot.NORMAL_KEY, RiposteProgram.class,
                        new RipostePilot(RipostePilot.NORMAL_KEY, engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<RiposteProgram> revengeAccel =
                ScriptCapabilityCompiler.Capability.inert(RipostePilot.REVENGE_KEY, RiposteProgram.class,
                        new RipostePilot(RipostePilot.REVENGE_KEY, engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<ExeptStampProgram> exeptStamp =
                ScriptCapabilityCompiler.Capability.inert(SwordsmanExeptStampPilot.KEY, ExeptStampProgram.class,
                        new SwordsmanExeptStampPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<ShieldDrainProgram> shieldDrain =
                ScriptCapabilityCompiler.Capability.inert(SwordsmanShieldDrainPilot.KEY, ShieldDrainProgram.class,
                        new SwordsmanShieldDrainPilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<GaleReaperProgram> galeReaper =
                ScriptCapabilityCompiler.Capability.inert(SwordmasterGaleReaperPilot.KEY, GaleReaperProgram.class,
                        new SwordmasterGaleReaperPilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<MirageRetreatProgram> mirageRetreat =
                ScriptCapabilityCompiler.Capability.inert(SwordmasterMirageRetreatPilot.KEY, MirageRetreatProgram.class,
                        new SwordmasterMirageRetreatPilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<CrescentDuetProgram> crescentDuet =
                ScriptCapabilityCompiler.Capability.inert(SwordmasterCrescentDuetPilot.KEY, CrescentDuetProgram.class,
                        new SwordmasterCrescentDuetPilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<StarCleaveProgram> starCleave =
                ScriptCapabilityCompiler.Capability.inert(SwordmasterStarCleavePilot.KEY, StarCleaveProgram.class,
                        new SwordmasterStarCleavePilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<BladeTempestProgram> bladeTempest =
                ScriptCapabilityCompiler.Capability.inert(SwordmasterBladeTempestPilot.KEY, BladeTempestProgram.class,
                        new SwordmasterBladeTempestPilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<VortexEdgeProgram> vortexEdge =
                ScriptCapabilityCompiler.Capability.inert(SwordmasterVortexEdgePilot.KEY, VortexEdgeProgram.class,
                        new SwordmasterVortexEdgePilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<ShieldImpactProgram> shieldImpact =
                ScriptCapabilityCompiler.Capability.inert(PaladinShieldImpactPilot.KEY, ShieldImpactProgram.class,
                        new PaladinShieldImpactPilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<PhantomShotProgram> phantomShot =
                ScriptCapabilityCompiler.Capability.inert(PhantomShotPilot.KEY, PhantomShotProgram.class,
                        new PhantomShotPilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<ElementalArrowProgram> fireArrow =
                ScriptCapabilityCompiler.Capability.inert(ElementalArrowPilot.FIRE_KEY, ElementalArrowProgram.class,
                        new ElementalArrowPilot(ElementalArrowPilot.FIRE_KEY, engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<PhantomMarkArrowProgram> shadowStitch =
                ScriptCapabilityCompiler.Capability.inert(PhantomMarkArrowPilot.SHADOW, PhantomMarkArrowProgram.class,
                        new PhantomMarkArrowPilot(PhantomMarkArrowPilot.SHADOW, engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<PhantomMarkArrowProgram> soulPierce =
                ScriptCapabilityCompiler.Capability.inert(PhantomMarkArrowPilot.SOUL, PhantomMarkArrowProgram.class,
                        new PhantomMarkArrowPilot(PhantomMarkArrowPilot.SOUL, engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<ElementalArrowProgram> iceArrow =
                ScriptCapabilityCompiler.Capability.inert(ElementalArrowPilot.ICE_KEY, ElementalArrowProgram.class,
                        new ElementalArrowPilot(ElementalArrowPilot.ICE_KEY, engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<GroundTrapProgram> groundTrap =
                ScriptCapabilityCompiler.Capability.inert(GroundTrapPilot.KEY, GroundTrapProgram.class,
                        new GroundTrapPilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<SplitElementImpactProgram> splitElementImpact =
                ScriptCapabilityCompiler.Capability.inert(SplitElementImpactPilot.KEY, SplitElementImpactProgram.class,
                        new SplitElementImpactPilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<SpreadExplosionProgram> spreadExplosion =
                ScriptCapabilityCompiler.Capability.inert(SpreadExplosionPilot.KEY, SpreadExplosionProgram.class,
                        new SpreadExplosionPilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<RicochetArrowProgram> ricochetArrow =
                ScriptCapabilityCompiler.Capability.inert(SharpshooterRicochetArrowPilot.KEY, RicochetArrowProgram.class,
                        new SharpshooterRicochetArrowPilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<FrostBlizzardProgram> frostBlizzard =
                ScriptCapabilityCompiler.Capability.inert(MageFrostBlizzardPilot.KEY, FrostBlizzardProgram.class,
                        new MageFrostBlizzardPilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<MeditationProgram> meditation =
                ScriptCapabilityCompiler.Capability.inert(AdventurerMeditationPilot.KEY, MeditationProgram.class,
                        new AdventurerMeditationPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<DivineChaserProgram> divineChaser =
                ScriptCapabilityCompiler.Capability.inert(PaladinDivineChaserPilot.KEY, DivineChaserProgram.class,
                        new PaladinDivineChaserPilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<SpectralAttunementProgram> spectralAttunement =
                ScriptCapabilityCompiler.Capability.inert(PhantomArcherSpectralAttunementPilot.KEY, SpectralAttunementProgram.class,
                        new PhantomArcherSpectralAttunementPilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<SpectralOrreryProgram> spectralOrrery =
                ScriptCapabilityCompiler.Capability.inert(WizardSpectralOrreryPilot.KEY, SpectralOrreryProgram.class,
                        new WizardSpectralOrreryPilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<PrismConditionProgram> prismCondition =
                ScriptCapabilityCompiler.Capability.inert(WizardPrismConditionPilot.KEY, PrismConditionProgram.class,
                        new WizardPrismConditionPilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<ConditionStrikeProgram> burnMeteor =
                ScriptCapabilityCompiler.Capability.inert(ConditionStrikePilot.BURN_METEOR, ConditionStrikeProgram.class,
                        new ConditionStrikePilot(ConditionStrikeProgram.Trigger.BURNING, engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<ConditionStrikeProgram> lightningStrike =
                ScriptCapabilityCompiler.Capability.inert(ConditionStrikePilot.LIGHTNING, ConditionStrikeProgram.class,
                        new ConditionStrikePilot(ConditionStrikeProgram.Trigger.SHOCKED, engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<AirShiftProgram> airShift =
                ScriptCapabilityCompiler.Capability.inert(ArcherAirShiftPilot.KEY, AirShiftProgram.class,
                        new ArcherAirShiftPilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<ShieldRechargeProgram> shieldRecharge =
                ScriptCapabilityCompiler.Capability.inert(AdministratorShieldRechargePilot.KEY, ShieldRechargeProgram.class,
                        new AdministratorShieldRechargePilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<BastionStrikeProgram> bastionStrike =
                ScriptCapabilityCompiler.Capability.inert(BastionStrikePilot.KEY, BastionStrikeProgram.class,
                        new BastionStrikePilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<CurseWeavingProgram> curseWeaving =
                ScriptCapabilityCompiler.Capability.inert(PhantomArcherCurseWeavingPilot.KEY, CurseWeavingProgram.class,
                        new PhantomArcherCurseWeavingPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<WraithStepProgram> wraithStep =
                ScriptCapabilityCompiler.Capability.inert(PhantomArcherWraithStepPilot.KEY, WraithStepProgram.class,
                        new PhantomArcherWraithStepPilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<StarweaveFollowupProgram> starweaveFollowup =
                ScriptCapabilityCompiler.Capability.inert(StarweaveFollowupPilot.KEY, StarweaveFollowupProgram.class,
                        new StarweaveFollowupPilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<InheritanceMasteryProgram> inheritanceMastery =
                ScriptCapabilityCompiler.Capability.inert(InheritanceMasteryPilot.KEY, InheritanceMasteryProgram.class,
                        new InheritanceMasteryPilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<MeleeDualCrestProgram> dualCrest =
                ScriptCapabilityCompiler.Capability.inert(MeleeDualCrestPilot.KEY, MeleeDualCrestProgram.class,
                        new MeleeDualCrestPilot(engine, limits, allocated::add));
        private final ScriptCapabilityCompiler.Capability<HeartseekerProgram> heartseeker =
                ScriptCapabilityCompiler.Capability.inert(SwordmasterHeartseekerPilot.KEY, HeartseekerProgram.class,
                        new SwordmasterHeartseekerPilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<ArrowRainProgram> arrowRain =
                ScriptCapabilityCompiler.Capability.inert(HunterArrowRainPilot.KEY, ArrowRainProgram.class,
                        new HunterArrowRainPilot(engine, limits, allocated::add));

        private final ScriptCapabilityCompiler.Capability<BlastArrowProgram> blastArrow =
                ScriptCapabilityCompiler.Capability.inert(AdventurerBlastArrowPilot.KEY, BlastArrowProgram.class,
                        new AdventurerBlastArrowPilot(engine, limits, allocated::add));
        private final boolean gameplay;

        private final DynamicSkillBindings.MasterCandidate dynamic;
        private final Consumer<ScriptBundle> retainSource;
        private final ScriptCapabilityCompiler.PlanCache cache;

        private final MasterData.Snapshot candidateMaster;

        public Resources(MasterData.Snapshot candidateMaster, boolean gameplay, DynamicSkillBindings.MasterCandidate dynamic,
                  ScriptCapabilityCompiler.PlanCache cache, Consumer<ScriptBundle> retainSource) {
            this.candidateMaster = Objects.requireNonNull(candidateMaster);
            this.gameplay = gameplay;
            this.dynamic = dynamic;
            this.cache = cache;
            this.retainSource = retainSource;
        }

        @Override public Loaded load(ScriptBundle bundle) throws Exception {
            List<ScriptCapabilityCompiler.Capability<?>> builtIns = gameplay
                    ? List.of(defense, healing, shield, arcane, healAura, prismaticDart, guardConvert, fireball, manaSiphon, spellStep, meditation, divineChaser, spectralAttunement, prismCondition, burnMeteor, lightningStrike, airShift, bastionStrike, spectralOrrery, wraithStep, shieldRecharge, curseWeaving, dualCrest, starweaveFollowup,
                            frostBall, holySmash, arcaneLance, hunterBuildUp, arcaneOverload, manaVeil, crashArrow, manaBurst, flameRush, rimeNova, piercingLine, lightningBolt, fadeShot, stormChain, challengingRoar, quickShot, smash, astralEdge, blastArrow, arrowRain, holySmite, healArrow, healArrowAlpha, sereneMend, thunderLine, crimsonDrive, frostBloom, flameLotus, trinityEdge, overdrive, riposte, revengeAccel, exeptStamp, shieldDrain, galeReaper, heartseeker, mirageRetreat, crescentDuet, starCleave, bladeTempest, vortexEdge, shieldImpact, ricochetArrow, phantomShot, fireArrow, iceArrow, shadowStitch, soulPierce, groundTrap, splitElementImpact, spreadExplosion, frostBlizzard)
                    : List.of(defense);
            var shared = gameplay ? DynamicSkillBindings.capabilities(dynamic, engine, limits)
                    : List.<ScriptCapabilityCompiler.Capability<DynamicSkillBindings.HealPlan>>of();
            var circles = gameplay ? DynamicSkillBindings.circleCapabilities(dynamic, engine, limits)
                    : List.<ScriptCapabilityCompiler.Capability<AllyRecoveryCircleProgram.Approved>>of();
            var incoming = bundle.entries().stream().collect(Collectors.toUnmodifiableMap(
                    e -> new ScriptRegistry.Key(ScriptRegistry.Kind.valueOf(e.kind().name()), e.id()),
                    ScriptBundle.Entry::sha256));
            var capabilities = new java.util.ArrayList<ScriptCapabilityCompiler.Capability<?>>();
            for (var builtIn : builtIns) {
                var candidate = incoming.get(builtIn.key());
                String audited = AUDITED_REUSE.get(builtIn.key().id());
                capabilities.add(candidate != null && candidate.equals(audited)
                        ? builtIn.reusable(REUSE_CONTRACT) : builtIn);
            }
            // RESTの宣言に依存する能力は、固定成果物の再利用対象にはしない。
            capabilities.addAll(shared);
            capabilities.addAll(circles);
            if (gameplay) capabilities.add(inheritanceMastery);
            // Bootstrap checks the pinned manifest before entering here; the watcher checks trusted approval.
            var version = new ScriptCapabilityCompiler(capabilities).prepare(bundle, bundle.fingerprint(), cache);
            var recharge = gameplay ? version.required(shieldRecharge) : null;
            // CURRENT/LKG/同梱とRESTの候補組は、ソース保持・公開前に毎回検証する。
            if (recharge != null) recharge.validateMaster(candidateMaster);
            List<LoadedActive> active = gameplay ? List.of(bind(version, healing, plan -> invocation -> invocation.executeSelfHeal(plan)),
                            bind(version, healAura, plan -> invocation -> invocation.executeHealAura(plan)),
                            bind(version, prismaticDart, plan -> invocation -> invocation.executePrismaticDart(plan)),
                            bind(version, fireball, plan -> invocation -> invocation.executeFireball(plan)),
                            bind(version, manaSiphon, plan -> invocation -> invocation.executeManaSiphon(plan)),
                            bind(version, frostBall, plan -> invocation -> invocation.executeFrostBall(plan)),
                            bind(version, holySmash, plan -> invocation -> invocation.executeHolySmash(plan)),
                            bind(version, arcaneLance, plan -> invocation -> invocation.executeArcaneLance(plan)),
                            bind(version, hunterBuildUp, plan -> invocation -> invocation.executeHunterBuildUp(plan)),
                            bind(version, arcaneOverload, plan -> invocation -> invocation.executeArcaneOverload(plan)),
                            bind(version, manaVeil, plan -> invocation -> invocation.executeManaVeil(plan)),
                            bind(version, crashArrow, plan -> invocation -> invocation.executeCrashArrow(plan)),
                            bind(version, manaBurst, plan -> invocation -> invocation.executeManaBurst(plan)),
                            bind(version, flameRush, plan -> invocation -> invocation.executeFlameRush(plan)),
                            bind(version, rimeNova, plan -> invocation -> invocation.executeRimeNova(plan)),
                            bind(version, piercingLine, plan -> invocation -> invocation.executePiercingLine(plan)),
                            bind(version, lightningBolt, plan -> invocation -> invocation.executeLightningBolt(plan)),
                            bind(version, fadeShot, plan -> invocation -> invocation.executeFadeShot(plan)),
                            bind(version, stormChain, plan -> invocation -> invocation.executeStormChain(plan)),
                            bind(version, challengingRoar, plan -> invocation -> invocation.executeChallengingRoar(plan)),
                            bind(version, quickShot, plan -> invocation -> invocation.executeQuickShot(plan)),
                            bind(version, smash, plan -> invocation -> invocation.executeSmash(plan)),
                            bind(version, astralEdge, plan -> invocation -> invocation.executeAstralEdge(plan)),
                            bind(version, blastArrow, plan -> invocation -> invocation.executeBlastArrow(plan)),
                            bind(version, arrowRain, plan -> invocation -> invocation.executeArrowRain(plan)),
                            bind(version, holySmite, plan -> invocation -> invocation.executeHolySmite(plan)),
                            bind(version, healArrow, plan -> invocation -> invocation.executeHealArrow(plan)),
                            bind(version, healArrowAlpha, plan -> invocation -> invocation.executeHealArrow(plan)),
                            bind(version, sereneMend, plan -> invocation -> invocation.executeSereneMend(plan)),
                            bind(version, thunderLine, plan -> invocation -> invocation.executeThunderLine(plan)),
                            bind(version, crimsonDrive, plan -> invocation -> invocation.executeCrimsonDrive(plan)),
                            bind(version, frostBloom, plan -> invocation -> invocation.executeFrostBloom(plan)),
                            bind(version, flameLotus, plan -> invocation -> invocation.executeFlameLotus(plan)),
                            bind(version, trinityEdge, plan -> invocation -> invocation.executeTrinityEdge(plan)),
                            bind(version, overdrive, plan -> invocation -> invocation.executeOverdrive(plan)),
                            bind(version, riposte, plan -> invocation -> invocation.executeRiposte(plan)),
                            bind(version, revengeAccel, plan -> invocation -> invocation.executeRiposte(plan)),
                            bind(version, exeptStamp, plan -> invocation -> invocation.executeExeptStamp(plan)),
                            bind(version, shieldDrain, plan -> invocation -> invocation.executeShieldDrain(plan)),
                            bind(version, galeReaper, plan -> invocation -> invocation.executeGaleReaper(plan)),
                            bind(version, heartseeker, plan -> invocation -> invocation.executeHeartseeker(plan)),
                            bind(version, mirageRetreat, plan -> invocation -> invocation.executeMirageRetreat(plan)),
                            bind(version, crescentDuet, plan -> invocation -> invocation.executeCrescentDuet(plan)),
                            bind(version, starCleave, plan -> invocation -> invocation.executeStarCleave(plan)),
                            bind(version, bladeTempest, plan -> invocation -> invocation.executeBladeTempest(plan)),
                            bind(version, vortexEdge, plan -> invocation -> invocation.executeVortexEdge(plan)),
                            bind(version, shieldImpact, plan -> invocation -> invocation.executeShieldImpact(plan)),
                            bind(version, ricochetArrow, plan -> invocation -> invocation.executeRicochetArrow(plan)),
                            bind(version, phantomShot, plan -> invocation -> invocation.executePhantomShot(plan)),
                            bind(version, fireArrow, plan -> invocation -> invocation.executeElementalArrow(plan)),
                            bind(version, iceArrow, plan -> invocation -> invocation.executeElementalArrow(plan)),
                            bind(version, shadowStitch, plan -> invocation -> invocation.executePhantomMarkArrow(plan)),
                            bind(version, soulPierce, plan -> invocation -> invocation.executePhantomMarkArrow(plan)),
                            bind(version, groundTrap, plan -> invocation -> invocation.executeGroundTrap(plan)),
                            bind(version, splitElementImpact, plan -> invocation -> invocation.executeSplitElementImpact(plan)),
                            bind(version, spreadExplosion, plan -> invocation -> invocation.executeSpreadExplosion(plan)),
                            bind(version, frostBlizzard, plan -> invocation -> invocation.executeFrostBlizzard(plan))) : List.of();
            var everyActive = new java.util.ArrayList<>(active);
            for (var capability : shared) {
                String id = capability.key().id();
                everyActive.add(bind(version, capability, plan -> invocation -> invocation.executeSharedHeal(id, plan)));
            }
            for (var capability : circles)
                everyActive.add(bind(version, capability, plan -> invocation -> invocation.executeAllyRecoveryCircle(plan)));
            var crestProgram = gameplay ? version.required(dualCrest) : null;
            if (crestProgram != null) crestProgram.validateMaster(candidateMaster.skill(MeleeDualCrestProgram.ID));
            var starweaveProgram = gameplay ? version.required(starweaveFollowup) : null;
            if (starweaveProgram != null) starweaveProgram.validateMaster(candidateMaster.skill(StarweaveFollowupProgram.ID));
            InheritanceMasteryProgram.Plan masteryPlan = gameplay
                    ? version.required(inheritanceMastery).validateMaster(candidateMaster) : null;
            if (gameplay) version.required(phantomShot).validateMaster(new SkillDefinition(candidateMaster.skill(PhantomShotProgram.ID)));
            if (gameplay) {
                var firePlan = version.required(fireArrow);
                var icePlan = version.required(iceArrow);
                firePlan.validateMaster(new SkillDefinition(candidateMaster.skill(ElementalArrowProgram.FIRE_ID)));
                icePlan.validateMaster(new SkillDefinition(candidateMaster.skill(ElementalArrowProgram.ICE_ID)));
                version.required(shadowStitch).validateMaster(new SkillDefinition(candidateMaster.skill(PhantomMarkArrowProgram.SHADOW)));
                version.required(soulPierce).validateMaster(new SkillDefinition(candidateMaster.skill(PhantomMarkArrowProgram.SOUL)));
                firePlan.verifyInheritance(masteryPlan);
                icePlan.verifyInheritance(masteryPlan);
                version.required(groundTrap).validateMaster(
                        new SkillDefinition(candidateMaster.skill(GroundTrapProgram.ID)), masteryPlan);
                version.required(splitElementImpact).validateMaster(
                        new SkillDefinition(candidateMaster.skill(SplitElementImpactProgram.ID)), masteryPlan);
                version.required(spreadExplosion).validateMaster(
                        new SkillDefinition(candidateMaster.skill(SpreadExplosionProgram.ID)), masteryPlan);
            }
            var loaded = new Loaded(version.required(defense), List.copyOf(everyActive),
                    gameplay ? version.required(shield) : null,
                    gameplay ? version.required(arcane) : null,
                    gameplay ? version.required(guardConvert) : null,
                    gameplay ? version.required(spellStep) : null,
                    gameplay ? version.required(meditation) : null,
                    gameplay ? version.required(divineChaser) : null,
                    gameplay ? version.required(spectralAttunement) : null,
                    gameplay ? version.required(prismCondition) : null,
                    gameplay ? new ConditionStrikeProgram.Pair(version.required(burnMeteor), version.required(lightningStrike)) : null,
                    gameplay ? version.required(airShift) : null,
                    gameplay ? version.required(bastionStrike) : null,
                    gameplay ? version.required(spectralOrrery) : null,
                    gameplay ? version.required(wraithStep) : null, recharge,
                    gameplay ? version.required(curseWeaving) : null, crestProgram, starweaveProgram, masteryPlan, version);
            retainSource.accept(bundle);
            return loaded;
        }

        private static <T> LoadedActive bind(ScriptCapabilityCompiler.Generation version,
                ScriptCapabilityCompiler.Capability<T> capability,
                Function<T, ActivePrograms.Handler<SkillEffects.ActiveInvocation, SkillEffects.Execution>> bind) {
            var key = capability.key();
            return new LoadedActive(key.id(), version.requiredSourceDigest(key), bind.apply(version.required(capability)));
        }

        @Override public java.util.concurrent.CompletionStage<Void> retire(Loaded program) {
            return CompletableFuture.completedFuture(null);
        }
        @Override public void close() throws Exception {
            try {
                for (var worker : allocated) {
                    worker.close();
                    worker.termination().toCompletableFuture().get(15, TimeUnit.SECONDS);
                }
                engine.close();
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
                throw cancelled;
            }
        }
    }
}
