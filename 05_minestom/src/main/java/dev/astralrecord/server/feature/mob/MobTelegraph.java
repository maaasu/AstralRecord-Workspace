package dev.astralrecord.server.feature.mob;

import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import dev.astralrecord.server.feature.player.setting.PlayerSettings;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;
import dev.astralrecord.server.feature.skill.scripting.engine.ScriptCommandCodec;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.EntityTeleportPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.particle.Particle;

/**
 * Mob・Boss 共通の攻撃予告。2D 平面（円・帯・中心矩形・扇形・リング・十字）と
 * 3D 立体（球体・円柱・3D軌道ビーム・3D直方体）に対応し、表示用 Entity はパケットのみで扱う。
 * プレイヤーの「攻撃範囲・当たり判定表示」設定（ATTACK_TELEGRAPH_DISPLAY）で表示可否を制御する。
 */
final class MobTelegraph {
    // 既存の警告字形。ワールド空間のこの色だけをテキストシェーダーで発光させる。
    private static final Component WARNING = Component.text("\uE003", TextColor.color(0xFE5030))
            .font(Key.key("astralrecord", "mob_overhead"));
    private static final int MAX_INTERPOLATION = 59;
    private static final int MAX_ACTIVE_ENTRIES = 16;
    private static final float HALF_SQRT2 = (float) (Math.sqrt(2.0) * 0.5);
    private static final float[] ROT_X_90 = new float[]{ HALF_SQRT2, 0f, 0f, HALF_SQRT2 };
    private static final float[] ROT_Z_90 = new float[]{ 0f, 0f, HALF_SQRT2, HALF_SQRT2 };

    enum Shape {
        CIRCLE, LANE, RECT, CONE, RING, CROSS,
        SPHERE, CYLINDER, BEAM, CUBOID
    }

    private enum FillMode {
        RADIAL_XZ,
        LINEAR_FORWARD,
        RADIAL_CENTERED_XZ,
        WEDGE_FORWARD,
        RING_BAND,
        SPHERE_3D,
        CYLINDER_RISE
    }

