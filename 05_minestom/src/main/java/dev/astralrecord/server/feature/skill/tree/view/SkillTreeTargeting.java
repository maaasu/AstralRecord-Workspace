package dev.astralrecord.server.feature.skill.tree.view;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import net.minestom.server.coordinate.Point;

final class SkillTreeTargeting {
    private static final double RADIUS = .9;
    private static final double DISTANCE = 8d;
    private static final double CENTER_Y = .6;
    record Hit(SkillTreeViewPlan.Node node, double distance) {}

    private SkillTreeTargeting() {}

    /** Paperと同じく、同一ワールドの表示・操作可能なノードを視線上の入口順で選ぶ。 */
    static Optional<Hit> nearest(List<SkillTreeViewPlan.Node> visible, String world, Point eye, Point forward) {
        double norm = Math.hypot(Math.hypot(forward.x(), forward.y()), forward.z());
        if (!(norm > 0) || !Double.isFinite(norm)) return Optional.empty();
        double dx = forward.x() / norm, dy = forward.y() / norm, dz = forward.z() / norm;
        return visible.stream().filter(node -> world.equals(node.position().world()))
                .filter(node -> switch (node.presentation()) {
                    case CONDITION_BLOCKED, INACTIVE_CONDITION -> false;
                    default -> true;
                }).flatMap(node -> {
                    var p = node.position();
                    double x = p.x() - eye.x(), y = p.y() + CENTER_Y - eye.y(), z = p.z() - eye.z();
                    double along = x * dx + y * dy + z * dz;
                    double squared = x*x + y*y + z*z - along*along;
                    double discriminant = RADIUS * RADIUS - Math.max(0d, squared);
                    if (!(discriminant >= 0)) return java.util.stream.Stream.empty();
                    double depth = Math.sqrt(discriminant);
                    double intersection = Math.max(0d, along - depth);
                    if (along + depth < 0d || !(intersection <= DISTANCE)) return java.util.stream.Stream.empty();
                    return java.util.stream.Stream.of(new Hit(node, intersection));
                }).min(Comparator.comparingDouble(Hit::distance).thenComparing(hit -> hit.node().id()));
    }
}
