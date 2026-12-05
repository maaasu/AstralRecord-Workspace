package dev.astralrecord.dev2.infrastructure.api;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;

/** ユーザーと参加権限の既存 REST 契約を扱う。 */
public final class UserManagementApi {
    public static final UUID SYSTEM_USER = new UUID(0, 0);
    private static final DateTimeFormatter LEGACY_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss");
    private static final String DEV2 = "Dev2";
    private final AstralApi api;

    public record User(UUID uuid, String mcid, int permission, boolean banIndefinite, LocalDateTime banDate) {
        public boolean bannedAt(LocalDateTime now) {
            return banIndefinite || banDate != null && banDate.isAfter(now);
        }
    }

    public record Admission(boolean settingsInitialized, boolean channelKnown, boolean admitted, boolean registered,
                            String denyReason, int permission, boolean debugUser) {}

    public record NetworkBan(int revision, String reason, boolean active, boolean indefinite, Instant expiry) {}

    public UserManagementApi(AstralApi api) {
        this.api = api;
    }

    public User findUser(UUID id) throws IOException {
        JsonElement value = get("User/" + id, true);
        return value == null ? null : user(value, id);
    }

    public User findByMcid(String name) throws IOException {
        if (name.isBlank() || name.length() > 100 || name.equals(".") || name.equals("..")) return null;
        JsonElement value = get("User/mcid/" + encode(name), true);
        if (value == null) return null;
        User found = user(value, null);
        if (!found.mcid().equalsIgnoreCase(name)) throw invalidResponse();
        return found;
    }

