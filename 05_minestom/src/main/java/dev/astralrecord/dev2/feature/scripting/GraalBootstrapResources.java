package dev.astralrecord.dev2.feature.scripting;

import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import org.graalvm.polyglot.Engine;

/** Owns a shared Graal Engine for an explicitly enabled, boot-only test deployment. */
public final class GraalBootstrapResources implements ScriptEngineBootstrap.Resources<GraalScriptRuntime> {
    private final Engine engine;
    private final GraalBundleLoader loader;
    private final Duration shutdownLimit;
    // Boot validates at most two slots. Retain even failed allocations until owner shutdown.
    private final ArrayList<GraalScriptRuntime> allocations = new ArrayList<>(2);
    private boolean closing;

    /** Ownership of the Engine is transferred only if construction succeeds. */
    public GraalBootstrapResources(Engine engine, GraalScriptRuntime.Limits limits,
                                   Map<ScriptRegistry.Kind, Set<String>> hooks, Duration shutdownLimit) {
        if (shutdownLimit.toNanos() < 1) throw new IllegalArgumentException("Shutdown limit must be positive");
        this.engine = Objects.requireNonNull(engine);
        this.shutdownLimit = shutdownLimit;
        loader = new GraalBundleLoader(engine, limits, hooks, this::record);
    }

    @Override public GraalScriptRuntime load(ScriptBundle bundle) throws Exception {
        synchronized (allocations) {
            if (closing) throw new IllegalStateException("Graal boot resources closed");
            return loader.load(bundle);
        }
    }

    @Override public CompletionStage<Void> retire(GraalScriptRuntime environment) {
        environment.close();
        return environment.termination();
    }

    @Override public void close() throws Exception {
        CompletableFuture<?>[] stopped;
        synchronized (allocations) {
            closing = true;
            stopped = allocations.stream().map(runtime -> runtime.termination().toCompletableFuture())
                    .toArray(CompletableFuture<?>[]::new);
        }
        CompletableFuture.allOf(stopped).get(shutdownLimit.toNanos(), TimeUnit.NANOSECONDS);
        engine.close();
    }

    private void record(GraalScriptRuntime runtime) {
        synchronized (allocations) {
            if (closing) throw new IllegalStateException("Graal boot resources closed");
            if (allocations.size() >= 2) throw new IllegalStateException("Too many Graal boot environments");
            allocations.add(runtime);
        }
    }
}
