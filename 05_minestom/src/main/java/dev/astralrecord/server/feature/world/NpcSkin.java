package dev.astralrecord.server.feature.world;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.ResolvableProfile;

/** 公開マスターのNPCスキンをクライアント仕様の固定プロフィールに変換する。 */
public final class NpcSkin {
    private static final Pattern SKIN_URL = Pattern.compile("https?://textures\\.minecraft\\.net/texture/[a-fA-F0-9]{32,128}");

    private NpcSkin() {}

    public static Optional<ResolvableProfile> profile(UUID npcId, JsonElement raw) {
        if (!(raw instanceof JsonObject skin)) return Optional.empty();
        String texture = text(skin, "texture"), signature = text(skin, "signature");
        if (texture == null || signature == null || texture.length() > 16384 || signature.length() > 16384)
            return Optional.empty();
        try {
            var decoded = new String(Base64.getDecoder().decode(texture), StandardCharsets.UTF_8);
            if (!(JsonParser.parseString(decoded) instanceof JsonObject data)
                    || !(data.get("textures") instanceof JsonObject textures)
                    || !(textures.get("SKIN") instanceof JsonObject entry)) return Optional.empty();
            String url = text(entry, "url");
            if (url == null || !SKIN_URL.matcher(url).matches()) return Optional.empty();
            Base64.getDecoder().decode(signature);
        } catch (IllegalArgumentException | JsonParseException invalid) {
            return Optional.empty();
        }
        return Optional.of(new ResolvableProfile(new GameProfile(npcId, "AstralNPC",
                List.of(new GameProfile.Property("textures", texture, signature)))));
    }

    private static String text(JsonObject source, String name) {
        var value = source.get(name);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) return null;
        String text = value.getAsString().strip();
        return text.isEmpty() ? null : text;
    }
}
