package dev.astralrecord.server.feature.world.stellaseed;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import net.minestom.server.entity.Player;

/**
 * ステラシード初回生成・読み込み中の進捗 BossBar と Title 演出を管理する補助クラス。
 */
final class StellaLoadingOverlay {
    static final class Session {
        final Player player;
        final UUID ownerUserId;
        final String ownerName;
        final boolean firstCreation;
        final BossBar bossBar;
        volatile StellaUserWorld world;
        int frame;

        Session(Player player, UUID ownerUserId, String ownerName, boolean firstCreation, BossBar bossBar) {
            this.player = player;
            this.ownerUserId = ownerUserId;
            this.ownerName = ownerName;
            this.firstCreation = firstCreation;
            this.bossBar = bossBar;
        }
    }

    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();

    boolean isLoading(UUID playerId) {
        return playerId != null && sessions.containsKey(playerId);
    }

    Session get(UUID playerId) {
        return playerId == null ? null : sessions.get(playerId);
    }

    Session start(Player player, UUID ownerUserId, String ownerName, boolean firstCreation) {
        Session previous = sessions.get(player.getUuid());
        if (previous != null) {
            finish(player, previous, false);
        }
        BossBar bar = BossBar.bossBar(
                loadingBarTitle(ownerName, firstCreation, "準備中...", 5, 0, 0),
                0.05f,
                BossBar.Color.BLUE,
                BossBar.Overlay.NOTCHED_10);
        Session loading = new Session(player, ownerUserId, ownerName, firstCreation, bar);
        sessions.put(player.getUuid(), loading);
        player.showBossBar(bar);
        renderLoadingFrame(loading);
        player.playSound(Sound.sound(Key.key("minecraft:block.amethyst_cluster.hit"),
                Sound.Source.PLAYER, 0.65f, 1.3f), Sound.Emitter.self());
        return loading;
    }

    void tick(Function<UUID, StellaUserWorld> activeWorldLookup) {
        if (sessions.isEmpty()) return;
        for (Session loading : List.copyOf(sessions.values())) {
            if (!loading.player.isOnline()) {
                finish(loading.player, loading, false);
                continue;
            }
            if (loading.world == null) {
                StellaUserWorld active = activeWorldLookup.apply(loading.ownerUserId);
                if (active != null && !active.disposed) {
                    loading.world = active;
                }
            }
            loading.frame++;
            renderLoadingFrame(loading);
        }
    }

    void finish(Player player, Session expected, boolean succeeded) {
        if (player == null || expected == null) return;
        if (!sessions.remove(player.getUuid(), expected)) return;
        if (!player.isOnline()) return;
        player.hideBossBar(expected.bossBar);
        if (succeeded) {
            player.showTitle(arrivalTitle(expected.ownerName));
        } else {
            player.clearTitle();
        }
    }

    void finishPlayer(Player player) {
        if (player == null) return;
        Session active = sessions.get(player.getUuid());
        if (active != null) {
            finish(player, active, false);
        }
    }

    boolean cancelOwner(UUID ownerUserId, Consumer<Player> onCancelledPlayer) {
        boolean matched = false;
        for (Session loading : List.copyOf(sessions.values())) {
            if (ownerUserId.equals(loading.ownerUserId)) {
                matched = true;
                finish(loading.player, loading, false);
                if (onCancelledPlayer != null) {
                    onCancelledPlayer.accept(loading.player);
                }
            }
        }
        return matched;
    }

    void closeAll() {
        for (Session loading : List.copyOf(sessions.values())) {
            finish(loading.player, loading, false);
        }
        sessions.clear();
    }

    static Title arrivalTitle(String ownerName) {
        return Title.title(
                Component.text("ステラシード", NamedTextColor.AQUA, TextDecoration.BOLD),
                Component.text(ownerName + " のステラシードへ移動しました", NamedTextColor.GRAY),
                Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(900), Duration.ofMillis(400)));
    }

    private static void renderLoadingFrame(Session loading) {
        StellaUserWorld world = loading.world;
        int percent = world == null ? Math.min(20, 5 + loading.frame * 2) : world.progressPercent;
        int doneChunks = world == null ? 0 : world.completedChunks.get();
        int totalChunks = world == null ? 0 : world.totalInitialChunks.get();
        String phase = world == null ? "準備中..." : world.phaseLabel;

        loading.bossBar.progress(Math.max(0.02f, Math.min(1.0f, percent / 100.0f)));
        loading.bossBar.name(loadingBarTitle(loading.ownerName, loading.firstCreation, phase, percent, doneChunks, totalChunks));

        String heading = loading.firstCreation ? "ステラシード初回生成中" : "ステラシード読み込み中";
        Component titleText = Component.text(heading, NamedTextColor.AQUA, TextDecoration.BOLD);
        Component subtitleText = progressBarComponent(percent)
                .append(Component.text(" " + percent + "%  ", NamedTextColor.WHITE, TextDecoration.BOLD))
                .append(Component.text(phase, NamedTextColor.GRAY));
        loading.player.showTitle(Title.title(titleText, subtitleText,
                Title.Times.times(Duration.ZERO, Duration.ofMillis(1200), Duration.ofMillis(250))));
    }

    private static Component loadingBarTitle(
            String ownerName, boolean firstCreation, String phase, int percent, int doneChunks, int totalChunks) {
        String label = firstCreation ? "初回生成" : "読込中";
        String chunkSuffix = doneChunks > 0 && totalChunks > 0
                ? " [" + Math.min(doneChunks, totalChunks) + "/" + totalChunks + "]"
                : "";
        return Component.text("ステラシード (" + ownerName + ") " + label + " " + percent + "% - " + phase + chunkSuffix,
                NamedTextColor.AQUA);
    }

    private static Component progressBarComponent(int percent) {
        int totalSegments = 16;
        int filled = Math.max(0, Math.min(totalSegments, (percent * totalSegments) / 100));
        return Component.text("█".repeat(filled), NamedTextColor.AQUA)
                .append(Component.text("░".repeat(totalSegments - filled), NamedTextColor.DARK_GRAY));
    }
}
