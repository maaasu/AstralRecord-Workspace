package io.github.maaasu.astralrecordproxy;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

import java.net.URI;
import java.net.Socket;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedTrustManager;

final class NetworkApiClient {
    private final HttpClient client;
    private final Gson gson = new Gson();
    private final String baseUrl;
    private final String apiKey;
    private final String moderationKey;
    private final Duration timeout;

    NetworkApiClient(ProxyConfig config) {
        baseUrl = config.apiBaseUrl().replaceAll("/+$", "");
        apiKey = config.apiKey();
        moderationKey = config.moderationKey();
        timeout = Duration.ofMillis(Math.max(500, config.apiTimeoutMillis()));
        HttpClient.Builder builder = HttpClient.newBuilder()
            .connectTimeout(timeout)
            .followRedirects(HttpClient.Redirect.NORMAL);
        if (config.allowInsecureTls()) {
            builder.sslContext(createInsecureSslContext());
        }
        client = builder.build();
    }

    CompletableFuture<Void> heartbeatPlayer(PlayerMetadata metadata) {
        JsonObject body = new JsonObject();
        body.addProperty("uuid", metadata.playerId().toString());
        body.addProperty("mcid", metadata.mcid());
        body.addProperty("serverId", metadata.serverId());
        body.addProperty("channel", metadata.channel());
        body.addProperty("displayName", metadata.displayName());
        if (metadata.level() == null) body.add("level", null); else body.addProperty("level", metadata.level());
        if (metadata.className() == null) body.add("className", null); else body.addProperty("className", metadata.className());
        body.addProperty("afk", metadata.afk());
        return send("PUT", "/api/network/players/" + metadata.playerId(), body.toString()).thenApply(ignored -> null);
    }

    CompletableFuture<Void> removePlayer(UUID playerId) {
        return send("DELETE", "/api/network/players/" + playerId, null).thenApply(ignored -> null);
    }

    /** Management DBを正本とするProxy設定を取得する。 */
    CompletableFuture<ManagedNetworkSettings> getManagedSettings() {
        return send("GET", "/api/network/settings", null)
            .thenApply(json -> ManagedNetworkSettings.fromJson(gson.fromJson(json, JsonObject.class)));
    }

    /** 全ゲームチャンネルのブースト正本を取得します。 */
    CompletableFuture<JsonObject> getChannelBoosts() {
        return send("GET", "/api/channel-boosts", null)
            .thenApply(json -> gson.fromJson(json, JsonObject.class));
    }

    /** 指定カーソル以後の発動通知を取得します。 */
    CompletableFuture<JsonObject> getChannelBoostEvents(long after) {
        return send("GET", "/api/channel-boosts/events?after=" + after, null)
            .thenApply(json -> gson.fromJson(json, JsonObject.class));
    }

    /** 指定チャンネルへの接続可否とBAN状態を取得する。 */
    CompletableFuture<Admission> getAdmission(UUID playerId, String serverId) {
        String encodedServerId = URLEncoder.encode(serverId, StandardCharsets.UTF_8);
        return send("GET", "/api/network/admissions/" + playerId + "?serverId=" + encodedServerId, null)
            .thenApply(json -> Admission.fromJson(gson.fromJson(json, JsonObject.class)));
    }

    /** Register this process boot as a required participant in player-edit drains. */
    CompletableFuture<Void> registerRuntimeServer(String serverId, UUID serverSessionId) {
        JsonObject body = new JsonObject();
        body.addProperty("serverSessionId", serverSessionId.toString());
        body.addProperty("role", "PROXY");
        return send("PUT", "/api/player-admin/runtime/servers/" +
            URLEncoder.encode(serverId, StandardCharsets.UTF_8), body.toString()).thenApply(ignored -> null);
    }

