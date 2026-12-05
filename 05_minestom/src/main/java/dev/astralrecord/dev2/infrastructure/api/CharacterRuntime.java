package dev.astralrecord.dev2.infrastructure.api;

import com.google.gson.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BiConsumer;
import java.util.function.LongSupplier;

/** Dev2だけの起動・参加権限。公開世代の移行、Web編集の受付、他サーバーの権限取得は扱わない。 */
final class CharacterRuntime {
    private final String ROOT;
    private final String serverId;
    private static final long LIVE_NANOS = TimeUnit.SECONDS.toNanos(40); // APIのTTLは45秒
    private static final System.Logger LOGGER = System.getLogger(CharacterRuntime.class.getName());
    private static final SecureRandom RANDOM = new SecureRandom();
    interface Endpoint {
        JsonElement request(String method, String path, JsonObject body, Map<String,String> headers) throws IOException;
    }
    private enum Server { NEW, PENDING, LIVE, LOST, CLOSED }
    private static final class Lease {
        final UUID id = UUID.randomUUID();
        final UUID owner;
        final String token;
        volatile long deadline = Long.MIN_VALUE;
        volatile boolean closed;
        JsonObject skillTree;
        Lease(UUID owner) {
            this.owner = owner;
            byte[] random = new byte[32];
            RANDOM.nextBytes(random);
            token = HexFormat.of().formatHex(random);
        }
    }
    private final Endpoint api;
    private final String generation, canonical, key;
    private final SkillTreePermissions skillTreePermissions;
    private final long revision;
    private final UUID boot = UUID.randomUUID();
    private final Instant started = Instant.now();
    private final LongSupplier clock;
    private final BiConsumer<UUID,String> saveState;
    private final Map<UUID,Lease> leases = new ConcurrentHashMap<>();
    private final ScheduledExecutorService timer;
    private volatile Server server = Server.NEW;
    private volatile long deadline;
    private boolean registrationFailed;
    private long lastRegistrationWarning;

    CharacterRuntime(Path config, String serverId, Endpoint api, LongSupplier clock) throws IOException {
        this(config, serverId, api, clock, (boot, state) -> {});
    }

