package io.github.maaasu.astralRecord.feature.mail.service;

import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.service.PlayerMessageService;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * オンラインプレイヤーへ未読メールを定期的に案内します。
 */
public final class MailUnreadReminderTask {
    /** 10分間隔。 */
    public static final long DEFAULT_INTERVAL_TICKS = 10L * 60L * 20L;
    private static final long INITIAL_DELAY_TICKS = 3L * 60L * 20L;
    private static final String MAIL_COMMAND = "/menu mail";

    private final PlayerMessageService playerMessageService;
    private final MailService mailService;
    private @Nullable BukkitTask task;

    /**
     * 未読メールの定期案内を生成します。
     *
     * @param playerMessageService メール画面へのクリック付き通知を送るサービス
     * @param mailService 未読件数を取得するサービス
     */
    public MailUnreadReminderTask(@NotNull PlayerMessageService playerMessageService, @NotNull MailService mailService) {
        this.playerMessageService = playerMessageService;
        this.mailService = mailService;
    }

    /**
     * 主スレッドで定期案内を開始します。初回は3分後です。
     *
     * @param plugin スケジューラーを提供するプラグイン
     * @param intervalTicks 案内の間隔
     */
    public void start(@NotNull Plugin plugin, long intervalTicks) {
        if (task == null) {
            task = plugin.getServer().getScheduler().runTaskTimer(
                plugin, this::sendReminders, INITIAL_DELAY_TICKS, intervalTicks
            );
        }
    }

    /** 主スレッドで定期案内を停止し、取得中の結果からの送信も止めます。 */
    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    /** 未読件数をキャッシュから確認し、未取得または期限切れの件数は非同期で更新します。 */
    private void sendReminders() {
        BukkitTask activeTask = task;
        if (activeTask == null) {
            return;
        }
        for (AstPlayer astPlayer : AstPlayerCache.getAll()) {
            var account = astPlayer.getAccount();
            if (account == null || !astPlayer.getBukkit().isOnline()) {
                continue;
            }
            UUID accountId = account.getUuid();
            Integer count = mailService.getCachedUnreadStatus(accountId).count();
            if (count != null) {
                sendIfUnread(astPlayer, accountId, count);
                continue;
            }
            mailService.refreshUnreadCountAsync(accountId, () -> {
                if (task != activeTask) {
                    return;
                }
                var status = mailService.getCachedUnreadStatus(accountId);
                if (!status.refreshing()) {
                    sendIfUnread(astPlayer, accountId, status.count());
                }
            });
        }
    }

    /**
     * 件数が正で、取得開始時のオンラインセッションとアカウントが有効なら案内します。
     *
     * @param astPlayer 件数確認を開始したプレイヤーセッション
     * @param accountId 件数を確認したアカウント
     * @param count 確認済みの未読件数。未確認なら {@code null}
     */
    private void sendIfUnread(AstPlayer astPlayer, UUID accountId, @Nullable Integer count) {
        if (count == null || count <= 0) {
            return;
        }
        var player = astPlayer.getBukkit();
        var account = astPlayer.getAccount();
        if (player.isOnline() && AstPlayerCache.get(player) == astPlayer
            && account != null && accountId.equals(account.getUuid())) {
            playerMessageService.sendClickable(player, PlayerMsgId.P_5626, MAIL_COMMAND, count);
        }
    }
}
