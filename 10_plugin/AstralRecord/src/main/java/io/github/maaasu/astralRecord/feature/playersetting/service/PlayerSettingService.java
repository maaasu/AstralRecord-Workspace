package io.github.maaasu.astralRecord.feature.playersetting.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.maaasu.astralRecord.feature.mutation.model.PlayerStateSection;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.playersetting.cache.PlayerSettingCache;
import io.github.maaasu.astralRecord.feature.playersetting.model.DamageNumberSize;
import io.github.maaasu.astralRecord.feature.playersetting.model.ParticleDensity;
import io.github.maaasu.astralRecord.feature.playersetting.model.PlayerSettingChangeRequest;
import io.github.maaasu.astralRecord.feature.playersetting.model.PlayerSettingEntry;
import io.github.maaasu.astralRecord.feature.playersetting.model.PlayerSettingKey;
import io.github.maaasu.astralRecord.feature.playersetting.model.PlayerSettingModel;
import io.github.maaasu.astralRecord.feature.playersetting.model.PlayerSettingSnapshot;
import io.github.maaasu.astralRecord.feature.playersetting.repository.PlayerSettingRepository;
import io.github.maaasu.astralRecord.feature.spawner.service.MobSpawnerVisualMode;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** 初期 GET、cache 参照、player-state section の作成を扱う設定サービスです。 */
public final class PlayerSettingService {
    private static final long NO_ACTIVE_SESSION = 0L;
    private static final List<PlayerSettingKey> PERFORMANCE_DISPLAY_KEYS =
        List.of(PlayerSettingKey.MSPT_DISPLAY, PlayerSettingKey.PING_DISPLAY);
    private static final String SECTION_NAME = "playerSettings";
    private final PlayerSettingRepository repository;
    private final PlayerSettingDefaults defaults;
    private final PlayerSettingCache cache;
    private final Object sessionMonitor = new Object();
    private final AtomicLong sessionSequence = new AtomicLong();
    private final AtomicLong revisionSequence = new AtomicLong();
    private final ConcurrentMap<UUID, Long> activeSessionTokens = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, Long> loadedSessionTokens = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, UserOperationLock> operationLocks = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, UUID> userIdsByAccount = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, UUID> accountIdsByUser = new ConcurrentHashMap<>();
    private volatile Consumer<UUID> localPlayerSaveRequester = ignored -> { };
    /** 通信失敗時にも disk へ退避せず memory に保持する dirty state。 */
    private final ConcurrentMap<UUID, EnumMap<PlayerSettingKey, PendingSetting>> pendingSettings = new ConcurrentHashMap<>();

    public PlayerSettingService(@NotNull PlayerSettingRepository repository, @NotNull PlayerSettingDefaults defaults,
                                @NotNull PlayerSettingCache cache) {
        this.repository = repository;
        this.defaults = defaults;
        this.cache = cache;
    }

    /** 独自 writer 廃止後も既存の生成箇所と互換にする。executor は使用しない。 */
    public PlayerSettingService(@NotNull PlayerSettingRepository repository, @NotNull PlayerSettingDefaults defaults,
                                @NotNull PlayerSettingCache cache, @NotNull Executor ignoredAsyncExecutor) {
        this(repository, defaults, cache);
    }

    /** 初期 GET の結果を current session の cache へ公開する。 */
    public @NotNull PlayerSettingSnapshot loadPlayerSettings(@NotNull UUID userId) {
        return withLock(userId, () -> loadPlayerSettingsLocked(userId, captureSessionToken(userId)));
    }

