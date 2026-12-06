package dev.astralrecord.dev2.feature.skilltree.view;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;
import java.util.Map;
import java.util.UUID;
import static dev.astralrecord.dev2.feature.skilltree.view.SkillTreeViewPlan.Presentation.*;
import static org.junit.Assert.*;

public class SkillTreeViewEvaluationTest {
    private static final UUID ACCOUNT = UUID.fromString("7d33b1f7-a87c-4904-92ad-c2b7ed34e4db");
    private static final String GEN = "verified";
    private static final String DEFINITION = """
            {"rootNodeId":"1","nodes":[
              {"nodeId":"1","pointType":"PASSIVE_POINT","pointCost":0},
              {"nodeId":"2","pointType":"PASSIVE_POINT","pointCost":2},
              {"nodeId":"3","pointType":"PASSIVE_POINT","pointCost":1,"unlockCondition":{"classId":"swordsman","playerLevel":3}},
              {"nodeId":"4","pointType":"CLASS_POINT","pointCost":3,"unlockCondition":{"classId":"adventurer","playerLevel":2}},
              {"nodeId":"5","pointType":"CLASS_POINT","pointCost":2},
              {"nodeId":"6","pointType":"PASSIVE_POINT","pointCost":1}],
             "positions":[{"nodeId":"1"},{"nodeId":"2"},{"nodeId":"3"},{"nodeId":"4"},{"nodeId":"5"},{"nodeId":"6"}],
             "edges":["1->2","1->3","1->4","1->5","2->6"],
             "classes":{"adventurer":{},"swordsman":{"unlockClassLevel":[{"classId":"adventurer"}]},
              "mage":{"unlockClassLevel":[{"classId":"adventurer"}]}}}
            """;

    private static JsonObject definition() {
        return JsonParser.parseString(DEFINITION).getAsJsonObject();
    }
    private static SkillTreeViewEvaluation evaluator(int pp, int cp) {
        return SkillTreeViewEvaluation.fromCanonicalDefinition(GEN, definition(),
                new SkillTreeViewEvaluation.InitialPoints(pp, cp)).orElseThrow();
    }
    private static SkillTreeViewEvaluation.Progress progress(int level, int highest, String current, Map<String,Integer> classes) {
        return new SkillTreeViewEvaluation.Progress(ACCOUNT, level, highest, current, classes);
    }
    private static JsonObject state(String rows) {
        return JsonParser.parseString("""
                {"accountId":"%s","definitionGenerationId":"%s","unlockedNodes":[%s]}
                """.formatted(ACCOUNT, GEN, rows)).getAsJsonObject();
    }

    @Test
    public void onlyInitialRootIsAvailableWithVerifiedEmptyState() {
        var tree = evaluator(1, 1);
        var p = progress(3, 3, "swordsman", Map.of("swordsman", 3, "adventurer", 3));
        var states = tree.evaluate(p, state("")).orElseThrow().presentations();
        assertEquals(AVAILABLE, states.get("1"));
        assertEquals(BLOCKED, states.get("2"));
        assertEquals(BLOCKED, states.get("3"));
        assertEquals(BLOCKED, states.get("4"));
        assertEquals(BLOCKED, states.get("5"));
    }

    @Test
    public void optionalNullConditionsDoNotHideTheWholeTree() {
        var def = definition();
        var nodes = def.getAsJsonArray("nodes");
        nodes.get(0).getAsJsonObject().add("unlockCondition", com.google.gson.JsonNull.INSTANCE);
        nodes.get(1).getAsJsonObject().add("unlockCondition", JsonParser.parseString("""
                {"playerLevel":null,"classId":null}
                """));
        var points = new SkillTreeViewEvaluation.InitialPoints(3, 1);
        var tree = SkillTreeViewEvaluation.fromCanonicalDefinition(GEN, def, points).orElseThrow();
        var p = progress(1, 1, "adventurer", Map.of("adventurer", 1));
        var all = tree.evaluate(p, state("""
                {"nodeId":"1"}
                """)).orElseThrow().presentations();
        assertEquals(UNLOCKED, all.get("1"));
        assertEquals(AVAILABLE, all.get("2"));
        nodes.get(1).getAsJsonObject().add("unlockCondition", new com.google.gson.JsonArray());
        assertTrue(SkillTreeViewEvaluation.fromCanonicalDefinition(GEN, def, points).isEmpty());
    }

