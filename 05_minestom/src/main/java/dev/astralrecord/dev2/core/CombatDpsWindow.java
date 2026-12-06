package dev.astralrecord.dev2.core;

import java.util.ArrayDeque;

/** Owner-tick-only clock and sample window, matching Paper's displayed DPS contract. */
final class CombatDpsWindow {
    private static final long SECOND = 1_000_000_000L;
    private static final long SAMPLE_WINDOW = 10 * SECOND;
    private final ArrayDeque<Sample> samples = new ArrayDeque<>();

    void record(long now, double applied) {
        if (!Double.isFinite(applied) || applied <= 0) return;
        // Paper retains one second when recording, samples up to ten seconds when reading,
        // then divides by ten even for the first hit.
        prune(now, SECOND);
        samples.addLast(new Sample(now, applied));
    }

    double perSecond(long now) {
        prune(now, SAMPLE_WINDOW);
        double total = 0;
        for (var sample : samples) total += sample.amount();
        return total / 10.0;
    }

    private void prune(long now, long window) {
        while (!samples.isEmpty() && now - samples.peekFirst().at() > window) samples.removeFirst();
    }

    private record Sample(long at, double amount) {}
}
