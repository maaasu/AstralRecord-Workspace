package dev.astralrecord.server.feature.challenge.boss.morgras;

/** Existing V3 pack frames, including the last three warning ticks leading into the hit. */
public final class MorgrasAttackPose {
    public record Frame(String asset, int index, int bedrockMotion) {}
    public static final Frame IDLE = new Frame(null, 0, 0);

    private MorgrasAttackPose() {}

    public static Frame warning(long age, long remaining) {
        if (remaining <= 0) return impact(10);
        if (remaining <= 3) return new Frame("raise", 10 - (int)remaining, 2);
        int rise = (int)Math.min(6, Math.max(0, age)) + 1;
        return new Frame("raise", rise <= 6 ? rise : 0, 1);
    }

    public static Frame roar(long age, long remaining) {
        if (remaining <= 0) return IDLE;
        int edge = (int)Math.min(3, Math.min(Math.max(0, age), remaining - 1));
        return new Frame("roar", edge < 3 ? edge + 1 : 0, 3);
    }

    public static Frame impact(long remaining) {
        if (remaining <= 0) return IDLE;
        int recovery = remaining > 7 ? 0 : (int)((8 - remaining) * 5 / 7);
        return new Frame("slam", recovery, recovery == 0 ? 2 : 0);
    }
}