    @Test
    public void matchesPointsAncestryAndActiveAdjacency() {
        var tree = evaluator(1, 1);
        var p = progress(2, 4, "swordsman", Map.of("swordsman", 1, "adventurer", 2));
        var states = tree.evaluate(p, state("{\"nodeId\":\"1\"}")).orElseThrow().presentations();
        assertEquals(UNLOCKED, states.get("1"));
        assertEquals(AVAILABLE, states.get("2"));
        assertEquals(CONDITION_BLOCKED, states.get("3"));
        assertEquals(AVAILABLE, states.get("4"));
        assertEquals(AVAILABLE, states.get("5"));
        assertEquals(BLOCKED, states.get("6"));

        states = tree.evaluate(progress(1, 1, "mage", Map.of("mage", 1, "adventurer", 1)),
                state("{\"nodeId\":\"1\"},{\"nodeId\":\"2\"}")).orElseThrow().presentations();
        assertEquals(INACTIVE, states.get("2"));
        assertEquals(CONDITION_BLOCKED, states.get("3"));
        assertFalse(states.containsKey("4"));
        assertEquals(BLOCKED, states.get("5"));
        assertEquals(BLOCKED, states.get("6"));
    }

    @Test
    public void usesRecordedCpSourceAndDoesNotMakeConditionDisabledNodeActive() {
        var tree = evaluator(1, 2);
        var p = progress(2, 3, "mage", Map.of("mage", 1, "adventurer", 2, "swordsman", 1));
        var rows = "{\"nodeId\":\"1\"},{\"nodeId\":\"3\"},{\"nodeId\":\"5\",\"consumedClassId\":\"adventurer\"}";
        var states = tree.evaluate(p, state(rows)).orElseThrow().presentations();
        assertEquals(INACTIVE_CONDITION, states.get("3"));
        assertEquals(BLOCKED, states.get("4"));
        assertEquals(UNLOCKED, states.get("5"));
        assertEquals(AVAILABLE, states.get("2"));
    }

    @Test
    public void unlockRequiresActualStatusChoiceAndAffordableClassSource() {
        var source = definition();
        var node = source.getAsJsonArray("nodes").get(1).getAsJsonObject();
        node.add("statusChoice", JsonParser.parseString("""
                {"modifierType":"FLAT","value":2,"options":[{"status":"strength"},{"status":"intelligence"}]}
                """));
        var tree = SkillTreeViewEvaluation.fromCanonicalDefinition(GEN, source,
                new SkillTreeViewEvaluation.InitialPoints(1, 1)).orElseThrow();
        var p = progress(3, 3, "swordsman", Map.of("swordsman", 1, "adventurer", 2));
        var ready = state("{\"nodeId\":\"1\"}");
        assertEquals(new SkillTreeViewEvaluation.UnlockChoice("2", null, "strength"),
                tree.validateUnlock(p, ready, "2", null, "strength").orElseThrow());
        assertTrue(tree.validateUnlock(p, ready, "2", null, null).isEmpty());
        assertTrue(tree.validateUnlock(p, ready, "2", null, "fake").isEmpty());
        assertTrue(tree.validateUnlock(p, ready, "2", "adventurer", "strength").isEmpty());
        assertEquals("adventurer", tree.validateUnlock(p, ready, "4", null, null).orElseThrow().consumedClassId());
        assertTrue(tree.validateUnlock(p, ready, "4", "swordsman", null).isEmpty());
        assertTrue(tree.validateUnlock(p, ready, "5", null, null).isEmpty());
        assertTrue(tree.validateUnlock(p, ready, "5", "swordsman", null).isEmpty());
        assertEquals(java.util.List.of("strength", "intelligence"), tree.unlockOptions(p, ready, "2")
                .orElseThrow().statusChoices().stream().map(SkillTreeViewEvaluation.StatusOption::id).toList());
        assertEquals(java.util.List.of(new SkillTreeViewEvaluation.ClassOption("adventurer", 3, true),
                        new SkillTreeViewEvaluation.ClassOption("swordsman", 1, false)),
                tree.unlockOptions(p, ready, "5").orElseThrow().classChoices());
        assertEquals("adventurer", tree.validateUnlock(p, ready, "5", "adventurer", null).orElseThrow().consumedClassId());
        assertTrue(tree.validateUnlock(p, state(""), "2", null, "strength").isEmpty());
        var claimed = state("{\"nodeId\":\"1\"},{\"nodeId\":\"2\",\"selectedStatus\":\"strength\"}");
        assertTrue(tree.validateUnlock(p, claimed, "2", null, "strength").isEmpty());
    }

