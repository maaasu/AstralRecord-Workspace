package dev.astralrecord.server.feature.skill.tree.view;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;

final class SkillTreeTargeting {
    private static final double RADIUS = .9;
    private static final double DISTANCE = 8d;
    private static final double CENTER_Y = .6;
    record Hit(SkillTreeViewPlan.Node node, double distance) {}

    private SkillTreeTargeting() {}

    /** 視線レイと水平面 y = planeY の交点を求める（俯瞰ワープや地上フォーカス用）。 */
    static Optional<Pos> planeIntersection(Point eye, Point forward, double planeY, double maxDistance) {
        double norm = Math.hypot(Math.hypot(forward.x(), forward.y()), forward.z());
        if (!(norm > 0d) || !Double.isFinite(norm)) return Optional.empty();
        double dx = forward.x() / norm, dy = forward.y() / norm, dz = forward.z() / norm;
        if (Math.abs(dy) < 1e-4) return Optional.empty();
        double t = (planeY - eye.y()) / dy;
        if (!(t > 0d) || !(t <= maxDistance) || !Double.isFinite(t)) return Optional.empty();
        return Optional.of(new Pos(eye.x() + dx * t, planeY, eye.z() + dz * t));
    }

    /** Paperと同じく、同一ワールドの表示・操作可能なノードを視線上の入口順で選ぶ。 */
    static Optional<Hit> nearest(List<SkillTreeViewPlan.Node> visible, String world, Point eye, Point forward) {
        return nearest(visible, world, eye, forward, false);
    }

    /** ラベル表示などでは条件未達ノードも含めて視線上の最寄りノードを選べるようにする。 */
    static Optional<Hit> nearest(List<SkillTreeViewPlan.Node> visible, String world, Point eye, Point forward,
                                 boolean includeConditionBlocked) {
        double norm = Math.hypot(Math.hypot(forward.x(), forward.y()), forward.z());
        if (!(norm > 0) || !Double.isFinite(norm)) return Optional.empty();
        double dx = forward.x() / norm, dy = forward.y() / norm, dz = forward.z() / norm;
        return visible.stream().filter(node -> world.equals(node.position().world()))
                .filter(node -> includeConditionBlocked || switch (node.presentation()) {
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
