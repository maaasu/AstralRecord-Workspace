package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.feature.challenge.ChallengeType;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.DoubleSupplier;

/** 通常ドロップ倍率とは独立した Paper のモルグラス最終討伐報酬。 */
final class MorgrasScriptureDrop {
    private static final double CHANCE = .002d;

    private MorgrasScriptureDrop() {}

    static boolean isEligibleDefeat(String mob, String category) {
        return "morgras".equals(mob) && "BOSS".equals(category);
    }

    static boolean roll(ChallengeType type, String dungeon, String mob, String category,
                        boolean finalBossDefeat, boolean eligibleKiller, DoubleSupplier random) {
        if (type != ChallengeType.DUNGEON || !"middle_earth_ruins".equals(dungeon)
                || !isEligibleDefeat(mob, category) || !finalBossDefeat || !eligibleKiller) return false;
        double draw = random.getAsDouble();
        return draw >= 0d && draw < CHANCE;
    }

    static UUID operation(UUID defeatOperation) {
        return UUID.nameUUIDFromBytes(("astralrecord:challenge:v1:morgras-scripture:" + defeatOperation)
                .getBytes(StandardCharsets.UTF_8));
    }
}
