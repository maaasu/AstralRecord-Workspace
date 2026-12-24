package dev.astralrecord.server.core;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.infrastructure.api.ApiConnectionStatus;
import dev.astralrecord.server.infrastructure.api.ApiFailureReporter;
import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;
import static net.minestom.server.command.builder.arguments.ArgumentType.StringArray;
import static net.minestom.server.command.builder.arguments.ArgumentType.Word;

import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.ConsoleSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.CommandExecutor;
import net.minestom.server.command.builder.arguments.Argument;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;
import net.minestom.server.event.EventListener;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;
import dev.astralrecord.server.shared.command.AdminCommandAccess;

/** 管理者とコンソールの運用コマンドです。 */
public final class OperationalCommands implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(OperationalCommands.class.getName());
    private static final double DEFAULT_FLY_SPEED = 0.05;
    private static final int MAX_FLY_PERCENTAGE = 1_000;
    private static final int MAX_ANNOUNCEMENT_SECONDS = 86_400;
    private static final int TICKS_PER_SECOND = 20;

    @FunctionalInterface
    public interface AnnouncementObserver {
        void onAnnouncement(Player senderOrNull, String message, int seconds);
    }

    private final MasterData masters;
    private final ScheduledExecutorService masterUpdates;
    private final Supplier<String> masterStatus;
    private final AtomicBoolean masterRefreshActive = new AtomicBoolean();
    private final ApiFailureReporter masterUpdateFailureLog = new ApiFailureReporter(
            LOG, "マスター更新", "OperationalCommands#refreshMasters", "直前の版を継続使用し、復旧するまで再試行を継続します");
    private final EventListener<PlayerSpawnEvent> joins;
    private volatile AnnouncementObserver announcementObserver;
    private volatile BiConsumer<Player, Float> flySpeedObserver;
    private volatile Runnable masterRefreshObserver;
    private volatile AdminCommandAccess registeredAccess;
    private volatile boolean closed;

    // プレイヤーの参加、サーバー tick、コンソールからの停止で共有します。
    private BossBar announcement;
    private Task announcementUpdate;
    private int announcementTicks;
    private int remainingTicks;

    /**
     * 運用コマンドの処理をまとめ、稼働中の告知を途中参加者へ配信します。
     *
     * @param masters 初回公開済みのマスターデータ
     * @param masterUpdates 定期更新と共用するワーカー
     * @param masterStatus 公開中のマスター版と件数を表示する処理
     */
    public OperationalCommands(
            MasterData masters,
            ScheduledExecutorService masterUpdates,
            Supplier<String> masterStatus) {
        this.masters = masters;
        this.masterUpdates = masterUpdates;
        this.masterStatus = masterStatus;
        joins = EventListener.of(PlayerSpawnEvent.class, this::onSpawn);
        MinecraftServer.getGlobalEventHandler().addListener(joins);
    }

    public void announcementObserver(AnnouncementObserver observer) {
        this.announcementObserver = observer;
    }

    public void flySpeedObserver(BiConsumer<Player, Float> observer) {
        this.flySpeedObserver = observer;
    }

    public void masterRefreshObserver(Runnable observer) {
        this.masterRefreshObserver = observer;
    }

    public void register(AdminCommandAccess access, MessageCatalog messages) {
        this.registeredAccess = access;
        var reload = new Command("masterdata");
        configure(reload, access, messages, false, this::requestMasterReload, Literal("reload"));
        var flySpeed = new Command("flyspeed");
        configure(flySpeed, access, messages, true, this::requestFlySpeed, Word("percentage"), Word("player"));
        var announce = new Command("adminmessage", "adminmsg");
        var duration = Word("seconds_or_clear");
        duration.setSuggestionCallback((sender, context, suggestion) -> {
            if (!(sender instanceof ConsoleSender)
                    && (!(sender instanceof Player player) || !access.maySuggest(player))) return;
            String input = suggestion.getInput();
            String prefix = input.substring(input.lastIndexOf(' ') + 1).replace("\0", "").toLowerCase(Locale.ROOT);
            if (input.endsWith("\0")) suggestion.setLength(0);
            if ("clear".startsWith(prefix)) suggestion.addEntry(new SuggestionEntry("clear"));
        });
        configure(announce, access, messages, false, this::requestAnnouncement, duration, StringArray("message"));
        MinecraftServer.getCommandManager().register(reload, flySpeed, announce);
    }

    private static void configure(Command command, AdminCommandAccess access, MessageCatalog messages,
            boolean allowBuilder, BiConsumer<Caller, String> request, Argument<?>... syntax) {
        command.setCondition(allowBuilder ? access.conditionBuilder(true) : access.condition(true));
        CommandExecutor execute = (sender, context) -> {
            String[] input = context.getInput().strip().split("\\s+", 2);
            String arguments = input.length == 2 ? input[1] : "";
            if (sender instanceof Player player) {
                if (allowBuilder) {
                    access.runBuilder(player, session -> request.accept(new Caller(player, session.language, messages), arguments));
                } else {
                    access.run(player, session -> request.accept(new Caller(player, session.language, messages), arguments));
                }
            } else if (sender instanceof ConsoleSender console) {
                MinecraftServer.getSchedulerManager().scheduleNextTick(
                        () -> request.accept(new Caller(console, "ja", messages), arguments));
            }
        };
        command.setDefaultExecutor(execute);
        for (int count = 1; count <= syntax.length; count++) {
            command.addSyntax(execute, Arrays.copyOf(syntax, count));
        }
    }

    /** 成功版が変わった場合だけ、既存の定期更新ワーカーでマスターを再読込します。 */
    public void refreshMastersIfChanged() {
        if (!closed && masterRefreshActive.compareAndSet(false, true)) refreshMasters(null);
    }

    /**
     * 明示更新を定期更新と同じワーカーへ一件だけ登録します。
     *
     * @param caller 結果の送信先
     * @param arguments サブコマンドの入力
     */
    private void requestMasterReload(Caller caller, String arguments) {
        if (closed) return;
        if (!"reload".equalsIgnoreCase(arguments)) {
            caller.send("operations_master_usage");
            return;
        }
        if (!masterRefreshActive.compareAndSet(false, true)) {
            caller.send("operations_master_pending");
            return;
        }
        try {
            masterUpdates.execute(ApiConnectionStatus.forSender(caller.sender(), () -> refreshMasters(caller)));
        } catch (RejectedExecutionException stopped) {
            if (!closed) ServerExceptions.report("OperationalCommands#requestMasterReload", stopped);
            masterRefreshActive.set(false);
            caller.send("operations_master_start_failed");
        }
    }

    /**
     * マスターを検証して更新し、取得に失敗した場合は既存の公開版を使い続けます。
     *
     * @param caller 明示的な再読込の送信先。定期更新の場合は null
     */
    private void refreshMasters(Caller caller) {
        try {
            if (closed) return;
            if (caller != null) {
                caller.send("operations_master_started");
                masters.refresh(stage -> {
                    if (!closed) caller.send("operations_master_progress",
                            Component.text(stage.percent()), Component.text(stage.description()));
                });
                masterUpdateFailureLog.recordSuccess();
                if (!closed) {
                    notifyMasterRefreshed();
                    caller.send("operations_master_finished", Component.text(masterStatus.get()));
                }
            } else {
                boolean changed = masters.refreshIfChanged();
                masterUpdateFailureLog.recordSuccess();
                if (changed && !closed) {
                    System.out.println(masterStatus.get());
                    notifyMasterRefreshed();
                }
            }
        } catch (Exception failed) {
            if (!closed) {
                if (caller != null) {
                    caller.send("operations_master_failed");
                    masterUpdateFailureLog.reportOnce(failed);
                } else {
                    masterUpdateFailureLog.recordFailure(failed);
                }
            }
        } finally {
            masterRefreshActive.set(false);
        }
    }

    private void notifyMasterRefreshed() {
        var observer = masterRefreshObserver;
        if (observer == null) return;
        try {
            observer.run();
        } catch (RuntimeException failure) {
            ServerExceptions.report("OperationalCommands#notifyMasterRefreshed", failure);
        }
    }

    /**
     * 指定された速度と対象名を検証し、対象の速度を変更します。
     *
     * @param caller 操作元と結果の送信先
     * @param arguments バニラ標準速度を100とする割合とオンラインプレイヤー名
     */
    private void requestFlySpeed(Caller caller, String arguments) {
        if (closed) return;
        String[] args = arguments.split("\\s+");
        if (arguments.isEmpty() || args.length > 2) {
            caller.send("operations_fly_usage");
            return;
        }
        if (args.length == 1 && !(caller.sender() instanceof Player)) {
            caller.send("P_5305");
            return;
        }
        double percentage;
        try {
            percentage = Double.parseDouble(args[0]);
        } catch (NumberFormatException invalid) {
            caller.send("operations_fly_number");
            return;
        }
        if (!Double.isFinite(percentage) || percentage < 0 || percentage > MAX_FLY_PERCENTAGE) {
            caller.send("operations_fly_range", Component.text(MAX_FLY_PERCENTAGE));
            return;
        }
        if (args.length == 2 && caller.sender() instanceof Player self
                && registeredAccess != null && !registeredAccess.maySuggest(self)) {
            caller.send("P_5061");
            return;
        }
        changeFlySpeed(caller, args.length == 2 ? args[1] : null, percentage);
    }

    /**
     * 対象の飛行能力は維持し、クライアントへ送る飛行速度だけを変更します。
     *
     * @param caller 操作元と結果の送信先
     * @param name 完全一致で解決するプレイヤー名。本人の場合は null
     * @param percentage バニラ標準速度に対する割合
     */
    private synchronized void changeFlySpeed(Caller caller, String name, double percentage) {
        if (closed) return;
        Player player = name == null ? (Player) caller.sender()
                : MinecraftServer.getConnectionManager().getOnlinePlayerByUsername(name);
        if (player == null || !player.isOnline()) {
            if (name != null) caller.send("operations_fly_target_missing", Component.text(name));
            return;
        }
        float speed = (float) (percentage / 100 * DEFAULT_FLY_SPEED);
        player.setFlyingSpeed(speed);
        var observer = flySpeedObserver;
        if (observer != null) observer.accept(player, speed);
        String formatted = BigDecimal.valueOf(percentage).stripTrailingZeros().toPlainString();
        caller.send("operations_fly_set", Component.text(player.getUsername()), Component.text(formatted));
    }

    /**
     * 表示時間と本文を検証し、告知を表示します。
     *
     * @param caller 結果の送信先
     * @param arguments 表示する秒数と告知本文
     */
    private void requestAnnouncement(Caller caller, String arguments) {
        if (closed) return;
        if ("clear".equalsIgnoreCase(arguments)) {
            clearAnnouncement(caller);
            return;
        }
        String[] args = arguments.split("\\s+", 2);
        if (args.length != 2 || args[1].isBlank()) {
            caller.send("operations_announcement_usage");
            return;
        }
        int seconds;
        try {
            seconds = Integer.parseInt(args[0]);
        } catch (NumberFormatException invalid) {
            caller.send("operations_announcement_number");
            return;
        }
        if (seconds < 1 || seconds > MAX_ANNOUNCEMENT_SECONDS) {
            caller.send("operations_announcement_range", Component.text(MAX_ANNOUNCEMENT_SECONDS));
            return;
        }
        showAnnouncement(caller, args[1], seconds);
    }

    /**
     * 黄色の BossBar を現在の全参加者へ配信し、既存の告知を置き換えます。
     *
     * @param caller 結果の送信先
     * @param message 装飾コードと改行指定を含む告知本文
     * @param seconds 表示する秒数
     */
    private synchronized void showAnnouncement(Caller caller, String message, int seconds) {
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
        caller.send("operations_announcement_shown", Component.text(seconds));
        var observer = this.announcementObserver;
        if (observer != null) {
            observer.onAnnouncement(caller.sender() instanceof Player p ? p : null, message, seconds);
        }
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

    /** コマンド受付後、現在の告知を解除します。 */
    private synchronized void clearAnnouncement(Caller caller) {
        if (closed) return;
        if (announcement == null) {
            caller.send("operations_announcement_empty");
            return;
        }
        clearAnnouncement();
        caller.send("operations_announcement_cleared");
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

    private record Caller(CommandSender sender, String language, MessageCatalog messages) {
        public void send(String key, Component... values) {
            messages.sendSystem(sender, language, key, values);
        }
    }
}
