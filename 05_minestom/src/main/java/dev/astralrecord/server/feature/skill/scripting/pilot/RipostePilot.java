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
import dev.astralrecord.server.feature.skill.scripting.program.RiposteProgram;
import dev.astralrecord.server.infrastructure.scripting.GraalBundleLoader;
import dev.astralrecord.server.infrastructure.scripting.ScriptBundle;
import dev.astralrecord.server.infrastructure.scripting.ScriptGenerationPublisher;

/** 返し刃・リヴェンジアクセルのTS宣言を候補世代ごとに検証する個別アダプター。 */
public final class RipostePilot implements ScriptGenerationPublisher.Loader<RiposteProgram> {
    public static final ScriptRegistry.Key NORMAL_KEY = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, RiposteProgram.NORMAL_ID);
    public static final ScriptRegistry.Key REVENGE_KEY = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, RiposteProgram.REVENGE_ID);
    private final ScriptRegistry.Key key;
    private final Engine engine;
    private final GraalScriptRuntime.Limits limits;
    private final Consumer<GraalScriptRuntime> owner;

    public RipostePilot(ScriptRegistry.Key key, Engine engine, GraalScriptRuntime.Limits limits,
                        Consumer<GraalScriptRuntime> owner) {
        if (!NORMAL_KEY.equals(key) && !REVENGE_KEY.equals(key)) throw new IllegalArgumentException("Unknown Riposte key");
        this.key = key;
        this.engine = Objects.requireNonNull(engine);
        this.limits = Objects.requireNonNull(limits);
        this.owner = Objects.requireNonNull(owner);
    }

    @Override public RiposteProgram load(ScriptBundle bundle) throws Exception {
        if (bundle.entries().size() != 1) throw new IOException("Expected a bundle containing only the riposte pilot");
        var entry = bundle.entries().getFirst();
        if (entry.kind() != ScriptBundle.Kind.SKILL || !entry.id().equals(key.id()))
            throw new IOException("Riposte pilot entry is absent");
        var allocated = new ArrayList<GraalScriptRuntime>(1);
        var loader = new GraalBundleLoader(engine, limits,
                Map.of(ScriptRegistry.Kind.SKILL, Set.of(RiposteProgram.HOOK)), runtime -> {
                    allocated.add(runtime);
                    owner.accept(runtime);
                });
        Throwable original = null;
        try {
            var runtime = loader.load(bundle);
            var json = runtime.invoke(key, RiposteProgram.HOOK, "{}").toCompletableFuture().get();
            return RiposteProgram.parse(key.id(), json);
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