    private @NotNull PlayerSettingSnapshot loadPlayerSettingsLocked(@NotNull UUID userId, long token) {
        Map<PlayerSettingKey, PlayerSettingEntry> entries = new EnumMap<>(PlayerSettingKey.class);
        try {
            for (PlayerSettingModel model : repository.findByUserId(userId)) {
                PlayerSettingKey key = PlayerSettingKey.fromInput(model.getSettingKey());
                if (key == null) {
                    Logger.log(LogId.W_5311, userId, model.getSettingKey(), "unknown key");
                    continue;
                }
                entries.put(key, new PlayerSettingEntry(model.getUserSettingId(), key,
                    parseJsonValue(key, model.getSettingValueJson(), userId), model.getVersion()));
            }
        } catch (Exception exception) {
            Logger.log(LogId.W_5310, userId,
                exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage());
        }
        var legacyPerformance = entries.get(PlayerSettingKey.PERFORMANCE_INFO_DISPLAY);
        if (legacyPerformance != null) {
            for (PlayerSettingKey split : PERFORMANCE_DISPLAY_KEYS) {
                entries.putIfAbsent(split, new PlayerSettingEntry(null, split, legacyPerformance.getValue(), null));
            }
        }
        PlayerSettingSnapshot snapshot = overlayPending(ensureComplete(new PlayerSettingSnapshot(userId, entries)));
        publishIfActive(snapshot, token);
        return snapshot;
    }

    public long beginSession(@NotNull UUID userId) {
        synchronized (sessionMonitor) {
            long token = nextSessionToken();
            activeSessionTokens.put(userId, token);
            loadedSessionTokens.remove(userId);
            if (!hasPending(userId)) cache.remove(userId);
            return token;
        }
    }

    public long captureSessionToken(@NotNull UUID userId) {
        return activeSessionTokens.getOrDefault(userId, NO_ACTIVE_SESSION);
    }

    /**
     * 現在の設定セッションの初期 API 読込が終了したかを、待機せずに返します。
     *
     * @param userId 設定を所有するユーザー UUID
     * @return 現在の session token で cache を公開済みの場合は true
     */
    public boolean isInitialLoadComplete(@NotNull UUID userId) {
        long token = captureSessionToken(userId);
        return token != NO_ACTIVE_SESSION && loadedSessionTokens.getOrDefault(userId, NO_ACTIVE_SESSION) == token;
    }

    /** 設定変更を account 単位の 200ms 集約保存へ接続します。 */
    public void setLocalPlayerSaveRequester(@NotNull Consumer<UUID> requester) {
        localPlayerSaveRequester = requester;
    }

    /** 初期 GET 専用。個別 POST/PUT と独自再送は行わない。 */
    public void warmup(@NotNull UUID userId, long token) {
        withLock(userId, () -> {
            if (isActive(userId, token) && !isInitialLoadComplete(userId)) {
                loadPlayerSettingsLocked(userId, token);
            }
            return null;
        });
    }

    public void clear(@NotNull UUID userId) {
        synchronized (sessionMonitor) {
            activeSessionTokens.remove(userId);
            loadedSessionTokens.remove(userId);
            if (!hasPending(userId)) {
                cache.remove(userId);
                forgetAccount(userId);
            }
        }
    }

    /**
     * 保存不能の復旧時に、指定 account に紐づく設定 cache と未保存変更を保存せず破棄します。
     *
     * @param accountId 破棄対象 account ID
     */
    public void discardAccountState(@NotNull UUID accountId) {
        UUID userId = userIdsByAccount.remove(accountId);
        if (userId == null) {
            return;
        }
        synchronized (sessionMonitor) {
            activeSessionTokens.remove(userId);
            loadedSessionTokens.remove(userId);
            pendingSettings.remove(userId);
            cache.remove(userId);
            accountIdsByUser.remove(userId, accountId);
        }
    }

    public @NotNull PlayerSettingSnapshot getSnapshot(@NotNull UUID userId) {
        PlayerSettingSnapshot snapshot = cache.find(userId);
        if (snapshot != null) return snapshot;
        return withLock(userId, () -> {
            PlayerSettingSnapshot cached = cache.find(userId);
            return cached == null ? loadPlayerSettingsLocked(userId, captureSessionToken(userId)) : cached;
        });
    }

    public @NotNull Object getPlayerSetting(@NotNull UUID userId, @NotNull PlayerSettingKey key) {
        PlayerSettingEntry entry = getSnapshot(userId).getEntry(key);
        return entry == null ? defaults.resolveDefault(key) : entry.getValue();
    }

