package dev.astralrecord.dev2.feature.scripting;

import dev.astralrecord.dev2.feature.skill.effect.SkillEffects;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.graalvm.polyglot.Engine;

/** 同梱成果物を準備し、通常の型付き発動に接続する戦闘試験用の入口。 */
public final class BundledAdventurerSkills {
    private BundledAdventurerSkills() {}

    private static final class Smash {
        private static final ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution> PROGRAM =
                load(SmashProgram.ID, BundledAdventurerSkills::smashHandler);
    }

    private static final class AstralEdge {
        private static final ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution> PROGRAM =
                load(AstralEdgeProgram.ID, BundledAdventurerSkills::astralEdgeHandler);
    }

    private static final class QuickShot {
        private static final ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution> PROGRAM =
                load(QuickShotProgram.ID, BundledAdventurerSkills::quickShotHandler);
    }

    private static ActivePrograms.Handler<SkillEffects.ActiveInvocation, SkillEffects.Execution> smashHandler(
            Engine engine, GraalScriptRuntime.Limits limits, ScriptBundle bundle) throws Exception {
        var plan = new AdventurerSmashPilot(engine, limits, ignored -> {}).load(bundle);
        return invocation -> invocation.executeSmash(plan);
    }

    private static ActivePrograms.Handler<SkillEffects.ActiveInvocation, SkillEffects.Execution> quickShotHandler(
            Engine engine, GraalScriptRuntime.Limits limits, ScriptBundle bundle) throws Exception {
        var plan = new AdventurerQuickShotPilot(engine, limits, ignored -> {}).load(bundle);
        return invocation -> invocation.executeQuickShot(plan);
    }

    public static ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution> smash() {
        return Smash.PROGRAM;
    }

    private static ActivePrograms.Handler<SkillEffects.ActiveInvocation, SkillEffects.Execution> astralEdgeHandler(
            Engine engine, GraalScriptRuntime.Limits limits, ScriptBundle bundle) throws Exception {
        var plan = new AdventurerAstralEdgePilot(engine, limits, ignored -> {}).load(bundle);
        return invocation -> invocation.executeAstralEdge(plan);
    }

    public static ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution> astralEdge() {
        return AstralEdge.PROGRAM;
    }

    public static ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution> quickShot() {
        return QuickShot.PROGRAM;
    }

    @FunctionalInterface
    private interface Prepare {
        ActivePrograms.Handler<SkillEffects.ActiveInvocation, SkillEffects.Execution> load(Engine engine,
                GraalScriptRuntime.Limits limits, ScriptBundle single) throws Exception;
    }

    private static ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution> load(
            String id, Prepare compile) {
        try (var engine = Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build();
             var worker = Executors.newSingleThreadExecutor()) {
            var bundle = ScriptBundle.readBundled();
            var entry = bundle.entries().stream().filter(it -> it.id().equals(id)).findFirst().orElseThrow();
            var single = new ScriptBundle(bundle.fingerprint(), List.of(entry));
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            var plan = worker.submit(() -> compile.load(engine, limits, single)).get(15, TimeUnit.SECONDS);
            return new ActivePrograms.Program<>(StorageTransportFixture.masterData().refresh(), bundle.fingerprint(),
                    id, entry.sha256(), plan);
        } catch (Exception failure) {
            throw new IllegalStateException("同梱試験スクリプトを準備できません: " + id, failure);
        }
    }
}
