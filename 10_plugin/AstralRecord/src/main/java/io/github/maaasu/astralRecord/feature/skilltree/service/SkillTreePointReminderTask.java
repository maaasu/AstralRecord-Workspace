package io.github.maaasu.astralRecord.feature.skilltree.service;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.service.PlayerMessageService;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 拠点にいるプレイヤーへ、未割り振りのスキルツリーポイントを定期的に通知します。
 */
public final class SkillTreePointReminderTask {
    /** 15 分間隔。 */
    public static final long DEFAULT_INTERVAL_TICKS = 15L * 60L * 20L;
    private static final long INITIAL_DELAY_TICKS = 5L * 60L * 20L;
    private static final String SKILL_TREE_COMMAND = "/skilltree";

    private final PlayerMessageService playerMessageService;
    private final SkillTreeService skillTreeService;
    private @Nullable BukkitTask task;

    /**
     * スキルツリーポイントの定期通知を生成します。
     *
     * @param playerMessageService プレイヤー向けメッセージサービス
     * @param skillTreeService 利用可否と読込済みポイントの判定サービス
     */
    public SkillTreePointReminderTask(
        @NotNull PlayerMessageService playerMessageService,
        @NotNull SkillTreeService skillTreeService
    ) {
        this.playerMessageService = playerMessageService;
        this.skillTreeService = skillTreeService;
    }

    /**
     * 起動から 5 分後に初回通知を行う同期タスクを登録します。登録済みの場合は何もしません。
     *
     * @param plugin プラグインインスタンス
     * @param intervalTicks 初回以降の通知間隔（tick）
     */
    public synchronized void start(@NotNull AstralRecord plugin, long intervalTicks) {
        if (task != null) {
            return;
        }
        task = plugin.getServer().getScheduler().runTaskTimer(
            plugin,
            this::sendReminders,
            INITIAL_DELAY_TICKS,
            intervalTicks
        );
    }

    /** スキルツリーポイントの定期通知を停止します。 */
    public synchronized void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    /** キャッシュに登録されたプレイヤーを主スレッドで走査します。 */
    private void sendReminders() {
        for (AstPlayer astPlayer : AstPlayerCache.getAll()) {
            sendReminder(astPlayer);
        }
    }

    /**
     * 主スレッドで通知条件と読込済みの残高を確認し、該当プレイヤーへ導線を送ります。
     *
     * @param astPlayer 通知対象のプレイヤー
     */
    void sendReminder(@NotNull AstPlayer astPlayer) {
        Player player = astPlayer.getBukkit();
        if (!player.isOnline() || skillTreeService.isAdminMode(astPlayer)) {
            return;
        }
        World world = player.getWorld();
        if (!skillTreeService.canTeleportFrom(world) || skillTreeService.isSkillTreeWorld(world)
            || !skillTreeService.isStateReady(astPlayer)) {
            return;
        }

        int passivePoints = skillTreeService.availablePassivePoints(astPlayer);
        int classPoints = skillTreeService.availableClassPoints(astPlayer);
        if (passivePoints > 0 || classPoints > 0) {
            playerMessageService.sendClickable(
                player, PlayerMsgId.P_5692, SKILL_TREE_COMMAND,
                passivePoints, skillTreeService.currentClassPointLabel(astPlayer), classPoints
            );
        }
    }
}
