package io.github.maaasu.astralrecordproxy;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.kyori.adventure.text.Component;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/** Proxy TABとロビーには、接続先のゲームに有効なブーストだけを表示する。 */
final class ProxyChannelBoosts {
    private ProxyChannelBoosts() { }

    /** ゲームの現在のブースト情報を1行にまとめる。 */
    static List<String> lines(JsonObject snapshot, Instant now, String gameServer) {
        JsonObject game = gameBoost(snapshot, gameServer);
        return game == null ? List.of("ブースト情報を取得中")
            : List.of("EXP " + boost(game, "exp", now) + " / DROP " + boost(game, "drop", now));
    }

    /** 旧チャンネルの残留データを表示せず、有効な倍率だけをTABへ表示する。 */
    static List<Component> tabRows(JsonObject snapshot, Instant now, String gameServer) {
        JsonObject game = gameBoost(snapshot, gameServer);
        if (game == null || !game.has("networkBoostEnabled") || game.get("networkBoostEnabled").isJsonNull()
            || !game.get("networkBoostEnabled").getAsBoolean()) return List.of();
        JsonObject exp = activeBoost(game, "exp", now);
        JsonObject drop = activeBoost(game, "drop", now);
        if (exp == null && drop == null) return List.of();
        Component row = Component.empty();
        if (exp != null) row = row.append(tabBoost(exp, "EXP", now));
        if (drop != null) {
            if (exp != null) row = row.append(Component.text("   ·   ", ProxyTabDisplay.MUTED));
            row = row.append(tabBoost(drop, "DROP", now));
        }
        return List.of(row);
    }

    private static JsonObject gameBoost(JsonObject snapshot, String gameServer) {
        if (snapshot == null || gameServer == null || gameServer.isBlank()
            || !snapshot.has("channels") || !snapshot.get("channels").isJsonArray()) return null;
        for (JsonElement element : snapshot.getAsJsonArray("channels")) {
            if (!(element instanceof JsonObject row)) continue;
            var id = row.get("channelId");
            if (id != null && id.isJsonPrimitive() && SingleGameRoute.isGameTarget(id.getAsString(), gameServer)) return row;
        }
        return null;
    }

    /** 指定時刻に有効なブーストだけを返します。 */
    private static JsonObject activeBoost(JsonObject channel, String key, Instant now) {
        if (!channel.has(key) || channel.get(key).isJsonNull()) return null;
        JsonObject boost = channel.getAsJsonObject(key);
        Instant expiry = Instant.parse(boost.get("expiresAt").getAsString());
        double multiplier = boost.get("multiplier").getAsDouble();
        return expiry.isAfter(now) && multiplier > 1.0D ? boost : null;
    }

    /** 有効なブーストの倍率と期限までの残分数をTAB用に整形します。 */
    private static Component tabBoost(JsonObject boost, String label, Instant now) {
        Instant expiry = Instant.parse(boost.get("expiresAt").getAsString());
        double multiplier = boost.get("multiplier").getAsDouble();
        long minutes = Math.max(1, (Duration.between(now, expiry).getSeconds() + 59) / 60);
        return Component.text(label + " ×" + BigDecimal.valueOf(multiplier).stripTrailingZeros().toPlainString(),
                ProxyTabDisplay.SILVER)
            .append(Component.text(" (" + minutes + "m left)", ProxyTabDisplay.MUTED));
    }

    private static String boost(JsonObject channel, String key, Instant now) {
        if (!channel.has(key) || channel.get(key).isJsonNull()) return "通常";
        JsonObject value = channel.getAsJsonObject(key);
        Instant expiry = Instant.parse(value.get("expiresAt").getAsString());
        if (!expiry.isAfter(now)) return "通常";
        long minutes = Math.max(1, (Duration.between(now, expiry).getSeconds() + 59) / 60);
        return value.get("multiplier").getAsDouble() + "倍 残り" + minutes + "分";
    }
}
