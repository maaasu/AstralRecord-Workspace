package io.github.maaasu.astralRecord.feature.guide.service;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.guide.model.GuideEntry;
import io.github.maaasu.astralRecord.feature.guide.repository.GuideCompletionRewardRepository;
import io.github.maaasu.astralRecord.feature.inventory.service.InventorySaveCoordinator;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/** 保存済みのチャプター達成に対し、報酬メールの自動配信を調整します。 */
public final class GuideCompletionRewardService {
    private static final long RETRY_DELAY_TICKS = 20L * 30;

    private final AstralRecord plugin;
    private final GuideService guideService;
    private final InventorySaveCoordinator saveCoordinator;
    private final GuideCompletionRewardRepository repository;
    private final Consumer<UUID> invalidateMail;
    private final Map<UUID, DeliveryState> deliveries = new HashMap<>();

    /**
     * チャプター達成報酬の配信サービスを作成します。
     *
     * @param plugin プラグイン本体
     * @param guideService ガイド進捗
     * @param saveCoordinator プレイヤー状態の保存調整
     * @param repository 報酬 API
     * @param invalidateMail 配信を確認したアカウントのメール表示キャッシュを無効化する処理
     */
    public GuideCompletionRewardService(
        @NotNull AstralRecord plugin,
        @NotNull GuideService guideService,
        @NotNull InventorySaveCoordinator saveCoordinator,
        @NotNull GuideCompletionRewardRepository repository,
        @NotNull Consumer<UUID> invalidateMail
    ) {
        this.plugin = plugin;
        this.guideService = guideService;
        this.saveCoordinator = saveCoordinator;
        this.repository = repository;
        this.invalidateMail = invalidateMail;
    }

    /**
     * 現在のセッションで達成済みの報酬を、進行の保存後に配信します。主スレッドで呼び出します。
     *
     * @param player 対象プレイヤー
     */
    public void deliverPending(@NotNull AstPlayer player) {
        UUID accountId = player.getAccount().getUuid();
        if (!player.getBukkit().isOnline() || AstPlayerCache.get(player.getBukkit()) != player
            || !guideService.isProgressLoaded(accountId)) {
            return;
        }

        DeliveryState state = deliveries.get(accountId);
        if (state == null || state.player != player) {
            discardAccountState(accountId);
            state = new DeliveryState(player);
            deliveries.put(accountId, state);
        }
        if (state.inFlight || state.retry != null) {
            return;
        }

        Set<String> confirmed = state.confirmed;
        List<GuideEntry> pending = guideService.getAll().stream()
            .filter(guide -> guide.rewards().configured() && !confirmed.contains(guide.id())
                && guideService.isGuideCompleted(accountId, guide))
            .toList();
        if (!pending.isEmpty()) {
            startDelivery(accountId, state, pending);
        }
    }

    private void startDelivery(UUID accountId, DeliveryState state, List<GuideEntry> pending) {
        state.inFlight = true;
        UUID updatedBy = state.player.getUser().getUuid();
        saveCoordinator.saveForBoundary(accountId).whenComplete((saved, failure) -> {
            if (failure != null || !Boolean.TRUE.equals(saved)) {
                scheduleCompletion(accountId, state, pending, Set.of());
                return;
            }
            plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
                Set<String> delivered = new HashSet<>();
                for (GuideEntry guide : pending) {
                    try {
                        if (repository.claim(accountId, guide.id(), updatedBy, guide.rewards()).claimed()) {
                            delivered.add(guide.id());
                        }
                    } catch (RuntimeException ignored) {
                        // 失敗した章だけを再試行し、他の章の配信を続ける。
                    }
                }
                scheduleCompletion(accountId, state, pending, delivered);
            });
        });
    }

    private void scheduleCompletion(
        UUID accountId, DeliveryState state, List<GuideEntry> pending, Set<String> delivered
    ) {
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!delivered.isEmpty()) {
                invalidateMail.accept(accountId);
            }
            if (deliveries.get(accountId) != state) {
                return;
            }

            state.inFlight = false;
            state.confirmed.addAll(delivered);
            if (delivered.size() == pending.size()) {
                // 保存や配信の途中で、別の章の達成が追加されることがある。
                deliverPending(state.player);
            } else {
                state.retry = plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                    state.retry = null;
                    deliverPending(state.player);
                }, RETRY_DELAY_TICKS);
            }
        });
    }

    /**
     * ログアウトやアカウント切替時に、配信確認済みの章と再試行を破棄します。主スレッドで呼び出します。
     *
     * @param accountId 終了したアカウント
     */
    public void discardAccountState(@NotNull UUID accountId) {
        DeliveryState state = deliveries.remove(accountId);
        if (state != null && state.retry != null) {
            state.retry.cancel();
        }
    }

    private static final class DeliveryState {
        private final AstPlayer player;
        private final Set<String> confirmed = new HashSet<>();
        private boolean inFlight;
        private BukkitTask retry;

        private DeliveryState(AstPlayer player) {
            this.player = player;
        }
    }
}
