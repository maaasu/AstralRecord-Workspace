package dev.astralrecord.server.feature.challenge.boss.sunbird;

import java.util.function.Predicate;
import net.minestom.server.coordinate.Vec;

/** 旧版の会場中心からの6地点を、詠唱を中断せず順番に巡る。 */
public final class SunbirdTeleport {
    private static final long INTERVAL = 240, RETRY_TICKS = 20;
    private final Vec home;
    private long next;
    private int index;

    public SunbirdTeleport(Vec home, long firstPulse) {
        this.home = home;
        next = firstPulse + INTERVAL;
    }

    public Vec poll(long now, boolean canRunAi, boolean scripted, boolean nearbyTarget, Predicate<Vec> loaded) {
        if (!canRunAi || now < next) return null;
        if (scripted || !nearbyTarget) {
            next = now + RETRY_TICKS;
            return null;
        }
        double angle = Math.TAU * index / 6;
        var destination = home.add(7 * Math.cos(angle), 0, 7 * Math.sin(angle));
        if (!loaded.test(destination)) {
            next = now + RETRY_TICKS;
            return null;
        }
        index = (index + 1) % 6;
        next = now + INTERVAL;
        return destination;
    }
}
