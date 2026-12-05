package dev.astralrecord.dev2.feature.player;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class PlayerPlayTimeServiceTest {
    private final UUID user = UUID.randomUUID();
    private final UUID account = UUID.randomUUID();
    private final UUID lease = UUID.randomUUID();
    private final AtomicLong clock = new AtomicLong();
    private final FakeStore store = new FakeStore();
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private Path root;
    private PlayerPlayTimeService service;

    @Before public void prepare() {
        root = temporary.getRoot().toPath();
        service = createService(store, Duration.ofMinutes(2));
    }

    private PlayerPlayTimeService createService(FakeStore backend, Duration wait) {
        return new PlayerPlayTimeService(backend, clock::get, wait, 1, root);
    }

    private Path file(UUID id) {
        return root.resolve("data/pending-play-time").resolve(id + ".json");
    }

    private JsonObject saved() throws IOException {
        return JsonParser.parseString(Files.readString(file(account))).getAsJsonObject();
    }

    private record Request(UUID account, UUID lease, UUID id, long delta) {}
    public static class FakeStore implements PlayerPlayTimeService.Store {
        volatile boolean valid = true;
        volatile boolean failSave;
        volatile boolean interruptedSave;
        volatile JsonObject found;
        final List<Request> attempts = new CopyOnWriteArrayList<>();
        final List<UUID> lookups = new CopyOnWriteArrayList<>();
        final LinkedBlockingQueue<Thread> callers = new LinkedBlockingQueue<>();
        volatile CountDownLatch block;

        public PlayerPlayTimeService service(java.util.function.LongSupplier clock, Path root) {
            return new PlayerPlayTimeService(this, clock, Duration.ofSeconds(2), 1, root);
        }

        public List<Long> sentSeconds() {
            return attempts.stream().map(Request::delta).toList();
        }

        public boolean valid(UUID user, UUID account, UUID lease) { return valid; }
        public JsonObject find(UUID account, UUID id) {
            lookups.add(id);
            return found;
        }
        public JsonObject save(UUID user, UUID account, UUID lease, UUID id, long delta) throws IOException {
            attempts.add(new Request(account, lease, id, delta));
            callers.add(Thread.currentThread());
            if (block != null) {
                try {
                    if (!block.await(2, TimeUnit.MINUTES)) throw new IOException("テストの送信待ちが時間切れ");
                } catch (InterruptedException interrupted) {
                    interruptedSave = true;
                    Thread.currentThread().interrupt();
                    throw new IOException(interrupted);
                }
            }
            if (failSave) throw new IOException("応答不明");
            return ack(account, delta);
        }
    }

    private static JsonObject ack(UUID id, long total) {
        var section = new JsonObject();
        section.addProperty("accountId", id.toString());
        section.addProperty("totalSeconds", total);
        var result = new JsonObject();
        result.add("playTime", section);
        return result;
    }

    private CharacterState state(UUID id, int mode) {
        return new CharacterState(user, id, "テスト", 0, mode, 1, 0, "adventurer", "冒険者", 1, 0,
                0, 0, 0, 0, false, Map.of(), List.of(), Map.of(), List.of(), List.of(),
                new CharacterHealth(20, Map.of()));
    }

    private void advance(long millis) { clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(millis)); }

    @After public void shutdown() { service.stop(); }

    @Test public void accumulatorCarriesFractionsAndRepeatedAckOnlyAdvancesOnce() {
        var time = new PlayTimeAccumulator(clock::get);
        var oldSession = new Object();
        var newSession = new Object();
        time.start(oldSession, true);
        advance(700);
        time.stop(oldSession);
        advance(10_000);
        time.start(newSession, true);
        time.stop(oldSession);
        advance(400);
        assertTrue(time.flush());
        var first = time.capture();
        assertEquals(new PlayTimeAccumulator.Capture(1, 1), first);
        advance(900);
        time.flush();
        time.acknowledge(first);
        time.acknowledge(first);
        assertEquals(new PlayTimeAccumulator.Capture(2, 1), time.capture());
    }

    @Test public void countsOnlyActiveGameplayLeaseAndPlayerMode() {
        var normal = state(account, 0);
        var admin = state(account, 2);
        service.open(normal, null, true);
        service.resume(normal, lease); // 設定用リースがあるだけでは計測を開始できない
        advance(9_000);
        service.open(admin, lease, true);
        advance(10_000);
        service.open(normal, lease, false); // 転送のために開いたリース
        advance(20_000);
        service.resume(normal, lease);
        advance(650);
        service.resume(admin, lease);
        advance(30_000);
        service.resume(normal, lease);
        advance(500);
        service.pause(account, lease);
        advance(100_000);
        service.finish(account, lease);
        advance(200_000);
        service.flush();
        assertEquals(List.of(1L), store.attempts.stream().map(Request::delta).toList());
    }

    @Test public void lostLeaseDropsUnverifiedIntervalAndStaleNotificationsCannotStopReplacement() {
        var normal = state(account, 0);
        service.open(normal, lease, true);
        advance(50_000);
        store.valid = false;
        service.flush();
        service.finish(account, lease);
        store.valid = true;
        var next = UUID.randomUUID();
        service.open(normal, next, true);
        service.finish(account, lease);
        service.pause(account, lease);
        advance(3200);
        service.finish(account, next);
        assertEquals(List.of(3L), store.attempts.stream().map(Request::delta).toList());
    }

    @Test public void renewalResumesAtFirstValidObservationAndPreservesTransferPause() {
        var normal = state(account, 0);
        service.open(normal, lease, true);
        advance(500);
        service.flush(); // 有効性が確定した端数
        advance(60_000);
        store.valid = false;
        service.flush(); // 前回から失効を観測した時点までの区間を保守的に捨てる
        advance(7000);
        store.valid = true;
        service.flush(); // この時点を新しい計測起点とする
        advance(800);
        service.pause(account, lease);
        store.valid = false;
        service.flush();
        service.pause(account, lease); // 非稼働中に確定した休止を維持
        advance(90_000);
        store.valid = true;
        service.flush();
        advance(60_000);
        service.finish(account, lease);
        assertEquals(List.of(1L), store.attempts.stream().map(Request::delta).toList());
    }

    @Test public void ambiguousSaveRetriesSameCaptureAndKeepsNewSecondsSeparate() throws Exception {
        service.open(state(account, 0), lease, true);
        store.failSave = true;
        advance(3000);
        service.flush();
        var sender = store.callers.poll(2, TimeUnit.MINUTES);
        assertNotNull(sender);
        assertTrue(sender.join(Duration.ofMinutes(2)));
        assertTrue(sender.isVirtual());
        advance(2000);
        store.failSave = false;
        service.finish(account, lease);
        var sent = store.attempts;
        assertEquals(List.of(3L, 3L, 2L), sent.stream().map(Request::delta).toList());
        assertEquals(sent.get(0), sent.get(1));
        assertNotEquals(sent.get(1).id(), sent.get(2).id());
        assertTrue(store.lookups.isEmpty());
        service.flush();
        assertEquals(3, sent.size());
    }

    @Test public void changedLeaseFindsCommittedCaptureBeforeSendingNewSeconds() {
        service.open(state(account, 0), lease, true);
        advance(4000);
        store.failSave = true;
        service.finish(account, lease);
        var uncertain = store.attempts.getFirst();
        store.failSave = false;
        store.found = ack(account, 44);
        var next = UUID.randomUUID();
        service.open(state(account, 0), next, true);
        advance(2000);
        service.finish(account, next);
        assertEquals(List.of(uncertain.id()), store.lookups);
        assertEquals(List.of(4L, 2L), store.attempts.stream().map(Request::delta).toList());
        assertEquals(next, store.attempts.getLast().lease());
        assertNotEquals(uncertain.id(), store.attempts.getLast().id());
    }

    @Test public void changedLeaseReplaysMissingSnapshotWithOriginalIdAndDelta() {
        service.open(state(account, 0), lease, true);
        advance(4000);
        store.failSave = true;
        service.finish(account, lease);
        var uncertain = store.attempts.getFirst();
        store.failSave = false;
        var next = UUID.randomUUID();
        service.open(state(account, 0), next, true);
        advance(2000);
        service.finish(account, next);
        assertEquals(List.of(uncertain.id()), store.lookups);
        assertEquals(List.of(4L, 4L, 2L), store.attempts.stream().map(Request::delta).toList());
        assertEquals(new Request(account, next, uncertain.id(), 4), store.attempts.get(1));
    }

    @Test public void finishDrainsFinalSecondsBehindAnInFlightPeriodicPost() throws Exception {
        service.open(state(account, 0), lease, true);
        store.block = new CountDownLatch(1);
        advance(4000);
        service.flush();
        var sender = store.callers.poll(2, TimeUnit.MINUTES);
        assertNotNull(sender);
        advance(2000);
        service.flush();
        service.pause(account, lease);
        advance(100_000);
        store.block.countDown();
        service.finish(account, lease);
        assertEquals(List.of(4L, 2L), store.attempts.stream().map(Request::delta).toList());
        assertEquals(sender, store.callers.poll());
    }

    @Test public void unresponsivePostCannotHoldLeaseCloseUntilHttpTimeout() throws Exception {
        var shortWait = createService(store, Duration.ofMillis(100));
        store.block = new CountDownLatch(1);
        try {
            shortWait.open(state(account, 0), lease, true);
            advance(1000);
            shortWait.flush();
            var sender = store.callers.poll(2, TimeUnit.MINUTES);
            assertNotNull(sender);
            shortWait.finish(account, lease);
            assertTrue(sender.join(Duration.ofMinutes(1)));
            assertTrue(store.interruptedSave);
            advance(3000);
            shortWait.flush();
            assertEquals(1, store.attempts.size());
        } finally {
            store.block.countDown();
            shortWait.stop();
        }
    }

    @Test public void shutdownFlushesAllAccounts() {
        var other = UUID.randomUUID();
        service.open(state(account, 0), lease, true);
        advance(1000);
        service.open(state(other, 0), UUID.randomUUID(), true);
        advance(2000);
        service.stop();
        var deltas = store.attempts.stream().collect(java.util.stream.Collectors.toMap(Request::account, Request::delta));
        assertEquals(Map.of(account, 3L, other, 2L), deltas);
    }

    @Test public void detachedAccountLimitDropsFractionsButReopensJournaledSeconds() {
        service.open(state(account, 0), lease, true);
        advance(1500);
        store.failSave = true;
        service.finish(account, lease);
        var other = UUID.randomUUID();
        var otherLease = UUID.randomUUID();
        service.open(state(other, 0), otherLease, true);
        service.finish(other, otherLease);
        store.failSave = false;
        var next = UUID.randomUUID();
        service.open(state(account, 0), next, true);
        advance(600);
        service.finish(account, next);
        assertEquals(2, store.attempts.size());
        var first = store.attempts.getFirst();
        assertEquals(List.of(first.id()), store.lookups);
        assertEquals(new Request(account, next, first.id(), 1), store.attempts.getLast());
    }

    @Test public void stopPersistsTimedOutPostAndSecondsEarnedBehindIt() throws Exception {
        service.stop();
        service = createService(store, Duration.ofMillis(150));
        service.open(state(account, 0), lease, true);
        store.block = new CountDownLatch(1);
        try {
            advance(4000);
            service.flush();
            var sender = store.callers.poll(5, TimeUnit.SECONDS);
            assertNotNull(sender);
            var attempt = store.attempts.getFirst();
            var beforeAck = saved(); // POST の応答をまだ返していない時点
            assertEquals(1, beforeAck.get("version").getAsInt());
            assertEquals(account.toString(), beforeAck.get("accountId").getAsString());
            assertEquals(user.toString(), beforeAck.get("playerId").getAsString());
            var pending = beforeAck.getAsJsonObject("pending");
            assertEquals(attempt.id().toString(), pending.get("snapshotId").getAsString());
            assertEquals(lease.toString(), pending.get("leaseId").getAsString());
            assertEquals(4, pending.get("deltaSeconds").getAsLong());
            assertEquals(0, beforeAck.get("unsentSeconds").getAsLong());
            advance(3000);
            long start = System.nanoTime();
            service.stop();
            assertTrue(System.nanoTime() - start < Duration.ofSeconds(2).toNanos());
            assertTrue(sender.join(Duration.ofSeconds(5)));
            assertTrue(store.interruptedSave);
            var stopped = saved();
            assertEquals(pending, stopped.getAsJsonObject("pending"));
            assertEquals(3, stopped.get("unsentSeconds").getAsLong());
        } finally {
            store.block.countDown();
        }
    }

    private Request stopWithUncertainPost() throws Exception {
        store.failSave = true;
        service.open(state(account, 0), lease, true);
        advance(4000);
        service.flush();
        var sender = store.callers.poll(5, TimeUnit.SECONDS);
        assertNotNull(sender);
        assertTrue(sender.join(Duration.ofSeconds(5)));
        advance(3000);
        service.stop();
        assertEquals(3, saved().get("unsentSeconds").getAsLong());
        return store.attempts.getFirst();
    }

    @Test public void restartFindsCommittedPostAndSendsOnlyUnsentSecondsOnOpen() throws Exception {
        var original = stopWithUncertainPost();
        var backend = new FakeStore();
        backend.found = ack(account, 100);
        service = createService(backend, Duration.ofSeconds(2));
        var next = UUID.randomUUID();
        service.open(state(account, 0), next, false);
        var sender = backend.callers.poll(5, TimeUnit.SECONDS);
        assertNotNull(sender);
        assertTrue(sender.join(Duration.ofSeconds(5)));
        assertEquals(List.of(original.id()), backend.lookups);
        assertEquals(1, backend.attempts.size());
        var sent = backend.attempts.getFirst();
        assertEquals(3L, sent.delta());
        assertEquals(next, sent.lease());
        assertNotEquals(original.id(), sent.id());
        assertFalse(Files.exists(file(account)));
    }

    @Test public void restartReplaysMissingPostThenDrainsSeparateUnsentSeconds() throws Exception {
        var original = stopWithUncertainPost();
        var backend = new FakeStore();
        service = createService(backend, Duration.ofSeconds(2));
        var next = UUID.randomUUID();
        service.open(state(account, 0), next, false);
        var sender = backend.callers.poll(5, TimeUnit.SECONDS);
        assertNotNull(sender);
        assertTrue(sender.join(Duration.ofSeconds(5)));
        assertEquals(List.of(original.id()), backend.lookups);
        assertEquals(List.of(4L, 3L), backend.attempts.stream().map(Request::delta).toList());
        assertEquals(new Request(account, next, original.id(), original.delta()), backend.attempts.getFirst());
        assertNotEquals(original.id(), backend.attempts.getLast().id());
        assertFalse(Files.exists(file(account)));
    }

    @Test public void quarantinesMalformedEntriesAndDrainsValidRecord() throws Exception {
        var original = stopWithUncertainPost();
        var valid = saved();
        var invalidJson = file(UUID.randomUUID());
        var invalidEncoding = file(UUID.randomUUID());
        var mismatched = file(UUID.randomUUID());
        var negativeId = UUID.randomUUID();
        var negative = file(negativeId);
        Files.writeString(invalidJson, "{");
        Files.write(invalidEncoding, new byte[] {(byte) 0xff});
        Files.writeString(mismatched, valid.toString());
        valid.addProperty("accountId", negativeId.toString());
        valid.addProperty("unsentSeconds", -1);
        Files.writeString(negative, valid.toString());

        var backend = new FakeStore();
        service = createService(backend, Duration.ofSeconds(2));
        for (var path : List.of(invalidJson, invalidEncoding, mismatched, negative)) {
            assertFalse(Files.exists(path));
            try (var backups = Files.newDirectoryStream(path.getParent(), path.getFileName() + ".corrupt-*")) {
                var backup = backups.iterator().next();
                assertTrue(Files.size(backup) > 0);
            }
        }
        var next = UUID.randomUUID();
        service.open(state(account, 0), next, false);
        service.finish(account, next);
        assertEquals(List.of(original.id()), backend.lookups);
        assertEquals(List.of(4L, 3L), backend.attempts.stream().map(Request::delta).toList());
        assertFalse(Files.exists(file(account)));
    }

    @Test public void stopRetriesDetachedWriteAfterStorageRecovers() throws Exception {
        service.open(state(account, 0), lease, true);
        advance(4000);
        service.pause(account, lease);
        store.valid = false; // 捕捉済みの POST がなく、未送信秒数だけを残す。
        var data = root.resolve("data");
        Files.writeString(data, "一時的に書込不可");
        service.finish(account, lease);
        assertTrue(store.attempts.isEmpty());
        Files.delete(data);
        service.stop();

        var entry = saved();
        assertEquals(user.toString(), entry.get("playerId").getAsString());
        assertEquals(4, entry.get("unsentSeconds").getAsLong());
        assertTrue(entry.get("pending").isJsonNull());
    }

    @Test public void unreadablePriorRecordIsRecoveredBeforeSendingNewlyEarnedSeconds() throws Exception {
        var original = stopWithUncertainPost();
        var path = file(account);
        var hidden = path.resolveSibling("保留記録の控え");
        Files.move(path, hidden);
        Files.createDirectory(path); // 同じパスの readString を IOException にする。
        var backend = new FakeStore();
        service = createService(backend, Duration.ofSeconds(2));
        var next = UUID.randomUUID();
        service.open(state(account, 0), next, true);
        advance(2000);
        service.finish(account, next);
        assertTrue(Files.isDirectory(path));
        assertTrue(backend.attempts.isEmpty());
        assertTrue(backend.lookups.isEmpty());

        Files.delete(path);
        Files.move(hidden, path);
        service.open(state(account, 0), next, false);
        service.finish(account, next);
        assertEquals(List.of(original.id()), backend.lookups);
        assertEquals(new Request(account, next, original.id(), 4), backend.attempts.getFirst());
        assertEquals(List.of(4L, 5L), backend.attempts.stream().map(Request::delta).toList());
        assertFalse(Files.exists(path));
    }

    @Test public void pausedLeaseRetriesUnreadJournalWithoutNewPlayTime() throws Exception {
        var original = stopWithUncertainPost();
        var path = file(account);
        var hidden = path.resolveSibling("保留記録の控え");
        Files.move(path, hidden);
        Files.createDirectory(path);
        var backend = new FakeStore();
        service = createService(backend, Duration.ofSeconds(2));
        service.open(state(account, 0), UUID.randomUUID(), false);

        Files.delete(path);
        Files.move(hidden, path);
        service.flush();
        var sender = backend.callers.poll(5, TimeUnit.SECONDS);
        assertNotNull(sender);
        assertTrue(sender.join(Duration.ofSeconds(5)));
        assertEquals(List.of(original.id()), backend.lookups);
        assertEquals(List.of(4L, 3L), backend.sentSeconds());
        assertFalse(Files.exists(path));
    }

    @Test public void leaseChangeLooksUpLateOldCommitAfterReplacementPostFails() throws Exception {
        service.open(state(account, 0), lease, true);
        store.failSave = true;
        advance(4000);
        service.finish(account, lease);
        var original = store.attempts.getFirst();
        store.callers.clear();

        var next = UUID.randomUUID();
        service.open(state(account, 0), next, false);
        store.block = new CountDownLatch(1);
        try {
            service.flush();
            var sender = store.callers.poll(5, TimeUnit.SECONDS);
            assertNotNull(sender);
            assertEquals(List.of(original.id()), store.lookups);
            assertEquals(next.toString(), saved().getAsJsonObject("pending").get("leaseId").getAsString());
            store.found = ack(account, 100); // 新リースの GET が未登録を返した直後に旧 POST が確定。
            store.block.countDown();
            assertTrue(sender.join(Duration.ofSeconds(5)));
            service.finish(account, next);
            assertEquals(List.of(original.id(), original.id()), store.lookups);
            assertEquals(2, store.attempts.size());
            assertFalse(Files.exists(file(account)));
        } finally {
            store.block.countDown();
        }
    }

    @Test public void acknowledgementMustContainMatchingAccountAndNonnegativeIntegerCoveringDelta() throws Exception {
        var wrongAccount = ack(UUID.randomUUID(), 10);
        assertThrows(IOException.class, () -> PlayerPlayTimeService.validateAcknowledgement(account, 10, wrongAccount));
        var result = ack(account, 10);
        var section = result.getAsJsonObject("playTime");
        section.remove("totalSeconds");
        assertThrows(IOException.class, () -> PlayerPlayTimeService.validateAcknowledgement(account, 10, result));
        for (var value : List.of("-1", "9", "10.5", "9223372036854775808", "\"10\"", "null")) {
            section.add("totalSeconds", JsonParser.parseString(value));
            assertThrows(IOException.class, () -> PlayerPlayTimeService.validateAcknowledgement(account, 10, result));
        }
        PlayerPlayTimeService.validateAcknowledgement(account, 10, ack(account, 10));
    }
}
