package dev.astralrecord.server.feature.quest.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

/** 共有APIのキャラクター進行を基準に、報酬の経験値とレベルを確定する。 */
public record QuestRewardProgress(JsonObject snapshot, int level, long experience, int classLevel,
                                  long classExperience, boolean rebirth, long expPoints, boolean rebirthCompleted) {
    private static final int[] XP_WAVE = {0, 90, 35, 140, 60, 185, 95, 230};

    public static QuestRewardProgress plan(UUID account, JsonObject state, JsonObject characterClass, long amount)
            throws IOException {
        try {
            if (characterClass == null || !state.get("classId").equals(characterClass.get("id")) || amount <= 0)
                throw new IOException("報酬の対象職業または経験値を確認できません");

            int version = state.get("progressVersion").getAsInt();
            int currentLevel = state.get("level").getAsInt();
            int classLevel = state.get("classLevel").getAsInt();
            int highest = state.get("highestLevel").getAsInt();
            long oldExperience = state.get("totalExperience").getAsLong();
            long experience = Math.addExact(oldExperience, amount);
            long classExperience = Math.addExact(state.get("classExperience").getAsLong(), amount);
            var rebirthLevel = state.get("rebirthOriginalLevel");
            int original = rebirthLevel == null || rebirthLevel.isJsonNull() ? 0 : rebirthLevel.getAsInt();
            if (version < 1 || currentLevel < 1 || currentLevel > 100 || original > 100
                    || classLevel < 1 || oldExperience < 0 || classExperience < 0)
                throw new IOException("報酬の基準となるキャラクター進行が不正です");

            boolean rebirth = original > currentLevel;
            boolean completed = false;
            long expPoints = 0;
            int remainder = 0;
            int level = currentLevel;
            if (rebirth) {
                long threshold = playerThreshold(account, original, true);
                long eligible = Math.min(amount, Math.max(0, threshold - oldExperience));
                long convertible = Math.addExact(state.get("rebirthExperienceRemainder").getAsInt(), eligible);
                expPoints = convertible / 100;
                remainder = (int) (convertible % 100);
                level = playerLevel(account, level, original, experience, true);
                completed = level >= original;
                if (completed) {
                    experience = Math.addExact(playerThreshold(account, original, false), experience - threshold);
                    rebirth = false;
                    remainder = 0;
                }
            }
            if (!rebirth) level = playerLevel(account, level, 100, experience, false);

            int maxClassLevel = Math.max(1, integer(characterClass, "maxLevel", 100));
            int rate = Math.max(10, integer(characterClass, "expRate", 100));
            classLevel = classLevel(Math.min(classLevel, maxClassLevel), maxClassLevel, rate, classExperience);

            JsonObject progress = new JsonObject();
            progress.addProperty("accountId", account.toString());
            progress.addProperty("expectedProgressVersion", version);
            progress.addProperty("clientRevision", (long) version + 1);
            progress.addProperty("level", level);
            progress.addProperty("totalExperience", experience);
            progress.addProperty("highestLevel", Math.max(highest, level));
            if (original > currentLevel) {
                progress.addProperty("rebirthActive", rebirth);
                if (rebirth) progress.addProperty("rebirthOriginalLevel", original);
                progress.addProperty("rebirthExperienceRemainder", remainder);
            }
            progress.addProperty("classId", state.get("classId").getAsString());
            progress.addProperty("classLevel", classLevel);
            progress.addProperty("classExperience", classExperience);
            var classUpdate = new JsonObject();
            classUpdate.add("classId", progress.get("classId"));
            classUpdate.addProperty("level", classLevel);
            classUpdate.addProperty("experience", classExperience);
            var classProgress = new JsonArray();
            classProgress.add(classUpdate);
            progress.add("classProgresses", classProgress);
            return new QuestRewardProgress(progress, level, experience, classLevel, classExperience,
                    rebirth, expPoints, completed);
        } catch (RuntimeException invalid) {
            throw new IOException("報酬の経験値を計算できません", invalid);
        }
    }

    private static int playerLevel(UUID account, int level, int limit, long experience, boolean rebirth) {
        long threshold = playerThreshold(account, level, rebirth);
        while (level < limit) {
            threshold += playerCost(account, level, rebirth);
            if (experience < threshold) break;
            level++;
        }
        return level;
    }

    public static long playerThreshold(UUID account, int level, boolean rebirth) {
        long total = 0;
        for (int n = 1; n < level; n++) total += playerCost(account, n, rebirth);
        return total;
    }

    private static long playerCost(UUID account, int level, boolean rebirth) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest((account + ":" + level).getBytes(StandardCharsets.UTF_8));
            int offset = Math.floorMod(ByteBuffer.wrap(hash).getInt(), Integer.MAX_VALUE) % (90 + level * 4);
            long cost = 500 + level * level * 120L + level / 10 * 850L + XP_WAVE[(level - 1) % XP_WAVE.length]
                    + (level % 5 == 0 ? 600 + level * 80L : 0) + offset;
            return rebirth ? (cost + 2) / 3 : cost;
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static int classLevel(int current, int limit, int rate, long experience) {
        long total = 0;
        for (int level = 1; level < limit; level++) {
            total = Math.addExact(total, classLevelCost(level, rate));
            if (level >= current && experience < total) return level;
        }
        return limit;
    }

    public static Integer classProgressPercent(JsonObject characterClass, int level, long experience) {
        if (characterClass == null) return null;
        int limit = Math.max(1, integer(characterClass, "maxLevel", 100));
        if (level >= limit) return 100;
        int rate = Math.max(10, integer(characterClass, "expRate", 100));
        long earned = experience;
        for (int previous = 1; previous < level; previous++) earned -= classLevelCost(previous, rate);
        return (int) Math.floor(Math.clamp((double) earned / classLevelCost(level, rate), 0d, 1d) * 100);
    }

    /** 職業レベル到達時点の累計経験値。報酬・HUDと同じ段階ごとの端数処理を使う。 */
    public static long classThreshold(int level, int rate) {
        long total = 0;
        for (int before = 1; before < level; before++) {
            total = Math.addExact(total, classLevelCost(before, rate));
        }
        return total;
    }

    private static long classLevelCost(int level, int rate) {
        long base = 45L + level * (long) level * 8;
        long milestone = level % 10 == 0 ? 150L + level * 12L : 0;
        return Math.max(1, Math.round((base + milestone) * (double) rate / 100));
    }

    private static int integer(JsonObject object, String key, int fallback) {
        var value = object.get(key);
        return value == null || value.isJsonNull() ? fallback : value.getAsInt();
    }
}