    /**
     * ロード済みのダメージ数値サイズを取得します。パケット送信中もAPI通信を行いません。
     *
     * @param userId 設定を所有するユーザーUUID
     * @return 設定済みサイズ。未読込・未設定・型不正の場合は標準
     */
    public @NotNull DamageNumberSize getCachedDamageNumberSize(@NotNull UUID userId) {
        PlayerSettingSnapshot snapshot = cache.find(userId);
        PlayerSettingEntry entry = snapshot == null ? null : snapshot.getEntry(PlayerSettingKey.DAMAGE_NUMBER_SIZE);
        return entry != null && entry.getValue() instanceof DamageNumberSize size ? size : DamageNumberSize.NORMAL;
    }

    public double getParticleDensityScale(@NotNull UUID userId) {
        Object value = getPlayerSetting(userId, PlayerSettingKey.PARTICLE_DENSITY);
        return value instanceof ParticleDensity density ? density.getDensityScale() : ParticleDensity.NORMAL.getDensityScale();
    }

    /**
     * 戦闘演出の送信中に API を呼ばず、読込済みの粒子密度を返します。
     * @param userId 設定を所有するユーザーUUID
     * @return 粒子密度の倍率。未読込時は設定の既定値
     */
    public double getCachedParticleDensityScale(@NotNull UUID userId) {
        PlayerSettingSnapshot snapshot = cache.find(userId);
        PlayerSettingEntry entry = snapshot == null ? null : snapshot.getEntry(PlayerSettingKey.PARTICLE_DENSITY);
        Object value = entry == null ? defaults.resolveDefault(PlayerSettingKey.PARTICLE_DENSITY) : entry.getValue();
        return value instanceof ParticleDensity density ? density.getDensityScale() : ParticleDensity.NORMAL.getDensityScale();
    }
    public boolean isDamageLogDisplayEnabled(@NotNull UUID userId) { return booleanSetting(userId, PlayerSettingKey.DAMAGE_LOG_DISPLAY, true); }
    public boolean isDamageLogMessageEnabled(@NotNull UUID userId) { return booleanSetting(userId, PlayerSettingKey.DAMAGE_LOG_MESSAGE, false); }
    public boolean isPerformanceInfoDisplayEnabled(@NotNull UUID userId) { return booleanSetting(userId, PlayerSettingKey.PERFORMANCE_INFO_DISPLAY, false); }

    /**
     * 戦闘アクションバーのDPS表示設定をロード済みcacheだけから返します。API通信は行いません。
     *
     * @param userId 設定を所有するユーザーUUID
     * @return 表示が有効ならtrue。未読込または型不正時は従来表示を維持するtrue
     */
    public boolean isCombatDpsDisplayEnabled(@NotNull UUID userId) {
        return cachedBooleanSetting(userId, PlayerSettingKey.COMBAT_DPS_DISPLAY, true);
    }
    /**
     * クエスト追跡HUDの表示設定をロード済みキャッシュから取得します。API通信は行いません。
     *
     * @param userId 設定を所有するユーザーUUID
     * @return 表示する場合はtrue。未読込または型不正時もtrue
     */
    public boolean isQuestHudDisplayEnabled(@NotNull UUID userId) {
        return cachedBooleanSetting(userId, PlayerSettingKey.QUEST_HUD_DISPLAY, true);
    }

    /**
     * @param userId 設定を所有するユーザーUUID
     * @return ロード済み設定でドッジチャージを表示する場合はtrue。未設定ならtrue
     */
    public boolean isDodgeChargeDisplayEnabled(@NotNull UUID userId) {
        return isHudDisplayEnabled(userId, PlayerSettingKey.DODGE_CHARGE_DISPLAY);
    }

    /** 次のステップの自動表示を有効にしているか、ユーザーの設定キャッシュから返します。 */
    public boolean isGuideDisplayEnabled(@NotNull UUID userId) {
        return isHudDisplayEnabled(userId, PlayerSettingKey.GUIDE_DISPLAY);
    }

    public boolean isBuffSidebarDisplayEnabled(@NotNull UUID userId) { return booleanSetting(userId, PlayerSettingKey.BUFF_SIDEBAR_DISPLAY, false); }
    public boolean isDropLogDisplayEnabled(@NotNull UUID userId) { return cachedBooleanSetting(userId, PlayerSettingKey.DROP_LOG_DISPLAY, true); }
    public boolean isAutoSaveMessageEnabled(@NotNull UUID userId) { return cachedBooleanSetting(userId, PlayerSettingKey.AUTO_SAVE_MESSAGE, false); }