    /** 当たり判定の形状と寸法を固定し、描画と命中検査で共有する。 */
    record Area(Shape shape, Vec origin, Vec direction, double width, double height, double length,
                double innerRadius, double angle) {
        static Area circle(Vec center, double radius) {
            double r = Math.max(0.25, radius);
            return new Area(Shape.CIRCLE, center, Vec.ZERO, r * 2, 0.0, r * 2, 0.0, 360.0);
        }

        static Area lane(Vec start, Vec direction, double width, double length) {
            Vec flat = ScriptCommandCodec.normalizeOrDefault(direction.withY(0), new Vec(0, 0, 1));
            return new Area(Shape.LANE, start, flat, Math.max(0.3, width), 0.0, Math.max(0.4, length), 0.0, 0.0);
        }

        static Area rect(Vec center, Vec direction, double width, double length) {
            Vec flat = ScriptCommandCodec.normalizeOrDefault(direction.withY(0), new Vec(0, 0, 1));
            return new Area(Shape.RECT, center, flat, Math.max(0.3, width), 0.0, Math.max(0.4, length), 0.0, 0.0);
        }

        static Area cone(Vec origin, Vec direction, double radius, double angle) {
            double r = Math.max(0.3, radius);
            double clampedAngle = Math.clamp(angle, 5.0, 360.0);
            if (clampedAngle >= 350.0) return circle(origin, r);
            Vec flat = ScriptCommandCodec.normalizeOrDefault(direction.withY(0), new Vec(0, 0, 1));
            return new Area(Shape.CONE, origin, flat, r * 2, 0.0, r, 0.0, clampedAngle);
        }

        static Area arc(Vec origin, Vec direction, double radius, double startAngle, double endAngle) {
            double lo = Math.min(startAngle, endAngle);
            double hi = Math.max(startAngle, endAngle);
            double sweep = Math.clamp(hi - lo, 5.0, 360.0);
            double mid = (lo + hi) * 0.5;
            Vec flat = ScriptCommandCodec.normalizeOrDefault(direction.withY(0), new Vec(0, 0, 1));
            return cone(origin, rotateY(flat, mid), radius, sweep);
        }

        static Area ring(Vec origin, double innerRadius, double outerRadius) {
            double outer = Math.max(0.4, outerRadius);
            double inner = Math.max(0.0, innerRadius);
            if (inner <= 0.2 || inner >= outer - 0.1) return circle(origin, outer);
            return new Area(Shape.RING, origin, new Vec(0, 0, 1), outer * 2, 0.0, outer * 2, inner, 360.0);
        }

        static Area cross(Vec center, Vec direction, double width, double length) {
            Vec flat = ScriptCommandCodec.normalizeOrDefault(direction.withY(0), new Vec(0, 0, 1));
            return new Area(Shape.CROSS, center, flat, Math.max(0.3, width), 0.0, Math.max(0.6, length), 0.0, 0.0);
        }

        static Area sphere(Vec center, double radius) {
            double r = Math.max(0.25, radius);
            return new Area(Shape.SPHERE, center, Vec.ZERO, r * 2, r * 2, r * 2, 0.0, 360.0);
        }

        static Area cylinder(Vec baseCenter, double radius, double height) {
            double r = Math.max(0.25, radius);
            double h = Math.max(0.4, height);
            return new Area(Shape.CYLINDER, baseCenter, new Vec(0, 1, 0), r * 2, h, r * 2, 0.0, 360.0);
        }

        static Area beam(Vec start, Vec direction3D, double radius, double length) {
            Vec dir = ScriptCommandCodec.normalizeOrDefault(direction3D, new Vec(0, 0, 1));
            double d = Math.max(0.25, radius) * 2.0;
            return new Area(Shape.BEAM, start, dir, d, d, Math.max(0.4, length), 0.0, 0.0);
        }

        static Area cuboid(Vec start, Vec direction3D, double width, double height, double length) {
            Vec dir = ScriptCommandCodec.normalizeOrDefault(direction3D, new Vec(0, 0, 1));
            return new Area(Shape.CUBOID, start, dir,
                    Math.max(0.3, width), Math.max(0.3, height), Math.max(0.4, length), 0.0, 0.0);
        }

        boolean contains(Pos feet) {
            Vec flatDelta = feet.asVec().sub(origin).withY(0);
            Vec body = feet.asVec().add(0, 0.9, 0);
            return switch (shape) {
                case CIRCLE -> flatDelta.lengthSquared() <= width * width / 4;
                case LANE -> {
                    double along = flatDelta.dot(direction);
                    yield along >= 0 && along <= length
                            && Math.abs(flatDelta.x() * direction.z() - flatDelta.z() * direction.x()) <= width / 2;
                }
                case RECT -> {
                    double along = flatDelta.dot(direction);
                    double lateral = Math.abs(flatDelta.x() * direction.z() - flatDelta.z() * direction.x());
                    yield Math.abs(along) <= length / 2 && lateral <= width / 2;
                }
                case CONE -> {
                    double distSq = flatDelta.lengthSquared();
                    if (distSq > length * length) yield false;
                    if (distSq < 1.0e-4) yield true;
                    yield flatDelta.normalize().dot(direction) >= Math.cos(Math.toRadians(angle / 2.0));
                }
                case RING -> {
                    double distSq = flatDelta.lengthSquared();
                    double outer = width / 2;
                    yield distSq >= innerRadius * innerRadius && distSq <= outer * outer;
                }
                case CROSS -> {
                    double along = Math.abs(flatDelta.dot(direction));
                    double lateral = Math.abs(flatDelta.x() * direction.z() - flatDelta.z() * direction.x());
                    yield (along <= length / 2 && lateral <= width / 2)
                            || (lateral <= length / 2 && along <= width / 2);
                }
                case SPHERE -> body.distanceSquared(origin) <= (width * width) / 4;
                case CYLINDER -> flatDelta.lengthSquared() <= (width * width) / 4
                        && feet.y() + 1.8 >= origin.y() && feet.y() <= origin.y() + height;
                case BEAM -> {
                    Vec end = origin.add(direction.mul(length));
                    double r = width * 0.5;
                    yield ScriptCommandCodec.distanceSqPointToSegment(origin, end, body) <= r * r;
                }
                case CUBOID -> {
                    Vec delta3 = body.sub(origin);
                    Vec right = right3D(direction);
                    Vec up = right.cross(direction).normalize();
                    double along = delta3.dot(direction);
                    double lateral = Math.abs(delta3.dot(right));
                    double vertical = Math.abs(delta3.dot(up));
                    yield along >= 0 && along <= length && lateral <= width * 0.5 && vertical <= height * 0.5;
                }
            };
        }

        /** 集団戦でも粒子数が射程に比例して増えないよう、各辺の点数を抑えて描画する（設定 OFF 者は除外）。 */
        void particles(Instance world, Particle particle, Predicate<Player> filter) {
            var ground = origin.add(0, .15, 0);
            switch (shape) {
                case CIRCLE -> SkillVisuals.ring(world, ground, width / 2, 14, particle, filter);
                case LANE -> {
                    Vec side = ScriptCommandCodec.rightVector(direction).mul(width / 2);
                    Vec end = ground.add(direction.mul(length));
                    double step = Math.max(.8, length / 12);
                    SkillVisuals.line(world, ground.add(side), end.add(side), step, particle, filter);
                    SkillVisuals.line(world, ground.sub(side), end.sub(side), step, particle, filter);
                    SkillVisuals.point(world, ground, particle, filter);
                    SkillVisuals.point(world, end, particle, filter);
                }
                case RECT -> {
                    Vec side = ScriptCommandCodec.rightVector(direction).mul(width / 2);
                    Vec fwd = direction.mul(length / 2);
                    Vec c1 = ground.sub(fwd).sub(side);
                    Vec c2 = ground.sub(fwd).add(side);
                    Vec c3 = ground.add(fwd).add(side);
                    Vec c4 = ground.add(fwd).sub(side);
                    double stepL = Math.max(.75, length / 10);
                    double stepW = Math.max(.75, width / 8);
                    SkillVisuals.line(world, c1, c2, stepW, particle, filter);
                    SkillVisuals.line(world, c2, c3, stepL, particle, filter);
                    SkillVisuals.line(world, c3, c4, stepW, particle, filter);
                    SkillVisuals.line(world, c4, c1, stepL, particle, filter);
                }
                case CONE -> {
                    Vec right = ScriptCommandCodec.rightVector(direction);
                    SkillVisuals.arc(world, ground, direction, right, length, -angle / 2.0, angle / 2.0, 14, particle, filter);
                    double step = Math.max(.65, length / 8);
                    Vec leftEdge = rotateY(direction, -angle / 2.0);
                    Vec rightEdge = rotateY(direction, angle / 2.0);
                    SkillVisuals.line(world, ground, ground.add(leftEdge.mul(length)), step, particle, filter);
                    SkillVisuals.line(world, ground, ground.add(rightEdge.mul(length)), step, particle, filter);
                }
                case RING -> {
                    double outer = width / 2;
                    double band = outer - innerRadius;
                    SkillVisuals.ring(world, ground, innerRadius, Math.clamp(Math.round(innerRadius * 3.0), 12, 22), particle, filter);
                    SkillVisuals.ring(world, ground, outer, Math.clamp(Math.round(outer * 2.5), 14, 28), particle, filter);
                    // 広範囲リングでは外周が壁外へ出やすいため、内周の外側にも危険帯を示す同心円粒子を補う。
                    if (band >= 3.0) {
                        double r1 = innerRadius + Math.min(band * 0.35, 3.0);
                        SkillVisuals.ring(world, ground, r1, Math.clamp(Math.round(r1 * 2.4), 12, 22), particle, filter);
                    }
                    if (band >= 6.0) {
                        double r2 = innerRadius + Math.min(band * 0.65, 6.5);
                        SkillVisuals.ring(world, ground, r2, Math.clamp(Math.round(r2 * 2.0), 14, 24), particle, filter);
                    }
                }
                case CROSS -> {
                    Vec right = ScriptCommandCodec.rightVector(direction);
                    double halfL = length * 0.5;
                    double halfW = width * 0.5;
                    double step = Math.max(.85, length / 10);
                    for (Vec axis : new Vec[]{ direction, right }) {
                        Vec perp = ScriptCommandCodec.rightVector(axis).mul(halfW);
                        Vec a = ground.sub(axis.mul(halfL));
                        Vec b = ground.add(axis.mul(halfL));
                        SkillVisuals.line(world, a.add(perp), b.add(perp), step, particle, filter);
                        SkillVisuals.line(world, a.sub(perp), b.sub(perp), step, particle, filter);
                    }
                }
                case SPHERE -> {
                    double r = width * 0.5;
                    int pts = Math.clamp((int) Math.round(r * 4.0), 10, 20);
                    SkillVisuals.ring(world, origin, r, pts, particle, filter);
                    ring3D(world, origin, new Vec(1, 0, 0), new Vec(0, 1, 0), r, pts, particle, filter);
                    ring3D(world, origin, new Vec(0, 0, 1), new Vec(0, 1, 0), r, pts, particle, filter);
                }
                case CYLINDER -> {
                    double r = width * 0.5;
                    int pts = Math.clamp((int) Math.round(r * 3.5), 10, 20);
                    Vec top = origin.add(0, height, 0);
                    SkillVisuals.ring(world, origin.add(0, 0.1, 0), r, pts, particle, filter);
                    SkillVisuals.ring(world, top, r, pts, particle, filter);
                    double vStep = Math.max(0.7, height / 6.0);
                    for (int i = 0; i < 4; i++) {
                        double rad = i * Math.PI * 0.5;
                        Vec offset = new Vec(Math.cos(rad) * r, 0, Math.sin(rad) * r);
                        SkillVisuals.line(world, origin.add(offset), top.add(offset), vStep, particle, filter);
                    }
                }
                case BEAM -> {
                    Vec end = origin.add(direction.mul(length));
                    double step = Math.max(.65, length / 16);
                    SkillVisuals.line(world, origin, end, step, particle, filter);
                    double r = width * 0.5;
                    Vec right = right3D(direction);
                    Vec up = right.cross(direction).normalize();
                    ring3D(world, origin.lerp(end, 0.5), right, up, r, 8, particle, filter);
                    ring3D(world, end, right, up, r, 8, particle, filter);
                }
                case CUBOID -> {
                    Vec rightAxis = right3D(direction);
                    Vec right = rightAxis.mul(width * 0.5);
                    Vec up = rightAxis.cross(direction).normalize().mul(height * 0.5);
                    Vec fwd = direction.mul(length);
                    Vec b0 = origin.sub(right).sub(up);
                    Vec b1 = origin.add(right).sub(up);
                    Vec b2 = origin.add(right).add(up);
                    Vec b3 = origin.sub(right).add(up);
                    Vec f0 = b0.add(fwd);
                    Vec f1 = b1.add(fwd);
                    Vec f2 = b2.add(fwd);
                    Vec f3 = b3.add(fwd);
                    double stepL = Math.max(.85, length / 8);
                    double stepE = Math.max(.75, Math.max(width, height) / 5);
                    SkillVisuals.line(world, b0, f0, stepL, particle, filter);
                    SkillVisuals.line(world, b1, f1, stepL, particle, filter);
                    SkillVisuals.line(world, b2, f2, stepL, particle, filter);
                    SkillVisuals.line(world, b3, f3, stepL, particle, filter);
                    SkillVisuals.line(world, b0, b1, stepE, particle, filter);
                    SkillVisuals.line(world, b2, b3, stepE, particle, filter);
                    SkillVisuals.line(world, f0, f1, stepE, particle, filter);
                    SkillVisuals.line(world, f2, f3, stepE, particle, filter);
                }
            }
        }

        Pos center(double reach, double lift) {
            Pos at = new Pos(origin.x(), origin.y() + lift, origin.z());
            return switch (shape) {
                case LANE -> at.add(direction.mul(reach / 2)).withDirection(direction);
                case RECT -> at.withDirection(direction);
                default -> at;
            };
        }
    }