    @Test
    public void activeNodeStatChoicesAndFixedStatModifiersAccumulateSeparately() {
        var def = definition();
        var nodes = def.getAsJsonArray("nodes");
        nodes.get(0).getAsJsonObject().add("effects", JsonParser.parseString("""
                [{"type":"status","status":"STRENGTH","modifierType":"SCALAR","value":0.1}]
                """));
        nodes.get(1).getAsJsonObject().add("statusChoice", JsonParser.parseString("""
                {"modifierType":"FLAT","value":2,"options":[{"status":"strength"},{"status":"intelligence"}]}
                """));
        var tree = SkillTreeViewEvaluation.fromCanonicalDefinition(GEN, def,
                new SkillTreeViewEvaluation.InitialPoints(1, 1)).orElseThrow();
        var selected = state("{\"nodeId\":\"1\"},{\"nodeId\":\"2\",\"selectedStatus\":\"strength\"}");
        var full = progress(3, 3, "swordsman", Map.of("swordsman", 1));
        var lowered = progress(1, 1, "swordsman", Map.of("swordsman", 1));
        assertEquals(3, tree.earnedModifiers(full, selected).orElseThrow().get("STRENGTH").bonus(10), 0);
        var effect=tree.evaluate(full,selected).orElseThrow().selectedEffects().get("2");
        assertEquals("STRENGTH",effect.status());
        assertEquals(2,effect.modifier().flat(),0);
        assertEquals(1, tree.earnedModifiers(lowered, selected).orElseThrow().get("STRENGTH").bonus(10), 0);
        selected.getAsJsonArray("unlockedNodes").get(1).getAsJsonObject().addProperty("selectedStatus", "fake");
        assertTrue(tree.earnedModifiers(full, selected).isEmpty());
        assertTrue(tree.evaluate(full,selected).orElseThrow().selectedEffects().isEmpty());
    }

    @Test
    public void hidesUnknownGenerationOwnershipOrMalformedStoredState() {
        var tree = evaluator(1, 1);
        var p = progress(2, 4, "swordsman", Map.of("swordsman", 1, "adventurer", 2));
        assertTrue(tree.evaluate(p, null).isEmpty());
        var wrong = state("");
        wrong.addProperty("definitionGenerationId", "different");
        assertTrue(tree.evaluate(p, wrong).isEmpty());
        wrong = state("");
        wrong.addProperty("accountId", UUID.randomUUID().toString());
        assertTrue(tree.evaluate(p, wrong).isEmpty());
        assertTrue(tree.evaluate(p, state("{\"nodeId\":\"1\"},{\"nodeId\":\"5\"}")).isEmpty());
        assertTrue(tree.evaluate(p, state("{\"nodeId\":\"1\"},{\"nodeId\":\"6\"}")).isEmpty());
        assertTrue(tree.evaluate(p, state("{\"nodeId\":\"1\"},{\"nodeId\":\"50\"}")).isEmpty());
        assertTrue(tree.evaluate(progress(2, 4, "swordsman", Map.of("adventurer", 2)), state("")).isEmpty());
    }

