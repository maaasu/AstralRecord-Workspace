package io.github.maaasu.astralRecord.feature.skill.service;

import org.bukkit.util.Vector;

/** 視線に対するリングの正面・右・上の基準です。 */
record ActionRingAim(Vector normal, Vector right, Vector up) {
    private static final double FOLLOW_DEAD_ZONE_DEGREES = 30.0D;
    private static final double FOLLOW_MAX_LAG_DEGREES = 40.0D;
    private static final double ORIENTATION_EPSILON_SQUARED = 1.0E-6D;
    private static final double FOLLOW_EPSILON_RADIANS = Math.toRadians(0.05D);
    private static final double FOCUS_ZONE_SQUARED = Math.pow(Math.sin(Math.toRadians(4.0D)), 2);
    private static final double RELEASE_ZONE_SQUARED = Math.pow(Math.sin(Math.toRadians(3.0D)), 2);

    /** 開いた時の視線を正面にして、画面の右・上に対応する基準を作ります。 */
    static ActionRingAim from(Vector direction) {
        Vector normal = direction.clone().normalize();
        Vector right = normal.clone().crossProduct(new Vector(0.0D, 1.0D, 0.0D));
        if (right.lengthSquared() < ORIENTATION_EPSILON_SQUARED) {
            right = new Vector(1.0D, 0.0D, 0.0D);
        } else {
            right.normalize();
        }
        return new ActionRingAim(normal, right, right.clone().crossProduct(normal).normalize());
    }

    /** 選択に使う視線移動を残し、大きく振った分だけ追従した基準を返します。 */
    ActionRingAim follow(Vector direction, double blend) {
        if (direction.lengthSquared() < ORIENTATION_EPSILON_SQUARED) {
            return this;
        }
        Vector view = direction.clone().normalize();
        double angle = Math.acos(Math.clamp(normal.dot(view), -1.0D, 1.0D));
        double excess = angle - Math.toRadians(FOLLOW_DEAD_ZONE_DEGREES);
        if (excess <= FOLLOW_EPSILON_RADIANS) {
            return this;
        }

        Vector axis = normal.clone().crossProduct(view);
        if (axis.lengthSquared() < ORIENTATION_EPSILON_SQUARED) {
            axis = fallbackRotationAxis(normal, right);
        } else {
            axis.normalize();
        }
        double rotation = Math.max(excess * blend, angle - Math.toRadians(FOLLOW_MAX_LAG_DEGREES));
        Vector nextNormal = rotateAroundAxis(normal, axis, rotation).normalize();
        Vector nextRight = rotateAroundAxis(right, axis, rotation);
        nextRight.subtract(nextNormal.clone().multiply(nextRight.dot(nextNormal)));
        if (nextRight.lengthSquared() < ORIENTATION_EPSILON_SQUARED) {
            nextRight = fallbackRotationAxis(nextNormal, nextRight);
        } else {
            nextRight.normalize();
        }
        return new ActionRingAim(nextNormal, nextRight, nextRight.clone().crossProduct(nextNormal).normalize());
    }

    /** 視線の画面内成分から枠を選び、中央の遊びと境界付近の選択を扱います。 */
    int focus(Vector direction, int count, int previous) {
        Vector view = direction.clone().normalize();
        Vector projected = view.subtract(normal.clone().multiply(view.dot(normal)));
        double deadZone = previous >= 0 ? RELEASE_ZONE_SQUARED : FOCUS_ZONE_SQUARED;
        if (projected.lengthSquared() < deadZone) {
            return -1;
        }
        return ActionRingLayout.focus(Math.atan2(projected.dot(right), projected.dot(up)), count, previous);
    }

    /** 真後ろに向いた場合など、外積から回転軸を作れないときの直交軸を返します。 */
    private static Vector fallbackRotationAxis(Vector normal, Vector right) {
        Vector axis = right.clone().subtract(normal.clone().multiply(right.dot(normal)));
        if (axis.lengthSquared() < ORIENTATION_EPSILON_SQUARED) {
            axis = normal.clone().crossProduct(new Vector(0.0D, 1.0D, 0.0D));
        }
        if (axis.lengthSquared() < ORIENTATION_EPSILON_SQUARED) {
            axis = normal.clone().crossProduct(new Vector(1.0D, 0.0D, 0.0D));
        }
        return axis.normalize();
    }

    /** Rodrigues の回転公式で正規化済みの軸を中心にベクトルを回転します。 */
    private static Vector rotateAroundAxis(Vector vector, Vector axis, double radians) {
        double cos = Math.cos(radians);
        double sin = Math.sin(radians);
        return vector.clone().multiply(cos)
            .add(axis.clone().crossProduct(vector).multiply(sin))
            .add(axis.clone().multiply(axis.dot(vector) * (1.0D - cos)));
    }
}
