package dev.astralrecord.dev2.feature.playersetting;

import static dev.astralrecord.dev2.feature.playersetting.PlayerSettingKey.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minestom.server.entity.Player;
import net.minestom.server.tag.Tag;

/** 接続の保存キューで全行の版を管理し、表示側には未確定のローカル変更も即座に公開する。 */
public final class PlayerSettings {
    public static final Tag<PlayerSettings> TAG = Tag.Transient("astralrecord.player_settings");
    private final UUID user;
    private final Map<String, Row> rows = new LinkedHashMap<>();
    private volatile Map<PlayerSettingKey, String> values;
    private long revision;
    private final EnumMap<PlayerSettingKey, String> queued = new EnumMap<>(PlayerSettingKey.class);
    private final EnumSet<PlayerSettingKey> insertOnly = EnumSet.noneOf(PlayerSettingKey.class);
    private Snapshot inFlight;

    public synchronized void edit(Map<PlayerSettingKey, String> changes) {
        var edit = expanded(changes);
        insertOnly.removeAll(edit.keySet());
        queued.putAll(edit);
        values = overlay(values, edit);
    }

    public synchronized void editIfAbsent(Map<PlayerSettingKey, String> changes) {
        var edit = expanded(changes);
        edit.keySet().removeIf(key -> explicit(key) != null);
        insertOnly.addAll(edit.keySet());
        queued.putAll(edit);
        values = overlay(values, edit);
    }

    private static Map<PlayerSettingKey, String> overlay(Map<PlayerSettingKey, String> base, Map<PlayerSettingKey, String> edits) {
        var result = new EnumMap<PlayerSettingKey, String>(PlayerSettingKey.class);
        result.putAll(base);
        result.putAll(edits);
        return Map.copyOf(result);
    }

    public synchronized boolean pending() { return inFlight != null || !queued.isEmpty(); }

    public synchronized boolean pending(PlayerSettingKey key) {
        return queued.containsKey(key) || inFlight != null && inFlight.changes().containsKey(key);
    }

    public synchronized boolean onlyLanguagePending() {
        return pending(LANGUAGE) && queued.keySet().stream().allMatch(key -> key == LANGUAGE)
                && (inFlight == null || inFlight.changes().keySet().stream().allMatch(key -> key == LANGUAGE));
    }

    public UUID user() { return user; }

    public synchronized UUID pendingAccount() { return inFlight == null ? null : inFlight.account(); }

    public synchronized Snapshot nextSnapshot(UUID account) {
        return nextSnapshot(account, false);
    }

    public synchronized Snapshot nextSnapshot(UUID account, boolean departed) {
        if (inFlight == null && !queued.isEmpty()) {
            inFlight = capture(account, queued, departed);
            queued.clear();
        }
        return inFlight;
    }

    public synchronized void rebase(PlayerSettings latest) {
        rebase(latest, false);
    }

    public synchronized void rebase(PlayerSettings latest, boolean departed) {
        var edits = new EnumMap<PlayerSettingKey, String>(PlayerSettingKey.class);
        if (inFlight != null) edits.putAll(inFlight.changes());
        edits.putAll(queued);
        // 初回移行は共有行が無いときだけ作る。競合後に行があれば取り下げる。
        insertOnly.removeIf(key -> {
            if (!latest.rows.containsKey(key.name())) return false;
            edits.remove(key);
            return true;
        });
        if (departed) {
            edits.keySet().removeIf(key -> {
                var before = rows.get(key.name());
                var remote = latest.rows.get(key.name());
                if (before == null && remote == null || before != null && remote != null
                        && JsonParser.parseString(before.json).equals(JsonParser.parseString(remote.json))) return false;
                System.err.println("退出後に変更された設定のため保留編集を破棄します " + user + " " + key);
                return true;
            });
        }
        rows.clear();
        rows.putAll(latest.rows);
        values = overlay(latest.values, edits);
        queued.clear();
        queued.putAll(edits);
        inFlight = null;
    }

