package io.github.maaasu.astralRecord.feature.guide.service;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.guide.model.GuideCompletionRewardStatus;
import io.github.maaasu.astralRecord.feature.guide.model.GuideRewards;
import io.github.maaasu.astralRecord.feature.guide.repository.GuideCompletionRewardRepository;
import io.github.maaasu.astralRecord.feature.inventory.service.InventorySaveCoordinator;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.service.PlayerMessageService;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/** 保存済みガイド進捗を使って、章ごとの達成報酬の表示と一度だけの受取を調整します。 */
public final class GuideCompletionRewardService {
    private final AstralRecord plugin;
    private final GuideService guideService;
    private final InventorySaveCoordinator saveCoordinator;
    private final GuideCompletionRewardRepository repository;
    private final PlayerMessageService messages;
    private final ConcurrentMap<UUID, Map<String, GuideCompletionRewardStatus>> statuses = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, CopyOnWriteArrayList<Runnable>> refreshCallbacks = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, Object> refreshInFlight = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, Object> claimInFlight = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, RewardBoundary> unresolvedRewardBoundaries = new ConcurrentHashMap<>();
    private final Set<UUID> announcementRequested = ConcurrentHashMap.newKeySet();
    private final ConcurrentMap<UUID, Set<String>> announced = new ConcurrentHashMap<>();
    private Consumer<UUID> rewardMailCreatedListener = accountId -> { };

    /**
     * 報酬受取サービスを作成します。
     *
     * @param plugin プラグイン本体
     * @param guideService ガイド進捗
     * @param saveCoordinator player-state 保存境界
     * @param repository 報酬 API
     * @param messages プレイヤー通知
     */
    public GuideCompletionRewardService(
        @NotNull AstralRecord plugin,
        @NotNull GuideService guideService,
        @NotNull InventorySaveCoordinator saveCoordinator,
        @NotNull GuideCompletionRewardRepository repository,
        @NotNull PlayerMessageService messages
    ) {
        this.plugin = plugin;
        this.guideService = guideService;
        this.saveCoordinator = saveCoordinator;
        this.repository = repository;
        this.messages = messages;
    }

