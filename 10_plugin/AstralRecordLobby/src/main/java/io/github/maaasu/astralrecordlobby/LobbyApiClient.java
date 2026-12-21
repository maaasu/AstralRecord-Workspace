package io.github.maaasu.astralrecordlobby;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.bukkit.configuration.file.FileConfiguration;

import java.net.URI;
import java.net.Socket;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedTrustManager;

final class LobbyApiClient {
    private final Gson gson = new Gson();
    private final HttpClient client;
    private final String baseUrl;
    private final String apiKey;
    private final Duration timeout;

    LobbyApiClient(FileConfiguration config) {
        this(
            config.getString("api.baseUrl", "http://127.0.0.1:5261"),
            config.getString("api.apiKey", ""),
            config.getInt("api.timeoutMillis", 3000),
            config.getBoolean("api.allowInsecureTls", false));
    }

    LobbyApiClient(String baseUrl, String apiKey, int timeoutMillis, boolean allowInsecureTls) {
        this.baseUrl = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
        this.apiKey = apiKey == null ? "" : apiKey;
        this.timeout = Duration.ofMillis(Math.max(500, timeoutMillis));
        HttpClient.Builder builder = HttpClient.newBuilder()
            .connectTimeout(timeout)
            .followRedirects(HttpClient.Redirect.NORMAL);
        if (allowInsecureTls) {
            builder.sslContext(createInsecureSslContext());
        }
        client = builder.build();
    }

    Admission getAdmission(UUID uuid) {
        return getAdmission(uuid, null);
    }

    Admission getAdmission(UUID uuid, String serverId) {
        String path = "/api/network/admissions/" + uuid;
        if (serverId != null && !serverId.isBlank()) {
            path += "?serverId=" + URLEncoder.encode(serverId.trim(), StandardCharsets.UTF_8);
        }
        JsonObject json = gson.fromJson(send("GET", path, null), JsonObject.class);
        return parseAdmission(json);
    }

    static Admission parseAdmission(JsonObject json) {
        return new Admission(
            json.has("settingsInitialized") && json.get("settingsInitialized").getAsBoolean()
                && json.has("channelKnown") && json.get("channelKnown").getAsBoolean()
                && json.get("admitted").getAsBoolean(),
            json.get("permission").getAsInt(),
            json.has("denyReason") && !json.get("denyReason").isJsonNull()
                ? json.get("denyReason").getAsString() : null,
            optionalString(json, "vipTier"), optionalString(json, "vipExpiresAt"));
    }

    /** 未削除アカウントの一覧を取得します。null・不正応答は未保有として扱いません。 */
    List<AccountSummary> getAccounts(UUID playerId) {
        JsonArray array = gson.fromJson(send("GET", "/api/account?user_id=" + playerId, null), JsonArray.class);
        if (array == null) throw new IllegalStateException("Account list response is null");
        List<AccountSummary> accounts = new ArrayList<>();
        array.forEach(value -> accounts.add(AccountSummary.fromJson(value.getAsJsonObject())));
        return List.copyOf(accounts);
    }

    /** 作成操作時だけ、未登録Minecraftユーザーを登録します。既存ユーザーは変更しません。 */
    void ensureUser(UUID playerId, String minecraftName, String globalIp) {
        HttpResponse<String> response = request("GET", "/api/user/" + playerId, null);
        if (response.statusCode() == 200) return;
        if (response.statusCode() != 404) requireSuccess(response);
        JsonObject body = new JsonObject();
        String now = java.time.Instant.now().toString();
        body.addProperty("uuid", playerId.toString());
        body.addProperty("mcid", minecraftName);
        body.addProperty("joinDate", now);
        body.addProperty("lastJoinDate", now);
        body.addProperty("globalIp", globalIp);
        body.addProperty("createdBy", playerId.toString());
        HttpResponse<String> created = request("POST", "/api/user", body.toString());
        // 同時に初回登録が行われた場合、APIの既存ユーザー判定を受け入れます。
        if (created.statusCode() != 409) requireSuccess(created);
    }