    CharacterRuntime(Path config, String serverId, Endpoint api, LongSupplier clock, BiConsumer<UUID,String> saveState) throws IOException {
        this(config, serverId, api, clock, saveState, Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().daemon().name("dev2-character-runtime").factory()));
    }

    CharacterRuntime(Path config, String serverId, Endpoint api, LongSupplier clock, BiConsumer<UUID,String> saveState,
                     ScheduledExecutorService timer) throws IOException {
        this.serverId = serverId;
        ROOT = "skilltree/runtime/servers/" + serverId;
        this.api = api;
        this.clock = clock;
        this.saveState = saveState;
        this.timer = timer;
        var settings = JsonParser.parseString(Files.readString(config.resolve("skilltree-runtime.json"))).getAsJsonObject();
        generation = settings.get("generation").getAsString();
        key = settings.get("runtime_key").getAsString();
        revision = settings.get("publication_revision").getAsLong();
        byte[] raw = Files.readAllBytes(config.resolve("skilltree-definition.json"));
        if (raw.length > 4 * 1024 * 1024 || key.isBlank() || revision < 1) throw new IOException("Dev2の世代設定が不正です");
        try {
            if (!HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw)).equals(generation))
                throw new IOException("配布された既存スキルツリー世代のハッシュが一致しません");
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
        canonical = new String(raw, StandardCharsets.UTF_8);
        if (!(JsonParser.parseString(canonical) instanceof JsonObject definition)) throw new IOException("世代定義が不正です");
        skillTreePermissions = new SkillTreePermissions(definition, settings);
    }

    synchronized void start() throws IOException {
        if (server == Server.LIVE || server == Server.PENDING) return;
        if (server != Server.NEW) throw new IOException("この起動セッションの保存権限は無効です");
        transition(Server.PENDING);
        register();
    }

    private synchronized void register() {
        if (server != Server.PENDING) return;
        JsonObject body = base();
        body.addProperty("serverStartedAtUtc",started.toString());
        body.addProperty("publicationRevision",revision);
        body.addProperty("pluginVersion","AstralRecord-Minestom-Dev2");
        body.addProperty("compatibilityVersion","skilltree-operation-v2");
        body.addProperty("canonicalSnapshotJson",canonical);
        body.addProperty("ready",true);
        long grant = clock.getAsLong() + LIVE_NANOS;
        try {
            checkServer(call("PUT",ROOT,body));
        } catch (IOException | RuntimeException failure) {
            long now = clock.getAsLong();
            if (!registrationFailed || now - lastRegistrationWarning >= TimeUnit.MINUTES.toNanos(1)) {
                LOGGER.log(System.Logger.Level.WARNING,"共有APIにDev2の保存セッションを登録できませんでした。参加の受付を止め、10秒後に再試行します。");
                lastRegistrationWarning = now;
            }
            registrationFailed = true;
            timer.schedule(this::register, 10, TimeUnit.SECONDS);
            return;
        }
        deadline = grant;
        transition(Server.LIVE);
        if (registrationFailed) LOGGER.log(System.Logger.Level.INFO,"再試行でDev2の保存セッションを登録しました。");
        timer.scheduleWithFixedDelay(() -> {
            try { heartbeat(); }
            catch (Exception failure) {
                LOGGER.log(System.Logger.Level.WARNING,"Dev2の保存権限の更新に失敗しました。");
            }
        }, 15, 15, TimeUnit.SECONDS);
    }

    boolean ready() {
        return server == Server.LIVE && clock.getAsLong() < deadline;
    }

    /** 保存権限の失効予定時刻。外部へ公開する状態ファイルの有効期限に使う。 */
    Instant liveUntil() {
        long remaining = deadline - clock.getAsLong();
        return server == Server.LIVE && remaining > 0 ? Instant.now().plusNanos(remaining) : null;
    }

    private void transition(Server next) {
        server = next;
        saveState.accept(boot,next.name());
    }

    UUID open(UUID owner, UUID account) throws IOException {
        requireLive();
        Lease lease = new Lease(owner);
        if (leases.putIfAbsent(account,lease) != null) throw new IOException("このキャラクターには既に参加セッションがあります");
        synchronized (lease) {
            try {
                long grant = clock.getAsLong() + LIVE_NANOS;
                var r = call("POST",accountPath(account,"sessions"),session(lease));
                if (!r.getAsJsonObject().get("acquired").getAsBoolean()) throw new IOException("保存権限を取得できません");
                // 現行世代で読めることを確認する。ノードの自動移行やパッチ適用はしない。
                Map<String,String> headers = Map.of("X-SkillTree-Generation",generation,"X-SkillTree-Server",serverId,
                        "X-SkillTree-Boot",boot.toString(),"X-SkillTree-Account-Session",lease.id.toString(),"X-SkillTree-Account-Token",lease.token);
                var state = api.request("GET","account-skilltree/"+account,null,headers).getAsJsonObject();
                if (!account.toString().equalsIgnoreCase(state.get("accountId").getAsString())) throw new IOException("ツリー状態の所有者が一致しません");
                var id = state.get("definitionGenerationId");
                if (id != null && !id.isJsonNull() && !generation.equals(id.getAsString())) throw new IOException("スキルツリー定義の世代が一致しません");
                if (id != null && !id.isJsonNull()) lease.skillTree = state.deepCopy();
                requireLive();
                lease.deadline = grant;
                return lease.id;
            } catch (IOException | RuntimeException failure) {
                try { close(account,lease.id); } catch (Exception ignored) { /* 未取得の権限は閉じられない */ }
                throw failure;
            }
        }
    }

    boolean valid(UUID owner, UUID account, UUID expected) {
        if (owner == null || account == null || expected == null) return false;
        long now = clock.getAsLong();
        if (server != Server.LIVE || now >= deadline) return false;
        Lease lease = leases.get(account);
        return lease != null && !lease.closed && owner.equals(lease.owner) && expected.equals(lease.id) && now < lease.deadline;
    }
    JsonObject proof(UUID owner, UUID account, UUID expected) throws IOException {
        Lease lease = leases.get(account);
        if (lease == null) throw new AstralApi.SnapshotConflict("このキャラクターの保存権限がありません");
        synchronized (lease) {
            if (!valid(owner,account,expected)) throw new AstralApi.SnapshotConflict("参加セッションの保存権限が失効しました");
            var proof = session(lease);
            proof.addProperty("serverId",serverId);
            return proof;
        }
    }

    Set<String> skillPermissions(UUID owner, UUID account, UUID expected, JsonObject progress) throws IOException {
        Lease lease = leases.get(account);
        if (lease == null) return Set.of();
        synchronized (lease) {
            if (!valid(owner, account, expected) || lease.skillTree == null) return Set.of();
            return skillTreePermissions.unlockedSkills(lease.skillTree, progress);
        }
    }

    void invalidate(UUID account, UUID expected) {
        Lease l = leases.get(account);
        if (l != null && l.id.equals(expected)) {
            synchronized (l) { l.deadline = Long.MIN_VALUE; }
        }
    }

    synchronized void heartbeat() throws IOException {
        if (server == Server.LIVE && !ready()) transition(Server.LOST);
        requireLive();
        try {
            long grant = clock.getAsLong() + LIVE_NANOS;
            var body = base(); body.addProperty("ready",true);
            checkServer(call("POST",ROOT+"/heartbeat",body));
            deadline = grant;
            // 有効期限を延ばし、前回の書き込みに失敗していても最新状態を公開し直す。
            saveState.accept(boot,server.name());
        } catch (AstralApi.SnapshotConflict | AstralApi.RequestRejected | RuntimeException failure) {
            transition(Server.LOST);
            throw failure;
        }
        var accounts = new ArrayList<>(leases.entrySet());
        for (int from=0; from<accounts.size(); from+=32) {
            var batch = accounts.subList(from, Math.min(accounts.size(),from+32));
            var items = new JsonArray();
            Map<UUID,Lease> renewing = new HashMap<>();
            long start = clock.getAsLong();
            for (var e : batch) {
                Lease lease = e.getValue();
                synchronized (lease) {
                    if (lease.closed || start >= lease.deadline) continue;
                    var item = new JsonObject();
                    item.addProperty("accountId",e.getKey().toString()); item.add("session",session(lease));
                    items.add(item); renewing.put(e.getKey(),lease);
                }
            }
            if (items.isEmpty()) continue;
            var body = new JsonObject(); body.add("items",items);
            var accepted = new HashSet<UUID>();
            try {
                for (var r : call("POST",ROOT+"/accounts/heartbeat",body).getAsJsonArray()) {
                    var result = r.getAsJsonObject();
                    if (result.get("renewed").getAsBoolean()) accepted.add(UUID.fromString(result.get("accountId").getAsString()));
                }
            } catch (AstralApi.SnapshotConflict | AstralApi.RequestRejected | RuntimeException rejected) {
                renewing.values().forEach(l -> l.deadline = Long.MIN_VALUE);
                throw rejected;
            }
            renewing.forEach((id,l) -> {
                synchronized (l) {
                    if (!l.closed && l.deadline > start) l.deadline = accepted.contains(id) ? start + LIVE_NANOS : Long.MIN_VALUE;
                }
            });
        }
    }

    void close(UUID account, UUID expected) throws IOException {
        Lease lease = leases.get(account);
        if (lease == null || !lease.id.equals(expected)) return;
        synchronized (lease) {
            if (lease.closed) return;
            lease.closed = true;
            try {
                var body = session(lease);
                body.addProperty("playerStateVersion",-1);
                body.addProperty("evaluationFingerprint","");
                body.addProperty("editEligible",false); body.addProperty("offlineConfirmed",false);
                body.add("view",new JsonObject());
                call("POST",accountPath(account,"session-close"),body);
            } finally { leases.remove(account,lease); }
        }
    }

    synchronized void stop() {
        Server was = server;
        server = Server.CLOSED;
        timer.shutdownNow();
        leases.forEach((id,lease) -> {
            try { close(id,lease.id); }
            catch (Exception failure) {
                System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING,"参加セッションの終了通知に失敗しました。");
            }
        });
        if (was == Server.LIVE) {
            var body = base(); body.addProperty("ready",false);
            try { call("POST",ROOT+"/heartbeat",body); }
            catch (Exception ignored) { /* API側でもTTLで失効する */ }
        }
    }

    private void requireLive() throws IOException {
        if (!ready()) throw new IOException("Dev2の保存権限が有効ではありません");
    }
    private void checkServer(JsonElement raw) throws IOException {
        var r = raw.getAsJsonObject();
        if (!r.get("ready").getAsBoolean() || !serverId.equals(r.get("serverId").getAsString()) ||
                !boot.toString().equalsIgnoreCase(r.get("serverSessionId").getAsString()) ||
                !generation.equals(r.get("definitionGenerationId").getAsString())) throw new AstralApi.SnapshotConflict("Dev2の起動世代が一致しません");
    }
    private JsonElement call(String method,String path,JsonObject body) throws IOException {
        return api.request(method,path,body,Map.of("X-SkillTree-Runtime-Key",key));
    }
    private JsonObject base() {
        var j = new JsonObject(); j.addProperty("serverSessionId",boot.toString()); j.addProperty("definitionGenerationId",generation); return j;
    }
    private JsonObject session(Lease l) {
        var j=base(); j.addProperty("accountSessionId",l.id.toString()); j.addProperty("accountLeaseToken",l.token); return j;
    }
    private String accountPath(UUID account,String action) { return ROOT+"/accounts/"+account+"/"+action; }
}
