package dev.astralrecord.builder.selection;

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

/** サーバーで設定した Pos1 / Pos2 の選択範囲をワールド内に 3D 枠線描画するオーバーレイ。 */
public final class BuildSelectionOverlay {
    private static final int POS1_STROKE = 0xFF4ADE80;
    private static final int POS1_FILL = 0x384ADE80;
    private static final int POS2_STROKE = 0xFF38BDF8;
    private static final int POS2_FILL = 0x3838BDF8;
    private static final int BOX_STROKE = 0xFFF59E0B;
    private static final int BOX_FILL = 0x16F59E0B;
    private static final int GRID_LINE = 0x88FCD34D;

    private static volatile BuildSelectionPayload current = BuildSelectionPayload.EMPTY;

    private BuildSelectionOverlay() {}

    public static void register() {
        PayloadTypeRegistry.clientboundPlay().register(BuildSelectionPayload.TYPE, BuildSelectionPayload.CODEC);
        ClientPlayNetworking.registerGlobalReceiver(BuildSelectionPayload.TYPE, (payload, context) ->
                current = payload == null ? BuildSelectionPayload.EMPTY : payload);
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> clear());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> clear());
        LevelRenderEvents.BEFORE_GIZMOS.register(BuildSelectionOverlay::render);
    }

    public static void clear() {
        current = BuildSelectionPayload.EMPTY;
    }

    public static void setLocal(BlockPos p1, BlockPos p2) {
        current = new BuildSelectionPayload(p1, p2);
    }

    private static void render(LevelRenderContext context) {
        BuildSelectionPayload selection = current;
        if (selection == null || selection.isEmpty()) {
            return;
        }
        try (var ignored = context.levelRenderer().collectPerFrameRenderThreadGizmos()) {
            BlockPos p1 = selection.pos1();
            BlockPos p2 = selection.pos2();
            if (p1 != null) {
                Gizmos.cuboid(p1, 0.008f, GizmoStyle.strokeAndFill(POS1_STROKE, 3.0f, POS1_FILL));
            }
            if (p2 != null) {
                Gizmos.cuboid(p2, 0.008f, GizmoStyle.strokeAndFill(POS2_STROKE, 3.0f, POS2_FILL));
            }
            if (p1 != null && p2 != null) {
                double minX = Math.min(p1.getX(), p2.getX());
                double minY = Math.min(p1.getY(), p2.getY());
                double minZ = Math.min(p1.getZ(), p2.getZ());
                double maxX = Math.max(p1.getX(), p2.getX()) + 1.0;
                double maxY = Math.max(p1.getY(), p2.getY()) + 1.0;
                double maxZ = Math.max(p1.getZ(), p2.getZ()) + 1.0;
                Gizmos.cuboid(new AABB(minX, minY, minZ, maxX, maxY, maxZ),
                        GizmoStyle.strokeAndFill(BOX_STROKE, 2.5f, BOX_FILL));
                drawFaceGrid(minX, minY, minZ, maxX, maxY, maxZ);
            }
        }
    }

    private static void drawFaceGrid(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        double maxSpan = Math.max(maxX - minX, Math.max(maxY - minY, maxZ - minZ));
        int step = gridStep((int) Math.ceil(maxSpan));
        // X 方向の分割線（上下・前後面）
        for (double x = minX + step; x < maxX; x += step) {
            Gizmos.line(new Vec3(x, minY, minZ), new Vec3(x, minY, maxZ), GRID_LINE, 1.0f);
            Gizmos.line(new Vec3(x, maxY, minZ), new Vec3(x, maxY, maxZ), GRID_LINE, 1.0f);
            Gizmos.line(new Vec3(x, minY, minZ), new Vec3(x, maxY, minZ), GRID_LINE, 1.0f);
            Gizmos.line(new Vec3(x, minY, maxZ), new Vec3(x, maxY, maxZ), GRID_LINE, 1.0f);
        }
        // Y 方向の分割線（4 側面）
        for (double y = minY + step; y < maxY; y += step) {
            Gizmos.line(new Vec3(minX, y, minZ), new Vec3(maxX, y, minZ), GRID_LINE, 1.0f);
            Gizmos.line(new Vec3(minX, y, maxZ), new Vec3(maxX, y, maxZ), GRID_LINE, 1.0f);
            Gizmos.line(new Vec3(minX, y, minZ), new Vec3(minX, y, maxZ), GRID_LINE, 1.0f);
            Gizmos.line(new Vec3(maxX, y, minZ), new Vec3(maxX, y, maxZ), GRID_LINE, 1.0f);
        }
        // Z 方向の分割線（上下・左右面）
        for (double z = minZ + step; z < maxZ; z += step) {
            Gizmos.line(new Vec3(minX, minY, z), new Vec3(maxX, minY, z), GRID_LINE, 1.0f);
            Gizmos.line(new Vec3(minX, maxY, z), new Vec3(maxX, maxY, z), GRID_LINE, 1.0f);
            Gizmos.line(new Vec3(minX, minY, z), new Vec3(minX, maxY, z), GRID_LINE, 1.0f);
            Gizmos.line(new Vec3(maxX, minY, z), new Vec3(maxX, maxY, z), GRID_LINE, 1.0f);
        }
    }

    private static int gridStep(int span) {
        if (span <= 16) return 1;
        if (span <= 48) return 2;
        if (span <= 128) return 4;
        if (span <= 256) return 8;
        return 16;
    }
}
