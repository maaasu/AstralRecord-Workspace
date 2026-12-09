package dev.astralrecord.server.feature.player;

import dev.astralrecord.server.shared.hud.TitleYield;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.LongSupplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.timer.TaskSchedule;

/** 前後左右の入力を伴う移動を活動として記録する。 */
public final class FieldAfk {
    private static final long AFK_TIMEOUT_MS = TimeUnit.MINUTES.toMillis(5);

    private static final Title.Times NOTICE_TIMES =
            Title.Times.times(Duration.ofMillis(100), Duration.ofSeconds(2), Duration.ofMillis(250));

    private record Activity(Instance world, Pos anchor, long lastActive, boolean noticeSent) {}

    private final ConcurrentHashMap<Player, Activity> states = new ConcurrentHashMap<>();
    private final LongSupplier clock;

    public FieldAfk(LongSupplier clock) {
        this.clock = clock;
    }

    public void spawn(Player player, boolean firstSpawn) {
        var world = player.getInstance();
        // 参加時だけ活動扱いにする。ワールド移動は Paper と同じく基準位置の更新だけ。
        states.compute(player, (ignored, old) -> firstSpawn || old == null
                ? new Activity(world, player.getPosition(), clock.getAsLong(), false)
                : new Activity(world, player.getPosition(), old.lastActive(), old.noticeSent()));
    }

    public void disconnect(Player player) {
        states.remove(player);
    }

    public void move(Player player, Pos position, boolean teleport) {
        var world = player.getInstance();
        var input = player.inputs();
        boolean directional = input.forward() || input.backward() || input.left() || input.right();
        states.computeIfPresent(player, (ignored, old) -> {
            if (teleport || !directional || old.world() != world) return new Activity(world, position, old.lastActive(), old.noticeSent());
            return old.anchor().distanceSquared(position) >= 1d
                    ? new Activity(world, position, clock.getAsLong(), false) : old;
        });
    }

    public void registerNotices(Function<Player, String> readyLanguage, MessageCatalog messages) {
        var scheduler = MinecraftServer.getSchedulerManager();
        var task = scheduler.scheduleTask(() -> {
            for (var player : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
                var connection = player.getPlayerConnection();
                if (connection.getClientState() != ConnectionState.PLAY
                        || connection.getServerState() != ConnectionState.PLAY) continue;
                showNotice(player, readyLanguage.apply(player), messages);
            }
        }, TaskSchedule.tick(20), TaskSchedule.tick(20));
        scheduler.buildShutdownTask(task::cancel);
    }

    public void showNotice(Player player, String language, MessageCatalog messages) {
        if (language == null) return;
        var state = states.get(player);
        if (state == null || state.noticeSent() || !inactive(state)) return;
        var displayed = new Activity(state.world(), state.anchor(), state.lastActive(), true);
        if (states.replace(player, state, displayed) && isAfk(player)) {
            // 短く表示して自然に消す。移動時に挑戦や死亡のタイトルまで消さない。
            TitleYield.before(player, NOTICE_TIMES);
            player.showTitle(Title.title(messages.component(language, "P_7120"), Component.empty(), NOTICE_TIMES));
        }
    }

    public boolean isAfk(Player player) {
        var state = states.get(player);
        return state != null && inactive(state);
    }

    private boolean inactive(Activity state) {
        return clock.getAsLong() - state.lastActive() >= AFK_TIMEOUT_MS;
    }
}
