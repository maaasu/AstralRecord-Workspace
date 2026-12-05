package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.Gson;
import dev.astralrecord.dev2.core.ChallengeJournal.Event;
import dev.astralrecord.dev2.core.ChallengeJournal.Stage;
import dev.astralrecord.dev2.feature.challenge.ChallengeLoot.Reward;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
        Files.writeString(path, "書き込み先を一時的に塞ぐ");
        var event = new Event(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1, "dungeon", null, 0,
                List.of(), 0);
        var journal = new ChallengeJournal(root);
        assertThrows(IOException.class, () -> journal.append(event));
        Files.delete(path);
        journal.append(event);
        assertEquals(List.of(event), new ChallengeJournal(root).pending(event.owner(), event.account()));
    }

    @Test public void malformedAndMismatchedEntriesAreQuarantinedWithoutBlockingValidEntries() throws Exception {
        var root = folder.getRoot().toPath();
        var owner = UUID.randomUUID();
        var account = UUID.randomUUID();
        var first = event(owner, account, 1);
        var second = event(owner, account, 2);
        var journal = new ChallengeJournal(root);
        journal.append(second);
        journal.append(first);

        var malformed = entry(root, event(owner, account, 3));
        Files.writeString(malformed, "{");
        var wrongOwner = event(UUID.randomUUID(), account, 4);
        var mismatched = malformed.resolveSibling(wrongOwner.operation() + ".json");
        Files.writeString(mismatched, new Gson().toJson(wrongOwner));

        assertEquals(List.of(first, second), journal.pending(owner, account));
        assertFalse(Files.exists(malformed));
        assertFalse(Files.exists(mismatched));
        var quarantined = quarantinedNames(malformed.getParent());
        assertEquals(2, quarantined.size());
        assertTrue(quarantined.stream().anyMatch(name -> name.startsWith(malformed.getFileName() + ".corrupt-")));
        assertTrue(quarantined.stream().anyMatch(name -> name.startsWith(mismatched.getFileName() + ".corrupt-")));
        assertEquals(List.of(first, second), journal.pending(owner, account));
        assertEquals(quarantined, quarantinedNames(malformed.getParent()));
    }

    @Test public void readFailureLeavesTheEntryForRetryWithoutBlockingOthers() throws Exception {
        var root = folder.getRoot().toPath();
        var owner = UUID.randomUUID();
        var account = UUID.randomUUID();
        var blocked = event(owner, account, 1);
        var readable = event(owner, account, 2);
        var journal = new ChallengeJournal(root);
        journal.append(readable);

        var path = entry(root, blocked);
        // 同じパスで読み取り時に IOException が起きる状態を用意する。
        Files.createDirectory(path);
        var pending = journal.scanPending(owner, account);
        assertEquals(List.of(readable), pending.events());
        assertTrue(pending.retryRead());
        assertTrue(Files.isDirectory(path));
        assertTrue(quarantinedNames(path.getParent()).isEmpty());

        Files.delete(path);
        journal.append(blocked);
        pending = journal.scanPending(owner, account);
        assertEquals(List.of(blocked, readable), pending.events());
        assertFalse(pending.retryRead());
    }

    @Test public void legacyEntryWithoutStageIsFull() throws Exception {
        var root = folder.getRoot().toPath();
        var original = event(UUID.randomUUID(), UUID.randomUUID(), 1);
        var json = new Gson().toJsonTree(original).getAsJsonObject();
        assertEquals("FULL", json.remove("stage").getAsString());
        var path = entry(root, original);
        Files.createDirectories(path.getParent());
        Files.writeString(path, json.toString());

        assertEquals(List.of(original), new ChallengeJournal(root).pending(original.owner(), original.account()));
    }

    @Test public void stageAdvancesSurviveReconnectAndCannotBeReversedOrResurrected() throws Exception {
        var root = folder.getRoot().toPath();
        var original = event(UUID.randomUUID(), UUID.randomUUID(), 1);
        var journal = new ChallengeJournal(root);
        journal.append(original);
        assertEquals(original, journal.advance(original, Stage.ITEMS));

        var split = journal.advance(original, Stage.SPLIT);
        assertEquals(original.withStage(Stage.SPLIT), split);
        var reconnect = new ChallengeJournal(root);
        assertEquals(List.of(split), reconnect.pending(original.owner(), original.account()));
        var items = reconnect.advance(split, Stage.ITEMS);
        assertEquals(original.withStage(Stage.ITEMS), items);

        journal.append(original);
        assertEquals(items, journal.advance(original, Stage.SPLIT));
        assertEquals(List.of(items), new ChallengeJournal(root).pending(original.owner(), original.account()));
        journal.acknowledge(items);
        assertEquals(split, reconnect.advance(split, Stage.ITEMS));
        assertTrue(reconnect.pending(original.owner(), original.account()).isEmpty());
    }

    private static Event event(UUID owner, UUID account, long createdAt) {
        return new Event(UUID.randomUUID(), owner, account, createdAt, "dungeon", null, 0, List.of(), 0);
    }

    private static Path entry(Path root, Event event) {
        return root.resolve("data").resolve("challenge-progress").resolve(event.owner().toString())
                .resolve(event.account().toString()).resolve(event.operation() + ".json");
    }

    private static List<String> quarantinedNames(Path directory) throws IOException {
        try (var paths = Files.list(directory)) {
            return paths.map(path -> path.getFileName().toString()).filter(name -> name.contains(".corrupt-")).sorted().toList();
        }
    }
}