    private record Row(UUID id, String key, String json, int version) {}

    public PlayerSettings(UUID user, JsonArray loaded) throws IOException {
        this.user = user;
        var parsed = new EnumMap<PlayerSettingKey, String>(PlayerSettingKey.class);
        var ids = new HashSet<UUID>();
        try {
            for (JsonElement entry : loaded) {
                var row = entry.getAsJsonObject();
                if (!user.equals(UUID.fromString(row.get("userId").getAsString())))
                    throw new IOException("設定行の所有者が一致しません");
                if (row.get("isDeleted").getAsBoolean()) continue;
                String name = row.get("settingKey").getAsString();
                var record = new Row(UUID.fromString(row.get("userSettingId").getAsString()), name,
                        row.get("settingValueJson").getAsString(), row.get("version").getAsInt());
                var key = PlayerSettingKey.find(name);
                String index = key == null ? name.toUpperCase(Locale.ROOT) : key.name();
                if (record.version < 1 || !ids.add(record.id)
                        || rows.putIfAbsent(index, record) != null)
                    throw new IOException("設定行の版または識別子が不正です");
                if (key != null) parsed.put(key, key.decode(record.json));
            }
        } catch (RuntimeException malformed) {
            throw new IOException("設定行を読み込めません", malformed);
        }
        if (parsed.containsKey(PERFORMANCE_INFO_DISPLAY)) {
            parsed.putIfAbsent(MSPT_DISPLAY, parsed.get(PERFORMANCE_INFO_DISPLAY));
            parsed.putIfAbsent(PING_DISPLAY, parsed.get(PERFORMANCE_INFO_DISPLAY));
        }
        values = Map.copyOf(parsed);
    }

    public static String value(Player player, PlayerSettingKey key) {
        var settings = player.getTag(TAG);
        return settings == null ? key.initial() : settings.value(key);
    }

    public static boolean enabled(Player player, PlayerSettingKey key) { return "ON".equals(value(player, key)); }
    public String value(PlayerSettingKey key) { return values.getOrDefault(key, key.initial()); }

    public synchronized String explicit(PlayerSettingKey key) {
        if (rows.containsKey(key.name()) || queued.containsKey(key)
                || (inFlight != null && inFlight.changes().containsKey(key))) return value(key);
        return null;
    }

    public record Snapshot(UUID account, UUID id, JsonObject section, Map<PlayerSettingKey, String> changes) {}

    public record Departure(Snapshot snapshot, Map<PlayerSettingKey, String> queued, JsonArray rows, long revision) {}

    public synchronized Departure departure(UUID account) {
        if (!pending()) return null;
        if (account != null) nextSnapshot(account, true);
        var baseline = new JsonArray();
        for (var row : rows.values()) {
            var entry = new JsonObject();
            entry.addProperty("userId", user.toString());
            entry.addProperty("isDeleted", false);
            entry.addProperty("userSettingId", row.id.toString());
            entry.addProperty("settingKey", row.key);
            entry.addProperty("settingValueJson", row.json);
            entry.addProperty("version", row.version);
            baseline.add(entry);
        }
        return new Departure(inFlight, Map.copyOf(queued), baseline, revision);
    }

    public static PlayerSettings restoreDeparture(UUID user, Departure state) throws IOException {
        var model = new PlayerSettings(user, state.rows());
        var snapshot = state.snapshot();
        if (snapshot != null) {
            var section = snapshot.section();
            if (snapshot.account() == null || snapshot.id() == null || snapshot.changes().isEmpty()
                    || !user.toString().equals(section.get("userId").getAsString())
                    || section.get("clientRevision").getAsLong() != state.revision()
                    || section.getAsJsonArray("settings").isEmpty())
                throw new IOException("設定の保留記録が不正です");
            model.inFlight = snapshot;
            model.values = overlay(model.values, snapshot.changes());
        }
        model.queued.putAll(state.queued());
        model.values = overlay(model.values, model.queued);
        model.revision = state.revision();
        if (!model.pending()) throw new IOException("設定の保留記録に変更がありません");
        return model;
    }