    /** Return every active edit targeting this exact process boot. */
    CompletableFuture<List<EditDrain>> getEditDrains(String serverId, UUID serverSessionId) {
        String path = "/api/player-admin/runtime/servers/" +
            URLEncoder.encode(serverId, StandardCharsets.UTF_8) + "/drains?server_session_id=" + serverSessionId;
        return send("GET", path, null).thenApply(json -> {
            JsonArray values = gson.fromJson(json, JsonArray.class);
            if (values == null) throw new IllegalStateException("Player edit drain response is null");
            List<EditDrain> drains = new ArrayList<>();
            values.forEach(value -> drains.add(EditDrain.fromJson(value.getAsJsonObject())));
            return List.copyOf(drains);
        });
    }

    /** Acknowledge only after the proxy connection is absent and all RPG saves are complete. */
    CompletableFuture<Void> acknowledgeEditDrain(String serverId, UUID serverSessionId, EditDrain drain, UUID ackId) {
        JsonObject body = new JsonObject();
        body.addProperty("serverId", serverId);
        body.addProperty("serverSessionId", serverSessionId.toString());
        body.addProperty("accountId", drain.accountId().toString());
        body.addProperty("userUuid", drain.userUuid().toString());
        body.addProperty("saved", true);
        body.addProperty("offline", true);
        body.addProperty("ackId", ackId.toString());
        return send("POST", "/api/player-admin/runtime/edit-sessions/" + drain.editSessionId() +
            "/drain-ack", body.toString()).thenApply(ignored -> null);
    }

    /** モデレーション専用キーが共通APIキーとは別に設定されているかを返す。 */
    boolean hasModerationKey() {
        return !moderationKey.isBlank() && !moderationKey.equals(apiKey);
    }

    /** MCID から登録済みプレイヤーの UUID・MCID を解決する。未登録なら空を返す。 */
    CompletableFuture<Optional<ManagedPlayer>> resolvePlayerByMcid(String mcid) {
        String encoded = URLEncoder.encode(mcid, StandardCharsets.UTF_8);
        return send("GET", "/api/network/players/resolve?mcid=" + encoded, null)
            .thenApply(json -> Optional.of(ManagedPlayer.fromJson(gson.fromJson(json, JsonObject.class))))
            .exceptionally(failure -> {
                if (isNotFound(failure)) return Optional.empty();
                if (failure instanceof RuntimeException runtime) throw runtime;
                throw new IllegalStateException(failure);
            });
    }

    /** Management DBで現在有効なBAN一覧を取得する。 */
    CompletableFuture<List<BanState>> getActiveBans() {
        return send("GET", "/api/network/bans/active", null).thenApply(json -> {
            JsonArray values = gson.fromJson(json, JsonArray.class);
            List<BanState> result = new ArrayList<>();
            if (values != null) values.forEach(value -> result.add(BanState.fromJson(value.getAsJsonObject())));
            return List.copyOf(result);
        });
    }

    /** 指定ユーザーの現在のBAN状態とリビジョンを取得する。未登録なら空を返す。 */
    CompletableFuture<Optional<BanState>> getBan(UUID playerId) {
        return send("GET", "/api/network/bans/" + playerId, null)
            .thenApply(json -> Optional.of(BanState.fromJson(gson.fromJson(json, JsonObject.class))))
            .exceptionally(failure -> {
                if (isNotFound(failure)) return Optional.empty();
                if (failure instanceof RuntimeException runtime) throw runtime;
                throw new IllegalStateException(failure);
            });
    }

    /** Management DB正本のBAN状態を更新（設定または解除）する。 */
    CompletableFuture<BanState> updateBan(
        UUID playerId,
        UUID actorId,
        int expectedRevision,
        boolean banned,
        OffsetDateTime expiresAtUtc,
        String reason,
        String mcid
    ) {
        JsonObject body = new JsonObject();
        body.addProperty("expectedRevision", expectedRevision);
        body.addProperty("isBanned", banned);
        if (expiresAtUtc == null) body.add("expiresAtUtc", null);
        else body.addProperty("expiresAtUtc", expiresAtUtc.toInstant().toString());
        if (reason == null || reason.isBlank()) body.add("reason", null);
        else body.addProperty("reason", reason.trim());
        if (mcid != null && !mcid.isBlank()) body.addProperty("mcid", mcid.trim());
        String path = "/api/network/bans/" + playerId + "?actor_user_uuid=" + actorId;
        return send("PUT", path, body.toString(), Map.of("X-Network-Moderation-Key", moderationKey))
            .thenApply(json -> BanState.fromJson(gson.fromJson(json, JsonObject.class)));
    }