    private record OutlinePart(Entity entity, Pos pos) {}

    private record FillPart(Entity entity, FillMode mode, Vec start, Vec direction,
                            double widthStart, double widthEnd, double maxHeight, double maxLength,
                            double lift) {
        Pos position(double progress) {
            double p = Math.clamp(progress, 0.0, 1.0);
            Pos base = new Pos(start.x(), start.y() + lift, start.z());
            return switch (mode) {
                case RADIAL_XZ, SPHERE_3D -> base;
                case RADIAL_CENTERED_XZ -> base.withDirection(direction);
                case LINEAR_FORWARD, WEDGE_FORWARD, RING_BAND -> {
                    double reach = Math.max(0.02, maxLength * p);
                    yield base.add(direction.mul(reach * 0.5)).withDirection(direction);
                }
                case CYLINDER_RISE -> {
                    double h = Math.max(0.02, maxHeight * p);
                    yield new Pos(start.x(), start.y() + h * 0.5, start.z());
                }
            };
        }

        Vec scale(double progress) {
            double p = Math.clamp(progress, 0.0, 1.0);
            return switch (mode) {
                case RADIAL_XZ, RADIAL_CENTERED_XZ ->
                        new Vec(Math.max(0.02, widthEnd * p), maxHeight, Math.max(0.02, maxLength * p));
                case LINEAR_FORWARD ->
                        new Vec(widthEnd, maxHeight, Math.max(0.02, maxLength * p));
                case WEDGE_FORWARD ->
                        new Vec(Math.max(0.02, widthEnd * p), maxHeight, Math.max(0.02, maxLength * p));
                case RING_BAND ->
                        new Vec(Math.max(0.02, widthStart + (widthEnd - widthStart) * p),
                                maxHeight, Math.max(0.02, maxLength * p));
                case SPHERE_3D -> {
                    double s = Math.max(0.02, widthEnd * p);
                    yield new Vec(s, s, s);
                }
                case CYLINDER_RISE ->
                        new Vec(widthEnd, Math.max(0.02, maxHeight * p), maxLength);
            };
        }

        boolean movesPosition() {
            return mode == FillMode.LINEAR_FORWARD || mode == FillMode.WEDGE_FORWARD
                    || mode == FillMode.RING_BAND || mode == FillMode.CYLINDER_RISE;
        }
    }

    private record WarningPart(Entity entity, Pos pos) {}

    private record VisualSet(List<OutlinePart> outlines, List<FillPart> fills, List<WarningPart> warnings,
                             int[] entityIds) {
        DestroyEntitiesPacket destroyPacket() {
            var list = new ArrayList<Integer>(entityIds.length);
            for (int id : entityIds) list.add(id);
            return new DestroyEntitiesPacket(list);
        }
    }

    private record ViewerState(long nextTick, boolean v3) {}

    private static final class Entry {
        final Area area;
        final long startTick, releaseTick;
        final String timerId;
        final Particle particle;
        final Map<Player, ViewerState> viewers = new HashMap<>();
        VisualSet v2Visuals;
        VisualSet v3Visuals;

        Entry(Area area, long startTick, int duration, Particle particle, String timerId) {
            this.area = area;
            this.startTick = startTick;
            this.releaseTick = startTick + Math.max(1, duration);
            this.particle = particle;
            this.timerId = timerId == null || timerId.isBlank() ? null : timerId;
        }

        double progress(long tick) {
            return Math.clamp((tick - startTick) / (double) Math.max(1L, releaseTick - startTick), 0d, 1d);
        }

        VisualSet visuals(boolean v3) {
            if (v3) {
                if (v3Visuals == null) v3Visuals = buildVisuals(area, true);
                return v3Visuals;
            }
            if (v2Visuals == null) v2Visuals = buildVisuals(area, false);
            return v2Visuals;
        }

