package dev.astralrecord.dev2.infrastructure.api;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.mob.SpawnerDisplays.Mode;
import dev.astralrecord.dev2.feature.mob.SpawnerDisplays.ModeStore;
import java.io.IOException;
import java.util.Locale;
import java.util.UUID;

/** Paper と同じユーザー設定の一行を、版付きで読み書きする。 */
final class SpawnerVisualSettings implements ModeStore {
    private static final String PATH = "player-setting";
    private static final String KEY = "SPAWNER_VISUAL_MODE";

    @FunctionalInterface
    interface Request {
        JsonElement send(String method, String path, JsonObject body) throws IOException;
    }

    private final Request request;

    SpawnerVisualSettings(Request request) {
        this.request = request;
    }

    @Override
    public Mode read(UUID user) throws IOException {
        JsonObject setting = find(user);
        return setting == null ? Mode.NORMAL : mode(setting);
    }

    @Override
    public void save(UUID user, Mode mode) throws IOException {
        JsonObject existing = find(user);
        JsonObject value = new JsonObject();
        value.addProperty("value", mode.name());
        JsonObject body = new JsonObject();
        body.addProperty("settingValueJson", value.toString());

        String method = "POST";
        String path = PATH;
        if (existing == null) {
            body.addProperty("userId", user.toString());
            body.addProperty("createdBy", user.toString());
            body.addProperty("settingKey", KEY);
        } else {
            method = "PUT";
            path += "/" + UUID.fromString(existing.get("userSettingId").getAsString());
            body.addProperty("expectedVersion", existing.get("version").getAsInt());
            body.addProperty("updatedBy", user.toString());
        }

        try {
            JsonObject saved = request.send(method, path, body).getAsJsonObject();
            if (!matches(saved, user) || mode(saved) != mode)
                throw new IOException("スポナー表示設定の保存結果が一致しません");
        } catch (RuntimeException invalid) {
            throw new IOException("スポナー表示設定の保存応答が不正です", invalid);
        } catch (IOException unconfirmed) {
            // 保存応答喪失時は再登録せず、同じ設定の現在値を照会する。
            try {
                JsonObject actual = find(user);
                if (actual != null && mode(actual) == mode) return;
            } catch (IOException unavailable) {
                unconfirmed.addSuppressed(unavailable);
            }
            throw unconfirmed;
        }
    }

    private JsonObject find(UUID user) throws IOException {
        try {
            JsonObject found = null;
            for (JsonElement entry : request.send("GET", PATH + "?user_id=" + user, null).getAsJsonArray()) {
                JsonObject setting = entry.getAsJsonObject();
                if (!KEY.equals(setting.get("settingKey").getAsString())) continue;
                if (!matches(setting, user) || found != null)
                    throw new IOException("スポナー表示設定の所属または件数が不正です");
                UUID.fromString(setting.get("userSettingId").getAsString());
                if (setting.get("version").getAsInt() < 1)
                    throw new IOException("スポナー表示設定の版が不正です");
                found = setting;
            }
            return found;
        } catch (RuntimeException invalid) {
            throw new IOException("スポナー表示設定の取得応答が不正です", invalid);
        }
    }

    private static boolean matches(JsonObject setting, UUID user) {
        return KEY.equals(setting.get("settingKey").getAsString())
                && user.equals(UUID.fromString(setting.get("userId").getAsString()))
                && !setting.get("isDeleted").getAsBoolean();
    }

    private static Mode mode(JsonObject setting) throws IOException {
        try {
            var value = JsonParser.parseString(setting.get("settingValueJson").getAsString()).getAsJsonObject();
            return Mode.valueOf(value.get("value").getAsString().toUpperCase(Locale.ROOT));
        } catch (RuntimeException invalid) {
            throw new IOException("スポナー表示設定の値が不正です", invalid);
        }
    }
}
