package dev.astralrecord.server.feature.skill.tree.view;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.BlockVec;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.BlockChangePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;

/**
 * 全体俯瞰用の静的ベースタイル（4x4=16枚）と、解放済み・解放可能ノード／エッジの
 * 仮想床ブロックオーバーレイ（エンティティ0個、プレイヤー単位 BlockChangePacket のみ）を管理する。
 */
final class SkillTreeOverviewTiles {
    static final int GRID = 4;
    static final double TILE_BLOCKS = 32d;
    static final double HALF_SPAN = (GRID * TILE_BLOCKS) / 2d;
    static final double TILE_Y_OFFSET = 0.015;
    static final float VIEW_RANGE = 512f;
    static final int MAX_OVERLAY_NODES = 4096;
    static final int MAX_OVERLAY_EDGES = 4600;

    private static final String MODEL_TILE_PREFIX = "astralrecord:skilltree_tile_";
    // Minecraft ItemDisplayRenderer が内部で Y 軸 180° 回転を適用するため、静的タイル側で打ち消す。
    private static final float[] CANCEL_DISPLAY_Y_FLIP = new float[]{0f, 1f, 0f, 0f};

    private SkillTreeOverviewTiles() {}

    static List<Entity> spawnStaticTiles(Player player, Pos origin) {
        var tiles = new ArrayList<Entity>(GRID * GRID);
        var packets = new ArrayList<SendablePacket>(GRID * GRID * 2);
        for (int tz = 0; tz < GRID; tz++) {
            for (int tx = 0; tx < GRID; tx++) {
                double cx = origin.x() - HALF_SPAN + (tx + 0.5) * TILE_BLOCKS;
                double cz = origin.z() - HALF_SPAN + (tz + 0.5) * TILE_BLOCKS;
                var entity = flatDisplay(MODEL_TILE_PREFIX + tx + "_" + tz,
                        new Vec(TILE_BLOCKS, 1d, TILE_BLOCKS), CANCEL_DISPLAY_Y_FLIP);
                var at = new Pos(cx, origin.y() + TILE_Y_OFFSET, cz);
                tiles.add(entity);
                packets.add(new SpawnEntityPacket(entity.getEntityId(), entity.getUuid(), EntityType.ITEM_DISPLAY,
                        at, 0f, 0, Vec.ZERO));
                packets.add(entity.getMetadataPacket());
            }
        }
        if (player.isOnline()) player.sendPackets(packets);
        return tiles;
    }

    static void destroyTiles(Player player, List<Entity> tiles) {
        if (tiles.isEmpty()) return;
        if (player.isOnline()) {
            var ids = new ArrayList<Integer>(tiles.size());
            for (var tile : tiles) ids.add(tile.getEntityId());
            player.sendPacket(new DestroyEntitiesPacket(ids));
        }
        tiles.clear();
    }

    /** 解放済み・解放可能ノードおよび接続エッジから、床面 (y - 1) の仮想ブロック配色を計算する。 */
    static Map<BlockVec, Block> buildFloorOverlay(SkillTreeViewPlan plan, String world, SkillTreeViewPlan.View overlay) {
        var blocks = new HashMap<BlockVec, Block>();
        var priorities = new HashMap<BlockVec, Integer>();

        for (var edge : overlay.edges()) {
            var fromOpt = plan.positionOf(world, edge.sourceId());
            var toOpt = plan.positionOf(world, edge.targetId());
            if (fromOpt.isEmpty() || toOpt.isEmpty()) continue;
            var a = fromOpt.get();
            var b = toOpt.get();
            boolean unlocked = edge.connection() == SkillTreeViewPlan.Connection.UNLOCKED;
            var block = unlocked ? Block.GREEN_CONCRETE : Block.CYAN_CONCRETE;
            int priority = unlocked ? 2 : 1;
            double dx = b.x() - a.x(), dz = b.z() - a.z();
            double length = Math.hypot(dx, dz);
            int steps = Math.max(1, (int) Math.ceil(length * 2d));
            int floorY = (int) Math.floor(Math.min(a.y(), b.y())) - 1;
            for (int i = 1; i < steps; i++) {
                double t = (double) i / steps;
                int bx = (int) Math.floor(a.x() + dx * t);
                int bz = (int) Math.floor(a.z() + dz * t);
                putIfHigher(blocks, priorities, new BlockVec(bx, floorY, bz), block, priority);
            }
        }

        for (var node : overlay.nodes()) {
            var spec = nodeBlock(node);
            if (spec == null) continue;
            var p = node.position();
            var key = new BlockVec((int) Math.floor(p.x()), (int) Math.floor(p.y()) - 1, (int) Math.floor(p.z()));
            putIfHigher(blocks, priorities, key, spec.block(), spec.priority());
        }
        return blocks;
    }

