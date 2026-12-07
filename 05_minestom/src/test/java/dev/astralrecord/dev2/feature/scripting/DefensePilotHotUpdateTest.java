package dev.astralrecord.dev2.feature.scripting;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.PassiveDefenseProgram.Owner;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class DefensePilotHotUpdateTest {
    private static final String ID = PaladinDefensePilot.KEY.id();
    private static final Owner OWNER = new Owner(UUID.randomUUID(), UUID.randomUUID(), 1);
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test(timeout = 65_000) public void approvedManifestChangesRulesInPlaceAndRejectedUpdatesLeaveLastGood()
            throws Exception {
        Path trusted = temporary.newFolder().toPath();
        Path current = Files.createDirectory(trusted.resolve("current"));
        Files.createDirectory(current.resolve("bundles"));
        var initial = artifact(current, ID, "0.2");
        switchManifest(trusted, initial, true);
        var errors = new LinkedBlockingQueue<Exception>();
        try (var deployment = new DefensePilotDeployment(new ScriptEngineBootstrap.TestDeployment(trusted,
                    initial.digest(), Optional.empty()));
             var reads = Executors.newSingleThreadExecutor()) {
            var masters = deployment.createMasterData(source());
            var master = masters.refresh();
            var programs = deployment.programs(masters);
            var initialRule = programs.current();
            assertEquals(20, points(initialRule), 0d);
            assertSame(master, initialRule.masters());
            deployment.watch(masters, errors::add);

            var captured = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var inFlight = reads.submit(() -> {
                var pinned = programs.current();
                captured.countDown();
                if (!release.await(12, TimeUnit.SECONDS)) throw new AssertionError("Test did not release in-flight read");
                return points(pinned);
            });
            try {
                assertTrue(captured.await(5, TimeUnit.SECONDS));
                var valid = artifact(current, ID, "0.45");
                switchManifest(trusted, valid, true);
                var accepted = awaitChange(programs, initialRule);
                assertEquals(45, points(accepted), 0d);
                assertSame(master, accepted.masters());
                release.countDown();
                assertEquals(20, inFlight.get(5, TimeUnit.SECONDS), 0d);
                assertEquals(20, points(initialRule), 0d);

                var unauthorized = artifact(current, ID, "0.8");
                switchManifest(trusted, unauthorized, false);
                rejected(errors, "Unapproved defense script update");
                assertSame(accepted, programs.current());

                var wrong = artifact(current, "wrong_skill", "0.65");
                switchManifest(trusted, wrong, true);
                rejected(errors, "Required script capability is missing");
                assertSame(accepted, programs.current());

                var corrupt = artifact(current, ID, "0.9");
                Files.writeString(corrupt.body(), "broken artifact digest");
                switchManifest(trusted, corrupt, true);
                rejected(errors, "invalid script bytes");
                assertSame(accepted, programs.current());
                assertEquals(45, points(programs.current()), 0d);

                // A rejection must not stop the same live watcher or force another bootstrap.
                switchManifest(trusted, artifact(current, ID, "0.6"), true);
                var recovered = awaitChange(programs, accepted);
                assertSame(master, recovered.masters());
                assertEquals(60, points(recovered), 0d);
                assertEquals(45, points(accepted), 0d);
                assertEquals(20, points(initialRule), 0d);
                assertTrue(errors.isEmpty());
            } finally {
                release.countDown();
            }
        }
    }

    @Test(timeout = 30_000) public void bundledActiveProgramKeepsApprovedSourceAndExactMasterAcrossRefresh()
            throws Exception {
        var revision = new java.util.concurrent.atomic.AtomicReference<>(UUID.randomUUID().toString());
        try (var deployment = DefensePilotDeployment.gameplay(Optional.empty())) {
            var masters = deployment.createMasterData(gameplaySource(revision));
            var active = deployment.activePrograms();
            var id = WizardSelfHealPilot.KEY.id();
            assertEquals(ActivePrograms.Route.UNAVAILABLE, active.resolve(null, id).route());
            var original = masters.refresh();
            var first = active.resolve(original, id).requireProgram();
            assertSame(original, deployment.shieldActivation(original).masters());
            assertSame(original, first.master());
            var firstCapture = deployment.castRules(original);
            var aura = active.resolveCaptured(original, MageHealAuraPilot.KEY.id(), firstCapture.active()).requireProgram();
            assertSame(original, aura.master());
            assertEquals(first.generation(), aura.generation());
            assertEquals("42900f2d2200c00a007e755776808673961eff6437d0e2f6cdc69c618e044a06", aura.sourceDigest());
            var dart = active.resolveCaptured(original, WizardPrismaticDartPilot.KEY.id(), firstCapture.active()).requireProgram();
            assertSame(original, dart.master());
            assertEquals(first.generation(), dart.generation());
            assertEquals("89d335b53e96e0af77a1091e1ce707b953819d966f596c3e840867985aef68bb", dart.sourceDigest());
            assertSame(first, active.resolveCaptured(original, id, firstCapture.active()).requireProgram());
            assertSame(original, firstCapture.arcaneFlow().master());
            assertTrue(firstCapture.guardConvert().matches(original, first.generation()));
            assertEquals(50, firstCapture.guardConvert().program().maximum(5, 0).maximum(), 0);
            assertThrows(IllegalArgumentException.class, () -> new DefensePilotDeployment.CastRules(
                    firstCapture.active(), firstCapture.arcaneFlow(),
                    new GuardConvertProgram.Published(original, "unrelated", firstCapture.guardConvert().program())));
            assertEquals(first.generation(), firstCapture.arcaneFlow().generation());
            assertEquals("8eb8a45138302b9ca5fcf52e766a9ca8aeb7406e9ecf3fb8fc1c464196346cdc", first.sourceDigest());
            assertNotEquals(first.generation(), first.sourceDigest());
            assertEquals(ActivePrograms.Route.LEGACY, active.resolve(original, "mage_fireball").route());

            revision.set(UUID.randomUUID().toString());
            var refreshed = masters.refresh();
            var second = active.resolve(refreshed, id).requireProgram();
            assertNotSame(first, second);
            assertSame(refreshed, deployment.shieldActivation(refreshed).masters());
            assertNotSame(deployment.shieldActivation(original), deployment.shieldActivation(refreshed));
            assertSame(refreshed, second.master());
            var refreshedCapture = deployment.castRules(refreshed);
            assertSame(second, active.resolveCaptured(refreshed, id, refreshedCapture.active()).requireProgram());
            assertSame(refreshed, refreshedCapture.arcaneFlow().master());
            assertTrue(refreshedCapture.guardConvert().matches(refreshed, second.generation()));
            assertFalse(refreshedCapture.guardConvert().matches(original, first.generation()));
            assertNotSame(firstCapture.guardConvert().program(), refreshedCapture.guardConvert().program());
            assertSame(firstCapture, deployment.castRules(original));
            assertEquals(first.sourceDigest(), second.sourceDigest());
            assertSame(first, active.resolve(original, id).requireProgram());
        }
    }

    @Test(timeout = 35_000) public void legacySixEntryExternalCurrentAndLastGoodAreNotAcceptedForGameplay()
            throws Exception {
        Path trusted = temporary.newFolder().toPath();
        String seed = "/dev/astralrecord/dev2/feature/scripting/seed/";
        String newManifest;
        try (var input = getClass().getResourceAsStream(seed + "current.json")) {
            newManifest = new String(java.util.Objects.requireNonNull(input).readAllBytes(), StandardCharsets.UTF_8);
        }
        var root = JsonParser.parseString(newManifest).getAsJsonObject();
        var legacy = new com.google.gson.JsonArray();
        for (var row : root.getAsJsonArray("entries"))
            if (!PaladinGuardConvertPilot.KEY.id().equals(row.getAsJsonObject().get("id").getAsString())) legacy.add(row);
        root.add("entries", legacy);
        String oldManifest = root + "\n";
        var oldDigest = ScriptBundle.sha256(oldManifest.getBytes(StandardCharsets.UTF_8));
        assertEquals("823d17e4032dc99b9945ad692a162595199b0334246deeeccdc6b782f073e8e9", oldDigest);
        var newDigest = ScriptBundle.sha256(newManifest.getBytes(StandardCharsets.UTF_8));
        var current = Files.createDirectory(trusted.resolve("current"));
        var lastGood = Files.createDirectory(trusted.resolve("last-known-good"));
        for (var slot : List.of(current, lastGood)) {
            Files.createDirectory(slot.resolve("bundles"));
            for (var entry : ScriptBundle.readBundled().entries()) {
                var file = "bundles/" + entry.sha256() + ".js";
                try (var input = getClass().getResourceAsStream(seed + file)) {
                    Files.copy(java.util.Objects.requireNonNull(input), slot.resolve(file));
                }
            }
        }
        writeAtomically(current, "current.json", newManifest);
        writeAtomically(lastGood, "current.json", oldManifest);
        var revision = new java.util.concurrent.atomic.AtomicReference<>(UUID.randomUUID().toString());
        var rejected = new LinkedBlockingQueue<Exception>();
        try (var deployed = DefensePilotDeployment.gameplay(Optional.of(
                new ScriptEngineBootstrap.TestDeployment(trusted, newDigest, Optional.of(oldDigest))))) {
            var masters = deployed.createMasterData(gameplaySource(revision));
            var original = masters.refresh();
            var before = deployed.castRules(original);
            deployed.watch(masters, rejected::add);
            writeAtomically(trusted, "approved-current.sha256", oldDigest + "\n");
            writeAtomically(current, "current.json", oldManifest);
            rejected(rejected, "Script capability manifest does not match exactly");
            assertSame(before, deployed.castRules(original));
            assertEquals(ActivePrograms.Route.SCRIPTED, deployed.activePrograms().resolve(original, WizardPrismaticDartPilot.KEY.id()).route());
        }
        try (var old = DefensePilotDeployment.gameplay(Optional.of(
                new ScriptEngineBootstrap.TestDeployment(trusted, oldDigest, Optional.of(oldDigest))))) {
            var cold = old.createMasterData(gameplaySource(revision));
            IOException failure = assertThrows(IOException.class, cold::refresh);
            assertTrue(failure.getCause().getMessage().contains("cannot boot either authorized package"));
        }
    }

    private static MasterData.Source gameplaySource(java.util.concurrent.atomic.AtomicReference<String> revision) {
        return path -> {
            if (path.equals("master-data/health")) {
                var health = source().get(path).getAsJsonObject();
                health.addProperty("lastSeedRunId", revision.get());
                return health;
            }
            if (path.startsWith("Skill/details?")) {
                var skills = source().get(path).getAsJsonObject();
                skills.addProperty("total", 7);
                for (String row : List.of(
                        """
                        {"master":{"schemaVersion":1,"id":"mage_heal_aura","implementationId":"mage_heal_aura"}}
                        """, """
                        {"master":{"schemaVersion":1,"id":"wizard_prismatic_dart","implementationId":"wizard_prismatic_dart"}}
                        """, """
                        {"master":{"schemaVersion":1,"id":"wizard_self_heal","implementationId":"wizard_self_heal"}}
                        """, """
                        {"master":{"schemaVersion":1,"id":"swordsman_shield_activate","implementationId":"swordsman_shield_activate","passive":{"bindRequired":false}}}
                        """, """
                        {"master":{"schemaVersion":1,"id":"mage_arcane_flow","implementationId":"mage_arcane_flow","passive":{"bindRequired":true}}}
                        """, """
                        {"master":{"schemaVersion":1,"id":"paladin_guard_convert","implementationId":"paladin_guard_convert","passive":{"bindRequired":true}}}
                        """)) skills.getAsJsonArray("items").add(JsonParser.parseString(row));
                return skills;
            }
            return source().get(path);
        };
    }

    private static DefensePrograms.Snapshot awaitChange(DefensePrograms programs, DefensePrograms.Snapshot previous)
            throws Exception {
        try (var observer = Executors.newSingleThreadScheduledExecutor()) {
            var fresh = new CompletableFuture<DefensePrograms.Snapshot>();
            var polling = observer.scheduleWithFixedDelay(() -> {
                try {
                    var candidate = programs.current();
                    if (candidate != previous) fresh.complete(candidate);
                } catch (RuntimeException failure) {
                    fresh.completeExceptionally(failure);
                }
            }, 0, 10, TimeUnit.MILLISECONDS);
            try {
                return fresh.get(10, TimeUnit.SECONDS);
            } finally {
                polling.cancel(false);
            }
        }
    }

    private static void rejected(LinkedBlockingQueue<Exception> errors, String reason) throws InterruptedException {
        var error = errors.poll(8, TimeUnit.SECONDS);
        assertNotNull("Watcher did not report: " + reason, error);
        assertTrue(error.toString(), error.getMessage().contains(reason));
    }

    private static double points(DefensePrograms.Snapshot snapshot) {
        return snapshot.required(ID).additionForSnapshot(snapshot.masters(), OWNER, OWNER, 100);
    }

    private record Artifact(Path body, String manifest, String digest) {}

    private static Artifact artifact(Path current, String id, String multiplier) throws IOException {
        String source = """
                ({id:'%s',compileDefense(){return {
                    schemaVersion:1,phase:'incomingDefenseBeforeModifiers',sourceStat:'ATTACK',
                    targetStat:'DEFENSE',operation:'add_nonnegative_scaled',multiplier:%s
                };}})
                """.formatted(id, multiplier);
        String bodyDigest = ScriptBundleTest.script(current, source);
        String manifest = "{\"schemaVersion\":1,\"apiVersion\":1,\"entries\":["
                + ScriptBundleTest.entry("skill", id, bodyDigest) + "]}";
        return new Artifact(current.resolve("bundles").resolve(bodyDigest + ".js"), manifest,
                ScriptBundle.sha256(manifest.getBytes(StandardCharsets.UTF_8)));
    }

    private static void switchManifest(Path trusted, Artifact artifact, boolean approve) throws IOException {
        if (approve) writeAtomically(trusted, "approved-current.sha256", artifact.digest() + "\n");
        writeAtomically(trusted.resolve("current"), "current.json", artifact.manifest());
    }

    private static void writeAtomically(Path directory, String name, String body) throws IOException {
        var staged = directory.resolve(name + ".tmp");
        Files.writeString(staged, body, StandardCharsets.UTF_8);
        Files.move(staged, directory.resolve(name), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    private static MasterData.Source source() {
        return path -> {
            if (path.equals("master-data/health")) return JsonParser.parseString("""
                    {"lastSeedRunId":"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa","lastSeedRunStatus":"SUCCEEDED",
                    "lastSucceededAt":"2026-12-07T00:00:00Z"}
                    """);
            if (path.startsWith("Skill/details?")) return JsonParser.parseString("""
                    {"generation":"fixture","total":1,"items":[{"master":{"schemaVersion":1,
                    "id":"paladin_defense_conversion","implementationId":"paladin_defense_conversion","passive":{"bindRequired":true}}}]}
                    """);
            if (path.startsWith("Class/details?") || path.startsWith("Item/details?"))
                return JsonParser.parseString("{\"generation\":\"fixture\",\"total\":0,\"items\":[]}");
            if (path.equals("Mob?category=NPC")) return JsonParser.parseString("[]");
            if (path.equals("master-data/runtime-filebase"))
                return JsonParser.parseString("{\"schemaVersion\":1,\"files\":[]}");
            throw new AssertionError(path);
        };
    }
}
