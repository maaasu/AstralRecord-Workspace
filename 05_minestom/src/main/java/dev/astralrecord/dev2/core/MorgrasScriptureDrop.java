package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.feature.challenge.ChallengeType;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.function.DoubleSupplier;

/** 通常ドロップ倍率とは独立した Paper のモルグラス最終討伐報酬。 */
final class MorgrasScriptureDrop {
    private static final double CHANCE = .002d;

    private MorgrasScriptureDrop() {}

    static boolean isEligibleDefeat(String mob, String category) {
        // Journal records the normalized mob category.
        return "morgras".equals(mob) && "BOSS".equals(category);
    }

    static boolean roll(ChallengeType type, String dungeon, String mob, String category,
                        boolean finalBossDefeat, boolean eligibleKiller, DoubleSupplier random) {
        if (type != ChallengeType.DUNGEON || !"middle_earth_ruins".equals(dungeon)
                || !isEligibleDefeat(mob, category) || !finalBossDefeat || !eligibleKiller) return false;
        double draw = random.getAsDouble();
        return draw >= 0d && draw < CHANCE;
    }

    static ChallengeJournal.Event journal(ChallengeJournal.Event defeat) {
        if (!isEligibleDefeat(defeat.subject(), defeat.category()) || defeat.morgrasScripture())
            throw new IllegalArgumentException("ネクサスの聖典の討伐対象が一致しません");
        return new ChallengeJournal.Event(operation(defeat.operation()), defeat.owner(), defeat.account(),
                defeat.createdAt(), defeat.subject(), defeat.category(), 0L, List.of(), 0L, true, ChallengeJournal.Stage.FULL);
    }

    private static UUID operation(UUID defeatOperation) {
        return UUID.nameUUIDFromBytes(("astralrecord:challenge:v1:morgras-scripture:" + defeatOperation)
                .getBytes(StandardCharsets.UTF_8));
    }
}
