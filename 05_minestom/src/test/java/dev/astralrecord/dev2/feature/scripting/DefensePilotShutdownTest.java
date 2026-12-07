package dev.astralrecord.dev2.feature.scripting;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.graalvm.polyglot.Engine;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class DefensePilotShutdownTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test(timeout = 25_000) public void watcherCannotPublishAnAlreadyCompiledRuleAfterShutdown() throws Exception {
        var root = temp.newFolder().toPath();
        var current = Files.createDirectory(root.resolve("current"));
        Files.createDirectory(current.resolve("bundles"));
        var original = install(current, descriptor(".2"));
        var settings = new ScriptEngineBootstrap.TestDeployment(root, original.fingerprint(), Optional.empty());
        var reportedFailures = new LinkedBlockingQueue<Exception>();
        try (var deployment = new DefensePilotDeployment(settings)) {
            MasterData masters = deployment.createMasterData(DefensePilotShutdownTest::master);
            masters.refresh();
            var programs = deployment.programs(masters);
            var old = programs.current();
            deployment.watch(masters, reportedFailures::add);
            var watcher = field(deployment, "watcher", ScriptBundleWatcher.class);
            var runner = field(watcher, "runner", Thread.class);
            // 挙動のタイミングを sleep で推測しない。実装側の公開モニターで待機させる。
            synchronized (field(deployment, "publication", Object.class)) {
                var update = pending(current, descriptor(".45"));
                Files.writeString(root.resolve("approved-current.sha256"), update.fingerprint());
                publish(current);
                awaitPublicationMonitor(runner);
                assertSame(old, programs.current());
                deployment.close(); // 同じモニターを保持し、検証済みルールを出す前に終了を確定。
            }
            assertTrue("Watcher remained active after shutdown", runner.join(Duration.ofSeconds(8)));
            assertSame(old, programs.current());
            assertTrue(reportedFailures.isEmpty());
            install(current, descriptor(".6"));
            assertSame("A new artifact cannot re-enter a stopped watcher", old, programs.current());
        }
    }

    @Test(timeout = 15_000) public void watcherCloseInterruptsValidatorAndDoesNotStartAnotherValidation() throws Exception {
        var root = temp.newFolder().toPath();
        Files.createDirectory(root.resolve("bundles"));
        install(root, descriptor(".2"));
        var started = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        var allowReturn = new CountDownLatch(1);
        var completed = new CountDownLatch(1);
        var calls = new AtomicInteger();
        try (var watcher = new ScriptBundleWatcher(root, Duration.ZERO, ignored -> {
            calls.incrementAndGet();
            started.countDown();
            try {
                while (true) {
                    try {
                        allowReturn.await();
                        break;
                    } catch (InterruptedException stopping) {
                        interrupted.countDown();
                    }
                }
            } finally { completed.countDown(); }
        }, reported -> { throw new AssertionError(reported); })) {
            var runner = field(watcher, "runner", Thread.class);
            try {
                assertTrue(started.await(3, TimeUnit.SECONDS));
                install(root, descriptor(".5")); // WatchService に次世代が到着していても処理しない。
                watcher.close();
                assertTrue(interrupted.await(3, TimeUnit.SECONDS));
                assertEquals(1L, completed.getCount()); // close() 自体は検証コールバック終了を待たない。
            } finally { allowReturn.countDown(); }
            assertTrue(completed.await(3, TimeUnit.SECONDS));
            assertTrue(runner.join(Duration.ofSeconds(3)));
            assertEquals(1, calls.get());
        }
    }

    @Test(timeout = 20_000) public void invalidPilotPreparationStopsOnlyItsWorkerAndLeavesSharedEngineUsable() throws Exception {
        var root = temp.newFolder().toPath();
        Files.createDirectory(root.resolve("bundles"));
        var bad = install(root, "({id:'wrong',compileDefense(){return {};}})");
        var allocated = new AtomicReference<GraalScriptRuntime>();
        var limits = new GraalScriptRuntime.Limits(2, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 1024, 1024);
        try (var engine = Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build()) {
            var loader = new PaladinDefensePilot(engine, limits, allocated::set);
            assertThrows(GraalScriptRuntime.ScriptFailure.class, () -> loader.load(bad));
            var badWorker = allocated.get();
            badWorker.termination().toCompletableFuture().get(3, TimeUnit.SECONDS);
            assertEquals(0, badWorker.state().active());
            assertNotNull(loader.load(install(root, descriptor(".2"))));
            var successWorker = allocated.get();
            successWorker.termination().toCompletableFuture().get(3, TimeUnit.SECONDS);
            assertNotSame(badWorker, successWorker);
            assertEquals(0, successWorker.state().active());
        }
    }

    private static void awaitPublicationMonitor(Thread runner) throws InterruptedException {
        long end = System.nanoTime() + Duration.ofSeconds(8).toNanos();
        while (System.nanoTime() < end) {
            if (runner.getState() == Thread.State.BLOCKED) {
                var stack = runner.getStackTrace();
                if (stack.length != 0 && stack[0].getClassName().equals(DefensePilotDeployment.class.getName())
                        && stack[0].getMethodName().equals("refresh")) return;
            }
            if (!runner.isAlive()) fail("Watcher exited before the publish barrier");
            Thread.sleep(3);
        }
        fail("Watcher never reached the validated publication barrier");
    }

    private static <T> T field(Object owner, String name, Class<T> type) throws ReflectiveOperationException {
        var field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return type.cast(field.get(owner));
    }

    private static ScriptBundle install(Path root, String js) throws Exception {
        var bundle = pending(root, js);
        publish(root);
        return bundle;
    }

    private static ScriptBundle pending(Path root, String js) throws Exception {
        var digest = ScriptBundleTest.script(root, js);
        var row = ScriptBundleTest.entry("skill", PaladinDefensePilot.KEY.id(), digest);
        var manifest = "{\"schemaVersion\":1,\"apiVersion\":1,\"entries\":[" + row + "]}";
        Files.writeString(root.resolve("next.json"), manifest);
        return new ScriptBundle(ScriptBundle.sha256(manifest.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                java.util.List.of(new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, PaladinDefensePilot.KEY.id(), digest, js)));
    }

    private static void publish(Path root) throws Exception {
        Files.move(root.resolve("next.json"), root.resolve("current.json"),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    private static String descriptor(String multiplier) {
        return """
                ({id:'paladin_defense_conversion',compileDefense(){return {
                  schemaVersion:1,phase:'incomingDefenseBeforeModifiers',sourceStat:'ATTACK',
                  targetStat:'DEFENSE',operation:'add_nonnegative_scaled',multiplier:%s
                };}})
                """.formatted(multiplier);
    }

    private static com.google.gson.JsonElement master(String path) {
        if (path.equals("master-data/health")) return JsonParser.parseString("""
                {"lastSeedRunId":"053f4715-c763-4c51-831b-73b292b945ee","lastSeedRunStatus":"SUCCEEDED",
                 "lastSucceededAt":"2026-12-07T00:00:00Z"}
                """);
        if (path.startsWith("Class/details?")) return JsonParser.parseString("""
                {"generation":"fixture","total":1,"items":[{"master":{"schemaVersion":1,"id":"paladin",
                  "usableSkills":["paladin_defense_conversion"]}}]}
                """);
        if (path.startsWith("Skill/details?")) return JsonParser.parseString("""
                {"generation":"fixture","total":1,"items":[{"master":{"schemaVersion":1,"id":"paladin_defense_conversion",
                  "implementationId":"paladin_defense_conversion","requiredLevel":10,"passive":{"bindRequired":true}}}]}
                """);
        if (path.startsWith("Item/details?")) return JsonParser.parseString("""
                {"generation":"fixture","total":0,"items":[]}
                """);
        if (path.equals("Mob?category=NPC")) return JsonParser.parseString("[]");
        if (path.equals("master-data/runtime-filebase")) return JsonParser.parseString("{\"schemaVersion\":1,\"files\":[]}");
        throw new AssertionError(path);
    }
}
