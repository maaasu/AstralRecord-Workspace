package dev.astralrecord.server.feature.player.playerclass;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/** NPCの転職条件と、既存の職業経験値を温存する保存内容。 */
public final class ClassSelection {
    public record Progress(int level, long experience) {}
    public record Requirement(String classId, int level) {}
    public record Choice(String id, int slot, int playerLevel, boolean adminOnly, boolean commandOnly, List<Requirement> requirements) {
        public Choice { requirements = List.copyOf(requirements); }
        public boolean allowed(State state, boolean admin) {
            return !commandOnly && (!adminOnly || admin) && state.level >= playerLevel
                    && requirements.stream().allMatch(rule -> state.progress(rule.classId()).level() >= rule.level());
        }
    }
    public record State(int version, int level, int highest, long experience, String selected,
                        Map<String, Progress> classes) {
        public State { classes = Map.copyOf(classes); }
        public Progress progress(String id) { return classes.getOrDefault(id, new Progress(1, 0)); }
    }
    private static final Pattern LEGACY_COLOR = Pattern.compile("(?i)[&§](?:#[0-9a-f]{6}|[0-9a-fk-orx])");

    private ClassSelection() {}

    /** 旧版と同じくGUIスロットが明示された職業だけ表示し、壊れた解放条件は無視せず除外する。 */
    public static Choice choice(JsonObject master) {
        try {
            String id = id(master, "id");
            if (!(master.get("classGui") instanceof JsonObject gui)) return null;
            int slot = positiveInt(gui, "slot", -1, 0);
            if (slot < 0 || slot >= 54) return null;
            int minimum = positiveInt(master, "unlockLevel", 1, 1);
            var requirements = new ArrayList<Requirement>();
            var field = master.get("unlockClassLevel");
            if (field != null && !field.isJsonNull()) {
                for (var data : field.getAsJsonArray()) {
                    var row = data.getAsJsonObject();
                    requirements.add(new Requirement(id(row, "class"), positiveInt(row, "level", -1, 1)));
                }
            }
            if (requirements.stream().anyMatch(rule -> rule.level() < 1)) return null;
            return new Choice(id, slot, minimum, flag(master, "adminChangeOnly"), flag(master, "commandOnly"), requirements);
        } catch (RuntimeException invalid) {
            // マスター定義の項目欠落・書式不正時は選択肢から除外する。
            return null;
        }
    }

    public static State read(JsonObject account) {
        int version = positiveInt(account, "progressVersion", -1, 1);
        int level = positiveInt(account, "level", -1, 1);
        int highest = positiveInt(account, "highestLevel", level, 1);
        long exp = number(account, "totalExperience", 0);
        var selected = id(account, "classId");
        var saved = new HashMap<String, Progress>();
        if (account.get("classProgresses") instanceof JsonArray lines) {
            for (var raw : lines) {
                var row = raw.getAsJsonObject();
                if (saved.putIfAbsent(id(row, "classId"), progress(row, "level", "experience")) != null)
                    throw new IllegalArgumentException("duplicate class progress");
            }
        } else throw new IllegalArgumentException("class progresses missing");
        var current = progress(account, "classLevel", "classExperience");
        var secondary = saved.put(selected, current);
        if (version < 1 || level < 1 || highest < level || secondary != null && !secondary.equals(current))
            throw new IllegalArgumentException("inconsistent character progression");
        return new State(version, level, highest, exp, selected, saved);
    }

    public static JsonObject plan(UUID account, State state, Choice target, boolean admin) {
        if (state.selected().equals(target.id()) || !target.allowed(state, admin))
            throw new IllegalArgumentException("unavailable class");
        return plan(account, state, target.id(), false);
    }

    /** ADMIN コマンドだけが利用する。GUI専用の解放条件には依存しない。 */
    public static JsonObject adminPlan(UUID account, State state, JsonObject master) {
        String target = id(master, "id");
        if (state.selected().equals(target)) throw new IllegalArgumentException("already selected");
        return plan(account, state, target, true);
    }

    /** IDを優先。同名の候補が複数なら誤操作防止のためID指定を求める。 */
    public static String resolveAdminClass(Map<String, JsonObject> masters, String input) {
        String key = normalizeName(input);
        if (key.isEmpty()) return null;
        if (masters.containsKey(key)) return key;
        String found = null;
        for (var entry : masters.entrySet()) {
            var name = entry.getValue().get("name");
            if (name instanceof JsonPrimitive label && label.isString() && normalizeName(label.getAsString()).equals(key)) {
                if (found != null) return null;
                found = entry.getKey();
            }
        }
        return found;
    }

    private static String normalizeName(String input) {
        return LEGACY_COLOR.matcher(input).replaceAll("").strip().toLowerCase(Locale.ROOT);
    }

    private static JsonObject plan(UUID account, State state, String target, boolean preserveCurrent) {
        var classProgress = state.progress(target);
        var section = new JsonObject();
        section.addProperty("accountId", account.toString());
        section.addProperty("expectedProgressVersion", state.version());
        section.addProperty("clientRevision", (long) state.version() + 1);
        section.addProperty("level", state.level());
        section.addProperty("highestLevel", state.highest());
        section.addProperty("totalExperience", state.experience());
        section.addProperty("classId", target);
        section.addProperty("classLevel", classProgress.level());
        section.addProperty("classExperience", classProgress.experience());
        var entries = new JsonArray();
        // 旧データでは選択職の進行がアカウント直下にのみ保存され、APIが一覧を補完することがある。
        if (preserveCurrent) entries.add(progressRow(state.selected(), state.progress(state.selected())));
        if (!state.classes().containsKey(target)) entries.add(progressRow(target, classProgress));
        if (!entries.isEmpty()) section.add("classProgresses", entries);
        return section;
    }

    private static JsonObject progressRow(String id, Progress progress) {
        var row = new JsonObject();
        row.addProperty("classId", id);
        row.addProperty("level", progress.level());
        row.addProperty("experience", progress.experience());
        return row;
    }

    private static Progress progress(JsonObject row, String level, String exp) {
        int value = positiveInt(row, level, -1, 1);
        if (value < 1) throw new IllegalArgumentException(level);
        return new Progress(value, number(row, exp, 0));
    }
    private static int positiveInt(JsonObject row, String key, int absent, int min) {
        return row.has(key) && !row.get(key).isJsonNull() ? Math.toIntExact(number(row, key, min)) : absent;
    }
    private static long number(JsonObject row, String key, int min) {
        if (!(row.get(key) instanceof JsonPrimitive part) || !part.isNumber())
            throw new IllegalArgumentException(key);
        long value = part.getAsBigDecimal().longValueExact();
        if (value < min) throw new IllegalArgumentException(key);
        return value;
    }
    private static boolean flag(JsonObject row, String key) {
        if (!row.has(key) || row.get(key).isJsonNull()) return false;
        if (!(row.get(key) instanceof JsonPrimitive part) || !part.isBoolean())
            throw new IllegalArgumentException(key);
        return part.getAsBoolean();
    }
    private static String id(JsonObject row, String key) {
        if (!(row.get(key) instanceof JsonPrimitive part) || !part.isString())
            throw new IllegalArgumentException(key);
        String value = part.getAsString().strip().toLowerCase(Locale.ROOT);
        if (value.isEmpty()) throw new IllegalArgumentException(key);
        return value;
    }
}
