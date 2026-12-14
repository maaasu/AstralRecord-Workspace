package dev.astralrecord.server.feature.world.buildticket;

import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.shared.command.AdminCommandAccess;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.timer.TaskSchedule;

/**
 * クリエイティブモードで退出したビルダー／管理者のモードと座標を永続化し、
 * 再参加時にクリエイティブモード＋退出座標へ自動復元する。
 * アドベンチャーモードで退出した場合は記録を削除し、初期スポーン＋アドベンチャー固定とする。
 */
public final class CreativeSessionPersistence {
    private record SavedState(String worldId, Pos pos) {}

    private final Path file;
    private final Worlds worlds;
    private final PlayerSessions sessions;
    private final AdminCommandAccess access;
    private final Map<UUID, SavedState> saved = new ConcurrentHashMap<>();

    private CreativeSessionPersistence(Path root, Worlds worlds, PlayerSessions sessions, AdminCommandAccess access) {
        this.file = root.resolve("data").resolve("creative-sessions.properties");
        this.worlds = worlds;
        this.sessions = sessions;
        this.access = access;
        load();
    }

    public static void register(Path root, Worlds worlds, PlayerSessions sessions, AdminCommandAccess access) {
        var persistence = new CreativeSessionPersistence(root, worlds, sessions, access);
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerDisconnectEvent.class, event -> persistence.onDisconnect(event.getPlayer()));
        events.addListener(PlayerSpawnEvent.class, event -> {
            if (event.isFirstSpawn()) {
                persistence.onFirstSpawn(event.getPlayer());
            }
        });
    }

    private void onDisconnect(Player player) {
        UUID uuid = player.getUuid();
        Instance inst = player.getInstance();
        String worldId = inst == null ? null : worlds.id(inst);
        if (player.getGameMode() == GameMode.CREATIVE && access.maySuggestBuilder(player) && worldId != null) {
            saved.put(uuid, new SavedState(worldId, player.getPosition()));
            saveAsync();
        } else if (saved.remove(uuid) != null) {
            saveAsync();
        }
    }

    private void onFirstSpawn(Player player) {
        SavedState state = saved.get(player.getUuid());
        if (state == null) return;
        AtomicInteger attempts = new AtomicInteger();
        MinecraftServer.getSchedulerManager().submitTask(() -> {
            if (!player.isOnline()) return TaskSchedule.stop();
            var session = sessions.get(player);
            if (session == null || session.joining) {
                return attempts.incrementAndGet() > 160 ? TaskSchedule.stop() : TaskSchedule.tick(2);
            }
            if (!access.maySuggestBuilder(player)) {
                saved.remove(player.getUuid());
                saveAsync();
                return TaskSchedule.stop();
            }
            player.setGameMode(GameMode.CREATIVE);
            player.setAllowFlying(true);
            Instance target = worlds.instance(state.worldId());
            if (target != null && target != player.getInstance()) {
                player.setInstance(target, state.pos());
            } else if (target != null) {
                player.teleport(state.pos());
            }
            return TaskSchedule.stop();
        });
    }

    private void load() {
        if (!Files.exists(file)) return;
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            props.load(in);
            for (String key : props.stringPropertyNames()) {
                try {
                    UUID uuid = UUID.fromString(key);
                    String[] parts = props.getProperty(key, "").split("\\|");
                    if (parts.length == 6) {
                        Pos pos = new Pos(
                                Double.parseDouble(parts[1]),
                                Double.parseDouble(parts[2]),
                                Double.parseDouble(parts[3]),
                                Float.parseFloat(parts[4]),
                                Float.parseFloat(parts[5]));
                        saved.put(uuid, new SavedState(parts[0], pos));
                    }
                } catch (RuntimeException ignored) {
                    // Skip malformed entry.
                }
            }
        } catch (IOException ignored) {
            // Non-fatal.
        }
    }

    private void saveAsync() {
        Properties props = new Properties();
        for (var e : saved.entrySet()) {
            Pos p = e.getValue().pos();
            props.setProperty(e.getKey().toString(),
                    e.getValue().worldId() + "|" + p.x() + "|" + p.y() + "|" + p.z() + "|" + p.yaw() + "|" + p.pitch());
        }
        Thread.startVirtualThread(() -> {
            synchronized (file) {
                try {
                    Files.createDirectories(file.getParent());
                    try (OutputStream out = Files.newOutputStream(file)) {
                        props.store(out, "Creative builder exit sessions");
                    }
                } catch (IOException ignored) {
                    // Non-fatal.
                }
            }
        });
    }
}
