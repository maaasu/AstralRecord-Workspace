package dev.astralrecord.server.infrastructure.api;

import com.google.gson.*;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.skill.tree.view.SkillTreeDisplays;
import dev.astralrecord.server.feature.skill.tree.view.SkillTreeViewEvaluation;
import dev.astralrecord.server.feature.skill.tree.view.SkillTreeViewPlan;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.LongSupplier;

/** Devだけの起動・参加権限。公開世代の移行、Web編集の受付、他サーバーの権限取得は扱わない。 */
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
        boolean noSavedSkillTree;
        volatile boolean uncertainSkillTreeWrite;
        SkillTreeViewEvaluation.Progress cachedProgress;
        long viewSequence;
        long lastUploadedViewVersion = -1L;
        String lastUploadedProgressKey;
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
    private final Object previewLock = new Object();
    private volatile Optional<PreviewDefinition> previewDefinition;
    private record PreviewDefinition(SkillTreeViewPlan plan, SkillTreeViewEvaluation evaluation, JsonObject rawDefinition) {}
    private final long revision;
    private final UUID boot = UUID.randomUUID();
    private final Instant started = Instant.now();
    UUID bootId() { return boot; }
    private final LongSupplier clock;
    private final BiConsumer<UUID,String> saveState;
    private final Map<UUID,Lease> leases = new ConcurrentHashMap<>();
    private final ScheduledExecutorService timer;
    private final ApiFailureReporter heartbeatFailureLog;
    private volatile Server server = Server.NEW;
    private volatile long deadline;
    private boolean registrationFailed;
    private long lastRegistrationWarning;
    private final AtomicBoolean lostReported = new AtomicBoolean();
    private volatile boolean webServerBoostProcessorReady;
    private volatile String webServerBoostCanonicalServerId;
    private volatile boolean webServerBoostMismatchWarned;

    CharacterRuntime(Path config, String serverId, Endpoint api, LongSupplier clock) throws IOException {
        this(config, serverId, api, clock, (boot, state) -> {});
    }

    CharacterRuntime(Path config, String serverId, Endpoint api, LongSupplier clock, BiConsumer<UUID,String> saveState) throws IOException {
        this(config, serverId, api, clock, saveState, Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().daemon().name("dev-character-runtime").factory()));
    }

    CharacterRuntime(Path config, String serverId, Endpoint api, LongSupplier clock, BiConsumer<UUID,String> saveState,
                     ScheduledExecutorService timer) throws IOException {
        this.serverId = serverId;
        ROOT = "skilltree/runtime/servers/" + serverId;
        this.api = api;
        this.clock = clock;
        this.saveState = saveState;
        this.timer = timer;
        this.heartbeatFailureLog = new ApiFailureReporter(
                LOGGER, "Devの保存権限の更新", "CharacterRuntime#heartbeat", clock, TimeUnit.MINUTES.toNanos(5));
        var settings = JsonParser.parseString(Files.readString(config.resolve("skilltree-runtime.json"))).getAsJsonObject();
        generation = settings.get("generation").getAsString();
        key = settings.get("runtime_key").getAsString();
        revision = settings.get("publication_revision").getAsLong();
        byte[] raw = Files.readAllBytes(config.resolve("skilltree-definition.json"));
        if (raw.length > 4 * 1024 * 1024 || key.isBlank() || revision < 1) throw new IOException("Devの世代設定が不正です");
        try {
            if (!HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw)).equals(generation))
                throw new IOException("配布された既存スキルツリー世代のハッシュが一致しません");
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
        canonical = new String(raw, StandardCharsets.UTF_8);
        if (!(JsonParser.parseString(canonical) instanceof JsonObject definition)) throw new IOException("世代定義が不正です");
        skillTreePermissions = new SkillTreePermissions(definition, settings);
    }

    SkillTreeViewEvaluation.InitialPoints skillTreeInitialPoints() { return skillTreePermissions.initialPoints(); }

    private Optional<PreviewDefinition> previewDefinition() {
        Optional<PreviewDefinition> cached = previewDefinition;
        if (cached != null) return cached;
        synchronized (previewLock) {
            cached = previewDefinition;
            if (cached != null) return cached;
            if (server == Server.CLOSED) return Optional.empty();
            try {
                var definition = JsonParser.parseString(canonical).getAsJsonObject();
                var plan = SkillTreeViewPlan.fromCanonicalDefinition(generation, definition);
                cached = SkillTreeViewEvaluation.fromCanonicalDefinition(generation, definition, skillTreePermissions.initialPoints())
                        .map(evaluation -> new PreviewDefinition(plan, evaluation, definition));
            } catch (RuntimeException invalid) {
                ServerExceptions.report("CharacterRuntime#previewDefinition", invalid);
                cached = Optional.empty();
            }
            previewDefinition = cached;
            return cached;
        }
    }

    enum LoginPatchStatus {
        CURRENT, APPLIED, UPDATE_REQUIRED, CHANNEL_OUTDATED, UNPUBLISHED, INCOMPATIBLE, LEGACY_REQUIRES_REPAIR
    }

    private record LoginPatchResult(LoginPatchStatus status, int stateVersion, List<String> removedNodeIds) {}

    record LoginPatchPreview(LoginPatchStatus status, int stateVersion) {
        boolean matchesSavedVersion(JsonElement saved) {
            if (status != LoginPatchStatus.CURRENT || !(saved instanceof JsonPrimitive version)
                    || !version.isNumber()) return false;
            try {
                return version.getAsBigDecimal().intValueExact() == stateVersion;
            } catch (ArithmeticException | NumberFormatException invalid) {
                return false;
            }
        }
    }

    /**
     * 保存を要求せず、ゲームスレッド外で現キャラクターを照合する。
     * APIは初回view公開前に限り認める。現Devは編集用viewを公開しない。
     */
    LoginPatchPreview previewLoginPatch(UUID owner, UUID account, UUID expected) throws IOException {
        var lease = leases.get(account);
        if (lease == null || !valid(owner, account, expected)) {
            throw new AstralApi.SnapshotConflict("スキルツリーの参加セッションが無効です");
        }
        var result = requestLoginPatch(account, lease, false, 0, List.of());
        if (!valid(owner, account, expected)) {
            throw new AstralApi.SnapshotConflict("照合中に参加セッションが無効になりました");
        }
        var check = new LoginPatchPreview(result.status(), result.stateVersion());
        if (lease.uncertainSkillTreeWrite && result.status() == LoginPatchStatus.CURRENT)
            refreshConfirmedTree(owner, account, expected, lease, check);
        return check;
    }

    private LoginPatchResult requestLoginPatch(UUID account, Lease lease, boolean apply,
                                               int expectedStateVersion, List<String> removeNodeIds) throws IOException {
        var request = session(lease);
        request.addProperty("apply", apply);
        if (apply) request.addProperty("expectedStateVersion", expectedStateVersion);
        var requestedRemovals = new JsonArray();
        removeNodeIds.forEach(requestedRemovals::add);
        request.add("removeNodeIds", requestedRemovals);
        var response = call("POST", accountPath(account, "login-patch"), request);
        try {
            var result = response.getAsJsonObject();
            if (!generation.equals(result.get("definitionGenerationId").getAsString())) {
                throw new AstralApi.SnapshotConflict("スキルツリーの公開世代が一致しません");
            }
            var status = LoginPatchStatus.valueOf(result.get("status").getAsString());
            var version = result.getAsJsonPrimitive("stateVersion");
            if (!version.isNumber()) throw new IllegalArgumentException("stateVersion");
            int number = version.getAsBigDecimal().intValueExact();
            if (number < 0) throw new IllegalArgumentException("stateVersion");
            var confirmedRemovals = new ArrayList<String>();
            var removedElement = result.get("removedNodeIds");
            if (removedElement != null && !removedElement.isJsonNull()) {
                if (!removedElement.isJsonArray()) throw new IllegalArgumentException("removedNodeIds");
                for (var node : removedElement.getAsJsonArray()) {
                    if (!(node instanceof JsonPrimitive text) || !text.isString())
                        throw new IllegalArgumentException("removedNodeIds");
                    confirmedRemovals.add(text.getAsString());
                }
            }
            return new LoginPatchResult(status, number, List.copyOf(confirmedRemovals));
        } catch (RuntimeException invalid) {
            throw new IOException("スキルツリーの照合応答が不正です", invalid);
        }
    }

    void uncertainSkillTreeWrite(UUID account, UUID expected) {
        var lease = leases.get(account);
        if (lease != null && lease.id.equals(expected)) lease.uncertainSkillTreeWrite = true;
    }

    /** 受領を確認できなかった保存も、APIが返す確定済みの版から表示を復元する。 */
    private void refreshConfirmedTree(UUID owner, UUID account, UUID expected, Lease lease, LoginPatchPreview check)
            throws IOException {
        JsonObject previous;
        synchronized (lease) {
            previous = lease.skillTree;
            if (previous == null ? check.stateVersion() == 0
                    : check.matchesSavedVersion(previous.get("version"))) return;
        }
        var saved = readSkillTree(account, lease);
        if (!account.toString().equalsIgnoreCase(savedString(saved, "accountId"))
                || !generation.equals(savedString(saved, "definitionGenerationId"))
                || !check.matchesSavedVersion(saved.get("version"))
                || !(saved.get("isSaved") instanceof JsonPrimitive flag) || !flag.isBoolean() || !flag.getAsBoolean()
                || !(saved.get("unlockedNodes") instanceof JsonArray))
            throw new IOException("保存先のスキルツリーの版を確認できません");
        synchronized (lease) {
            if (lease.skillTree == previous && valid(owner, account, expected)) {
                lease.skillTree = saved;
                lease.noSavedSkillTree = false;
                lease.uncertainSkillTreeWrite = false;
            }
        }
    }

    void cacheSkillTreeProgress(UUID owner, UUID account, UUID expected, SkillTreeViewEvaluation.Progress progress) {
        var lease = leases.get(account);
        if (lease == null || progress == null || !account.equals(progress.accountId())) return;
        synchronized (lease) {
            if (valid(owner, account, expected)) lease.cachedProgress = progress;
        }
    }

    Optional<SkillTreeViewEvaluation.Progress> cachedSkillTreeProgress(UUID owner, UUID account, UUID expected,
                                                                       int level, String classId, int classLevel) {
        var lease = leases.get(account);
        if (lease == null || classId == null) return Optional.empty();
        synchronized (lease) {
            if (!valid(owner, account, expected) || lease.cachedProgress == null) return Optional.empty();
            var cached = lease.cachedProgress;
            if (!account.equals(cached.accountId()) || cached.level() != level
                    || !classId.equalsIgnoreCase(cached.currentClass())) return Optional.empty();
            Integer cachedClassLevel = cached.classLevels().get(cached.currentClass());
            if (cachedClassLevel == null || cachedClassLevel != classLevel) return Optional.empty();
            return Optional.of(cached);
        }
    }

    Optional<SkillTreeDisplays.Evaluated> skillTreePreviewLocal(UUID owner, UUID account, UUID expected,
                                                                SkillTreeViewEvaluation.Progress progress) {
        var lease = leases.get(account);
        if (lease == null || !progress.accountId().equals(account)) return Optional.empty();
        JsonObject snapshot;
        boolean firstVisit;
        synchronized (lease) {
            if (!ready() || !valid(owner, account, expected) || lease.uncertainSkillTreeWrite) return Optional.empty();
            snapshot = lease.skillTree == null ? null : lease.skillTree.deepCopy();
            firstVisit = lease.noSavedSkillTree;
        }
        if (snapshot == null && !firstVisit) return Optional.empty();
        var definition = previewDefinition();
        if (definition.isEmpty()) return Optional.empty();
        var displayed = snapshot != null ? snapshot : emptyPreviewState(account);
        var view = definition.flatMap(d -> d.evaluation().evaluateWithPoints(progress, displayed)
                .map(evaluated -> new SkillTreeDisplays.Evaluated(d.plan(), evaluated.viewer(), evaluated.points())));
        return ready() && valid(owner, account, expected) ? view : Optional.empty();
    }

    Optional<AstralApi.SkillTreeOffer> skillTreeOfferLocal(UUID owner, UUID account, UUID expected,
            SkillTreeViewEvaluation.Progress progress, String nodeId) {
        var lease = leases.get(account);
        if (lease == null || !account.equals(progress.accountId())) return Optional.empty();
        JsonObject basis;
        synchronized (lease) {
            if (!ready() || !valid(owner, account, expected) || lease.uncertainSkillTreeWrite) return Optional.empty();
            basis = lease.skillTree == null && lease.noSavedSkillTree ? emptyPreviewState(account) : lease.skillTree;
            if (basis == null) return Optional.empty();
            basis = basis.deepCopy();
        }
        var definition = previewDefinition();
        if (definition.isEmpty()) return Optional.empty();
        if (!(basis.get("version") instanceof JsonPrimitive version) || !version.isNumber()) return Optional.empty();
        int stateVersion;
        try {
            stateVersion = version.getAsBigDecimal().intValueExact();
        } catch (ArithmeticException | NumberFormatException invalid) {
            return Optional.empty();
        }
        var options = definition.get().evaluation().unlockOptions(progress, basis, nodeId);
        return valid(owner, account, expected)
                ? options.map(choice -> new AstralApi.SkillTreeOffer(generation, stateVersion, choice))
                : Optional.empty();
    }

    Optional<SkillTreeViewEvaluation.RelockDraft> skillTreeRelockPreviewLocal(UUID owner, UUID account, UUID expected,
            SkillTreeViewEvaluation.Progress progress, String nodeId) {
        var lease = leases.get(account);
        if (lease == null || !account.equals(progress.accountId())) return Optional.empty();
        JsonObject basis;
        synchronized (lease) {
            if (!ready() || !valid(owner, account, expected) || lease.uncertainSkillTreeWrite || lease.skillTree == null)
                return Optional.empty();
            basis = lease.skillTree.deepCopy();
        }
        var definition = previewDefinition();
        if (definition.isEmpty()) return Optional.empty();
        var draft = definition.get().evaluation().draftRelock(progress, basis, nodeId);
        return ready() && valid(owner, account, expected) ? draft : Optional.empty();
    }

    Optional<SkillTreeViewEvaluation.RelockCheck> inspectSkillTreeRelockLocal(UUID owner, UUID account, UUID expected,
            SkillTreeViewEvaluation.Progress progress, String nodeId) {
        var lease = leases.get(account);
        if (lease == null || !account.equals(progress.accountId())) return Optional.empty();
        JsonObject basis;
        synchronized (lease) {
            if (!ready() || !valid(owner, account, expected) || lease.uncertainSkillTreeWrite) return Optional.empty();
            boolean firstVisit = lease.skillTree == null;
            if (firstVisit && !lease.noSavedSkillTree) return Optional.empty();
            basis = firstVisit ? emptyPreviewState(account) : lease.skillTree.deepCopy();
        }
        var definition = previewDefinition();
        if (definition.isEmpty()) return Optional.empty();
        var check = definition.get().evaluation().inspectRelock(progress, basis, nodeId);
        return ready() && valid(owner, account, expected) ? check : Optional.empty();
    }

    Optional<Map<String, SkillTreeViewEvaluation.Modifier>> skillTreeModifiersLocal(UUID owner, UUID account,
            UUID expected, SkillTreeViewEvaluation.Progress progress) {
        var lease = leases.get(account);
        if (lease == null || !account.equals(progress.accountId())) return Optional.empty();
        var definition = previewDefinition();
        if (definition.isEmpty()) return Optional.empty();
        synchronized (lease) {
            if (!valid(owner, account, expected) || lease.uncertainSkillTreeWrite) return Optional.empty();
            if (lease.skillTree == null) return lease.noSavedSkillTree ? Optional.of(Map.of()) : Optional.empty();
            return definition.get().evaluation().earnedModifiers(progress, lease.skillTree);
        }
    }

    Optional<SkillTreeDisplays.Evaluated> skillTreePreview(UUID owner, UUID account, UUID expected,
                                                           SkillTreeViewEvaluation.Progress progress) throws IOException {
        var lease = leases.get(account);
        if (lease == null || !progress.accountId().equals(account)) return Optional.empty();
        JsonObject snapshot;
        boolean firstVisit;
        var check = previewLoginPatch(owner, account, expected);
        synchronized (lease) {
            if (!ready() || !valid(owner, account, expected)) return Optional.empty();
            snapshot = lease.skillTree == null ? null : lease.skillTree.deepCopy();
            firstVisit = lease.noSavedSkillTree;
        }
        if (snapshot == null && !firstVisit) return Optional.empty();
        var definition = previewDefinition();
        if (definition.isEmpty()) return Optional.empty();
        // 保存用状態や解放権限には渡さない。GETと照合が揃ったときだけ画面用の空状態を作る。
        var displayed = snapshot != null ? snapshot : emptyPreviewState(account);
        if (!check.matchesSavedVersion(displayed.get("version"))) return Optional.empty();
        var view = definition.flatMap(d -> d.evaluation().evaluateWithPoints(progress, displayed)
                .map(evaluated -> new SkillTreeDisplays.Evaluated(d.plan(), evaluated.viewer(), evaluated.points())));
        return ready() && valid(owner, account, expected) ? view : Optional.empty();
    }

    Optional<AstralApi.SkillTreeOffer> skillTreeOffer(UUID owner, UUID account, UUID expected,
            SkillTreeViewEvaluation.Progress progress, String nodeId) throws IOException {
        var lease = leases.get(account);
        if (lease == null || !account.equals(progress.accountId())) return Optional.empty();
        JsonObject basis;
        var check = previewLoginPatch(owner, account, expected);
        synchronized (lease) {
            if (!ready() || !valid(owner, account, expected)) return Optional.empty();
            basis = lease.skillTree == null && lease.noSavedSkillTree ? emptyPreviewState(account) : lease.skillTree;
            if (basis == null) return Optional.empty();
            basis = basis.deepCopy();
        }
        var definition = previewDefinition();
        if (definition.isEmpty()) return Optional.empty();
        if (!check.matchesSavedVersion(basis.get("version"))) return Optional.empty();
        var options = definition.get().evaluation().unlockOptions(progress, basis, nodeId);
        return valid(owner, account, expected)
                ? options.map(choice -> new AstralApi.SkillTreeOffer(generation, check.stateVersion(), choice))
                : Optional.empty();
    }

    Optional<SkillTreeViewEvaluation.RelockCheck> inspectSkillTreeRelock(UUID owner, UUID account, UUID expected,
            SkillTreeViewEvaluation.Progress progress, String nodeId) throws IOException {
        var lease = leases.get(account);
        if (lease == null || !account.equals(progress.accountId())) return Optional.empty();
        JsonObject basis;
        boolean firstVisit;
        synchronized (lease) {
            if (!ready() || !valid(owner, account, expected)) return Optional.empty();
            firstVisit = lease.skillTree == null;
            if (firstVisit && !lease.noSavedSkillTree) return Optional.empty();
            basis = firstVisit ? emptyPreviewState(account) : lease.skillTree.deepCopy();
        }
        var definition = previewDefinition();
        if (definition.isEmpty() || !previewLoginPatch(owner, account, expected).matchesSavedVersion(basis.get("version")))
            return Optional.empty();
        var check = definition.get().evaluation().inspectRelock(progress,basis,nodeId);
        synchronized (lease) {
            boolean unchanged = firstVisit ? lease.skillTree == null && lease.noSavedSkillTree : basis.equals(lease.skillTree);
            return ready() && valid(owner, account, expected) && unchanged ? check : Optional.empty();
        }
    }

    record PreparedSkillTreeRelock(UUID owner, UUID account, UUID lease, SkillTreeViewEvaluation.RelockDraft draft,
                                   JsonObject authority) {
        PreparedSkillTreeRelock { authority = authority.deepCopy(); }
        @Override public JsonObject authority() { return authority.deepCopy(); }
    }

    Optional<PreparedSkillTreeRelock> prepareSkillTreeRelock(UUID owner, UUID account, UUID expected,
            SkillTreeViewEvaluation.Progress progress, String nodeId) throws IOException {
        var lease = leases.get(account);
        if (lease == null || !account.equals(progress.accountId())) return Optional.empty();
        JsonObject basis;
        synchronized (lease) {
            if (!ready() || !valid(owner, account, expected) || lease.skillTree == null) return Optional.empty();
            basis = lease.skillTree.deepCopy();
        }
        var definition = previewDefinition();
        if (definition.isEmpty() || !previewLoginPatch(owner, account, expected).matchesSavedVersion(basis.get("version")))
            return Optional.empty();
        var draft = definition.get().evaluation().draftRelock(progress, basis, nodeId);
        synchronized (lease) {
            if (draft.isEmpty() || !ready() || !valid(owner, account, expected) || !basis.equals(lease.skillTree))
                return Optional.empty();
            var save = skillTreeWriteBasis(owner, account, expected, draft.get().generation(),
                    draft.get().expectedVersion(), null);
            return Optional.of(new PreparedSkillTreeRelock(owner,account,expected,draft.get(),save.authority()));
        }
    }

    record ValidatedSkillTreeUnlock(UUID owner, UUID account, UUID lease, String generation, int version,
                                    SkillTreeViewEvaluation.UnlockChoice node) {}

    /** 別世代・別キャラ・古い画面を除外し、保存直前にその時点の選択を再照合する。 */
    Optional<ValidatedSkillTreeUnlock> validateSkillTreeUnlock(UUID owner, UUID account, UUID expected,
            SkillTreeViewEvaluation.Progress progress, int displayedVersion, String nodeId,
            String sourceClass, String status) throws IOException {
        var lease = leases.get(account);
        if (lease == null || !progress.accountId().equals(account) || displayedVersion < 0
                || displayedVersion == Integer.MAX_VALUE) return Optional.empty();
        JsonObject basis;
        synchronized (lease) {
            if (!ready() || !valid(owner, account, expected)) return Optional.empty();
            basis = lease.skillTree == null && lease.noSavedSkillTree ? emptyPreviewState(account) : lease.skillTree;
            if (basis == null || !AstralApi.receiptNumberEquals(basis.get("version"), displayedVersion))
                return Optional.empty();
            basis = basis.deepCopy();
        }
        var definition = previewDefinition();
        if (definition.isEmpty()) return Optional.empty();
        var preview = previewLoginPatch(owner, account, expected);
        if (!preview.matchesSavedVersion(basis.get("version"))) return Optional.empty();
        var allowed = definition.get().evaluation().validateUnlock(progress, basis, nodeId, sourceClass, status);
        synchronized (lease) {
            if (!valid(owner, account, expected)
                    || (lease.skillTree == null ? !lease.noSavedSkillTree || displayedVersion != 0
                            : !lease.skillTree.equals(basis))) return Optional.empty();
        }
        return allowed.map(choice -> new ValidatedSkillTreeUnlock(owner, account, expected, generation, displayedVersion, choice));
    }

    Optional<Map<String, SkillTreeViewEvaluation.Modifier>> skillTreeModifiers(UUID owner, UUID account,
            UUID expected, SkillTreeViewEvaluation.Progress progress) throws IOException {
        var lease = leases.get(account);
        if (lease == null || !account.equals(progress.accountId())) return Optional.empty();
        var definition = previewDefinition();
        if (definition.isEmpty()) return Optional.empty();
        if (lease.uncertainSkillTreeWrite) previewLoginPatch(owner, account, expected);
        synchronized (lease) {
            if (!valid(owner, account, expected)) return Optional.empty();
            if (lease.skillTree == null) return lease.noSavedSkillTree ? Optional.of(Map.of()) : Optional.empty();
            return definition.get().evaluation().earnedModifiers(progress, lease.skillTree);
        }
    }

    private JsonObject emptyPreviewState(UUID account) {
        var result = new JsonObject();
        result.addProperty("accountId", account.toString());
        result.addProperty("definitionGenerationId", generation);
        result.addProperty("version", 0);
        result.add("unlockedNodes", new JsonArray());
        return result;
    }

    private static boolean confirmsNoSavedSkillTree(JsonObject state) {
        return state.get("isSaved") instanceof JsonPrimitive saved && saved.isBoolean() && !saved.getAsBoolean()
                && (!state.has("accountSkillTreeStateId") || state.get("accountSkillTreeStateId").isJsonNull())
                && state.get("unlockedNodes") instanceof JsonArray nodes && nodes.isEmpty()
                && new LoginPatchPreview(LoginPatchStatus.CURRENT, 0).matchesSavedVersion(state.get("version"));
    }

    synchronized void start() throws IOException {
        if (server == Server.LIVE || server == Server.PENDING) return;
        if (server != Server.NEW) throw new IOException("この起動セッションの保存権限は無効です");
        transition(Server.PENDING);
        ApiConnectionStatus.forServer().run(this::register);
    }

    private synchronized void register() {
        if (server != Server.PENDING) return;
        JsonObject body = base();
        body.addProperty("serverStartedAtUtc",started.toString());
        body.addProperty("publicationRevision",revision);
        body.addProperty("pluginVersion","AstralRecord-Minestom-Dev");
        body.addProperty("compatibilityVersion","skilltree-operation-v2");
        body.addProperty("canonicalSnapshotJson",canonical);
        body.addProperty("ready",true);
        body.addProperty("webServerBoostReady",false);
        long grant = clock.getAsLong() + LIVE_NANOS;
        try {
            checkServer(call("PUT",ROOT,body));
        } catch (IOException | RuntimeException failure) {
            long now = clock.getAsLong();
            if (!registrationFailed || now - lastRegistrationWarning >= TimeUnit.MINUTES.toNanos(1)) {
                var externalReason = ApiFailureReporter.describeExternalFailure(failure);
                if (externalReason.isPresent()) {
                    LOGGER.log(System.Logger.Level.WARNING,
                            "共有APIにDevの保存セッションを登録できませんでした（" + externalReason.get()
                                    + "）。参加の受付を止め、10秒後に再試行します。");
                } else {
                    LOGGER.log(System.Logger.Level.WARNING,
                            "共有APIにDevの保存セッションを登録できませんでした。参加の受付を止め、10秒後に再試行します。", failure);
                }
                lastRegistrationWarning = now;
            }
            registrationFailed = true;
            timer.schedule(ServerExceptions.guarded(
                    "CharacterRuntime#register",
                    () -> ApiConnectionStatus.forServer().run(this::register)), 10, TimeUnit.SECONDS);
            return;
        }
        deadline = grant;
        transition(Server.LIVE);
        if (registrationFailed) LOGGER.log(System.Logger.Level.INFO,"再試行でDevの保存セッションを登録しました。");
        if (webServerBoostReadyToReport()) triggerImmediateHeartbeat();
        // 初回ログイン時の同期パース遅延を避けるため、登録完了後にバックグラウンドで定義評価を予熱する。
        if (previewDefinition == null) {
            Thread.ofVirtual().name("skilltree-preview-prewarm").start(ServerExceptions.guarded(
                    "CharacterRuntime#prewarm", () -> {
                        if (server != Server.CLOSED) previewDefinition();
                    }));
        }
        timer.scheduleWithFixedDelay(ServerExceptions.guarded("CharacterRuntime#heartbeat", this::runScheduledHeartbeat),
                15, 15, TimeUnit.SECONDS);
    }

    private void runScheduledHeartbeat() {
        if (server == Server.CLOSED || (server == Server.LOST && lostReported.get())) return;
        ApiConnectionStatus.forServer().run(() -> {
            try {
                heartbeat();
                heartbeatFailureLog.recordSuccess();
            } catch (Exception failure) {
                if (server == Server.LOST) {
                    if (lostReported.compareAndSet(false, true)) {
                        String reason = ApiFailureReporter.describeExternalFailure(failure).orElseGet(() -> {
                            String msg = failure.getMessage();
                            return msg == null || msg.isBlank() ? failure.getClass().getSimpleName() : msg;
                        });
                        LOGGER.log(System.Logger.Level.WARNING,
                                "Devの保存権限が失効しました（" + reason + "）。復旧するにはサーバーの再起動が必要です。");
                        if (failure instanceof RuntimeException) {
                            ServerExceptions.report("CharacterRuntime#heartbeat", failure);
                        }
                    }
                    return;
                }
                if (server != Server.CLOSED) {
                    heartbeatFailureLog.recordFailure(failure);
                }
            }
        });
    }

    private void triggerImmediateHeartbeat() {
        try {
            timer.execute(ServerExceptions.guarded("CharacterRuntime#heartbeatImmediate", this::runScheduledHeartbeat));
        } catch (RejectedExecutionException ignored) {
            // 停止処理中は stop() の最終通知に任せる。
        }
    }

    void setWebServerBoostProcessorReady(boolean ready) {
        boolean previous = webServerBoostProcessorReady;
        webServerBoostProcessorReady = ready;
        if (previous != ready && server == Server.LIVE && isWebServerBoostAcceptedServer()) {
            triggerImmediateHeartbeat();
        }
    }

    boolean isWebServerBoostAcceptedServer() {
        String target = webServerBoostCanonicalServerId;
        return ready() && target != null && !target.isBlank() && serverId.equalsIgnoreCase(target);
    }

    private boolean webServerBoostReadyToReport() {
        return webServerBoostProcessorReady && isWebServerBoostAcceptedServer();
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
                // 旧世代のスキルツリー保存状態は、状態読込より先にログイン時パッチを照合・適用して現行世代へ揃える。
                var patch = requestLoginPatch(account, lease, false, 0, List.of());
                if (patch.status() == LoginPatchStatus.UPDATE_REQUIRED) {
                    var requestedRemovals = patch.removedNodeIds();
                    long applyGrant = clock.getAsLong() + LIVE_NANOS;
                    patch = requestLoginPatch(account, lease, true, patch.stateVersion(), requestedRemovals);
                    if (patch.status() == LoginPatchStatus.APPLIED) {
                        if (!requestedRemovals.equals(patch.removedNodeIds())) {
                            throw new IOException("スキルツリーのログイン時パッチ適用結果が一致しません");
                        }
                        grant = applyGrant;
                        LOGGER.log(System.Logger.Level.INFO,
                                "スキルツリーのログイン時パッチを適用しました account=" + account
                                        + " removedNodes=" + patch.removedNodeIds().size()
                                        + " version=" + patch.stateVersion());
                    }
                }
                if (patch.status() != LoginPatchStatus.CURRENT && patch.status() != LoginPatchStatus.APPLIED) {
                    throw new IOException("スキルツリーのログイン時パッチを適用できません (" + patch.status() + ")");
                }
                var state = readSkillTree(account, lease);
                if (!account.toString().equalsIgnoreCase(state.get("accountId").getAsString())) throw new IOException("ツリー状態の所有者が一致しません");
                var id = state.get("definitionGenerationId");
                if (id != null && !id.isJsonNull() && !generation.equals(id.getAsString())) throw new IOException("スキルツリー定義の世代が一致しません");
                if (id != null && !id.isJsonNull()) lease.skillTree = state.deepCopy();
                else lease.noSavedSkillTree = confirmsNoSavedSkillTree(state);
                requireLive();
                lease.deadline = grant;
                return lease.id;
            } catch (IOException | RuntimeException failure) {
                try { close(account,lease.id); } catch (Exception ignored) { /* 未取得の権限は閉じられない */ }
                throw failure;
            }
        }
    }

    private JsonObject readSkillTree(UUID account, Lease lease) throws IOException {
        Map<String,String> headers = Map.of("X-SkillTree-Generation", generation, "X-SkillTree-Server", serverId,
                "X-SkillTree-Boot", boot.toString(), "X-SkillTree-Account-Session", lease.id.toString(),
                "X-SkillTree-Account-Token", lease.token);
        var result = api.request("GET", "account-skilltree/" + account, null, headers);
        if (!(result instanceof JsonObject state)) throw new IOException("スキルツリーの状態が不正です");
        return state;
    }

    /** 保存応答だけではノードを有効にしない。正本に同じ選択があることを確認してから公開する。 */
    boolean adoptSkillTreeUnlock(ValidatedSkillTreeUnlock validated, AstralApi.SkillTreeCommitReceipt receipt)
            throws IOException {
        var account = validated.account();
        var owner = validated.owner();
        var expected = validated.lease();
        var lease = leases.get(account);
        if (lease == null || !valid(owner, account, expected) || !generation.equals(validated.generation())
                || receipt.version() != validated.version() + 1) return false;
        var next = readSkillTree(account, lease);
        var choice = validated.node();
        if (!account.toString().equalsIgnoreCase(savedString(next, "accountId"))
                || !generation.equals(savedString(next, "definitionGenerationId"))
                || !(next.get("isSaved") instanceof JsonPrimitive flag) || !flag.isBoolean() || !flag.getAsBoolean()
                || !AstralApi.receiptNumberEquals(next.get("version"), receipt.version())
                || !(next.get("unlockedNodes") instanceof JsonArray rows)) return false;
        int matching = 0;
        var ids = new java.util.HashSet<String>();
        for (var value : rows) {
            if (!(value instanceof JsonObject row)) return false;
            String id = savedString(row, "nodeId");
            if (id == null || !ids.add(id)) return false;
            if (choice.nodeId().equals(id) && matchesOptional(row, "consumedClassId", choice.consumedClassId())
                    && matchesOptional(row, "selectedStatus", choice.selectedStatus())) matching++;
        }
        if (matching != 1) return false;
        synchronized (lease) {
            if (!valid(owner, account, expected)
                    || (lease.skillTree == null ? !lease.noSavedSkillTree || validated.version() != 0
                            : !AstralApi.receiptNumberEquals(lease.skillTree.get("version"), validated.version())))
                return false;
            lease.skillTree = next.deepCopy();
            lease.noSavedSkillTree = false;
            lease.uncertainSkillTreeWrite = false;
            return true;
        }
    }

    /** 解除保存後に正本を読み戻し、対象ノードが除去された次版だけを公開する。 */
    boolean adoptSkillTreeRelock(PreparedSkillTreeRelock prepared) throws IOException {
        var draft = prepared.draft();
        var account = prepared.account();
        var owner = prepared.owner();
        var expected = prepared.lease();
        var lease = leases.get(account);
        if (lease == null || !valid(owner, account, expected) || !generation.equals(draft.generation())) return false;
        var next = readSkillTree(account, lease);
        int targetVersion = draft.expectedVersion() + 1;
        if (!account.toString().equalsIgnoreCase(savedString(next, "accountId"))
                || !generation.equals(savedString(next, "definitionGenerationId"))
                || !(next.get("isSaved") instanceof JsonPrimitive flag) || !flag.isBoolean() || !flag.getAsBoolean()
                || !AstralApi.receiptNumberEquals(next.get("version"), targetVersion)
                || !(next.get("unlockedNodes") instanceof JsonArray rows)) return false;
        var ids = new java.util.HashSet<String>();
        for (var value : rows) {
            if (!(value instanceof JsonObject row)) return false;
            String id = savedString(row, "nodeId");
            if (id == null || draft.nodeId().equals(id) || !ids.add(id)) return false;
        }
        synchronized (lease) {
            if (!valid(owner, account, expected)
                    || lease.skillTree == null
                    || !AstralApi.receiptNumberEquals(lease.skillTree.get("version"), draft.expectedVersion()))
                return false;
            lease.skillTree = next.deepCopy();
            lease.noSavedSkillTree = false;
            lease.uncertainSkillTreeWrite = false;
            return true;
        }
    }

    private static String savedString(JsonObject row, String field) {
        return row.get(field) instanceof JsonPrimitive value && value.isString() ? value.getAsString() : null;
    }

    private static boolean matchesOptional(JsonObject row, String field, String expected) {
        var value = row.get(field);
        return expected == null ? value == null || value.isJsonNull() : expected.equals(savedString(row, field));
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

    record ProgressionTree(JsonObject section, Set<String> unlockedSkills) {}

    ProgressionTree progressionTree(UUID owner, UUID account, UUID lease, SkillTreeViewEvaluation.Progress progress,
                                    JsonObject proposedProgress, List<Integer> nodes) throws IOException {
        var check = previewLoginPatch(owner, account, lease);
        if (check.status() != LoginPatchStatus.CURRENT) throw new IOException("スキルツリーの公開世代を確認できません");
        var root = JsonParser.parseString(canonical).getAsJsonObject().get("rootNodeId").getAsString();
        boolean migrate = false;
        JsonObject authority;
        var retained = leases.get(account);
        if (retained == null || !valid(owner, account, lease)) throw new IOException("参加セッションが無効です");
        if (check.stateVersion() > 0 && retained.skillTree == null) {
            // 保存済みで世代のない空ツリーだけを、新しい構成と同じトランザクションで移行する。
            var legacy = readSkillTree(account, retained);
            if (!account.toString().equalsIgnoreCase(savedString(legacy, "accountId"))
                    || !(legacy.get("isSaved") instanceof JsonPrimitive saved) || !saved.isBoolean() || !saved.getAsBoolean()
                    || !check.matchesSavedVersion(legacy.get("version"))
                    || legacy.has("definitionGenerationId") && !legacy.get("definitionGenerationId").isJsonNull()
                    || !(legacy.get("unlockedNodes") instanceof JsonArray nodesBefore) || !nodesBefore.isEmpty())
                throw new IOException("旧スキルツリーの状態を安全に移行できません");
            authority = proof(owner, account, lease);
            migrate = true;
        } else {
            authority = skillTreeWriteBasis(owner, account, lease, generation, check.stateVersion(), root).authority();
        }
        var definition = previewDefinition().orElseThrow(() -> new IOException("スキルツリー定義を確認できません"));
        var rows = definition.evaluation().progressionNodes(progress, nodes);
        var section = authority.deepCopy();
        if (migrate) section.addProperty("migrateLegacyState", true);
        section.addProperty("accountId", account.toString());
        section.addProperty("expectedVersion", check.stateVersion());
        section.addProperty("targetVersion", Math.incrementExact(check.stateVersion()));
        section.addProperty("clientRevision", (long) check.stateVersion() + 1);
        section.add("unlockedNodes", rows);
        return new ProgressionTree(section, skillTreePermissions.unlockedSkills(section, proposedProgress));
    }

    record SkillTreeWriteBasis(JsonObject authority, JsonArray nodes) {}

    SkillTreeWriteBasis skillTreeWriteBasis(UUID owner, UUID account, UUID expected, String expectedGeneration,
                                           int expectedVersion, String validatedInitialNode) throws IOException {
        Lease lease = leases.get(account);
        if (lease == null) throw new AstralApi.SnapshotConflict("このキャラクターの保存権限がありません");
        synchronized (lease) {
            if (!valid(owner, account, expected) || !generation.equals(expectedGeneration))
                throw new AstralApi.SnapshotConflict("スキルツリーの定義または参加セッションが変更されました");
            var state = lease.skillTree;
            if (expectedVersion == 0) {
                if (state != null || !lease.noSavedSkillTree || validatedInitialNode == null
                        || !validatedInitialNode.equals(JsonParser.parseString(canonical).getAsJsonObject()
                                .get("rootNodeId").getAsString()))
                    throw new AstralApi.SnapshotConflict("最初のスキルツリーノードが検証されていません");
                return new SkillTreeWriteBasis(proof(owner, account, expected), new JsonArray());
            }
            if (state == null || !(state.get("definitionGenerationId") instanceof JsonPrimitive savedGeneration)
                    || !savedGeneration.isString() || !generation.equals(savedGeneration.getAsString())
                    || !(state.get("accountId") instanceof JsonPrimitive savedAccount)
                    || !savedAccount.isString() || !account.toString().equalsIgnoreCase(savedAccount.getAsString())
                    || !(state.get("isSaved") instanceof JsonPrimitive saved) || !saved.isBoolean() || !saved.getAsBoolean()
                    || !(state.get("unlockedNodes") instanceof JsonArray nodes)
                    || !AstralApi.receiptNumberEquals(state.get("version"), expectedVersion))
                throw new AstralApi.SnapshotConflict("スキルツリーの保存済み状態が一致しません");
            return new SkillTreeWriteBasis(proof(owner, account, expected), nodes.deepCopy());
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
            var body = base();
            body.addProperty("ready",true);
            body.addProperty("webServerBoostReady", webServerBoostReadyToReport());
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
                boolean renewed;
                synchronized (l) {
                    renewed = !l.closed && l.deadline > start && accepted.contains(id);
                    if (!l.closed && l.deadline > start) l.deadline = renewed ? start + LIVE_NANOS : Long.MIN_VALUE;
                }
                if (renewed) {
                    try {
                        publishPlayerViewIfChanged(id, l);
                    } catch (Exception viewFailure) {
                        LOGGER.log(System.Logger.Level.WARNING,
                                "スキルツリーの Web 表示データ送信に失敗しました: account={0}", id);
                    }
                }
            });
        }
    }

    private Optional<JsonObject> buildWebView(Lease lease, boolean online, boolean editEligible) {
        var definitionOpt = previewDefinition();
        if (definitionOpt.isEmpty()) return Optional.empty();
        var progress = lease.cachedProgress;
        if (progress == null || lease.skillTree == null) return Optional.empty();
        var def = definitionOpt.get();
        return def.evaluation()
                .buildRuntimeViewPayload(progress, lease.skillTree, def.rawDefinition(), serverId, 0L, online, editEligible, null)
                .map(SkillTreeViewEvaluation.RuntimeViewPayload::view);
    }

    private void publishPlayerViewIfChanged(UUID account, Lease lease) throws IOException {
        JsonObject view;
        long sequence;
        String progressKey;
        int stateVersion;
        boolean changed;
        synchronized (lease) {
            if (lease.closed || lease.cachedProgress == null || lease.skillTree == null) return;
            var viewOpt = buildWebView(lease, true, false);
            if (viewOpt.isEmpty()) return;
            view = viewOpt.get();
            progressKey = view.get("evaluationFingerprint").getAsString();
            stateVersion = view.get("playerStateVersion").getAsInt();
            changed = stateVersion != lease.lastUploadedViewVersion || !progressKey.equals(lease.lastUploadedProgressKey);
            sequence = ++lease.viewSequence;
        }
        var body = viewRequest(lease, view, sequence, false);
        // オンライン判定（RuntimeTtl=45秒）を維持するため、未変更時も view/ack で LastSeenUtc を更新する。
        String target = changed ? accountPath(account, "view") : accountPath(account, "view/ack");
        call("PUT", target, body);
        synchronized (lease) {
            lease.lastUploadedViewVersion = stateVersion;
            lease.lastUploadedProgressKey = progressKey;
        }
    }

    private JsonObject viewRequest(Lease lease, JsonObject view, long sequence, boolean offlineConfirmed) {
        var body = session(lease);
        body.addProperty("viewSequence", sequence);
        body.addProperty("definitionGenerationId", view.get("definitionGenerationId").getAsString());
        body.addProperty("playerStateVersion", view.get("playerStateVersion").getAsInt());
        body.addProperty("evaluationFingerprint", view.get("evaluationFingerprint").getAsString());
        body.addProperty("editEligible", view.has("editEligible") && view.get("editEligible").getAsBoolean());
        body.addProperty("offlineConfirmed", offlineConfirmed);
        body.add("view", view);
        return body;
    }

    void close(UUID account, UUID expected) throws IOException {
        Lease lease = leases.get(account);
        if (lease == null || !lease.id.equals(expected)) return;
        synchronized (lease) {
            if (lease.closed) return;
            lease.closed = true;
            try {
                var viewOpt = buildWebView(lease, false, false);
                final JsonObject body;
                if (viewOpt.isPresent()) {
                    body = viewRequest(lease, viewOpt.get(), ++lease.viewSequence, true);
                } else {
                    body = session(lease);
                    body.addProperty("playerStateVersion",-1);
                    body.addProperty("evaluationFingerprint","");
                    body.addProperty("editEligible",false); body.addProperty("offlineConfirmed",false);
                    body.add("view",new JsonObject());
                }
                call("POST",accountPath(account,"session-close"),body);
            } finally { leases.remove(account,lease); }
        }
    }

    synchronized void stop() {
        Server was = server;
        server = Server.CLOSED;
        webServerBoostProcessorReady = false;
        timer.shutdownNow();
        leases.forEach((id,lease) -> {
            try { close(id,lease.id); }
            catch (Exception failure) {
                System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING,"参加セッションの終了通知に失敗しました。");
            }
        });
        if (was == Server.LIVE) {
            var body = base();
            body.addProperty("ready",false);
            body.addProperty("webServerBoostReady",false);
            try { call("POST",ROOT+"/heartbeat",body); }
            catch (Exception ignored) { /* API側でもTTLで失効する */ }
        }
    }

    private void requireLive() throws IOException {
        if (!ready()) throw new IOException("Devの保存権限が有効ではありません");
    }
    private void checkServer(JsonElement raw) throws IOException {
        var r = raw.getAsJsonObject();
        if (!r.get("ready").getAsBoolean() || !serverId.equals(r.get("serverId").getAsString()) ||
                !boot.toString().equalsIgnoreCase(r.get("serverSessionId").getAsString()) ||
                !generation.equals(r.get("definitionGenerationId").getAsString())) throw new AstralApi.SnapshotConflict("Devの起動世代が一致しません");
        updateWebServerBoostTarget(r);
    }
    private void updateWebServerBoostTarget(JsonObject response) {
        String target = null;
        if (response.get("webServerBoostCanonicalServerId") instanceof JsonPrimitive value && value.isString()) {
            String trimmed = value.getAsString().strip();
            if (!trimmed.isEmpty()) target = trimmed;
        }
        webServerBoostCanonicalServerId = target;
        if (target != null && !serverId.equalsIgnoreCase(target) && !webServerBoostMismatchWarned) {
            webServerBoostMismatchWarned = true;
            LOGGER.log(System.Logger.Level.WARNING,
                    "Webブーストの受付を停止しました。APIの対象は " + target + "、このサーバーは " + serverId + " です");
        }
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
