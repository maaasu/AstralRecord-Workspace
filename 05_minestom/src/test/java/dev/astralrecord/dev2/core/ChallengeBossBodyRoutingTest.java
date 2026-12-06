package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;
import dev.astralrecord.dev2.feature.challenge.ChallengeType;
import org.junit.Test;

public class ChallengeBossBodyRoutingTest {
    @Test public void dungeonFinalRoomRetainsMorgrasBodyWithoutChangingOrdinaryMobRouting() {
        assertTrue(ChallengeActions.usesBossBody(ChallengeType.DUNGEON, "morgras"));
        assertFalse(ChallengeActions.usesBossBody(ChallengeType.DUNGEON, "ordinary_zombie"));
        assertTrue(ChallengeActions.usesBossBody(ChallengeType.BOSS, "midgard_savanna_sunbird"));
    }
}
