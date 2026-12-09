package dev.astralrecord.server.feature.challenge.boss.selenea;

import java.util.List;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.CustomModelData;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;

/** Existing pack model with visual scale relative to the old 1.25 combat carrier. */
public final class SeleneaBodyModel {
    public static final double COMBAT_SCALE=1.25;
    private static final TextColor IMMUNE=TextColor.color(0xff97ff), HURT=TextColor.color(0xff6666);
    private final List<List<ItemStack>> items=List.of(items(null),items(IMMUNE),items(HURT));
    private final Entity display=new Entity(EntityType.ITEM_DISPLAY);

    public SeleneaBodyModel() {
        display.setNoGravity(true);
        display.editEntityMeta(ItemDisplayMeta.class,meta -> {
            meta.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.FIXED);
            meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
            meta.setViewRange(2f);
        });
    }

    public Entity actor() { return display; }

    public Entity update(Pose pose,long tick,double nativeScale,boolean immunity,boolean hurt,boolean discontinuity) {
        double scale = Double.isFinite(nativeScale) && nativeScale>0 ? nativeScale/COMBAT_SCALE : 1;
        int tint=hurt?2:immunity?1:0;
        var item=items.get(tint).get(pose.frame(tick));
        display.setGlowing(immunity);
        display.editEntityMeta(ItemDisplayMeta.class,meta -> {
            meta.setPosRotInterpolationDuration(discontinuity?0:5);
            meta.setGlowColorOverride(immunity?0xff97ff:-1);
            meta.setScale(new Vec(scale));
            meta.setItemStack(item);
        });
        return display;
    }

    public SpawnEntityPacket spawn(Pos origin) {
        var pos=origin.withPitch(0);
        return new SpawnEntityPacket(display.getEntityId(),display.getUuid(),EntityType.ITEM_DISPLAY,pos,pos.yaw(),0,Vec.ZERO);
    }

    private static List<ItemStack> items(TextColor tint) {
        return java.util.stream.IntStream.range(0,7).mapToObj(frame -> ItemStack.of(Material.PAPER)
                .with(DataComponents.ITEM_MODEL,"astralrecord:selenea")
                .with(DataComponents.CUSTOM_MODEL_DATA,new CustomModelData(List.of((float)frame),List.of(),List.of(),
                        tint==null?List.of():List.of(tint)))).toList();
    }

    public enum Pose {
        IDLE(0), MOVE(1), CAST(2), ATTACK(3), RECOVERY(4);
        public final int bedrock;
        Pose(int bedrock) { this.bedrock=bedrock; }

        public int frame(long tick) {
            int phase=(int)(Math.max(0,tick)/5%2);
            return switch(this) {
                case IDLE -> 0;
                case MOVE -> 1+phase;
                case CAST -> 3+phase;
                case ATTACK -> 5;
                case RECOVERY -> 6;
            };
        }
    }
}
