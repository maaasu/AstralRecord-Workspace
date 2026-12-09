package dev.astralrecord.server.feature.skill.input;

import net.minestom.server.coordinate.Vec;

/** リングを開いた視線を基準に、中央の遊びと枠の境界を扱う。 */
record ActionRingAim(Vec normal, Vec right, Vec up) {
    private static final double TURN = 2 * Math.PI;
    private static final double BOUNDARY_MARGIN = Math.toRadians(3);
    private static final double FOLLOW_DEAD_ZONE = Math.toRadians(30);
    private static final double FOLLOW_MAX_LAG = Math.toRadians(40);
    private static final double ORIENTATION_EPSILON_SQUARED = 1e-6;
    private static final double FOCUS_ZONE_SQUARED = Math.pow(Math.sin(Math.toRadians(4)), 2);
    private static final double RELEASE_ZONE_SQUARED = Math.pow(Math.sin(Math.toRadians(3)), 2);
    private static final Vec VERTICAL = new Vec(0, 1, 0);
    private static final Vec HORIZONTAL = new Vec(1, 0, 0);

    static ActionRingAim from(Vec view) {
        Vec normal = view.normalize();
        Vec right = normal.cross(VERTICAL);
        if (right.lengthSquared() < ORIENTATION_EPSILON_SQUARED) right = HORIZONTAL;
        else right = right.normalize();
        return new ActionRingAim(normal, right, right.cross(normal).normalize());
    }

    ActionRingAim follow(Vec view) {
        double angle = Math.acos(Math.clamp(normal.dot(view), -1, 1));
        double excess = angle - FOLLOW_DEAD_ZONE;
        if (excess <= Math.toRadians(0.05)) return this;
        Vec axis = normal.cross(view);
        if (axis.lengthSquared() < ORIENTATION_EPSILON_SQUARED) axis = perpendicular(normal, right);
        else axis = axis.normalize();
        double rotation = Math.max(excess * 0.5, angle - FOLLOW_MAX_LAG);
        Vec nextNormal = normal.rotateAroundAxis(axis, rotation).normalize();
        Vec nextRight = perpendicular(nextNormal, right.rotateAroundAxis(axis, rotation));
        return new ActionRingAim(nextNormal, nextRight, nextRight.cross(nextNormal).normalize());
    }

    int focus(Vec view, int count, int previous) {
        Vec projected = view.sub(normal.mul(view.dot(normal)));
        double deadZone = previous >= 0 ? RELEASE_ZONE_SQUARED : FOCUS_ZONE_SQUARED;
        if (projected.lengthSquared() < deadZone) return -1;
        double angle = Math.atan2(projected.dot(right), projected.dot(up));
        double sector = TURN / count;
        if (previous >= 0) {
            double offset = Math.IEEEremainder(angle - sector * previous, TURN);
            if (Math.abs(offset) <= sector / 2 + BOUNDARY_MARGIN) return previous;
        }
        return Math.floorMod((int) Math.round(angle / sector), count);
    }

    private static Vec perpendicular(Vec normal, Vec preferred) {
        Vec axis = preferred.sub(normal.mul(preferred.dot(normal)));
        if (axis.lengthSquared() < ORIENTATION_EPSILON_SQUARED) axis = normal.cross(VERTICAL);
        if (axis.lengthSquared() < ORIENTATION_EPSILON_SQUARED) axis = normal.cross(HORIZONTAL);
        return axis.normalize();
    }
}
