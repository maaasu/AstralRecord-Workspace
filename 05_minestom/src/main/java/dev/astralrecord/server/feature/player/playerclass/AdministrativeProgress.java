package dev.astralrecord.server.feature.player.playerclass;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.feature.quest.service.QuestRewardProgress;
import java.io.IOException;
import java.util.UUID;

/** Paper 管理コマンドの対象キャラクターに対する進行差分。I/O や表示は行わない。 */
public final class AdministrativeProgress {
    public static final int MAX_LEVEL = 100;
    private AdministrativeProgress() {}

    public record LevelArgument(long value, boolean relative) {
        long resolve(int current) {
            return relative ? Math.addExact(current, value) : value;
        }
    }

    public record Plan(JsonObject snapshot, int previousLevel, int level, long experience,
                       boolean wasRebirth, long expPoints, boolean rebirthCompleted) {}

    public static LevelArgument parseLevel(String input) {
        return new LevelArgument(Long.parseLong(input), input.startsWith("+") || input.startsWith("-"));
    }

    public static int parseExperience(String input) {
        int experience = Integer.parseInt(input);
        if (experience <= 0) throw new NumberFormatException("経験値は正の整数です");
        return experience;
    }

    public static Plan level(UUID account, JsonObject source, LevelArgument requested) throws IOException {
        var state = read(account, source);
        int level = (int) Math.clamp(requested.resolve(state.level), 1L, MAX_LEVEL);
        long experience = QuestRewardProgress.playerThreshold(account, level, false);
        var progress = state.progress(account, level, experience);
        progress.addProperty("rebirthActive", false);
        progress.addProperty("rebirthExperienceRemainder", 0);
        return new Plan(progress, state.level, level, experience, state.rebirth(), 0, false);
    }

    /**
     * /exp はキャラクターEXPだけを増やす。転生で得た報酬は進行と同じ保存で確定させる。
     */
    public static Plan experience(UUID account, JsonObject source, int amount) throws IOException {
        if (amount <= 0) throw new IllegalArgumentException("経験値は正の整数です");
        var state = read(account, source);
        try {
            int level = state.level;
            long experience = Math.addExact(state.experience, amount);
            int remainder = 0;
            long points = 0;
            boolean completed = false;
            if (state.rebirth()) {
                long threshold = QuestRewardProgress.playerThreshold(account, state.originalLevel, true);
                long convertible = state.remainder + Math.min(amount, Math.max(0, threshold - state.experience));
                points = convertible / 100;
                remainder = (int) (convertible % 100);
                level = levelAt(account, level, state.originalLevel, experience, true);
                completed = level == state.originalLevel;
                if (completed) {
                    experience = Math.addExact(QuestRewardProgress.playerThreshold(account, level, false),
                            experience - threshold);
                    remainder = 0;
                }
            }
            if (!state.rebirth() || completed) level = levelAt(account, level, MAX_LEVEL, experience, false);
            var progress = state.progress(account, level, experience);
            if (state.rebirth()) {
                progress.addProperty("rebirthActive", !completed);
                if (!completed) progress.addProperty("rebirthOriginalLevel", state.originalLevel);
                progress.addProperty("rebirthExperienceRemainder", remainder);
            }
            return new Plan(progress, state.level, level, experience, state.rebirth(), points, completed);
        } catch (ArithmeticException invalid) {
            throw new IOException("経験値が保存可能な範囲を超えています", invalid);
        }
    }

    private static int levelAt(UUID account, int min, int max, long experience, boolean rebirth) {
        while (min < max) {
            int middle = min + (max - min + 1) / 2;
            if (experience >= QuestRewardProgress.playerThreshold(account, middle, rebirth)) min = middle;
            else max = middle - 1;
        }
        return min;
    }

    private static State read(UUID account, JsonObject source) throws IOException {
        try {
            var owner = source.getAsJsonPrimitive("uuid");
            var classId = source.getAsJsonPrimitive("classId");
            if (owner == null || !owner.isString() || account == null
                    || !account.toString().equalsIgnoreCase(owner.getAsString())
                    || classId == null || !classId.isString() || classId.getAsString().isBlank())
                throw new IllegalArgumentException("保存対象のキャラクターが不正です");
            var state = new State(integer(source, "progressVersion"), integer(source, "level"),
                    number(source, "totalExperience"), integer(source, "highestLevel"), classId.getAsString(),
                    integer(source, "classLevel"), number(source, "classExperience"),
                    optionalInteger(source, "rebirthOriginalLevel"), optionalInteger(source, "rebirthExperienceRemainder"));
            if (state.version < 1 || state.version == Integer.MAX_VALUE || state.level < 1 || state.level > MAX_LEVEL
                    || state.experience < 0 || state.highestLevel < state.level || state.highestLevel > MAX_LEVEL
                    || state.classLevel < 1 || state.classExperience < 0 || state.originalLevel < 0
                    || state.originalLevel > state.highestLevel || state.rebirth() && state.originalLevel <= state.level
                    || state.remainder < 0 || state.remainder >= 100 || !state.rebirth() && state.remainder != 0)
                throw new IllegalArgumentException("保存対象のキャラクター進行が不正です");
            return state;
        } catch (RuntimeException invalid) {
            throw new IOException("キャラクターの進行を確認できません", invalid);
        }
    }

    private static long number(JsonObject state, String key) {
        if (!(state.get(key) instanceof JsonPrimitive value) || !value.isNumber())
            throw new IllegalArgumentException(key);
        return value.getAsBigDecimal().longValueExact();
    }

    private static int integer(JsonObject state, String key) {
        return Math.toIntExact(number(state, key));
    }

    private static int optionalInteger(JsonObject state, String key) {
        return state.has(key) && !state.get(key).isJsonNull() ? integer(state, key) : 0;
    }

    private record State(int version, int level, long experience, int highestLevel, String classId, int classLevel,
                         long classExperience, int originalLevel, int remainder) {
        boolean rebirth() { return originalLevel != 0; }

        JsonObject progress(UUID account, int level, long experience) {
            var result = new JsonObject();
            result.addProperty("accountId", account.toString());
            result.addProperty("expectedProgressVersion", version);
            result.addProperty("clientRevision", (long) version + 1L);
            result.addProperty("level", level);
            result.addProperty("totalExperience", experience);
            result.addProperty("highestLevel", Math.max(level, highestLevel));
            result.addProperty("classId", classId);
            result.addProperty("classLevel", classLevel);
            result.addProperty("classExperience", classExperience);
            return result;
        }
    }
}
