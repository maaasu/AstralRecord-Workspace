package dev.astralrecord.server.feature.challenge.boss.morgras;

import java.util.List;
import net.minestom.server.component.DataComponents;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.CustomModelData;

/** 既存Javaパックのモルグラス本体用。数値とキーは旧MossZombiePackDisplayに合わせる。 */
public final class MorgrasJavaFrames {
    private static final String MODEL = "astralrecord:midgard_moss_zombie";
    private static final int LEVELS = MorgrasGait.LEVELS;
    private static final ItemStack[] NORMAL = palette(false);
    private static final ItemStack[] HURT = palette(true);

    private static final ItemStack[] RAISE = attack("raise", 9, false), RAISE_HURT = attack("raise", 9, true);
    private static final ItemStack[] SLAM = attack("slam", 5, false), SLAM_HURT = attack("slam", 5, true);

    private static final ItemStack[] ROAR = attack("roar", 3, false), ROAR_HURT = attack("roar", 3, true);

    private MorgrasJavaFrames() {}

    public static ItemStack frame(int gait, boolean hurt) {
        return (hurt ? HURT : NORMAL)[Math.clamp(gait, -LEVELS, LEVELS) + LEVELS];
    }

    public static ItemStack frame(int gait, boolean hurt, MorgrasAttackPose.Frame pose) {
        if (pose == null || pose.asset() == null) return frame(gait, hurt);
        var frames = switch (pose.asset()) {
            case "raise" -> hurt ? RAISE_HURT : RAISE;
            case "slam" -> hurt ? SLAM_HURT : SLAM;
            case "roar" -> hurt ? ROAR_HURT : ROAR;
            default -> null;
        };
        return frames == null ? frame(gait, hurt) : frames[Math.clamp(pose.index(), 0, frames.length - 1)];
    }

    private static ItemStack[] attack(String asset, int count, boolean hurt) {
        var frames = new ItemStack[count + 1];
        for (int i = 0; i <= count; i++) frames[i] = ItemStack.of(Material.PAPER).with(DataComponents.ITEM_MODEL, MODEL)
                .with(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(i == 0 ? List.of() : List.of((float)i),
                        hurt ? List.of(true) : List.of(), List.of(asset), List.of()));
        return frames;
    }

    private static ItemStack[] palette(boolean hurt) {
        var frames = new ItemStack[2 * LEVELS + 1];
        for (int gait = -LEVELS; gait <= LEVELS; gait++) {
            frames[gait + LEVELS] = ItemStack.of(Material.PAPER).with(DataComponents.ITEM_MODEL, MODEL)
                    .with(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(
                            gait == 0 ? List.of() : List.of((float) Math.abs(gait)),
                            hurt ? List.of(true) : List.of(),
                            gait == 0 ? List.of() : List.of(gait > 0 ? "walk_a" : "walk_b"), List.of()));
        }
        return frames;
    }
}
