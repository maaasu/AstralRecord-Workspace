package dev.astralrecord.server.feature.quest.record;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.world.textdisplay.DisplayPlacements;
import dev.astralrecord.server.infrastructure.api.ApiFailureReporter;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.instance.Instance;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

/** ランキングは共有 API で一括取得し、成功した世代を保持して配置済みの表示を更新する。 */
public final class ServerRecords implements AutoCloseable {
    @FunctionalInterface
    public interface RecordsReader {
        JsonObject read(int limit) throws IOException;
    }

    public enum Type {
        LEVEL("level", "P_7830"),
        GOLD("gold", "P_7831"),
        PLAY_TIME("play_time", "P_7832"),
        DUNGEON_CLEARS("dungeon_clears", "P_7833"),
        BOSS_DEFEATS("boss_defeats", "P_7834"),
        MOB_DEFEATS("mob_defeats", "P_7835"),
        DUNGEON_TYPES("dungeon_types", "P_7836"),
        QUEST_TYPES("quest_types", "P_7837");

        private final String id;
        private final String label;

        Type(String id, String label) {
            this.id = id;
            this.label = label;
        }

        public String id() {
            return id;
        }

        public String label() {
            return label;
        }

        public static Type parse(String id) {
            for (Type type : values()) {
                if (type.id.equalsIgnoreCase(id)) return type;
            }
            return null;
        }
    }

    record Entry(int rank, String playerName, long value) {}
    record Snapshot(Instant generatedAt, Map<Type, List<Entry>> rankings) {}
    private record View(Snapshot snapshot, boolean failed) {}

    private static final System.Logger LOG = System.getLogger(ServerRecords.class.getName());
    private static final DateTimeFormatter UPDATED_AT = DateTimeFormatter.ofPattern("MM/dd HH:mm:ss")
            .withZone(ZoneId.of("Asia/Tokyo"));
    private final ApiFailureReporter failureLog =
            new ApiFailureReporter(LOG, "サーバーランキングの更新", "ServerRecords#refresh");
    private final DisplayPlacements placements;
    private final RecordsReader reader;
    private final MessageCatalog messages;
    private final int interval;
    private final int limit;
    private final ExecutorService requests =
            Executors.newSingleThreadExecutor(Thread.ofVirtual().name("astral-server-records").factory());
    private volatile View view = new View(null, false);
    private Task task;
    private boolean pending;
    private boolean closed;

    public ServerRecords(
            Function<String, Instance> resolveInstance, RecordsReader reader,
            MessageCatalog messages, int interval, int limit) throws IOException {
        this.reader = reader;
        this.messages = messages.withPackagedJapaneseFallback();
        this.interval = interval;
        this.limit = limit;
        this.placements = new DisplayPlacements(resolveInstance, true, value -> Type.parse(value) != null,
                placement -> render(Type.parse(placement.value())));
    }

    public DisplayPlacements placements() {
        return placements;
    }

    public void start() {
        task = MinecraftServer.getSchedulerManager().buildTask(this::scheduledRefresh)
                .delay(TaskSchedule.tick(1)).repeat(TaskSchedule.seconds(interval)).schedule();
    }

    private void scheduledRefresh() {
        if (view.snapshot() != null && MinecraftServer.process() != null) {
            var connections = MinecraftServer.getConnectionManager();
            if (connections != null && connections.getOnlinePlayers().isEmpty()) return;
        }
        refresh();
    }

