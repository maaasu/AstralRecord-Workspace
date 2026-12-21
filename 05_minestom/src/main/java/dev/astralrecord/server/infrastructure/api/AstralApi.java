package dev.astralrecord.server.infrastructure.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonNull;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.account.ProgressionBuild;
import dev.astralrecord.server.feature.account.ProgressionPreset;
import dev.astralrecord.server.feature.inventory.persistence.ProgressionInventory;
import dev.astralrecord.server.feature.account.character.CharacterLoad;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.inventory.persistence.SkillTreeRelockSettlement;
import dev.astralrecord.server.feature.economy.mail.MailService;
import dev.astralrecord.server.feature.player.setting.PlayerSettings;
import dev.astralrecord.server.feature.skill.SkillDefinition;
import dev.astralrecord.server.feature.skill.SkillLoadout;
import dev.astralrecord.server.feature.skill.tree.view.SkillTreeDisplays;
import dev.astralrecord.server.feature.skill.tree.view.SkillTreeViewEvaluation;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.infrastructure.master.RuntimeFilebaseCategory;
import dev.astralrecord.server.infrastructure.perf.Perf;
import dev.astralrecord.server.infrastructure.perf.PerfSection;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

/** Devから既存APIへ接続し、ゲーム進行は版付きスナップショットで更新する。 */
public final class AstralApi {
    private static final System.Logger LOG = System.getLogger(AstralApi.class.getName());
    private static final String RUNTIME_FILEBASE = "master-data/runtime-filebase";
    record Reply(int status, String body) {}
    interface Transport { Reply send(HttpRequest request) throws IOException, InterruptedException; }
    private final Transport transport;
    private final ApiConnectionStatus connection = new ApiConnectionStatus();
    private final ApiConnectionStatus placementConnection = new ApiConnectionStatus();
    private final String apiKey;
    private final URI api;
    private final URI placements;
    private final String placementWriteKey;
    private final String builderDevKey;
    private final HttpClient httpClient;
    private final String serverId;
    private final String channelName;
    private final String placementEnvironment;
    private final MessageCatalog messages;
    private final JsonObject pack;
    private final Path configDirectory;
    private final FieldDeathExperienceSave fieldDeathExperience = new FieldDeathExperienceSave(this);
    private final Set<UUID> skillTreeWrites = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private volatile CharacterRuntime runtime;

    /** 明示された隔離プレビューが、外部の共有データに接続しないための前提。 */
    public boolean usesNumericLoopbackEndpoints() {
        return numericLoopback(api) && numericLoopback(placements);
    }

    private static boolean numericLoopback(URI address) {
        String host = address.getHost();
        return "127.0.0.1".equals(host) || "[::1]".equals(host);
    }

    public AstralApi(Path serverRoot) throws IOException {
        this(serverRoot, null);
    }

