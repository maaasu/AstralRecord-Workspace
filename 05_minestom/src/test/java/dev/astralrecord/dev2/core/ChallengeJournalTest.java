package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.core.ChallengeJournal.Event;
import dev.astralrecord.dev2.feature.challenge.ChallengeLoot.Reward;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class ChallengeJournalTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test public void switchedAccountCannotResumeAndRetryUsesOriginalRoll() throws Exception {
        var root = folder.getRoot().toPath();
        UUID owner = UUID.randomUUID();
        UUID account = UUID.randomUUID();
        UUID operation = UUID.randomUUID();
        var original = new Event(operation, owner, account, 1, "dungeon_mob", "ENEMY", 90,
                List.of(new Reward("material", 3), new Reward("blade", 1)), 44);
        var duplicate = new Event(operation, owner, account, 2, "dungeon_mob", "ENEMY", 90,
                List.of(new Reward("different_roll", 1)), 50);
        var journal = new ChallengeJournal(root);
        journal.append(original);
        journal.append(duplicate);
        assertEquals(List.of(), journal.pending(owner, UUID.randomUUID()));
        assertEquals(List.of(), journal.pending(UUID.randomUUID(), account));

        var reconnect = new ChallengeJournal(root);
        var pending = reconnect.pending(owner, account).getFirst();
        assertEquals(original, pending);
        assertEquals(ChallengeProgress.adventure(original), ChallengeProgress.adventure(pending));
        assertNotEquals(ChallengeProgress.adventure(duplicate), ChallengeProgress.adventure(pending));
        // 一時通信断や再接続だけでは保留ファイルを消さない。
        assertEquals(List.of(original), new ChallengeJournal(root).pending(owner, account));
        reconnect.acknowledge(pending);
        reconnect.acknowledge(pending);
        assertEquals(List.of(), new ChallengeJournal(root).pending(owner, account));
    }

    @Test public void blockedWriteCanBeRetriedWithoutAnIncompleteEntry() throws Exception {
        var root = folder.getRoot().toPath();
        var path = root.resolve("data");
        java.nio.file.Files.writeString(path, "書き込み先を一時的に塞ぐ");
        var event = new Event(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1, "dungeon", null, 0,
                List.of(), 0);
        var journal = new ChallengeJournal(root);
        assertThrows(IOException.class, () -> journal.append(event));
        java.nio.file.Files.delete(path);
        journal.append(event);
        assertEquals(List.of(event), new ChallengeJournal(root).pending(event.owner(), event.account()));
    }
}
