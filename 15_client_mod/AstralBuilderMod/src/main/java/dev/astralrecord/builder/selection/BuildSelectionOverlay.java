package dev.astralrecord.builder.selection;

import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** サーバーで設定した Pos1 / Pos2 の選択範囲を軽量キャッシュで 3D 枠線描画するオーバーレイ。 */
public final class BuildSelectionOverlay {
    private static final GizmoStyle POS1_STYLE = GizmoStyle.strokeAndFill(0xFF4ADE80, 3.0f, 0x384ADE80);
    private static final GizmoStyle POS2_STYLE = GizmoStyle.strokeAndFill(0xFF38BDF8, 3.0f, 0x3838BDF8);
    private static final GizmoStyle BOX_STYLE = GizmoStyle.strokeAndFill(0xFFF59E0B, 2.5f, 0x16F59E0B);
    private static final int GRID_LINE = 0x88FCD34D;
    private static final int MAX_DIVISIONS_PER_AXIS = 8;

    private record CachedGeometry(BlockPos pos1, BlockPos pos2, AABB box, List<Vec3> gridPoints) {}

    private static volatile CachedGeometry cached;

    private BuildSelectionOverlay() {}

    public static void register() {
        PayloadTypeRegistry.clientboundPlay().register(BuildSelectionPayload.TYPE, BuildSelectionPayload.CODEC);
        ClientPlayNetworking.registerGlobalReceiver(BuildSelectionPayload.TYPE, (payload, context) ->
                update(payload == null ? BuildSelectionPayload.EMPTY : payload));
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> clear());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> clear());
        LevelRenderEvents.BEFORE_GIZMOS.register(BuildSelectionOverlay::render);
    }

    public static void clear() {
        cached = null;
    }

    public static void setLocal(BlockPos p1, BlockPos p2) {
        update(new BuildSelectionPayload(p1, p2));
    }

    private static void update(BuildSelectionPayload selection) {
        if (selection == null || selection.isEmpty()) {
            cached = null;
            return;
        }
        BlockPos p1 = selection.pos1();
        BlockPos p2 = selection.pos2();
        if (p1 == null || p2 == null) {
            cached = new CachedGeometry(p1, p2, null, List.of());
            return;
        }
        double minX = Math.min(p1.getX(), p2.getX());
        double minY = Math.min(p1.getY(), p2.getY());
        double minZ = Math.min(p1.getZ(), p2.getZ());
        double maxX = Math.max(p1.getX(), p2.getX()) + 1.0;
        double maxY = Math.max(p1.getY(), p2.getY()) + 1.0;
        double maxZ = Math.max(p1.getZ(), p2.getZ()) + 1.0;
        AABB box = new AABB(minX, minY, minZ, maxX, maxY, maxZ);
        List<Vec3> lines = buildGridLines(minX, minY, minZ, maxX, maxY, maxZ);
        cached = new CachedGeometry(p1, p2, box, lines);
    }

    private static void render(LevelRenderContext context) {
        CachedGeometry geom = cached;
        if (geom == null) return;
        try (var ignored = context.levelRenderer().collectPerFrameRenderThreadGizmos()) {
            if (geom.pos1() != null) {
                Gizmos.cuboid(geom.pos1(), 0.008f, POS1_STYLE);
            }
            if (geom.pos2() != null) {
                Gizmos.cuboid(geom.pos2(), 0.008f, POS2_STYLE);
            }
            if (geom.box() != null) {
                Gizmos.cuboid(geom.box(), BOX_STYLE);
                List<Vec3> pts = geom.gridPoints();
                for (int i = 0; i + 1 < pts.size(); i += 2) {
                    Gizmos.line(pts.get(i), pts.get(i + 1), GRID_LINE, 1.0f);
                }
            }
        }
    }

    private static List<Vec3> buildGridLines(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        int stepX = axisStep((int) Math.ceil(maxX - minX));
        int stepY = axisStep((int) Math.ceil(maxY - minY));
        int stepZ = axisStep((int) Math.ceil(maxZ - minZ));
        List<Vec3> pts = new ArrayList<>();
        for (double x = minX + stepX; x < maxX; x += stepX) {
            addSegment(pts, x, minY, minZ, x, minY, maxZ);
            addSegment(pts, x, maxY, minZ, x, maxY, maxZ);
            addSegment(pts, x, minY, minZ, x, maxY, minZ);
            addSegment(pts, x, minY, maxZ, x, maxY, maxZ);
        }
        for (double y = minY + stepY; y < maxY; y += stepY) {
            addSegment(pts, minX, y, minZ, maxX, y, minZ);
            addSegment(pts, minX, y, maxZ, maxX, y, maxZ);
            addSegment(pts, minX, y, minZ, minX, y, maxZ);
            addSegment(pts, maxX, y, minZ, maxX, y, maxZ);
        }
        for (double z = minZ + stepZ; z < maxZ; z += stepZ) {
            addSegment(pts, minX, minY, z, maxX, minY, z);
            addSegment(pts, minX, maxY, z, maxX, maxY, z);
            addSegment(pts, minX, minY, z, minX, maxY, z);
            addSegment(pts, maxX, minY, z, maxX, maxY, z);
        }
        return List.copyOf(pts);
    }

    private static void addSegment(List<Vec3> pts, double x1, double y1, double z1, double x2, double y2, double z2) {
        pts.add(new Vec3(x1, y1, z1));
        pts.add(new Vec3(x2, y2, z2));
    }

    private static int axisStep(int span) {
        return Math.max(1, (int) Math.ceil((double) span / MAX_DIVISIONS_PER_AXIS));
    }
}
