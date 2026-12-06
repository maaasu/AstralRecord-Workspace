package dev.astralrecord.dev2.infrastructure.api;

import com.google.gson.*;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.Flow;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.*;

public final class CharacterRuntimeFixtureTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();
    static final String DEFAULT_ROOT = "skilltree/runtime/servers/Dev2";
    @Test public void checksSessionBoundaries() throws Exception { main(new String[0]); }

    static void writeConfig(Path config) throws IOException {
        writeConfig(config, "{\"nodes\":[],\"classes\":[]}");
    }

    static void writeConfig(Path config, String canonical) throws IOException {
        String hash;
        try { hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception impossible) { throw new AssertionError(impossible); }
        Files.writeString(config.resolve("skilltree-definition.json"),canonical);
        var s=new JsonObject(); s.addProperty("generation",hash); s.addProperty("runtime_key","fixture-runtime"); s.addProperty("publication_revision",2);
        Files.writeString(config.resolve("skilltree-runtime.json"),s.toString());
    }

    static JsonObject body(HttpRequest req) {
        var response=HttpResponse.BodySubscribers.ofByteArray();
        req.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<>() {
            public void onSubscribe(Flow.Subscription s) { response.onSubscribe(s); }
            public void onNext(ByteBuffer b) { response.onNext(List.of(b)); }
            public void onComplete() { response.onComplete(); }
            public void onError(Throwable t) { response.onError(t); }
        });
        return JsonParser.parseString(new String(response.getBody().toCompletableFuture().join(),StandardCharsets.UTF_8)).getAsJsonObject();
    }

    static final class Server implements CharacterRuntime.Endpoint {
        final List<String> calls = new ArrayList<>();
        final List<JsonObject> registrations = new ArrayList<>();
        boolean renew = true;
        boolean temporaryFailure;
        boolean serverConflict;
        public JsonElement request(String method,String path,JsonObject b,Map<String,String> headers) throws IOException {
            calls.add(path);
            if (path.startsWith("account-skilltree/")) {
                require("Dev2".equals(headers.get("X-SkillTree-Server")) && headers.get("X-SkillTree-Account-Token").length()==64);
                var state=new JsonObject(); state.addProperty("accountId",path.substring(path.indexOf('/')+1));
                state.addProperty("definitionGenerationId",headers.get("X-SkillTree-Generation"));
                return state;
            }
            require(path.startsWith(DEFAULT_ROOT) && "fixture-runtime".equals(headers.get("X-SkillTree-Runtime-Key")));
            if (path.equals(DEFAULT_ROOT) && method.equals("PUT")) registrations.add(b.deepCopy());
            if (path.equals(DEFAULT_ROOT) || path.equals(DEFAULT_ROOT+"/heartbeat")) {
                if (temporaryFailure) throw new IOException("一時通信断");
                if (serverConflict) throw new AstralApi.SnapshotConflict("起動世代失効");
                var r=b.deepCopy(); r.addProperty("serverId","Dev2"); return r;
            }
            if (path.endsWith("/sessions")) return JsonParser.parseString("{\"acquired\":true}");
            if (path.endsWith("/session-close")) {
                require(!b.get("editEligible").getAsBoolean() && !b.get("offlineConfirmed").getAsBoolean());
                return JsonParser.parseString("{\"closed\":true}");
            }
            if (path.endsWith("/accounts/heartbeat")) {
                JsonArray r=new JsonArray();
                for(var e:b.getAsJsonArray("items")) {
                    var item=e.getAsJsonObject(); require(!item.has("view"));
                    var row=new JsonObject(); row.add("accountId",item.get("accountId")); row.addProperty("renewed",renew); r.add(row);
                }
                return r;
            }
            throw new AssertionError(path);
        }
        AstralApi.Reply handle(HttpRequest req) throws IOException {
            String path=req.uri().getPath().substring("/api/".length());
            if (!path.startsWith(DEFAULT_ROOT) && !path.startsWith("account-skilltree/")) return null;
            var headers = new TreeMap<String,String>(String.CASE_INSENSITIVE_ORDER);
            req.headers().map().forEach((k,v)->headers.put(k,v.get(0)));
            JsonElement result=request(req.method(),path,req.method().equals("GET")?null:body(req),headers);
            return new AstralApi.Reply(200,result.toString());
        }
    }

    @Test public void previewsCurrentOrOlderDefinitionWithoutAllowingAnApplyRequest() throws Exception {
        Path config = temp.newFolder().toPath();
        writeConfig(config);
        var fake = new Server();
        var account = UUID.randomUUID();
        var owner = UUID.randomUUID();
        var expectsStatus = new java.util.concurrent.atomic.AtomicReference<>("CURRENT");
        var sent = new ArrayList<JsonObject>();
        var invalidate = new AtomicLong(1);
        var closeDuringPreview = new java.util.concurrent.atomic.AtomicBoolean();
        var endpoint = (CharacterRuntime.Endpoint) (method, path, body, headers) -> {
            if (!path.endsWith("/login-patch")) return fake.request(method, path, body, headers);
            assertEquals(DEFAULT_ROOT + "/accounts/" + account + "/login-patch", path);
            assertEquals("POST", method);
            assertEquals("fixture-runtime", headers.get("X-SkillTree-Runtime-Key"));
            assertFalse(body.get("apply").getAsBoolean());
            assertTrue(body.getAsJsonArray("removeNodeIds").isEmpty());
            assertFalse(body.has("expectedStateVersion"));
            assertEquals(fake.registrations.getFirst().get("serverSessionId"), body.get("serverSessionId"));
            assertEquals(64, body.get("accountLeaseToken").getAsString().length());
            sent.add(body.deepCopy());
            var status = expectsStatus.get();
            if (status.equals("DISCONNECT")) throw new IOException("検証用通信断");
            var response = new JsonObject();
            response.addProperty("status", status);
            response.addProperty("definitionGenerationId",
                    status.equals("BAD_GENERATION") ? "unexpected" : body.get("definitionGenerationId").getAsString());
            response.addProperty("stateVersion", status.equals("APPLIED") ? 25 : 24);
            if (closeDuringPreview.get()) invalidate.set(java.util.concurrent.TimeUnit.SECONDS.toNanos(50));
            return response;
        };
        var runtime = new CharacterRuntime(config, "Dev2", endpoint, invalidate::get,
                (boot, state) -> {}, new ManualTimer());
        try {
            runtime.start();
            var lease = runtime.open(owner, account);
            assertThrows(IOException.class, () -> runtime.previewLoginPatch(UUID.randomUUID(), account, lease));
            assertTrue(sent.isEmpty());
            for (var status : List.of("CURRENT", "UPDATE_REQUIRED", "CHANNEL_OUTDATED", "UNPUBLISHED",
                    "INCOMPATIBLE", "LEGACY_REQUIRES_REPAIR")) {
                expectsStatus.set(status);
                var value = runtime.previewLoginPatch(owner, account, lease);
                assertEquals(status, value.status().name());
                assertEquals(24, value.stateVersion());
                assertEquals(lease.toString(), sent.getLast().get("accountSessionId").getAsString());
            }
            for (var status : List.of("DISCONNECT", "BAD_GENERATION", "APPLIED")) {
                expectsStatus.set(status);
                assertThrows(IOException.class, () -> runtime.previewLoginPatch(owner, account, lease));
                assertTrue(runtime.valid(owner, account, lease));
            }
            expectsStatus.set("CURRENT");
            closeDuringPreview.set(true);
            assertThrows(IOException.class, () -> runtime.previewLoginPatch(owner, account, lease));
            assertFalse(runtime.valid(owner, account, lease));
            assertEquals(10, sent.size());
        } finally {
            runtime.stop();
        }
    }

    @Test public void onlyCurrentStatusAndExactSavedVersionPermitReadOnlyDisplay() {
        var current = new CharacterRuntime.LoginPatchPreview(CharacterRuntime.LoginPatchStatus.CURRENT, 24);
        var needsUpdate = new CharacterRuntime.LoginPatchPreview(CharacterRuntime.LoginPatchStatus.UPDATE_REQUIRED, 24);
        assertTrue(current.matchesSavedVersion(new JsonPrimitive(24)));
        assertFalse(needsUpdate.matchesSavedVersion(new JsonPrimitive(24)));
        assertFalse(current.matchesSavedVersion(new JsonPrimitive(23)));
        assertFalse(current.matchesSavedVersion(new JsonPrimitive(24.25)));
        assertFalse(current.matchesSavedVersion(new JsonPrimitive("24")));
        assertFalse(current.matchesSavedVersion(null));
    }

    @Test public void firstVisitUsesVerifiedInitialPointsWithoutSavingOrPromotingLegacyNodes() throws Exception {
        Path config = temp.newFolder().toPath();
        writeConfig(config, """
                {"rootNodeId":"1","nodes":[{"nodeId":"1","name":"入口","icon":"STONE","pointType":"PASSIVE_POINT","pointCost":2,"unlockCondition":{},"effects":[]}],
                 "positions":[{"nodeId":"1","world":"skill_tree","x":0,"y":64,"z":0}],"edges":[],"classes":{"adventurer":{}}}
                """);
        var settingsPath = config.resolve("skilltree-runtime.json");
        var settings = JsonParser.parseString(Files.readString(settingsPath)).getAsJsonObject();
        settings.addProperty("initial_passive_points", 2);
        settings.addProperty("initial_class_points", 0);
        Files.writeString(settingsPath, settings.toString());
        var fake = new Server();
        var account = UUID.randomUUID();
        var owner = UUID.randomUUID();
        var state = new JsonObject();
        state.addProperty("accountId", account.toString());
        state.addProperty("version", 0);
        state.addProperty("isSaved", false);
        state.add("unlockedNodes", new JsonArray());
        var seen = new AtomicLong();
        var version = new AtomicLong(0);
        var endpoint = (CharacterRuntime.Endpoint) (method, path, body, headers) -> {
            if (path.equals("account-skilltree/" + account)) {
                assertEquals("GET", method);
                return state.deepCopy();
            }
            if (path.endsWith("/login-patch")) {
                assertFalse(body.get("apply").getAsBoolean());
                seen.incrementAndGet();
                var reply = new JsonObject();
                reply.addProperty("status", "CURRENT");
                reply.add("definitionGenerationId", body.get("definitionGenerationId"));
                reply.addProperty("stateVersion", version.get());
                return reply;
            }
            return fake.request(method, path, body, headers);
        };
        var runtime = new CharacterRuntime(config, "Dev2", endpoint, () -> 1,
                (boot, phase) -> {}, new ManualTimer());
        var progress = new dev.astralrecord.dev2.feature.skilltree.view.SkillTreeViewEvaluation.Progress(
                account, 1, 1, "adventurer", Map.of("adventurer", 1));
        try {
            runtime.start();
            var lease = runtime.open(owner, account);
            var projected = runtime.skillTreePreview(owner, account, lease, progress).orElseThrow();
            assertEquals("AVAILABLE", projected.viewer().presentations().get("1").name());
            assertEquals(Set.of(), runtime.skillPermissions(owner, account, lease, new JsonObject()));
            assertFalse(state.has("definitionGenerationId"));
            var firstUnlock = runtime.validateSkillTreeUnlock(owner, account, lease, progress, 0, "1", null, null)
                    .orElseThrow();
            assertEquals(0, firstUnlock.version());
            assertEquals("1", firstUnlock.node().nodeId());
            assertEquals(0, runtime.skillTreeWriteBasis(owner, account, lease, firstUnlock.generation(), 0,
                    firstUnlock.node().nodeId()).nodes().size());
            assertThrows(AstralApi.SnapshotConflict.class, () -> runtime.skillTreeWriteBasis(owner, account, lease,
                    firstUnlock.generation(), 0, "2"));
            assertThrows(AstralApi.SnapshotConflict.class, () -> runtime.skillTreeWriteBasis(owner, account, lease,
                    firstUnlock.generation(), 0, null));
            assertTrue(runtime.validateSkillTreeUnlock(owner, account, UUID.randomUUID(), progress, 0, "1", null, null)
                    .isEmpty());
            assertTrue(runtime.validateSkillTreeUnlock(owner, account, lease, progress, 1, "1", null, null)
                    .isEmpty());
            version.set(1);
            assertTrue(runtime.skillTreePreview(owner, account, lease, progress).isEmpty());
            assertTrue(runtime.validateSkillTreeUnlock(owner, account, lease, progress, 0, "1", null, null)
                    .isEmpty());
            runtime.close(account, lease);

            state.addProperty("isSaved", true);
            state.addProperty("version", 1);
            var node = new JsonObject();
            node.addProperty("nodeId", "1");
            state.getAsJsonArray("unlockedNodes").add(node);
            var legacy = runtime.open(owner, account);
            assertTrue(runtime.skillTreePreview(owner, account, legacy, progress).isEmpty());
            assertEquals(4, seen.get());
        } finally {
            runtime.stop();
        }
    }

    @Test public void registersAfterOneFailure() throws Exception { checkRegistrationRetry(1); }
    @Test public void registersAfterRepeatedFailures() throws Exception { checkRegistrationRetry(2); }

    private void checkRegistrationRetry(int failures) throws Exception {
        Path config = temp.newFolder().toPath();
        writeConfig(config);
        var fake = new Server();
        var states = new ArrayList<String>();
        var timer = new ManualTimer();
        var now = new AtomicLong(1);
        var runtime = new CharacterRuntime(config,"Dev2",fake,now::get,(boot,state) -> states.add(state),timer);
        var owner = UUID.randomUUID();
        var account = UUID.randomUUID();
        try {
            fake.temporaryFailure = true;
            runtime.start();
            runtime.start(); // 登録待ちの start 呼び出しで試行を重複させない
            assertEquals(1, fake.registrations.size());
            for (int attempt=1; attempt<=failures; attempt++) {
                assertFalse(runtime.ready());
                denied(() -> runtime.open(owner,account));
                assertEquals(List.of("PENDING"), states);
                assertEquals(attempt, fake.calls.size());
                assertNull(timer.heartbeat);
                assertEquals(1, timer.retries.size());
                fake.temporaryFailure = attempt < failures;
                timer.retries.removeFirst().run();
            }
            assertTrue(runtime.ready());
            assertEquals(List.of("PENDING","LIVE"), states);
            assertNotNull(runtime.open(owner,account));
            assertEquals(failures+1, fake.registrations.size());
            assertTrue(timer.retries.isEmpty());
            assertNotNull(timer.heartbeat);
            var first = fake.registrations.getFirst();
            for (var retry : fake.registrations.subList(1,fake.registrations.size())) {
                assertEquals(first.get("serverSessionId"), retry.get("serverSessionId"));
                assertEquals(first.get("serverStartedAtUtc"), retry.get("serverStartedAtUtc"));
            }
            fake.serverConflict = true;
            timer.heartbeat.run();
            assertFalse(runtime.ready());
            assertEquals(List.of("PENDING","LIVE","LOST"), states);
            denied(runtime::start);
            assertTrue(timer.retries.isEmpty());
            assertEquals(failures+1, fake.registrations.size());
        } finally { runtime.stop(); }
    }

    @Test public void stopCancelsPendingRegistration() throws Exception {
        Path config = temp.newFolder().toPath();
        writeConfig(config);
        var fake = new Server();
        var states = new ArrayList<String>();
        var timer = new ManualTimer();
        var runtime = new CharacterRuntime(config,"Dev2",fake,System::nanoTime,(boot,state) -> states.add(state),timer);
        try {
            fake.temporaryFailure = true;
            runtime.start();
            assertEquals(1, timer.retries.size());
        } finally { runtime.stop(); }
        assertTrue(timer.isShutdown());
        fake.temporaryFailure = false;
        timer.retries.removeFirst().run(); // 停止直前に取り出されたタスクも CLOSED では何もしない
        assertEquals(1, fake.registrations.size());
        assertEquals(List.of("PENDING"), states);
        assertFalse(runtime.ready());
        assertNull(timer.heartbeat);
    }

    @Test public void writesAndReplacesSaveSessionStatus() throws Exception {
        Path root = temp.newFolder().toPath();
        var expires = java.time.Instant.parse("2030-01-01T00:00:40Z");
        var status = new SaveSessionStatus(root, () -> expires);
        var boot = UUID.randomUUID();
        Path file = root.resolve(".minestom-save-session.json");
        for (String state : List.of("PENDING","LIVE")) {
            status.write(boot,state);
            var json = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            assertEquals(Set.of("pid","serverSessionId","state","updatedAtUtc","expiresAtUtc"), json.keySet());
            // 有効期限は LIVE のときだけ書き、ほかの状態では null にする。
            if (state.equals("LIVE")) assertEquals(expires.toString(), json.get("expiresAtUtc").getAsString());
            else assertTrue(json.get("expiresAtUtc").isJsonNull());
            assertEquals(ProcessHandle.current().pid(), json.get("pid").getAsLong());
            assertEquals(boot.toString(), json.get("serverSessionId").getAsString());
            assertEquals(state, json.get("state").getAsString());
            assertNotNull(java.time.Instant.parse(json.get("updatedAtUtc").getAsString()));
        }
        try (var files = Files.list(root)) { assertEquals(List.of(file), files.toList()); }
    }

    @Test public void republishesLiveWithExpiryAfterFailedWrite() throws Exception {
        Path config = temp.newFolder().toPath();
        writeConfig(config);
        Path root = temp.newFolder().toPath();
        Path file = root.resolve(".minestom-save-session.json");
        // 状態ファイルの位置を空でないディレクトリで塞ぎ、PENDING と LIVE の書き込みを失敗させる。
        Files.createDirectories(file);
        Files.writeString(file.resolve("lock"),"x");
        var fake = new Server();
        var timer = new ManualTimer();
        var now = new AtomicLong(1);
        var holder = new CharacterRuntime[1];
        var status = new SaveSessionStatus(root, () -> holder[0].liveUntil());
        var runtime = new CharacterRuntime(config,"Dev2",fake,now::get,status::write,timer);
        holder[0] = runtime;
        try {
            runtime.start();
            assertTrue(runtime.ready());
            assertTrue(Files.isDirectory(file));
            Files.delete(file.resolve("lock"));
            Files.delete(file);
            // ロックが解消した後の最初のハートビートで LIVE と有効期限を書き直す。
            now.addAndGet(TimeUnit.SECONDS.toNanos(15));
            var before = java.time.Instant.now();
            timer.heartbeat.run();
            var json = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            assertEquals("LIVE", json.get("state").getAsString());
            var expires = java.time.Instant.parse(json.get("expiresAtUtc").getAsString());
            assertFalse(expires.isBefore(before.plusSeconds(39)));
            assertFalse(expires.isAfter(java.time.Instant.now().plusSeconds(40)));
            // 保存権限の期限を過ぎた後は、ファイルの書き直しを待たずに期限切れと判定できる。
            now.addAndGet(TimeUnit.SECONDS.toNanos(41));
            assertFalse(runtime.ready());
            assertNull(runtime.liveUntil());
        } finally { runtime.stop(); }
    }

    private static final class ManualTimer extends ScheduledThreadPoolExecutor {
        final Deque<Runnable> retries = new ArrayDeque<>();
        Runnable heartbeat;

        ManualTimer() { super(1); }

        @Override public ScheduledFuture<?> schedule(Runnable task, long delay, TimeUnit unit) {
            assertEquals(10, unit.toSeconds(delay));
            retries.addLast(task);
            return super.schedule(task,1,TimeUnit.DAYS);
        }

        @Override public ScheduledFuture<?> scheduleWithFixedDelay(Runnable task, long initial, long delay, TimeUnit unit) {
            assertEquals(15, unit.toSeconds(initial));
            assertEquals(15, unit.toSeconds(delay));
            assertNull(heartbeat);
            heartbeat = task;
            return super.scheduleWithFixedDelay(task,1,1,TimeUnit.DAYS);
        }
    }

    public static void main(String[] args) throws Exception {
        Path d=Files.createTempDirectory("dev2-runtime-fixture-");
        var fake=new Server();
        var now=new AtomicLong(1);
        try {
            writeConfig(d);
            var runtime=new CharacterRuntime(d,"Dev2",fake,now::get);
            var owner=UUID.randomUUID(); var account=UUID.randomUUID();
            try {
                runtime.start();
                UUID first=runtime.open(owner,account);
                var proof=runtime.proof(owner,account,first);
                require("Dev2".equals(proof.get("serverId").getAsString()));
                denied(()->runtime.proof(owner,account,null));
                denied(()->runtime.proof(UUID.randomUUID(),account,first));
                denied(()->runtime.open(owner,account));
                runtime.close(account,first);
                UUID second=runtime.open(owner,account);
                runtime.close(account,first);
                denied(()->runtime.proof(owner,account,first));
                runtime.proof(owner,account,second);
                fake.temporaryFailure=true;
                now.addAndGet(TimeUnit.SECONDS.toNanos(5)); denied(runtime::heartbeat);
                runtime.proof(owner,account,second);
                fake.temporaryFailure=false;
                now.addAndGet(TimeUnit.SECONDS.toNanos(20)); runtime.heartbeat();
                now.addAndGet(TimeUnit.SECONDS.toNanos(21)); runtime.proof(owner,account,second);
                fake.renew=false; runtime.heartbeat(); denied(()->runtime.proof(owner,account,second));
                fake.renew=true; runtime.heartbeat(); denied(()->runtime.proof(owner,account,second));
                now.addAndGet(TimeUnit.SECONDS.toNanos(46)); denied(runtime::heartbeat);
            } finally { runtime.stop(); }
            fake.renew=true;
            var fenced=new CharacterRuntime(d,"Dev2",fake,now::get);
            try {
                fenced.start(); var token=fenced.open(owner,account);
                fake.serverConflict=true; denied(fenced::heartbeat);
                fake.serverConflict=false; denied(()->fenced.proof(owner,account,token)); denied(fenced::start);
            } finally { fenced.stop(); }
            Files.writeString(d.resolve("skilltree-definition.json"),"{\"different\":true}");
            denied(()->new CharacterRuntime(d,"Dev2",fake,now::get));
            require(fake.calls.stream().noneMatch(p->p.contains("publish") || p.contains("login-patch") || p.contains("operations/")));
        } finally {
            try(var files=Files.walk(d)){for(var f:files.sorted(Comparator.reverseOrder()).toList()) Files.delete(f);}
        }
    }
    interface Checked { void run() throws IOException; }
    private static void denied(Checked op) throws IOException {
        try { op.run(); throw new AssertionError("拒否が必要な操作が成功しました"); } catch(IOException expected) {}
    }
    private static void require(boolean v) { if(!v) throw new AssertionError(); }
}
