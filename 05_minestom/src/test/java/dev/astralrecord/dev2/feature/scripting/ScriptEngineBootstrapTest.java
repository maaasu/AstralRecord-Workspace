package dev.astralrecord.dev2.feature.scripting;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class ScriptEngineBootstrapTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private static final ScriptRegistry.Key SKILL = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, "proof");
    private static final ScriptRegistry.Master<String> MASTER = new ScriptRegistry.Master<>("m1", "master", Set.of(SKILL));

    @Test public void disabledBootDoesNotOpenResourcesOrInspectMaster() throws Exception {
        assertTrue(ScriptEngineBootstrap.<String, String>start(Optional.empty(), null,
                () -> { throw new AssertionError("Opened resources while disabled"); }).isEmpty());
    }

    @Test public void missingBothPackagesFailsEnabledStartupAndReleasesResourceOwner() throws Exception {
        var root = tmp.newFolder().toPath();
        var ownerClosed = new CompletableFuture<Void>();
        AtomicInteger loads = new AtomicInteger();
        var fake = new ScriptEngineBootstrap.Resources<String>() {
            @Override public String load(ScriptBundle bundle) { loads.incrementAndGet(); return "never"; }
            @Override public CompletionStage<Void> retire(String environment) { throw new AssertionError("no runtime"); }
            @Override public void close() { ownerClosed.complete(null); }
        };
        var deployment = new ScriptEngineBootstrap.TestDeployment(root, "a".repeat(64), Optional.of("b".repeat(64)));
        assertThrows(IOException.class, () -> ScriptEngineBootstrap.start(Optional.of(deployment), MASTER, () -> fake));
        done(ownerClosed);
        assertEquals(0, loads.get());
    }

    @Test public void approvedCurrentExecutesAndOwnerCannotCloseEngineWhilePinRemains() throws Exception {
        var root = tmp.newFolder().toPath();
        var digest = write(root, "current", "({id:'proof',onCast({n}) {return n + 1;}})");
        try (var engine = engine()) {
            var owner = start(root, digest, Optional.empty(), engine);
            try (var parent = owner.acquire(SKILL).orElseThrow(); var futureTask = parent.fork()) {
                assertEquals(ScriptEngineBootstrap.Slot.CURRENT, owner.bootedFrom());
                assertEquals("master", parent.prepared().master().snapshot());
                owner.close();
                assertTrue(owner.acquire(SKILL).isEmpty());
                assertFalse(owner.termination().toCompletableFuture().isDone());
                parent.close();
                assertEquals("6", done(futureTask.prepared().environment().invoke(SKILL, "onCast", "{\"n\":5}")));
            } finally {
                owner.close();
                done(owner.termination());
            }
            assertThrows(IllegalStateException.class, () -> Context.newBuilder("js").engine(engine).build());
        }
    }

    @Test public void invalidCurrentUsesOnlyApprovedLastKnownGoodAndShutdownJoinsFailedPreparation() throws Exception {
        var root = tmp.newFolder().toPath();
        var bad = write(root, "current", "({id:'wrong',onCast(){return 0;}})");
        var good = write(root, "last-known-good", "({id:'proof',onCast(){return 2;}})");
        try (var engine = engine()) {
            var owner = start(root, bad, Optional.of(good), engine);
            try (var pin = owner.acquire(SKILL).orElseThrow()) {
                assertEquals(ScriptEngineBootstrap.Slot.LAST_KNOWN_GOOD, owner.bootedFrom());
                assertEquals("2", done(pin.prepared().environment().invoke(SKILL, "onCast", "{}")));
            } finally {
                owner.close();
                done(owner.termination());
            }
            assertThrows(IllegalStateException.class, () -> Context.newBuilder("js").engine(engine).build());
        }
    }

    @Test public void authorizedDigestIsRequiredBeforeLoaderSeesEvenValidPackage() throws Exception {
        var root = tmp.newFolder().toPath();
        write(root, "current", "({id:'proof',onCast(){return 9;}})");
        var ownerClosed = new CompletableFuture<Void>();
        var fake = new ScriptEngineBootstrap.Resources<String>() {
            @Override public String load(ScriptBundle bundle) { throw new AssertionError("Executed unapproved data"); }
            @Override public CompletionStage<Void> retire(String environment) { throw new AssertionError("no runtime"); }
            @Override public void close() { ownerClosed.complete(null); }
        };
        var deployment = new ScriptEngineBootstrap.TestDeployment(root, "0".repeat(64), Optional.empty());
        assertThrows(IOException.class, () -> ScriptEngineBootstrap.start(Optional.of(deployment), MASTER, () -> fake));
        done(ownerClosed);
    }

    @Test public void failedRetirementReportsFailureWithoutClosingSharedOwner() throws Exception {
        var root = tmp.newFolder().toPath();
        var digest = write(root, "current", "({id:'proof',onCast(){return 1;}})");
        var ownerClosed = new AtomicInteger();
        var fake = new ScriptEngineBootstrap.Resources<String>() {
            @Override public String load(ScriptBundle bundle) { return "runtime"; }
            @Override public CompletionStage<Void> retire(String environment) {
                return CompletableFuture.failedFuture(new IOException("worker stop not confirmed"));
            }
            @Override public void close() { ownerClosed.incrementAndGet(); }
        };
        var deployment = new ScriptEngineBootstrap.TestDeployment(root, digest, Optional.empty());
        var owner = ScriptEngineBootstrap.start(Optional.of(deployment), MASTER, () -> fake).orElseThrow();
        owner.close();
        assertThrows(ExecutionException.class, () -> done(owner.termination()));
        assertEquals(0, ownerClosed.get());
    }

    @Test public void throwingAllocationObserverStillStopsTheUnpreparedRuntime() throws Exception {
        var root = tmp.newFolder().toPath();
        write(root, "current", "({id:'proof',onCast(){return 1;}})");
        var captured = new AtomicReference<GraalScriptRuntime>();
        var limits = new GraalScriptRuntime.Limits(2, Duration.ofSeconds(10), Duration.ofSeconds(2), 100_000, 1024, 1024);
        try (var engine = engine()) {
            var loader = new GraalBundleLoader(engine, limits, Map.of(SKILL.kind(), Set.of("onCast")), runtime -> {
                captured.set(runtime);
                throw new IllegalStateException("allocation observer refused ownership");
            });
            assertThrows(IllegalStateException.class, () -> loader.load(ScriptBundle.read(root.resolve("current"))));
            var runtime = captured.get();
            done(runtime.termination());
            assertTrue(runtime.state().closed());
            assertFalse(runtime.state().ready());
        }
    }

    private static String write(Path root, String slot, String script) throws IOException {
        var directory = root.resolve(slot);
        Files.createDirectories(directory.resolve("bundles"));
        var digest = ScriptBundleTest.script(directory, script);
        ScriptBundleTest.manifest(directory, ScriptBundleTest.entry("skill", "proof", digest));
        return ScriptBundle.read(directory).fingerprint();
    }

    private static Engine engine() {
        return Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build();
    }

    private static ScriptEngineBootstrap<String, GraalScriptRuntime> start(Path root, String digest,
                                                                          Optional<String> fallback, Engine engine)
            throws Exception {
        var config = new ScriptEngineBootstrap.TestDeployment(root, digest, fallback);
        var limits = new GraalScriptRuntime.Limits(2, Duration.ofSeconds(10), Duration.ofSeconds(2), 100_000, 1024, 1024);
        return ScriptEngineBootstrap.start(Optional.of(config), MASTER, () ->
                new GraalBootstrapResources(engine, limits, Map.of(ScriptRegistry.Kind.SKILL, Set.of("onCast")),
                        Duration.ofSeconds(10))).orElseThrow();
    }

    private static <T> T done(CompletionStage<T> stage) throws Exception {
        return stage.toCompletableFuture().get(15, TimeUnit.SECONDS);
    }
}
