package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.EventListener;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

/** 標準入力のコンソールからだけ実行できる運用コマンドです。 */
final class OperationalCommands implements AutoCloseable {
    private static final double DEFAULT_FLY_SPEED = 0.05;
    private static final int MAX_FLY_PERCENTAGE = 1_000;
    private static final int MAX_ANNOUNCEMENT_SECONDS = 86_400;
    private static final int TICKS_PER_SECOND = 20;

    private final MasterData masters;
    private final ScheduledExecutorService masterUpdates;
    private final Supplier<String> masterStatus;
    private final AtomicBoolean masterRefreshActive = new AtomicBoolean();
    private final EventListener<PlayerSpawnEvent> joins;
    private volatile boolean closed;

    // プレイヤーの参加、サーバー tick、コンソールからの停止で共有します。
    private BossBar announcement;
    private Task announcementUpdate;
    private int announcementTicks;
    private int remainingTicks;

    /**
     * コンソール操作をまとめ、稼働中の告知を途中参加者へ配信します。
     *
     * @param masters 初回公開済みのマスターデータ
     * @param masterUpdates 定期更新と共用するワーカー
     * @param masterStatus 公開中のマスター版と件数を表示する処理
     */
    OperationalCommands(
            MasterData masters,
            ScheduledExecutorService masterUpdates,
            Supplier<String> masterStatus) {
        this.masters = masters;
        this.masterUpdates = masterUpdates;
        this.masterStatus = masterStatus;
        joins = EventListener.of(PlayerSpawnEvent.class, this::onSpawn);
        MinecraftServer.getGlobalEventHandler().addListener(joins);
    }

    /**
     * コンソールの生の入力を処理します。
     *
     * @param line 管理コンソールから読み取った一行
     * @return このクラスが担当するコマンドを処理した場合は true
     */
    boolean executeConsole(String line) {
        if (closed) return false;
        String input = line.strip();
        if (input.startsWith("/")) input = input.substring(1);
        String[] command = input.split("\\s+", 2);
        String arguments = command.length == 2 ? command[1] : "";
        switch (command[0].toLowerCase(Locale.ROOT)) {
            case "masterdata" -> requestMasterReload(arguments);
            case "flyspeed" -> requestFlySpeed(arguments);
            case "adminmessage", "adminmsg" -> requestAnnouncement(arguments);
            default -> {
                return false;
            }
        }
        return true;
    }

    /** 成功版が変わった場合だけ、既存の定期更新ワーカーでマスターを再読込します。 */
    void refreshMastersIfChanged() {
        if (!closed && masterRefreshActive.compareAndSet(false, true)) refreshMasters(false);
    }

    /**
     * 明示更新を定期更新と同じワーカーへ一件だけ登録します。
     *
     * @param arguments サブコマンドの入力
     */
    private void requestMasterReload(String arguments) {
        if (!"reload".equalsIgnoreCase(arguments)) {
            System.out.println("使い方　/masterdata reload");
            return;
        }
        if (closed) return;
        if (!masterRefreshActive.compareAndSet(false, true)) {
            System.out.println("マスターの再読込はすでに進行中です。");
            return;
        }
        try {
            masterUpdates.execute(() -> refreshMasters(true));
        } catch (RejectedExecutionException stopped) {
            masterRefreshActive.set(false);
            System.err.println("マスターの再読込を開始できませんでした。");
        }
    }

    /**
     * マスターを検証して更新し、取得に失敗した場合は既存の公開版を使い続けます。
     *
     * @param force 同じ版でも明示的に再取得する場合は true
     */
    private void refreshMasters(boolean force) {
        try {
            if (closed) return;
            if (force) {
                masters.refresh(stage -> {
                    if (!closed) System.out.printf(
                            "マスターデータ再読込 %d%%　%s%n", stage.percent(), stage.description());
                });
                if (!closed) System.out.println("マスターの再読込が完了しました。 " + masterStatus.get());
            } else if (masters.refreshIfChanged() && !closed) {
                System.out.println(masterStatus.get());
            }
        } catch (Exception failed) {
            if (!closed) {
                System.err.println("マスター更新に失敗しました。直前の版を継続使用します　"
                        + failed.getClass().getSimpleName());
            }
        } finally {
            masterRefreshActive.set(false);
        }
    }