    AstralApi(Path serverRoot, Transport local) throws IOException {
        Path config = serverRoot.resolve("config");
        configDirectory = config;
        JsonObject settings = readObject(config.resolve("api.json"));
        api = endpoint(settings.get("api_base").getAsString());
        placements = endpoint(settings.get("placement_base").getAsString());
        apiKey = settings.get("api_key").getAsString();
        serverId = validatedSetting(settings, "server_id", "", "[A-Za-z0-9][A-Za-z0-9_-]{0,63}");
        if (serverId.equalsIgnoreCase("Dev2") && !serverId.equals("Dev2")) {
            throw new IOException("server_id の Dev2 は大文字小文字を区別します");
        }
        channelName = validatedSetting(settings, "channel_name", serverId, "[A-Za-z0-9][A-Za-z0-9_.-]{0,63}");
        placementEnvironment = placementEnvironment(settings, serverId);
        JsonElement placementKey = settings.get("placement_write_key");
        placementWriteKey = placementKey == null || placementKey.isJsonNull() ? "" : placementKey.getAsString();
        JsonElement devKeyElement = settings.get("builder_dev_key");
        builderDevKey = devKeyElement == null || devKeyElement.isJsonNull() ? "" : devKeyElement.getAsString();
        if (placementWriteKey.chars().anyMatch(character -> character < 32 || character > 126)) {
            throw new IOException("Dev 配置の更新キーの形式が不正です");
        }
        if (apiKey.isBlank()) throw new IOException("APIの認証情報が空です");
        messages = MessageCatalog.load(serverRoot);
        pack = readObject(config.resolve("resource-pack.json"));
        JavaPackDistribution.validateConfig(pack);
        HttpClient http = local == null ? https(config) : null;
        this.httpClient = http;
        Transport raw = local == null ? request -> {
            var response = http.send(request, HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofString(), 64L * 1024 * 1024));
            return new Reply(response.statusCode(), response.body());
        } : local;
        transport = request -> {
            var endpoint = request.uri();
            boolean shared = !api.relativize(endpoint).isAbsolute();
            boolean placement = !placements.relativize(endpoint).isAbsolute();
            if (!shared && !placement) return raw.send(request);
            var status = placement && (!shared || placements.getPath().length() > api.getPath().length())
                    ? placementConnection : connection;
            try {
                var reply = raw.send(request);
                status.response(reply.status());
                return reply;
            } catch (IOException failure) {
                status.transportError(failure);
                throw failure;
            }
        };
    }

    static String placementEnvironment(JsonObject settings, String serverId) throws IOException {
        if (serverId.isBlank()) throw new IOException("config/api.json に server_id を明示してください");
        boolean dev = developmentServer(serverId);
        String environment = validatedSetting(settings, "placement_environment", dev ? "dev" : "", "dev|channels");
        if (!environment.equals(dev ? "dev" : "channels")) {
            throw new IOException("server_id と placement_environment が一致しません。Dev は dev、本番は channels を指定してください");
        }
        return environment;
    }

    private static boolean developmentServer(String id) {
        return "dev".equalsIgnoreCase(id) || "Dev2".equals(id);
    }

    public boolean developmentServer() { return developmentServer(serverId); }

    public String serverId() { return serverId; }
    public URI apiBaseUri() { return api; }
    public String apiKey() { return apiKey; }
    public String builderDevKey() { return builderDevKey; }
    public HttpClient httpClient() { return httpClient; }

    public ApiConnectionStatus connection() { return connection; }
    public ApiConnectionStatus placementConnection() { return placementConnection; }

    public String channelName() { return channelName; }

    private static String validatedSetting(JsonObject settings, String key, String fallback, String pattern) throws IOException {
        JsonElement value = settings.get(key);
        if (value == null || value.isJsonNull()) return fallback;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString() || !value.getAsString().matches(pattern)) {
            throw new IOException(key + " の形式が不正です");
        }
        return value.getAsString();
    }

    private static HttpClient https(Path config) throws IOException {
        try (var cert = Files.newInputStream(config.resolve("api-ca.der"))) {
            KeyStore trust = KeyStore.getInstance(KeyStore.getDefaultType());
            trust.load(null, null);
            trust.setCertificateEntry("astral-api", CertificateFactory.getInstance("X.509").generateCertificate(cert));
            TrustManagerFactory managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            managers.init(trust);
            SSLContext tls = SSLContext.getInstance("TLS");
            tls.init(null, managers.getTrustManagers(), null);
            return HttpClient.newBuilder().sslContext(tls)
                    .connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER)
                    .version(HttpClient.Version.HTTP_1_1).build();
        } catch (GeneralSecurityException error) {
            throw new IOException("APIの公開CAを読み込めません", error);
        }
    }

    private static JsonObject readObject(Path file) throws IOException {
        try {
            return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        } catch (RuntimeException error) {
            throw new IOException("設定の形式が不正です　" + file.getFileName(), error);
        }
    }

    private static URI endpoint(String value) throws IOException {
        URI uri = URI.create(value.endsWith("/") ? value : value + "/");
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
            throw new IOException("APIの接続先が不正です");
        }
        if ("https".equalsIgnoreCase(uri.getScheme())) return uri;
        if ("http".equalsIgnoreCase(uri.getScheme()) && Set.of("127.0.0.1", "localhost", "[::1]").contains(uri.getHost())) return uri;
        throw new IOException("APIはHTTPSまたはループバックを指定してください");
    }

    private JsonElement get(URI base, String path, boolean allowMissing) throws IOException {
        var request = HttpRequest.newBuilder(base.resolve(path)).header("X-Api-Key", apiKey)
                .timeout(Duration.ofSeconds(20)).GET().build();
        return send(request, allowMissing);
    }

    private JsonElement send(HttpRequest request, boolean allowMissing) throws IOException {
        return send(request, allowMissing, false);
    }

    private enum RejectionMode { SNAPSHOT, HTTP, OPERATION, RETRYABLE_READ }

    private JsonElement send(HttpRequest request, boolean allowMissing, boolean allowCreated) throws IOException {
        return send(request, allowMissing, allowCreated, RejectionMode.SNAPSHOT);
    }

    private static PerfSection apiSection(HttpRequest request) {
        String method = request.method().toLowerCase(java.util.Locale.ROOT);
        String path = request.uri().getPath();
        String bucket = "root";
        if (path != null) {
            for (String segment : path.split("/")) {
                if (segment.isEmpty() || "api".equalsIgnoreCase(segment)) continue;
                bucket = segment;
                break;
            }
        }
        return Perf.section("api." + method + "." + bucket);
    }

    private JsonElement send(HttpRequest request, boolean allowMissing, boolean allowCreated,
                             RejectionMode mode) throws IOException {
        PerfSection section = apiSection(request);
        long perfStarted = section.start();
        try {
            var result = transport.send(request);
            // 明示的に選んだ参加必須の読み取りだけ、一時的なゲートウェイ応答から一度復旧を試みる。
            if (mode == RejectionMode.RETRYABLE_READ && "GET".equals(request.method())
                    && (result.status() == 502 || result.status() == 503 || result.status() == 504)
                    && !Thread.currentThread().isInterrupted()) {
                result = transport.send(request);
            }
            if (allowMissing && result.status() == 404) return null;
            if (result.status() == 409 && (mode == RejectionMode.SNAPSHOT || mode == RejectionMode.RETRYABLE_READ)) {
                String body = result.body();
                boolean lost = body.contains("Player session no longer owns state persistence") ||
                        body.contains("Player admin edit blocks gameplay snapshots") ||
                        body.contains("Only a pre-existing gameplay session may complete");
                boolean staleInventory = body.contains("Inventory entry baseline snapshot is stale.") ||
                        body.contains("Inventory metadata snapshot is stale.") ||
                        body.contains("Inventory entry snapshot is stale.");
                boolean staleControls = body.contains("accountControls section conflicts with current state.");
                throw new SnapshotConflict("保存対象の版または保存権限が変更されました", lost, staleInventory,
                        false, staleControls, rejectedAccountProgress(body));
            }
            if (result.status() == 409 && mode == RejectionMode.OPERATION)
                return JsonParser.parseString(result.body());
            if (result.status() == 404 && mode == RejectionMode.OPERATION
                    && request.uri().getPath().startsWith("/api/pet/accounts/")
                    && !"GET".equals(request.method())) {
                var rejected = petMissingReceipt(result.body());
                if (rejected != null) return rejected;
            }
            if ((mode == RejectionMode.SNAPSHOT || mode == RejectionMode.RETRYABLE_READ) && retryableStatus(result.status()))
                throw new ApiServerException(result.status(), "APIがHTTP " + result.status() + "を返しました");
            if (result.status() >= 400 && result.status() < 500) throw new RequestRejected(result.status());
            if (result.status() != 200 && !(allowCreated && result.status() == 201)) {
                if (ApiServerException.isServerOrTransientStatus(result.status())) {
                    throw new ApiServerException(result.status(), "APIがHTTP " + result.status() + "を返しました");
                }
                throw new IOException("APIがHTTP " + result.status() + "を返しました");
            }
            return JsonParser.parseString(result.body());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("API通信が中断されました", interrupted);
        } catch (RuntimeException invalid) {
            throw new IOException("API応答の形式が不正です", invalid);
        } finally {
            section.stop(perfStarted);
        }
    }

    private static JsonObject petMissingReceipt(String body) {
        try {
            JsonObject receipt = JsonParser.parseString(body).getAsJsonObject();
            String failure = receipt.get("failure").getAsString();
            return Set.of("account_not_found", "egg_not_found", "pet_not_found", "master_not_found").contains(failure)
                    ? receipt : null;
        } catch (RuntimeException invalid) {
            // 応答本文が想定 JSON でない場合は通常の HTTP エラーとして扱う。
            return null;
        }
    }

    private static boolean rejectedAccountProgress(String body) {
        try {
            var problem = JsonParser.parseString(body).getAsJsonObject();
            return new JsonPrimitive(409).equals(problem.get("status"))
                    && new JsonPrimitive("Player state snapshot conflict").equals(problem.get("title"))
                    && new JsonPrimitive("accountProgress section conflicts with current state.").equals(problem.get("detail"));
        } catch (RuntimeException invalid) {
            // 応答本文が想定 JSON でない場合は通常の競合エラーとして扱う。
            return false;
        }
    }

    public static final class SnapshotConflict extends IOException {
        private final boolean authorityLost;
        private final boolean staleInventory;
        private final boolean selectionChanged;
        private final boolean staleControls;
        private final boolean rejectedProgress;

        public SnapshotConflict(String message) { this(message, false, false, false, false); }

        private SnapshotConflict(String message, boolean authorityLost, boolean staleInventory, boolean selectionChanged,
                                 boolean staleControls) {
            this(message, authorityLost, staleInventory, selectionChanged, staleControls, false);
        }

        private SnapshotConflict(String message, boolean authorityLost, boolean staleInventory, boolean selectionChanged,
                                 boolean staleControls, boolean rejectedProgress) {
            super(message);
            this.authorityLost = authorityLost;
            this.staleInventory = staleInventory;
            this.selectionChanged = selectionChanged;
            this.staleControls = staleControls;
            this.rejectedProgress = rejectedProgress;
        }

        public boolean staleInventoryVersion() { return staleInventory; }
        public boolean staleControlsVersion() { return staleControls; }
        public boolean selectionChanged() { return selectionChanged; }
        public boolean authorityLost() { return authorityLost; }
    }

    public static final class RequestRejected extends IOException {
        private final int status;

        RequestRejected(int status) {
            super("APIがHTTP " + status + "を返しました");
            this.status = status;
        }

        public int status() { return status; }
    }

    public JsonElement guideRequest(String method, String path, JsonObject body) throws IOException {
        if (!path.matches("guide|account-guide/[0-9a-fA-F-]{36}(?:/steps/complete|/guides/[a-zA-Z0-9_-]+/completion-reward(?:/claim)?)?"))
            throw new IOException("不明なガイドAPI要求です");
        return featureRequest(method, path, body, false);
    }

    public String welcomeTutorialStatus(UUID accountId) throws IOException {
        return responseObject(get(api, "mail/welcome-tutorial-status?account_id=" + accountId, false))
                .get("status").getAsString();
    }

    public JsonObject petRequest(String method, String path, JsonObject body) throws IOException {
        String uuid = "[0-9a-fA-F-]{36}";
        if (!path.matches("pet/(?:master|instances/" + uuid + "|accounts/" + uuid
                + "(?:/operations/" + uuid + "|/eggs|/admin-grants|/breed|/equipped|/" + uuid
                + "/(?:hatch|progress|revive|rename))?)"))
            throw new IOException("不明なペットAPI要求です");
        return responseObject(featureRequest(method, path, body, true));
    }

    /** メールに添付された既存ペットを、当該キャラクターに限定して照会する。 */
    public JsonObject loadOwnedPetInstance(UUID accountId, UUID instanceId) throws IOException {
        return responseObject(featureRequest("GET", "pet/instances/" + instanceId + "?account_id=" + accountId,
                null, true));
    }

    /** アカウントの確定済みVIP期間を照会する。日次付与や残高変更は行わない。 */
    public JsonObject loadAccountBenefits(UUID accountId) throws IOException {
        return responseObject(get(api, "account/" + java.util.Objects.requireNonNull(accountId) + "/benefits", false));
    }

    public JsonObject channelBoostSnapshot() throws IOException {
        return responseObject(get(api, "channel-boosts", false));
    }

    public JsonObject channelBoostEvents(long after) throws IOException {
        return responseObject(get(api, "channel-boosts/events?after=" + after, false));
    }

    public JsonObject activateChannelBoost(String channelId, JsonObject body) throws IOException {
        if (!channelId.matches("[a-z0-9][a-z0-9_.-]{0,63}"))
            throw new IOException("チャンネルIDが不正です");
        return responseObject(featureRequest("POST", "channel-boosts/" + channelId + "/activate", body, true));
    }

    public JsonObject applyEquipmentNexusOperation(UUID operationId, UUID accountId, UUID equipmentInstanceId,
                                                   UUID bookInstanceId, String operationType,
                                                   UUID returnInventoryId, Integer returnSlotIndex)
            throws IOException {
        var body = new JsonObject();
        body.addProperty("operationId", java.util.Objects.requireNonNull(operationId).toString());
        body.addProperty("accountId", java.util.Objects.requireNonNull(accountId).toString());
        body.addProperty("equipmentInstanceId", java.util.Objects.requireNonNull(equipmentInstanceId).toString());
        body.addProperty("bookInstanceId", java.util.Objects.requireNonNull(bookInstanceId).toString());
        body.addProperty("operationType", java.util.Objects.requireNonNull(operationType));
        if (returnInventoryId != null) body.addProperty("returnInventoryId", returnInventoryId.toString());
        if (returnSlotIndex != null) body.addProperty("returnSlotIndex", returnSlotIndex);
        return responseObject(featureRequest("POST", "equipment/nexus-operations", body, true));
    }

    public JsonObject findEquipmentNexusOperation(UUID operationId, UUID accountId) throws IOException {
        var found = get(api, "equipment/nexus-operations/" + java.util.Objects.requireNonNull(operationId)
                + "?account_id=" + java.util.Objects.requireNonNull(accountId), true);
        if (found == null) return null;
        return responseObject(found);
    }

    private JsonElement featureRequest(String method, String path, JsonObject body, boolean operationReceipt)
            throws IOException {
        if (!Set.of("GET", "POST", "PUT").contains(method) || "GET".equals(method) != (body == null))
            throw new IOException("API要求のメソッドと本文が一致しません");
        var builder = HttpRequest.newBuilder(api.resolve(path)).header("X-Api-Key", apiKey)
                .timeout(Duration.ofSeconds(8));
        if (body != null) builder.header("Content-Type", "application/json");
        return send(builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body.toString())).build(), false, true,
                operationReceipt ? RejectionMode.OPERATION : RejectionMode.HTTP);
    }

    private static JsonObject responseObject(JsonElement value) throws IOException {
        if (value == null || !value.isJsonObject()) throw new IOException("API応答の形式が不正です");
        return value.getAsJsonObject();
    }

    public static final class CommerceRejected extends IOException {
        private final int status;
        private final String code;

        CommerceRejected(int status, String code) {
            super("決済APIがHTTP " + status + "を返しました");
            this.status = status;
            this.code = code;
        }

        public int status() { return status; }
        public String code() { return code; }
    }

    public static final class CommerceUncertain extends IOException {
        public CommerceUncertain(String message) { super(message); }
        public CommerceUncertain(String message, Throwable cause) { super(message, cause); }
    }

    public JsonElement commerceGet(String path) throws IOException {
        return commerce(commerceRequest(path).GET().build(), false);
    }

    public JsonObject commercePost(String path, JsonObject body) throws IOException {
        var request = commerceRequest(path).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
        var result = commerce(request, true);
        if (!result.isJsonObject()) throw new CommerceUncertain("決済の確定応答が不正です");
        return result.getAsJsonObject();
    }

    private HttpRequest.Builder commerceRequest(String path) throws IOException {
        try {
            String relative = path.startsWith("/api/") ? path.substring(5) : path;
            URI target = URI.create(relative);
            if (target.isAbsolute() || target.getRawAuthority() != null || target.getRawFragment() != null
                    || !target.getRawPath().matches("market/[a-zA-Z0-9/-]+|trade/commit"))
                throw new IOException("不明な決済API要求です");
            return HttpRequest.newBuilder(api.resolve(target)).header("X-Api-Key", apiKey)
                    .timeout(Duration.ofSeconds(8));
        } catch (IllegalArgumentException invalid) {
            throw new IOException("決済APIの要求形式が不正です", invalid);
        }
    }

    private JsonElement commerce(HttpRequest request, boolean writes) throws IOException {
        try {
            var reply = transport.send(request);
            if (reply.status() >= 400 && reply.status() < 500 && !retryableStatus(reply.status()))
                throw new CommerceRejected(reply.status(), commerceCode(reply.body()));
            if (reply.status() != 200 && reply.status() != 201) {
                if (ApiServerException.isServerOrTransientStatus(reply.status())) {
                    throw new ApiServerException(reply.status(), "決済APIがHTTP " + reply.status() + "を返しました");
                }
                throw new IOException("決済APIがHTTP " + reply.status() + "を返しました");
            }
            return JsonParser.parseString(reply.body());
        } catch (CommerceRejected rejected) {
            throw rejected;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            if (writes) throw new CommerceUncertain("決済の確定結果を確認できません", interrupted);
            throw new IOException("決済情報の取得が中断されました", interrupted);
        } catch (IOException | RuntimeException unavailable) {
            if (writes) throw new CommerceUncertain("決済の確定結果を確認できません", unavailable);
            throw new IOException("決済情報を取得できません", unavailable);
        }
    }

    private static boolean retryableStatus(int status) {
        return status == 408 || status == 425 || status == 429;
    }

    private static String commerceCode(String body) {
        try {
            var problem = JsonParser.parseString(body).getAsJsonObject();
            for (String key : List.of("code", "title")) {
                var value = problem.get(key);
                if (value != null && value.isJsonPrimitive()) return value.getAsString();
            }
        } catch (RuntimeException ignored) {
            // レスポンス本文を画面・ログへ出さず、HTTP ステータスで処理する。
        }
        return "";
    }

    JsonElement managementRequest(
            String method, String path, JsonObject body, boolean allowMissing, Map<String, String> headers)
            throws IOException {
        var request = HttpRequest.newBuilder(api.resolve(path))
                .header("X-Api-Key", apiKey)
                .timeout(Duration.ofSeconds(10));
        headers.forEach(request::header);
        if (body != null) request.header("Content-Type", "application/json");
        var payload = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body.toString());
        return send(request.method(method, payload).build(), allowMissing, method.equals("POST"));
    }

    /** 開発環境向けに対象ソース限定の高速差分シードを API へ要求する。 */
    public JsonObject seedMasterData(List<String> sources) throws IOException {
        var path = new StringBuilder("master-data/seed?mode=diff");
        if (sources != null && !sources.isEmpty()) {
            String joined = String.join(",", sources.stream()
                    .filter(s -> s != null && !s.isBlank())
                    .map(String::trim)
                    .toList());
            if (!joined.isEmpty()) {
                path.append("&sources=").append(URLEncoder.encode(joined, StandardCharsets.UTF_8));
            }
        }
        var request = HttpRequest.newBuilder(api.resolve(path.toString()))
                .timeout(Duration.ofSeconds(30))
                .header("X-Api-Key", apiKey)
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        JsonElement response = send(request, false, false, RejectionMode.HTTP);
        if (response == null || !response.isJsonObject()) {
            throw new IOException("マスターデータシードの応答が不正です");
        }
        JsonObject obj = response.getAsJsonObject();
        JsonElement status = obj.get("status");
        if (status == null || !status.isJsonPrimitive() || !"SUCCEEDED".equals(status.getAsString())) {
            String err = obj.has("errorMessage") && obj.get("errorMessage").isJsonPrimitive()
                    ? obj.get("errorMessage").getAsString() : "unknown";
            throw new IOException("マスターデータシードに失敗しました: " + err);
        }
        return obj;
    }

    public JsonElement readMaster(String relativePath) throws IOException {
        URI uri = URI.create(relativePath);
        if (uri.isAbsolute() || uri.getRawAuthority() != null || uri.getFragment() != null ||
                !uri.getRawPath().matches("master-data/(health|runtime-filebase)|(?:Class|Item|Skill)/details|"
                        + "fishing/(?:fish|rules|areas)|Mob(?:/[a-zA-Z0-9_-]+)?|Loot/(?:pool|table)|(?:enchant|seteffect)/[a-zA-Z0-9_-]+")) {
            throw new IOException("不明なマスターデータ要求です");
        }
        if (!RUNTIME_FILEBASE.equals(uri.getRawPath())) return get(api, relativePath, false);

        var directories = Arrays.stream(RuntimeFilebaseCategory.values())
                .map(RuntimeFilebaseCategory::directory).toList();
        var query = new StringBuilder(RUNTIME_FILEBASE).append("?scope=dev");
        for (String directory : directories) {
            query.append("&category=").append(URLEncoder.encode(directory, StandardCharsets.UTF_8));
        }
        String path = query.toString();
        try {
            return getRuntimeFilebase(path, directories);
        } catch (HttpTimeoutException first) {
            if (Thread.currentThread().isInterrupted()) throw first;
            LOG.log(System.Logger.Level.WARNING, "マスターデータ要求 " + RUNTIME_FILEBASE
                    + " がタイムアウトしたため、1回再試行します。");
            try {
                return getRuntimeFilebase(path, directories);
            } catch (IOException failed) {
                if (failed != first) failed.addSuppressed(first);
                throw failed;
            }
        }
    }

    private JsonObject getRuntimeFilebase(String path, List<String> directories) throws IOException {
        JsonElement result;
        try {
            result = get(api, path, false);
        } catch (RequestRejected rejected) {
            if (rejected.status() == 400 && path.contains("?scope=dev&")) {
                try {
                    result = get(api, path.replace("?scope=dev&", "?scope=dev2&"), false);
                } catch (RequestRejected fallbackRejected) {
                    if (fallbackRejected.status() != 400) throw fallbackRejected;
                    throw new IOException("runtime-filebase のカテゴリ要求を共有APIが拒否しました（HTTP 400）。API と Dev のカテゴリ定義を確認してください", fallbackRejected);
                }
            } else if (rejected.status() != 400) {
                throw rejected;
            } else {
                throw new IOException("runtime-filebase のカテゴリ要求を共有APIが拒否しました（HTTP 400）。API と Dev のカテゴリ定義を確認してください", rejected);
            }
        }
        if (!(result instanceof JsonObject snapshot) || !(snapshot.get("categories") instanceof JsonArray categories)
                || categories.asList().stream().anyMatch(category -> !(category instanceof JsonPrimitive value) || !value.isString())) {
            throw new IOException("共有APIが runtime-filebase のカテゴリ一覧を返しません。Dev のカテゴリ指定に対応した API へ更新してください");
        }
        var missing = directories.stream().filter(directory -> !categories.contains(new JsonPrimitive(directory))).toList();
        if (!missing.isEmpty()) {
            throw new IOException("共有APIが Dev に必要なマスターのカテゴリを返しませんでした: " + String.join(", ", missing));
        }
        return snapshot;
    }

    public PlayerSettings loadPlayerSettings(UUID player) throws IOException {
        return new PlayerSettings(player, playerSkillSettings(player));
    }

    public JsonObject savePlayerSettings(UUID player, UUID account, UUID lease, UUID operation, JsonObject section) throws IOException {
        if (!player.toString().equals(section.get("userId").getAsString())) throw new IOException("設定の所有者が一致しません");
        JsonObject sections = new JsonObject();
        sections.add("playerSettings", section);
        return submitSnapshot(player, account, lease, operation, sections);
    }

    public JsonArray playerSkillSettings(UUID playerId) throws IOException {
        if (readWithOneGatewayRetry("player-setting?user_id=" + playerId, false) instanceof JsonArray settings)
            return settings;
        throw new IOException("プレイヤー設定の応答形式が不正です");
    }

    public JsonObject resourcePackManifest() throws IOException {
        if (get(api, "resource-packs/manifest", false) instanceof JsonObject manifest) return manifest;
        throw new IOException("リソースパック配信情報の応答形式が不正です");
    }

    /** 参加時に検証した同一世代の解放状態へ、本人の現在のポイント・職業条件を適用します。 */
    public Set<String> runtimeSkillPermissions(CharacterState character, UUID leaseId) throws IOException {
        var currentRuntime = runtime;
        if (currentRuntime == null || !character.gameplay()
                || !currentRuntime.valid(character.playerId(), character.accountId(), leaseId)) return Set.of();
        var progress = inventoryAccount(character.playerId(), character.accountId());
        try {
            if (!character.classId().equalsIgnoreCase(progress.get("classId").getAsString())
                    || character.level() != progress.get("level").getAsInt()
                    || character.classLevel() != progress.get("classLevel").getAsInt()) return Set.of();
            return currentRuntime.skillPermissions(character.playerId(), character.accountId(), leaseId, progress);
        } catch (RuntimeException invalid) {
            throw new IOException("スキルツリー評価に必要なキャラクター情報が不正です", invalid);
        }
    }

    /** Gated display only: never writes to the skill-tree store. Call off the game thread. */
    public Optional<SkillTreeDisplays.Evaluated> readSkillTreePreview(CharacterState character, UUID leaseId) throws IOException {
        var source = runtime;
        if (source == null || !character.gameplay() || !characterRuntimeReady()
                || !source.valid(character.playerId(), character.accountId(), leaseId)) return Optional.empty();
        var selected = readSkillTreeProgress(character);
        if (runtime != source || selected.isEmpty()) return Optional.empty();
        source.cacheSkillTreeProgress(character.playerId(), character.accountId(), leaseId, selected.get());
        return source.skillTreePreview(character.playerId(), character.accountId(), leaseId, selected.get());
    }

    public Optional<SkillTreeViewEvaluation.InitialPoints> skillTreeInitialPoints() {
        return Optional.ofNullable(runtime).map(CharacterRuntime::skillTreeInitialPoints);
    }

    public record SkillTreeOffer(String generation, int version, SkillTreeViewEvaluation.UnlockOptions options) {}

    public enum SkillTreeUnlockResult { REJECTED, SETTLING, APPLIED, RELOAD_REQUIRED }

    public boolean skillTreeWritePending(UUID account) {
        return skillTreeWrites.contains(account);
    }

    /** 提示された画面を信用せず再判定し、アカウントごとに同時書込を1件に制限する。 */
    public SkillTreeUnlockResult commitSkillTreeSelection(CharacterState character, UUID leaseId, SkillTreeOffer offer,
            String pointClass, String status) throws IOException {
        var source = runtime;
        var account = character.accountId();
        if (source == null || !character.gameplay() || !source.valid(character.playerId(), account, leaseId))
            return SkillTreeUnlockResult.REJECTED;
        if (!skillTreeWrites.add(account)) return SkillTreeUnlockResult.SETTLING;
        try {
            var progress = readSkillTreeProgress(character);
            if (runtime != source || progress.isEmpty()) return SkillTreeUnlockResult.REJECTED;
            var validated = source.validateSkillTreeUnlock(character.playerId(), account, leaseId, progress.get(),
                    offer.version(), offer.options().nodeId(), pointClass, status);
            if (validated.isEmpty() || !offer.generation().equals(validated.get().generation()))
                return SkillTreeUnlockResult.REJECTED;
            var unlock = validated.get();
            var operation = UUID.randomUUID();
            long revision = (long) unlock.version() + 1;
            SkillTreeCommitReceipt receipt;
            try {
                receipt = saveValidatedSkillTreeUnlock(operation, revision, unlock);
            } catch (SnapshotConflict | RequestRejected rejected) {
                return SkillTreeUnlockResult.REJECTED;
            } catch (IOException uncertain) {
                source.uncertainSkillTreeWrite(account, leaseId);
                if (Thread.currentThread().isInterrupted()) throw uncertain;
                var confirmed = findSkillTreeCommit(account, operation, unlock.version() + 1, revision);
                if (confirmed.isEmpty()) return SkillTreeUnlockResult.RELOAD_REQUIRED;
                receipt = confirmed.get();
            }
            source.uncertainSkillTreeWrite(account, leaseId);
            return adoptSkillTreeUnlock(unlock, receipt)
                    ? SkillTreeUnlockResult.APPLIED : SkillTreeUnlockResult.RELOAD_REQUIRED;
        } finally {
            skillTreeWrites.remove(account);
        }
    }

    public Optional<SkillTreeDisplays.Evaluated> readSkillTreePreviewLocal(CharacterState character, UUID leaseId) {
        var source = runtime;
        if (source == null || !character.gameplay() || !characterRuntimeReady()
                || !source.valid(character.playerId(), character.accountId(), leaseId)) return Optional.empty();
        var cached = source.cachedSkillTreeProgress(character.playerId(), character.accountId(), leaseId,
                character.level(), character.classId(), character.classLevel());
        return runtime == source && cached.isPresent()
                ? source.skillTreePreviewLocal(character.playerId(), character.accountId(), leaseId, cached.get())
                : Optional.empty();
    }

    public Optional<SkillTreeOffer> readSkillTreeOfferLocal(CharacterState character, UUID leaseId, String node) {
        var source = runtime;
        if (source == null || !character.gameplay() || !characterRuntimeReady()
                || !source.valid(character.playerId(), character.accountId(), leaseId)) return Optional.empty();
        var cached = source.cachedSkillTreeProgress(character.playerId(), character.accountId(), leaseId,
                character.level(), character.classId(), character.classLevel());
        return runtime == source && cached.isPresent()
                ? source.skillTreeOfferLocal(character.playerId(), character.accountId(), leaseId, cached.get(), node)
                : Optional.empty();
    }

    public Optional<SkillTreeViewEvaluation.RelockDraft> readSkillTreeRelockPreviewLocal(
            CharacterState character, UUID leaseId, String node) {
        var source = runtime;
        if (source == null || !character.gameplay() || !characterRuntimeReady()
                || !source.valid(character.playerId(), character.accountId(), leaseId)) return Optional.empty();
        var cached = source.cachedSkillTreeProgress(character.playerId(), character.accountId(), leaseId,
                character.level(), character.classId(), character.classLevel());
        return runtime == source && cached.isPresent()
                ? source.skillTreeRelockPreviewLocal(character.playerId(), character.accountId(), leaseId, cached.get(), node)
                : Optional.empty();
    }

    public Optional<SkillTreeViewEvaluation.RelockCheck> readSkillTreeRelockCheckLocal(
            CharacterState character, UUID leaseId, String node) {
        var source = runtime;
        if (source == null || !character.gameplay() || !characterRuntimeReady()
                || !source.valid(character.playerId(), character.accountId(), leaseId)) return Optional.empty();
        var cached = source.cachedSkillTreeProgress(character.playerId(), character.accountId(), leaseId,
                character.level(), character.classId(), character.classLevel());
        return runtime == source && cached.isPresent()
                ? source.inspectSkillTreeRelockLocal(character.playerId(), character.accountId(), leaseId, cached.get(), node)
                : Optional.empty();
    }

    public Optional<Map<String, SkillTreeViewEvaluation.Modifier>> readSkillTreeModifiersLocal(
            CharacterState character, UUID leaseId) {
        var source = runtime;
        if (source == null || !character.gameplay() || !characterRuntimeReady()
                || !source.valid(character.playerId(), character.accountId(), leaseId)) return Optional.empty();
        var cached = source.cachedSkillTreeProgress(character.playerId(), character.accountId(), leaseId,
                character.level(), character.classId(), character.classLevel());
        return runtime == source && cached.isPresent()
                ? source.skillTreeModifiersLocal(character.playerId(), character.accountId(), leaseId, cached.get())
                : Optional.empty();
    }

    public Optional<SkillTreeOffer> readSkillTreeOffer(CharacterState character, UUID leaseId, String node)
            throws IOException {
        var source = runtime;
        if (source == null || !character.gameplay() || !source.valid(character.playerId(), character.accountId(), leaseId))
            return Optional.empty();
        var progress = readSkillTreeProgress(character);
        if (runtime != source || progress.isEmpty()) return Optional.empty();
        source.cacheSkillTreeProgress(character.playerId(), character.accountId(), leaseId, progress.get());
        return source.skillTreeOffer(character.playerId(), character.accountId(), leaseId, progress.get(), node);
    }

    /** 解除できるかを現在の保存内容で照合する。更新、ポイント返却、スキル削除は行わない。 */
    public Optional<SkillTreeViewEvaluation.RelockCheck> readSkillTreeRelockCheck(
            CharacterState character, UUID leaseId, String node) throws IOException {
        var source = runtime;
        if (source == null || !character.gameplay() || !characterRuntimeReady()
                || !source.valid(character.playerId(), character.accountId(), leaseId)) return Optional.empty();
        var progress = readSkillTreeProgress(character, this::readWithOneGatewayRetry);
        return runtime == source && progress.isPresent()
                ? source.inspectSkillTreeRelock(character.playerId(), character.accountId(), leaseId, progress.get(), node)
                : Optional.empty();
    }

    /** Read-only quote for an opt-in local preview. No write authority is returned to the caller. */
    public Optional<SkillTreeViewEvaluation.RelockDraft> readSkillTreeRelockPreview(
            CharacterState character, UUID leaseId, String node) throws IOException {
        return prepareSkillTreeRelock(character, leaseId, node).map(CharacterRuntime.PreparedSkillTreeRelock::draft);
    }

    public enum SkillTreeRelockStatus { APPLIED, INSUFFICIENT_GOLD, SETTLING, REJECTED, RELOAD_REQUIRED }

    public record SkillTreeRelockResult(SkillTreeRelockStatus status, InventoryStore.View inventory, long goldCost) {}

    /** ノード解除とゴールド消費を一つのスナップショットで確定し、正本から最新状態を取り込む。 */
    public SkillTreeRelockResult commitSkillTreeRelock(CharacterState character, UUID leaseId, String nodeId,
            InventoryStore.View baseline) throws IOException {
        if (baseline == null || !character.gameplay() || !characterRuntimeReady()
                || !hasCharacterRuntime(character.playerId(), character.accountId(), leaseId)) {
            return new SkillTreeRelockResult(SkillTreeRelockStatus.REJECTED, null, 0L);
        }
        if (skillTreeWritePending(character.accountId())) {
            return new SkillTreeRelockResult(SkillTreeRelockStatus.SETTLING, null, 0L);
        }
        var preparedOpt = prepareSkillTreeRelock(character, leaseId, nodeId);
        if (preparedOpt.isEmpty()) {
            return new SkillTreeRelockResult(SkillTreeRelockStatus.REJECTED, null, 0L);
        }
        var prepared = preparedOpt.get();
        var draft = prepared.draft();
        if (dev.astralrecord.server.feature.economy.currency.GoldCurrency.balance(baseline) < draft.goldCost()) {
            return new SkillTreeRelockResult(SkillTreeRelockStatus.INSUFFICIENT_GOLD, null, draft.goldCost());
        }
        var operation = UUID.randomUUID();
        long revision = (long) draft.expectedVersion() + 1;
        SkillTreeRelockSettlement.Plan plan;
        try {
            plan = SkillTreeRelockSettlement.prepare(baseline, draft, prepared.authority(), operation, revision);
        } catch (IllegalArgumentException insufficient) {
            // 残高不足による準備拒否は通常分岐として案内する。
            return new SkillTreeRelockResult(SkillTreeRelockStatus.INSUFFICIENT_GOLD, null, draft.goldCost());
        }
        InventoryStore.View updated;
        try {
            updated = submitSkillTreeRelock(prepared, plan);
        } catch (SnapshotConflict conflict) {
            if ("前のスキルツリー変更を処理中です".equals(conflict.getMessage())) {
                return new SkillTreeRelockResult(SkillTreeRelockStatus.SETTLING, null, draft.goldCost());
            }
            return new SkillTreeRelockResult(SkillTreeRelockStatus.REJECTED, null, draft.goldCost());
        } catch (RequestRejected rejected) {
            return new SkillTreeRelockResult(SkillTreeRelockStatus.REJECTED, null, draft.goldCost());
        }
        boolean adopted;
        try {
            adopted = characterRuntime().adoptSkillTreeRelock(prepared);
        } catch (IOException | RuntimeException uncertain) {
            ServerExceptions.report("AstralApi#commitSkillTreeRelock", uncertain);
            adopted = false;
        }
        return new SkillTreeRelockResult(
                adopted ? SkillTreeRelockStatus.APPLIED : SkillTreeRelockStatus.RELOAD_REQUIRED,
                updated, draft.goldCost());
    }

    Optional<CharacterRuntime.PreparedSkillTreeRelock> prepareSkillTreeRelock(
            CharacterState character, UUID leaseId, String node) throws IOException {
        var source = runtime;
        if (source == null || !character.gameplay() || !characterRuntimeReady()
                || !source.valid(character.playerId(),character.accountId(),leaseId)) return Optional.empty();
        var progress = readSkillTreeProgress(character, this::readWithOneGatewayRetry);
        return runtime == source && progress.isPresent()
                ? source.prepareSkillTreeRelock(character.playerId(),character.accountId(),leaseId,progress.get(),node)
                : Optional.empty();
    }

    /** 解除と費用の変更を同じスナップショットで一度だけ送る。応答不明時の再送は行わない。 */
    InventoryStore.View submitSkillTreeRelock(CharacterRuntime.PreparedSkillTreeRelock prepared,
                                               SkillTreeRelockSettlement.Plan plan) throws IOException {
        var draft = prepared.draft();
        if (!hasCharacterRuntime(prepared.owner(),prepared.account(),prepared.lease())
                || !prepared.account().equals(plan.baseline().accountId()))
            throw new SnapshotConflict("現在の参加セッションではスキルツリーを解除できません");
        inventoryAccount(prepared.owner(),prepared.account());
        var basis = characterRuntime().skillTreeWriteBasis(prepared.owner(),prepared.account(),prepared.lease(),
                draft.generation(),draft.expectedVersion(),null);
        var kept = new com.google.gson.JsonArray();
        int matches = 0;
        for (var row : basis.nodes()) {
            if (draft.nodeId().equals(row.getAsJsonObject().get("nodeId").getAsString())) matches++;
            else kept.add(row.deepCopy());
        }
        if (matches != 1 || !draft.remaining().equals(kept) || !prepared.authority().equals(basis.authority()))
            throw new SnapshotConflict("スキルツリー解除の保存元が変更されました");
        var sections = plan.sections();
        long revision;
        try {
            revision = sections.getAsJsonObject("skillTree").get("clientRevision").getAsBigDecimal().longValueExact();
        } catch (RuntimeException invalid) {
            throw new IOException("スキルツリー解除の変更番号が不正です",invalid);
        }
        var expected = SkillTreeRelockSettlement.prepare(plan.baseline(),draft,basis.authority(),plan.operation(),revision);
        if (!sections.equals(expected.sections()))
            throw new SnapshotConflict("ゴールドまたはスキルツリー解除の保存案が一致しません");
        if (!skillTreeWrites.add(prepared.account()))
            throw new SnapshotConflict("前のスキルツリー変更を処理中です");
        try {
            characterRuntime().uncertainSkillTreeWrite(prepared.account(), prepared.lease());
            var ack = submitSnapshotWithAuthority(prepared.owner(), prepared.account(), plan.operation(), sections,
                    false, basis.authority());
            return plan.confirm(ack);
        } catch (SnapshotConflict | RequestRejected rejected) {
            throw rejected;
        } catch (IOException uncertain) {
            if (Thread.currentThread().isInterrupted()) throw uncertain;
            return findSkillTreeRelockResult(plan).orElseThrow(() -> uncertain);
        } finally {
            skillTreeWrites.remove(prepared.account());
        }
    }

    Optional<InventoryStore.View> findSkillTreeRelockResult(SkillTreeRelockSettlement.Plan plan) throws IOException {
        var ack = findInventorySnapshot(plan.baseline().accountId(),plan.operation());
        return ack == null ? Optional.empty() : Optional.of(plan.confirm(ack));
    }

    public Optional<Map<String, SkillTreeViewEvaluation.Modifier>> readSkillTreeModifiers(
            CharacterState character, UUID leaseId) throws IOException {
        var source = runtime;
        if (source == null || !character.gameplay() || !characterRuntimeReady()
                || !source.valid(character.playerId(), character.accountId(), leaseId)) return Optional.empty();
        var selected = readSkillTreeProgress(character, this::readWithOneGatewayRetry);
        if (runtime != source || selected.isEmpty()) return Optional.empty();
        source.cacheSkillTreeProgress(character.playerId(), character.accountId(), leaseId, selected.get());
        return source.skillTreeModifiers(character.playerId(), character.accountId(), leaseId, selected.get());
    }

    private Optional<SkillTreeViewEvaluation.Progress> readSkillTreeProgress(CharacterState character)
            throws IOException {
        return readSkillTreeProgress(character, (path, missing) -> get(api, path, missing));
    }

    private Optional<SkillTreeViewEvaluation.Progress> readSkillTreeProgress(CharacterState character,
            CharacterLoader.Reader reader) throws IOException {
        var progress = gameplayAccount(selectAccount(character.playerId(), character.accountId(), reader));
        try {
            if (!character.classId().equalsIgnoreCase(previewClassId(progress))
                    || character.level() != previewLevel(progress, "level")
                    || character.classLevel() != previewLevel(progress, "classLevel")) return Optional.empty();
            var levels = new HashMap<String, Integer>();
            for (var raw : progress.getAsJsonArray("classProgresses")) {
                var row = raw.getAsJsonObject();
                if (levels.putIfAbsent(previewClassId(row), previewLevel(row, "level")) != null)
                    return Optional.empty();
            }
            var result = new SkillTreeViewEvaluation.Progress(character.accountId(), character.level(),
                    previewLevel(progress, "highestLevel"), character.classId(), levels);
            return Optional.of(result);
        } catch (RuntimeException invalid) {
            ServerExceptions.report("AstralApi#readSkillTreeProgress", invalid);
            return Optional.empty();
        }
    }

    private static String previewClassId(JsonObject data) {
        if (data.get("classId") instanceof JsonPrimitive value && value.isString()) return value.getAsString();
        throw new IllegalArgumentException("スキルツリープレビューに必要な職業IDが不正です");
    }

    private static int previewLevel(JsonObject data, String key) {
        if (data.get(key) instanceof JsonPrimitive value && value.isNumber()) {
            int level = value.getAsBigDecimal().intValueExact();
            if (level > 0) return level;
        }
        throw new IllegalArgumentException("スキルツリープレビューに必要なレベルが不正です");
    }

    public CharacterLoad loadCharacter(UUID playerId, MasterData.Snapshot masters) throws IOException {
        try {
            var profilePath = "User/" + playerId;
            var accountListPath = "Account?user_id=" + playerId;
            return new CharacterLoader((path, missing) -> path.equals(profilePath) || path.equals(accountListPath)
                    ? readWithOneGatewayRetry(path, missing) : get(api, path, missing), masters).load(playerId);
        } catch (RuntimeException invalid) {
            throw new IOException("キャラクターの読込データが不正です", invalid);
        }
    }

    /** 現行APIが旧形式のスキルIDを習得個体IDへ正規化した結果を読み取ります。 */
    public SkillLoadout loadSkillLoadout(CharacterState character) throws IOException {
        if (!character.gameplay()) throw new IOException("通常プレイ用のキャラクターではありません");
        UUID accountId = character.accountId();
        try {
            var skills = CharacterLoader.readSkills(this::readWithOneGatewayRetry, accountId);
            var response = readWithOneGatewayRetry("skill-bind-presets?account_id=" + accountId, false).getAsJsonArray();
            var ordered = new ArrayList<JsonObject>();
            for (var element : response) ordered.add(element.getAsJsonObject());
            ordered.sort(Comparator.comparingInt(row -> row.get("presetIndex").getAsInt()));

            var presets = new ArrayList<SkillLoadout.Preset>();
            int selected = 0;
            for (var row : ordered) {
                if (!accountId.toString().equalsIgnoreCase(row.get("accountId").getAsString())) {
                    throw new IOException("スキルプリセットの所有者が一致しません");
                }
                int index = row.get("presetIndex").getAsInt();
                if (row.has("isSelected") && row.get("isSelected").getAsBoolean()) {
                    if (selected != 0) throw new IOException("選択中のスキルプリセットが重複しています");
                    selected = index;
                }
                boolean persistedUnlocked = index <= SkillLoadout.DEFAULT_UNLOCKED_PRESETS
                        || row.get("isUnlocked").getAsBoolean();
                String leftClick = row.has("leftClickSkillId") ? slot(row.get("leftClickSkillId"))
                        : SkillLoadout.NORMAL_ATTACK;
                presets.add(new SkillLoadout.Preset(index, slots(row.getAsJsonArray("activeSkillSlots")), leftClick,
                        slots(row.getAsJsonArray("passiveSkillSlots")), persistedUnlocked, persistedUnlocked,
                        row.get("version").getAsInt()));
            }
            return new SkillLoadout(accountId, skills, presets, selected == 0 ? 1 : selected, 0,
                    SkillLoadout.DEFAULT_ACTIVE_SLOTS, SkillLoadout.DEFAULT_PASSIVE_SLOTS)
                    .withTokenState(character, null);
        } catch (RuntimeException invalid) {
            throw new IOException("スキルの読込データが不正です", invalid);
        }
    }

    private JsonElement readWithOneGatewayRetry(String path, boolean allowMissing) throws IOException {
        var request = HttpRequest.newBuilder(api.resolve(path)).header("X-Api-Key", apiKey)
                .timeout(Duration.ofSeconds(20)).GET().build();
        return send(request, allowMissing, false, RejectionMode.RETRYABLE_READ);
    }

    private static List<String> slots(JsonArray values) {
        var result = new ArrayList<String>();
        if (values != null) {
            for (var value : values) result.add(slot(value));
        }
        return result;
    }

    private static String slot(JsonElement value) {
        if (value == null || value.isJsonNull()) return null;
        if (value instanceof JsonPrimitive primitive && primitive.isString()) return primitive.getAsString();
        throw new IllegalArgumentException("スキル枠の形式が不正です");
    }

    private static JsonObject skillBindingSection(SkillLoadout proposed) {
        var section = new JsonObject();
        section.addProperty("accountId", proposed.accountId().toString());
        section.addProperty("clientRevision", proposed.revision());
        section.addProperty("selectedPresetIndex", proposed.selectedPresetIndex());
        var presets = new JsonArray();
        for (var preset : proposed.presets()) {
            var row = new JsonObject();
            row.addProperty("presetIndex", preset.index());
            row.add("activeSkillSlots", slotArray(preset.active()));
            row.addProperty("leftClickSkillId", preset.leftClick());
            row.add("passiveSkillSlots", slotArray(preset.passive()));
            row.add("expectedVersion", preset.version() == 0 ? JsonNull.INSTANCE : new JsonPrimitive(preset.version()));
            row.addProperty("targetVersion", preset.version() + 1);
            presets.add(row);
        }
        section.add("presets", presets);
        return section;
    }

    /** 同じ変更を再照会する場合は、同じ操作IDとロードアウトを渡します。 */
    public SkillLoadout saveSkillLoadout(CharacterState character, UUID leaseId, UUID operationId,
            SkillLoadout proposed) throws IOException {
        UUID accountId = character.accountId();
        if (!character.gameplay() || !accountId.equals(proposed.accountId()) || !proposed.selectedPreset().unlocked()) {
            throw new SnapshotConflict("保存対象のキャラクターまたはスキルプリセットが一致しません");
        }
        var section = skillBindingSection(proposed);
        var sections = new JsonObject();
        sections.add("skillBindPresets", section);
        var result = submitSnapshot(character.playerId(), accountId, leaseId, operationId, sections);
        return confirmBindings(proposed, section, result);
    }

    private static SkillLoadout confirmBindings(SkillLoadout proposed, JsonObject section, JsonObject result) throws IOException {
        try {
            var ack = result.getAsJsonObject("skillBindPresets");
            if (ack == null || !section.get("clientRevision").equals(ack.get("clientRevision"))) {
                throw new IOException("スキルプリセット保存結果の操作版が一致しません");
            }
            var versions = ack.getAsJsonArray("entries");
            if (versions == null || versions.size() != SkillLoadout.PRESET_COUNT) {
                throw new IOException("スキルプリセット保存結果の件数が一致しません");
            }
            var confirmed = new ArrayList<SkillLoadout.Preset>(proposed.presets());
            var seen = new HashSet<Integer>();
            for (var element : versions) {
                var row = element.getAsJsonObject();
                int index = row.get("presetIndex").getAsInt();
                if (index < 1 || index > confirmed.size() || !new JsonPrimitive(index).equals(row.get("presetIndex"))
                        || !seen.add(index)) {
                    throw new IOException("スキルプリセット保存結果の番号が不正です");
                }
                var before = proposed.presets().get(index - 1);
                int version = before.version() + 1;
                if (!new JsonPrimitive(version).equals(row.get("version"))) {
                    throw new IOException("スキルプリセット保存結果の行版が一致しません");
                }
                confirmed.set(index - 1, new SkillLoadout.Preset(index, before.active(), before.leftClick(),
                        before.passive(), before.unlocked(), before.persistedUnlocked(), version));
            }
            return new SkillLoadout(proposed.accountId(), proposed.skills(), confirmed, proposed.selectedPresetIndex(),
                    proposed.revision(), proposed.activeSlotCount(), proposed.passiveSlotCount());
        } catch (RuntimeException invalid) {
            throw new IOException("スキルプリセットの保存結果が不正です", invalid);
        }
    }

    private static JsonArray slotArray(List<String> slots) {
        var result = new JsonArray();
        slots.forEach(result::add);
        return result;
    }

    public SkillWrite prepareLearnSkill(CharacterState character, UUID operationId, SkillLoadout current,
            InventoryStore.View inventory, MasterData.Snapshot masters, String skillId) throws IOException {
        requireSkillOwner(character, current);
        if (current.skills().stream().anyMatch(skill -> skill.id().equalsIgnoreCase(skillId))) {
            throw new InventoryStore.InvalidMove("このスキルは習得済みです");
        }
        JsonObject master = requireSkillMaster(masters, skillId);
        var payment = skillPayment(character, inventory, master, "learnRequiredItems");
        UUID learnedId = UUID.nameUUIDFromBytes((operationId + "/learned-skill").getBytes(StandardCharsets.UTF_8));
        var skills = new ArrayList<>(current.skills());
        skills.add(new CharacterState.Skill(master.get("id").getAsString(), 1, learnedId, 0, List.of()));
        return prepareSkillWrite(current, skills, List.of(), payment);
    }

    public SkillWrite prepareLevelUpSkill(CharacterState character, SkillLoadout current,
            InventoryStore.View inventory, MasterData.Snapshot masters, UUID learnedId) throws IOException {
        requireSkillOwner(character, current);
        var learned = requireLearnedSkill(current, learnedId);
        JsonObject master = requireSkillMaster(masters, learned.id());
        if (learned.level() >= new SkillDefinition(master).maxLevel()) {
            throw new InventoryStore.InvalidMove("このスキルは上限レベルに達しています");
        }
        var payment = skillPayment(character, inventory, master, "levelUpRequiredItems");
        var skills = new ArrayList<>(current.skills());
        skills.set(skills.indexOf(learned), new CharacterState.Skill(learned.id(), learned.level() + 1,
                learnedId, learned.version(), learned.sigils()));
        return prepareSkillWrite(current, skills, List.of(), payment);
    }

    public SkillWrite prepareForgetSkill(CharacterState character, SkillLoadout current,
            InventoryStore.View inventory, UUID learnedId) throws IOException {
        requireSkillOwner(character, current);
        var learned = requireLearnedSkill(current, learnedId);
        var skills = new ArrayList<>(current.skills());
        skills.remove(learned);
        return prepareSkillWrite(current, skills, List.of(learned), inventory);
    }

    public SkillWrite preparePaidForgetSkill(CharacterState character, UUID operationId, SkillLoadout current,
            InventoryStore.View inventory, MasterData.Snapshot masters, UUID learnedId, long astraldCost) throws IOException {
        requireSkillOwner(character, current);
        var learned = requireLearnedSkill(current, learnedId);
        var definition = new SkillDefinition(requireSkillMaster(masters, learned.id()));
        var costs = definition.ingredients(false);
        if (costs.size() != 1 || costs.get(0).amount() <= 0) {
            throw new InventoryStore.InvalidMove("返却素材を確認できないため有償忘却を利用できません");
        }
        var cost = costs.get(0);
        var returned = masters.item(cost.id());
        if (returned == null) {
            throw new InventoryStore.InvalidMove("返却素材を確認できないため有償忘却を利用できません");
        }
        var paid = InventoryStore.paidSkillForgetPayment(inventory, character.playerId(), character.accountId(),
                astraldCost, returned, cost.amount(), operationId);
        var skills = new ArrayList<>(current.skills());
        skills.remove(learned);
        return prepareSkillWrite(current, skills, List.of(learned), paid);
    }

    public SkillWrite prepareAttachSkillSigil(CharacterState character, UUID operationId, SkillLoadout current,
            InventoryStore.View inventory, MasterData.Snapshot masters, UUID learnedId, UUID orbEntry, UUID sigilEntry)
            throws IOException {
        requireSkillOwner(character, current);
        var learned = requireLearnedSkill(current, learnedId);
        var definition = new SkillDefinition(requireSkillMaster(masters, learned.id()));
        requireSigilOrb(inventory, masters, orbEntry, "SIGIL_ATTACH");
        var sigil = requireSkillMaterial(inventory, masters, sigilEntry, "sigil");
        String itemId = sigil.get("id").getAsString();
        var detail = sigil.getAsJsonObject("sigil");
        if (detail == null || !definition.allowedSigils().contains(itemId)) {
            throw new InventoryStore.InvalidMove("このスキルには指定したシジルを装着できません");
        }
        String group = detail.get("equipGroupId").getAsString();
        if (group.isBlank() || learned.sigils().stream().anyMatch(value -> value.equipGroupId().equalsIgnoreCase(group))) {
            throw new InventoryStore.InvalidMove("同じ系統のシジルが装着済みです");
        }
        var occupied = new HashSet<Integer>();
        learned.sigils().forEach(value -> occupied.add(value.slotIndex()));
        int slot = 0;
        while (occupied.contains(slot)) slot++;
        if (slot >= definition.sigilSlots(learned.level())) throw new InventoryStore.InvalidMove("シジル枠に空きがありません");

        var paid = InventoryStore.skillSigilPayment(inventory, character.playerId(), character.accountId(),
                Set.of(orbEntry, sigilEntry), null, operationId);
        UUID attachedId = UUID.nameUUIDFromBytes((operationId + "/learned-sigil").getBytes(StandardCharsets.UTF_8));
        var nextSigils = new ArrayList<>(learned.sigils());
        nextSigils.add(new CharacterState.Sigil(attachedId, itemId, group, slot));
        return prepareSkillSigils(current, learned, nextSigils, paid);
    }

    public SkillWrite prepareDetachSkillSigil(CharacterState character, UUID operationId, SkillLoadout current,
            InventoryStore.View inventory, MasterData.Snapshot masters, UUID learnedId, UUID orbEntry, UUID attachedSigilId)
            throws IOException {
        requireSkillOwner(character, current);
        var learned = requireLearnedSkill(current, learnedId);
        requireSigilOrb(inventory, masters, orbEntry, "SIGIL_DETACH");
        var attached = learned.sigils().stream().filter(value -> value.learnedSigilId().equals(attachedSigilId))
                .findFirst().orElseThrow(() -> new InventoryStore.InvalidMove("取り外すシジルが見つかりません"));
        var returned = masters.item(attached.id());
        if (returned == null || !attached.id().equalsIgnoreCase(returned.get("id").getAsString())
                || !"sigil".equalsIgnoreCase(returned.get("category").getAsString())) {
            throw new InventoryStore.InvalidMove("取り外すシジルのマスターが一致しません");
        }
        var paid = InventoryStore.skillSigilPayment(inventory, character.playerId(), character.accountId(),
                Set.of(orbEntry), returned, operationId);
        var nextSigils = new ArrayList<>(learned.sigils());
        nextSigils.remove(attached);
        return prepareSkillSigils(current, learned, nextSigils, paid);
    }

    private SkillWrite prepareSkillSigils(SkillLoadout current,
            CharacterState.Skill learned, List<CharacterState.Sigil> sigils, InventoryStore.View payment) throws IOException {
        var skills = new ArrayList<>(current.skills());
        skills.set(skills.indexOf(learned), new CharacterState.Skill(learned.id(), learned.level(), learned.learnedId(),
                learned.version(), sigils));
        return prepareSkillWrite(current, skills, List.of(), payment);
    }

    private static JsonObject requireSkillMaterial(InventoryStore.View inventory, MasterData.Snapshot masters,
            UUID entryId, String category) throws IOException {
        if (inventory == null) throw new InventoryStore.InvalidMove("スキル素材の所持品が読み込まれていません");
        var material = inventory.entries().stream().filter(row -> row.id().equals(entryId))
                .findFirst().orElseThrow(() -> new InventoryStore.InvalidMove("スキル素材の所持行が見つかりません"));
        var master = material.itemId() == null ? null : masters.item(material.itemId());
        if (!category.equalsIgnoreCase(material.category()) || master == null
                || !category.equalsIgnoreCase(master.get("category").getAsString())) {
            throw new InventoryStore.InvalidMove("スキル素材の種類が一致しません");
        }
        return master;
    }

    private static void requireSigilOrb(InventoryStore.View inventory, MasterData.Snapshot masters, UUID entryId,
            String effectType) throws IOException {
        var orb = requireSkillMaterial(inventory, masters, entryId, "orb").getAsJsonObject("orb");
        var effect = orb == null ? null : orb.getAsJsonObject("effect");
        if (effect == null || !effectType.equalsIgnoreCase(effect.get("type").getAsString())) {
            throw new InventoryStore.InvalidMove("この操作に対応したオーブを選んでください");
        }
    }

    private static void requireSkillOwner(CharacterState character, SkillLoadout current) throws IOException {
        if (!character.gameplay() || !character.accountId().equals(current.accountId())) {
            throw new SnapshotConflict("操作対象のキャラクターが一致しません");
        }
    }

    private static CharacterState.Skill requireLearnedSkill(SkillLoadout current, UUID learnedId) throws IOException {
        var learned = current.learned(learnedId.toString());
        if (learned == null || learned.version() < 1) {
            throw new InventoryStore.InvalidMove("自分が習得した保存済みスキルを選んでください");
        }
        return learned;
    }

    private static JsonObject requireSkillMaster(MasterData.Snapshot masters, String id) throws IOException {
        var master = masters.skill(id);
        if (master == null || !id.equalsIgnoreCase(master.get("id").getAsString())) {
            throw new InventoryStore.InvalidMove("スキルマスターが一致しません");
        }
        return master;
    }

    private static InventoryStore.View skillPayment(CharacterState character, InventoryStore.View inventory, JsonObject skill,
            String field) throws IOException {
        var requirements = new LinkedHashMap<String, Long>();
        if (skill.get(field) instanceof JsonArray rows) {
            for (var value : rows) {
                var row = value.getAsJsonObject();
                String itemId = SkillDefinition.reference(row.get("itemId"));
                long amount = row.has("amount") ? row.get("amount").getAsLong() : 1;
                if (itemId.isBlank() || amount < 1) {
                    throw new InventoryStore.InvalidMove("スキルマスターの素材条件が不正です");
                }
                try {
                    requirements.merge(itemId, amount, Math::addExact);
                } catch (ArithmeticException overflow) {
                    throw new InventoryStore.InvalidMove("スキルマスターの素材条件が不正です");
                }
            }
        }
        return InventoryStore.skillPayment(inventory, character.playerId(), character.accountId(), requirements);
    }

    private SkillWrite prepareSkillWrite(SkillLoadout current,
            List<CharacterState.Skill> skills, List<CharacterState.Skill> removed, InventoryStore.View inventory)
            throws IOException {
        long revision = Math.incrementExact(current.revision());
        var section = new JsonObject();
        section.addProperty("accountId", current.accountId().toString());
        section.addProperty("clientRevision", revision);
        var rows = new JsonArray();
        var seen = new HashSet<UUID>();
        for (var skill : skills) {
            if (skill.learnedId() == null || skill.version() < 0 || skill.version() == Integer.MAX_VALUE
                    || !seen.add(skill.learnedId())) {
                throw new InventoryStore.InvalidMove("習得スキル個体の保存版が不正です");
            }
            var row = new JsonObject();
            row.addProperty("learnedSkillId", skill.learnedId().toString());
            row.addProperty("skillId", skill.id());
            row.addProperty("level", skill.level());
            row.add("expectedVersion", skill.version() == 0 ? JsonNull.INSTANCE : new JsonPrimitive(skill.version()));
            row.addProperty("targetVersion", skill.version() + 1);
            var sigils = new JsonArray();
            for (var sigil : skill.sigils()) {
                var attachment = new JsonObject();
                attachment.addProperty("learnedSkillSigilId", sigil.learnedSigilId().toString());
                attachment.addProperty("sigilId", sigil.id());
                attachment.addProperty("equipGroupId", sigil.equipGroupId());
                attachment.addProperty("slotIndex", sigil.slotIndex());
                sigils.add(attachment);
            }
            row.add("sigils", sigils);
            rows.add(row);
        }
        section.add("skills", rows);
        var deleted = new JsonArray();
        for (var entry : removed) {
            if (entry.learnedId() == null || entry.version() < 1 || !seen.add(entry.learnedId())) {
                throw new InventoryStore.InvalidMove("忘却する習得スキル個体の保存版が不正です");
            }
            var row = new JsonObject();
            row.addProperty("learnedSkillId", entry.learnedId().toString());
            row.addProperty("expectedVersion", entry.version());
            deleted.add(row);
        }
        section.add("deletedSkills", deleted);
        var saved = skills.stream().map(skill -> new CharacterState.Skill(skill.id(), skill.level(),
                skill.learnedId(), skill.version() + 1, skill.sigils())).toList();
        return new SkillWrite(inventory, section, new SkillLoadout(current.accountId(), saved, current.presets(),
                current.selectedPresetIndex(), revision, current.activeSlotCount(), current.passiveSlotCount()));
    }

    /** 確定確認までローカルへ反映しない、習得個体と所持品の変更計画。 */
    public record SkillWrite(InventoryStore.View inventory, JsonObject section, SkillLoadout result) {
        public SkillWrite { section = section.deepCopy(); }
        @Override public JsonObject section() { return section.deepCopy(); }
    }

    public JsonObject saveSkillInventorySnapshot(UUID player, UUID account, UUID lease, UUID operation,
            JsonObject inventory, SkillWrite change) throws IOException {
        if (!player.equals(change.inventory().playerId()) || !account.equals(change.inventory().accountId())
                || !account.equals(change.result().accountId()) || !INVENTORY_SECTIONS.containsAll(inventory.keySet())) {
            throw new IOException("習得スキルと所持品の保存対象が一致しません");
        }
        var sections = inventory.deepCopy();
        sections.add("learnedSkills", change.section());
        return submitSnapshot(player, account, lease, operation, sections);
    }

    public static void requireSkillAcknowledgement(SkillWrite change, JsonObject ack) throws IOException {
        var expectedVersions = new HashMap<UUID, Integer>();
        for (var skill : change.result().skills()) expectedVersions.put(skill.learnedId(), skill.version());
        try {
            var confirmed = ack.getAsJsonObject("learnedSkills");
            if (confirmed == null || !new JsonPrimitive(change.result().revision()).equals(confirmed.get("clientRevision"))) {
                throw new IOException("習得スキル保存結果の操作版が一致しません");
            }
            var deleted = change.section().getAsJsonArray("deletedSkills");
            var deletedIds = confirmed.getAsJsonArray("deletedIds");
            if (deletedIds == null || deletedIds.size() != deleted.size()) {
                throw new IOException("忘却したスキル個体の確定結果が一致しません");
            }
            var expectedDeleted = new HashSet<UUID>();
            for (var entry : deleted) {
                expectedDeleted.add(UUID.fromString(entry.getAsJsonObject().get("learnedSkillId").getAsString()));
            }
            for (var entry : deletedIds) {
                if (!expectedDeleted.remove(UUID.fromString(entry.getAsString()))) {
                    throw new IOException("忘却したスキル個体の確定結果が一致しません");
                }
            }
            if (!expectedDeleted.isEmpty()) throw new IOException("忘却したスキル個体の確定結果が一致しません");
            for (var value : confirmed.getAsJsonArray("entries")) {
                var row = value.getAsJsonObject();
                UUID id = UUID.fromString(row.get("learnedSkillId").getAsString());
                Integer expected = expectedVersions.remove(id);
                if (expected == null || !new JsonPrimitive(expected).equals(row.get("version"))
                        || row.get("isDeleted").getAsBoolean()) {
                    throw new IOException("習得スキル保存結果の個体または行版が一致しません");
                }
            }
            if (!expectedVersions.isEmpty()) throw new IOException("習得スキル保存結果に確定していない個体があります");
        } catch (RuntimeException invalid) {
            throw new IOException("習得スキルの保存結果が不正です", invalid);
        }
    }

    public JsonObject loadQuestState(UUID accountId) throws IOException {
        JsonObject state = get(api, "account-quest/" + accountId, false).getAsJsonObject();
        if (!accountId.toString().equalsIgnoreCase(state.get("accountId").getAsString())) throw new IOException("クエストの所有者が一致しません");
        return state;
    }

    public synchronized void startCharacterRuntime() throws IOException {
        if (runtime == null) {
            var status = new SaveSessionStatus(configDirectory.toAbsolutePath().getParent(), () -> {
                CharacterRuntime current = runtime;
                return current == null ? null : current.liveUntil();
            });
            runtime = new CharacterRuntime(configDirectory, serverId, this::runtimeRequest, System::nanoTime, status::write);
        }
        runtime.start();
    }

    public boolean characterRuntimeReady() {
        CharacterRuntime current = runtime;
        return current != null && current.ready();
    }

    public void setWebServerBoostProcessorReady(boolean ready) {
        CharacterRuntime current = runtime;
        if (current != null) current.setWebServerBoostProcessorReady(ready);
    }

    public boolean isWebServerBoostAcceptedServer() {
        CharacterRuntime current = runtime;
        return current != null && current.isWebServerBoostAcceptedServer();
    }

    private JsonElement runtimeRequest(String method,String path,JsonObject body,Map<String,String> headers) throws IOException {
        return apiRequest(method, path, body, headers, false);
    }

    private JsonElement apiRequest(String method, String path, JsonObject body, Map<String, String> headers,
                                   boolean allowCreated) throws IOException {
        var req = HttpRequest.newBuilder(api.resolve(path)).timeout(Duration.ofSeconds(8)).header("X-Api-Key",apiKey);
        headers.forEach(req::header);
        if (body != null) req.header("Content-Type","application/json");
        return send(req.method(method,body == null ? HttpRequest.BodyPublishers.noBody() :
                HttpRequest.BodyPublishers.ofString(body.toString())).build(), false, allowCreated);
    }

    public static final class NoSelectedAccount extends IOException {
        private NoSelectedAccount() { super("設定の保存先が選択されていません"); }
    }

    public UUID selectedSettingsAccount(UUID user) throws IOException {
        var selected = new CharacterLoader((path, missing) -> get(api, path, missing), null).select(user).account();
        if (selected == null) throw new NoSelectedAccount();
        return UUID.fromString(selected.get("uuid").getAsString());
    }

    public UUID openSettingsRuntime(UUID user, UUID account) throws IOException {
        int mode = selectedAccount(user, account).get("mode").getAsInt();
        if (mode != 0 && mode != 2) throw new IOException("選択中のキャラクターで設定を保存できません");
        return characterRuntime().open(user, account);
    }

    /** 対象の接続を凍結し保存を排出した後、全セクションを同じ版付き保存で確定する。 */
    public void applyProgressionPreset(CharacterState character, UUID lease, MasterData.Snapshot masters,
                                       ProgressionPreset preset, int level, java.util.function.BooleanSupplier current) throws IOException {
        if (!character.gameplay() || !hasCharacterRuntime(character.playerId(), character.accountId(), lease))
            throw new SnapshotConflict("現在のセッションでは進行プリセットを適用できません");
        var owner = character.playerId();
        var account = character.accountId();
        var saved = inventoryAccount(owner, account);
        var checkpoint = preset.atLevel(level);
        var progress = ProgressionBuild.progress(account, saved, masters, preset.classId(), checkpoint.classLevel(), level);
        var classes = new HashMap<String, Integer>();
        for (var value : progress.getAsJsonArray("classProgresses")) {
            var row = value.getAsJsonObject();
            classes.put(row.get("classId").getAsString(), row.get("level").getAsInt());
        }
        var proposed = new SkillTreeViewEvaluation.Progress(account, level, progress.get("highestLevel").getAsInt(),
                preset.classId(), classes);
        var tree = characterRuntime().progressionTree(owner, account, lease, proposed, progress, checkpoint.nodes());
        var clazz = masters.characterClass(preset.classId());
        var inventory = new InventoryStore(this).load(owner, account, masters);
        var operation = UUID.randomUUID();
        var holdings = new ProgressionInventory(inventory, masters).prepare(checkpoint, level, clazz, operation);
        var sections = holdings.sections().deepCopy();
        var skills = loadSkillLoadout(character);
        var permitted = new HashSet<>(tree.unlockedSkills());
        addUsableSkills(permitted, clazz);
        for (var item : checkpoint.equipment()) {
            if (item.slot().equals("SKILLBOOK")) addUsableSkills(permitted,
                    masters.item(item.item().substring("item:".length())).getAsJsonObject("equipment"));
        }
        var skillPlan = ProgressionBuild.skills(checkpoint, level, skills, permitted, masters);
        var bindings = skillPlan.loadout();
        boolean skillsChanged = !skillPlan.removed().isEmpty() || !skills.skills().equals(bindings.skills());
        var learned = skillsChanged ? prepareSkillWrite(skills, bindings.skills(), skillPlan.removed(), inventory) : null;
        if (learned != null) sections.add("learnedSkills", learned.section());
        sections.add("skillBindPresets", skillBindingSection(bindings));
        sections.add("accountProgress", progress);
        sections.add("skillTree", tree.section());
        if (!checkpoint.completedGuideIds().isEmpty())
            sections.add("guideProgress", progressionGuides(account, checkpoint.completedGuideIds()));
        if (saved.get("selectedHotbarSlot").getAsInt() != 0) {
            var controls = new JsonObject();
            controls.addProperty("accountId", account.toString());
            controls.add("expectedVersion", saved.get("controlsVersion"));
            controls.addProperty("selectedHotbarSlot", 0);
            controls.add("viewYaw", saved.get("viewYaw"));
            controls.add("viewPitch", saved.get("viewPitch"));
            sections.add("accountControls", controls);
        }
        var ack = submitCurrentSnapshot(owner, account, operation, lease, sections, current);
        try {
            confirmProgression(ack, sections, holdings, learned, bindings);
        } catch (IOException incomplete) {
            var receipt = findInventorySnapshot(account, operation);
            if (receipt == null) throw incomplete;
            confirmProgression(receipt, sections, holdings, learned, bindings);
        }
    }

    private static void confirmProgression(JsonObject ack, JsonObject sections, ProgressionInventory.Plan holdings,
                                           SkillWrite learned, SkillLoadout bindings) throws IOException {
        holdings.confirm(ack);
        if (learned != null) requireSkillAcknowledgement(learned, ack);
        confirmBindings(bindings, sections.getAsJsonObject("skillBindPresets"), ack);
        confirmSection(ack, "accountProgress", sections.getAsJsonObject("accountProgress"), "expectedProgressVersion", "progressVersion");
        confirmSection(ack, "skillTree", sections.getAsJsonObject("skillTree"), "expectedVersion", "version");
        if (sections.get("accountControls") instanceof JsonObject controls) {
            if (!(ack.get("accountControls") instanceof JsonObject stored) || !controls.get("accountId").equals(stored.get("accountId"))
                    || !receiptNumberEquals(stored.get("version"), controls.get("expectedVersion").getAsLong() + 1))
                throw new IOException("操作状態の保存応答が不正です");
        }
        if (sections.get("guideProgress") instanceof JsonObject guides) {
            var expected = guides.getAsJsonArray("completedStepKeys");
            if (!(ack.get("guideProgress") instanceof JsonObject stored) || !guides.get("clientRevision").equals(stored.get("clientRevision"))
                    || !(stored.get("completedStepKeys") instanceof JsonArray keys) || keys.size() != expected.size()
                    || !new HashSet<>(keys.asList()).equals(new HashSet<>(expected.asList())))
                throw new IOException("ガイド進行の保存応答が不正です");
        }
    }

    private static void addUsableSkills(Set<String> permitted, JsonObject model) {
        if (model.get("usableSkills") instanceof JsonArray rows)
            rows.forEach(row -> permitted.add(SkillDefinition.reference(row)));
    }

    private JsonObject progressionGuides(UUID account, List<String> ids) throws IOException {
        var pending = new HashSet<>(ids);
        var steps = new JsonArray();
        for (var raw : guideRequest("GET", "guide", null).getAsJsonArray()) {
            var guide = raw.getAsJsonObject();
            var guideId = guide.get("id").getAsString();
            if (!pending.remove(guideId)) continue;
            var rows = guide.getAsJsonArray("steps");
            if (rows == null || rows.isEmpty()) throw new IOException("ガイドの手順がありません: " + guideId);
            for (var step : rows) {
                var key = new JsonObject();
                key.addProperty("guideId", guideId);
                key.add("stepId", step.getAsJsonObject().get("id"));
                steps.add(key);
            }
        }
        if (!pending.isEmpty()) throw new IOException("進行プリセットのガイドが見つかりません: " + pending);
        var section = new JsonObject();
        section.addProperty("accountId", account.toString());
        section.addProperty("clientRevision", 1);
        section.addProperty("isFullSnapshot", false);
        section.add("completedStepKeys", steps);
        return section;
    }

    public UUID openCharacterRuntime(CharacterState state) throws IOException {
        if (!state.gameplay()) throw new IOException("通常プレイ用のキャラクターではありません");
        return openCharacterRuntime(state.playerId(),state.accountId());
    }

    UUID openCharacterRuntime(UUID playerId,UUID accountId) throws IOException {
        inventoryAccount(playerId, accountId);
        return characterRuntime().open(playerId,accountId);
    }

    public void closeCharacterRuntime(UUID account,UUID lease) throws IOException {
        if (runtime != null && lease != null) runtime.close(account,lease);
    }
    public boolean hasCharacterRuntime(UUID playerId, UUID accountId, UUID lease) {
        return lease != null && runtime != null && runtime.valid(playerId, accountId, lease);
    }
    public void stopCharacterRuntime() { if (runtime != null) runtime.stop(); }
    private CharacterRuntime characterRuntime() throws IOException {
        if (runtime == null) throw new IOException("Devの保存セッションを開始していません");
        return runtime;
    }

    /**
     * 保存キューから使用する Web 有償購入トランスポート。設定済みの実 runtime ID に結び付ける。
     * このファクトリーではポーリングや購入を開始しない。
     */
    public WebAstrald webAstrald(String canonicalServerId) throws IOException {
        if (!serverId.equalsIgnoreCase(canonicalServerId))
            throw new IOException("Web購入の対象サーバーが一致しません");
        return new WebAstrald(serverId, new WebAstrald.Authority() {
            @Override public JsonObject proof(UUID owner, UUID account, UUID lease) throws IOException {
                return characterRuntime().proof(owner, account, lease);
            }
            @Override public boolean current(UUID owner, UUID account, UUID lease) {
                return hasCharacterRuntime(owner, account, lease);
            }
        }, this::webAstraldRequest);
    }

    /** このプロセスの起動世代のみ。保存リースや秘密値は公開しない。 */
    public UUID webAstraldBootId() throws IOException {
        return characterRuntime().bootId();
    }

    private Reply webAstraldRequest(String method, String path, JsonObject payload) throws IOException {
        var request = HttpRequest.newBuilder(api.resolve(path)).timeout(Duration.ofSeconds(8))
                .header("X-Api-Key", apiKey);
        if (payload != null) request.header("Content-Type", "application/json");
        try {
            return transport.send(request.method(method, payload == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(payload.toString())).build());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Web購入の通信が中断されました");
        }
    }

    public void saveQuestSnapshot(UUID playerId, UUID accountId, UUID snapshotId, JsonObject section, UUID lease) throws IOException {
        var ack = saveQuestSnapshot(playerId, accountId, snapshotId, section, lease, new JsonObject(), null);
        confirmQuestSnapshot(ack, section, null);
    }

    public JsonObject saveQuestSnapshot(UUID playerId, UUID accountId, UUID snapshotId, JsonObject section,
                                        UUID lease, JsonObject inventories, JsonObject progress) throws IOException {
        if (!hasCharacterRuntime(playerId, accountId, lease)) throw new SnapshotConflict("現在の参加セッションでは保存できません");
        if (!accountId.toString().equalsIgnoreCase(section.get("accountId").getAsString()) ||
                section.get("expectedVersion").getAsInt() < 0 || section.get("clientRevision").getAsLong() < 0 ||
                !List.of("activeQuests", "completions", "cooldowns").stream().allMatch(k -> section.has(k) && section.get(k).isJsonArray())) {
            throw new IOException("受領したクエスト集合または版番号が不正です");
        }
        if (!Set.of("inventories").containsAll(inventories.keySet()))
            throw new IOException("クエスト報酬の所持欄が不正です");
        var sections = inventories.deepCopy();
        sections.add("questState", section.deepCopy());
        if (progress != null) sections.add("accountProgress", progress.deepCopy());
        return submitSnapshot(playerId, accountId, lease, snapshotId, sections);
    }

    /** 転職は汎用PUTではなく、選択中キャラクター・書込リース・進行版を検証する既存保存を使う。 */
    public void saveClassSelection(UUID player, UUID account, UUID operation, UUID lease, JsonObject progress)
            throws IOException {
        if (!new JsonPrimitive(account.toString()).equals(progress.get("accountId")))
            throw new IOException("職業変更の保存先が一致しません");
        var sections = new JsonObject();
        sections.add("accountProgress", progress.deepCopy());
        var receipt = submitSnapshot(player, account, lease, operation, sections);
        confirmSection(receipt, "accountProgress", progress, "expectedProgressVersion", "progressVersion");
    }

    /** 管理コマンドが計算した進行だけを、現在のリースと進行版で保存する。 */
    public void saveAdministrativeProgress(UUID player, UUID account, UUID operation, UUID lease, JsonObject progress,
            java.util.function.BooleanSupplier current) throws IOException {
        if (account == null || operation == null || operation.equals(new UUID(0L, 0L)) || progress == null
                || !new JsonPrimitive(account.toString()).equals(progress.get("accountId")))
            throw new IOException("管理コマンドの進行保存先が一致しません");
        var sections = new JsonObject();
        sections.add("accountProgress", progress.deepCopy());
        var receipt = submitCurrentSnapshot(player, account, operation, lease, sections, current);
        confirmSection(receipt, "accountProgress", progress, "expectedProgressVersion", "progressVersion");
    }

    private JsonObject submitCurrentSnapshot(UUID player, UUID account, UUID operation, UUID lease, JsonObject sections,
                                             java.util.function.BooleanSupplier current) throws IOException {
        if (!current.getAsBoolean() || !hasCharacterRuntime(player, account, lease))
            throw new SnapshotConflict("現在の参加セッションでは保存できません");
        inventoryAccount(player, account);
        var authority = characterRuntime().proof(player, account, lease);
        if (!current.getAsBoolean()) throw new SnapshotConflict("キャラクターの選択状態が変わりました");
        JsonObject receipt;
        try {
            receipt = submitSnapshotWithAuthority(player, account, operation, sections, false, authority);
        } catch (SnapshotConflict | RequestRejected rejected) {
            throw rejected;
        } catch (IOException uncertain) {
            // 応答が不明でも新しい操作や再計算をせず、送った操作の受領書だけを照会する。
            if (Thread.currentThread().isInterrupted() || !current.getAsBoolean()) throw uncertain;
            receipt = findInventorySnapshot(account, operation);
            if (receipt == null) throw uncertain;
        }
        return receipt;
    }

    public record ConfirmedFieldDeathExperience(int level, long experience, boolean rebirth) {}

    public Optional<ConfirmedFieldDeathExperience> applyFieldDeathExperience(UUID player, UUID account, UUID lease,
            UUID operation, java.util.function.BooleanSupplier current) throws IOException {
        if (!current.getAsBoolean()) return Optional.empty();
        var result = fieldDeathExperience.apply(player, account, lease, operation, current);
        if (result != FieldDeathExperienceSave.Outcome.APPLIED
                && result != FieldDeathExperienceSave.Outcome.ALREADY_APPLIED) return Optional.empty();
        if (!current.getAsBoolean()) return Optional.empty();
        var persisted = inventoryAccount(player, account);
        int level = persisted.get("level").getAsInt();
        var original = persisted.get("rebirthOriginalLevel");
        boolean rebirth = original != null && !original.isJsonNull() && original.getAsInt() > level;
        return Optional.of(new ConfirmedFieldDeathExperience(level, persisted.get("totalExperience").getAsLong(), rebirth));
    }

    static final class FieldDeathProgressRejected extends IOException {
        private FieldDeathProgressRejected(SnapshotConflict cause) { super(cause); }
    }

    /** 通常死亡の差分を送信し、通信断では同じ操作の受領を照会する。 */
    void savePreparedFieldDeathExperience(UUID player, UUID account, UUID lease, UUID operation, JsonObject progress,
                                          java.util.function.BooleanSupplier current) throws IOException {
        if (account == null || operation == null || operation.equals(new UUID(0L, 0L)) || progress == null
                || !Set.of("accountId", "clientRevision", "expectedProgressVersion", "level", "totalExperience",
                        "classId", "classLevel", "classExperience").equals(progress.keySet())
                || !new JsonPrimitive(account.toString()).equals(progress.get("accountId")))
            throw new IOException("死亡時の経験値保存対象が一致しません");
        var sections = new JsonObject();
        sections.add("accountProgress", progress.deepCopy());
        if (!hasCharacterRuntime(player, account, lease))
            throw new SnapshotConflict("現在の参加セッションでは保存できません");
        inventoryAccount(player, account);
        var proof = characterRuntime().proof(player, account, lease);
        if (!current.getAsBoolean()) throw new IOException("死亡時のキャラクターが変更されました");
        try {
            var receipt = submitSnapshotWithAuthority(player, account, operation, sections, false, proof);
            confirmSection(receipt, "accountProgress", progress, "expectedProgressVersion", "progressVersion");
        } catch (SnapshotConflict conflict) {
            if (conflict.rejectedProgress) throw new FieldDeathProgressRejected(conflict);
            throw conflict;
        } catch (RequestRejected rejected) {
            throw rejected;
        } catch (IOException uncertain) {
            if (Thread.currentThread().isInterrupted() || !current.getAsBoolean()
                    || !findFieldDeathExperienceCommit(account, operation,
                        progress.get("expectedProgressVersion").getAsInt(), progress.get("clientRevision").getAsLong()))
                throw uncertain;
        }
    }

    /** 応答不明時は発行済みの操作を照会する。未掲載でも再送はしない。 */
    boolean findFieldDeathExperienceCommit(UUID account, UUID operation, int expectedVersion, long revision)
            throws IOException {
        if (account == null || operation == null || operation.equals(new UUID(0L, 0L))
                || expectedVersion < 1 || revision != (long) expectedVersion + 1L)
            throw new IOException("死亡時の経験値保存結果の照会条件が不正です");
        var receipt = findInventorySnapshot(account, operation);
        if (receipt == null) return false;
        var progress = new JsonObject();
        progress.addProperty("expectedProgressVersion", expectedVersion);
        progress.addProperty("clientRevision", revision);
        confirmSection(receipt, "accountProgress", progress, "expectedProgressVersion", "progressVersion");
        return true;
    }

    public JsonObject saveAdventureSnapshot(UUID player, UUID account, UUID operation, UUID lease,
                                            JsonObject inventories, JsonObject adventure, JsonObject progress)
            throws IOException {
        if (!Set.of("inventories", "equipment").containsAll(inventories.keySet())
                || !account.toString().equalsIgnoreCase(adventure.get("accountId").getAsString()))
            throw new IOException("冒険記録の保存対象が一致しません");
        var sections = inventories.deepCopy();
        sections.add("adventureRecords", adventure.deepCopy());
        if (progress != null) sections.add("accountProgress", progress.deepCopy());
        return submitSnapshot(player, account, lease, operation, sections);
    }

    public JsonArray adventureMobRecords(UUID account, String category) throws IOException {
        String path = "adventure-record/mob?account_id=" + account;
        if (category != null && !category.isBlank()) {
            path += "&category=" + URLEncoder.encode(category, StandardCharsets.UTF_8);
        }
        return get(api, path, false).getAsJsonArray();
    }

    public JsonArray adventureDungeonRecords(UUID account) throws IOException {
        return get(api, "adventure-record/dungeon?account_id=" + account, false).getAsJsonArray();
    }

    public Set<LocalDate> loginBonusClaimDates(UUID account, YearMonth month) throws IOException {
        var result = get(api, "login-bonus/claims?account_id=" + account
                + "&from=" + month.atDay(1) + "&to=" + month.atEndOfMonth(), false);
        return LoginBonusSnapshot.claimDates(result, account, month);
    }

    /** Isolated gathering transport: uses the normal character snapshot transaction without auto-resubmission.
     * Gameplay does not call this path until gathering's award and lease handoff are validated together. */
    public JsonObject savePreparedGatheringSnapshot(UUID player, UUID account, UUID operation, UUID lease,
                                               JsonObject inventory, JsonObject quest, JsonObject progress)
            throws IOException {
        java.util.Objects.requireNonNull(inventory);
        if (operation == null || operation.equals(new UUID(0L, 0L))
                || !Set.of("inventories", "equipment").containsAll(inventory.keySet()))
            throw new IOException("採集の保存対象が不正です");
        var sections = inventory.deepCopy();
        if (quest != null) {
            gatheringState(account, quest, "expectedVersion");
            if (!List.of("activeQuests", "completions", "cooldowns").stream()
                    .allMatch(name -> quest.has(name) && quest.get(name).isJsonArray()))
                throw new IOException("採集クエストの保存内容が不正です");
            sections.add("questState", quest.deepCopy());
        }
        if (progress != null) {
            gatheringState(account, progress, "expectedProgressVersion");
            sections.add("accountProgress", progress.deepCopy());
        }
        if (sections.isEmpty()) throw new IOException("採集の保存対象がありません");
        var result = submitSnapshot(player, account, lease, operation, sections, false);
        confirmPreparedGatheringSnapshot(result, quest, progress);
        return result;
    }

    public static void confirmPreparedGatheringSnapshot(JsonObject ack, JsonObject quest, JsonObject progress) throws IOException {
        if (ack == null) throw new IOException("採集の保存結果がありません");
        if (quest != null) confirmSection(ack, "questState", quest, "expectedVersion", "version");
        if (progress != null)
            confirmSection(ack, "accountProgress", progress, "expectedProgressVersion", "progressVersion");
    }

    private static void gatheringState(UUID account, JsonObject state, String version) throws IOException {
        try {
            if (new JsonPrimitive(account.toString()).equals(state.get("accountId"))
                    && state.get(version).getAsBigDecimal().longValueExact() >= 0L
                    && state.get(version).getAsBigDecimal().longValueExact() < Long.MAX_VALUE
                    && state.get("clientRevision").getAsLong() >= 0L) return;
        } catch (RuntimeException invalid) {
            throw new IOException("採集の保存対象が不正です", invalid);
        }
        throw new IOException("採集の保存先または版番号が一致しません");
    }

    public JsonObject saveLoginBonusSnapshot(UUID player, UUID account, UUID operation, UUID lease,
                                              JsonObject completedState, LocalDate date, long revision)
            throws IOException {
        if (!Set.of("inventories", "equipment").containsAll(completedState.keySet())
                || !(completedState.get("inventories") instanceof JsonArray rows) || rows.isEmpty() || revision < 0)
            throw new IOException("ログイン報酬の保存内容が不正です");
        var sections = completedState.deepCopy();
        sections.add("loginBonusClaims", LoginBonusSnapshot.section(date, revision));
        return submitSnapshot(player, account, lease, operation, sections);
    }

    public static void confirmLoginBonusSnapshot(JsonObject ack, LocalDate date, long revision) throws IOException {
        LoginBonusSnapshot.confirm(ack, date, revision);
    }

    public JsonObject saveMailClaimSnapshot(UUID player, UUID account, UUID operation, UUID lease,
                                            JsonObject inventories, JsonObject mailClaim) throws IOException {
        if (!Set.of("inventories", "equipment").containsAll(inventories.keySet())
                || !new JsonPrimitive(account.toString()).equals(mailClaim.get("accountId")))
            throw new IOException("メール報酬の保存対象が一致しません");
        var sections = inventories.deepCopy();
        sections.add("mailClaim", mailClaim.deepCopy());
        return submitSnapshot(player, account, lease, operation, sections);
    }

    public static void confirmMailClaimSnapshot(JsonObject ack, JsonObject mailClaim) throws IOException {
        if (ack != null && ack.get("mailClaim") instanceof JsonObject saved
                && saved.get("clientRevision") instanceof JsonPrimitive revision && revision.isString()
                && revision.equals(mailClaim.get("clientRevision"))
                && saved.get("mailId") instanceof JsonPrimitive id && id.isString() && id.equals(mailClaim.get("mailId"))
                && saved.get("version") instanceof JsonPrimitive version && version.isNumber()
                && saved.get("readAt") instanceof JsonPrimitive readAt && readAt.isString()
                && !readAt.getAsString().isBlank()) return;
        throw new IOException("メール報酬の保存結果を確認できません");
    }

    public static void confirmAdventureSnapshot(JsonObject ack, JsonObject adventure, JsonObject progress)
            throws IOException {
        try {
            var row = ack.getAsJsonObject("adventureRecords");
            if (row == null || !adventure.get("clientRevision").equals(row.get("clientRevision")))
                throw new IOException("冒険記録の保存結果が一致しません");
        } catch (RuntimeException invalid) {
            throw new IOException("冒険記録の保存結果の形式が不正です", invalid);
        }
        if (progress != null)
            confirmSection(ack, "accountProgress", progress, "expectedProgressVersion", "progressVersion");
    }

    public static void confirmQuestSnapshot(JsonObject ack, JsonObject quest, JsonObject progress) throws IOException {
        confirmSection(ack, "questState", quest, "expectedVersion", "version");
        if (progress != null)
            confirmSection(ack, "accountProgress", progress, "expectedProgressVersion", "progressVersion");
    }

    private static void confirmSection(JsonObject ack, String section, JsonObject sent, String expected, String version)
            throws IOException {
        try {
            var saved = ack.getAsJsonObject(section);
            if (saved != null && sent.get("clientRevision").equals(saved.get("clientRevision"))
                    && saved.get(version).getAsLong() == sent.get(expected).getAsLong() + 1) return;
        } catch (RuntimeException invalid) {
            throw new IOException("クエスト保存結果の形式が不正です", invalid);
        }
        throw new IOException("クエスト保存結果の版番号が一致しません");
    }

    public JsonObject inventoryAccount(UUID playerId, UUID accountId) throws IOException {
        return gameplayAccount(selectedAccount(playerId, accountId));
    }

    private static JsonObject gameplayAccount(JsonObject account) throws IOException {
        if (account.get("mode").getAsInt() != 0)
            throw new SnapshotConflict("通常プレイ用のキャラクターではありません", false, false, true, false);
        return account;
    }

    private JsonObject selectedAccount(UUID playerId, UUID accountId) throws IOException {
        return selectAccount(playerId, accountId, (path, missing) -> get(api, path, missing));
    }

    private static JsonObject selectAccount(UUID playerId, UUID accountId, CharacterLoader.Reader reader)
            throws IOException {
        var selected = new CharacterLoader(reader, null).select(playerId);
        if (selected.account() == null || !accountId.toString().equalsIgnoreCase(selected.account().get("uuid").getAsString()))
            throw new SnapshotConflict("選択中のプレイ用キャラクターが一致しません", false, false, true, false);
        return selected.account();
    }

    public JsonElement inventoryGet(String path) throws IOException {
        String id="[0-9a-fA-F-]{36}";
        if(!path.matches("Inventory\\?account_id="+id+"|Inventory/"+id+"/entries|equipment/loadouts\\?account_id="+id+
                "&loadout_profile=GAME|equipment/(?:instances|loadouts)/"+id)) throw new IOException("不明な所持品API要求です");
        return get(api,path,false);
    }

    /** 同じ個体作成を照会・再送するときに保持する要求。 */
    public record PetGrant(UUID accountId, UUID operationId, String speciesId, String itemId, boolean egg) {}

    public static final class PetGrantRejected extends IOException {
        private PetGrantRejected(IOException cause) {
            super("ペット付与要求が拒否されました", cause);
        }
    }

    /** 卵または孵化済み個体のアイテム ID に一意に対応するペット種を返す。 */
    public String petGrantSpecies(String itemId, boolean egg) throws IOException {
        var response = get(api, "pet/master", true);
        if (response == null) return null;
        if (!(response instanceof JsonObject master) || !(master.get("species") instanceof JsonArray species))
            throw new IOException("ペットマスターの形式が不正です");
        String match = null;
        for (var value : species) {
            if (!(value instanceof JsonObject row)) throw new IOException("ペット種の形式が不正です");
            String reference = petText(row, egg ? "eggItemId" : "petItemId");
            if (!itemId.equalsIgnoreCase(reference.substring(reference.indexOf(':') + 1).strip())) continue;
            String id = petText(row, "id");
            if (match != null || id.isBlank()) return null;
            match = id;
        }
        return match;
    }

    /** 原子的に個体と BAG の所有行を作成する。HTTP 結果が不明な場合は呼出元で同じ要求を保つ。 */
    public void createPetGrant(PetGrant grant, boolean retry) throws IOException {
        var body = new JsonObject();
        body.addProperty("operationId", grant.operationId().toString());
        body.addProperty("updatedBy", grant.accountId().toString());
        body.addProperty("speciesId", grant.speciesId());
        String path = petAccountPath(grant) + (grant.egg() ? "/eggs" : "/admin-grants");
        var request = HttpRequest.newBuilder(api.resolve(path)).header("X-Api-Key", apiKey)
                .header("Content-Type", "application/json").timeout(Duration.ofSeconds(8))
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
        try {
            validatePetGrant(grant, send(request, false), retry);
        } catch (SnapshotConflict | RequestRejected rejected) {
            throw new PetGrantRejected(rejected);
        }
    }

    /** API が同じ所有者の操作について作成済みの受領記録を返す場合に true。 */
    public boolean findPetGrant(PetGrant grant) throws IOException {
        var receipt = get(api, petAccountPath(grant) + "/operations/" + grant.operationId(), true);
        if (receipt == null) return false;
        validatePetGrant(grant, receipt, true);
        return true;
    }

    private static String petAccountPath(PetGrant grant) {
        return "pet/accounts/" + grant.accountId();
    }

    private static void validatePetGrant(PetGrant grant, JsonElement value, boolean receipt) throws IOException {
        if (!(value instanceof JsonObject response)
                || !(response.get("inventorySnapshot") instanceof JsonObject inventory)
                || !grant.accountId().toString().equalsIgnoreCase(petText(inventory, "accountId"))
                || !(inventory.get("coveredEntryIds") instanceof JsonArray entries)
                || entries.size() != 1 || !petUuid(entries.get(0)))
            throw new IOException("ペット付与の確定応答と所有者が一致しません");
        var instance = response.get("instance");
        // 照会や再送時は現在の個体を返すため、孵化や移転後も元の操作は確定済み。
        if (receipt && (instance == null || instance.isJsonNull())) return;
        if (!(instance instanceof JsonObject pet)
                || !grant.accountId().toString().equalsIgnoreCase(petText(pet, "accountId"))
                || !grant.speciesId().equalsIgnoreCase(petText(pet, "speciesId"))
                || !petUuid(pet.get("instanceId")))
            throw new IOException("ペット個体の所有者または種が一致しません");
        if (!receipt && (!grant.itemId().equalsIgnoreCase(petText(pet, "itemId"))
                || !(pet.get("isEgg") instanceof JsonPrimitive flag) || !flag.isBoolean()
                || flag.getAsBoolean() != grant.egg()
                || !matchesNewPetEntry(grant, inventory, entries.get(0).getAsString(), petText(pet, "instanceId"))))
            throw new IOException("作成したペット個体が要求と一致しません");
    }

    private static boolean matchesNewPetEntry(PetGrant grant, JsonObject inventory, String id, String instance) {
        if (!(inventory.get("entries") instanceof JsonArray rows) || rows.size() != 1
                || !(rows.get(0) instanceof JsonObject row)) return false;
        String category = grant.egg() ? "pet_egg" : "pet";
        return id.equalsIgnoreCase(petText(row, "inventoryEntryId"))
                && instance.equalsIgnoreCase(petText(row, "instanceId"))
                && category.equalsIgnoreCase(petText(row, "instanceType"))
                && category.equalsIgnoreCase(petText(row, "itemCategory"))
                && grant.itemId().equalsIgnoreCase(petText(row, "itemId"))
                && row.get("quantity") instanceof JsonPrimitive quantity && quantity.isNumber()
                && "1".equals(quantity.getAsString());
    }

    private static boolean petUuid(JsonElement value) {
        return value instanceof JsonPrimitive primitive && primitive.isString()
                && primitive.getAsString().matches("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
    }

    private static String petText(JsonObject value, String key) {
        return value.get(key) instanceof JsonPrimitive field && field.isString() ? field.getAsString() : "";
    }

    public boolean englishAvailable() { return messages.englishAvailable(); }

    /** ゲーム内で発行者に一度表示する Web ログイン情報。 */
    public record WebLoginChallenge(String code, Instant expiresAt, String url) {
        /** @return コードやログイン先を含まない表示情報 */
        @Override
        public String toString() {
            return "WebLoginChallenge[expiresAt=" + expiresAt + "]";
        }
    }

    /**
     * 接続時に認証された本人の UUID と名前でログインコードを発行します。
     * @param userId 接続プレイヤーのユーザー UUID
     * @param mcid 接続プレイヤーの登録名
     * @return 一時ログイン情報
     * @throws IOException 登録が存在しない場合、または API 応答を確認できない場合
     */
    public WebLoginChallenge issueWebLoginChallenge(UUID userId, String mcid) throws IOException {
        var payload = new JsonObject();
        payload.addProperty("userUuid", userId.toString());
        payload.addProperty("mcid", mcid);
        payload.addProperty("serverId", serverId);
        payload.addProperty("requestedAt", Instant.now().toString());
        var request = HttpRequest.newBuilder(api.resolve("web-auth/challenges"))
                .header("X-Api-Key", apiKey)
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(20))
                .POST(HttpRequest.BodyPublishers.ofString(payload.toString()))
                .build();
        try {
            var result = send(request, false, true).getAsJsonObject();
            UUID.fromString(result.get("challengeId").getAsString());
            String code = result.get("loginCode").getAsString();
            Instant expiresAt = Instant.parse(result.get("expiresAt").getAsString());
            String url = result.get("loginUrl").getAsString();
            if (code.isBlank() || url.isBlank()) throw new IOException("Webログイン情報が不正です");
            return new WebLoginChallenge(code, expiresAt, url);
        } catch (RuntimeException invalid) {
            throw new IOException("Webログイン応答の形式が不正です");
        }
    }

    /**
     * コンソール用に、一意に登録されている MCID のログインコードを発行します。
     * @param mcid コンソールで指定された完全一致の登録名
     * @return 一時ログイン情報。未登録または複数登録の場合は null
     * @throws IOException API 応答を確認できない場合
     */
    public WebLoginChallenge issueWebLoginChallengeForMcid(String mcid) throws IOException {
        String name = mcid.strip();
        if (name.isEmpty()) return null;
        JsonElement resolved;
        try {
            resolved = get(api, "web-auth/users/by-mcid/" + URLEncoder.encode(name, StandardCharsets.UTF_8), true);
        } catch (SnapshotConflict ambiguous) {
            return null;
        }
        if (resolved == null) return null;
        UUID userId;
        String registeredMcid;
        try {
            var user = resolved.getAsJsonObject();
            userId = UUID.fromString(user.get("userUuid").getAsString());
            registeredMcid = user.get("mcid").getAsString();
        } catch (RuntimeException invalid) {
            throw new IOException("Webログイン対象の形式が不正です");
        }
        if (!name.equalsIgnoreCase(registeredMcid)) throw new IOException("Webログイン対象が一致しません");
        return issueWebLoginChallenge(userId, registeredMcid);
    }

    public MailService mailService() {
        return new MailService((method, path, body) -> switch (method) {
            case "GET" -> get(api, path, false);
            case "PUT" -> runtimeRequest("PUT", path, body, Map.of());
            default -> throw new IOException("対応していないメールAPIのメソッドです");
        });
    }

    public int unreadMailCount(UUID accountId) throws IOException {
        int count=get(api,"mail/unread-count?account_id="+accountId,false).getAsJsonObject().get("count").getAsInt();
        if(count<0) throw new IOException("未読件数が不正です");
        return count;
    }

    public boolean hasOtherByGlobalIp(UUID playerId, java.net.InetAddress address) throws IOException {
        var ip=java.net.URLEncoder.encode(address.getHostAddress(),java.nio.charset.StandardCharsets.UTF_8);
        return get(api,"User/by-ip?globalIp="+ip+"&excludeUuid="+playerId,false).getAsBoolean();
    }

    public int saveControls(UUID playerId,UUID accountId,UUID lease,UUID operationId,int expectedVersion,int selectedHotbarSlot,float yaw,float pitch) throws IOException {
        if(expectedVersion<0 || expectedVersion==Integer.MAX_VALUE || selectedHotbarSlot<0 || selectedHotbarSlot>8 ||
                !Float.isFinite(yaw) || !Float.isFinite(pitch) || pitch < -90 || pitch > 90) throw new IOException("操作状態が不正です");
        float normalized=yaw%360f;
        if(normalized>=180f) normalized-=360f;
        if(normalized< -180f) normalized+=360f;
        var controls=new JsonObject();
        controls.addProperty("accountId",accountId.toString()); controls.addProperty("expectedVersion",expectedVersion);
        controls.addProperty("selectedHotbarSlot",selectedHotbarSlot); controls.addProperty("viewYaw",normalized); controls.addProperty("viewPitch",pitch);
        var payload=new JsonObject(); payload.add("accountControls",controls);
        var ack=submitSnapshot(playerId,accountId,lease,operationId,payload).getAsJsonObject("accountControls");
        if(ack==null || !accountId.toString().equalsIgnoreCase(ack.get("accountId").getAsString()) ||
                ack.get("version").getAsInt()!=expectedVersion+1) throw new IOException("操作状態の保存応答が不正です");
        return expectedVersion+1;
    }

    private static final Set<String> INVENTORY_SECTIONS = Set.of(
            "inventories", "loadouts", "equipment", "deletedEquipmentInstanceIds", "deletedPetInstanceIds");

    /** 所持品とロードアウト、個体破棄、ウェイストーン解放を一括保存する。 */
    public JsonObject saveInventorySnapshot(UUID player, UUID account, UUID lease, UUID operation, JsonObject sections) throws IOException {
        return saveInventorySnapshot(player, account, lease, operation, sections, true);
    }

    public JsonObject saveSettlementSnapshot(UUID player, UUID account, UUID lease, UUID operation, JsonObject sections) throws IOException {
        return saveInventorySnapshot(player, account, lease, operation, sections, false);
    }

    private JsonObject saveInventorySnapshot(UUID player, UUID account, UUID lease, UUID operation,
                                             JsonObject sections, boolean autoRetry) throws IOException {
        if (sections.isEmpty() || sections.keySet().stream()
                .anyMatch(section -> !INVENTORY_SECTIONS.contains(section) && !"waystones".equals(section)))
            throw new IOException("所持品スナップショットの対象が不正です");
        return submitSnapshot(player, account, lease, operation, sections, autoRetry);
    }

    public JsonObject savePlayTime(UUID player, UUID account, UUID lease, UUID snapshotId, long deltaSeconds)
            throws IOException {
        var playTime = new JsonObject();
        playTime.addProperty("accountId", account.toString());
        playTime.addProperty("deltaSeconds", deltaSeconds);
        var sections = new JsonObject();
        sections.add("playTime", playTime);
        return submitSnapshot(player, account, lease, snapshotId, sections, false);
    }

    public int sendActivityBatch(JsonObject batch) throws IOException {
        var request = HttpRequest.newBuilder(api.resolve("history/activity/batch"))
                .header("X-Api-Key", apiKey).header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(8))
                .POST(HttpRequest.BodyPublishers.ofString(batch.toString())).build();
        try {
            return transport.send(request).status();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("活動履歴の送信が中断されました", interrupted);
        }
    }

    public JsonObject findInventorySnapshot(UUID account, UUID operation) throws IOException {
        var saved = get(api, "player-state/snapshots/" + operation + "?accountId=" + account, true);
        if (saved == null) return null;
        if (!saved.isJsonObject()) throw new IOException("保存結果を確認できません");
        return snapshotAck(account, operation, saved.getAsJsonObject().get("ack"));
    }

    record SkillTreeCommitReceipt(int version, long clientRevision) {}

    record PreparedSkillTreeNode(String nodeId, String consumedClassId, String selectedStatus) {}

    /**
     * Transport for an unlock which the game has already validated against the same account,
     * generation and state version. Not connected to gameplay. Does not change local state or retry.
     */
    SkillTreeCommitReceipt savePreparedSkillTreeUnlock(UUID player, UUID account, UUID lease, UUID operation,
                                                       String generation, int expectedVersion, long clientRevision,
                                                       PreparedSkillTreeNode node) throws IOException {
        return savePreparedSkillTreeUnlock(player, account, lease, operation, generation, expectedVersion,
                clientRevision, node, false);
    }

    SkillTreeCommitReceipt saveValidatedSkillTreeUnlock(UUID operation, long clientRevision,
            CharacterRuntime.ValidatedSkillTreeUnlock validated) throws IOException {
        var choice = validated.node();
        return savePreparedSkillTreeUnlock(validated.owner(), validated.account(), validated.lease(), operation,
                validated.generation(), validated.version(), clientRevision,
                new PreparedSkillTreeNode(choice.nodeId(), choice.consumedClassId(), choice.selectedStatus()), true);
    }

    private SkillTreeCommitReceipt savePreparedSkillTreeUnlock(UUID player, UUID account, UUID lease, UUID operation,
            String generation, int expectedVersion, long clientRevision, PreparedSkillTreeNode node,
            boolean validated) throws IOException {
        if (operation == null || operation.equals(new UUID(0, 0)) || generation == null || generation.isBlank()
                || expectedVersion < (validated ? 0 : 1) || expectedVersion == Integer.MAX_VALUE || clientRevision < 1
                || node == null || !canonicalSkillTreeField(node.nodeId())
                || (node.consumedClassId() != null && !canonicalSkillTreeField(node.consumedClassId()))
                || (node.selectedStatus() != null && (!canonicalSkillTreeField(node.selectedStatus())
                        || node.selectedStatus().length() > 64)))
            throw new IllegalArgumentException("スキルツリーの保存条件が不正です");
        if (!hasCharacterRuntime(player, account, lease)) throw new SnapshotConflict("現在の参加セッションでは保存できません");
        inventoryAccount(player, account);
        var basis = characterRuntime().skillTreeWriteBasis(player, account, lease, generation, expectedVersion,
                validated && expectedVersion == 0 ? node.nodeId() : null);
        var nodes = basis.nodes();
        var ids = new HashSet<String>();
        for (var retained : nodes) {
            if (!(retained instanceof JsonObject row) || !(row.get("nodeId") instanceof JsonPrimitive id)
                    || !id.isString() || !canonicalSkillTreeField(id.getAsString()) || !ids.add(id.getAsString()))
                throw new SnapshotConflict("習得済みノードの保存状態が不正です");
        }
        if (!ids.add(node.nodeId())) throw new SnapshotConflict("このノードは習得済みです");

        var section = basis.authority().deepCopy();
        section.addProperty("accountId", account.toString());
        section.addProperty("expectedVersion", expectedVersion);
        section.addProperty("targetVersion", expectedVersion + 1);
        section.addProperty("clientRevision", clientRevision);
        var learned = new JsonObject();
        learned.addProperty("nodeId", node.nodeId());
        learned.addProperty("consumedClassId", node.consumedClassId());
        learned.addProperty("selectedStatus", node.selectedStatus());
        nodes.add(learned);
        section.add("unlockedNodes", nodes);
        var sections = new JsonObject();
        sections.add("skillTree", section);
        var ack = submitSnapshotWithAuthority(player, account, operation, sections, false, basis.authority());
        return matchSkillTreeCommit(ack, expectedVersion + 1, clientRevision);
    }

    boolean adoptSkillTreeUnlock(CharacterRuntime.ValidatedSkillTreeUnlock validated,
                                 SkillTreeCommitReceipt confirmed) throws IOException {
        return characterRuntime().adoptSkillTreeUnlock(validated, confirmed);
    }

    private static boolean canonicalSkillTreeField(String value) {
        return value != null && !value.isBlank() && value.equals(value.strip());
    }

    /**
     * Read back the receipt for one already submitted gameplay skill tree write. The caller must hold
     * the exact original operation and section versions. An empty result only means the outcome
     * is not known yet; it does not authorize another write or any local skill/point changes.
     */
    Optional<SkillTreeCommitReceipt> findSkillTreeCommit(UUID account, UUID operation,
                                                        int targetVersion, long clientRevision) throws IOException {
        if (account == null || operation == null || targetVersion < 1 || clientRevision < 1)
            throw new IllegalArgumentException("スキルツリーの保存照合条件が不正です");
        var response = get(api, "player-state/snapshots/" + operation + "?accountId=" + account, true);
        if (response == null) return Optional.empty();
        if (!(response instanceof JsonObject status) || !(status.get("status") instanceof JsonPrimitive kind)
                || !kind.isString() || !"COMPLETED".equals(kind.getAsString()))
            throw new IOException("スキルツリーの保存完了を確認できません");
        return Optional.of(matchSkillTreeCommit(snapshotAck(account, operation, status.get("ack")), targetVersion, clientRevision));
    }

    private static SkillTreeCommitReceipt matchSkillTreeCommit(JsonObject ack, int targetVersion, long clientRevision)
            throws IOException {
        if (!(ack.get("skillTree") instanceof JsonObject section)
                || (section.has("operation") && !section.get("operation").isJsonNull())
                || !receiptNumberEquals(section.get("version"), targetVersion)
                || !receiptNumberEquals(section.get("clientRevision"), clientRevision))
            throw new IOException("スキルツリーの保存結果が一致しません");
        return new SkillTreeCommitReceipt(targetVersion, clientRevision);
    }

    static boolean receiptNumberEquals(JsonElement value, long expected) {
        if (!(value instanceof JsonPrimitive number) || !number.isNumber()) return false;
        try {
            return number.getAsBigDecimal().longValueExact() == expected;
        } catch (ArithmeticException | NumberFormatException invalid) {
            return false;
        }
    }

    private JsonObject submitSnapshot(UUID playerId, UUID accountId, UUID lease, UUID snapshotId, JsonObject sections) throws IOException {
        return submitSnapshot(playerId, accountId, lease, snapshotId, sections, true);
    }

    private JsonObject submitSnapshot(UUID playerId, UUID accountId, UUID lease, UUID snapshotId,
                                      JsonObject sections, boolean autoRetry) throws IOException {
        if (!hasCharacterRuntime(playerId, accountId, lease)) throw new SnapshotConflict("現在の参加セッションでは保存できません");
        if (sections.size() == 1 && sections.has("playerSettings")) selectedAccount(playerId, accountId);
        else inventoryAccount(playerId,accountId);
        JsonObject proof = characterRuntime().proof(playerId,accountId,lease);
        return submitSnapshotWithAuthority(playerId, accountId, snapshotId, sections, autoRetry, proof);
    }

    private JsonObject submitSnapshotWithAuthority(UUID playerId, UUID accountId, UUID snapshotId,
                                                   JsonObject sections, boolean autoRetry, JsonObject proof) throws IOException {
        var payload = sections.deepCopy();
        payload.addProperty("snapshotId", snapshotId.toString());
        payload.addProperty("accountId", accountId.toString());
        payload.addProperty("updatedBy", playerId.toString());
        payload.add("runtimeAuthority",proof);
        var req = HttpRequest.newBuilder(api.resolve("player-state/snapshots")).header("X-Api-Key", apiKey)
                .header("Content-Type", "application/json").timeout(Duration.ofSeconds(8))
                .POST(HttpRequest.BodyPublishers.ofString(payload.toString())).build();
        if (!autoRetry) return snapshotAck(accountId, snapshotId, sendSnapshot(req, accountId, proof));
        JsonElement ack;
        try {
            ack = sendSnapshot(req,accountId,proof);
        } catch (SnapshotConflict | RequestRejected rejected) {
            throw rejected;
        } catch (IOException uncertain) {
            if (Thread.currentThread().isInterrupted()) throw uncertain;
            var saved = get(api, "player-state/snapshots/" + snapshotId + "?accountId=" + accountId, true);
            if (saved == null) {
                characterRuntime().proof(playerId,accountId,UUID.fromString(proof.get("accountSessionId").getAsString()));
                ack = sendSnapshot(req,accountId,proof);
            } else ack = saved.getAsJsonObject().get("ack");
        }
        return snapshotAck(accountId, snapshotId, ack);
    }

    private static JsonObject snapshotAck(UUID account, UUID operation, JsonElement ack) throws IOException {
        if (ack == null || !ack.isJsonObject()) throw new IOException("保存結果を確認できません");
        var result = ack.getAsJsonObject();
        if (!result.has("snapshotId") || !result.get("snapshotId").isJsonPrimitive()
                || !operation.toString().equalsIgnoreCase(result.get("snapshotId").getAsString())
                || !result.has("accountId") || !result.get("accountId").isJsonPrimitive()
                || !account.toString().equalsIgnoreCase(result.get("accountId").getAsString()))
            throw new IOException("保存結果が一致しません");
        return result;
    }
    private JsonElement sendSnapshot(HttpRequest request, UUID accountId, JsonObject proof) throws IOException {
        try { return send(request,false); }
        catch (SnapshotConflict conflict) {
            if (conflict.authorityLost) characterRuntime().invalidate(accountId,UUID.fromString(proof.get("accountSessionId").getAsString()));
            throw conflict;
        }
    }

    public String message(String language, String key) {
        return messages.text(language, key);
    }

    public MessageCatalog messages() { return messages; }

    private String render(String language, String key, Map<String, String> values) {
        return messages.format(language, key, values);
    }

    JsonObject resourcePack() throws IOException {
        if (!pack.has("public_base")) {
            JsonObject fixed = pack.deepCopy();
            fixed.remove("published_features"); // 固定URLでは設定ファイルを配布マニフェストとみなさない。
            return fixed;
        }
        return JavaPackDistribution.resolve(pack, resourcePackManifest());
    }

    /** ワールド ID の指定だけで起動データを組み立てる既存入口。 */
    public JsonObject bootstrap(List<String> worldIds) throws IOException {
        var definitions = new JsonArray();
        for (String id : worldIds) {
            var world = get(api, "World/" + id, false).getAsJsonObject();
            if (!id.equals(world.get("id").getAsString())) throw new IOException("ワールドIDが一致しません");
            definitions.add(world);
        }
        return bootstrap(worldIds, definitions);
    }

    public JsonObject bootstrap(List<String> worldIds, JsonArray definitions) throws IOException {
        Set<String> loaded = Set.copyOf(worldIds);
        JsonArray worlds = new JsonArray();
        for (var definition : definitions) {
            JsonObject world = definition.getAsJsonObject();
            String id = world.get("id").getAsString();
            if (!loaded.contains(id)) continue;
            JsonObject spawn = world.getAsJsonObject("spawnLocation").deepCopy();
            spawn.addProperty("id", id);
            var worldName = world.get("baseWorldPath");
            if (worldName != null && !worldName.isJsonNull() && !worldName.getAsString().isBlank()) {
                spawn.add("world_name", worldName);
            }
            worlds.add(spawn);
        }
        if (worlds.size() != loaded.size()) throw new IOException("起動に必要なワールドの定義が不足しています");
        var data = npcState(worldPlacements(), worldIds);
        data.add("worlds", worlds);
        data.add("pack", resourcePack());
        data.add("messages", messages.japaneseMessages());
        return data;
    }

    public JsonObject worldPlacements() throws IOException {
        return validatePlacements(get(placements, "world-placements/" + placementEnvironment, false));
    }

    public boolean placementsReadOnly() {
        return !placementEnvironment.equals("dev");
    }

    public boolean canWriteWorldPlacements() {
        return !placementsReadOnly() && !placementWriteKey.isBlank();
    }

    public JsonObject saveNpcPlacement(String revision, JsonObject placement) throws IOException {
        var body = new JsonObject();
        body.addProperty("expectedRevision", revision);
        body.add("placement", placement);
        String id = UUID.fromString(placement.get("placementId").getAsString()).toString();
        return putWorldPlacements("world-placements/" + placementEnvironment + "/" + id, body,
                snapshot -> containsNpcPlacement(snapshot, placement));
    }

    public record NpcRemoval(JsonObject snapshot, int count) {}

    /** 対象の有効な配置だけを削除し、他の配置は同じ revision のまま一括で引き継ぐ。 */
    public NpcRemoval removeNpcPlacements(JsonObject previous, String npcId) throws IOException {
        var retained = new JsonArray();
        Set<String> removed = new HashSet<>();
        for (JsonElement entry : previous.getAsJsonArray("placements")) {
            JsonObject row = entry.getAsJsonObject();
            if ("npc".equals(row.get("kind").getAsString()) && row.get("enabled").getAsBoolean()
                    && npcId.equals(row.get("templateId").getAsString())) {
                removed.add(row.get("placementId").getAsString());
            } else {
                retained.add(row);
            }
        }
        if (removed.isEmpty()) return new NpcRemoval(previous, 0);
        var body = new JsonObject();
        body.add("expectedRevision", previous.get("revision"));
        body.add("placements", retained);
        var saved = putWorldPlacements("world-placements/" + placementEnvironment, body,
                snapshot -> snapshot.getAsJsonArray("placements").asList().stream()
                        .noneMatch(entry -> removed.contains(entry.getAsJsonObject().get("placementId").getAsString())));
        return new NpcRemoval(saved, removed.size());
    }

    /** 版を指定し、同じ配置を含む確定済みスナップショットを返す。 */
    public JsonObject saveWaystonePlacement(String revision, JsonObject placement) throws IOException {
        return saveWorldPlacement(revision, placement);
    }

    /** 版を指定して一件を削除し、対象 ID がないことを確認したスナップショットを返す。 */
    public JsonObject deleteWaystonePlacement(String revision, String id) throws IOException {
        return deleteWorldPlacement(revision, id);
    }

    /** 版を指定し、訓練用カカシ配置を含む確定済みスナップショットを返す。 */
    public JsonObject saveDummyPlacement(String revision, JsonObject placement) throws IOException {
        return saveWorldPlacement(revision, placement);
    }

    /** 版を指定して訓練用カカシ配置を削除したスナップショットを返す。 */
    public JsonObject deleteDummyPlacement(String revision, String id) throws IOException {
        return deleteWorldPlacement(revision, id);
    }

    public JsonObject saveWorldPlacement(String revision, JsonObject placement) throws IOException {
        String id = placement.get("placementId").getAsString();
        var body = new JsonObject();
        body.addProperty("expectedRevision", revision);
        body.add("placement", placement);
        return putWorldPlacements(placementPath(id), body, snapshot -> {
            for (var entry : snapshot.getAsJsonArray("placements")) {
                var row = entry.getAsJsonObject();
                if (id.equals(row.get("placementId").getAsString())) return matchesObject(placement, row);
            }
            return false;
        });
    }

    public JsonObject deleteWorldPlacement(String revision, String id) throws IOException {
        String query = "?expectedRevision=" + URLEncoder.encode(revision, StandardCharsets.UTF_8);
        var request = placementWriteRequest(placementPath(id) + query).DELETE().build();
        return confirmPlacementWrite(request, Long.parseLong(revision),
                snapshot -> snapshot.getAsJsonArray("placements").asList().stream()
                        .noneMatch(entry -> id.equals(entry.getAsJsonObject().get("placementId").getAsString())));
    }

    private String placementPath(String id) throws IOException {
        if (!id.matches("[A-Za-z0-9_.:-]{1,128}") || id.equals(".") || id.equals(".."))
            throw new IOException("配置 ID の形式が不正です");
        return "world-placements/" + placementEnvironment + "/" + URLEncoder.encode(id, StandardCharsets.UTF_8);
    }

    private JsonObject confirmPlacementWrite(HttpRequest request, long expectedRevision,
                                             Predicate<JsonObject> confirmed) throws IOException {
        IOException unknown;
        try {
            JsonObject result = validatePlacements(send(request, false));
            if (result.get("revision").getAsLong() > expectedRevision && confirmed.test(result)) return result;
            unknown = new IOException("Dev 配置の更新応答で確定結果を確認できません");
        } catch (SnapshotConflict | RequestRejected rejected) {
            throw rejected;
        } catch (IOException failure) {
            unknown = failure;
        } catch (RuntimeException invalid) {
            unknown = new IOException("Dev 配置の更新応答が不正です", invalid);
        }
        if (Thread.currentThread().isInterrupted()) throw unknown;
        // 更新要求を繰り返さず、同じ配置 ID の確定結果を照会する。
        try {
            JsonObject refreshed = worldPlacements();
            if (refreshed.get("revision").getAsLong() > expectedRevision && confirmed.test(refreshed)) return refreshed;
        } catch (IOException | RuntimeException failure) {
            unknown.addSuppressed(failure);
        }
        throw unknown;
    }

    private static boolean containsNpcPlacement(JsonObject snapshot, JsonObject expected) {
        for (var entry : snapshot.getAsJsonArray("placements")) {
            JsonObject row = entry.getAsJsonObject();
            if (!row.get("placementId").equals(expected.get("placementId"))) continue;
            for (String field : List.of("kind", "templateId", "worldId", "worldName", "x", "y", "z", "enabled")) {
                if (!row.get(field).equals(expected.get(field))) return false;
            }
            return row.get("yaw").getAsFloat() == expected.get("yaw").getAsFloat()
                    && row.get("pitch").getAsFloat() == expected.get("pitch").getAsFloat();
        }
        return false;
    }

    private static boolean matchesObject(JsonObject expected, JsonObject saved) {
        for (var field : expected.entrySet()) {
            var value = saved.get(field.getKey());
            if (value == null) value = JsonNull.INSTANCE;
            if (field.getValue() instanceof JsonObject nested) {
                if (!(value instanceof JsonObject object) || !matchesObject(nested, object)) return false;
            } else if (field.getKey().equals("yaw") || field.getKey().equals("pitch")) {
                // 配置 API の向きは単精度。JSON を経由した小数を同じ精度に揃えて照合する。
                if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
                        || field.getValue().getAsFloat() != value.getAsFloat()) return false;
            } else if (!field.getValue().equals(value)) {
                return false;
            }
        }
        return true;
    }

    private JsonObject putWorldPlacements(String path, JsonObject body, Predicate<JsonObject> confirmed)
            throws IOException {
        var request = placementWriteRequest(path)
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
        return confirmPlacementWrite(request, body.get("expectedRevision").getAsLong(), confirmed);
    }

    private HttpRequest.Builder placementWriteRequest(String path) throws IOException {
        if (placementsReadOnly()) throw new IOException("この配置環境は読み取り専用です");
        if (placementWriteKey.isBlank()) throw new IOException("Dev 配置の更新キーが設定されていません");
        return HttpRequest.newBuilder(placements.resolve(path))
                .header("X-Api-Key", apiKey)
                .header("X-World-Placement-Key", placementWriteKey)
                .timeout(Duration.ofSeconds(20));
    }

    private static JsonObject validatePlacements(JsonElement payload) throws IOException {
        try {
            var snapshot = payload.getAsJsonObject();
            if (snapshot.get("schemaVersion").getAsInt() == 1
                    && Long.parseLong(snapshot.get("revision").getAsString()) >= 0
                    && snapshot.get("placements").isJsonArray()) return snapshot;
        } catch (RuntimeException invalid) {
            throw new IOException("世界配置の応答が不正です", invalid);
        }
        throw new IOException("世界配置の応答が不正です");
    }

    public JsonObject npcState(JsonObject snapshot, List<String> worldIds) throws IOException {
        var templates = get(api, "Mob?category=NPC", false).getAsJsonArray();
        Map<String, JsonObject> masters = new HashMap<>();
        for (var entry : templates) {
            var master = entry.getAsJsonObject();
            masters.put(master.get("id").getAsString(), master);
        }
        // 一覧は配置コマンド用の概要だけ。配置済みの種別だけ詳細を1回ずつ取得する。
        Map<String, JsonObject> details = new HashMap<>();
        Set<String> loadedWorlds = Set.copyOf(worldIds);
        JsonArray npcs = new JsonArray();
        JsonArray spawners = new JsonArray();
        for (var entry : snapshot.getAsJsonArray("placements")) {
            var p = entry.getAsJsonObject();
            if (!p.get("enabled").getAsBoolean() || !loadedWorlds.contains(p.get("worldId").getAsString())) continue;
            String kind = p.get("kind").getAsString();
            if ("spawner".equals(kind)) {
                spawners.add(p);
                continue;
            }
            if (!"npc".equals(kind)) continue;
            String template = p.get("templateId").getAsString();
            if (!template.matches("[a-zA-Z0-9_][a-zA-Z0-9_-]{0,127}") || !masters.containsKey(template))
                throw new IOException("NPCマスターがありません　" + template);
            var master = details.get(template);
            if (master == null) {
                var payload = get(api, "Mob/" + template, false);
                if (!(payload instanceof JsonObject detail)
                        || !(detail.get("id") instanceof com.google.gson.JsonPrimitive id)
                        || !id.isString() || !template.equals(id.getAsString())
                        || !(detail.get("category") instanceof com.google.gson.JsonPrimitive category)
                        || !category.isString() || !"NPC".equalsIgnoreCase(category.getAsString())
                        || !(detail.get("name") instanceof com.google.gson.JsonPrimitive name) || !name.isString()
                        || !(detail.get("entityType") instanceof com.google.gson.JsonPrimitive entityType) || !entityType.isString())
                    throw new IOException("NPC詳細の応答形式が不正です　" + template);
                master = detail;
                details.put(template, master);
            }
            var npc = new JsonObject();
            npc.add("id", p.get("placementId"));
            npc.addProperty("template", template);
            npc.add("name", master.get("name"));
            npc.add("entity_type", master.get("entityType"));
            if (master.get("skin") instanceof JsonObject skin) npc.add("skin", skin.deepCopy());
            if (master.get("interactions") instanceof JsonObject actions) npc.add("interactions", actions.deepCopy());
            if (master.get("ai") instanceof JsonObject ai && ai.get("idle") instanceof JsonObject idle) {
                var behavior = idle.get("behavior");
                if (behavior != null && behavior.isJsonPrimitive()) npc.add("idle_behavior", behavior.deepCopy());
                if (behavior instanceof com.google.gson.JsonPrimitive idleKind && idleKind.isString()
                        && "WANDER".equalsIgnoreCase(idleKind.getAsString())) {
                    if (idle.get("wanderRadius") instanceof com.google.gson.JsonPrimitive radius && radius.isNumber())
                        npc.add("idle_wander_radius", radius.deepCopy());
                    if (idle.get("speed") instanceof com.google.gson.JsonPrimitive speed && speed.isNumber())
                        npc.add("idle_wander_speed", speed.deepCopy());
                }
            }
            npc.add("world", p.get("worldName"));
            npc.add("world_id", p.get("worldId"));
            for (String field : List.of("x", "y", "z", "yaw", "pitch")) npc.add(field, p.get(field));
            npcs.add(npc);
        }
        var data = new JsonObject();
        data.add("npcs", npcs);
        data.add("spawners", spawners);
        data.add("npc_templates", templates);
        data.add("placementSnapshot", snapshot);
        return data;
    }

    /** 一覧を起点に、スポーン地点と旧ワールドパスを含むマスターを取得します。 */
    public JsonArray worldDefinitions() throws IOException {
        var ids = new LinkedHashSet<String>();
        try {
            for (JsonElement entry : get(api, "World", false).getAsJsonArray()) {
                String id = entry.getAsJsonObject().get("id").getAsString();
                if (!id.matches("[a-z0-9][a-z0-9_-]{0,63}")) throw new IOException("ワールドIDが不正です");
                ids.add(id);
            }
            var definitions = new JsonArray();
            for (String id : ids) {
                JsonObject world = get(api, "World/" + id, false).getAsJsonObject();
                if (!id.equals(world.get("id").getAsString())) throw new IOException("ワールドIDが一致しません");
                definitions.add(world);
            }
            return definitions;
        } catch (RuntimeException invalid) {
            throw new IOException("ワールドマスターの応答形式が不正です", invalid);
        }
    }

    public JsonObject serverRecords(int limit) throws IOException {
        if (limit < 1 || limit > 100) throw new IllegalArgumentException("記録の表示件数は1〜100件です");
        return get(api, "server-records?limit=" + limit, false).getAsJsonObject();
    }

    /** 旧 Paper と同じ、選択キャラクターの解放済みウェイストーン ID を取得する。 */
    public Set<String> unlockedWaystones(UUID account) throws IOException {
        try {
            var state = get(api, "account-waystone/" + account, false).getAsJsonObject();
            if (!account.toString().equalsIgnoreCase(state.get("accountId").getAsString()))
                throw new IllegalArgumentException("accountId");
            var ids = new LinkedHashSet<String>();
            for (var value : state.getAsJsonArray("unlockedWaystoneIds")) {
                if (!value.getAsJsonPrimitive().isString() || value.getAsString().isBlank())
                    throw new IllegalArgumentException("unlockedWaystoneIds");
                ids.add(value.getAsString().toLowerCase(java.util.Locale.ROOT));
            }
            return Set.copyOf(ids);
        } catch (RuntimeException invalid) {
            throw new IOException("ウェイストーンの解放状態が不正です", invalid);
        }
    }

    /** 呼出元は接続プレイヤー本人のUUIDを渡す。返却する行は本人用の公開表示項目に限定する。 */
    public JsonObject player(UUID uuid, boolean join, String language) {
        JsonArray lines = new JsonArray();
        if (join) lines.add(message(language, "join"));
        try {
            JsonElement raw = get(api, "User/" + uuid, true);
            if (raw == null) {
                lines.add(message(language, "unknown"));
            } else {
                var user = raw.getAsJsonObject();
                if (!uuid.equals(UUID.fromString(user.get("uuid").getAsString()))) throw new IOException("プレイヤーIDが一致しません");
                var characters = new ArrayList<JsonObject>();
                for (var row : get(api, "Account?user_id=" + uuid, false).getAsJsonArray()) {
                    var account = row.getAsJsonObject();
                    if (!account.get("isDeleted").getAsBoolean() && uuid.equals(UUID.fromString(account.get("userId").getAsString()))) {
                        characters.add(account);
                    }
                }
                characters.sort(Comparator.comparingInt(account -> account.get("slotIndex").getAsInt()));
                lines.add(render(language, "account", Map.of("name", user.get("mcid").getAsString())));
                if (characters.isEmpty()) lines.add(message(language, "empty"));
                var current = user.get("accountId");
                for (var c : characters) {
                    boolean selected = current != null && !current.isJsonNull() && current.getAsString().equalsIgnoreCase(c.get("uuid").getAsString());
                    lines.add(render(language, "character", Map.of(
                            "selected", selected ? message(language, "selected") : "", "name", c.get("accountName").getAsString(),
                            "level", c.get("level").getAsString(), "class", c.get("classId").getAsString(),
                            "class_level", c.get("classLevel").getAsString())));
                }
            }
        } catch (IOException | RuntimeException unavailable) {
            LOG.log(System.Logger.Level.WARNING, "プレイヤー情報の取得に失敗しました。");
            lines.add(message(language, "unavailable"));
        }
        lines.add(message(language, "help"));
        return lines(language, lines);
    }

    private static JsonObject lines(String language, JsonArray lines) {
        var data = new JsonObject();
        data.addProperty("language", language);
        data.add("lines", lines);
        return data;
    }
}