    /**
     * 定期ガイド通知の設定をロード済みcacheだけから返します。API通信は行いません。
     *
     * @param userId 設定を所有するユーザーUUID
     * @return 定期通知が有効ならtrue。未読込・型不正時は既定値のtrue
     */
    public boolean isGuideReminderEnabled(@NotNull UUID userId) {
        return cachedBooleanSetting(userId, PlayerSettingKey.GUIDE_REMINDER, true);
    }
    /**
     * ナイトビジョン設定を、ロード済み cache から参照します。
     *
     * @param userId 設定を所有するユーザー UUID
     * @return ナイトビジョン設定が有効なら {@code true}。cache 未読込または型不正時は {@code false}
     */
    public boolean isNightVisionEnabled(@NotNull UUID userId) {
        return cachedBooleanSetting(userId, PlayerSettingKey.NIGHT_VISION, false);
    }
    public boolean isArmorDisplayEnabled(@NotNull UUID userId) { return cachedBooleanSetting(userId, PlayerSettingKey.ARMOR_DISPLAY, true); }
    public boolean isActionRingHoldSelectEnabled(@NotNull UUID userId) { return cachedBooleanSetting(userId, PlayerSettingKey.ACTION_RING_HOLD_SELECT, false); }

    /**
     * スキルツリーのノードを軽量表示するかを、ロード済み設定だけから返します。
     *
     * @param userId 設定を所有するユーザー UUID
     * @return 軽量表示が有効なら {@code true}。cache 未読込または型不正時は {@code false}
     */
    public boolean isSkillTreeCompactDisplayEnabled(@NotNull UUID userId) {
        return cachedBooleanSetting(userId, PlayerSettingKey.SKILL_TREE_COMPACT_DISPLAY, false);
    }

    /**
     * Mob・採集スポナーの管理表示モードをロード済み設定だけから返します。API I/O は発生しません。
     *
     * @param userId 全チャンネルで共通の設定を所有するユーザー UUID
     * @return 読込済みモード。未読込・型不正時は表示を停止する OFF
     */
    public @NotNull MobSpawnerVisualMode getSpawnerVisualMode(@NotNull UUID userId) {
        if (!isInitialLoadComplete(userId)) return MobSpawnerVisualMode.OFF;
        PlayerSettingSnapshot snapshot = cache.find(userId);
        PlayerSettingEntry entry = snapshot == null ? null : snapshot.getEntry(PlayerSettingKey.SPAWNER_VISUAL_MODE);
        return entry != null && entry.getValue() instanceof MobSpawnerVisualMode mode ? mode : MobSpawnerVisualMode.OFF;
    }

    /**
     * ランダムステータスの範囲行を表示するかを、ロード済み設定だけから返します。
     * パケット送信スレッドから呼び出しても API I/O は発生しません。
     *
     * @param userId 設定を所有するユーザー UUID
     * @return 表示が有効なら {@code true}。cache 未読込または型不正時は {@code false}
     */
    public boolean isRandomStatusRangeDisplayEnabled(@NotNull UUID userId) {
        return cachedBooleanSetting(userId, PlayerSettingKey.RANDOM_STATUS_RANGE_DISPLAY, false);
    }

    /**
     * 画面UI設定の現在値をキャッシュだけから参照します。描画処理からAPIを呼びません。
     * @param userId 設定を所有するユーザーUUID
     * @param key 画面UI表示ON/OFFの設定
     * @return 有効なら true。未読込・型不正はキーの既定値、それ以外のキーは false
     */
    public boolean isHudDisplayEnabled(@NotNull UUID userId, @NotNull PlayerSettingKey key) {
        return key.isHudDisplaySetting() && cachedBooleanSetting(userId, key, Boolean.TRUE.equals(key.getDefaultValue()));
    }

