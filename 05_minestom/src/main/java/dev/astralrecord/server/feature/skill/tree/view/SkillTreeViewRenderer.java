package dev.astralrecord.server.feature.skill.tree.view;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Per-viewer render reconciliation. A transport applies accepted updates in order, only to the
 * update's session, and treats a terminal update as retiring that session. No world entities,
 * packets, account state, or stored points are owned here.
 */
public final class SkillTreeViewRenderer {
    /** Distinguish parallel instances of the same canonical world. */
    public record Scope(UUID instanceId, String canonicalWorld) {
        public Scope {
            Objects.requireNonNull(instanceId);
            if (canonicalWorld == null || canonicalWorld.isBlank()) throw new IllegalArgumentException("world is required");
        }
    }

    /** Opaque identity for an open view; a reconnect always gets a different identity. */
    public static final class Session {
        private final UUID viewerId;
        private Session(UUID viewerId) { this.viewerId = viewerId; }
        public UUID viewerId() { return viewerId; }
    }

    public sealed interface Change permits RemoveEdge, RemoveNode, PutNode, PutEdge {}
    public record RemoveEdge(String sourceId, String targetId) implements Change {}
    public record RemoveNode(String id) implements Change {}
    /** Create or update the visual without replacing its identity. */
    public record PutNode(SkillTreeViewPlan.Node node) implements Change {}
    public record PutEdge(SkillTreeViewPlan.Edge edge) implements Change {}
    public record Update(Session session, long revision, boolean terminal, List<Change> changes) {
        public Update {
            changes = List.copyOf(changes);
        }
    }
    public record Registration(Session session, Optional<Update> retired) {}

    private record EdgeKey(String source, String target) {
        EdgeKey(SkillTreeViewPlan.Edge edge) { this(edge.sourceId(), edge.targetId()); }
    }

    private static final SkillTreeViewPlan.View EMPTY = new SkillTreeViewPlan.View(List.of(), List.of());
    private static final class State {
        private final Session session;
        private long revision = -1;
        private Scope scope;
        private String generation;
        private SkillTreeViewPlan.View view = EMPTY;
        State(Session session) { this.session = session; }
    }
    private final Map<UUID, State> viewers = new HashMap<>();

    /** Replacing an abandoned registration returns cleanup addressed to the old session only. */
    public synchronized Registration enter(UUID viewerId) {
        Objects.requireNonNull(viewerId);
        var session = new Session(viewerId);
        var previous = viewers.put(viewerId, new State(session));
        return new Registration(session, Optional.ofNullable(previous).map(SkillTreeViewRenderer::retire));
    }

    /**
     * Reconcile the given viewer's authenticated, evaluated presentation and transport visibility.
     * Revisions are nonnegative, increase at request creation, and are local to a session.
     */
    public Optional<Update> refresh(Session session, long revision, Scope scope, SkillTreeViewPlan plan,
                                    Predicate<SkillTreeViewPlan.Position> withinView, SkillTreeViewPlan.Viewer viewer) {
        Objects.requireNonNull(scope);
        Objects.requireNonNull(plan);
        Objects.requireNonNull(viewer);
        synchronized (this) {
            if (current(session, revision) == null) return Optional.empty();
        }
        // The caller's visibility predicate is not executed under the renderer's monitor.
        var view = plan.project(scope.canonicalWorld(), withinView, viewer);
        return apply(session, revision, scope, view.isPresent() ? viewer.generation() : null, view.orElse(EMPTY));
    }

    /** Clear visuals while waiting for evaluation without closing the player's view. */
    public Optional<Update> hide(Session session, long revision) {
        return apply(session, revision, null, null, EMPTY);
    }

    /** Used on leaving the tree and on disconnect. A stale exit cannot retire a newer session. */
    public synchronized Optional<Update> leave(Session session) {
        var state = viewers.get(session.viewerId());
        if (state == null || state.session != session) return Optional.empty();
        viewers.remove(session.viewerId());
        return Optional.of(retire(state));
    }

    private State current(Session session, long revision) {
        if (revision < 0) throw new IllegalArgumentException("negative render revision");
        var state = viewers.get(session.viewerId());
        return state != null && state.session == session && revision > state.revision ? state : null;
    }

    private synchronized Optional<Update> apply(Session session, long revision, Scope scope, String generation,
                                                SkillTreeViewPlan.View view) {
        var state = current(session, revision);
        if (state == null) return Optional.empty();
        boolean reset = !Objects.equals(state.scope, scope) || !Objects.equals(state.generation, generation);
        var changes = diff(state.view, view, reset);
        state.revision = revision;
        state.scope = scope;
        state.generation = generation;
        state.view = view;
        return Optional.of(new Update(session, revision, false, changes));
    }

    private static Update retire(State state) {
        return new Update(state.session, state.revision, true, diff(state.view, EMPTY, false));
    }

    private static List<Change> diff(SkillTreeViewPlan.View old, SkillTreeViewPlan.View next, boolean reset) {
        var oldNodes = indexNodes(old);
        var nextNodes = indexNodes(next);
        var oldEdges = indexEdges(old);
        var nextEdges = indexEdges(next);
        var changes = new ArrayList<Change>();
        for (var key : oldEdges.keySet()) {
            if (reset || !nextEdges.containsKey(key)) changes.add(new RemoveEdge(key.source(), key.target()));
        }
        for (var entry : oldNodes.entrySet()) {
            var before = entry.getValue();
            var after = nextNodes.get(entry.getKey());
            // パケットだけで出したアイコンとタップ対象の位置・素材は再配置する。
            if (reset || after == null || moved(before, after) || !before.icon().equals(after.icon()))
                changes.add(new RemoveNode(entry.getKey()));
        }
        for (var node : nextNodes.values()) {
            if (reset || !node.equals(oldNodes.get(node.id()))) changes.add(new PutNode(node));
        }
        for (var entry : nextEdges.entrySet()) {
            var key = entry.getKey();
            var edge = entry.getValue();
            if (reset || !edge.equals(oldEdges.get(key))
                    || moved(oldNodes.get(key.source()), nextNodes.get(key.source()))
                    || moved(oldNodes.get(key.target()), nextNodes.get(key.target()))) {
                changes.add(new PutEdge(edge));
            }
        }
        return changes;
    }

    private static boolean moved(SkillTreeViewPlan.Node before, SkillTreeViewPlan.Node after) {
        return before == null || !before.position().equals(after.position());
    }

    private static Map<String, SkillTreeViewPlan.Node> indexNodes(SkillTreeViewPlan.View view) {
        var result = new LinkedHashMap<String, SkillTreeViewPlan.Node>();
        for (var node : view.nodes()) result.put(node.id(), node);
        return result;
    }

    private static Map<EdgeKey, SkillTreeViewPlan.Edge> indexEdges(SkillTreeViewPlan.View view) {
        var result = new LinkedHashMap<EdgeKey, SkillTreeViewPlan.Edge>();
        for (var edge : view.edges()) result.put(new EdgeKey(edge), edge);
        return result;
    }
}