    /**
     * 保存を確定してから非同期で API の報酬状態を取得します。GUI の再描画 callback は主スレッドで呼びます。
     * GET 後保存が失敗した場合は同じ操作 ID の回復照会で境界を確定します。
     *
     * @param player 対象プレイヤー
     * @param announce 受取可能になった場合に一度だけ案内するか
     * @param onChanged 状態更新後の再描画
     */
    public void refresh(@NotNull Player player, boolean announce, @NotNull Runnable onChanged) {
        AstPlayer session = AstPlayerCache.get(player);
        UUID accountId = session == null ? null : session.getAccount().getUuid();
        if (accountId == null || !guideService.isProgressLoaded(accountId)) {
            onChanged.run();
            return;
        }
        List<String> guideIds = completedRewardGuides(accountId);
        RewardBoundary recovery = unresolvedRewardBoundaries.get(accountId);
        if (guideIds.isEmpty() && recovery == null) {
            statuses.remove(accountId);
            onChanged.run();
            return;
        }
        refreshCallbacks.computeIfAbsent(accountId, ignored -> new CopyOnWriteArrayList<>()).add(onChanged);
        if (announce) announcementRequested.add(accountId);
        if (claimInFlight.containsKey(accountId)) return;
        Object token = new Object();
        if (refreshInFlight.putIfAbsent(accountId, token) != null) return;

        RewardBoundary boundary = recovery == null ? new RewardBoundary(UUID.randomUUID(), List.of()) : recovery;
        AtomicBoolean operationStarted = new AtomicBoolean();
        if (recovery == null) unresolvedRewardBoundaries.put(accountId, boundary);
        var lookup = recovery == null
            ? saveCoordinator.executeExclusiveAfterSave(accountId, boundary.operationId(), ignored -> {
                operationStarted.set(true);
                return findStatuses(accountId, guideIds, List.of());
            })
            : saveCoordinator.executeExclusiveAfterSaveRecovery(accountId, boundary.operationId(), ignored -> {
                operationStarted.set(true);
                return findStatuses(accountId, guideIds, boundary.guideIds());
            });
        lookup.whenComplete((found, error) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!refreshInFlight.remove(accountId, token)) return;
            if (error == null || recovery == null && !operationStarted.get()) {
                unresolvedRewardBoundaries.remove(accountId, boundary);
            }
            if (error == null && sameSession(player, session, accountId)) {
                statuses.put(accountId, found);
                // 照会中に別の章をクリアした場合は、保存後にその章も照会する。
                if (!guideIds.containsAll(completedRewardGuides(accountId))) {
                    refresh(player, false, () -> { });
                    return;
                }
                if (announcementRequested.remove(accountId)) {
                    Set<String> sent = announced.computeIfAbsent(accountId, ignored -> ConcurrentHashMap.newKeySet());
                    found.forEach((guideId, status) -> {
                        if (canClaim(status) && sent.add(guideId)) messages.send(player, PlayerMsgId.P_5220);
                    });
                }
            } else {
                statuses.remove(accountId);
                announcementRequested.remove(accountId);
            }
            redrawWaiting(accountId);
        }));
    }

    private @NotNull List<String> completedRewardGuides(@NotNull UUID accountId) {
        return guideService.getAll().stream()
            .filter(guide -> guide.rewards().configured() && guideService.isGuideCompleted(accountId, guide))
            .map(guide -> guide.id()).toList();
    }

    private @NotNull Map<String, GuideCompletionRewardStatus> findStatuses(
        @NotNull UUID accountId, @NotNull List<String> guideIds, @NotNull List<String> recoveryGuides
    ) {
        Map<String, GuideCompletionRewardStatus> found = new HashMap<>();
        for (String guideId : recoveryGuides) found.put(guideId, repository.find(accountId, guideId));
        for (String guideId : guideIds) {
            if (found.containsKey(guideId)) continue;
            try {
                found.put(guideId, repository.find(accountId, guideId));
            } catch (RuntimeException ignored) {
                // GET の失敗で、アカウントの保存境界や他の章の表示を待たせない。
            }
        }
        return Map.copyOf(found);
    }

    private void redrawWaiting(@NotNull UUID accountId) {
        var callbacks = refreshCallbacks.remove(accountId);
        if (callbacks != null) callbacks.forEach(Runnable::run);
    }

    /**
     * 対象の章の永続化済み進捗と受取状態を確認します。
     *
     * @param accountId 対象アカウント
     * @param guideId ガイド ID
     * @return ボタンを表示してよい場合 true
     */
    public boolean canClaim(@Nullable UUID accountId, @NotNull String guideId) {
        var guide = guideService.getById(guideId);
        return accountId != null && guide != null && guide.rewards().configured()
            && guideService.isProgressLoaded(accountId) && guideService.isGuideCompleted(accountId, guide)
            && canClaim(getCachedStatus(accountId, guideId));
    }

    /**
     * 受取処理中や未解決境界を除き、取得済みの章の報酬状態だけを返します。通信は行いません。
     *
     * @param accountId 対象アカウントUUID
     * @param guideId ガイド ID
     * @return 表示に使える報酬状態。未取得・処理中の場合はnull
     */
    public @Nullable GuideCompletionRewardStatus getCachedStatus(@NotNull UUID accountId, @NotNull String guideId) {
        return claimInFlight.containsKey(accountId) || refreshInFlight.containsKey(accountId)
            || unresolvedRewardBoundaries.containsKey(accountId) ? null : statuses.getOrDefault(accountId, Map.of()).get(guideId);
    }

    /**
     * 章の達成報酬メール発行時の表示キャッシュ無効化先を設定します。
     *
     * @param listener 発行されたメールを所有するアカウントUUIDを受け取る処理
     */
    public void setRewardMailCreatedListener(@NotNull Consumer<UUID> listener) {
        rewardMailCreatedListener = listener;
    }

    /**
     * 保存済み進捗を確定させてから非同期で API の受取処理を呼びます。
     * 結果が不明なら GET で再照会し、保存境界が残る場合は同じ操作 ID で回復します。
     * {@code onChanged} は主スレッドで呼びます。
     *
     * @param player 対象プレイヤー
     * @param guideId 受け取る報酬のガイド ID
     * @param expectedRewards プレイヤーに表示した報酬内容
     * @param onChanged 状態更新後の再描画
     */
    public void claim(@NotNull Player player, @NotNull String guideId,
                      @NotNull GuideRewards expectedRewards, @NotNull Runnable onChanged) {
        AstPlayer astPlayer = AstPlayerCache.get(player);
        UUID accountId = astPlayer == null ? null : astPlayer.getAccount().getUuid();
        if (accountId == null || !canClaim(accountId, guideId)) return;
        Object token = new Object();
        if (claimInFlight.putIfAbsent(accountId, token) != null) return;
        UUID updatedBy = astPlayer.getUser().getUuid();
        RewardBoundary boundary = new RewardBoundary(UUID.randomUUID(), List.of(guideId));
        AtomicBoolean operationStarted = new AtomicBoolean();
        unresolvedRewardBoundaries.put(accountId, boundary);
        saveCoordinator.executeExclusiveAfterSave(accountId, boundary.operationId(), ignored -> {
            operationStarted.set(true);
            try {
                return new ClaimOutcome(repository.claim(accountId, guideId, updatedBy, expectedRewards), null);
            } catch (RuntimeException failure) {
                // The API only records the mail claim; it does not mutate the player-state snapshot.
                return new ClaimOutcome(null, failure);
            }
        }).whenComplete((outcome, error) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (!claimInFlight.remove(accountId, token)
                    || !sameSession(player, astPlayer, accountId)) return;
                if (error == null || !operationStarted.get()) {
                    unresolvedRewardBoundaries.remove(accountId, boundary);
                }
                if (error == null && outcome != null && outcome.status() != null && outcome.status().claimed()) {
                    statuses.compute(accountId, (ignored, previous) -> {
                        var updated = new HashMap<>(previous == null ? Map.<String, GuideCompletionRewardStatus>of() : previous);
                        updated.put(guideId, outcome.status());
                        return Map.copyOf(updated);
                    });
                    rewardMailCreatedListener.accept(accountId);
                    messages.send(player, PlayerMsgId.P_5221);
                    onChanged.run();
                    if (refreshCallbacks.containsKey(accountId)
                        && !statuses.getOrDefault(accountId, Map.of()).keySet().containsAll(completedRewardGuides(accountId))) {
                        refresh(player, false, () -> { });
                    } else {
                        redrawWaiting(accountId);
                    }
                    return;
                }
                Throwable cause = error instanceof CompletionException completion ? completion.getCause() : error;
                if (cause == null && outcome != null) cause = outcome.failure();
                statuses.remove(accountId);
                if (cause instanceof GuideCompletionRewardRepository.RewardUnavailableException unavailable) {
                    messages.send(player, unavailable.rewardsChanged() ? PlayerMsgId.P_5224 : PlayerMsgId.P_5223);
                    refresh(player, false, onChanged);
                } else {
                    refresh(player, false, () -> {
                        GuideCompletionRewardStatus checked = getCachedStatus(accountId, guideId);
                        if (checked != null && checked.claimed()) rewardMailCreatedListener.accept(accountId);
                        messages.send(player, checked != null && checked.claimed()
                            ? PlayerMsgId.P_5221 : PlayerMsgId.P_5222);
                        onChanged.run();
                    });
                }
            }));
    }

    /**
     * ログアウト時にプレイヤー固有の一時状態を破棄します。
     * 未解決の保存境界の操作 ID は次のログインで回復できるよう保持します。
     *
     * @param accountId 対象アカウント
     */
    public void discardAccountState(@NotNull UUID accountId) {
        statuses.remove(accountId);
        refreshCallbacks.remove(accountId);
        refreshInFlight.remove(accountId);
        claimInFlight.remove(accountId);
        announcementRequested.remove(accountId);
        announced.remove(accountId);
    }

    private static boolean canClaim(@Nullable GuideCompletionRewardStatus status) {
        return status != null && status.configured() && status.allCompleted()
            && !status.claimed() && status.canClaim();
    }

    private record RewardBoundary(UUID operationId, List<String> guideIds) {
    }

    private record ClaimOutcome(
        @Nullable GuideCompletionRewardStatus status,
        @Nullable RuntimeException failure
    ) {
    }

    private static boolean sameSession(
        @NotNull Player player,
        @NotNull AstPlayer session,
        @NotNull UUID accountId
    ) {
        return player.isOnline() && AstPlayerCache.get(player) == session
            && accountId.equals(session.getAccount().getUuid());
    }
}
