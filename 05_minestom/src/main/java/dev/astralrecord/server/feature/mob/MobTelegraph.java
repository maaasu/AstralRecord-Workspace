package dev.astralrecord.server.feature.mob;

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
 * Mob・Boss 共通の攻撃予告。全員に粒子、対応 Java パックには床の外枠・充填・シェーダー発光する警告を重ねる。
 * 円・直線帯・扇形・ドーナツリングの 4 系統と複数同時予告に対応し、表示用 Entity はパケットのみで扱う。
 */
final class MobTelegraph {
    // 既存の警告字形。ワールド空間のこの色だけをテキストシェーダーで発光させる。
    private static final Component WARNING = Component.text("\uE003", TextColor.color(0xFE5030))
            .font(Key.key("astralrecord", "mob_overhead"));
    private static final int MAX_INTERPOLATION = 59;
    private static final int MAX_ACTIVE_ENTRIES = 16;

    enum Shape { CIRCLE, LANE, CONE, RING }

    /** 当たり判定の形状と寸法を固定し、描画と命中検査で共有する。 */
    record Area(Shape shape, Vec origin, Vec direction, double width, double length,
                double innerRadius, double angle) {
        static Area circle(Vec center, double radius) {
            double r = Math.max(0.25, radius);
            return new Area(Shape.CIRCLE, center, Vec.ZERO, r * 2, r * 2, 0.0, 360.0);
        }

        static Area lane(Vec start, Vec direction, double width, double length) {
            Vec flat = ScriptCommandCodec.normalizeOrDefault(direction.withY(0), new Vec(0, 0, 1));
            return new Area(Shape.LANE, start, flat, Math.max(0.3, width), Math.max(0.4, length), 0.0, 0.0);
        }

        static Area cone(Vec origin, Vec direction, double radius, double angle) {
            double r = Math.max(0.3, radius);
            double clampedAngle = Math.clamp(angle, 5.0, 360.0);
            if (clampedAngle >= 350.0) return circle(origin, r);
            Vec flat = ScriptCommandCodec.normalizeOrDefault(direction.withY(0), new Vec(0, 0, 1));
            return new Area(Shape.CONE, origin, flat, r * 2, r, 0.0, clampedAngle);
        }

        static Area ring(Vec origin, double innerRadius, double outerRadius) {
            double outer = Math.max(0.4, outerRadius);
            double inner = Math.max(0.0, innerRadius);
            if (inner <= 0.2 || inner >= outer - 0.1) return circle(origin, outer);
            return new Area(Shape.RING, origin, new Vec(0, 0, 1), outer * 2, outer * 2, inner, 360.0);
        }

        boolean contains(Pos feet) {
            Vec delta = feet.asVec().sub(origin).withY(0);
            return switch (shape) {
                case CIRCLE -> delta.lengthSquared() <= width * width / 4;
                case LANE -> {
                    double along = delta.dot(direction);
                    yield along >= 0 && along <= length
                            && Math.abs(delta.x() * direction.z() - delta.z() * direction.x()) <= width / 2;
                }
                case CONE -> {
                    double distSq = delta.lengthSquared();
                    if (distSq > length * length) yield false;
                    if (distSq < 1.0e-4) yield true;
                    yield delta.normalize().dot(direction) >= Math.cos(Math.toRadians(angle / 2.0));
                }
                case RING -> {
                    double distSq = delta.lengthSquared();
                    double outer = width / 2;
                    yield distSq >= innerRadius * innerRadius && distSq <= outer * outer;
                }
            };
        }

        /** 集団戦でも粒子数が射程に比例して増えないよう、各辺の点数を抑えて描画する。 */
        void particles(Instance world, Particle particle) {
            var ground = origin.add(0, .15, 0);
            switch (shape) {
                case CIRCLE -> SkillVisuals.ring(world, ground, width / 2, 14, particle);
                case LANE -> {
                    Vec side = ScriptCommandCodec.rightVector(direction).mul(width / 2);
                    Vec end = ground.add(direction.mul(length));
                    double step = Math.max(.8, length / 12);
                    SkillVisuals.line(world, ground.add(side), end.add(side), step, particle);
                    SkillVisuals.line(world, ground.sub(side), end.sub(side), step, particle);
                    SkillVisuals.point(world, ground, particle);
                    SkillVisuals.point(world, end, particle);
                }
                case CONE -> {
                    Vec right = ScriptCommandCodec.rightVector(direction);
                    SkillVisuals.arc(world, ground, direction, right, length, -angle / 2.0, angle / 2.0, 14, particle);
                    double step = Math.max(.65, length / 8);
                    Vec leftEdge = rotateY(direction, -angle / 2.0);
                    Vec rightEdge = rotateY(direction, angle / 2.0);
                    SkillVisuals.line(world, ground, ground.add(leftEdge.mul(length)), step, particle);
                    SkillVisuals.line(world, ground, ground.add(rightEdge.mul(length)), step, particle);
                }
                case RING -> {
                    double outer = width / 2;
                    SkillVisuals.ring(world, ground, outer, Math.clamp(Math.round(outer * 3.0), 14, 28), particle);
                    SkillVisuals.ring(world, ground, innerRadius, Math.clamp(Math.round(innerRadius * 3.0), 12, 22), particle);
                }
            }
        }

        Pos center(double reach, double lift) {
            Pos at = new Pos(origin.x(), origin.y() + lift, origin.z());
            return shape == Shape.LANE ? at.add(direction.mul(reach / 2)).withDirection(direction) : at;
        }
    }