        void close() {
            if (!viewers.isEmpty()) {
                DestroyEntitiesPacket destroyV2 = v2Visuals == null ? null : v2Visuals.destroyPacket();
                DestroyEntitiesPacket destroyV3 = v3Visuals == null ? null : v3Visuals.destroyPacket();
                for (var entry : viewers.entrySet()) {
                    Player player = entry.getKey();
                    if (!player.isOnline()) continue;
                    DestroyEntitiesPacket pkt = entry.getValue().v3 ? destroyV3 : destroyV2;
                    if (pkt != null) player.sendPacket(pkt);
                }
            }
            viewers.clear();
            v2Visuals = null;
            v3Visuals = null;
        }
    }

    private final List<Entry> entries = new ArrayList<>();
    private boolean disposed;

    static boolean showsTelegraph(Player player) {
        return player != null && PlayerSettings.enabled(player, PlayerSettingKey.ATTACK_TELEGRAPH_DISPLAY);
    }

    synchronized void start(Area area, long tick, int duration, Particle particle, String timerId) {
        if (disposed || area == null) return;
        String key = timerId == null || timerId.isBlank() ? null : timerId;
        // 同一 timerId（または通常攻撃の未指定スロット）だけを差し替え、異なるタイマーの同時予告は保持する。
        for (Iterator<Entry> it = entries.iterator(); it.hasNext(); ) {
            Entry existing = it.next();
            if (key == null ? existing.timerId == null : key.equals(existing.timerId)) {
                existing.close();
                it.remove();
            }
        }
        while (entries.size() >= MAX_ACTIVE_ENTRIES) {
            entries.removeFirst().close();
        }
        entries.add(new Entry(area, tick, duration, particle, key));
    }

    synchronized void cancel(String id) {
        if (id == null || id.isBlank()) return;
        for (Iterator<Entry> it = entries.iterator(); it.hasNext(); ) {
            Entry entry = it.next();
            if (id.equals(entry.timerId)) {
                entry.close();
                it.remove();
            }
        }
    }

    synchronized List<String> activeTimerIds() {
        if (entries.isEmpty()) return List.of();
        var ids = new ArrayList<String>(entries.size());
        for (Entry entry : entries) {
            if (entry.timerId != null) ids.add(entry.timerId);
        }
        return ids;
    }

    synchronized void sync(Collection<? extends Player> tracking, Instance world, Predicate<Player> ready, long tick) {
        sync(tracking, world, ready, ignored -> false, tick);
    }

    synchronized void sync(Collection<? extends Player> tracking, Instance world,
                           Predicate<Player> ready, Predicate<Player> v3Ready, long tick) {
        if (entries.isEmpty()) return;
        for (Iterator<Entry> it = entries.iterator(); it.hasNext(); ) {
            Entry entry = it.next();
            if (tick >= entry.releaseTick) {
                entry.close();
                it.remove();
                continue;
            }
            if ((tick - entry.startTick) % 4 == 0) {
                entry.area.particles(world, entry.particle, MobTelegraph::showsTelegraph);
            }
            entry.viewers.entrySet().removeIf(pair -> {
                Player player = pair.getKey();
                ViewerState state = pair.getValue();
                boolean eligible = tracking.contains(player) && player.isOnline() && player.getInstance() == world
                        && !BedrockInventoryBridge.isBedrock(player)
                        && ready.test(player) && showsTelegraph(player)
                        && state.v3 == v3Ready.test(player);
                if (eligible) return false;
                if (player.isOnline()) {
                    VisualSet vis = state.v3 ? entry.v3Visuals : entry.v2Visuals;
                    if (vis != null) player.sendPacket(vis.destroyPacket());
                }
                return true;
            });
            for (var player : tracking) {
                if (!player.isOnline() || player.getInstance() != world || BedrockInventoryBridge.isBedrock(player)
                        || !ready.test(player) || !showsTelegraph(player)) continue;
                boolean useV3 = v3Ready.test(player);
                ViewerState state = entry.viewers.get(player);
                VisualSet vis = entry.visuals(useV3);
                if (state == null) {
                    // 出現直後は補間の始点がないため、途中参加者にも現在の進捗を送ってから補間する。
                    entry.viewers.put(player, new ViewerState(tick + 1, useV3));
                    double progress = entry.progress(tick);
                    var packets = new ArrayList<SendablePacket>(vis.entityIds.length * 3);
                    for (var out : vis.outlines) {
                        spawn(packets, out.entity, out.pos, out.entity.getMetadataPacket());
                    }
                    for (var fill : vis.fills) {
                        spawn(packets, fill.entity, fill.position(progress), fillState(fill, progress, 0));
                    }
                    for (var warn : vis.warnings) {
                        spawn(packets, warn.entity, warn.pos, warningState(warn.entity, progress, 0));
                    }
                    player.sendPackets(packets);
                } else if (tick >= state.nextTick) {
                    long until = Math.min(entry.releaseTick, tick + MAX_INTERPOLATION);
                    int duration = (int) (until - tick);
                    entry.viewers.put(player, new ViewerState(until, useV3));
                    double progress = entry.progress(until);
                    var packets = new ArrayList<SendablePacket>(vis.fills.size() * 2 + vis.warnings.size());
                    for (var fill : vis.fills) {
                        packets.add(fillState(fill, progress, duration));
                        if (fill.movesPosition()) {
                            packets.add(new EntityTeleportPacket(fill.entity.getEntityId(),
                                    fill.position(progress), Vec.ZERO, 0, false));
                        }
                    }
                    for (var warn : vis.warnings) {
                        packets.add(warningState(warn.entity, progress, duration));
                    }
                    player.sendPackets(packets);
                }
            }
        }
    }

    synchronized void dispose() {
        disposed = true;
        close();
    }

    synchronized void close() {
        for (Entry entry : entries) {
            entry.close();
        }
        entries.clear();
    }

