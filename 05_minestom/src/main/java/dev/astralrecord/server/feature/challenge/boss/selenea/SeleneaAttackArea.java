package dev.astralrecord.server.feature.challenge.boss.selenea;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;

/** Commit one geometry before showing the warning; height and floor rules never rely on client flags. */
public record SeleneaAttackArea(Shape shape, UUID instance, Vec center, Vec direction, List<Vec> marks, double radius, boolean field) {
    public static final double ARENA_RADIUS = 18, FIELD_RADIUS = 48, ENGAGEMENT_RADIUS = 32, MOON_RADIUS = 12;
    public static final double ULTIMATE_PASSAGE_HALF_WIDTH = 2.75;
    public enum Shape { NONE, FORK, MARKS, INNER, OUTER, PASSAGE, ULTIMATE_PASSAGE, RETURN }

    public SeleneaAttackArea {
        marks = List.copyOf(marks);
        var flat = direction.withY(0);
        direction = flat.lengthSquared() < .001 ? new Vec(1,0,0) : flat.normalize();
    }

    public boolean inside(UUID queriedWorld, Point at, Function<Point, Double> projectedFloor) {
        return scope(queriedWorld, at, projectedFloor, radius);
    }

    public boolean hits(UUID queriedWorld, Point at, Function<Point, Double> projectedFloor) {
        if (shape == Shape.RETURN && !field) {
            return scope(queriedWorld, at, projectedFloor, ENGAGEMENT_RADIUS) && horizontalSquared(at) > radius * radius
                    && radius > 0 && Double.isFinite(radius);
        }
        if (!inside(queriedWorld, at, projectedFloor)) return false;
        double dx = at.x() - center.x(), dz = at.z() - center.z(), square = dx * dx + dz * dz;
        return switch(shape) {
            case FORK -> fork(dx,dz);
            case MARKS -> marks.stream().anyMatch(m -> {
                double x=at.x()-m.x(), z=at.z()-m.z();
                return x*x+z*z<=25;
            });
            case INNER -> square<=MOON_RADIUS*MOON_RADIUS;
            case OUTER -> square>MOON_RADIUS*MOON_RADIUS;
            case PASSAGE, ULTIMATE_PASSAGE -> Math.abs(dx*direction.z()-dz*direction.x())
                    >(shape==Shape.ULTIMATE_PASSAGE ? ULTIMATE_PASSAGE_HALF_WIDTH : 6);
            default -> false;
        };
    }

    private boolean scope(UUID world, Point point, Function<Point, Double> projectedFloor, double limit) {
        if (!instance.equals(world) || !(limit > 0) || !Double.isFinite(limit)) return false;
        double square = horizontalSquared(point), y = point.y() - center.y();
        if (!Double.isFinite(square) || !Double.isFinite(y) || square > limit * limit) return false;
        if (!field) return Math.abs(y) <= 3;
        if (y < -16 || y > 40 || projectedFloor == null) return false;
        Double floor = projectedFloor.apply(point);
        return floor != null && Double.isFinite(floor) && Math.abs(floor - center.y()) <= .6;
    }

    private double horizontalSquared(Point point) {
        double dx = point.x() - center.x(), dz = point.z() - center.z();
        return dx * dx + dz * dz;
    }

    private boolean fork(double x,double z) {
        for (int j=-1;j<=1;j++) {
            double a=j*Math.PI/6, c=Math.cos(a), s=Math.sin(a);
            double ax=direction.x()*c+direction.z()*s, az=direction.z()*c-direction.x()*s;
            if (x*ax+z*az>=-.5 && Math.abs(x*az-z*ax)<=1.25) return true;
        }
        return false;
    }
}
