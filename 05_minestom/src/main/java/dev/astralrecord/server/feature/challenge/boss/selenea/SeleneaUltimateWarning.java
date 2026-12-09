package dev.astralrecord.server.feature.challenge.boss.selenea;

import java.util.List;
import net.minestom.server.coordinate.Vec;

/** Old walking-time allowance, frozen with the cast's geometry and filtered participant snapshot. */
public final class SeleneaUltimateWarning {
    private static final double CLEARANCE = 2.5;
    private SeleneaUltimateWarning() {}

    public static long ticks(SeleneaAttackArea area, int wave, List<Vec> participantPositions) {
        var shape = SeleneaCadence.waveShape(wave);
        if (area.shape() != shape) throw new IllegalArgumentException("Wave and warning geometry must match");
        long minimum = switch (shape) {
            case INNER -> 100;
            case OUTER -> 80;
            default -> wave == 0 ? (area.field() ? 140 : 100) : 70;
        };
        double distance = 0;
        for (Vec feet : participantPositions) {
            double x = feet.x() - area.center().x(), z = feet.z() - area.center().z();
            if (!Double.isFinite(x) || !Double.isFinite(z)) continue;
            double radial = Math.hypot(x, z);
            double across = Math.abs(x * area.direction().z() - z * area.direction().x());
            double required = switch (shape) {
                case INNER -> SeleneaAttackArea.MOON_RADIUS + CLEARANCE - radial;
                case OUTER -> radial - (SeleneaAttackArea.MOON_RADIUS - CLEARANCE);
                default -> across - (SeleneaAttackArea.ULTIMATE_PASSAGE_HALF_WIDTH - CLEARANCE);
            };
            distance = Math.max(distance, required);
        }
        return Math.max(minimum, (long) Math.ceil((distance + 1) / 3 * 20 / 5) * 5);
    }

    /** The first wave and each new corridor turn 45 degrees around the Y axis. */
    public static Vec direction(Vec prior, int wave) {
        if (SeleneaCadence.waveShape(wave) != SeleneaAttackArea.Shape.ULTIMATE_PASSAGE) return prior;
        double diagonal = Math.sqrt(.5);
        return new Vec((prior.x() + prior.z()) * diagonal, 0, (prior.z() - prior.x()) * diagonal);
    }
}