    private static VisualSet buildVisuals(Area area, boolean v3) {
        var outList = new ArrayList<OutlinePart>();
        var fillList = new ArrayList<FillPart>();
        var warnList = new ArrayList<WarningPart>();
        switch (area.shape) {
            case CIRCLE -> {
                Pos center = area.center(area.length, .045);
                outList.add(new OutlinePart(
                        display("astralrecord:mob_telegraph_circle", new Vec(area.width, 1, area.length)), center));
                fillList.add(new FillPart(
                        display("astralrecord:mob_telegraph_circle_fill", Vec.ONE),
                        FillMode.RADIAL_XZ, area.origin, Vec.ZERO, area.width, area.width, 1.0, area.length, .065));
                double warnSize = Math.min(.85, area.width * .55);
                warnList.add(new WarningPart(warning(warnSize, false), center.add(0, .05, 0).withPitch(-90)));
            }
            case LANE -> {
                Pos center = area.center(area.length, .045);
                outList.add(new OutlinePart(
                        display("astralrecord:mob_telegraph_lane", new Vec(area.width, 1, area.length)), center));
                fillList.add(new FillPart(
                        display("astralrecord:mob_telegraph_lane_fill", Vec.ONE),
                        FillMode.LINEAR_FORWARD, area.origin, area.direction,
                        area.width * .78, area.width * .78, 1.0, area.length, .065));
                double warnSize = Math.min(.85, Math.min(area.width, area.length) * .55);
                warnList.add(new WarningPart(warning(warnSize, false), center.add(0, .05, 0).withPitch(-90)));
            }
            case RECT -> {
                Pos center = area.center(area.length, .045);
                outList.add(new OutlinePart(
                        display("astralrecord:mob_telegraph_lane", new Vec(area.width, 1, area.length)), center));
                fillList.add(new FillPart(
                        display("astralrecord:mob_telegraph_lane_fill", Vec.ONE),
                        FillMode.RADIAL_CENTERED_XZ, area.origin, area.direction,
                        area.width * .88, area.width * .88, 1.0, area.length * .88, .065));
                double warnSize = Math.min(.85, Math.min(area.width, area.length) * .55);
                warnList.add(new WarningPart(warning(warnSize, false), center.add(0, .05, 0).withPitch(-90)));
            }
            case CONE -> buildConeVisuals(area, v3, outList, fillList, warnList);
            case RING -> buildRingVisuals(area, v3, outList, fillList, warnList);
            case CROSS -> buildCrossVisuals(area, outList, fillList, warnList);
            case SPHERE -> buildSphereVisuals(area, v3, outList, fillList, warnList);
            case CYLINDER -> buildCylinderVisuals(area, v3, outList, fillList, warnList);
            case BEAM -> buildBeamVisuals(area, v3, outList, fillList, warnList);
            case CUBOID -> buildCuboidVisuals(area, v3, outList, fillList, warnList);
        }
        var ids = new ArrayList<Integer>(outList.size() + fillList.size() + warnList.size());
        for (var p : outList) ids.add(p.entity.getEntityId());
        for (var p : fillList) ids.add(p.entity.getEntityId());
        for (var p : warnList) ids.add(p.entity.getEntityId());
        return new VisualSet(outList, fillList, warnList, ids.stream().mapToInt(Integer::intValue).toArray());
    }

    private static void buildConeVisuals(Area area, boolean v3, List<OutlinePart> outList,
                                         List<FillPart> fillList, List<WarningPart> warnList) {
        double radius = area.length;
        double halfAngle = area.angle * 0.5;
        double borderW = Math.clamp(radius * 0.08, 0.22, 0.34);

        // 左右の境界辺（重なり点の Z-fighting を避けるためわずかに高さを分ける）
        Vec leftDir = rotateY(area.direction, -halfAngle);
        Vec rightDir = rotateY(area.direction, halfAngle);
        outList.add(laneOutline(area.origin, leftDir, borderW, radius, .045));
        outList.add(laneOutline(area.origin, rightDir, borderW, radius, .046));

        // 外弧を弦セグメントで滑らかに縁取る（隣接セグメントごとに高さを 0.001m ずらす）
        int arcSegs = Math.clamp((int) Math.ceil(area.angle / 18.0), 3, 12);
        Vec prev = area.origin.add(leftDir.mul(radius));
        for (int i = 1; i <= arcSegs; i++) {
            double deg = -halfAngle + (area.angle * i) / arcSegs;
            Vec next = area.origin.add(rotateY(area.direction, deg).mul(radius));
            outList.add(segmentOutline(prev, next, borderW, borderW * 0.35, .048 + (i % 2) * 0.001));
            prev = next;
        }

        // 扇形内部を隙間なく埋める三角形セクター群（v3 は専用 wedge モデルで重なりゼロ）
        int sectors = Math.clamp((int) Math.ceil(area.angle / 24.0), 1, 15);
        double sectorAngle = area.angle / sectors;
        double halfSectorRad = Math.toRadians(sectorAngle * 0.5);
        double wedgeLen = radius * Math.cos(halfSectorRad);
        double wedgeWidth = 2.0 * radius * Math.sin(halfSectorRad);
        String surfaceModel = v3 ? "astralrecord:mob_telegraph_wedge" : "astralrecord:mob_telegraph_lane";
        String fillModel = v3 ? "astralrecord:mob_telegraph_wedge_fill" : "astralrecord:mob_telegraph_lane_fill";
        for (int i = 0; i < sectors; i++) {
            double deg = -halfAngle + sectorAngle * (i + 0.5);
            Vec dir = rotateY(area.direction, deg);
            if (v3) {
                Pos basePos = new Pos(area.origin.x(), area.origin.y() + .041 + (i % 3) * 0.0005, area.origin.z())
                        .add(dir.mul(wedgeLen * 0.5)).withDirection(dir);
                outList.add(new OutlinePart(display(surfaceModel, new Vec(wedgeWidth, 1, wedgeLen)), basePos));
                fillList.add(new FillPart(
                        display(fillModel, Vec.ONE),
                        FillMode.WEDGE_FORWARD, area.origin, dir,
                        wedgeWidth, wedgeWidth, 1.0, wedgeLen, .062 + (i % 3) * 0.0005));
            } else {
                // v2 フォールバック: 扇形境界内に収まる密な矩形帯で隙間を最小化
                double startOff = Math.min(radius * 0.25, 0.35);
                double fitW = Math.clamp(2.0 * startOff * Math.sin(halfSectorRad) * 1.4, 0.22, wedgeWidth * 0.85);
                Vec rayStart = area.origin.add(dir.mul(startOff));
                fillList.add(new FillPart(
                        display(fillModel, Vec.ONE),
                        FillMode.RING_BAND, rayStart, dir,
                        fitW, wedgeWidth * 0.92, 1.0, Math.max(0.2, wedgeLen - startOff), .062 + (i % 3) * 0.0008));
            }
        }

        double warnSize = Math.clamp(radius * 0.32, 0.45, 0.85);
        Vec warnVec = area.origin.add(area.direction.mul(radius * 0.55));
        Pos warnPos = new Pos(warnVec.x(), area.origin.y() + .095, warnVec.z()).withPitch(-90);
        warnList.add(new WarningPart(warning(warnSize, false), warnPos));
    }