    /** 差分だけ BlockChangePacket で送信し、不要になった仮想ブロックは実ワールドのブロックへ戻す。 */
    static void reconcileFloorOverlay(Player player, Instance instance, Map<BlockVec, Block> desired,
                                      Map<BlockVec, Block> sent) {
        if (!player.isOnline() || player.getInstance() != instance) return;
        var packets = new ArrayList<SendablePacket>();

        var removed = new ArrayList<BlockVec>();
        for (var pos : sent.keySet()) {
            if (!desired.containsKey(pos)) removed.add(pos);
        }
        for (var pos : removed) {
            sent.remove(pos);
            if (isViewerChunkLoaded(instance, player, pos)) {
                packets.add(new BlockChangePacket(pos, instance.getBlock(pos)));
            }
        }

        desired.forEach((pos, block) -> {
            if (block.equals(sent.get(pos))) return;
            if (!isViewerChunkLoaded(instance, player, pos)) return;
            sent.put(pos, block);
            packets.add(new BlockChangePacket(pos, block));
        });

        if (!packets.isEmpty()) player.sendPackets(packets);
    }

    /** 未送信（クライアント未受信チャンクだった）仮想ブロックを、受信済みになったタイミングで補完送信する。 */
    static void flushLoadedFloorOverlay(Player player, Instance instance, Map<BlockVec, Block> desired,
                                        Map<BlockVec, Block> sent) {
        if (sent.size() >= desired.size() || !player.isOnline() || player.getInstance() != instance) return;
        var packets = new ArrayList<SendablePacket>();
        desired.forEach((pos, block) -> {
            if (sent.containsKey(pos) || !isViewerChunkLoaded(instance, player, pos)) return;
            sent.put(pos, block);
            packets.add(new BlockChangePacket(pos, block));
        });
        if (!packets.isEmpty()) player.sendPackets(packets);
    }

    /** クライアントが新たに受信（または再受信）したチャンク内の仮想床ブロックを再送する。 */
    static void resendChunkFloorOverlay(Player player, Instance instance, int chunkX, int chunkZ,
                                        Map<BlockVec, Block> desired, Map<BlockVec, Block> sent) {
        if (desired.isEmpty() || !player.isOnline() || player.getInstance() != instance) return;
        var chunk = instance.getChunk(chunkX, chunkZ);
        if (chunk == null || !chunk.isLoaded() || !chunk.isViewer(player)) return;
        var packets = new ArrayList<SendablePacket>();
        desired.forEach((pos, block) -> {
            if (pos.chunkX() != chunkX || pos.chunkZ() != chunkZ) return;
            sent.put(pos, block);
            packets.add(new BlockChangePacket(pos, block));
        });
        if (!packets.isEmpty()) player.sendPackets(packets);
    }

    static void clearFloorOverlay(Player player, Instance instance, Map<BlockVec, Block> desired,
                                  Map<BlockVec, Block> sent) {
        if (!sent.isEmpty() && player.isOnline() && instance != null && player.getInstance() == instance) {
            var packets = new ArrayList<SendablePacket>(sent.size());
            for (var pos : sent.keySet()) {
                if (isViewerChunkLoaded(instance, player, pos)) {
                    packets.add(new BlockChangePacket(pos, instance.getBlock(pos)));
                }
            }
            if (!packets.isEmpty()) player.sendPackets(packets);
        }
        sent.clear();
        desired.clear();
    }

    private static boolean isViewerChunkLoaded(Instance instance, Player player, BlockVec pos) {
        var chunk = instance.getChunkAt(pos);
        return chunk != null && chunk.isLoaded() && chunk.isViewer(player);
    }

    private static void putIfHigher(Map<BlockVec, Block> blocks, Map<BlockVec, Integer> priorities,
                                    BlockVec pos, Block block, int priority) {
        Integer existing = priorities.get(pos);
        if (existing == null || priority > existing) {
            priorities.put(pos, priority);
            blocks.put(pos, block);
        }
    }

    private record BlockSpec(Block block, int priority) {}

    private static BlockSpec nodeBlock(SkillTreeViewPlan.Node node) {
        return switch (node.presentation()) {
            case UNLOCKED -> node.grantsSkill() ? new BlockSpec(Block.GOLD_BLOCK, 5) : new BlockSpec(Block.LIME_CONCRETE, 4);
            case AVAILABLE -> new BlockSpec(Block.LIGHT_BLUE_CONCRETE, 3);
            case INACTIVE, INACTIVE_CONDITION -> new BlockSpec(Block.ORANGE_CONCRETE, 3);
            case BLOCKED, CONDITION_BLOCKED -> null;
        };
    }

    private static Entity flatDisplay(String model, Vec scale, float[] rotation) {
        var entity = new Entity(EntityType.ITEM_DISPLAY);
        entity.setNoGravity(true);
        entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
            meta.setItemStack(ItemStack.of(Material.PAPER).with(DataComponents.ITEM_MODEL, model));
            meta.setDisplayContext(ItemDisplayMeta.DisplayContext.NONE);
            meta.setBillboardRenderConstraints(BillboardConstraints.FIXED);
            meta.setBrightness(15, 15);
            meta.setViewRange(VIEW_RANGE);
            meta.setScale(scale);
            if (rotation != null) meta.setLeftRotation(rotation);
        });
        return entity;
    }
}
