package dev.astralrecord.dev2.shared.scripts;

import static org.junit.Assert.*;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.graalvm.polyglot.Engine;
import org.graalvm.polyglot.Source;
import org.junit.Test;

public final class GraalScriptRuntimeTest {
    private static final ScriptRegistry.Key CAST = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, "cast");
    private static final Map<ScriptRegistry.Kind, Set<String>> HOOKS = Map.of(CAST.kind(), Set.of("onCast"));

    @Test public void prewarmsAndRetainsContextWithoutSharingValues() throws Exception {
        try (var engine = newEngine(); var runtime = use(engine, 4, Duration.ofSeconds(2), 100_000)) {
            try {
                assertEquals(Map.of(CAST, Set.of("onCast")), get(prep(runtime, """
                        (() => { let count = 0; return { id: "cast",
                          onCast(x) { return [++count, x.value + 2] }
                        }; })()
                        """)));
                assertEquals("[1,6]", get(runtime.invoke(CAST, "onCast", "{\"value\":4}")));
                assertEquals("[2,9]", get(runtime.invoke(CAST, "onCast", "{\"value\":7}")));
                assertTrue(failure(runtime.invoke(CAST, "typo", "{}")) instanceof RejectedExecutionException);
                var state = runtime.state();
                assertEquals(2, state.successfulCalls());
                assertEquals(1, state.rejectedCalls());
            } finally { stop(runtime); }
        }
    }

    @Test public void deniesAmbientHostAndIoCapabilities() throws Exception {
        try (var engine = newEngine(); var runtime = use(engine, 2, Duration.ofSeconds(2), 100_000)) {
            try {
                get(prep(runtime, """
                        ({ id:"cast", onCast() {
                          let host = false;
                          try { host = Boolean(Java.type("java.lang.String")); } catch (_) {}
                          return [host, typeof load, typeof loadWithNewGlobal,
                            typeof read, typeof readbuffer, typeof process, typeof require, typeof fetch,
                            typeof Polyglot, typeof Worker, typeof print];
                        }})
                        """));
                assertEquals("[false,\"undefined\",\"undefined\",\"undefined\",\"undefined\",\"undefined\",\"undefined\",\"undefined\",\"undefined\",\"undefined\",\"undefined\"]",
                        get(runtime.invoke(CAST, "onCast", "{}")));
            } finally { stop(runtime); }
        }
    }

    @Test public void descriptorMismatchDoesNotActivateRuntime() throws Exception {
        try (var engine = newEngine(); var runtime = use(engine, 2, Duration.ofSeconds(2), 100_000)) {
            assertTrue(failure(prep(runtime, "({id:'wrong',onCast(){}})")) instanceof GraalScriptRuntime.ScriptFailure);
            get(runtime.termination());
            assertFalse(runtime.state().ready());
        }
    }

    @Test public void rejectsUnknownHookAndAsynchronousResult() throws Exception {
        try (var engine = newEngine(); var wrong = use(engine, 2, Duration.ofSeconds(2), 100_000);
             var async = use(engine, 2, Duration.ofSeconds(2), 100_000)) {
            try {
                assertTrue(failure(prep(wrong, "({id:'cast',onThink(){}})")) instanceof GraalScriptRuntime.ScriptFailure);
                get(wrong.termination());
                get(prep(async, "({id:'cast',async onCast(){return 1}})"));
                assertTrue(failure(async.invoke(CAST, "onCast", "{}")).getMessage().contains("synchronously"));
                assertTrue(async.state().ready());
            } finally { stop(async); }
        }
    }

    @Test public void statementBudgetPoisonsContextAndCannotBeReused() throws Exception {
        try (var engine = newEngine(); var runtime = use(engine, 2, Duration.ofSeconds(3), 10_000)) {
            try {
                get(prep(runtime, "({id:'cast',onCast(){while(true){}}})"));
                assertTrue(failure(runtime.invoke(CAST, "onCast", "{}")).getMessage().contains("budget"));
                get(runtime.termination());
                assertTrue(failure(runtime.invoke(CAST, "onCast", "{}")) instanceof RejectedExecutionException);
                assertEquals(0, runtime.state().active());
            } finally { stop(runtime); }
        }
    }

    @Test public void deadlineCancelsActualExecutionAndBackpressureRejectsExtraCalls() throws Exception {
        try (var engine = newEngine(); var runtime = use(engine, 1, Duration.ofMillis(500), Long.MAX_VALUE)) {
            try {
                get(prep(runtime, "({id:'cast',onCast(){while(true){}}})"));
                var first = runtime.invoke(CAST, "onCast", "{}");
                long limit = System.nanoTime() + Duration.ofSeconds(2).toNanos();
                while (runtime.state().active() == 0 && System.nanoTime() < limit) Thread.sleep(1);
                assertEquals(1, runtime.state().active());
                var queued = runtime.invoke(CAST, "onCast", "{}");
                assertEquals(1, runtime.state().queued());
                for (int i = 0; i < 10; i++)
                    assertTrue(failure(runtime.invoke(CAST, "onCast", "{}")) instanceof RejectedExecutionException);
                assertTrue(failure(first) instanceof TimeoutException);
                assertTrue(failure(queued) instanceof RejectedExecutionException);
                get(runtime.termination());
                assertEquals(0, runtime.state().active());
                assertEquals(0, runtime.state().queued());
                assertTrue(runtime.state().closed());
            } finally { stop(runtime); }
        }
    }

    @Test public void failedGuestCallCanBeRetriedWithoutLeakingGuestValue() throws Exception {
        try (var engine = newEngine(); var runtime = use(engine, 1, Duration.ofSeconds(2), 100_000)) {
            try {
                get(prep(runtime, "({id:'cast',onCast(x){return x.ok ? {ok:true} : function(){} }})"));
                assertTrue(failure(runtime.invoke(CAST, "onCast", "{}")) instanceof GraalScriptRuntime.ScriptFailure);
                assertEquals("{\"ok\":true}", get(runtime.invoke(CAST, "onCast", "{\"ok\":true}")));
            } finally { stop(runtime); }
        }
    }

    @Test public void sharedEngineDoesNotShareContextsOrGuestState() throws Exception {
        try (var engine = newEngine(); var first = use(engine, 2, Duration.ofSeconds(2), 100_000);
             var second = use(engine, 2, Duration.ofSeconds(2), 100_000)) {
            try {
                Source compiledInput = Source.create("js", "(() => {let n=0;return {id:'cast',onCast(){return ++n}};})()");
                var firstReady = first.prepare(Map.of(CAST, compiledInput), HOOKS);
                get(second.prepare(Map.of(CAST, compiledInput), HOOKS));
                get(firstReady);
                assertEquals("1", get(first.invoke(CAST, "onCast", "{}")));
                assertEquals("2", get(first.invoke(CAST, "onCast", "{}")));
                assertEquals("1", get(second.invoke(CAST, "onCast", "{}")));
                stop(first);
                assertEquals("2", get(second.invoke(CAST, "onCast", "{}")));
            } finally {
                stop(first);
                stop(second);
            }
        }
    }

    @Test public void boundsTheSizesOfBothJsonStrings() throws Exception {
        try (var engine = newEngine(); var runtime = use(engine, 2, Duration.ofSeconds(2), 100_000)) {
            try {
                get(prep(runtime, "({id:'cast',onCast(x){return 'x'.repeat(x.size)}})"));
                assertTrue(failure(runtime.invoke(CAST, "onCast", " ".repeat(1001))) instanceof RejectedExecutionException);
                assertTrue(failure(runtime.invoke(CAST, "onCast", "{\"size\":1000}")).getMessage().contains("output exceeds"));
                assertEquals("\"xx\"", get(runtime.invoke(CAST, "onCast", "{\"size\":2}")));
            } finally { stop(runtime); }
        }
    }

    private static Engine newEngine() { return Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build(); }

    private static GraalScriptRuntime use(Engine engine, int queueSize, Duration timeout, long statementLimit) {
        return new GraalScriptRuntime(engine, new GraalScriptRuntime.Limits(queueSize, Duration.ofSeconds(15),
                timeout, statementLimit, 1000, 1000));
    }

    private static CompletionStage<Map<ScriptRegistry.Key, Set<String>>> prep(GraalScriptRuntime runtime, String js) {
        return runtime.prepare(Map.of(CAST, Source.create("js", js)), HOOKS);
    }

    private static <T> T get(CompletionStage<T> stage) throws Exception {
        return stage.toCompletableFuture().get(20, TimeUnit.SECONDS);
    }

    private static Throwable failure(CompletionStage<?> stage) throws Exception {
        try {
            get(stage);
            throw new AssertionError("Expected asynchronous failure");
        } catch (ExecutionException expected) { return expected.getCause(); }
    }

    private static void stop(GraalScriptRuntime runtime) throws Exception {
        runtime.close();
        get(runtime.termination());
    }
}