    public List<String> suggestMcids(String prefix) throws IOException {
        if (prefix.length() > 100) return List.of();
        JsonElement response = get("User/mcids?prefix=" + encode(prefix), false);
        if (!response.isJsonArray()) throw invalidResponse();
        try {
            return StreamSupport.stream(response.getAsJsonArray().spliterator(), false)
                    .map(value -> {
                        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
                            throw new IllegalArgumentException();
                        }
                        return value.getAsString();
                    }).limit(50).toList();
        } catch (RuntimeException invalid) {
            throw invalidResponse();
        }
    }

    public Admission admission(UUID id) throws IOException {
        try {
            JsonObject body = get("network/admissions/" + id + "?serverId=" + DEV2, false).getAsJsonObject();
            requireId(body, "uuid", id);
            return new Admission(flag(body, "settingsInitialized"), flag(body, "channelKnown"),
                    flag(body, "admitted"), flag(body, "registered"), optionalString(body, "denyReason"),
                    number(body, "permission"), flag(body, "debugUser"));
        } catch (RuntimeException invalid) {
            throw invalidResponse();
        }
    }

    public User register(UUID id, String name, String ip, LocalDateTime now) throws IOException {
        var body = new JsonObject();
        body.addProperty("uuid", id.toString());
        body.addProperty("mcid", name);
        body.addProperty("joinDate", now.format(LEGACY_TIME));
        body.addProperty("lastJoinDate", now.format(LEGACY_TIME));
        body.addProperty("globalIp", ip);
        body.addProperty("createdBy", SYSTEM_USER.toString());
        return user(api.managementRequest("POST", "User", body, false, Map.of()), id);
    }

    public User recordJoin(UUID id, String name, String ip, LocalDateTime now) throws IOException {
        var body = new JsonObject();
        body.addProperty("mcid", name);
        body.addProperty("lastJoinDate", now.format(LEGACY_TIME));
        body.addProperty("globalIp", ip);
        return updateUser(id, SYSTEM_USER, body);
    }

    public User setPermission(UUID id, int permission, UUID actor) throws IOException {
        var body = new JsonObject();
        body.addProperty("permission", permission);
        User updated = updateUser(id, actor, body);
        if (updated != null && updated.permission() != permission) throw invalidResponse();
        return updated;
    }

    public User setLegacyBan(UUID id, LocalDateTime expiry, UUID actor) throws IOException {
        var body = new JsonObject();
        body.addProperty("banIndefinite", expiry == null);
        if (expiry != null) body.addProperty("banDate", expiry.format(LEGACY_TIME));
        else body.add("banDate", JsonNull.INSTANCE);
        User updated = updateUser(id, actor, body);
        if (updated != null && (updated.banIndefinite() != (expiry == null)
                || !java.util.Objects.equals(updated.banDate(), expiry))) {
            throw invalidResponse();
        }
        return updated;
    }

    public NetworkBan setNetworkBan(UUID id, Instant expiry, UUID actor, String moderationKey) throws IOException {
        if (moderationKey.isBlank()) throw new IOException("ネットワーク BAN の専用キーが設定されていません。");
        String path = "network/bans/" + id;
        JsonElement current = get(path, true);
        if (current == null) return null;
        NetworkBan before = networkBan(current, id);
        var body = new JsonObject();
        body.addProperty("expectedRevision", before.revision());
        body.addProperty("isBanned", true);
        body.addProperty("expiresAtUtc", expiry == null ? null : expiry.toString());
        body.addProperty("reason", before.reason());
        JsonElement result = api.managementRequest("PUT", path + "?actor_user_uuid=" + actor + "&serverId=" + DEV2,
                body, true, Map.of("X-Network-Moderation-Key", moderationKey));
        if (result == null) return null;
        NetworkBan updated = networkBan(result, id);
        if (!updated.active() || updated.indefinite() != (expiry == null)
                || !java.util.Objects.equals(updated.expiry(), expiry) || updated.revision() <= before.revision()) {
            throw invalidResponse();
        }
        return updated;
    }

    private JsonElement get(String path, boolean missing) throws IOException {
        return api.managementRequest("GET", path, null, missing, Map.of());
    }

    private User updateUser(UUID id, UUID actor, JsonObject body) throws IOException {
        body.addProperty("updatedBy", actor.toString());
        JsonElement result = api.managementRequest("PUT", "User/" + id, body, true, Map.of());
        return result == null ? null : user(result, id);
    }

    private static User user(JsonElement value, UUID expectedId) throws IOException {
        try {
            JsonObject body = value.getAsJsonObject();
            UUID id = requireId(body, "uuid", expectedId);
            if (flag(body, "isDeleted")) throw invalidResponse();
            String mcid = optionalString(body, "mcid");
            if (mcid == null || mcid.isBlank()) throw invalidResponse();
            String expiry = optionalString(body, "banDate");
            return new User(id, mcid, number(body, "permission"), flag(body, "banIndefinite"),
                    expiry == null ? null : LocalDateTime.parse(expiry));
        } catch (RuntimeException invalid) {
            throw invalidResponse();
        }
    }

    private static NetworkBan networkBan(JsonElement value, UUID id) throws IOException {
        try {
            JsonObject body = value.getAsJsonObject();
            requireId(body, "userUuid", id);
            String expiry = optionalString(body, "expiresAtUtc");
            return new NetworkBan(number(body, "revision"), optionalString(body, "reason"),
                    flag(body, "isActive"), flag(body, "isIndefinite"), expiry == null ? null : Instant.parse(expiry));
        } catch (RuntimeException invalid) {
            throw invalidResponse();
        }
    }

    private static UUID requireId(JsonObject body, String key, UUID expected) throws IOException {
        String text = optionalString(body, key);
        if (text == null) throw invalidResponse();
        UUID id = UUID.fromString(text);
        if (!id.toString().equalsIgnoreCase(text) || expected != null && !expected.equals(id)) throw invalidResponse();
        return id;
    }

    private static boolean flag(JsonObject body, String key) throws IOException {
        JsonPrimitive value = body.getAsJsonPrimitive(key);
        if (value == null || !value.isBoolean()) throw invalidResponse();
        return value.getAsBoolean();
    }

    private static int number(JsonObject body, String key) throws IOException {
        JsonPrimitive value = body.getAsJsonPrimitive(key);
        if (value == null || !value.isNumber()) throw invalidResponse();
        return Integer.parseInt(value.getAsString());
    }

    private static String optionalString(JsonObject body, String key) throws IOException {
        JsonElement value = body.get(key);
        if (value == null || value.isJsonNull()) return null;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) throw invalidResponse();
        return value.getAsString();
    }

    private static IOException invalidResponse() {
        return new IOException("ユーザー管理 API の応答を確認できません。");
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
