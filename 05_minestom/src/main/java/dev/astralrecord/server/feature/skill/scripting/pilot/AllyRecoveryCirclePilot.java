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
import dev.astralrecord.server.feature.skill.scripting.program.AllyRecoveryCircleProgram;
import dev.astralrecord.server.infrastructure.scripting.GraalBundleLoader;
import dev.astralrecord.server.infrastructure.scripting.ScriptBundle;
import dev.astralrecord.server.infrastructure.scripting.ScriptCapabilityCompiler;
import dev.astralrecord.server.infrastructure.scripting.ScriptGenerationPublisher;

/** 共有陣の一時ゲストをコンパイル時だけ起動し、不変の未照合レシピを返す。 */
public final class AllyRecoveryCirclePilot implements ScriptGenerationPublisher.Loader<AllyRecoveryCircleProgram> {
    private final ScriptRegistry.Key key;
    private final Engine engine;
    private final GraalScriptRuntime.Limits limits;
    private final Consumer<GraalScriptRuntime> owner;

    public AllyRecoveryCirclePilot(ScriptRegistry.Key key, Engine engine, GraalScriptRuntime.Limits limits,
                                   Consumer<GraalScriptRuntime> owner) {
        this.key = Objects.requireNonNull(key);
        if (key.kind() != ScriptRegistry.Kind.SKILL) throw new IllegalArgumentException("Expected a skill capability");
        this.engine = Objects.requireNonNull(engine);
        this.limits = Objects.requireNonNull(limits);
        this.owner = Objects.requireNonNull(owner);
    }

    public ScriptCapabilityCompiler.Capability<AllyRecoveryCircleProgram> capability() {
        // 新規の外部成果物は決定性の固定ハッシュ監査対象にせず、毎回読み込んでRESTと照合する。
        return ScriptCapabilityCompiler.Capability.inert(key, AllyRecoveryCircleProgram.class, this);
    }

    @Override public AllyRecoveryCircleProgram load(ScriptBundle bundle) throws Exception {
        if (bundle.entries().size() != 1) throw new IOException("Expected one ally recovery circle entry");
        var entry = bundle.entries().getFirst();
        if (entry.kind() != ScriptBundle.Kind.SKILL || !key.id().equals(entry.id()))
            throw new IOException("Ally recovery circle entry mismatch");
        var allocated = new ArrayList<GraalScriptRuntime>(1);
        var loader = new GraalBundleLoader(engine, limits,
                Map.of(ScriptRegistry.Kind.SKILL, Set.of(AllyRecoveryCircleProgram.HOOK)), runtime -> {
                    allocated.add(runtime);
                    owner.accept(runtime);
                });
        Throwable original = null;
        try {
            var runtime = loader.load(bundle);
            var json = runtime.invoke(key, AllyRecoveryCircleProgram.HOOK, "{}").toCompletableFuture().get();
            return AllyRecoveryCircleProgram.parseGuest(key.id(), json);
        } catch (Exception | Error failure) {
            original = failure;
            throw failure;
        } finally {
            boolean preserveInterrupt = Thread.interrupted() || original instanceof InterruptedException;
            try {
                for (var runtime : allocated) runtime.close();
                for (var runtime : allocated) runtime.termination().toCompletableFuture().get(10, TimeUnit.SECONDS);
            } catch (Exception cleanup) {
                if (cleanup instanceof InterruptedException) preserveInterrupt = true;
                if (original == null) throw cleanup;
                original.addSuppressed(cleanup);
            } finally {
                if (preserveInterrupt) Thread.currentThread().interrupt();
            }
        }
    }
}
