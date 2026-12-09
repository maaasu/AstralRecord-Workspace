package dev.astralrecord.server.feature.skill.scripting.pilot;

import dev.astralrecord.server.infrastructure.scripting.GraalScriptRuntime;
import dev.astralrecord.server.infrastructure.scripting.ScriptRegistry;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.graalvm.polyglot.Engine;
import dev.astralrecord.server.feature.skill.scripting.program.ConditionStrikeProgram;
import dev.astralrecord.server.infrastructure.scripting.GraalBundleLoader;
import dev.astralrecord.server.infrastructure.scripting.ScriptBundle;
import dev.astralrecord.server.infrastructure.scripting.ScriptGenerationPublisher;

/** 二つの宣言で同じコンパイル経路を利用し、承認時だけゲストを開く。 */
public final class ConditionStrikePilot implements ScriptGenerationPublisher.Loader<ConditionStrikeProgram> {
    public static final ScriptRegistry.Key BURN_METEOR = key(ConditionStrikeProgram.Trigger.BURNING);
    public static final ScriptRegistry.Key LIGHTNING = key(ConditionStrikeProgram.Trigger.SHOCKED);
    private final ConditionStrikeProgram.Trigger expected;
    private final Engine engine;
    private final GraalScriptRuntime.Limits limits;
    private final Consumer<GraalScriptRuntime> owner;

    public ConditionStrikePilot(ConditionStrikeProgram.Trigger expected, Engine engine, GraalScriptRuntime.Limits limits,
                                Consumer<GraalScriptRuntime> owner) {
        this.expected = Objects.requireNonNull(expected);
        this.engine = Objects.requireNonNull(engine);
        this.limits = Objects.requireNonNull(limits);
        this.owner = Objects.requireNonNull(owner);
    }

    private static ScriptRegistry.Key key(ConditionStrikeProgram.Trigger trigger) {
        return new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, trigger.id());
    }

    @Override public ConditionStrikeProgram load(ScriptBundle bundle) throws Exception {
        var key = key(expected);
        if (bundle.entries().size() != 1 || bundle.entries().getFirst().kind() != ScriptBundle.Kind.SKILL
                || !bundle.entries().getFirst().id().equals(key.id()))
            throw new IOException("Expected a single condition strike entry for " + key.id());
        var allocated = new ArrayList<GraalScriptRuntime>(1);
        var loader = new GraalBundleLoader(engine, limits,
                Map.of(ScriptRegistry.Kind.SKILL, Set.of(ConditionStrikeProgram.HOOK)), runtime -> {
                    allocated.add(runtime);
                    owner.accept(runtime);
                });
        Throwable original = null;
        try {
            var runtime = loader.load(bundle);
            var json = runtime.invoke(key, ConditionStrikeProgram.HOOK, "{}").toCompletableFuture().get();
            return ConditionStrikeProgram.parse(json, expected);
        } catch (Exception | Error failure) {
            original = failure;
            throw failure;
        } finally {
            boolean preserveInterrupt = Thread.interrupted() || original instanceof InterruptedException;
            try {
                for (var runtime : allocated) runtime.close();
                for (var runtime : allocated) runtime.termination().toCompletableFuture().get(10, TimeUnit.SECONDS);
            } catch (Exception teardown) {
                if (teardown instanceof InterruptedException) preserveInterrupt = true;
                if (original == null) throw teardown;
                original.addSuppressed(teardown);
            } finally {
                if (preserveInterrupt) Thread.currentThread().interrupt();
            }
        }
    }
}