    private static void buildRingVisuals(Area area, boolean v3, List<OutlinePart> outList,
                                         List<FillPart> fillList, List<WarningPart> warnList) {
        double outer = area.width * 0.5;
        double inner = area.innerRadius;
        double band = Math.max(0.1, outer - inner);

        // 内周・外周の境界リング（v3 は 1 Entity の完全円枠、v2 は多角弦リング）
        if (v3) {
            outList.add(new OutlinePart(
                    display("astralrecord:mob_telegraph_ring_border", new Vec(outer * 2.0, 1, outer * 2.0)),
                    new Pos(area.origin.x(), area.origin.y() + .046, area.origin.z())));
            outList.add(new OutlinePart(
                    display("astralrecord:mob_telegraph_ring_border", new Vec(inner * 2.0, 1, inner * 2.0)),
                    new Pos(area.origin.x(), area.origin.y() + .049, area.origin.z())));
        } else {
            double outerBorder = Math.clamp(band * 0.14, 0.24, 0.42);
            int outerSegs = Math.clamp((int) Math.round(outer * 2.6), 14, 24);
            addRingBorder(outList, area.origin, Math.max(inner + 0.05, outer - outerBorder * 0.5),
                    outerSegs, outerBorder, .046);
            double innerBorder = Math.clamp(band * 0.12, 0.22, 0.36);
            int innerSegs = Math.clamp((int) Math.round(inner * 3.2), 12, 20);
            double innerVertexRadius = Math.min(outer - 0.05,
                    (inner + innerBorder * 0.5) / Math.cos(Math.PI / innerSegs));
            addRingBorder(outList, area.origin, innerVertexRadius, innerSegs, innerBorder, .049);
        }

        // 内周接線から外周まで隙間ゼロで面を敷き詰める（安全円 r < inner へ 1px も侵入しない）
        int sectors = 16;
        double halfSectorRad = Math.PI / sectors;
        double cosHalf = Math.cos(halfSectorRad);
        double sinHalf = Math.sin(halfSectorRad);
        String surfaceModel = v3 ? "astralrecord:mob_telegraph_surface" : "astralrecord:mob_telegraph_lane";
        String fillModel = v3 ? "astralrecord:mob_telegraph_surface_fill" : "astralrecord:mob_telegraph_lane_fill";

        // 内外比が大きい広範囲奥義（例: 2.6m〜18.0m）は 2 帯に分割して隣接重なりを抑えつつ全面を均一に塗る
        double[] bandEdges = (outer / Math.max(0.25, inner)) > 2.8
                ? new double[]{ inner, Math.sqrt(inner * outer), outer }
                : new double[]{ inner, outer };
        for (int b = 0; b < bandEdges.length - 1; b++) {
            double rA = b == 0 ? bandEdges[b] : bandEdges[b] * cosHalf;
            double rB = bandEdges[b + 1];
            double segLen = Math.max(0.15, rB * cosHalf - rA);
            double segWidth = 2.0 * rB * sinHalf;
            double baseLift = .038 + b * 0.002;
            for (int i = 0; i < sectors; i++) {
                double rad = (i * Math.PI * 2.0) / sectors;
                Vec dir = new Vec(Math.cos(rad), 0.0, Math.sin(rad));
                Pos center = new Pos(area.origin.x(), area.origin.y() + baseLift + (i % 4) * 0.0005, area.origin.z())
                        .add(dir.mul(rA + segLen * 0.5)).withDirection(dir);
                outList.add(new OutlinePart(display(surfaceModel, new Vec(segWidth, 1, segLen)), center));
            }
        }

        // 内周から外周へ向かって隙間なく全面が拡がる充填波
        double fillMaxLen = Math.max(0.15, outer * cosHalf - inner);
        double fillWStart = 2.0 * inner * sinHalf;
        double fillWEnd = 2.0 * outer * sinHalf;
        for (int i = 0; i < sectors; i++) {
            double rad = (i * Math.PI * 2.0) / sectors;
            Vec dir = new Vec(Math.cos(rad), 0.0, Math.sin(rad));
            Vec start = area.origin.add(dir.mul(inner));
            fillList.add(new FillPart(
                    display(fillModel, Vec.ONE),
                    FillMode.RING_BAND, start, dir,
                    fillWStart, fillWEnd, 1.0, fillMaxLen, .062 + (i % 4) * 0.0005));
        }

        // 広範囲リングでもボス部屋の壁外へ出ないよう、警告マークは安全地帯の外縁付近に配置する
        double warnR = inner + Math.min(band * 0.5, 3.0);
        double warnSize = Math.clamp(band * 0.42, 0.52, 0.85);
        for (int i = 0; i < 4; i++) {
            double rad = i * Math.PI * 0.5;
            Pos warnPos = new Pos(
                    area.origin.x() + Math.cos(rad) * warnR,
                    area.origin.y() + .095,
                    area.origin.z() + Math.sin(rad) * warnR).withPitch(-90);
            warnList.add(new WarningPart(warning(warnSize, false), warnPos));
        }
    }

    private static void buildCrossVisuals(Area area, List<OutlinePart> outList,
                                          List<FillPart> fillList, List<WarningPart> warnList) {
        Vec right = ScriptCommandCodec.rightVector(area.direction);
        Pos centerA = new Pos(area.origin.x(), area.origin.y() + .045, area.origin.z()).withDirection(area.direction);
        Pos centerB = new Pos(area.origin.x(), area.origin.y() + .047, area.origin.z()).withDirection(right);
        outList.add(new OutlinePart(display("astralrecord:mob_telegraph_lane", new Vec(area.width, 1, area.length)), centerA));
        outList.add(new OutlinePart(display("astralrecord:mob_telegraph_lane", new Vec(area.width, 1, area.length)), centerB));
        fillList.add(new FillPart(
                display("astralrecord:mob_telegraph_lane_fill", Vec.ONE),
                FillMode.RADIAL_CENTERED_XZ, area.origin, area.direction,
                area.width * .82, area.width * .82, 1.0, area.length, .065));
        fillList.add(new FillPart(
                display("astralrecord:mob_telegraph_lane_fill", Vec.ONE),
                FillMode.RADIAL_CENTERED_XZ, area.origin, right,
                area.width * .82, area.width * .82, 1.0, area.length, .067));
        double warnSize = Math.min(.85, area.width * .6);
        warnList.add(new WarningPart(warning(warnSize, false),
                new Pos(area.origin.x(), area.origin.y() + .095, area.origin.z()).withPitch(-90)));
    }

