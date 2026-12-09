package dev.astralrecord.server.feature.mob;

import com.google.gson.JsonObject;
import java.io.IOException;

/** ダンジョンの初戦抽選・配置に使う、出現時と同じレベルプロファイルの寸法。 */
public record DungeonMobProfile(int level, double width, double height) {
    public static DungeonMobProfile standard(String id, int level) {
        return new DungeonMobProfile(Math.max(1, level), .6, 1.8);
    }

    public static DungeonMobProfile resolve(JsonObject master, int requestedLevel) {
        try {
            var parsed = MobMaster.challenge(master, requestedLevel);
            var type = parsed.mob().type();
            double scale = parsed.scale();
            return new DungeonMobProfile(parsed.mob().level(), type.width() * scale, type.height() * scale);
        } catch (IOException invalid) {
            throw new IllegalArgumentException("ダンジョン Mob のレベルを解決できません", invalid);
        }
    }
}
