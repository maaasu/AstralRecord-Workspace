package dev.astralrecord.server.feature.inventory.item;

import net.minestom.server.coordinate.Point;

/** 開封中の距離・残り時間だけを判定する。所持品の確定はこのクラスで行わない。 */
public record BundleOpenWindow(Point start, long startTick, long durationTicks) {
    private static final double CANCEL_DISTANCE_SQUARED = 0.2 * 0.2;

    public BundleOpenWindow {
        if (durationTicks <= 0) throw new IllegalArgumentException("durationTicks");
    }

    public boolean moved(Point current) {
        return start.distanceSquared(current) > CANCEL_DISTANCE_SQUARED;
    }

    public boolean finished(long currentTick) {
        return currentTick - startTick >= durationTicks;
    }

    public float progress(long currentTick) {
        return (float) Math.clamp((double) (currentTick - startTick) / durationTicks, 0d, 1d);
    }
}
