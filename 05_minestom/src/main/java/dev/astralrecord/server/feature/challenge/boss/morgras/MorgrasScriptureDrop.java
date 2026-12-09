package dev.astralrecord.server.feature.challenge.boss.morgras;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.DoubleSupplier;
import dev.astralrecord.server.feature.challenge.ChallengeType;

/** 通常ドロップ倍率とは独立した Paper のモルグラス最終討伐報酬。 */
public final class MorgrasScriptureDrop {
    private static final double CHANCE = .002d;

    private MorgrasScriptureDrop() {}

    public static boolean isEligibleDefeat(String mob, String category) {
        return "morgras".equals(mob) && "BOSS".equals(category);
    }

    public static boolean roll(ChallengeType type, String dungeon, String mob, String category,
                        boolean finalBossDefeat, boolean eligibleKiller, DoubleSupplier random) {
        if (type != ChallengeType.DUNGEON || !"middle_earth_ruins".equals(dungeon)
                || !isEligibleDefeat(mob, category) || !finalBossDefeat || !eligibleKiller) return false;
        double draw = random.getAsDouble();
        return draw >= 0d && draw < CHANCE;
    }

    public static UUID operation(UUID defeatOperation) {
        return UUID.nameUUIDFromBytes(("astralrecord:challenge:v1:morgras-scripture:" + defeatOperation)
                .getBytes(StandardCharsets.UTF_8));
    }
}
