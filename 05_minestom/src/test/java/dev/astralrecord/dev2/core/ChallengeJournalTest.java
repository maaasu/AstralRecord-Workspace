package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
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

    @Test public void invalidStagesAreQuarantinedInsteadOfBeingReadAsFull() throws Exception {
        var root = folder.getRoot().toPath();
        var valid = event(UUID.randomUUID(), UUID.randomUUID(), 5);
        var journal = new ChallengeJournal(root);
        journal.append(valid);

        var invalid = event(valid.owner(), valid.account(), 1);
        var paths = List.of(
                writeEntry(root, invalid, ".json", "stage", "null"),
                writeEntry(root, event(valid.owner(), valid.account(), 2), ".split", "stage", "null"),
                writeEntry(root, event(valid.owner(), valid.account(), 3), ".json", "stage", "\"DONE\""),
                writeEntry(root, event(valid.owner(), valid.account(), 4), ".json", "stage", "1"));

        var failure = assertThrows(IOException.class, () -> journal.advance(invalid, Stage.SPLIT));
        assertTrue(failure.getMessage().contains("段階が不正です"));
        assertTrue(Files.exists(paths.getFirst()));
        assertEquals(new ChallengeJournal.Pending(List.of(valid), false), journal.scanPending(valid.owner(), valid.account()));
        for (var path : paths) assertQuarantined(path);
    }

    @Test public void invalidRewardsAndSubjectsDoNotBlockNewerEntries() throws Exception {
        var root = folder.getRoot().toPath();
        var valid = event(UUID.randomUUID(), UUID.randomUUID(), 7);
        var owner = valid.owner();
        var account = valid.account();
        var journal = new ChallengeJournal(root);
        journal.append(valid);

        var paths = List.of(
                writeEntry(root, event(owner, account, 1), ".json", "drops", "[{\"amount\":1}]"),
                writeEntry(root, event(owner, account, 2), ".json", "drops", "[{\"itemId\":\"blade\",\"amount\":0}]"),
                writeEntry(root, event(owner, account, 3), ".json", "drops", "[null]"),
                writeEntry(root, event(owner, account, 4), ".json", "subject", "\"  \""),
                writeEntry(root, event(owner, account, 5), ".json", "category", "\"NPC\""),
                writeEntry(root, event(owner, account, 6), ".json", "gold", "-1"));

        assertEquals(new ChallengeJournal.Pending(List.of(valid), false), journal.scanPending(owner, account));
        for (var path : paths) assertQuarantined(path);
    }

    @Test public void stageAdvancesSurviveReconnectAndCannotBeReversedOrResurrected() throws Exception {
        var root = folder.getRoot().toPath();
        var original = event(UUID.randomUUID(), UUID.randomUUID(), 1);
        var journal = new ChallengeJournal(root);
        journal.append(original);
        assertEquals(original, journal.advance(original, Stage.ITEMS));

        var split = journal.advance(original, Stage.SPLIT);
        assertEquals(original.withStage(Stage.SPLIT), split);
        assertOnlySplitEntry(root, original);
        var reconnect = new ChallengeJournal(root);
        assertEquals(List.of(split), reconnect.pending(original.owner(), original.account()));
        var items = reconnect.advance(split, Stage.ITEMS);
        assertEquals(original.withStage(Stage.ITEMS), items);
        assertOnlySplitEntry(root, original);

        journal.append(original);
        assertOnlySplitEntry(root, original);
        assertEquals(items, journal.advance(original, Stage.SPLIT));
        assertEquals(List.of(items), new ChallengeJournal(root).pending(original.owner(), original.account()));
        journal.acknowledge(items);
        assertFalse(Files.exists(entry(root, items, ".split")));
        assertEquals(split, reconnect.advance(split, Stage.ITEMS));
        assertTrue(reconnect.pending(original.owner(), original.account()).isEmpty());
    }

    @Test public void interruptedRenameReadsMissingAndFullStagesAsSplit() throws Exception {
        var root = folder.getRoot().toPath();
        var fullStage = event(UUID.randomUUID(), UUID.randomUUID(), 1);
        var noStage = event(fullStage.owner(), fullStage.account(), 2);
        var journal = new ChallengeJournal(root);
        journal.append(fullStage);
        journal.append(noStage);
        var unstaged = new Gson().toJsonTree(noStage).getAsJsonObject();
        unstaged.remove("stage");
        Files.writeString(entry(root, noStage), unstaged.toString());
        for (var event : List.of(fullStage, noStage)) {
            Files.move(entry(root, event), entry(root, event, ".split"));
        }

        var reconnect = new ChallengeJournal(root);
        assertEquals(List.of(fullStage.withStage(Stage.SPLIT), noStage.withStage(Stage.SPLIT)),
                reconnect.pending(fullStage.owner(), fullStage.account()));
        assertEquals(fullStage.withStage(Stage.ITEMS), reconnect.advance(fullStage, Stage.ITEMS));
        assertEquals(noStage.withStage(Stage.ITEMS), reconnect.advance(noStage, Stage.ITEMS));
    }

    @Test public void splitEntryTakesPrecedenceOverDuplicateJson() throws Exception {
        var root = folder.getRoot().toPath();
        var original = event(UUID.randomUUID(), UUID.randomUUID(), 1);
        var journal = new ChallengeJournal(root);
        journal.append(original);
        var split = writeEntry(root, original, ".split", "stage", "\"ITEMS\"");

        assertEquals(new ChallengeJournal.Pending(List.of(original.withStage(Stage.ITEMS)), false),
                journal.scanPending(original.owner(), original.account()));
        assertTrue(Files.exists(split));
        assertQuarantined(entry(root, original));
    }

    @Test public void legacySplitStagesAreMovedBeforeTheyAreReturned() throws Exception {
        var root = folder.getRoot().toPath();
        var items = event(UUID.randomUUID(), UUID.randomUUID(), 1);
        var split = event(items.owner(), items.account(), 2);
        writeEntry(root, items, ".json", "stage", "\"ITEMS\"");
        writeEntry(root, split, ".json", "stage", "\"SPLIT\"");

        var expected = new ChallengeJournal.Pending(List.of(items.withStage(Stage.ITEMS), split.withStage(Stage.SPLIT)), false);
        assertEquals(expected, new ChallengeJournal(root).scanPending(items.owner(), items.account()));
        assertOnlySplitEntry(root, items);
        assertOnlySplitEntry(root, split);
        assertEquals(expected, new ChallengeJournal(root).scanPending(items.owner(), items.account()));
    }

    @Test public void malformedUtf8IsQuarantinedWithoutRetrying() throws Exception {
        var root = folder.getRoot().toPath();
        var valid = event(UUID.randomUUID(), UUID.randomUUID(), 2);
        var journal = new ChallengeJournal(root);
        journal.append(valid);
        var malformed = entry(root, event(valid.owner(), valid.account(), 1));
        Files.write(malformed, new byte[]{'{', '"', 'a', '"', ':', '"', (byte) 0xE3, (byte) 0x81, '"', '}'});

        assertEquals(new ChallengeJournal.Pending(List.of(valid), false), journal.scanPending(valid.owner(), valid.account()));
        assertQuarantined(malformed);
    }

    private static Event event(UUID owner, UUID account, long createdAt) {
        return new Event(UUID.randomUUID(), owner, account, createdAt, "dungeon", null, 0, List.of(), 0);
    }

    private static Path entry(Path root, Event event) {
        return entry(root, event, ".json");
    }

    private static Path entry(Path root, Event event, String extension) {
        return root.resolve("data").resolve("challenge-progress").resolve(event.owner().toString())
                .resolve(event.account().toString()).resolve(event.operation() + extension);
    }

    private static Path writeEntry(Path root, Event event, String extension, String field, String value) throws IOException {
        var json = new Gson().toJsonTree(event).getAsJsonObject();
        json.add(field, JsonParser.parseString(value));
        var path = entry(root, event, extension);
        Files.createDirectories(path.getParent());
        return Files.writeString(path, json.toString());
    }

    private static void assertOnlySplitEntry(Path root, Event event) throws IOException {
        var path = entry(root, event, ".split");
        assertTrue(Files.isRegularFile(path));
        try (var paths = Files.list(path.getParent())) {
            assertFalse(paths.anyMatch(entry -> entry.getFileName().toString().endsWith(".json")));
        }
    }

    private static void assertQuarantined(Path path) throws IOException {
        assertFalse(Files.exists(path));
        assertTrue(quarantinedNames(path.getParent()).stream()
                .anyMatch(name -> name.startsWith(path.getFileName() + ".corrupt-")));
    }

    private static List<String> quarantinedNames(Path directory) throws IOException {
        try (var paths = Files.list(directory)) {
            return paths.map(path -> path.getFileName().toString()).filter(name -> name.contains(".corrupt-")).sorted().toList();
        }
    }
}