    /** Bukkit 操作時は cache と dirty state だけを即時更新する。旧MSPT・Pingコマンドは新2項目も同時に更新する。 */
    public @NotNull UpdateResult updatePlayerSetting(@NotNull PlayerSettingChangeRequest request, long token) {
        UUID accountId = rememberOnlineAccount(request.userId());
        UpdateResult result = withLock(request.userId(), () -> {
            if (!isActive(request.userId(), token)) return UpdateResult.staleSession(request.settingKey());
            PlayerSettingSnapshot snapshot = cache.find(request.userId());
            if (snapshot == null) snapshot = new PlayerSettingSnapshot(request.userId(), createDefaultEntries());
            PlayerSettingKey requestedKey = request.settingKey();
            List<PlayerSettingKey> updatedKeys = requestedKey == PlayerSettingKey.PERFORMANCE_INFO_DISPLAY
                ? List.of(requestedKey, PlayerSettingKey.MSPT_DISPLAY, PlayerSettingKey.PING_DISPLAY)
                : List.of(requestedKey);
            for (PlayerSettingKey key : updatedKeys) {
                PlayerSettingEntry old = snapshot.getEntry(key);
                if (old == null) old = defaultEntry(key);
                snapshot = snapshot.withEntry(new PlayerSettingEntry(old.getUserSettingId(), key,
                    request.newValue(), old.getVersion()));
            }
            cache.put(snapshot);
            long revision = revisionSequence.incrementAndGet();
            pendingSettings.compute(request.userId(), (ignored, previous) -> {
                EnumMap<PlayerSettingKey, PendingSetting> next = previous == null
                    ? new EnumMap<>(PlayerSettingKey.class) : new EnumMap<>(previous);
                updatedKeys.forEach(key -> next.put(key, new PendingSetting(key, revision)));
                return next;
            });
            return UpdateResult.success(request.settingKey(), request.newValue());
        });
        if (result.success() && accountId != null) {
            localPlayerSaveRequester.accept(accountId);
        }
        return result;
    }

    /** dirty な完成状態を通常 save lane 用の section として返す。 */
    public @Nullable PlayerStateSection snapshotPlayerState(@NotNull UUID accountId) {
        UUID userId = resolveUserId(accountId);
        if (userId == null) return null;
        CapturedSnapshot captured = withLock(userId, () -> capture(userId));
        if (captured == null) return null;
        JsonObject payload = new JsonObject();
        payload.addProperty("userId", userId.toString());
        payload.addProperty("clientRevision", captured.revision());
        JsonArray settings = new JsonArray();
        for (CapturedSetting setting : captured.settings().values()) {
            JsonObject entry = new JsonObject();
            entry.addProperty("userSettingId", setting.id().toString());
            entry.addProperty("settingKey", setting.key().getCode());
            entry.addProperty("settingValueJson", serializeValue(setting.key(), setting.value()));
            if (setting.expectedVersion() != null) entry.addProperty("expectedVersion", setting.expectedVersion());
            settings.add(entry);
        }
        payload.add("settings", settings);
        return new PlayerStateSection(SECTION_NAME, payload, ack -> acknowledge(captured, ack));
    }

    private @Nullable CapturedSnapshot capture(@NotNull UUID userId) {
        EnumMap<PlayerSettingKey, PendingSetting> dirty = pendingSettings.get(userId);
        if (dirty == null || dirty.isEmpty()) return null;
        PlayerSettingSnapshot complete = ensureComplete(cache.find(userId) == null
            ? new PlayerSettingSnapshot(userId, createDefaultEntries()) : cache.find(userId));
        Map<PlayerSettingKey, CapturedSetting> captured = new LinkedHashMap<>();
        PlayerSettingSnapshot identified = complete;
        for (PlayerSettingKey key : PlayerSettingKey.values()) {
            PlayerSettingEntry entry = complete.getEntry(key);
            UUID id = entry.getUserSettingId() == null ? UUID.randomUUID() : entry.getUserSettingId();
            if (!id.equals(entry.getUserSettingId())) {
                entry = new PlayerSettingEntry(id, key, entry.getValue(), entry.getVersion());
                identified = identified.withEntry(entry);
            }
            captured.put(key, new CapturedSetting(id, key, entry.getValue(), entry.getVersion()));
        }
        cache.put(identified);
        long revision = dirty.values().stream().mapToLong(PendingSetting::revision).max().orElseThrow();
        return new CapturedSnapshot(userId, revision, captured);
    }