    private static void buildSphereVisuals(Area area, boolean v3, List<OutlinePart> outList,
                                           List<FillPart> fillList, List<WarningPart> warnList) {
        Pos center = new Pos(area.origin.x(), area.origin.y(), area.origin.z());
        if (v3) {
            outList.add(new OutlinePart(
                    display("astralrecord:mob_telegraph_sphere", new Vec(area.width, area.width, area.width)), center));
            fillList.add(new FillPart(
                    display("astralrecord:mob_telegraph_sphere_fill", Vec.ONE),
                    FillMode.SPHERE_3D, area.origin, Vec.ZERO, area.width, area.width, area.width, area.width, 0.0));
        } else {
            outList.add(new OutlinePart(display("astralrecord:mob_telegraph_circle", new Vec(area.width, 1, area.width)), center));
            outList.add(new OutlinePart(display("astralrecord:mob_telegraph_circle", new Vec(area.width, 1, area.width), ROT_X_90), center));
            outList.add(new OutlinePart(display("astralrecord:mob_telegraph_circle", new Vec(area.width, 1, area.width), ROT_Z_90), center));
            fillList.add(new FillPart(display("astralrecord:mob_telegraph_circle_fill", Vec.ONE),
                    FillMode.RADIAL_XZ, area.origin, Vec.ZERO, area.width, area.width, 1.0, area.width, 0.0));
            fillList.add(new FillPart(display("astralrecord:mob_telegraph_circle_fill", Vec.ONE, ROT_X_90),
                    FillMode.RADIAL_XZ, area.origin, Vec.ZERO, area.width, area.width, 1.0, area.width, 0.0));
            fillList.add(new FillPart(display("astralrecord:mob_telegraph_circle_fill", Vec.ONE, ROT_Z_90),
                    FillMode.RADIAL_XZ, area.origin, Vec.ZERO, area.width, area.width, 1.0, area.width, 0.0));
        }
        double warnSize = Math.clamp(area.width * 0.28, 0.45, 0.85);
        warnList.add(new WarningPart(warning(warnSize, true), center));
    }

    private static void buildCylinderVisuals(Area area, boolean v3, List<OutlinePart> outList,
                                             List<FillPart> fillList, List<WarningPart> warnList) {
        Pos bottom = new Pos(area.origin.x(), area.origin.y() + .045, area.origin.z());
        Pos mid = new Pos(area.origin.x(), area.origin.y() + area.height * 0.5, area.origin.z());
        if (v3) {
            outList.add(new OutlinePart(
                    display("astralrecord:mob_telegraph_cylinder", new Vec(area.width, area.height, area.width)), mid));
            fillList.add(new FillPart(
                    display("astralrecord:mob_telegraph_cylinder_fill", Vec.ONE),
                    FillMode.CYLINDER_RISE, area.origin, Vec.ZERO,
                    area.width * .92, area.width * .92, area.height, area.width * .92, 0.0));
        } else {
            Pos top = new Pos(area.origin.x(), area.origin.y() + area.height, area.origin.z());
            outList.add(new OutlinePart(display("astralrecord:mob_telegraph_circle", new Vec(area.width, 1, area.width)), bottom));
            outList.add(new OutlinePart(display("astralrecord:mob_telegraph_circle", new Vec(area.width, 1, area.width)), top));
            outList.add(new OutlinePart(display("astralrecord:mob_telegraph_lane", new Vec(area.width, 1, area.height), ROT_X_90), mid));
            outList.add(new OutlinePart(display("astralrecord:mob_telegraph_lane", new Vec(area.width, 1, area.height), ROT_X_90), mid.withYaw(90f)));
            fillList.add(new FillPart(display("astralrecord:mob_telegraph_circle_fill", Vec.ONE),
                    FillMode.RADIAL_XZ, area.origin, Vec.ZERO, area.width, area.width, 1.0, area.width, .065));
        }
        double warnSize = Math.clamp(area.width * 0.35, 0.45, 0.85);
        warnList.add(new WarningPart(warning(warnSize, true), mid));
    }

    private static void buildBeamVisuals(Area area, boolean v3, List<OutlinePart> outList,
                                         List<FillPart> fillList, List<WarningPart> warnList) {
        // 3D 軌道ビーム（弓の射線など）：発動者の照準点からピッチ角・ヨー角込みで 3D 空間へ伸ばす
        Pos center = new Pos(area.origin.x(), area.origin.y(), area.origin.z())
                .add(area.direction.mul(area.length * 0.5)).withDirection(area.direction);
        if (v3) {
            outList.add(new OutlinePart(
                    display("astralrecord:mob_telegraph_beam", new Vec(area.width, area.width, area.length)), center));
            fillList.add(new FillPart(
                    display("astralrecord:mob_telegraph_beam_fill", Vec.ONE),
                    FillMode.LINEAR_FORWARD, area.origin, area.direction,
                    area.width * .82, area.width * .82, area.width * .82, area.length, 0.0));
        } else {
            outList.add(new OutlinePart(
                    display("astralrecord:mob_telegraph_lane", new Vec(area.width, 1, area.length)), center));
            outList.add(new OutlinePart(
                    display("astralrecord:mob_telegraph_lane", new Vec(area.width, 1, area.length), ROT_Z_90), center));
            fillList.add(new FillPart(
                    display("astralrecord:mob_telegraph_lane_fill", Vec.ONE),
                    FillMode.LINEAR_FORWARD, area.origin, area.direction,
                    area.width * .78, area.width * .78, 1.0, area.length, 0.0));
            fillList.add(new FillPart(
                    display("astralrecord:mob_telegraph_lane_fill", Vec.ONE, ROT_Z_90),
                    FillMode.LINEAR_FORWARD, area.origin, area.direction,
                    area.width * .78, area.width * .78, 1.0, area.length, 0.0));
        }
        double warnDist = Math.min(area.length * 0.5, 4.0);
        Vec warnVec = area.origin.add(area.direction.mul(warnDist));
        double warnSize = Math.clamp(area.width * 0.55, 0.32, 0.72);
        warnList.add(new WarningPart(warning(warnSize, true), new Pos(warnVec.x(), warnVec.y(), warnVec.z())));
    }

    private static void buildCuboidVisuals(Area area, boolean v3, List<OutlinePart> outList,
                                           List<FillPart> fillList, List<WarningPart> warnList) {
        Pos center = new Pos(area.origin.x(), area.origin.y(), area.origin.z())
                .add(area.direction.mul(area.length * 0.5)).withDirection(area.direction);
        if (v3) {
            outList.add(new OutlinePart(
                    display("astralrecord:mob_telegraph_cuboid", new Vec(area.width, area.height, area.length)), center));
            fillList.add(new FillPart(
                    display("astralrecord:mob_telegraph_cuboid_fill", Vec.ONE),
                    FillMode.LINEAR_FORWARD, area.origin, area.direction,
                    area.width * .88, area.width * .88, area.height * .88, area.length, 0.0));
        } else {
            Vec rightAxis = right3D(area.direction);
            Vec right = rightAxis.mul(area.width * 0.5);
            Vec up = rightAxis.cross(area.direction).normalize().mul(area.height * 0.5);
            outList.add(new OutlinePart(
                    display("astralrecord:mob_telegraph_lane", new Vec(area.width, 1, area.length)), center.sub(up)));
            outList.add(new OutlinePart(
                    display("astralrecord:mob_telegraph_lane", new Vec(area.width, 1, area.length)), center.add(up)));
            outList.add(new OutlinePart(
                    display("astralrecord:mob_telegraph_lane", new Vec(area.height, 1, area.length), ROT_Z_90), center.sub(right)));
            outList.add(new OutlinePart(
                    display("astralrecord:mob_telegraph_lane", new Vec(area.height, 1, area.length), ROT_Z_90), center.add(right)));
            fillList.add(new FillPart(
                    display("astralrecord:mob_telegraph_lane_fill", Vec.ONE),
                    FillMode.LINEAR_FORWARD, area.origin, area.direction,
                    area.width * .82, area.width * .82, 1.0, area.length, 0.0));
            fillList.add(new FillPart(
                    display("astralrecord:mob_telegraph_lane_fill", Vec.ONE, ROT_Z_90),
                    FillMode.LINEAR_FORWARD, area.origin, area.direction,
                    area.height * .82, area.height * .82, 1.0, area.length, 0.0));
        }
        double warnSize = Math.clamp(Math.min(area.width, area.height) * 0.5, 0.4, 0.85);
        warnList.add(new WarningPart(warning(warnSize, true), new Pos(center.x(), center.y(), center.z())));
    }