    private static EnumMap<PlayerSettingKey, String> expanded(Map<PlayerSettingKey, String> changes) {
        var dirty = new EnumMap<PlayerSettingKey, String>(PlayerSettingKey.class);
        dirty.putAll(changes);
        if (dirty.containsKey(PERFORMANCE_INFO_DISPLAY)) {
            dirty.put(MSPT_DISPLAY, dirty.get(PERFORMANCE_INFO_DISPLAY));
            dirty.put(PING_DISPLAY, dirty.get(PERFORMANCE_INFO_DISPLAY));
        }
        return dirty;
    }

    private Snapshot capture(UUID account, Map<PlayerSettingKey, String> dirty, boolean departed) {
        var complete = new LinkedHashMap<>(rows);
        for (var key : PlayerSettingKey.values()) {
            Row old = rows.get(key.name());
            if (key == LANGUAGE && old == null && !dirty.containsKey(key)) continue;
            if (departed && !dirty.containsKey(key)) continue;
            String json = key.encode(dirty.getOrDefault(key, value(key)));
            complete.put(key.name(), old == null ? new Row(UUID.randomUUID(), key.name(), json, 0)
                    : new Row(old.id, old.key, json, old.version));
        }
        JsonArray settings = new JsonArray();
        for (var row : complete.values()) {
            JsonObject entry = new JsonObject();
            entry.addProperty("userSettingId", row.id.toString());
            entry.addProperty("settingKey", row.key);
            entry.addProperty("settingValueJson", row.json);
            if (row.version > 0) entry.addProperty("expectedVersion", row.version);
            settings.add(entry);
        }
        JsonObject section = new JsonObject();
        section.addProperty("userId", user.toString());
        section.addProperty("clientRevision", ++revision);
        section.add("settings", settings);
        return new Snapshot(account, UUID.randomUUID(), section, Map.copyOf(dirty));
    }

    public synchronized void acknowledge(Snapshot sent, JsonObject ack) throws IOException {
        var confirmed = new LinkedHashMap<String, Row>();
        try {
            var section = ack.getAsJsonObject("playerSettings");
            if (section.get("clientRevision").getAsLong() != sent.section.get("clientRevision").getAsLong())
                throw new IOException("設定の保存応答の版が一致しません");
            var byId = new LinkedHashMap<UUID, JsonObject>();
            for (var item : section.getAsJsonArray("settings")) {
                var row = item.getAsJsonObject();
                if (byId.put(UUID.fromString(row.get("userSettingId").getAsString()), row) != null)
                    throw new IOException("設定の保存応答に重複があります");
            }
            for (var item : sent.section.getAsJsonArray("settings")) {
                var row = item.getAsJsonObject();
                var id = UUID.fromString(row.get("userSettingId").getAsString());
                var result = byId.remove(id);
                String key = row.get("settingKey").getAsString();
                int version = 1 + (row.has("expectedVersion") ? row.get("expectedVersion").getAsInt() : 0);
                if (result == null || !key.equals(result.get("settingKey").getAsString())
                        || version != result.get("version").getAsInt()) throw new IOException("設定の保存結果が一致しません");
                var known = PlayerSettingKey.find(key);
                confirmed.put(known == null ? key.toUpperCase(Locale.ROOT) : known.name(), new Row(id, key, row.get("settingValueJson").getAsString(), version));
            }
            if (!byId.isEmpty()) throw new IOException("設定の保存応答に未要求の行があります");
        } catch (RuntimeException malformed) {
            throw new IOException("設定の保存応答が不正です", malformed);
        }
        rows.clear();
        rows.putAll(confirmed);
        insertOnly.removeAll(sent.changes().keySet());
        if (inFlight == sent) inFlight = null;
        else values = overlay(values, sent.changes());
    }
}