    /** 初回用スロット0へ通常アカウントを作ります。自動再送は行いません。 */
    AccountSummary createAccount(UUID playerId, String minecraftName) {
        JsonObject body = new JsonObject();
        body.addProperty("userId", playerId.toString());
        body.addProperty("accountName", minecraftName);
        body.addProperty("slotIndex", 0);
        body.addProperty("mode", 0);
        body.addProperty("createdBy", playerId.toString());
        return AccountSummary.fromJson(gson.fromJson(send("POST", "/api/account", body.toString()), JsonObject.class));
    }

    /** 作成済みアカウントを選択し、admissionが参照するuser.accountIdを初期化します。 */
    void selectAccount(UUID playerId, UUID accountId) {
        JsonObject body = new JsonObject();
        body.addProperty("accountId", accountId.toString());
        body.addProperty("updatedBy", playerId.toString());
        send("PUT", "/api/user/" + playerId, body.toString());
    }

    /** RPGと同じAPIで、接続中のMinecraft本人に対する一回限りのコードを発行します。 */
    WebLoginCode issueWebLoginCode(UUID playerId, String minecraftName, String serverId) {
        JsonObject body = new JsonObject();
        body.addProperty("userUuid", playerId.toString());
        body.addProperty("mcid", minecraftName);
        body.addProperty("serverId", serverId);
        body.addProperty("requestedAt", Instant.now().toString());

        JsonObject response = gson.fromJson(send("POST", "/api/web-auth/challenges", body.toString()), JsonObject.class);
        String code = response.get("loginCode").getAsString();
        Instant expiresAt = Instant.parse(response.get("expiresAt").getAsString());
        URI url = URI.create(response.get("loginUrl").getAsString());
        if (code.isBlank() || !expiresAt.isAfter(Instant.now()) || url.getHost() == null
            || !"https".equalsIgnoreCase(url.getScheme())) {
            throw new IllegalStateException("Invalid web login challenge response");
        }
        return new WebLoginCode(code, expiresAt, url);
    }

    record WebLoginCode(String code, Instant expiresAt, URI loginUrl) {}

    /** Register this Lobby boot as a participant in player edit drains. */
    void registerRuntimeServer(String serverId, UUID serverSessionId) {
        JsonObject body = new JsonObject();
        body.addProperty("serverSessionId", serverSessionId.toString());
        body.addProperty("role", "LOBBY");
        send("PUT", "/api/player-admin/runtime/servers/" +
            URLEncoder.encode(serverId, StandardCharsets.UTF_8), body.toString());
    }

    /** Fetch all nonterminal drains addressed to this process boot. */
    List<EditDrain> getEditDrains(String serverId, UUID serverSessionId) {
        String path = "/api/player-admin/runtime/servers/" +
            URLEncoder.encode(serverId, StandardCharsets.UTF_8) + "/drains?server_session_id=" + serverSessionId;
        JsonArray values = gson.fromJson(send("GET", path, null), JsonArray.class);
        if (values == null) throw new IllegalStateException("Player edit drain response is null");
        List<EditDrain> drains = new ArrayList<>();
        values.forEach(value -> drains.add(EditDrain.fromJson(value.getAsJsonObject())));
        return List.copyOf(drains);
    }

    /** Record a positive offline and saved acknowledgement for this Lobby boot. */
    void acknowledgeEditDrain(String serverId, UUID serverSessionId, EditDrain drain, UUID ackId) {
        JsonObject body = new JsonObject();
        body.addProperty("serverId", serverId);
        body.addProperty("serverSessionId", serverSessionId.toString());
        body.addProperty("accountId", drain.accountId().toString());
        body.addProperty("userUuid", drain.userUuid().toString());
        body.addProperty("saved", true);
        body.addProperty("offline", true);
        body.addProperty("ackId", ackId.toString());
        send("POST", "/api/player-admin/runtime/edit-sessions/" + drain.editSessionId() +
            "/drain-ack", body.toString());
    }

    void publishDiscordChat(String serverId, String authorName, String message) {
        JsonObject body = new JsonObject();
        body.addProperty("messageId", UUID.randomUUID().toString());
        body.addProperty("source", "discord");
        body.addProperty("sourceServerId", serverId);
        body.addProperty("authorName", authorName);
        body.addProperty("message", message);
        send("POST", "/api/network/chat", body.toString());
    }

