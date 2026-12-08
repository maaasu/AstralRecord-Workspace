package dev.astralrecord.dev2.feature.scripting;

import static org.junit.Assert.*;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;

public final class ActiveProgramsTest {
    private static final String HEAL = "wizard_self_heal";
    private static final String SECOND_MANAGED = "some_pending_script";
    private static final String DIGEST = "a".repeat(64);
    private static final Set<String> MANAGED = Set.of(HEAL, SECOND_MANAGED);

    private record Invocation(SkillDefinition definition, SkillDefinition.Resolved resolved) {}
    private record Result(String skill, String cooldownKey, String sound, double amount, long cooldown,
                          Map<SkillDefinition.Resource, Double> costs) {}

    @Test public void sharedImplementationKeepsEachDefinitionAndItsResolvedOptions() throws Exception {
        var master = master(20);
        var calls = new AtomicInteger();
        var program = new ActivePrograms.Program<Invocation, Result>(master, "one", HEAL, DIGEST, invocation -> {
            calls.incrementAndGet();
            var definition = invocation.definition();
            var resolved = invocation.resolved();
            return new Result(definition.id(), definition.cooldownId(), definition.sound(),
                    resolved.params().get("healPercent").getAsDouble(),
                    resolved.cooldownTicks(), resolved.costs());
        });
        var snapshot = new ActivePrograms.Snapshot<>(master, "one", MANAGED,
                Map.of(HEAL, DIGEST), Map.of(HEAL, program));
        var catalog = new ActivePrograms<>(MANAGED, ignored -> snapshot);
        var low = invoke(master, "minor_restore");
        var high = invoke(master, "greater_restore");
        var preview = catalog.resolve(master, low.definition().implementationId());
        assertEquals(ActivePrograms.Route.SCRIPTED, preview.route());
        assertEquals(0, calls.get());
        var cast = catalog.resolve(master, high.definition().implementationId());
        assertSame(preview, cast); // 一つの実装共有でも、効果関数には各定義の個別値を渡す。
        assertSame(program, cast.requireProgram());
        var lower = preview.requireProgram().handler().execute(low);
        var upper = cast.requireProgram().handler().execute(high);
        assertEquals(new Result("minor_restore", "minor_restore", "minecraft:low", 20d, 20,
                Map.of(SkillDefinition.Resource.MANA, 2d)), lower);
        assertEquals(new Result("greater_restore", "shared_greater", "minecraft:high", 40d, 80,
                Map.of(SkillDefinition.Resource.MANA, 8d)), upper);
        assertEquals(2, calls.get());
    }

    @Test public void oldAdmittedProgramRemainsCallableAfterPublishingAnotherMaster() throws Exception {
        var before = master(20);
        var after = master(30);
        var current = new AtomicReference<>(snapshot(before, "one", "old"));
        var catalog = new ActivePrograms<>(MANAGED, ignored -> current.get());
        var pinned = catalog.resolve(before, HEAL).requireProgram();
        current.set(snapshot(after, "two", "new"));
        assertEquals(ActivePrograms.Route.UNAVAILABLE, catalog.resolve(before, HEAL).route());
        assertEquals("old", pinned.handler().execute("before"));
        var accepted = catalog.resolve(after, HEAL).requireProgram();
        assertSame(after, accepted.master());
        assertEquals("two", accepted.generation());
        assertEquals("new", accepted.handler().execute("after"));
    }

    @Test public void managedMissingNeverMeansLegacyAndUnmanagedDoesNotConsultTheProvider() throws Exception {
        var master = master(20);
        var reads = new AtomicInteger();
        var current = new AtomicReference<ActivePrograms.Snapshot<String, String>>();
        var catalog = new ActivePrograms<>(MANAGED, ignored -> {
            reads.incrementAndGet();
            return current.get();
        });
        assertEquals(ActivePrograms.Route.LEGACY, catalog.resolve(master, "paper_only").route());
        assertEquals(ActivePrograms.Route.UNAVAILABLE, catalog.resolve(master, "").route());
        assertEquals(0, reads.get());
        assertEquals(ActivePrograms.Route.UNAVAILABLE, catalog.resolve(master, HEAL).route());
        current.set(snapshot(master, "one", "present"));
        var disabled = catalog.resolve(master, SECOND_MANAGED);
        assertEquals(ActivePrograms.Route.UNAVAILABLE, disabled.route());
        assertThrows(IllegalStateException.class, disabled::requireProgram);
        assertEquals(ActivePrograms.Route.SCRIPTED, catalog.resolve(master, HEAL).route());
    }

