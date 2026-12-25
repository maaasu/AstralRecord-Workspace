package dev.astralrecord.server.feature.skill.scripting.engine;

import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.Instance;

/** スキル・モブ・ボスのスクリプト実行で共有する物理・幾何・弾道ステップ計算。 */
public final class ScriptWorldPhysics {
    private static final double MIN_BEAM_LENGTH = 0.4;
    private static final double ZONE_HEIGHT = 3.0;

    /** 弾道 1 ティック分の移動・ブロック衝突計算結果。 */
    public record ProjectileStep(
            Vec next,
            SkillTargeting.BlockHit blockHit,
            double clearStep,
            Vec segmentEnd) {}

    private ScriptWorldPhysics() {}

    public static boolean isSolidBlock(Instance world, Vec point) {
        return world.getBlock(point.blockX(), point.blockY(), point.blockZ()).solid();
    }

    public static boolean isSafeTeleportDestination(Instance world, Vec pos) {
        return world != null && pos != null && world.isChunkLoaded(pos)
                && !isSolidBlock(world, pos) && !isSolidBlock(world, pos.add(0, 1.0, 0));
    }

    public static Vec reflectDirection(Instance world, Vec start, Vec next, Vec dir) {
        boolean flipX = isSolidBlock(world, new Vec(next.x(), start.y(), start.z()));
        boolean flipY = isSolidBlock(world, new Vec(start.x(), next.y(), start.z()));
        boolean flipZ = isSolidBlock(world, new Vec(start.x(), start.y(), next.z()));
        if (!flipX && !flipY && !flipZ) flipY = true;
        return ScriptCommandCodec.normalizeOrDefault(
                new Vec(flipX ? -dir.x() : dir.x(), flipY ? -dir.y() : dir.y(), flipZ ? -dir.z() : dir.z()),
                dir.neg());
    }

    public static double clipBeamLength(Instance world, Vec origin, Vec direction, double length) {
        var hit = SkillTargeting.blockHit(world, origin, direction.mul(length));
        return hit != null ? Math.max(MIN_BEAM_LENGTH, origin.distance(hit.position())) : length;
    }

    public static Vec steerToward(Vec dir, Vec from, Vec targetPoint, double homingStrength) {
        Vec toTarget = targetPoint.sub(from);
        if (toTarget.lengthSquared() <= 1.0e-4) return dir;
        return ScriptCommandCodec.normalizeOrDefault(
                dir.mul(1.0 - homingStrength).add(toTarget.normalize().mul(homingStrength)), dir);
    }

    public static Vec applyGravity(Vec dir, double gravity) {
        return Math.abs(gravity) > 1.0e-5
                ? ScriptCommandCodec.normalizeOrDefault(dir.sub(0, gravity, 0), dir)
                : dir;
    }

    public static ProjectileStep stepProjectile(Instance world, Vec start, Vec dir, double step) {
        Vec delta = dir.mul(step);
        Vec next = start.add(delta);
        var blockHit = SkillTargeting.blockHit(world, start, delta);
        double clearStep = blockHit == null ? step : Math.min(step, blockHit.clearDistance());
        Vec segmentEnd = blockHit != null ? blockHit.position() : next;
        return new ProjectileStep(next, blockHit, clearStep, segmentEnd);
    }

    public static float yawFromDirection(Vec dir) {
        return (float) Math.toDegrees(Math.atan2(-dir.x(), dir.z()));
    }

    public static float pitchFromDirection(Vec dir) {
        return (float) Math.toDegrees(-Math.asin(Math.clamp(dir.y(), -1.0, 1.0)));
    }

    public static Pos posAlongDirection(Vec position, Vec dir) {
        return new Pos(position.x(), position.y(), position.z(), yawFromDirection(dir), pitchFromDirection(dir));
    }

    /** 設置ゾーンの共通形状判定（line は前方 box、ring はドーナツ、その他は円）。 */
    public static boolean matchesZoneShape(
            String shape, Vec origin, Vec direction, Vec target,
            double radius, double innerRadius, double length, double width) {
        String matchShape = "line".equals(shape) ? "box" : "ring".equals(shape) ? "ring" : "radius";
        return matchesAreaShape(matchShape, origin, direction, target,
                radius, innerRadius, ZONE_HEIGHT, length, length, width, 60.0, -30.0, 30.0, 1.0);
    }