    @Test public void relockChecksEveryRetainedNodeAndDoesNotMutateTheState() {
        var tree = evaluator(10,10);
        var p = progress(10,10,"swordsman",Map.of("adventurer",10,"swordsman",10));
        var retained = state("""
                {"nodeId":"1"},{"nodeId":"2"},{"nodeId":"6"}
                """);
        var original = retained.deepCopy();
        assertEquals(SkillTreeViewEvaluation.RelockCheck.WOULD_DISCONNECT,tree.inspectRelock(p,retained,"2").orElseThrow());
        assertEquals(SkillTreeViewEvaluation.RelockCheck.WOULD_DISCONNECT,tree.inspectRelock(p,retained,"1").orElseThrow());
        assertEquals(SkillTreeViewEvaluation.RelockCheck.ALLOWED,tree.inspectRelock(p,retained,"6").orElseThrow());
        assertEquals(SkillTreeViewEvaluation.RelockCheck.LOCKED_ALREADY,tree.inspectRelock(p,retained,"3").orElseThrow());
        assertEquals(original,retained);
        var solo = state("""
                {"nodeId":"1"}
                """);
        assertEquals(SkillTreeViewEvaluation.RelockCheck.ALLOWED,tree.inspectRelock(p,solo,"1").orElseThrow());
    }

    @Test public void alternatePathPermitsRelockButNeverBypassesLostConditionsOrStaleMasters() {
        var graph = definition();
        graph.getAsJsonArray("edges").add("1->6");
        var tree = SkillTreeViewEvaluation.fromCanonicalDefinition(GEN,graph,
                new SkillTreeViewEvaluation.InitialPoints(10,10)).orElseThrow();
        var p = progress(10,10,"mage",Map.of("adventurer",10,"mage",10));
        var retained = state("""
                {"nodeId":"1"},{"nodeId":"2"},{"nodeId":"3"},{"nodeId":"6"}
                """);
        assertEquals(SkillTreeViewEvaluation.RelockCheck.ALLOWED,tree.inspectRelock(p,retained,"2").orElseThrow());
        assertEquals(SkillTreeViewEvaluation.RelockCheck.CONDITION_NOT_MET,tree.inspectRelock(p,retained,"3").orElseThrow());
        retained.addProperty("definitionGenerationId","different");
        assertTrue(tree.inspectRelock(p,retained,"2").isEmpty());
    }

    @Test public void passiveRelockDraftPinsTheVersionAndPreservesOtherRowsAndTheSource() {
        var canonical = definition();
        canonical.addProperty("relockGoldCost",123);
        var tree = SkillTreeViewEvaluation.fromCanonicalDefinition(GEN,canonical,
                new SkillTreeViewEvaluation.InitialPoints(10,10)).orElseThrow();
        var p = progress(10,10,"swordsman",Map.of("adventurer",10,"swordsman",10));
        var retained = state("""
                {"nodeId":"1"},{"nodeId":"2"},{"nodeId":"5","consumedClassId":"swordsman"}
                """);
        retained.addProperty("version", 4);
        var before = retained.deepCopy();
        var result = tree.draftRelockWithoutLearnedSkill(p,retained,"2").orElseThrow();
        assertEquals(4,result.expectedVersion());
        assertEquals(123,result.goldCost());
        assertTrue(evaluator(10,10).draftRelockWithoutLearnedSkill(p,retained,"2").isEmpty());
        assertEquals("2",result.nodeId());
        assertEquals(2,result.remaining().size());
        assertEquals("swordsman",result.remaining().get(1).getAsJsonObject().get("consumedClassId").getAsString());
        result.remaining().remove(0);
        assertEquals(2,result.remaining().size());
        assertEquals(before,retained);
        assertTrue(tree.draftRelockWithoutLearnedSkill(p,retained,"1").isEmpty());
        retained.addProperty("version", 4.5);
        assertTrue(tree.draftRelockWithoutLearnedSkill(p,retained,"2").isEmpty());
    }
}
