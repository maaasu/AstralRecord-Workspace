package dev.astralrecord.server.feature.player.playerclass;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.feature.quest.service.QuestRewardProgress;
import java.io.IOException;
import java.util.Locale;
import java.util.UUID;

/** 対象職の進行だけを変更する。転職・プレイヤー経験値付与・転生報酬とは別の操作。 */
public final class AdministrativeClassLevel {
    private AdministrativeClassLevel() {}

    public record Plan(JsonObject snapshot, int previousLevel, int level, int maxLevel) {}

    public static Plan plan(UUID account, JsonObject source, JsonObject master, AdministrativeProgress.LevelArgument levels)
            throws IOException {
        if (account == null || source == null || master == null
                || !new JsonPrimitive(account.toString()).equals(source.get("uuid")))
            throw new IOException("職業レベルの保存先が一致しません");
        final ClassSelection.State state;
        final String target;
        final int limit;
        final int rate;
        try {
            state = ClassSelection.read(source);
            target = master.getAsJsonPrimitive("id").getAsString().strip().toLowerCase(Locale.ROOT);
            limit = Math.max(1, integer(master, "maxLevel", 100));
            rate = Math.max(10, integer(master, "expRate", 100));
        } catch (RuntimeException invalid) {
            throw new IOException("職業レベルの保存に必要な進行または定義を読み込めません", invalid);
        }
        if (target.isEmpty() || state.version() == Integer.MAX_VALUE)
            throw new IOException("職業レベルの保存に必要な進行または定義が不正です");
        int existing = state.progress(target).level();
        int requested = (int) Math.clamp(levels.resolve(existing), 1L, limit);
        // 壊れたマスターにより、異常に大きい閾値計算でセッションの処理キューを塞がないようにする。
        if (requested > 100_000) throw new IOException("職業レベルの計算範囲を超えています");
        final long experience;
        try {
            experience = QuestRewardProgress.classThreshold(requested, rate);
        } catch (ArithmeticException overflow) {
            throw new IOException("職業経験値の保存範囲を超えています", overflow);
        }
        var write = new JsonObject();
        write.addProperty("accountId", account.toString());
        write.addProperty("expectedProgressVersion", state.version());
        write.addProperty("clientRevision", (long) state.version() + 1L);
        write.addProperty("level", state.level());
        write.addProperty("highestLevel", state.highest());
        write.addProperty("totalExperience", state.experience());
        boolean selected = target.equals(state.selected());
        write.add("classId", source.get("classId").deepCopy());
        write.addProperty("classLevel", selected ? requested : state.progress(state.selected()).level());
        write.addProperty("classExperience", selected ? experience : state.progress(state.selected()).experience());
        var entry = new JsonObject();
        entry.addProperty("classId", target);
        entry.addProperty("level", requested);
        entry.addProperty("experience", experience);
        var updates = new JsonArray();
        updates.add(entry);
        write.add("classProgresses", updates);
        return new Plan(write, Math.min(existing, limit), requested, limit);
    }

    private static int integer(JsonObject object, String key, int fallback) {
        if (!object.has(key) || object.get(key).isJsonNull()) return fallback;
        if (!(object.get(key) instanceof JsonPrimitive number) || !number.isNumber())
            throw new IllegalArgumentException(key);
        return number.getAsBigDecimal().intValueExact();
    }
}