    ChatBatch getMinecraftChat(long afterSequence) {
        JsonObject batch = gson.fromJson(
            send("GET", "/api/network/chat?source=minecraft&afterSequence=" + Math.max(0L, afterSequence), null),
            JsonObject.class);
        String generationId = batch.get("generationId").getAsString();
        Long latestSequence = batch.has("latestSequence") && !batch.get("latestSequence").isJsonNull()
            ? Math.max(0L, batch.get("latestSequence").getAsLong()) : null;
        JsonArray array = batch.getAsJsonArray("messages");
        List<ChatMessage> messages = new ArrayList<>();
        if (array == null) return new ChatBatch(generationId, latestSequence, messages);
        array.forEach(element -> {
            JsonObject value = element.getAsJsonObject();
            messages.add(new ChatMessage(
                value.get("sequence").getAsLong(),
                value.get("sourceServerId").getAsString(),
                value.get("authorName").getAsString(),
                value.get("message").getAsString(),
                value.has("kind") ? value.get("kind").getAsString() : "chat",
                optionalUuid(value, "authorPlayerId"),
                optionalString(value, "authorMinecraftName"),
                optionalString(value, "action")));
        });
        return new ChatBatch(generationId, latestSequence, messages);
    }

    /**
     * APIが保持する有効なサーバー状態を取得する。
     *
     * @return serverIdをキーとするサーバー状態。API側で期限切れの状態は含まれない
     * @throws IllegalStateException API通信またはレスポンス解析に失敗した場合
     */
    Map<String, ServerPresence> getServers() {
        JsonArray array = gson.fromJson(send("GET", "/api/network/servers", null), JsonArray.class);
        Map<String, ServerPresence> servers = new LinkedHashMap<>();
        if (array == null) return Map.of();
        array.forEach(element -> {
            JsonObject value = element.getAsJsonObject();
            ServerPresence presence = new ServerPresence(
                value.get("serverId").getAsString(),
                value.get("state").getAsString(),
                value.get("onlineCount").getAsInt(),
                value.get("capacity").getAsInt(),
                optionalInt(value, "donorExtraPlayers"),
                optionalInt(value, "adminExtraPlayers"));
            servers.put(presence.serverId().toLowerCase(java.util.Locale.ROOT), presence);
        });
        return Map.copyOf(servers);
    }

    /**
     * JSONの省略可能な非負整数を取得する。
     *
     * @param value 読み取り元JSON
     * @param name フィールド名
     * @return フィールド値。欠落またはnullの場合は0
     */
    private static int optionalInt(JsonObject value, String name) {
        return value.has(name) && !value.get(name).isJsonNull()
            ? Math.max(0, value.get(name).getAsInt()) : 0;
    }

    /**
     * JSONの省略可能なUUID文字列を取得する。
     *
     * @param value 読み取り元JSON
     * @param name フィールド名
     * @return UUID値。欠落またはnullの場合はnull
     * @throws IllegalArgumentException UUID文字列が不正な場合
     */
    private static UUID optionalUuid(JsonObject value, String name) {
        String raw = optionalString(value, name);
        return raw == null ? null : UUID.fromString(raw);
    }

    /**
     * JSONの省略可能な文字列を取得する。
     *
     * @param value 読み取り元JSON
     * @param name フィールド名
     * @return 文字列値。欠落またはnullの場合はnull
     */
    private static String optionalString(JsonObject value, String name) {
        return value.has(name) && !value.get(name).isJsonNull()
            ? value.get(name).getAsString() : null;
    }

    private String send(String method, String path, String body) {
        HttpResponse<String> response = request(method, path, body);
        requireSuccess(response);
        return response.body();
    }

