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
import dev.astralrecord.server.feature.skill.scripting.program.HunterSpellStepProgram;
import dev.astralrecord.server.infrastructure.scripting.GraalBundleLoader;
import dev.astralrecord.server.infrastructure.scripting.ScriptBundle;
import dev.astralrecord.server.infrastructure.scripting.ScriptGenerationPublisher;

/** ステージングで宣言を一度だけ読み、停止済みのゲストから不変値を切り離す。 */
public final class HunterSpellStepPilot implements ScriptGenerationPublisher.Loader<HunterSpellStepProgram> {
    public static final ScriptRegistry.Key KEY = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, HunterSpellStepProgram.ID);
    private static final String HOOK = "compileHunterSpellStep";
    private final Engine engine;
    private final GraalScriptRuntime.Limits limits;
    private final Consumer<GraalScriptRuntime> owner;

    public HunterSpellStepPilot(Engine engine, GraalScriptRuntime.Limits limits) {
        this(engine, limits, ignored -> {});
    }

    public HunterSpellStepPilot(Engine engine, GraalScriptRuntime.Limits limits, Consumer<GraalScriptRuntime> owner) {
        this.engine = Objects.requireNonNull(engine);
        this.limits = Objects.requireNonNull(limits);
        this.owner = Objects.requireNonNull(owner);
    }

    @Override public HunterSpellStepProgram load(ScriptBundle bundle) throws Exception {
        if (bundle.entries().size() != 1) throw new IOException("Expected only the Spell Step entry");
        var entry = bundle.entries().getFirst();
        if (entry.kind() != ScriptBundle.Kind.SKILL || !entry.id().equals(KEY.id()))
            throw new IOException("Shield activation entry is absent");
        var allocated = new ArrayList<GraalScriptRuntime>(1);
        var loader = new GraalBundleLoader(engine, limits, Map.of(ScriptRegistry.Kind.SKILL, Set.of(HOOK)), runtime -> {
            allocated.add(runtime);
            owner.accept(runtime);
        });
        Throwable original = null;
        try {
            var runtime = loader.load(bundle);
            return HunterSpellStepProgram.parse(runtime.invoke(KEY, HOOK, "{}").toCompletableFuture().get());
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
