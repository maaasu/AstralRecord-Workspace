package dev.astralrecord.dev2.feature.skilltree.view;

import com.google.gson.JsonParser;
import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static dev.astralrecord.dev2.feature.skilltree.view.SkillTreeViewPlan.Presentation.*;
import static org.junit.Assert.*;

public class SkillTreeViewRendererTest {
    private static final String GENERATION = "generation-a";
    private static SkillTreeViewPlan plan(String generation, double x) {
        var json = """
                {"rootNodeId":"1","nodes":[{"nodeId":"1","name":"起点","icon":"BOOK"},
                {"nodeId":"2","name":"能力","icon":"PAPER"}],
                "positions":[{"nodeId":"1","world":"tree","x":0,"y":78,"z":-12},
                {"nodeId":"2","world":"tree","x":%s,"y":78,"z":-12}],"edges":["1->2"]}
                """.formatted(x);
        return SkillTreeViewPlan.fromCanonicalDefinition(generation, JsonParser.parseString(json).getAsJsonObject());
    }

    private static SkillTreeViewPlan.Viewer viewer(String generation, SkillTreeViewPlan.Presentation second) {
        return new SkillTreeViewPlan.Viewer(generation, Map.of("1", UNLOCKED, "2", second));
    }

    @Test
    public void onlySendsChangesOnMovementAndStateChangeThenRemovesOnExit() {
        var renderer = new SkillTreeViewRenderer();
        var session = renderer.enter(UUID.randomUUID()).session();
        var scope = new SkillTreeViewRenderer.Scope(UUID.randomUUID(), "tree");
        var plan = plan(GENERATION, 3);
        var blocked = viewer(GENERATION, BLOCKED);
        var unlocked = viewer(GENERATION, UNLOCKED);
        var open = renderer.refresh(session, 1, scope, plan, p -> true, blocked).orElseThrow();
        assertEquals(List.of(SkillTreeViewRenderer.PutNode.class, SkillTreeViewRenderer.PutNode.class,
                SkillTreeViewRenderer.PutEdge.class), open.changes().stream().map(Object::getClass).toList());
        assertTrue(renderer.refresh(session, 2, scope, plan, p -> true, blocked).orElseThrow().changes().isEmpty());
        var state = renderer.refresh(session, 3, scope, plan, p -> true, unlocked).orElseThrow();
        assertEquals(List.of(SkillTreeViewRenderer.PutNode.class, SkillTreeViewRenderer.PutEdge.class),
                state.changes().stream().map(Object::getClass).toList());
        var moved = renderer.refresh(session, 4, scope, plan, p -> p.x() < 3, unlocked).orElseThrow();
        assertEquals(List.of(new SkillTreeViewRenderer.RemoveEdge("1", "2"), new SkillTreeViewRenderer.RemoveNode("2")),
                moved.changes());
        var close = renderer.leave(session).orElseThrow();
        assertTrue(close.terminal());
        assertEquals(List.of(new SkillTreeViewRenderer.RemoveNode("1")), close.changes());
        assertTrue(renderer.refresh(session, 5, scope, plan, p -> true, unlocked).isEmpty());
    }

    @Test
    public void newInstanceOrGenerationClearsBeforeRebuilding() {
        var renderer = new SkillTreeViewRenderer();
        var session = renderer.enter(UUID.randomUUID()).session();
        var oldScope = new SkillTreeViewRenderer.Scope(UUID.randomUUID(), "tree");
        var scope = new SkillTreeViewRenderer.Scope(UUID.randomUUID(), "tree");
        var plan = plan(GENERATION, 3);
        var blocked = viewer(GENERATION, BLOCKED);
        renderer.refresh(session, 1, oldScope, plan, p -> true, blocked);
        var nextScope = renderer.refresh(session, 2, scope, plan, p -> true, blocked).orElseThrow();
        assertEquals(6, nextScope.changes().size());
        assertEquals(new SkillTreeViewRenderer.RemoveEdge("1", "2"), nextScope.changes().getFirst());
        var nextGeneration = renderer.refresh(session, 3, scope, plan("generation-b", 3), p -> true,
                viewer("generation-b", BLOCKED)).orElseThrow();
        assertEquals(6, nextGeneration.changes().size());
        var stale = renderer.refresh(session, 4, scope, plan("generation-b", 3), p -> true, blocked).orElseThrow();
        assertEquals(3, stale.changes().size());
        assertTrue(stale.changes().stream().noneMatch(SkillTreeViewRenderer.PutNode.class::isInstance));
        assertTrue(renderer.hide(session, 5).orElseThrow().changes().isEmpty());
    }

    @Test
    public void reconnectIsolationAndLateRefreshCannotRestoreRetiredVisuals() {
        var renderer = new SkillTreeViewRenderer();
        var owner = UUID.randomUUID();
        var old = renderer.enter(owner).session();
        var other = renderer.enter(UUID.randomUUID()).session();
        var scope = new SkillTreeViewRenderer.Scope(UUID.randomUUID(), "tree");
        var plan = plan(GENERATION, 3);
        var blocked = viewer(GENERATION, BLOCKED);
        renderer.refresh(old, 1, scope, plan, p -> true, blocked);
        renderer.refresh(other, 1, scope, plan, p -> true, blocked);
        var replaced = renderer.enter(owner);
        var next = replaced.session();
        assertSame(old, replaced.retired().orElseThrow().session());
        assertEquals(3, replaced.retired().orElseThrow().changes().size());
        assertTrue(renderer.leave(old).isEmpty());
        assertTrue(renderer.refresh(old, 100, scope, plan, p -> true, blocked).isEmpty());
        assertTrue(renderer.refresh(other, 2, scope, plan, p -> true, blocked).orElseThrow().changes().isEmpty());
        assertEquals(3, renderer.refresh(next, 1, scope, plan, p -> true, blocked).orElseThrow().changes().size());
        assertTrue(renderer.refresh(next, 1, scope, plan, p -> false, blocked).isEmpty());
        var oldRefresh = renderer.refresh(next, 2, scope, plan, p -> {
            renderer.hide(next, 3);
            return true;
        }, blocked);
        assertTrue(oldRefresh.isEmpty());
        assertTrue(renderer.leave(next).orElseThrow().changes().isEmpty());
    }

    @Test public void movingExistingNodeRetiresItsOldInteractionBeforeRecreatingIt() {
        var renderer = new SkillTreeViewRenderer();
        var session = renderer.enter(UUID.randomUUID()).session();
        var scope = new SkillTreeViewRenderer.Scope(UUID.randomUUID(),"tree");
        var shown = viewer(GENERATION, AVAILABLE);
        renderer.refresh(session,1,scope,plan(GENERATION,3),p -> true,shown).orElseThrow();
        var result = renderer.refresh(session,2,scope,plan(GENERATION,5),p -> true,shown).orElseThrow();
        assertEquals(new SkillTreeViewRenderer.RemoveNode("2"),result.changes().get(0));
        var created = (SkillTreeViewRenderer.PutNode) result.changes().get(1);
        assertEquals("2",created.node().id());
        assertEquals(5,created.node().position().x(),0);
        assertTrue(result.changes().get(2) instanceof SkillTreeViewRenderer.PutEdge);
    }
}
