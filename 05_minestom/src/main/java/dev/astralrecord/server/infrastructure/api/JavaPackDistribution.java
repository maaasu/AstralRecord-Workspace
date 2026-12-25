package dev.astralrecord.server.infrastructure.api;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.URI;
import java.util.List;

/** 配布物のURLは公開基点だけから組み立て、API応答のURLや認証情報は渡さない。 */
final class JavaPackDistribution {
    private static final List<String> FEATURE_VERSIONS = List.of("actionRingPanel", "actionRingLabel", "actionRingCooldownHud",
            "questTrackingHud", "locationHud", "profileHud", "wideCombatMeter", "dodgeChargesHud", "challengeCountdown",
            "dungeonClearSound", "combatRewardPlaque", "levelUpSounds", "skillSounds", "skillVisuals", "campfireRecovery", "mobOverhead",
            "sunbirdPresentation", "mossZombiePresentation", "seleneaPresentation", "fishingRodTip", "skillEffects",
            "receptionDisplay", "challengePanel", "skillTooltips", "mobCombatCues", "hotbarEmptySlot",
            "dungeonReturnPortal", "stellaSeedPortal", "stellaMapTable", "skillCastHud", "orbRemotePanel", "statusSheetPanel",
            "equipmentPanel", "skillAndBestiaryPanels", "menuLayoutPanels");

    private JavaPackDistribution() {}

    static void validateConfig(JsonObject config) throws IOException {
        if (config.has("force")
                && (!config.get("force").isJsonPrimitive()
                        || !config.get("force").getAsJsonPrimitive().isBoolean())) {
            throw new IOException("Javaパックのforce設定が不正です");
        }
        if (config.has("public_base")) {
            URI base = https(string(config, "public_base"));
            if ((!base.getRawPath().isEmpty() && !"/".equals(base.getRawPath()))
                    || config.has("url") || config.has("sha1")
                    || !string(config, "action_ring_panel").matches("[0-9a-f]{64}")) {
                throw new IOException("Javaパックの公開基点または対応版の設定が不正です");
            }
        } else {
            https(string(config, "url"));
            if (!string(config, "sha1").matches("[0-9a-fA-F]{40}")) {
                throw new IOException("JavaパックのSHA-1が不正です");
            }
        }
    }

    static JsonObject resolve(JsonObject config, JsonElement manifest) throws IOException {
        JsonElement java = manifest != null && manifest.isJsonObject()
                ? manifest.getAsJsonObject().get("java")
                : null;
        if (java == null || !java.isJsonObject()) {
            throw new IOException("Javaパックの配布情報がありません");
        }
        JsonObject published = java.getAsJsonObject();
        String hash = string(published, "sha1");
        if (!hash.matches("[0-9a-f]{40}")) {
            throw new IOException("Javaパックの配布SHA-1が不正です");
        }
        if (!string(config, "action_ring_panel").equals(string(published, "actionRingPanel"))) {
            throw new IOException("Javaパックのアクションリング対応版が一致しません");
        }

        JsonObject snapshot = new JsonObject();
        snapshot.addProperty("url", https(string(config, "public_base"))
                .resolve("/resource-packs/java/" + hash + ".zip").toString());
        snapshot.addProperty("sha1", hash);
        snapshot.addProperty("force", !config.has("force") || config.get("force").getAsBoolean());
        snapshot.addProperty("gui_theme", "1".equals(string(published, "guiTheme")));
        snapshot.addProperty("gameplay_sounds", "1".equals(string(published, "gameplaySounds")));
        // 配布先とHUDの判定を、同じアーカイブの検証済みマニフェストから固定する。
        JsonObject features = new JsonObject();
        features.addProperty("sha1", hash);
        for (String key : FEATURE_VERSIONS) {
            String value = string(published, key);
            if (!value.isEmpty()) features.addProperty(key, value);
        }
        snapshot.add("published_features", features);
        return snapshot;
    }

    private static String string(JsonObject object, String key) {
        JsonElement value = object.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString()
                : "";
    }

    private static URI https(String value) throws IOException {
        try {
            URI uri = URI.create(value);
            if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                    && uri.getRawUserInfo() == null && uri.getRawQuery() == null
                    && uri.getRawFragment() == null) {
                return uri;
            }
        } catch (IllegalArgumentException ignored) {
            // 設定値を例外文に含めない。
        }
        throw new IOException("Javaパックの公開HTTPS URLが不正です");
    }
}
