package dev.astralrecord.dev2.feature.scripting;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.graalvm.polyglot.Engine;
import org.junit.Test;

public final class ShieldActivationProgramTest {
    private static final GraalScriptRuntime.Limits LIMITS = new GraalScriptRuntime.Limits(
            2, Duration.ofSeconds(20), Duration.ofSeconds(5), 100_000, 2048, 2048);
    private static final String DECLARATION = """
            {"schemaVersion":1,"id":"swordsman_shield_activate","phase":"normalShieldMaximum",
             "targetStat":"MAX_SHIELD","operation":"eligibleNonnegativeOrZero"}
            """;

    @Test public void compiledTypeScriptAndActualLegacyCapAgreeAfterTheRuntimeHasClosed() throws Exception {
        // Exact fixture 340531c57, transpiled by esbuild 0.28.2 (ts/es2022/iife/globalName fixture/minify).
        // Its test-only wrapper exposes the fixture's declaration as the sole preparation hook.
        String source;
        try (var resource = ShieldActivationProgramTest.class.getResourceAsStream("shield-activation-fixture.esbuild.js")) {
            assertNotNull(resource);
            source = new String(resource.readAllBytes(), StandardCharsets.UTF_8);
        }
        var bundle = bundle(ScriptBundle.Kind.SKILL, ShieldActivationLoader.KEY.id(), source);
        var allocated = new ArrayList<GraalScriptRuntime>();
        ShieldActivationProgram program;
        try (var engine = Engine.create("js")) {
            var capability = new ShieldActivationLoader(engine, LIMITS, allocated::add).capability();
            var compiler = new ScriptCapabilityCompiler(List.of(capability));
            assertThrows(IOException.class, () -> compiler.prepare(bundle, "0".repeat(64)));
            assertTrue(allocated.isEmpty());
            program = compiler.prepare(bundle, bundle.fingerprint()).required(capability);
            assertClosedAfterOneCall(allocated);
        }

        // This is the old game's actual refill method, whose ordinary cap uses the same eligibility gate.
        // The eligibility boolean is a host decision (unbound/learned-and-usable vs absent/too low).
        for (boolean eligible : new boolean[] {false, true}) {
            for (Double cap : new Double[] {null, -12.5d, -0d, 0d, Double.MIN_VALUE, 0.25d, 37.5d, Double.MAX_VALUE}) {
                var casting = new SkillCasting();
                Map<String, Double> stats = cap == null ? Map.of() : Map.of("MAX_SHIELD", cap);
                casting.refillAfterLevelUp(stats, eligible);
                double proposed = program.normalMaximum(eligible, stats.getOrDefault("MAX_SHIELD", 0d));
                assertEquals(Double.doubleToRawLongBits(casting.currentShield()), Double.doubleToRawLongBits(proposed));
            }
        }
        // Continue repeated Java evaluation with no engine alive and no additional guest calls.
        double total = 0d;
        for (int i = 0; i < 10_000; i++) total += program.normalMaximum((i & 1) == 0, 37.5d);
        assertEquals(187_500d, total, 0d);
        assertClosedAfterOneCall(allocated);
    }

    @Test public void rejectsNonfiniteHostCapsForEitherDecision() throws Exception {
        var program = ShieldActivationProgram.parse(DECLARATION);
        for (boolean eligible : new boolean[] {false, true}) {
            for (double cap : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY})
                assertThrows(IllegalArgumentException.class, () -> program.normalMaximum(eligible, cap));
        }
    }

    @Test public void rejectsDomainExpansionAndMalformedOrRepeatedFields() {
        for (String invalid : List.of(
                DECLARATION.replace("\"schemaVersion\":1", "\"schemaVersion\":2"),
                DECLARATION.replace("\"schemaVersion\":1", "\"schemaVersion\":\"1\""),
                DECLARATION.replace("\"id\":\"swordsman_shield_activate\"", "\"id\":\"other\""),
                DECLARATION.replace("normalShieldMaximum", "incomingDefenseBeforeModifiers"),
                DECLARATION.replace("MAX_SHIELD", "TEMP_SHIELD"),
                DECLARATION.replace("eligibleNonnegativeOrZero", "refillEntity"),
                DECLARATION.replace("\"MAX_SHIELD\"", "123"),
                DECLARATION.replace("\"MAX_SHIELD\"", "1e400"),
                DECLARATION.replace("\"MAX_SHIELD\"", "NaN"),
                DECLARATION.replace("\"id\":\"swordsman_shield_activate\",", ""),
                DECLARATION.replace("{", "{\"bindRequired\":true,"),
                DECLARATION.replace("{", "{\"schemaVersion\":1,"),
                DECLARATION.replace("{", "{\"targetStat\":\"MAX_SHIELD\","),
                DECLARATION + "true", "[]", " ".repeat(513))) {
            assertThrows(invalid, IOException.class, () -> ShieldActivationProgram.parse(invalid));
        }
    }

    @Test public void rejectedScriptDeclarationAlsoStopsThePreparationWorker() throws Exception {
        var allocated = new ArrayList<GraalScriptRuntime>();
        try (var engine = Engine.create("js")) {
            String id = ShieldActivationLoader.KEY.id();
            var capability = new ShieldActivationLoader(engine, LIMITS, allocated::add).capability();
            var compiler = new ScriptCapabilityCompiler(List.of(capability));
            var wrongDescriptor = "({id: '" + id + "', compileShieldActivation: () => ("
                    + DECLARATION.replace("MAX_SHIELD", "TEMP_SHIELD") + ")})";
            var wrongDeclaration = bundle(ScriptBundle.Kind.SKILL, id, wrongDescriptor);
            var wrongKind = bundle(ScriptBundle.Kind.MOB, id, wrongDescriptor);
            assertThrows(IOException.class, () -> compiler.prepare(wrongKind, wrongKind.fingerprint()));
            assertTrue(allocated.isEmpty());
            assertThrows(IOException.class, () -> compiler.prepare(wrongDeclaration, wrongDeclaration.fingerprint()));
            assertClosedAfterOneCall(allocated);
        }
    }

    private static void assertClosedAfterOneCall(List<GraalScriptRuntime> allocated) {
        assertEquals(1, allocated.size());
        var runtime = allocated.getFirst();
        assertTrue(runtime.termination().toCompletableFuture().isDone());
        assertTrue(runtime.state().closed());
        assertEquals(0, runtime.state().active());
        assertEquals(1, runtime.state().successfulCalls());
    }

    private static ScriptBundle bundle(ScriptBundle.Kind kind, String id, String source) {
        String digest = ScriptBundle.sha256(source.getBytes(StandardCharsets.UTF_8));
        return new ScriptBundle("a".repeat(64), List.of(new ScriptBundle.Entry(kind, id, digest, source)));
    }
}
