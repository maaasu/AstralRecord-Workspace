package dev.astralrecord.server.feature.world.builder;

import dev.astralrecord.server.feature.world.builder.BuilderEdits.Region;
import java.util.ArrayList;
import java.util.List;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.BlockDisplayMeta;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;

/** 選択した本人にだけ送る半透明の建築ガイド。座標は選択した両端のブロック全体を含む。 */
public final class BuilderSelectionPreview {
    private static final double MARGIN = 1.0 / 64.0;
    private static final double EDGE = 1.0 / 16.0;

    private final List<Integer> ids = new ArrayList<>(13);
    private Region displayed;
    private boolean displayedBoth;
    private boolean displayedBedrock;
    private Pos anchor;
    private Vec cornerOffsets;

    public synchronized void show(Player player, Region bounds, boolean complete, boolean bedrock) {
        Pos viewer = player.getPosition();
        Vec offsets = bedrock ? new Vec(
                cornerOffset(bounds.min().x(), bounds.max().x(), viewer.x()),
                cornerOffset(bounds.min().y(), bounds.max().y(), viewer.y() + player.getEyeHeight()),
                cornerOffset(bounds.min().z(), bounds.max().z(), viewer.z())) : Vec.ZERO;
        if (bounds.equals(displayed) && complete == displayedBoth && bedrock == displayedBedrock
                && offsets.equals(cornerOffsets) && viewer.distanceSquared(anchor) < 128 * 128) return;
        clear(player);
        anchor = new Pos(viewer.blockX(), viewer.blockY(), viewer.blockZ());
        displayed = bounds;
        displayedBoth = complete;
        displayedBedrock = bedrock;
        cornerOffsets = offsets;
        if (bedrock) {
            for (double x : corners(bounds.min().x(), bounds.max().x(), offsets.x()))
                for (double y : corners(bounds.min().y(), bounds.max().y(), offsets.y()))
                    for (double z : corners(bounds.min().z(), bounds.max().z(), offsets.z())) {
                        var glass = new Entity(EntityType.FALLING_BLOCK);
                        glass.setNoGravity(true);
                        spawn(player, glass, new Pos(x + .5, y, z + .5), Block.LIGHT_BLUE_STAINED_GLASS.stateId());
                    }
            return;
        }

        double x = bounds.min().x() - MARGIN, y = bounds.min().y() - MARGIN, z = bounds.min().z() - MARGIN;
        double width = (double) bounds.max().x() + 1 + MARGIN - x;
        double height = (double) bounds.max().y() + 1 + MARGIN - y;
        double depth = (double) bounds.max().z() + 1 + MARGIN - z;
        glass(player, Block.LIGHT_BLUE_STAINED_GLASS, x, y, z, width, height, depth);
        if (!complete) return;
        for (int i = 0; i < 2; i++) {
            for (int j = 0; j < 2; j++) {
                glass(player, Block.CYAN_STAINED_GLASS, x, y + i * height - EDGE / 2, z + j * depth - EDGE / 2,
                        width, EDGE, EDGE);
                glass(player, Block.CYAN_STAINED_GLASS, x + i * width - EDGE / 2, y, z + j * depth - EDGE / 2,
                        EDGE, height, EDGE);
                glass(player, Block.CYAN_STAINED_GLASS, x + i * width - EDGE / 2, y + j * height - EDGE / 2, z,
                        EDGE, EDGE, depth);
            }
        }
    }

    private static double cornerOffset(int min, int max, double eye) {
        // 厚みが1ブロックの軸では、見ている側の面を実ブロックの外に出す。
        if (min != max) return 0;
        return eye < min + .5 ? -MARGIN : MARGIN;
    }

    private static double[] corners(int min, int max, double offset) {
        return min == max ? new double[]{min + offset} : new double[]{min - MARGIN, max + MARGIN};
    }

    private void glass(Player player, Block block, double x, double y, double z, double w, double h, double d) {
        var entity = new Entity(EntityType.BLOCK_DISPLAY);
        entity.editEntityMeta(BlockDisplayMeta.class, meta -> {
            meta.setBlockState(block);
            meta.setTranslation(new Vec(x - anchor.x(), y - anchor.y(), z - anchor.z()));
            meta.setScale(new Vec(w, h, d));
            meta.setBrightness(15, 15);
            meta.setViewRange(8);
        });
        spawn(player, entity, anchor, 0);
    }

    private void spawn(Player player, Entity entity, Pos at, int data) {
        ids.add(entity.getEntityId());
        player.sendPacket(new SpawnEntityPacket(entity.getEntityId(), entity.getUuid(), entity.getEntityType(),
                at, 0f, data, Vec.ZERO));
        player.sendPacket(entity.getMetadataPacket());
    }

    public synchronized void clear(Player player) {
        if (!ids.isEmpty() && player.isOnline()) player.sendPacket(new DestroyEntitiesPacket(List.copyOf(ids)));
        ids.clear();
        displayed = null;
        anchor = null;
    }
}
