package io.github.maaasu.astralRecord.feature.guide.model;

import java.util.UUID;

/** API が返すアカウントとガイドごとの達成報酬状態です。 */
public record GuideCompletionRewardStatus(
    UUID accountId,
    String guideId,
    boolean configured,
    boolean allCompleted,
    boolean claimed,
    boolean canClaim,
    String mailId
) {
}
