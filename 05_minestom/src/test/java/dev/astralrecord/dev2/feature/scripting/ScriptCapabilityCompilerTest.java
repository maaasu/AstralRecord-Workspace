package dev.astralrecord.dev2.feature.scripting;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.graalvm.polyglot.Engine;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class ScriptCapabilityCompilerTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();
    private static final ScriptRegistry.Key DEFENSE = PaladinDefensePilot.KEY;
    private static final ScriptRegistry.Key HEAL = key(ScriptRegistry.Kind.SKILL, "wizard_self_heal");
    private static final ScriptRegistry.Key WRONG_KIND = key(ScriptRegistry.Kind.BOSS, HEAL.id());

    @Test public void preservesOriginalManifestAndEntryWhenAdaptingSingleEntryLoaders() throws Exception {
        var source = bundle("defense", "heal");
        var seen = new ArrayList<ScriptBundle>();
        var defense = ScriptCapabilityCompiler.Capability.inert(DEFENSE, String.class, partition -> {
            seen.add(partition);
            return partition.entries().getFirst().source();
        });
        var heal = ScriptCapabilityCompiler.Capability.inert(HEAL, Integer.class, partition -> {
            seen.add(partition);
            return partition.entries().getFirst().source().length();
        });
        var plans = new ScriptCapabilityCompiler(List.of(defense, heal)).prepare(source, source.fingerprint());
        assertEquals(source.fingerprint(), plans.manifestFingerprint());
        assertEquals("defense", plans.required(defense));
        assertEquals(4, plans.required(heal).intValue());
        assertEquals(source.entries().getFirst().sha256(), plans.requiredSourceDigest(DEFENSE));
        assertEquals(source.entries().getLast().sha256(), plans.requiredSourceDigest(HEAL));
        assertNotEquals(plans.manifestFingerprint(), plans.requiredSourceDigest(HEAL));
        assertThrows(IllegalStateException.class, () -> plans.requiredSourceDigest(WRONG_KIND));
        for (int i = 0; i < 2; i++) {
            assertEquals(source.fingerprint(), seen.get(i).fingerprint());
            assertEquals(1, seen.get(i).entries().size());
            assertSame(source.entries().get(i), seen.get(i).entries().getFirst());
        }
        var wrongType = new ScriptCapabilityCompiler.Capability<>(HEAL, String.class, input -> input.result("wrong"));
        assertThrows(IllegalStateException.class, () -> plans.required(wrongType));
    }

    @Test public void checksEveryIdentityAndDigestBeforeRunningAnyCompiler() throws Exception {
        var calls = new AtomicInteger();
        var defense = new ScriptCapabilityCompiler.Capability<>(DEFENSE, String.class,
                input -> input.result("run" + calls.incrementAndGet()));
        var heal = new ScriptCapabilityCompiler.Capability<>(HEAL, String.class,
                input -> input.result("run" + calls.incrementAndGet()));
        var helper = new ScriptCapabilityCompiler(List.of(defense, heal));
        var approved = bundle("defense", "heal");
        assertThrows(IOException.class, () -> helper.prepare(approved, "0".repeat(64)));
        var wrongKind = build(DEFENSE, "defense", WRONG_KIND, "other");
        assertThrows(IOException.class, () -> helper.prepare(wrongKind, wrongKind.fingerprint()));
        assertThrows(IOException.class, () -> helper.prepare(
                new ScriptBundle(approved.fingerprint(), List.of(approved.entries().getFirst())), approved.fingerprint()));
        var unexpected = new ArrayList<>(approved.entries());
        unexpected.add(new ScriptBundle.Entry(ScriptBundle.Kind.BOSS, "extra",
                approved.entries().getFirst().sha256(), "defense"));
        assertThrows(IOException.class, () -> helper.prepare(
                new ScriptBundle(approved.fingerprint(), unexpected), approved.fingerprint()));
        var duplicate = new ScriptBundle(approved.fingerprint(), List.of(approved.entries().getFirst(), approved.entries().getFirst()));
        assertThrows(IOException.class, () -> helper.prepare(duplicate, approved.fingerprint()));
        var original = approved.entries().getLast();
        var broken = new ScriptBundle(approved.fingerprint(), List.of(approved.entries().getFirst(),
                new ScriptBundle.Entry(original.kind(), original.id(), original.sha256(), "wrong bytes")));
        assertThrows(IOException.class, () -> helper.prepare(broken, approved.fingerprint()));
        assertEquals(0, calls.get());
        assertThrows(IllegalArgumentException.class, () -> new ScriptCapabilityCompiler(List.of(defense, defense)));
    }

    @Test public void rejectsCompilerOutputForWrongEntryWrongManifestOrWrongSourceDigest() throws Exception {
        var source = bundle("defense", "heal");
        var heal = new ScriptCapabilityCompiler.Capability<>(HEAL, String.class, input -> input.result("ok"));
        List<ScriptCapabilityCompiler.Compiler<String>> wrongOutputs = List.of(
                input -> new ScriptCapabilityCompiler.Compiled<>(HEAL, input.manifestFingerprint(), input.entry().sha256(), "wrong"),
                input -> new ScriptCapabilityCompiler.Compiled<>(DEFENSE, "a".repeat(64), input.entry().sha256(), "wrong"),
                input -> new ScriptCapabilityCompiler.Compiled<>(DEFENSE, input.manifestFingerprint(), "b".repeat(64), "wrong"));
        for (var compiler : wrongOutputs) {
            var spec = new ScriptCapabilityCompiler.Capability<>(DEFENSE, String.class, compiler);
            var helper = new ScriptCapabilityCompiler(List.of(spec, heal));
            assertThrows(IOException.class, () -> helper.prepare(source, source.fingerprint()));
        }
    }

    @Test public void failedSecondCompilerCannotReplaceFirstGenerationOrAffectExistingPins() throws Exception {
        var aliveStagingWorkers = new AtomicInteger();
        var fail = new AtomicBoolean();
        var defense = new ScriptCapabilityCompiler.Capability<>(DEFENSE, String.class, input -> {
            aliveStagingWorkers.incrementAndGet();
            try { return input.result(input.entry().source()); }
            finally { aliveStagingWorkers.decrementAndGet(); }
        });
        var heal = new ScriptCapabilityCompiler.Capability<>(HEAL, String.class, input -> {
            aliveStagingWorkers.incrementAndGet();
            try {
                if (fail.get()) throw new IOException("script compiler fixture failure");
                return input.result(input.entry().source());
            } finally { aliveStagingWorkers.decrementAndGet(); }
        });
        var helper = new ScriptCapabilityCompiler(List.of(defense, heal));
        var master = new ScriptRegistry.Master<>("m1", "master", Set.of(DEFENSE, HEAL));
        var old = bundle("defense-original", "heal-original");
        var update = bundle("defense-update", "heal-update");
        var approvedPin = new AtomicReference<>(old.fingerprint());
        try (var registry = new ScriptRegistry<String, ScriptCapabilityCompiler.Generation>(1, ignored -> {})) {
            var publisher = new ScriptGenerationPublisher<>(registry, () -> master,
                    candidate -> helper.prepare(candidate, approvedPin.get()), ignored -> {});
            publisher.publish(old);
            try (var pinned = registry.acquire(DEFENSE).orElseThrow()) {
                var baseline = registry.state();
                fail.set(true);
                approvedPin.set(update.fingerprint());
                assertThrows(IOException.class, () -> publisher.publish(update));
                assertEquals(0, aliveStagingWorkers.get());
                assertEquals(baseline, registry.state());
                try (var current = registry.acquire(HEAL).orElseThrow()) {
                    assertSame(pinned.prepared(), current.prepared());
                }
                fail.set(false);
                publisher.publish(update);
                try (var current = registry.acquire(HEAL).orElseThrow()) {
                    assertEquals("defense-update", current.prepared().environment().required(defense));
                    assertEquals("heal-update", current.prepared().environment().required(heal));
                    assertEquals("defense-original", pinned.prepared().environment().required(defense));
                    assertEquals("heal-original", pinned.prepared().environment().required(heal));
                }
            }
        }
    }

    @Test public void actualDefensePilotCanPrepareItsPartitionWithoutOwningOtherCapabilities() throws Exception {
        var source = bundle("""
                ({id:'paladin_defense_conversion',compileDefense(){return {
                  schemaVersion:1,phase:'incomingDefenseBeforeModifiers',sourceStat:'ATTACK',
                  targetStat:'DEFENSE',operation:'add_nonnegative_scaled',multiplier:.2
                };}})
                """, "heal-fixture");
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 1024, 1024);
        try (var engine = Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build()) {
            var pilot = new PaladinDefensePilot(engine, limits);
            var defense = ScriptCapabilityCompiler.Capability.inert(DEFENSE, PassiveDefenseProgram.class, pilot)
                    .reusable("fixture-defense-schema1-limits1");
            var heal = new ScriptCapabilityCompiler.Capability<>(HEAL, String.class, input -> input.result("heal-validated"));
            var compiler = new ScriptCapabilityCompiler(List.of(defense, heal));
            var cache = new ScriptCapabilityCompiler.PlanCache(2);
            var prepared = compiler.prepare(source, source.fingerprint(), cache);
            cache.acceptPublished(prepared);
            var update = bundle(source.entries().getFirst().source(), "other heal bytes");
            var next = compiler.prepare(update, update.fingerprint(), cache);
            assertNotNull(prepared.required(defense));
            assertSame(prepared.required(defense), next.required(defense));
            assertEquals("heal-validated", next.required(heal));
        }
    }

    @Test public void reusesOnlyUnchangedOptedInPlanAndRebindsItToTheNewApprovedManifest() throws Exception {
        var fixedCalls = new AtomicInteger();
        var masterCalls = new AtomicInteger();
        var fixed = new ScriptCapabilityCompiler.Capability<>(DEFENSE, String.class,
                input -> input.result("fixed:" + fixedCalls.incrementAndGet())).reusable("defense-limits-v1");
        var masterParameter = new AtomicReference<>("healPercent");
        var dynamic = new ScriptCapabilityCompiler.Capability<>(HEAL, String.class, input -> {
            masterCalls.incrementAndGet();
            return input.result(masterParameter.get());
        });
        var compiler = new ScriptCapabilityCompiler(List.of(fixed, dynamic));
        var cache = new ScriptCapabilityCompiler.PlanCache(4);
        var initial = bundle("same", "heal initial");
        var original = compiler.prepare(initial, initial.fingerprint(), cache);
        cache.acceptPublished(original);
        var update = bundle("same", "heal updated");
        var updated = compiler.prepare(update, update.fingerprint(), cache);
        assertSame(original.required(fixed), updated.required(fixed));
        assertEquals(update.fingerprint(), updated.manifestFingerprint());
        assertEquals(update.entries().getFirst().sha256(), updated.requiredSourceDigest(DEFENSE));

        masterParameter.set("skillPercent");
        var sameBytesNewMaster = compiler.prepare(update, update.fingerprint(), cache);
        assertSame(original.required(fixed), sameBytesNewMaster.required(fixed));
        assertEquals("healPercent", original.required(dynamic));
        assertEquals("skillPercent", sameBytesNewMaster.required(dynamic));
        assertEquals(1, fixedCalls.get());
        assertEquals(3, masterCalls.get());
    }

    @Test public void validatesAllBytesApprovalAndMembershipEvenWhenEveryPlanWouldBeCached() throws Exception {
        var calls = new AtomicInteger();
        var first = new ScriptCapabilityCompiler.Capability<>(DEFENSE, String.class,
                input -> input.result("first:" + calls.incrementAndGet())).reusable("v1");
        var second = new ScriptCapabilityCompiler.Capability<>(HEAL, String.class,
                input -> input.result("second:" + calls.incrementAndGet())).reusable("v1");
        var compiler = new ScriptCapabilityCompiler(List.of(first, second));
        var cache = new ScriptCapabilityCompiler.PlanCache(4);
        var bundle = bundle("same", "other");
        cache.acceptPublished(compiler.prepare(bundle, bundle.fingerprint(), cache));
        assertThrows(IOException.class, () -> compiler.prepare(bundle, "0".repeat(64), cache));
        var heal = bundle.entries().getLast();
        var forged = new ScriptBundle(bundle.fingerprint(), List.of(bundle.entries().getFirst(),
                new ScriptBundle.Entry(heal.kind(), heal.id(), heal.sha256(), "tampered")));
        assertThrows(IOException.class, () -> compiler.prepare(forged, forged.fingerprint(), cache));
        var wrongKind = build(DEFENSE, "same", WRONG_KIND, "other");
        assertThrows(IOException.class, () -> compiler.prepare(wrongKind, wrongKind.fingerprint(), cache));
        assertEquals(2, calls.get());
    }

    @Test public void distinguishesKindIdTypeContractAndSourceDigest() throws Exception {
        var calls = new AtomicInteger();
        var fixed = new ScriptCapabilityCompiler.Capability<>(DEFENSE, String.class,
                input -> input.result("fixed:" + calls.incrementAndGet())).reusable("v1");
        var heal = new ScriptCapabilityCompiler.Capability<>(HEAL, String.class,
                input -> input.result("heal:" + calls.incrementAndGet())).reusable("v1");
        var initial = bundle("same source", "same source");
        var cache = new ScriptCapabilityCompiler.PlanCache(4);
        var all = new ScriptCapabilityCompiler(List.of(fixed, heal));
        var original = all.prepare(initial, initial.fingerprint(), cache);
        cache.acceptPublished(original);
        assertNotEquals(original.required(fixed), original.required(heal));

        var changedContract = fixed.reusable("v2");
        var byContract = new ScriptCapabilityCompiler(List.of(changedContract, heal))
                .prepare(initial, initial.fingerprint(), cache);
        assertNotEquals(original.required(fixed), byContract.required(changedContract));
        assertSame(original.required(heal), byContract.required(heal));

        var changedType = new ScriptCapabilityCompiler.Capability<>(DEFENSE, Integer.class,
                input -> input.result(calls.incrementAndGet())).reusable("v1");
        var byType = new ScriptCapabilityCompiler(List.of(changedType, heal))
                .prepare(initial, initial.fingerprint(), cache);
        assertEquals(4, byType.required(changedType).intValue());

        var changedKind = new ScriptCapabilityCompiler.Capability<>(WRONG_KIND, String.class,
                input -> input.result("boss:" + calls.incrementAndGet())).reusable("v1");
        var boss = build(DEFENSE, "same source", WRONG_KIND, "same source");
        var byKind = new ScriptCapabilityCompiler(List.of(fixed, changedKind))
                .prepare(boss, boss.fingerprint(), cache);
        assertEquals("boss:5", byKind.required(changedKind));

        var changedSource = bundle("updated", "same source");
        var bySource = all.prepare(changedSource, changedSource.fingerprint(), cache);
        assertEquals("fixed:6", bySource.required(fixed));
        assertSame(original.required(heal), bySource.required(heal));
    }

    @Test public void doesNotAdmitAPartialCompilationOrACompletedButUnpublishedCandidate() throws Exception {
        var firstCalls = new AtomicInteger();
        var fail = new AtomicBoolean();
        var first = new ScriptCapabilityCompiler.Capability<>(DEFENSE, String.class,
                input -> input.result("first:" + firstCalls.incrementAndGet())).reusable("v1");
        var second = new ScriptCapabilityCompiler.Capability<>(HEAL, String.class, input -> {
            if (fail.get()) throw new IOException("deliberate staged failure");
            return input.result(input.entry().source());
        }).reusable("v1");
        var all = new ScriptCapabilityCompiler(List.of(first, second));
        var cache = new ScriptCapabilityCompiler.PlanCache(4);
        var old = bundle("old first", "old second");
        var before = all.prepare(old, old.fingerprint(), cache);
        cache.acceptPublished(before);
        var next = bundle("new first", "new second");
        fail.set(true);
        assertThrows(IOException.class, () -> all.prepare(next, next.fingerprint(), cache));
        assertSame(before.required(first), all.prepare(old, old.fingerprint(), cache).required(first));
        fail.set(false);
        var discarded = all.prepare(next, next.fingerprint(), cache);
        assertEquals("first:3", discarded.required(first));
        var accepted = all.prepare(next, next.fingerprint(), cache);
        assertEquals("first:4", accepted.required(first));
        cache.acceptPublished(accepted);
        assertSame(accepted.required(first), all.prepare(next, next.fingerprint(), cache).required(first));
        // Pin remains valid; cache itself no longer retains older generation's values.
        assertEquals("first:1", before.required(first));
        assertEquals("first:5", all.prepare(old, old.fingerprint(), cache).required(first));
    }

    @Test public void obeysCapacityAndRejectsDirectCloseableResourceFromAnOptedInCompiler() throws Exception {
        var calls = new AtomicInteger();
        var first = new ScriptCapabilityCompiler.Capability<>(DEFENSE, String.class,
                input -> input.result("first:" + calls.incrementAndGet())).reusable("v1");
        var second = new ScriptCapabilityCompiler.Capability<>(HEAL, String.class,
                input -> input.result("second:" + calls.incrementAndGet())).reusable("v1");
        var cache = new ScriptCapabilityCompiler.PlanCache(1);
        var compiler = new ScriptCapabilityCompiler(List.of(first, second));
        var initial = bundle("first", "second");
        var old = compiler.prepare(initial, initial.fingerprint(), cache);
        cache.acceptPublished(old);
        var refreshed = compiler.prepare(initial, initial.fingerprint(), cache);
        assertSame(old.required(first), refreshed.required(first));
        assertNotEquals(old.required(second), refreshed.required(second));
        assertEquals(3, calls.get());
        assertThrows(IllegalArgumentException.class, () -> new ScriptCapabilityCompiler.PlanCache(0));
        assertThrows(IllegalArgumentException.class, () -> new ScriptCapabilityCompiler.PlanCache(129));

        // The fixture itself owns the resource; the compiler cannot publish it as a reusable plan.
        try (var resource = new java.io.StringReader("fixture")) {
            var unsafe = new ScriptCapabilityCompiler.Capability<>(DEFENSE, Object.class,
                    input -> input.result(resource)).reusable("v1");
            var bad = new ScriptCapabilityCompiler(List.of(unsafe, second));
            assertThrows(IOException.class, () -> bad.prepare(initial, initial.fingerprint(), cache));
        }
    }

    private ScriptBundle bundle(String defense, String heal) throws IOException {
        return build(DEFENSE, defense, HEAL, heal);
    }

    private ScriptBundle build(ScriptRegistry.Key first, String a, ScriptRegistry.Key second, String b) throws IOException {
        Path directory = temp.newFolder().toPath();
        Files.createDirectory(directory.resolve("bundles"));
        var firstSha = ScriptBundleTest.script(directory, a);
        var secondSha = ScriptBundleTest.script(directory, b);
        var entries = ScriptBundleTest.entry(first.kind().name().toLowerCase(java.util.Locale.ROOT), first.id(), firstSha)
                + "," + ScriptBundleTest.entry(second.kind().name().toLowerCase(java.util.Locale.ROOT), second.id(), secondSha);
        ScriptBundleTest.manifest(directory, entries);
        return ScriptBundle.read(directory);
    }

    private static ScriptRegistry.Key key(ScriptRegistry.Kind kind, String id) {
        return new ScriptRegistry.Key(kind, id);
    }
}