    /**
     * コンソール指定の速度と対象名を検証し、ゲームの処理スレッドに渡します。
     *
     * @param arguments バニラ標準速度を100とする割合とオンラインプレイヤー名
     */
    private void requestFlySpeed(String arguments) {
        String[] args = arguments.split("\\s+");
        if (args.length != 2) {
            System.out.println("使い方　/flyspeed <0～1000> <プレイヤー名>");
            return;
        }
        double percentage;
        try {
            percentage = Double.parseDouble(args[0]);
        } catch (NumberFormatException invalid) {
            System.out.println("飛行速度は数値（パーセント）で指定してください。");
            return;
        }
        if (!Double.isFinite(percentage) || percentage < 0 || percentage > MAX_FLY_PERCENTAGE) {
            System.out.printf("飛行速度は 0%%～%d%% の範囲で指定してください。%n", MAX_FLY_PERCENTAGE);
            return;
        }
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> changeFlySpeed(args[1], percentage));
    }

    /**
     * 対象の飛行能力は維持し、クライアントへ送る飛行速度だけを変更します。
     *
     * @param name 完全一致で解決するプレイヤー名
     * @param percentage バニラ標準速度に対する割合
     */
    private synchronized void changeFlySpeed(String name, double percentage) {
        if (closed) return;
        Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUsername(name);
        if (player == null || !player.isOnline()) {
            System.out.println("オンラインのプレイヤーが見つかりません　" + name);
            return;
        }
        player.setFlyingSpeed((float) (percentage / 100 * DEFAULT_FLY_SPEED));
        String formatted = BigDecimal.valueOf(percentage).stripTrailingZeros().toPlainString();
        System.out.printf("%s の飛行速度を %s%% に設定しました。%n", player.getUsername(), formatted);
    }

    /**
     * 表示時間と本文を検証し、告知の表示を予約します。
     *
     * @param arguments 表示する秒数と告知本文
     */
    private void requestAnnouncement(String arguments) {
        if ("clear".equalsIgnoreCase(arguments)) {
            MinecraftServer.getSchedulerManager().scheduleNextTick(this::clearAnnouncementFromConsole);
            return;
        }
        String[] args = arguments.split("\\s+", 2);
        if (args.length != 2 || args[1].isBlank()) {
            System.out.println("使い方　/adminmessage <秒数> <メッセージ> または /adminmessage clear");
            return;
        }
        int seconds;
        try {
            seconds = Integer.parseInt(args[0]);
        } catch (NumberFormatException invalid) {
            System.out.println("表示時間は整数の秒数で指定してください。");
            return;
        }
        if (seconds < 1 || seconds > MAX_ANNOUNCEMENT_SECONDS) {
            System.out.printf("表示時間は 1～%d 秒の範囲で指定してください。%n", MAX_ANNOUNCEMENT_SECONDS);
            return;
        }
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> showAnnouncement(args[1], seconds));
    }

    /**
     * 黄色の BossBar を現在の全参加者へ配信し、既存の告知を置き換えます。
     *
     * @param message 装飾コードと改行指定を含む告知本文
     * @param seconds 表示する秒数
     */
    private synchronized void showAnnouncement(String message, int seconds) {
        if (closed) return;
        clearAnnouncement();
        BossBar next = BossBar.bossBar(
                LegacyComponentSerializer.legacyAmpersand()
                        .deserialize(message.replace('§', '&').replace("\\n", "\n")),
                1.0f,
                BossBar.Color.YELLOW,
                BossBar.Overlay.PROGRESS);
        announcement = next;
        announcementTicks = seconds * TICKS_PER_SECOND;
        remainingTicks = announcementTicks;
        MinecraftServer.getBossBarManager()
                .addBossBar(MinecraftServer.getConnectionManager().getOnlinePlayers(), next);
        announcementUpdate = MinecraftServer.getSchedulerManager()
                .buildTask(() -> tickAnnouncement(next))
                .delay(TaskSchedule.tick(TICKS_PER_SECOND))
                .repeat(TaskSchedule.tick(TICKS_PER_SECOND))
                .schedule();
        System.out.printf("管理者メッセージを %d 秒間表示します。%n", seconds);
    }

    /**
     * 表示中の告知の残り時間を更新し、満了したときに解除します。
     *
     * @param expected このタスクが担当する BossBar
     */
    private synchronized void tickAnnouncement(BossBar expected) {
        if (expected != announcement) return;
        remainingTicks -= TICKS_PER_SECOND;
        if (remainingTicks <= 0) clearAnnouncement();
        else expected.progress((float) remainingTicks / announcementTicks);
    }

    /** コンソールから現在の告知を解除します。 */
    private synchronized void clearAnnouncementFromConsole() {
        if (closed) return;
        if (announcement == null) {
            System.out.println("表示中の管理者メッセージはありません。");
            return;
        }
        clearAnnouncement();
        System.out.println("管理者メッセージを解除しました。");
    }

    /**
     * 初回スポーン時に、その時点で表示中の告知と残り時間を送ります。
     *
     * @param event プレイヤーのスポーン
     */
    private synchronized void onSpawn(PlayerSpawnEvent event) {
        if (!closed && event.isFirstSpawn() && announcement != null) {
            event.getPlayer().showBossBar(announcement);
        }
    }

    /** ロック内で現在のタイマーを停止し、告知を全員から取り除きます。 */
    private void clearAnnouncement() {
        if (announcementUpdate != null) {
            announcementUpdate.cancel();
            announcementUpdate = null;
        }
        if (announcement != null) {
            MinecraftServer.getBossBarManager().destroyBossBar(announcement);
            announcement = null;
        }
    }

    /** 終了時に告知と参加イベントを解除し、予約済みの操作を無効にします。 */
    @Override
    public void close() {
        synchronized (this) {
            if (closed) return;
            closed = true;
            clearAnnouncement();
        }
        MinecraftServer.getGlobalEventHandler().removeListener(joins);
    }
}