    private void acknowledge(@NotNull CapturedSnapshot captured, @NotNull JsonElement acknowledgement) {
        if (!acknowledgement.isJsonObject()) throw new IllegalStateException("Player settings acknowledgement must be an object");
        JsonObject ack = acknowledgement.getAsJsonObject();
        if (!ack.has("clientRevision") || ack.get("clientRevision").getAsLong() != captured.revision()
            || !ack.has("settings") || !ack.get("settings").isJsonArray()) {
            throw new IllegalStateException("Player settings acknowledgement is invalid");
        }
        Map<PlayerSettingKey, AcknowledgedSetting> versions = parseAcknowledgement(ack.getAsJsonArray("settings"));
        if (versions.size() != PlayerSettingKey.values().length || !versions.keySet().containsAll(captured.settings().keySet())) {
            throw new IllegalStateException("Player settings acknowledgement is incomplete");
        }
        withLock(captured.userId(), () -> {
            PlayerSettingSnapshot current = cache.find(captured.userId());
            PlayerSettingSnapshot merged = ensureComplete(current == null
                ? new PlayerSettingSnapshot(captured.userId(), createDefaultEntries()) : current);
            for (Map.Entry<PlayerSettingKey, AcknowledgedSetting> entry : versions.entrySet()) {
                PlayerSettingEntry local = merged.getEntry(entry.getKey());
                Object value = local == null ? captured.settings().get(entry.getKey()).value() : local.getValue();
                merged = merged.withEntry(new PlayerSettingEntry(entry.getValue().id(), entry.getKey(), value, entry.getValue().version()));
            }
            cache.put(merged);
            pendingSettings.computeIfPresent(captured.userId(), (ignored, dirty) -> {
                EnumMap<PlayerSettingKey, PendingSetting> remaining = new EnumMap<>(dirty);
                remaining.entrySet().removeIf(entry -> entry.getValue().revision() <= captured.revision());
                return remaining.isEmpty() ? null : remaining;
            });
            if (!hasPending(captured.userId()) && !isActive(captured.userId(), captureSessionToken(captured.userId()))) {
                cache.remove(captured.userId());
                forgetAccount(captured.userId());
            }
            return null;
        });
    }

    private @NotNull Map<PlayerSettingKey, AcknowledgedSetting> parseAcknowledgement(@NotNull JsonArray array) {
        Map<PlayerSettingKey, AcknowledgedSetting> result = new EnumMap<>(PlayerSettingKey.class);
        for (JsonElement element : array) {
            if (!element.isJsonObject()) throw new IllegalStateException("Player settings acknowledgement entry is invalid");
            JsonObject entry = element.getAsJsonObject();
            PlayerSettingKey key = PlayerSettingKey.fromInput(requiredString(entry, "settingKey"));
            if (key == null || !entry.has("version") || result.put(key, new AcknowledgedSetting(
                UUID.fromString(requiredString(entry, "userSettingId")), entry.get("version").getAsInt())) != null) {
                throw new IllegalStateException("Player settings acknowledgement contains invalid keys");
            }
        }
        return result;
    }

    private @NotNull String requiredString(@NotNull JsonObject object, @NotNull String name) {
        if (!object.has(name) || object.get(name).isJsonNull()) throw new IllegalStateException("Player settings acknowledgement is missing " + name);
        return object.get(name).getAsString();
    }

