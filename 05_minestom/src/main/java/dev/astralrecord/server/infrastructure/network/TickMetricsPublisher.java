package dev.astralrecord.server.infrastructure.network;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import net.minestom.server.MinecraftServer;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.server.ServerTickMonitorEvent;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.timer.TaskSchedule;

/** 直近のティック処理時間を平均し、Tab 欄を管理する Velocity に送る。 */
public final class TickMetricsPublisher {
    private static final String CHANNEL = "astralrecord:network";
    private static final int INITIAL_DELAY_TICKS = 20;
    private static final int PERIOD_TICKS = 100;

    private int samples;
    private double averageMs;
    private volatile double latestMspt = Double.NaN;

    public void register() {
        var events = MinecraftServer.getGlobalEventHandler();
        var listener = EventNode.all("dev2-tick-metrics");
        // 監視イベントと送信タスクはいずれもサーバーのティックスレッドで実行される。
        listener.addListener(ServerTickMonitorEvent.class,
                event -> recordTick(event.getTickMonitor().getTickTime()));
        events.addChild(listener);
        var scheduler = MinecraftServer.getSchedulerManager();
        var task = scheduler.scheduleTask(this::publish,
                TaskSchedule.tick(INITIAL_DELAY_TICKS), TaskSchedule.tick(PERIOD_TICKS));
        scheduler.buildShutdownTask(() -> {
            task.cancel();
            events.removeChild(listener);
        });
    }

    /** 画面表示は Velocity への送信と同じ集計値を読む。最初の集計までは NaN。 */
    public double latestMspt() {
        return latestMspt;
    }

    void recordTick(double tickTimeMs) {
        if (!Double.isFinite(tickTimeMs) || tickTimeMs < 0.0) return;
        averageMs += (tickTimeMs - averageMs) / ++samples;
    }

    double takeAverage() {
        if (samples == 0) return Double.NaN;
        double result = averageMs;
        latestMspt = result;
        samples = 0;
        averageMs = 0.0;
        return result;
    }

    private void publish() {
        double mspt = takeAverage();
        if (Double.isNaN(mspt)) return;
        for (var player : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
            var connection = player.getPlayerConnection();
            if (player.isOnline() && connection.getServerState() == ConnectionState.PLAY
                    && connection.getClientState() == ConnectionState.PLAY) {
                player.sendPluginMessage(CHANNEL, encode(mspt));
                return;
            }
        }
    }

    static byte[] encode(double mspt) {
        var bytes = new ByteArrayOutputStream();
        try (var data = new DataOutputStream(bytes)) {
            data.writeUTF("server_metrics");
            data.writeDouble(mspt);
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
        return bytes.toByteArray();
    }
}