    @Test public void sourceMasterGenerationAndImplementationMustAllMatch() throws Exception {
        var original = master(20);
        var other = master(20);
        var ok = new ActivePrograms.Program<String, String>(original, "one", HEAL, DIGEST, ignored -> "ok");
        var wrong = List.of(
                new ActivePrograms.Program<String, String>(other, "one", HEAL, DIGEST, ignored -> "wrong"),
                new ActivePrograms.Program<String, String>(original, "two", HEAL, DIGEST, ignored -> "wrong"),
                new ActivePrograms.Program<String, String>(original, "one", SECOND_MANAGED, DIGEST, ignored -> "wrong"),
                new ActivePrograms.Program<String, String>(original, "one", HEAL, "b".repeat(64), ignored -> "wrong"));
        for (var program : wrong) {
            assertThrows(IllegalArgumentException.class, () -> new ActivePrograms.Snapshot<>(
                    original, "one", MANAGED, Map.of(HEAL, DIGEST), Map.of(HEAL, program)));
        }
        assertThrows(IllegalArgumentException.class, () -> new ActivePrograms.Snapshot<>(
                original, "one", MANAGED, Map.of(HEAL, DIGEST, SECOND_MANAGED, DIGEST), Map.of(HEAL, ok)));
        assertThrows(IllegalArgumentException.class, () -> new ActivePrograms.Snapshot<>(
                original, "one", Set.of(SECOND_MANAGED), Map.of(HEAL, DIGEST), Map.of(HEAL, ok)));
    }

    @Test public void mutableAssemblyInputsCannotChangeAlreadyPublishedRoute() throws Exception {
        var master = master(20);
        var configured = new HashSet<>(MANAGED);
        var programs = new HashMap<String, ActivePrograms.Program<String, String>>();
        var source = new HashMap<>(Map.of(HEAL, DIGEST));
        programs.put(HEAL, new ActivePrograms.Program<>(master, "one", HEAL, DIGEST, ignored -> "ok"));
        var snapshot = new ActivePrograms.Snapshot<>(master, "one", configured, source, programs);
        var catalog = new ActivePrograms<>(configured, ignored -> snapshot);
        programs.clear();
        source.clear();
        configured.clear();
        assertEquals(ActivePrograms.Route.SCRIPTED, catalog.resolve(master, HEAL).route());
        assertEquals(ActivePrograms.Route.UNAVAILABLE, catalog.resolve(master, SECOND_MANAGED).route());
    }

    @Test public void dynamicDeclarationWaitsForApprovedSameMasterAndCapturedRouteDoesNotReread() throws Exception {
        var master = master(20);
        var other = master(20);
        String dynamic = "new_restore";
        var approved = new AtomicReference<ActivePrograms.Snapshot<String, String>>();
        var reads = new AtomicInteger();
        var routes = new ActivePrograms<>(MANAGED, requested -> {
            reads.incrementAndGet();
            return approved.get();
        }, requested -> new ActivePrograms.Declarations(requested, Set.of(dynamic), Set.of()));

        assertEquals(ActivePrograms.Route.UNAVAILABLE, routes.resolve(master, dynamic).route());
        assertEquals(ActivePrograms.Route.UNAVAILABLE, routes.resolveCaptured(master, dynamic, null).route());
        approved.set(dynamicSnapshot(other, dynamic, "other"));
        assertEquals(ActivePrograms.Route.UNAVAILABLE, routes.resolve(master, dynamic).route());
        assertEquals(ActivePrograms.Route.UNAVAILABLE, routes.resolveCaptured(master, dynamic, approved.get()).route());

        var exact = dynamicSnapshot(master, dynamic, "exact");
        approved.set(exact);
        var preview = routes.resolve(master, dynamic);
        assertEquals(ActivePrograms.Route.SCRIPTED, preview.route());
        int beforeCapture = reads.get();
        approved.set(null);
        var cast = routes.resolveCaptured(master, dynamic, exact);
        assertSame(preview, cast);
        assertSame(master, cast.requireProgram().master());
        assertEquals("exact", cast.requireProgram().handler().execute("invoke"));
        assertEquals(beforeCapture, reads.get());
        assertEquals(ActivePrograms.Route.UNAVAILABLE, routes.resolve(master, dynamic).route());
    }

    @Test public void invalidDeclarationAndStaleUndeclaredScriptCannotFallBackToLegacy() throws Exception {
        var master = master(20);
        var other = master(30);
        String dynamic = "new_restore";
        var provenOther = dynamicSnapshot(other, dynamic, "other");
        var declarations = new AtomicReference<>(new ActivePrograms.Declarations(master, Set.of(), Set.of(dynamic)));
        var approved = new AtomicReference<>(dynamicSnapshot(master, dynamic, "not eligible"));
        var routes = new ActivePrograms<>(MANAGED, ignored -> approved.get(), ignored -> declarations.get());

        assertEquals(ActivePrograms.Route.UNAVAILABLE, routes.resolve(master, dynamic).route());
        assertEquals(ActivePrograms.Route.UNAVAILABLE, routes.resolveCaptured(master, dynamic, approved.get()).route());
        assertEquals(ActivePrograms.Route.LEGACY, routes.resolve(master, "paper_only").route());
        assertEquals(ActivePrograms.Route.LEGACY, routes.resolveCaptured(master, "paper_only", null).route());

        declarations.set(new ActivePrograms.Declarations(master, Set.of(), Set.of()));
        approved.set(provenOther);
        assertEquals(ActivePrograms.Route.UNAVAILABLE, routes.resolve(master, dynamic).route());
        assertEquals(ActivePrograms.Route.UNAVAILABLE, routes.resolveCaptured(master, dynamic, provenOther).route());
        approved.set(null);
        assertEquals(ActivePrograms.Route.LEGACY, routes.resolve(master, "paper_only").route());
    }

