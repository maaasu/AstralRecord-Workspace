package dev.astralrecord.server.feature.player.playerclass;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.quest.service.QuestRewardProgress;
import java.io.IOException;
import java.util.Optional;
import java.util.UUID;

/** 通常死亡時の進行スナップショットを計算する。保存もプレイヤーへの適用もしない。 */
public final class FieldDeathExperience {
    private FieldDeathExperience() {}

    public static Optional<JsonObject> plan(UUID account, JsonObject state) throws IOException {
        try {
            int version = state.get("progressVersion").getAsInt();
            int level = state.get("level").getAsInt();
            long experience = state.get("totalExperience").getAsLong();
            int classLevel = state.get("classLevel").getAsInt();
            long classExperience = state.get("classExperience").getAsLong();
            String classId = state.get("classId").getAsString();
            var rebirthLevel = state.get("rebirthOriginalLevel");
            int original = rebirthLevel == null || rebirthLevel.isJsonNull() ? 0 : rebirthLevel.getAsInt();
            if (!account.equals(UUID.fromString(state.get("uuid").getAsString())) || version < 1
                    || level < 1 || level > 100 || original < 0 || original > 100 || original != 0 && original <= level
                    || experience < 0 || classLevel < 1 || classExperience < 0 || classId.isBlank())
                throw new IOException("死亡時のキャラクター進行が不正です");
            long minimum = QuestRewardProgress.playerThreshold(account, level, original > 0);
            if (experience <= minimum) return Optional.empty();

            var progress = new JsonObject();
            progress.addProperty("accountId", account.toString());
            progress.addProperty("expectedProgressVersion", version);
            progress.addProperty("clientRevision", (long) version + 1);
            progress.addProperty("level", level);
            // 10% of the earned progress in this level, rounded down with a minimum loss of one.
            progress.addProperty("totalExperience", experience - Math.max(1L, (experience - minimum) / 10));
            // Omitting highestLevel and rebirth fields preserves them in the shared snapshot API.
            progress.addProperty("classId", classId);
            progress.addProperty("classLevel", classLevel);
            progress.addProperty("classExperience", classExperience);
            return Optional.of(progress);
        } catch (RuntimeException invalid) {
            throw new IOException("死亡時のキャラクター進行を確認できません", invalid);
        }
    }
}
