package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.challenge.ChallengeType;
import java.util.List;
import java.util.UUID;
import java.util.function.DoubleSupplier;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class MorgrasScriptureDropTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void onlyTheEligibleFinalKillerInTheOriginalDungeonCanRoll() {
        DoubleSupplier unexpected = () -> { throw new AssertionError("対象外では抽選しない"); };
        assertFalse(MorgrasScriptureDrop.roll(ChallengeType.BOSS, "middle_earth_ruins", "morgras", "BOSS", true, true, unexpected));
        assertFalse(MorgrasScriptureDrop.roll(ChallengeType.DUNGEON, "other", "morgras", "BOSS", true, true, unexpected));
        assertFalse(MorgrasScriptureDrop.roll(ChallengeType.DUNGEON, "middle_earth_ruins", "other", "BOSS", true, true, unexpected));
        assertFalse(MorgrasScriptureDrop.roll(ChallengeType.DUNGEON, "middle_earth_ruins", "morgras", "ENEMY", true, true, unexpected));
        assertFalse(MorgrasScriptureDrop.roll(ChallengeType.DUNGEON, "middle_earth_ruins", "morgras", "BOSS", false, true, unexpected));
        assertFalse(MorgrasScriptureDrop.roll(ChallengeType.DUNGEON, "middle_earth_ruins", "morgras", "BOSS", true, false, unexpected));
    }

    @Test
    public void usesTheFixedPaperChance() {
        assertTrue(roll(0));
        assertTrue(roll(Math.nextDown(.002d)));
        assertFalse(roll(.002d));
        assertFalse(roll(-1d));
        assertFalse(roll(Double.NaN));
    }

    @Test
    public void resumesSameDedicatedReceiptWithoutChangingTheOrdinaryReward() throws Exception {
        var root = folder.getRoot().toPath();
        var defeat = new ChallengeJournal.Event(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                1, "morgras", "BOSS", 5, List.of(), 3);
        var scripture = MorgrasScriptureDrop.journal(defeat);
        var journal = new ChallengeJournal(root);
        journal.append(defeat);
        journal.append(scripture);
        journal.append(MorgrasScriptureDrop.journal(defeat));
        var reopened = new ChallengeJournal(root);
        var events = reopened.pending(defeat.owner(), defeat.account());
        assertEquals(2, events.size());
        var restored = events.stream().filter(ChallengeJournal.Event::morgrasScripture).findFirst().orElseThrow();
        assertEquals(scripture, restored);
        assertEquals(0L, restored.experience());
        assertEquals(0L, restored.gold());
        assertTrue(restored.drops().isEmpty());
        assertNotEquals(defeat.operation(), scripture.operation());
        assertFalse(ChallengeSettlement.progressPart(defeat).morgrasScripture());
        assertFalse(ChallengeSettlement.itemsPart(defeat).morgrasScripture());
    }

    private static boolean roll(double draw) {
        return MorgrasScriptureDrop.roll(ChallengeType.DUNGEON, "middle_earth_ruins", "morgras", "BOSS", true, true, () -> draw);
    }
}
