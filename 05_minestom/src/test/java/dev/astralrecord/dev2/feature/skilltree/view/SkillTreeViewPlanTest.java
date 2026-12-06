package dev.astralrecord.dev2.feature.skilltree.view;

import com.google.gson.JsonParser;
import org.junit.Test;

import java.util.Map;

import static dev.astralrecord.dev2.feature.skilltree.view.SkillTreeViewPlan.Connection.*;
import static dev.astralrecord.dev2.feature.skilltree.view.SkillTreeViewPlan.Presentation.*;
import static org.junit.Assert.*;

public class SkillTreeViewPlanTest {
    private static final String DEFINITION = """
            {"rootNodeId":"1047","nodes":[{"nodeId":"1047","name":"メディテーション","icon":"CAMPFIRE"},
            {"nodeId":"1048","name":"次のノード","icon":"PAPER"},{"nodeId":"1049","name":"別ワールド","icon":"BOOK"}],
            "positions":[{"nodeId":"1047","world":"deployed-tree","x":2.5,"y":78,"z":-12.2},
            {"nodeId":"1048","world":"deployed-tree","x":4.5,"y":78,"z":-12.2},
            {"nodeId":"1049","world":"other-tree","x":2.5,"y":78,"z":-12.2}],"edges":["1047->1048","1047->1049"]}
            """;

    private static SkillTreeViewPlan plan() {
        return SkillTreeViewPlan.fromCanonicalDefinition("generation-a", JsonParser.parseString(DEFINITION).getAsJsonObject());
    }

    @Test
    public void usesCanonicalCoordinatesAndViewerSeparatelyFromDefinition() {
        var plan = plan();
        var first = plan.project("deployed-tree", p -> true,
                new SkillTreeViewPlan.Viewer("generation-a", Map.of("1047", SkillTreeViewPlan.Presentation.UNLOCKED,
                        "1048", AVAILABLE, "1049", AVAILABLE))).orElseThrow();
        assertEquals(2, first.nodes().size());
        assertEquals("メディテーション", first.nodes().getFirst().name());
        assertEquals("CAMPFIRE", first.nodes().getFirst().icon());
        assertEquals(new SkillTreeViewPlan.Position("deployed-tree", 2.5, 78, -12.2), first.nodes().getFirst().position());
        assertEquals(CONNECTED, first.edges().getFirst().connection());
        var second = plan.project("deployed-tree", p -> true,
                new SkillTreeViewPlan.Viewer("generation-a", Map.of("1047", INACTIVE, "1048", CONDITION_BLOCKED))).orElseThrow();
        assertEquals(LOCKED, second.edges().getFirst().connection());
        assertEquals(INACTIVE, second.nodes().getFirst().presentation());
    }

    @Test
    public void omitsInvisibleEndpointsAndSuppressesStaleGeneration() {
        var plan = plan();
        var viewer = new SkillTreeViewPlan.Viewer("generation-a", Map.of("1047", BLOCKED, "1048", AVAILABLE));
        assertEquals(1, plan.project("deployed-tree", p -> p.x() < 3, viewer).orElseThrow().nodes().size());
        assertTrue(plan.project("deployed-tree", p -> p.x() < 3, viewer).orElseThrow().edges().isEmpty());
        assertTrue(plan.project("other-tree", p -> true, viewer).orElseThrow().nodes().isEmpty());
        assertTrue(plan.project("deployed-tree", p -> true,
                new SkillTreeViewPlan.Viewer("generation-b", viewer.presentations())).isEmpty());
    }

    @Test
    public void keepsOverlappingNodesButOmitsZeroLengthGeometry() {
        var definition = JsonParser.parseString(DEFINITION.replace("\"x\":4.5", "\"x\":2.5")).getAsJsonObject();
        var viewer = new SkillTreeViewPlan.Viewer("generation-a", Map.of("1047", BLOCKED, "1048", AVAILABLE));
        var result = SkillTreeViewPlan.fromCanonicalDefinition("generation-a", definition)
                .project("deployed-tree", p -> true, viewer).orElseThrow();
        assertEquals(2, result.nodes().size());
        assertTrue(result.edges().isEmpty());
    }

    @Test
    public void rejectsBadPlacementAndDuplicateUndirectedEdge() {
        for (String invalid : new String[]{DEFINITION.replace("\"x\":2.5", "\"x\":\"2.5\""),
                DEFINITION.replace("\"1047->1049\"", "\"1048->1047\""),
                DEFINITION.replace("\"1047->1049\"", "\"1047->999\"")}) {
            assertThrows(IllegalArgumentException.class, () -> SkillTreeViewPlan.fromCanonicalDefinition("generation-a",
                    JsonParser.parseString(invalid).getAsJsonObject()));
        }
    }
}
