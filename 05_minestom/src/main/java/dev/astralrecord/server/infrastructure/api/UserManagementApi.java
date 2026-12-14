package dev.astralrecord.server.infrastructure.api;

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
import java.util.Objects;
import java.util.UUID;
import java.util.stream.StreamSupport;

/** ユーザーと参加権限の既存 REST 契約を扱う。 */
public final class UserManagementApi {
    public static final UUID SYSTEM_USER = new UUID(0, 0);
    private static final DateTimeFormatter LEGACY_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss");
    private final AstralApi api;

    public record User(UUID uuid, String mcid, int permission, boolean banIndefinite, LocalDateTime banDate) {
        public boolean bannedAt(LocalDateTime now) {
            return banIndefinite || banDate != null && banDate.isAfter(now);
        }
    }

    public record Admission(boolean settingsInitialized, boolean channelKnown, boolean admitted, boolean registered,
                            String denyReason, int permission, boolean debugUser, boolean builder) {
        public Admission(boolean settingsInitialized, boolean channelKnown, boolean admitted, boolean registered,
                         String denyReason, int permission, boolean debugUser) {
            this(settingsInitialized, channelKnown, admitted, registered, denyReason, permission, debugUser,
                    permission >= 10 && permission < 99);
        }
    }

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
            JsonObject body = get("network/admissions/" + id + "?serverId=" + api.serverId(), false).getAsJsonObject();
            requireId(body, "uuid", id);
            int permission = number(body, "permission");
            boolean builder = body.has("builder") && !body.get("builder").isJsonNull()
                    ? flag(body, "builder") : permission >= 10 && permission < 99;
            return new Admission(flag(body, "settingsInitialized"), flag(body, "channelKnown"),
                    flag(body, "admitted"), flag(body, "registered"), optionalString(body, "denyReason"),
                    permission, flag(body, "debugUser"), builder);
        } catch (RuntimeException invalid) {
            throw invalidResponse();
        }
    }

    public boolean isNetworkAuthority(UUID id) throws IOException {
        JsonElement authorities = get("network/authorities", true);
        if (authorities == null) return false;
        if (!authorities.isJsonArray()) throw invalidResponse();
        return StreamSupport.stream(authorities.getAsJsonArray().spliterator(), false)
                .anyMatch(value -> value instanceof JsonPrimitive authority && authority.isString()
                        && id.toString().equalsIgnoreCase(authority.getAsString()));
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
        try {
            User updated = updateUser(id, actor, body);
            if (updated != null && !matchesLegacyBan(updated, expiry)) throw invalidResponse();
            return updated;
        } catch (IOException uncertain) {
            return confirmBan(uncertain, () -> {
                User saved = findUser(id);
                return saved != null && matchesLegacyBan(saved, expiry) && saved.bannedAt(LocalDateTime.now())
                        ? saved : null;
            });
        }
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
        try {
            JsonElement result = api.managementRequest("PUT", path + "?actor_user_uuid=" + actor + "&serverId=" + api.serverId(),
                    body, true, Map.of("X-Network-Moderation-Key", moderationKey));
            if (result == null) return null;
            NetworkBan updated = networkBan(result, id);
            if (!matchesNetworkBan(updated, before.revision(), expiry)) throw invalidResponse();
            return updated;
        } catch (IOException uncertain) {
            return confirmBan(uncertain, () -> {
                JsonElement saved = get(path, true);
                if (saved == null) return null;
                NetworkBan confirmed = networkBan(saved, id);
                return matchesNetworkBan(confirmed, before.revision(), expiry) ? confirmed : null;
            });
        }
    }

    private static boolean matchesLegacyBan(User user, LocalDateTime expiry) {
        return user.banIndefinite() == (expiry == null) && Objects.equals(user.banDate(), expiry);
    }

    private static boolean matchesNetworkBan(NetworkBan ban, int beforeRevision, Instant expiry) {
        return ban.active() && ban.revision() > beforeRevision && ban.indefinite() == (expiry == null)
                && Objects.equals(ban.expiry(), expiry);
    }

    @FunctionalInterface
    private interface BanConfirmation<T> {
        T read() throws IOException;
    }

    /** 応答が不明なときだけ正本を再照会し、更新自体は再送しない。 */
    private static <T> T confirmBan(IOException failure, BanConfirmation<T> confirmation) throws IOException {
        if (failure instanceof AstralApi.RequestRejected || failure instanceof AstralApi.SnapshotConflict
                || Thread.currentThread().isInterrupted()) throw failure;
        try {
            T saved = confirmation.read();
            if (saved != null) return saved;
        } catch (IOException unavailable) {
            if (unavailable != failure) failure.addSuppressed(unavailable);
        }
        throw failure;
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