    /**
     * サーバー人数と権限別定員をNetwork APIへ送信する。
     *
     * @param serverId backend識別子
     * @param displayName 表示名
     * @param online 現在接続人数
     * @param state backend到達状態
     * @param capacity 基本枠と権限別追加枠
     * @return API送信完了を表すfuture
     */
    CompletableFuture<Void> heartbeatServer(
        String serverId,
        String displayName,
        int online,
        String state,
        ProxyConfig.ServerCapacity capacity
    ) {
        JsonObject body = new JsonObject();
        body.addProperty("serverId", serverId);
        body.addProperty("displayName", displayName);
        body.addProperty("state", state);
        body.addProperty("onlineCount", online);
        body.addProperty("capacity", capacity.maxPlayers());
        body.addProperty("donorExtraPlayers", capacity.donorExtraPlayers());
        body.addProperty("adminExtraPlayers", capacity.adminExtraPlayers());
        return send("PUT", "/api/network/servers/" + serverId, body.toString()).thenApply(ignored -> null);
    }

    CompletableFuture<Void> publishMinecraftChat(BackendProtocol.Chat chat, String sourceServerId) {
        return send("POST", "/api/network/chat", minecraftChatRequest(chat, sourceServerId).toString())
            .thenApply(ignored -> null);
    }

    /**
     * MinecraftチャットのNetwork API登録payloadを生成する。
     *
     * @param chat backendから受信したチャット
     * @param sourceServerId 送信元backend ID
     * @return プレイヤー識別情報を含むAPI登録payload
     */
    static JsonObject minecraftChatRequest(BackendProtocol.Chat chat, String sourceServerId) {
        JsonObject body = new JsonObject();
        body.addProperty("messageId", chat.messageId().toString());
        body.addProperty("source", "minecraft");
        body.addProperty("sourceServerId", sourceServerId);
        body.addProperty("authorName", chat.displayName());
        body.addProperty("authorPlayerId", chat.playerId().toString());
        body.addProperty("authorMinecraftName", chat.authorName());
        body.addProperty(
            "message",
            chat.original().equals(chat.converted()) ? chat.original() : chat.original() + "[" + chat.converted() + "]"
        );
        body.addProperty("kind", "chat");
        return body;
    }

    /**
     * Minecraft由来のネットワーク接続通知を登録する。
     *
     * @param sourceServerId 通知発生元backend
     * @param playerId 通知対象プレイヤーのUUID
     * @param playerName 通知対象プレイヤーのMinecraft名
     * @param action ライフサイクルアクション種別
     * @param message Discordへ表示する本文
     * @return API送信完了future
     */
    CompletableFuture<Void> publishLifecycleMessage(
        String sourceServerId, UUID playerId, String playerName, String action, String message
    ) {
        return send("POST", "/api/network/chat",
            lifecycleRequest(sourceServerId, playerId, playerName, action, message).toString())
            .thenApply(ignored -> null);
    }

    /**
     * Minecraft由来のネットワーク接続通知のAPI登録payloadを生成する。
     *
     * @param sourceServerId 通知発生元backend
     * @param playerId 通知対象プレイヤーのUUID
     * @param playerName 通知対象プレイヤーのMinecraft名
     * @param action ライフサイクルアクション種別
     * @param message Discordへ表示する本文
     * @return プレイヤー識別情報とアクション種別を含むAPI登録payload
     */
    static JsonObject lifecycleRequest(
        String sourceServerId, UUID playerId, String playerName, String action, String message
    ) {
        JsonObject body = new JsonObject();
        body.addProperty("messageId", UUID.randomUUID().toString());
        body.addProperty("source", "minecraft");
        body.addProperty("sourceServerId", sourceServerId);
        body.addProperty("authorName", playerName);
        body.addProperty("authorPlayerId", playerId.toString());
        body.addProperty("authorMinecraftName", playerName);
        body.addProperty("message", message);
        body.addProperty("kind", "lifecycle");
        body.addProperty("action", action);
        return body;
    }