    public synchronized void refresh() {
        if (closed || pending || placements.list().isEmpty()) return;
        pending = true;
        requests.submit(() -> {
            try {
                Snapshot next = decode(reader.read(limit), limit);
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> publish(next, null));
            } catch (IOException | RuntimeException failure) {
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> publish(null, failure));
            }
        });
    }

    private synchronized void publish(Snapshot next, Throwable failure) {
        if (closed) return;
        pending = false;
        if (next == null) {
            failureLog.recordFailure(failure);
        } else {
            failureLog.recordSuccess();
        }
        view = next == null ? new View(view.snapshot(), true) : new View(next, false);
        placements.showLoaded();
        placements.refreshText();
    }

    @Override
    public synchronized void close() {
        closed = true;
        if (task != null) task.cancel();
        requests.shutdownNow();
        placements.close();
    }

    static Snapshot decode(JsonObject json, int limit) {
        var rankings = new EnumMap<Type, List<Entry>>(Type.class);
        for (var element : json.getAsJsonArray("rankings")) {
            var ranking = element.getAsJsonObject();
            Type type = Type.parse(ranking.get("type").getAsString());
            if (type == null) continue;
            if (rankings.containsKey(type) || !ranking.get("available").getAsBoolean()) {
                throw new IllegalArgumentException("ランキング種別の応答が無効です。");
            }
            var entries = new ArrayList<Entry>();
            for (var row : ranking.getAsJsonArray("entries")) {
                var entry = row.getAsJsonObject();
                int rank = entry.get("rank").getAsBigDecimal().intValueExact();
                long value = entry.get("value").getAsBigDecimal().longValueExact();
                if (rank != entries.size() + 1 || value < 0 || entries.size() >= limit) {
                    throw new IllegalArgumentException("順位または集計値が無効です。");
                }
                entries.add(new Entry(rank, entry.get("playerName").getAsString(), value));
            }
            rankings.put(type, List.copyOf(entries));
        }
        if (rankings.size() != Type.values().length) {
            throw new IllegalArgumentException("ランキングの集計種別が揃っていません。");
        }
        return new Snapshot(Instant.parse(json.get("generatedAt").getAsString()), Map.copyOf(rankings));
    }

    private Component render(Type type) {
        View current = view;
        Snapshot snapshot = current.snapshot();
        var lines = new ArrayList<Component>();
        lines.add(line("P_7820"));
        lines.add(line("P_7821", line(type.label())));
        lines.add(line("P_7822"));
        if (snapshot == null) {
            lines.add(line(current.failed() ? "P_7827" : "P_7826"));
        } else {
            var entries = snapshot.rankings().get(type);
            if (entries.isEmpty()) lines.add(line("P_7825"));
            for (Entry entry : entries) {
                String rowKey = switch (entry.rank()) {
                    case 1 -> "P_7840";
                    case 2 -> "P_7841";
                    case 3 -> "P_7842";
                    default -> "P_7823";
                };
                String name = entry.playerName().replaceAll("[&§\\r\\n]", "");
                if (name.codePointCount(0, name.length()) > 32) {
                    name = name.substring(0, name.offsetByCodePoints(0, 32));
                }
                lines.add(line(rowKey, Component.text(entry.rank()), Component.text(name), value(type, entry.value())));
            }
        }
        lines.add(line("P_7822"));
        if (snapshot != null) lines.add(line("P_7824", Component.text(UPDATED_AT.format(snapshot.generatedAt()))));
        lines.add(line("P_7828", Component.text(interval)));
        if (type == Type.PLAY_TIME) lines.add(line("P_7843"));
        if (snapshot != null && current.failed()) lines.add(line("P_7827"));
        return Component.join(net.kyori.adventure.text.JoinConfiguration.newlines(), lines);
    }

    private Component value(Type type, long value) {
        if (type == Type.PLAY_TIME) {
            return line("P_7844", Component.text(value / 3600L), Component.text((value / 60L) % 60L));
        }
        String key = switch (type) {
            case LEVEL -> "P_7845";
            case GOLD -> "P_7846";
            case DUNGEON_TYPES, QUEST_TYPES -> "P_7847";
            default -> "P_7848";
        };
        return line(key, Component.text(String.format(Locale.JAPAN, "%,d", value)));
    }

    private Component line(String key, Component... arguments) {
        return messages.component("ja", key, arguments);
    }
}