    private boolean booleanSetting(UUID userId, PlayerSettingKey key, boolean fallback) {
        Object value = getPlayerSetting(userId, key);
        return value instanceof Boolean enabled ? enabled : fallback;
    }
    private boolean cachedBooleanSetting(UUID userId, PlayerSettingKey key, boolean fallback) {
        PlayerSettingSnapshot snapshot = cache.find(userId);
        PlayerSettingEntry entry = snapshot == null ? null : snapshot.getEntry(key);
        return entry != null && entry.getValue() instanceof Boolean enabled ? enabled : fallback;
    }
    private PlayerSettingSnapshot ensureComplete(PlayerSettingSnapshot source) {
        PlayerSettingSnapshot complete = source;
        for (PlayerSettingKey key : PlayerSettingKey.values()) if (complete.getEntry(key) == null) complete = complete.withEntry(defaultEntry(key));
        return complete;
    }
    private PlayerSettingSnapshot overlayPending(PlayerSettingSnapshot remote) {
        EnumMap<PlayerSettingKey, PendingSetting> dirty = pendingSettings.get(remote.getUserId());
        PlayerSettingSnapshot local = cache.find(remote.getUserId());
        if (dirty == null || local == null) return remote;
        PlayerSettingSnapshot result = remote;
        for (PlayerSettingKey key : dirty.keySet()) {
            PlayerSettingEntry localEntry = local.getEntry(key);
            PlayerSettingEntry remoteEntry = result.getEntry(key);
            if (localEntry != null) result = result.withEntry(new PlayerSettingEntry(
                remoteEntry == null ? localEntry.getUserSettingId() : remoteEntry.getUserSettingId(), key,
                localEntry.getValue(), remoteEntry == null ? localEntry.getVersion() : remoteEntry.getVersion()));
        }
        return result;
    }
    private Map<PlayerSettingKey, PlayerSettingEntry> createDefaultEntries() {
        Map<PlayerSettingKey, PlayerSettingEntry> entries = new EnumMap<>(PlayerSettingKey.class);
        for (PlayerSettingKey key : PlayerSettingKey.values()) entries.put(key, defaultEntry(key));
        return entries;
    }
    private PlayerSettingEntry defaultEntry(PlayerSettingKey key) { return new PlayerSettingEntry(null, key, defaults.resolveDefault(key), null); }
    /**
     * 保存済みJSONをキーに対応する値へ変換し、不正な値はログを記録して既定値へ戻します。
     *
     * @param key 設定キー
     * @param source 保存済みJSON
     * @param userId 設定を所有するユーザーUUID
     * @return 読み取った値または既定値
     */
    private Object parseJsonValue(PlayerSettingKey key, String source, UUID userId) {
        try {
            JsonObject value = JsonParser.parseString(source).getAsJsonObject();
            if (key.isBooleanValue()) return value.get("enabled").getAsBoolean();
            if (key == PlayerSettingKey.DAMAGE_NUMBER_SIZE) {
                DamageNumberSize size = DamageNumberSize.fromInput(value.get("value").getAsString());
                if (size != null) return size;
            }
            if (key.isParticleDensityValue()) {
                ParticleDensity density = ParticleDensity.fromInput(value.get("value").getAsString());
                if (density != null) return density;
            }
            if (key.isSpawnerVisualModeValue()) {
                MobSpawnerVisualMode mode = MobSpawnerVisualMode.fromInput(value.get("value").getAsString());
                if (mode != null) return mode;
            }
            throw new IllegalArgumentException("invalid value");
        } catch (Exception exception) {
            Logger.log(LogId.W_5311, userId, key.getCode(), exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage());
            return defaults.resolveDefault(key);
        }
    }
    /**
     * 型を確認済みの設定値を保存用JSONへ変換します。
     *
     * @param key 設定キー
     * @param value 保存する設定値
     * @return 保存用JSON
     * @throws IllegalArgumentException 保存形式を持たない設定キーの場合
     */
    private String serializeValue(PlayerSettingKey key, Object value) {
        JsonObject result = new JsonObject();
        if (key.isBooleanValue()) { result.addProperty("enabled", (Boolean) value); return result.toString(); }
        if (key == PlayerSettingKey.DAMAGE_NUMBER_SIZE) {
            result.addProperty("value", ((DamageNumberSize) value).name());
            return result.toString();
        }
        if (key.isParticleDensityValue()) { result.addProperty("value", ((ParticleDensity) value).getCode()); return result.toString(); }
        if (key.isSpawnerVisualModeValue()) { result.addProperty("value", ((MobSpawnerVisualMode) value).name()); return result.toString(); }
        throw new IllegalArgumentException("Unsupported player setting key: " + key.getCode());
    }
    private boolean hasPending(UUID userId) { var dirty = pendingSettings.get(userId); return dirty != null && !dirty.isEmpty(); }
    private @Nullable UUID resolveUserId(@NotNull UUID accountId) {
        UUID mapped = userIdsByAccount.get(accountId);
        if (mapped != null) return mapped;
        return AstPlayerCache.getAll().stream()
            .filter(player -> accountId.equals(player.getAccount().getUuid()))
            .findFirst()
            .map(player -> {
                UUID userId = player.getUser().getUuid();
                rememberAccount(userId, accountId);
                return userId;
            })
            .orElse(null);
    }
    private @Nullable UUID rememberOnlineAccount(@NotNull UUID userId) {
        UUID mapped = accountIdsByUser.get(userId);
        if (mapped != null) return mapped;
        return AstPlayerCache.getAll().stream()
            .filter(player -> userId.equals(player.getUser().getUuid()))
            .findFirst()
            .map(player -> {
                UUID accountId = player.getAccount().getUuid();
                rememberAccount(userId, accountId);
                return accountId;
            })
            .orElse(null);
    }
    private void rememberAccount(@NotNull UUID userId, @NotNull UUID accountId) {
        UUID previousAccount = accountIdsByUser.put(userId, accountId);
        if (previousAccount != null && !previousAccount.equals(accountId)) {
            userIdsByAccount.remove(previousAccount, userId);
        }
        UUID previousUser = userIdsByAccount.put(accountId, userId);
        if (previousUser != null && !previousUser.equals(userId)) {
            accountIdsByUser.remove(previousUser, accountId);
        }
    }
    private void forgetAccount(@NotNull UUID userId) {
        UUID accountId = accountIdsByUser.remove(userId);
        if (accountId != null) userIdsByAccount.remove(accountId, userId);
    }
    private long nextSessionToken() { long token = sessionSequence.incrementAndGet(); return token == 0L ? sessionSequence.incrementAndGet() : token; }
    private boolean isActive(UUID userId, long token) { return token != 0L && activeSessionTokens.getOrDefault(userId, 0L) == token; }
    private void publishIfActive(PlayerSettingSnapshot snapshot, long token) {
        synchronized (sessionMonitor) {
            if (isActive(snapshot.getUserId(), token)) {
                cache.put(snapshot);
                loadedSessionTokens.put(snapshot.getUserId(), token);
            }
        }
    }
    private <T> T withLock(UUID userId, Supplier<T> work) {
        UserOperationLock holder = operationLocks.compute(userId, (ignored, existing) -> { UserOperationLock lock = existing == null ? new UserOperationLock() : existing; lock.references++; return lock; });
        holder.lock.lock();
        try { return work.get(); }
        finally {
            holder.lock.unlock();
            operationLocks.computeIfPresent(userId, (ignored, existing) -> { if (existing != holder) return existing; holder.references--; return holder.references == 0 ? null : holder; });
        }
    }

    public record UpdateResult(boolean success, boolean conflict, boolean staleSession, @NotNull PlayerSettingKey key,
                               @Nullable Object value, @Nullable String message) {
        public static @NotNull UpdateResult success(@NotNull PlayerSettingKey key, @NotNull Object value) { return new UpdateResult(true, false, false, key, value, null); }
        public static @NotNull UpdateResult conflict(@NotNull PlayerSettingKey key, @NotNull Object value, @NotNull String message) { return new UpdateResult(false, true, false, key, value, message); }
        public static @NotNull UpdateResult staleSession(@NotNull PlayerSettingKey key) { return new UpdateResult(false, false, true, key, null, null); }
    }
    private static final class UserOperationLock { private final ReentrantLock lock = new ReentrantLock(); private int references; }
    private record PendingSetting(@NotNull PlayerSettingKey key, long revision) {}
    private record CapturedSetting(@NotNull UUID id, @NotNull PlayerSettingKey key, @NotNull Object value, @Nullable Integer expectedVersion) {}
    private record CapturedSnapshot(@NotNull UUID userId, long revision, @NotNull Map<PlayerSettingKey, CapturedSetting> settings) {}
    private record AcknowledgedSetting(@NotNull UUID id, int version) {}
}
