package dev.astralrecord.dev2.infrastructure.master;

import static org.junit.Assert.*;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.DefensePilotDeployment;
import dev.astralrecord.dev2.feature.scripting.DefensePrograms;
import dev.astralrecord.dev2.feature.scripting.PaladinDefensePilot;
import dev.astralrecord.dev2.feature.scripting.PassiveDefenseProgram.Owner;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.scripting.ScriptEngineBootstrap.TestDeployment;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class MasterDefensePilotRaceTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();
    private static final String ID = PaladinDefensePilot.KEY.id();
    private final Owner owner = new Owner(UUID.randomUUID(), UUID.randomUUID(), 1);

    @Test(timeout = 40_000) public void masterPublishesFirstThenScriptBindsToTheNewMasterExactly() throws Exception {
        var root = temporary.getRoot().toPath();
        try (var deployment = begin(root); var jobs = Executors.newVirtualThreadPerTaskExecutor()) {
            var rest = new Rest();
            var masters = deployment.createMasterData(rest);
            var programs = deployment.programs(masters);
            var old = masters.refresh();
            var oldPair = programs.current();
            assertPair(oldPair, old, 20);
            var staged = approveSynthetic(root);
            rest.advance("next");
            var gate = new Gate();
            rest.items = gate;
            var master = jobs.submit(masters::refreshIfChanged);
            try {
                gate.waitForEntry();
                // The REST request owns the actual refresh monitor before the deployment callback can run.
                var attempted = new CountDownLatch(1);
                var update = jobs.submit(() -> {
                    attempted.countDown();
                    update(deployment, masters, staged);
                    return null;
                });
                assertTrue(attempted.await(5, TimeUnit.SECONDS));
                assertSame(old, masters.snapshot());
                assertSame(oldPair, programs.current());
                gate.release.countDown();
                assertTrue(master.get(15, TimeUnit.SECONDS));
                update.get(15, TimeUnit.SECONDS);
                var current = masters.snapshot();
                assertNotSame(old, current);
                assertEquals("next", current.generation());
                assertPair(programs.current(), current, 30);
                assertPair(oldPair, old, 20);
                assertThrows(IllegalStateException.class,
                        () -> oldPair.required(ID).additionForSnapshot(current, owner, owner, 100));
            } finally {
                gate.release.countDown();
            }
        }
    }

    @Test(timeout = 40_000) public void scriptPublishesFirstThenTheNextMasterUsesTheApprovedScript() throws Exception {
        var root = temporary.getRoot().toPath();
        try (var deployment = begin(root); var jobs = Executors.newVirtualThreadPerTaskExecutor()) {
            var rest = new Rest();
            var masters = deployment.createMasterData(rest);
            var programs = deployment.programs(masters);
            var old = masters.refresh();
            var before = programs.current();
            var staged = approveSynthetic(root);
            var gate = new Gate();
            var update = jobs.submit(() -> {
                synchronized (masters) {
                    // Pin the same monitor as the callback to control which publication happens first.
                    update(deployment, masters, staged);
                    gate.enter();
                }
                return null;
            });
            try {
                gate.waitForEntry();
                rest.advance("next");
                var attempted = new CountDownLatch(1);
                var master = jobs.submit(() -> {
                    attempted.countDown();
                    return masters.refreshIfChanged();
                });
                assertTrue(attempted.await(5, TimeUnit.SECONDS));
                assertSame(old, masters.snapshot());
                var intermediate = programs.current();
                assertPair(intermediate, old, 30);
                gate.release.countDown();
                update.get(15, TimeUnit.SECONDS);
                assertTrue(master.get(15, TimeUnit.SECONDS));
                var fresh = masters.snapshot();
                assertNotSame(old, fresh);
                assertEquals("next", fresh.generation());
                assertPair(programs.current(), fresh, 30);
                assertPair(intermediate, old, 30);
                assertPair(before, old, 20);
                assertThrows(IllegalStateException.class,
                        () -> programs.current().required(ID).additionForSnapshot(old, owner, owner, 100));
            } finally {
                gate.release.countDown();
            }
        }
    }

    @Test(timeout = 40_000) public void failedCandidateAndRepeatedRestEpochNeverExposeAMismatchedPair() throws Exception {
        var root = temporary.getRoot().toPath();
        try (var deployment = begin(root)) {
            var rest = new Rest();
            var masters = deployment.createMasterData(rest);
            var programs = deployment.programs(masters);
            var old = masters.refresh();
            update(deployment, masters, approveSynthetic(root));
            var before = programs.current();
            assertPair(before, old, 30);

            rest.advance("broken-rest");
            rest.failItems = true;
            assertThrows(IOException.class, masters::refreshIfChanged);
            rest.failItems = false;
            assertSame(old, masters.snapshot());
            assertSame(before, programs.current());

            // The candidate and typed program finish, but the last health request sees a different REST release.
            rest.rollSeedAtTail = true;
            assertThrows(IOException.class, masters::refreshIfChanged);
            assertSame(old, masters.snapshot());
            assertSame(before, programs.current());
            assertPair(before, old, 30);

            rest.advance("invalid-implementation");
            rest.implementation = "not_the_compiled_rule";
            assertThrows(IOException.class, masters::refreshIfChanged);
            assertSame(old, masters.snapshot());
            assertSame(before, programs.current());
            rest.implementation = ID;

            rest.current = new RestEpoch(old.revision(), old.generation());
            var identicalEpoch = masters.refresh(); // Forced refresh: same textual epoch, new object.
            assertNotSame(old, identicalEpoch);
            assertEquals(old.revision(), identicalEpoch.revision());
            assertEquals(old.generation(), identicalEpoch.generation());
            assertPair(programs.current(), identicalEpoch, 30);
            assertThrows(IllegalStateException.class,
                    () -> before.required(ID).additionForSnapshot(identicalEpoch, owner, owner, 100));
        }
    }

    private void assertPair(DefensePrograms.Snapshot pair, MasterData.Snapshot expected, double expectedDefense) {
        assertSame(expected, pair.masters());
        assertSame(expected, pair.required(ID).masterSnapshot());
        assertEquals(expectedDefense, pair.required(ID).additionForSnapshot(expected, owner, owner, 100), 0d);
    }

    private static DefensePilotDeployment begin(Path root) throws Exception {
        var initial = syntheticBundle(root.resolve("current"), "0.2");
        return new DefensePilotDeployment(new TestDeployment(root, initial.fingerprint(), Optional.empty()));
    }

    private static ScriptBundle approveSynthetic(Path root) throws Exception {
        // Keep the boot package stable; synthetic input goes to the actual watcher callback, not the watcher queue.
        var next = syntheticBundle(root.resolve("staged"), "0.3");
        Files.writeString(root.resolve("approved-current.sha256"), next.fingerprint(), StandardCharsets.US_ASCII);
        return next;
    }

    private static ScriptBundle syntheticBundle(Path root, String multiplier) throws Exception {
        var payload = """
                ({id:'%s',compileDefense(){return {schemaVersion:1,phase:'incomingDefenseBeforeModifiers',
                   sourceStat:'ATTACK',targetStat:'DEFENSE',operation:'add_nonnegative_scaled',multiplier:%s};}})
                """.formatted(ID, multiplier);
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        String name = "bundles/" + digest + ".js";
        Files.createDirectories(root.resolve("bundles"));
        Files.write(root.resolve(name), bytes);
        Files.writeString(root.resolve("current.json"), """
                {"schemaVersion":1,"apiVersion":1,"entries":[
                  {"kind":"skill","id":"%s","file":"%s","sha256":"%s"}]}
                """.formatted(ID, name, digest));
        return ScriptBundle.read(root);
    }

    /** Isolate publication ordering from the separate WatchService/approval acceptance tests. */
    private static void update(DefensePilotDeployment deployment, MasterData masters, ScriptBundle bundle) throws Exception {
        var callback = DefensePilotDeployment.class.getDeclaredMethod("refresh", MasterData.class, ScriptBundle.class);
        callback.setAccessible(true);
        try {
            callback.invoke(deployment, masters, bundle);
        } catch (InvocationTargetException wrapped) {
            if (wrapped.getCause() instanceof Exception error) throw error;
            if (wrapped.getCause() instanceof Error error) throw error;
            throw wrapped;
        }
    }

    private record RestEpoch(String revision, String generation) {}

    private static final class Gate {
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);

        void enter() throws IOException {
            entered.countDown();
            try {
                if (!release.await(15, TimeUnit.SECONDS)) throw new IOException("Blocked fixture timed out");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException(interrupted);
            }
        }

        void waitForEntry() throws InterruptedException {
            assertTrue("the first publication must enter its gate", entered.await(12, TimeUnit.SECONDS));
        }
    }

    private static final class Rest implements MasterData.Source {
        private volatile RestEpoch current = new RestEpoch(UUID.randomUUID().toString(), "initial");
        private volatile Gate items;
        private volatile boolean failItems, rollSeedAtTail;
        private volatile String implementation = ID;

        void advance(String generation) {
            current = new RestEpoch(UUID.randomUUID().toString(), generation);
        }

        @Override public JsonElement get(String path) throws IOException {
            var epoch = current;
            if (path.equals("master-data/health")) {
                return JsonParser.parseString("""
                        {"lastSeedRunStatus":"SUCCEEDED","lastSucceededAt":"2026-12-07T00:00:00Z","lastSeedRunId":"%s"}
                        """.formatted(epoch.revision()));
            }
            if (path.equals("master-data/runtime-filebase"))
                return JsonParser.parseString("{\"schemaVersion\":1,\"files\":[]}");
            if (!path.contains("/details?")) throw new IOException("Unexpected REST fixture path: " + path);
            if (path.startsWith("Item/")) {
                if (failItems) throw new IOException("Injected master REST failure");
                var gate = items;
                if (gate != null) gate.enter();
            }
            if (rollSeedAtTail && path.startsWith("Class/") && path.contains("limit=1&")) {
                rollSeedAtTail = false;
                advance("changed-on-tail");
            }
            boolean skill = path.startsWith("Skill/");
            final String rows = skill ? """
                    {"master":{"schemaVersion":1,"id":"%s","implementationId":"%s","passive":{"bindRequired":true}}}
                    """.formatted(ID, implementation) : "";
            var page = new JsonObject();
            page.addProperty("generation", epoch.generation());
            page.addProperty("total", skill ? 1 : 0);
            page.add("items", JsonParser.parseString("[" + rows + "]"));
            return page;
        }
    }
}