    @Test public void missingOrWrongDeclarationIndexFailsClosedButDoesNotChangeFixedPrograms() throws Exception {
        var master = master(20);
        var other = master(30);
        var fixed = snapshot(master, "fixed", "kept");
        var declarations = new AtomicReference<ActivePrograms.Declarations>();
        var routes = new ActivePrograms<>(MANAGED, ignored -> fixed, ignored -> declarations.get());

        assertEquals(ActivePrograms.Route.UNAVAILABLE, routes.resolve(master, "unknown_until_indexed").route());
        assertEquals("kept", routes.resolve(master, HEAL).requireProgram().handler().execute("cast"));
        assertEquals(ActivePrograms.Route.UNAVAILABLE, routes.resolve(master, SECOND_MANAGED).route());
        declarations.set(new ActivePrograms.Declarations(other, Set.of(), Set.of()));
        assertEquals(ActivePrograms.Route.UNAVAILABLE, routes.resolve(master, "unknown_until_indexed").route());
        assertEquals(ActivePrograms.Route.UNAVAILABLE, routes.resolveCaptured(master, "unknown_until_indexed", fixed).route());
        declarations.set(new ActivePrograms.Declarations(master, Set.of(), Set.of()));
        assertEquals(ActivePrograms.Route.LEGACY, routes.resolve(master, "unknown_until_indexed").route());
        assertEquals(ActivePrograms.Route.SCRIPTED, routes.resolve(master, HEAL).route());
    }

    private static ActivePrograms.Snapshot<String, String> dynamicSnapshot(MasterData.Snapshot master,
            String implementation, String result) {
        var value = new ActivePrograms.Program<String, String>(master, "external", implementation, DIGEST, ignored -> result);
        return new ActivePrograms.Snapshot<>(master, "external", Set.of(implementation),
                Map.of(implementation, DIGEST), Map.of(implementation, value));
    }

    private static ActivePrograms.Snapshot<String, String> snapshot(MasterData.Snapshot master, String version, String result) {
        var value = new ActivePrograms.Program<String, String>(master, version, HEAL, DIGEST, ignored -> result);
        return new ActivePrograms.Snapshot<>(master, version, MANAGED, Map.of(HEAL, DIGEST), Map.of(HEAL, value));
    }

    private static Invocation invoke(MasterData.Snapshot master, String id) {
        var definition = new SkillDefinition(master.skill(id));
        var learned = new CharacterState.Skill(id, 1, UUID.randomUUID(), 1, List.of());
        return new Invocation(definition, definition.resolve(learned, master::item));
    }

    private static MasterData.Snapshot master(int amount) throws Exception {
        var revision = UUID.randomUUID();
        return new MasterData(path -> masterJson(path, revision, amount)).refresh();
    }

    private static JsonElement masterJson(String path, UUID revision, int amount) {
        if (path.equals("master-data/health")) return JsonParser.parseString("""
                {"lastSeedRunId":"%s","lastSeedRunStatus":"SUCCEEDED","lastSucceededAt":"2026-12-07T00:00:00Z"}
                """.formatted(revision));
        if (path.startsWith("Class/details?")) return JsonParser.parseString("""
                {"generation":"fixture","total":1,"items":[{"master":{"schemaVersion":1,"id":"wizard",
                  "usableSkills":["minor_restore","greater_restore"]}}]}
                """);
        if (path.startsWith("Skill/details?")) return JsonParser.parseString("""
                {"generation":"fixture","total":2,"items":[
                 {"master":{"schemaVersion":1,"id":"minor_restore","implementationId":"wizard_self_heal",
                    "resourceCost":2,"cooldownTicks":20,"onCast":{"sound":"minecraft:low"},"params":{"healPercent":%d}}},
                 {"master":{"schemaVersion":1,"id":"greater_restore","implementationId":"wizard_self_heal",
                    "resourceCost":8,"cooldownId":"shared_greater","cooldownTicks":80,
                    "onCast":{"sound":"minecraft:high"},"params":{"healPercent":%d}}}]}
                """.formatted(amount, amount * 2));
        if (path.startsWith("Item/details?")) return JsonParser.parseString("""
                {"generation":"fixture","total":0,"items":[]}
                """);
        if (path.equals("Mob?category=NPC")) return JsonParser.parseString("[]");
        if (path.equals("master-data/runtime-filebase")) return JsonParser.parseString("{\"schemaVersion\":1,\"files\":[]}");
        throw new AssertionError(path);
    }
}