    CompletableFuture<DiscordChatBatch> getDiscordChat(long afterSequence) {
        return send("GET", "/api/network/chat?source=discord&afterSequence=" + Math.max(0L, afterSequence), null)
            .thenApply(json -> {
                List<DiscordChat> messages = new ArrayList<>();
                JsonObject batch = gson.fromJson(json, JsonObject.class);
                String generationId = batch.get("generationId").getAsString();
                JsonArray array = batch.getAsJsonArray("messages");
                if (array == null) return new DiscordChatBatch(generationId, messages);
                array.forEach(element -> {
                    JsonObject value = element.getAsJsonObject();
                    messages.add(new DiscordChat(
                        value.get("sequence").getAsLong(),
                        value.get("messageId").getAsString(),
                        value.get("authorName").getAsString(),
                        value.get("message").getAsString()));
                });
                return new DiscordChatBatch(generationId, messages);
            });
    }

    private CompletableFuture<String> send(String method, String path, String body) {
        return send(method, path, body, Map.of());
    }

    private CompletableFuture<String> send(String method, String path, String body, Map<String, String> extraHeaders) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
            .timeout(timeout)
            .header("X-Api-Key", apiKey)
            .header("Accept", "application/json");
        extraHeaders.forEach(builder::header);
        if (body == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(body));
        }
        return client.sendAsync(builder.build(), HttpResponse.BodyHandlers.ofString())
            .thenApply(response -> {
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    throw new NetworkApiException(response.statusCode(), isDatabaseUnavailable(response));
                }
                return response.body();
            });
    }

    private boolean isDatabaseUnavailable(HttpResponse<String> response) {
        if (response.statusCode() != 503 || !response.headers().firstValue("Content-Type")
            .map(value -> value.split(";", 2)[0].trim().equalsIgnoreCase("application/problem+json"))
            .orElse(false)) {
            return false;
        }
        try {
            JsonObject problem = gson.fromJson(response.body(), JsonObject.class);
            return problem != null && problem.has("title") && problem.get("title").isJsonPrimitive()
                && "Database unavailable".equals(problem.get("title").getAsString());
        } catch (JsonParseException ignored) {
            return false;
        }
    }

    private static SSLContext createInsecureSslContext() {
        TrustManager[] trustManagers = {new X509ExtendedTrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType) {
                // 開発環境限定設定ではクライアント証明書を検証しない。
            }

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType) {
                // 開発環境限定設定ではサーバー証明書を検証しない。
            }

            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket) {
                // 開発環境限定設定ではクライアント証明書を検証しない。
            }

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket) {
                // 開発環境限定設定ではサーバー証明書とホスト名を検証しない。
            }

            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine) {
                // 開発環境限定設定ではクライアント証明書を検証しない。
            }

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine) {
                // 開発環境限定設定ではサーバー証明書とホスト名を検証しない。
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        }};
        try {
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, trustManagers, new SecureRandom());
            return context;
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Failed to initialize insecure TLS context", exception);
        }
    }

    record DiscordChat(long sequence, String messageId, String authorName, String message) {
    }

    record DiscordChatBatch(String generationId, List<DiscordChat> messages) {
    }

    record Admission(
        boolean admitted,
        String denyReason,
        int permission,
        boolean banIndefinite,
        OffsetDateTime banExpiresAtUtc,
        String banReason,
        VipTier vipTier,
        OffsetDateTime vipExpiresAt
    ) {
        /** 旧応答のコンストラクタではVIP枠を付与しない。 */
        Admission(boolean admitted, String denyReason, int permission, boolean banIndefinite,
                  OffsetDateTime banExpiresAtUtc, String banReason) {
            this(admitted, denyReason, permission, banIndefinite, banExpiresAtUtc, banReason,
                VipTier.NONE, null);
        }

        /** APIが認めたVIP種別と期限の両方を接続時に確認する。 */
        boolean hasActiveVip() {
            return vipTier != VipTier.NONE && vipExpiresAt != null && vipExpiresAt.isAfter(OffsetDateTime.now());
        }

        static Admission fromJson(JsonObject value) {
            return new Admission(
                value.has("settingsInitialized") && value.get("settingsInitialized").getAsBoolean()
                    && value.has("channelKnown") && value.get("channelKnown").getAsBoolean()
                    && value.has("admitted") && value.get("admitted").getAsBoolean(),
                optionalText(value, "denyReason"),
                value.has("permission") ? value.get("permission").getAsInt() : 0,
                value.has("banIndefinite") && value.get("banIndefinite").getAsBoolean(),
                optionalDate(value, "banExpiresAtUtc"), optionalText(value, "banReason"),
                VipTier.parse(optionalText(value, "vipTier")), optionalDate(value, "vipExpiresAt"));
        }
    }

    record ManagedPlayer(UUID playerId, String mcid) {
        static ManagedPlayer fromJson(JsonObject value) {
            String mcid = optionalText(value, "mcid");
            return new ManagedPlayer(UUID.fromString(value.get("userUuid").getAsString()), mcid == null ? "" : mcid);
        }
    }

    record BanState(
        UUID playerId,
        String mcid,
        int revision,
        boolean banned,
        boolean active,
        boolean indefinite,
        OffsetDateTime expiresAtUtc,
        String reason
    ) {
        BanState(UUID playerId, boolean active, boolean indefinite, OffsetDateTime expiresAtUtc, String reason) {
            this(playerId, "", 0, active, active, indefinite, expiresAtUtc, reason);
        }

        static BanState fromJson(JsonObject value) {
            boolean active = value.has("isActive") && value.get("isActive").getAsBoolean();
            boolean banned = value.has("isBanned") ? value.get("isBanned").getAsBoolean() : active;
            String mcid = optionalText(value, "mcid");
            return new BanState(
                UUID.fromString(value.get("userUuid").getAsString()),
                mcid == null ? "" : mcid,
                value.has("revision") ? value.get("revision").getAsInt() : 0,
                banned,
                active,
                value.has("isIndefinite") && value.get("isIndefinite").getAsBoolean(),
                optionalDate(value, "expiresAtUtc"),
                optionalText(value, "reason"));
        }
    }

    record EditDrain(UUID editSessionId, UUID accountId, UUID userUuid, boolean safeToDisconnect) {
        static EditDrain fromJson(JsonObject value) {
            return new EditDrain(
                UUID.fromString(value.get("editSessionId").getAsString()),
                UUID.fromString(value.get("accountId").getAsString()),
                UUID.fromString(value.get("userUuid").getAsString()),
                value.has("safeToDisconnect") && value.get("safeToDisconnect").getAsBoolean());
        }
    }

    static boolean isNotFound(Throwable failure) {
        return isStatus(failure, 404);
    }

    static boolean isStatus(Throwable failure, int statusCode) {
        NetworkApiException apiFailure = findHttpFailure(failure);
        return apiFailure != null && apiFailure.statusCode == statusCode;
    }

    static NetworkApiException findHttpFailure(Throwable failure) {
        Throwable cause = failure;
        while (cause != null && cause.getCause() != null && !(cause instanceof NetworkApiException)) {
            cause = cause.getCause();
        }
        return cause instanceof NetworkApiException apiFailure ? apiFailure : null;
    }

    private static String optionalText(JsonObject value, String name) {
        return value.has(name) && !value.get(name).isJsonNull() ? value.get(name).getAsString() : null;
    }

    private static OffsetDateTime optionalDate(JsonObject value, String name) {
        String raw = optionalText(value, name);
        return raw == null || raw.isBlank() ? null : OffsetDateTime.parse(raw);
    }

    static final class NetworkApiException extends IllegalStateException {
        private final int statusCode;

        private NetworkApiException(int statusCode, boolean databaseUnavailable) {
            super("Network API returned HTTP " + statusCode
                + (databaseUnavailable ? " (Database unavailable)" : ""));
            this.statusCode = statusCode;
        }

        int statusCode() {
            return statusCode;
        }
    }
}