    private static void addRingBorder(List<OutlinePart> outList, Vec origin, double radius,
                                      int segments, double borderWidth, double baseLift) {
        Vec prev = new Vec(origin.x() + radius, origin.y(), origin.z());
        for (int i = 1; i <= segments; i++) {
            double rad = (i * Math.PI * 2.0) / segments;
            Vec next = new Vec(origin.x() + Math.cos(rad) * radius, origin.y(), origin.z() + Math.sin(rad) * radius);
            outList.add(segmentOutline(prev, next, borderWidth, borderWidth * 0.28, baseLift + (i % 2) * 0.001));
            prev = next;
        }
    }

    private static OutlinePart laneOutline(Vec start, Vec dir, double width, double length, double lift) {
        Vec flat = ScriptCommandCodec.normalizeOrDefault(dir.withY(0), new Vec(0, 0, 1));
        Pos center = new Pos(start.x(), start.y() + lift, start.z()).add(flat.mul(length * 0.5)).withDirection(flat);
        return new OutlinePart(display("astralrecord:mob_telegraph_lane", new Vec(width, 1, length)), center);
    }

    private static OutlinePart segmentOutline(Vec from, Vec to, double width, double overlap, double lift) {
        Vec delta = to.sub(from).withY(0);
        double dist = delta.length();
        Vec dir = ScriptCommandCodec.normalizeOrDefault(delta, new Vec(0, 0, 1));
        double len = Math.max(0.15, dist + overlap);
        Vec mid = from.add(to).mul(0.5);
        Pos center = new Pos(mid.x(), from.y() + lift, mid.z()).withDirection(dir);
        return new OutlinePart(display("astralrecord:mob_telegraph_lane", new Vec(width, 1, len)), center);
    }

    private static void ring3D(Instance world, Vec center, Vec axisA, Vec axisB, double radius, int points,
                               Particle particle, Predicate<Player> filter) {
        for (int i = 0; i < points; i++) {
            double rad = (i * Math.PI * 2.0) / points;
            Vec pt = center.add(axisA.mul(Math.cos(rad) * radius)).add(axisB.mul(Math.sin(rad) * radius));
            SkillVisuals.point(world, pt, particle, filter);
        }
    }

    static Vec right3D(Vec forward) {
        Vec ref = Math.abs(forward.y()) > 0.95 ? new Vec(0, 0, 1) : new Vec(0, 1, 0);
        return ScriptCommandCodec.normalizeOrDefault(forward.cross(ref), new Vec(1, 0, 0));
    }

    private static Vec rotateY(Vec dir, double degrees) {
        double rad = Math.toRadians(degrees);
        double c = Math.cos(rad);
        double s = Math.sin(rad);
        return ScriptCommandCodec.normalizeOrDefault(
                new Vec(dir.x() * c - dir.z() * s, 0.0, dir.x() * s + dir.z() * c),
                new Vec(0, 0, 1));
    }

    private static void spawn(List<SendablePacket> packets, Entity entity, Pos at, SendablePacket state) {
        packets.add(new SpawnEntityPacket(entity.getEntityId(), entity.getUuid(), entity.getEntityType(),
                at, at.yaw(), 0, Vec.ZERO));
        packets.add(state);
        // 出現時の角度は 1/256 回転刻み。長い帯や 3D ビームがずれないよう正確な角度を送る。
        if (at.yaw() != 0 || at.pitch() != 0) {
            packets.add(new EntityTeleportPacket(entity.getEntityId(), at, Vec.ZERO, 0, false));
        }
    }

    private static SendablePacket fillState(FillPart fill, double progress, int duration) {
        fill.entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
            meta.setTransformationInterpolationStartDelta(0);
            meta.setTransformationInterpolationDuration(duration);
            meta.setPosRotInterpolationDuration(duration);
            meta.setScale(fill.scale(progress));
        });
        return fill.entity.getMetadataPacket();
    }

    private static Entity warning(double size, boolean billboard3d) {
        var display = new Entity(EntityType.TEXT_DISPLAY);
        display.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setText(WARNING);
            meta.setUseDefaultBackground(false);
            meta.setBackgroundColor(0);
            meta.setBillboardRenderConstraints(billboard3d
                    ? AbstractDisplayMeta.BillboardConstraints.CENTER
                    : AbstractDisplayMeta.BillboardConstraints.FIXED);
            meta.setBrightness(15, 15);
            meta.setViewRange(1.5f);
            // 8px の字形 (1px = 0.025m) を予告の中央に置き、細い帯でも外にはみ出させない。
            meta.setScale(new Vec(size / .2));
            meta.setTranslation(new Vec(0, -size * .5, 0));
        });
        return display;
    }

    private static SendablePacket warningState(Entity warning, double progress, int duration) {
        warning.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setTransformationInterpolationStartDelta(0);
            meta.setTransformationInterpolationDuration(duration);
            // 透過度をクライアントで補間し、シェーダーへ充填と同じ進捗を渡す。
            meta.setTextOpacity((byte) Math.round(144 + 111 * progress));
        });
        return warning.getMetadataPacket();
    }

    private static Entity display(String model, Vec scale) {
        return display(model, scale, null);
    }

    private static Entity display(String model, Vec scale, float[] leftRotation) {
        var display = new Entity(EntityType.ITEM_DISPLAY);
        display.setNoGravity(true);
        display.editEntityMeta(ItemDisplayMeta.class, meta -> {
            meta.setItemStack(ItemStack.of(Material.PAPER).with(DataComponents.ITEM_MODEL, model));
            meta.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.FIXED);
            meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
            meta.setViewRange(1.5f);
            meta.setBrightness(15, 15);
            meta.setScale(scale);
            if (leftRotation != null) meta.setLeftRotation(leftRotation);
        });
        return display;
    }
}
