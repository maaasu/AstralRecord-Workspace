package dev.astralrecord.server.feature.skill.effect;

import java.util.ArrayList;
import java.util.List;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.metadata.display.BlockDisplayMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;

/** 魔法の短命なブロック表示をまとめて解放する。 */
public final class MagicDisplays implements AutoCloseable {
    private final Instance instance;
    private final List<Entity> entities = new ArrayList<>();

    public MagicDisplays(Instance instance) {
        this.instance = instance;
    }

    public Entity add(Vec point, Block block, Vec scale, double yaw, double tilt) {
        if (!instance.isChunkLoaded(point)) return null;
        var entity = new Entity(EntityType.BLOCK_DISPLAY);
        entity.setNoGravity(true);
        entity.setHasPhysics(false);
        var display = (BlockDisplayMeta) entity.getEntityMeta();
        display.setBlockState(block);
        display.setPosRotInterpolationDuration(1);
        display.setTransformationInterpolationDuration(2);
        display.setScale(scale);
        display.setTranslation(scale.mul(-0.5));
        rotate(display, yaw, tilt);
        entities.add(entity);
        entity.setInstance(instance, point.asPos());
        return entity;
    }

    public void update(Entity entity, Vec point, double yaw, double tilt) {
        if (entity == null || entity.isRemoved() || entity.getInstance() != instance
                || !instance.isChunkLoaded(point)) return;
        rotate((BlockDisplayMeta) entity.getEntityMeta(), yaw, tilt);
        entity.teleport(point.asPos());
    }

    private static void rotate(BlockDisplayMeta display, double yaw, double tilt) {
        double yawSin = Math.sin(yaw / 2);
        double yawCos = Math.cos(yaw / 2);
        double tiltSin = Math.sin(tilt / 2);
        double tiltCos = Math.cos(tilt / 2);
        display.setLeftRotation(new float[]{(float) (yawCos * tiltSin), (float) (yawSin * tiltCos),
                (float) (-yawSin * tiltSin), (float) (yawCos * tiltCos)});
    }

    @Override public void close() {
        for (var entity : entities) entity.remove();
        entities.clear();
    }
}