    /** 全 2D/3D 攻撃形状の共通幾何判定。 */
    public static boolean matchesAreaShape(
            String shape, Vec origin, Vec direction, Vec target,
            double radius, double innerRadius, double height, double range,
            double length, double width, double angle,
            double startAngle, double endAngle, double padding) {
        Vec delta = target.sub(origin);
        return switch (shape) {
            case "radius" -> Math.abs(delta.y()) <= height
                    && (delta.x() * delta.x() + delta.z() * delta.z()) <= radius * radius;
            case "ring" -> {
                double hSq = delta.x() * delta.x() + delta.z() * delta.z();
                yield Math.abs(delta.y()) <= height && hSq >= innerRadius * innerRadius && hSq <= radius * radius;
            }
            case "box" -> {
                Vec flatDir = ScriptCommandCodec.normalizeOrDefault(direction.withY(0), new Vec(0, 0, 1));
                Vec right = ScriptCommandCodec.rightVector(flatDir);
                Vec flatDelta = delta.withY(0);
                double along = flatDelta.dot(flatDir);
                double lateral = Math.abs(flatDelta.dot(right));
                yield along >= -0.25 && along <= length && lateral <= width * 0.5 && Math.abs(delta.y()) <= height;
            }
            case "rect" -> {
                Vec flatDir = ScriptCommandCodec.normalizeOrDefault(direction.withY(0), new Vec(0, 0, 1));
                Vec right = ScriptCommandCodec.rightVector(flatDir);
                Vec flatDelta = delta.withY(0);
                double along = Math.abs(flatDelta.dot(flatDir));
                double lateral = Math.abs(flatDelta.dot(right));
                yield along <= length * 0.5 && lateral <= width * 0.5 && Math.abs(delta.y()) <= height;
            }
            case "cross" -> {
                Vec flatDir = ScriptCommandCodec.normalizeOrDefault(direction.withY(0), new Vec(0, 0, 1));
                Vec right = ScriptCommandCodec.rightVector(flatDir);
                Vec flatDelta = delta.withY(0);
                double along = Math.abs(flatDelta.dot(flatDir));
                double lateral = Math.abs(flatDelta.dot(right));
                yield Math.abs(delta.y()) <= height
                        && ((along <= length * 0.5 && lateral <= width * 0.5)
                                || (lateral <= length * 0.5 && along <= width * 0.5));
            }
            case "cylinder" -> {
                double hSq = delta.x() * delta.x() + delta.z() * delta.z();
                yield hSq <= radius * radius && target.y() + 1.8 >= origin.y() && target.y() <= origin.y() + height;
            }
            case "beam", "ray" -> {
                Vec body = target.add(0, 0.9, 0);
                Vec end = origin.add(direction.mul(length));
                double beamRadius = radius > 0.0 ? radius : Math.max(0.25, padding);
                yield ScriptCommandCodec.distanceSqPointToSegment(origin, end, body) <= beamRadius * beamRadius;
            }
            case "cuboid", "box3d" -> {
                Vec body = target.add(0, 0.9, 0);
                Vec delta3 = body.sub(origin);
                Vec ref = Math.abs(direction.y()) > 0.95 ? new Vec(0, 0, 1) : new Vec(0, 1, 0);
                Vec right = ScriptCommandCodec.normalizeOrDefault(direction.cross(ref), new Vec(1, 0, 0));
                Vec up = right.cross(direction).normalize();
                double along = delta3.dot(direction);
                double lateral = Math.abs(delta3.dot(right));
                double vertical = Math.abs(delta3.dot(up));
                yield along >= 0 && along <= length && lateral <= width * 0.5 && vertical <= height * 0.5;
            }
            case "cone" -> {
                Vec flatDelta = delta.withY(0);
                double distSq = flatDelta.lengthSquared();
                if (distSq > range * range || Math.abs(delta.y()) > height) yield false;
                if (distSq < 1.0e-4) yield true;
                Vec flatDir = ScriptCommandCodec.normalizeOrDefault(direction.withY(0), new Vec(0, 0, 1));
                double cos = flatDelta.normalize().dot(flatDir);
                yield cos >= Math.cos(Math.toRadians(angle / 2.0));
            }
            case "arc" -> {
                Vec flatDelta = delta.withY(0);
                double distSq = flatDelta.lengthSquared();
                if (distSq > range * range || Math.abs(delta.y()) > height) yield false;
                if (distSq < 1.0e-4) yield true;
                Vec flatDir = ScriptCommandCodec.normalizeOrDefault(direction.withY(0), new Vec(0, 0, 1));
                Vec right = ScriptCommandCodec.rightVector(flatDir);
                double deg = Math.toDegrees(Math.atan2(flatDelta.dot(right), flatDelta.dot(flatDir)));
                double lo = Math.min(startAngle, endAngle);
                double hi = Math.max(startAngle, endAngle);
                yield deg >= lo && deg <= hi;
            }
            case "line" -> {
                Vec flatDir = ScriptCommandCodec.normalizeOrDefault(direction.withY(0), new Vec(0, 0, 1));
                Vec flatDelta = delta.withY(0);
                double along = flatDelta.dot(flatDir);
                if (along < 0 || along > range || Math.abs(delta.y()) > Math.max(2.5, padding * 2.0)) yield false;
                Vec proj = flatDir.mul(along);
                yield flatDelta.sub(proj).lengthSquared() <= padding * padding;
            }
            default -> {
                Vec bodyDelta = target.add(0, 0.9, 0).sub(origin);
                yield Math.min(delta.lengthSquared(), bodyDelta.lengthSquared()) <= radius * radius;
            }
        };
    }
}