    private static void requireSuccess(HttpResponse<String> response) {
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("Network API returned HTTP " + response.statusCode());
        }
    }

    private HttpResponse<String> request(String method, String path, String body) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
            .timeout(timeout)
            .header("X-Api-Key", apiKey)
            .header("Accept", "application/json");
        if (body == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(body));
        }
        try {
            return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Network API request interrupted", exception);
        } catch (Exception exception) {
            throw new IllegalStateException("Network API request failed", exception);
        }
    }

    record AccountSummary(UUID uuid, String accountName) {
        static AccountSummary fromJson(JsonObject value) {
            if (value == null) throw new IllegalStateException("Account response is null");
            String name = value.get("accountName").getAsString();
            if (name.isBlank()) throw new IllegalStateException("Account name is blank");
            return new AccountSummary(UUID.fromString(value.get("uuid").getAsString()), name);
        }
    }

    /**
     * 開発環境の自己署名証明書を受け入れるTLSコンテキストを生成する。
     *
     * <p>このコンテキストは証明書チェーンとホスト名を検証しないため、
     * {@code api.allowInsecureTls=true} が明示された場合だけ使用する。</p>
     *
     * @return 全証明書を信頼するTLSコンテキスト
     * @throws IllegalStateException TLSコンテキストを初期化できない場合
     */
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

    record Admission(boolean admitted, int permission, String denyReason, String vipTier, String vipExpiresAt) {
        /** VIPが現在も有効か判定する。不完全・不正な応答では追加枠を与えない。 */
        boolean hasActiveVip() {
            if (!"DONER".equals(vipTier) && !"ASTRALDER".equals(vipTier)) return false;
            if (vipExpiresAt == null) return false;
            try {
                return java.time.OffsetDateTime.parse(vipExpiresAt).isAfter(java.time.OffsetDateTime.now());
            } catch (java.time.format.DateTimeParseException ignored) {
                return false;
            }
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

    record ChatMessage(
        long sequence,
        String sourceServerId,
        String authorName,
        String message,
        String kind,
        UUID authorPlayerId,
        String authorMinecraftName,
        String action
    ) {
        ChatMessage(
            long sequence,
            String sourceServerId,
            String authorName,
            String message,
            String kind,
            UUID authorPlayerId,
            String authorMinecraftName
        ) {
            this(sequence, sourceServerId, authorName, message, kind,
                authorPlayerId, authorMinecraftName, null);
        }
    }

    record ChatBatch(String generationId, Long latestSequence, List<ChatMessage> messages) {
    }

    record ServerPresence(
        String serverId,
        String state,
        int onlineCount,
        int capacity,
        int donorExtraPlayers,
        int adminExtraPlayers
    ) {

        /**
         * 指定権限で利用できる追加枠を返す。
         *
         * @param permission APIユーザー権限
         * @return 寄付者・管理者が利用できる追加人数
         */
        int extraFor(int permission) {
            return extraFor(permission, false);
        }

        /** 選択中アカウントの有効VIPを反映して接続枠を判定する。 */
        int extraFor(int permission, boolean activeVip) {
            if (permission >= 99) {
                return (int) Math.min(Integer.MAX_VALUE,
                    (long) donorExtraPlayers + adminExtraPlayers);
            }
            if (activeVip) return donorExtraPlayers;
            return 0;
        }

        /**
         * 指定権限で利用できる最大人数を返す。
         *
         * @param permission APIユーザー権限
         * @return 基本上限と追加枠の合計
         */
        int limitFor(int permission) {
            return limitFor(permission, false);
        }

        /** 選択中アカウントの有効VIPを反映して接続枠を判定する。 */
        int limitFor(int permission, boolean activeVip) {
            return (int) Math.min(Integer.MAX_VALUE,
                (long) Math.max(0, capacity) + extraFor(permission, activeVip));
        }

        /**
         * 指定権限の接続枠が満員か判定する。
         *
         * @param permission APIユーザー権限
         * @return 上限が無効、または現在人数が上限以上の場合true
         */
        boolean fullFor(int permission) {
            return fullFor(permission, false);
        }

        /** 選択中アカウントの有効VIPを反映して接続枠を判定する。 */
        boolean fullFor(int permission, boolean activeVip) {
            int limit = limitFor(permission, activeVip);
            return limit <= 0 || Math.max(0, onlineCount) >= limit;
        }

        /**
         * API状態がオンラインか判定する。
         *
         * @return onlineの場合true
         */
        boolean online() {
            return "online".equalsIgnoreCase(state);
        }
    }
}