    private record OutlinePart(Entity entity, Pos pos) {}

    private record FillPart(Entity entity, Vec start, Vec direction, double width, double maxLength,
                            double lift, boolean radialCircle) {
        double reach(double progress) {
            return Math.max(.02, maxLength * progress);
        }

        Pos position(double reach) {
            Pos base = new Pos(start.x(), start.y() + lift, start.z());
            return radialCircle ? base : base.add(direction.mul(reach / 2)).withDirection(direction);
        }

        Vec scale(double reach) {
            return radialCircle ? new Vec(reach, 1, reach) : new Vec(width, 1, reach);
        }
    }

    private record WarningPart(Entity entity, Pos pos) {}

    private static final class Entry {
        final Area area;
        final long startTick, releaseTick;
        final String timerId;
        final Particle particle;
        final Map<Player, Long> viewers = new HashMap<>();
        List<OutlinePart> outlines;
        List<FillPart> fills;
        List<WarningPart> warnings;
        int[] entityIds;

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

        void ensureVisuals() {
            if (outlines != null) return;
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
                            area.origin, Vec.ZERO, area.width, area.length, .065, true));
                    double warnSize = Math.min(.85, area.width * .55);
                    warnList.add(new WarningPart(warning(warnSize), center.add(0, .05, 0).withPitch(-90)));
                }
                case LANE -> {
                    Pos center = area.center(area.length, .045);
                    outList.add(new OutlinePart(
                            display("astralrecord:mob_telegraph_lane", new Vec(area.width, 1, area.length)), center));
                    fillList.add(new FillPart(
                            display("astralrecord:mob_telegraph_lane_fill", Vec.ONE),
                            area.origin, area.direction, area.width * .78, area.length, .065, false));
                    double warnSize = Math.min(.85, Math.min(area.width, area.length) * .55);
                    warnList.add(new WarningPart(warning(warnSize), center.add(0, .05, 0).withPitch(-90)));
                }
                case CONE -> buildConeVisuals(area, outList, fillList, warnList);
                case RING -> buildRingVisuals(area, outList, fillList, warnList);
            }
            this.outlines = outList;
            this.fills = fillList;
            this.warnings = warnList;
            var ids = new ArrayList<Integer>(outList.size() + fillList.size() + warnList.size());
            for (var p : outList) ids.add(p.entity.getEntityId());
            for (var p : fillList) ids.add(p.entity.getEntityId());
            for (var p : warnList) ids.add(p.entity.getEntityId());
            this.entityIds = ids.stream().mapToInt(Integer::intValue).toArray();
        }

        DestroyEntitiesPacket destroyPacket() {
            var list = new ArrayList<Integer>(entityIds.length);
            for (int id : entityIds) list.add(id);
            return new DestroyEntitiesPacket(list);
        }

        void close() {
            if (entityIds != null && !viewers.isEmpty()) {
                var destroy = destroyPacket();
                for (var player : viewers.keySet()) {
                    if (player.isOnline()) player.sendPacket(destroy);
                }
            }
            viewers.clear();
            outlines = null;
            fills = null;
            warnings = null;
            entityIds = null;
        }
    }

    private final List<Entry> entries = new ArrayList<>();
    private boolean disposed;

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
        if (entries.isEmpty()) return;
        for (Iterator<Entry> it = entries.iterator(); it.hasNext(); ) {
            Entry entry = it.next();
            if (tick >= entry.releaseTick) {
                entry.close();
                it.remove();
                continue;
            }
            if ((tick - entry.startTick) % 4 == 0) entry.area.particles(world, entry.particle);
            entry.viewers.keySet().removeIf(player -> {
                if (tracking.contains(player) && player.isOnline() && player.getInstance() == world
                        && ready.test(player)) return false;
                if (player.isOnline() && entry.entityIds != null) player.sendPacket(entry.destroyPacket());
                return true;
            });
            for (var player : tracking) {
                if (!player.isOnline() || player.getInstance() != world || BedrockInventoryBridge.isBedrock(player)
                        || !ready.test(player)) continue;
                Long aimed = entry.viewers.get(player);
                if (aimed == null) {
                    entry.ensureVisuals();
                    // 出現直後は補間の始点がないため、途中参加者にも現在の進捗を送ってから補間する。
                    entry.viewers.put(player, tick + 1);
                    double progress = entry.progress(tick);
                    var packets = new ArrayList<SendablePacket>(entry.entityIds.length * 3);
                    for (var out : entry.outlines) {
                        spawn(packets, out.entity, out.pos, out.entity.getMetadataPacket());
                    }
                    for (var fill : entry.fills) {
                        double reach = fill.reach(progress);
                        spawn(packets, fill.entity, fill.position(reach), fillState(fill, reach, 0));
                    }
                    for (var warn : entry.warnings) {
                        spawn(packets, warn.entity, warn.pos, warningState(warn.entity, progress, 0));
                    }
                    player.sendPackets(packets);
                } else if (tick >= aimed) {
                    long until = Math.min(entry.releaseTick, tick + MAX_INTERPOLATION);
                    int duration = (int) (until - tick);
                    entry.viewers.put(player, until);
                    double progress = entry.progress(until);
                    var packets = new ArrayList<SendablePacket>(entry.fills.size() * 2 + entry.warnings.size());
                    for (var fill : entry.fills) {
                        double reach = fill.reach(progress);
                        packets.add(fillState(fill, reach, duration));
                        if (!fill.radialCircle) {
                            packets.add(new EntityTeleportPacket(fill.entity.getEntityId(),
                                    fill.position(reach), Vec.ZERO, 0, false));
                        }
                    }
                    for (var warn : entry.warnings) {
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

    private static void buildConeVisuals(Area area, List<OutlinePart> outList,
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

        // 扇形内部を原点側から外弧へ向かって放射状に充填する（各レイの始点・幅を左右境界の内側へ厳密収容）
        int rays = area.angle < 30.0 ? 1 : Math.clamp((int) Math.round(area.angle / 24.0), 3, 7);
        double targetWidth = Math.clamp(radius * Math.toRadians(area.angle / rays) * 0.45, 0.18, 0.65);
        for (int i = 0; i < rays; i++) {
            double deg = rays == 1 ? 0.0 : -halfAngle * 0.62 + (area.angle * 0.62 * i) / (rays - 1);
            double edgeGapRad = Math.toRadians(Math.max(2.0, halfAngle - Math.abs(deg)));
            double sinEdge = Math.sin(edgeGapRad);
            // 始点距離は境界までの余裕を確保しつつ射程の 45% を上限とし、幅もその始点で絶対にはみ出さない値に抑える
            double minStart = Math.max(0.28, (targetWidth * 0.5) / Math.max(0.05, sinEdge));
            double startOffset = Math.min(radius * 0.45, minStart);
            double maxFitWidth = 2.0 * startOffset * sinEdge * 0.92;
            double rayWidth = Math.clamp(Math.min(targetWidth, maxFitWidth), 0.12, 0.65);
            double maxLen = Math.max(0.20, radius - startOffset);
            Vec rayDir = rotateY(area.direction, deg);
            Vec rayStart = area.origin.add(rayDir.mul(startOffset));
            fillList.add(new FillPart(
                    display("astralrecord:mob_telegraph_lane_fill", Vec.ONE),
                    rayStart, rayDir, rayWidth, maxLen, .065 + (i % 3) * 0.001, false));
        }

        double warnSize = Math.clamp(radius * 0.32, 0.45, 0.85);
        Vec warnVec = area.origin.add(area.direction.mul(radius * 0.55));
        Pos warnPos = new Pos(warnVec.x(), area.origin.y() + .095, warnVec.z()).withPitch(-90);
        warnList.add(new WarningPart(warning(warnSize), warnPos));
    }

    private static void buildRingVisuals(Area area, List<OutlinePart> outList,
                                         List<FillPart> fillList, List<WarningPart> warnList) {
        double outer = area.width * 0.5;
        double inner = area.innerRadius;
        double band = Math.max(0.1, outer - inner);

        // 外周円（枠の外縁が outer に一致するよう内側に半幅寄せる）
        double outerBorder = Math.clamp(band * 0.14, 0.24, 0.42);
        int outerSegs = Math.clamp((int) Math.round(outer * 2.6), 14, 24);
        addRingBorder(outList, area.origin, Math.max(inner + 0.05, outer - outerBorder * 0.5),
                outerSegs, outerBorder, .045);

        // 内周円（弦の中点でも安全地帯 inner へ食い込まないよう 1/cos(π/n) で外接補正）
        double innerBorder = Math.clamp(band * 0.12, 0.22, 0.36);
        int innerSegs = Math.clamp((int) Math.round(inner * 3.2), 12, 20);
        double innerVertexRadius = Math.min(outer - 0.05,
                (inner + innerBorder * 0.5) / Math.cos(Math.PI / innerSegs));
        addRingBorder(outList, area.origin, innerVertexRadius, innerSegs, innerBorder, .048);

        // 内周境界から外周へ向かって危険帯を放射状に充填する
        int rays = Math.clamp((int) Math.round(inner * 3.0), 8, 12);
        double rayWidth = Math.clamp(2.0 * inner * Math.sin(Math.PI / rays) * 0.72, 0.28, 1.1);
        for (int i = 0; i < rays; i++) {
            double rad = (i * Math.PI * 2.0) / rays;
            Vec dir = new Vec(Math.cos(rad), 0.0, Math.sin(rad));
            Vec start = area.origin.add(dir.mul(inner));
            fillList.add(new FillPart(
                    display("astralrecord:mob_telegraph_lane_fill", Vec.ONE),
                    start, dir, rayWidth, band, .065 + (i % 2) * 0.001, false));
        }

        // 危険帯の中央リング上 4 方向へシェーダー発光警告マークを配置（安全地帯の内側には置かない）
        double midR = (inner + outer) * 0.5;
        double warnSize = Math.clamp(band * 0.42, 0.48, 0.85);
        for (int i = 0; i < 4; i++) {
            double rad = i * Math.PI * 0.5;
            Pos warnPos = new Pos(
                    area.origin.x() + Math.cos(rad) * midR,
                    area.origin.y() + .095,
                    area.origin.z() + Math.sin(rad) * midR).withPitch(-90);
            warnList.add(new WarningPart(warning(warnSize), warnPos));
        }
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
        // 出現時の角度は 1/256 回転刻み。長い帯の端がずれないよう正確な角度を送る。
        if (at.yaw() != 0) packets.add(new EntityTeleportPacket(entity.getEntityId(), at, Vec.ZERO, 0, false));
    }

    private static SendablePacket fillState(FillPart fill, double reach, int duration) {
        fill.entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
            meta.setTransformationInterpolationStartDelta(0);
            meta.setTransformationInterpolationDuration(duration);
            meta.setPosRotInterpolationDuration(duration);
            meta.setScale(fill.scale(reach));
        });
        return fill.entity.getMetadataPacket();
    }

    private static Entity warning(double size) {
        var display = new Entity(EntityType.TEXT_DISPLAY);
        display.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setText(WARNING);
            meta.setUseDefaultBackground(false);
            meta.setBackgroundColor(0);
            meta.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.FIXED);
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
        var display = new Entity(EntityType.ITEM_DISPLAY);
        display.setNoGravity(true);
        display.editEntityMeta(ItemDisplayMeta.class, meta -> {
            meta.setItemStack(ItemStack.of(Material.PAPER).with(DataComponents.ITEM_MODEL, model));
            meta.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.FIXED);
            meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
            meta.setViewRange(1.5f);
            meta.setBrightness(15, 15);
            meta.setScale(scale);
        });
        return display;
    }
}
