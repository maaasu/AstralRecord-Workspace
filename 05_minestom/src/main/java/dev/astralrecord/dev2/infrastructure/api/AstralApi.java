package dev.astralrecord.dev2.infrastructure.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterLoad;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.mail.MailService;
import dev.astralrecord.dev2.feature.playersetting.PlayerPreferences;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

/** Dev2から既存APIへ接続し、ゲーム進行は版付きスナップショットで更新する。 */
public final class AstralApi {
    private static final System.Logger LOG = System.getLogger(AstralApi.class.getName());
    record Reply(int status, String body) {}
    interface Transport { Reply send(HttpRequest request) throws IOException, InterruptedException; }
    private final Transport transport;
    private final String apiKey;
    private final URI api;
    private final URI placements;
    private final String placementWriteKey;
    private final PlayerPreferences preferences;
    private final MessageCatalog messages;
    private final JsonObject pack;
    private final Path configDirectory;
    private volatile CharacterRuntime runtime;

    public AstralApi(Path serverRoot) throws IOException {
        this(serverRoot, null);
    }

    AstralApi(Path serverRoot, Transport local) throws IOException {
        Path config = serverRoot.resolve("config");
        configDirectory = config;
        JsonObject settings = readObject(config.resolve("api.json"));
        api = endpoint(settings.get("api_base").getAsString());
        placements = endpoint(settings.get("placement_base").getAsString());
        JsonElement placementKey = settings.get("placement_write_key");
        placementWriteKey = placementKey == null || placementKey.isJsonNull() ? "" : placementKey.getAsString();
        if (placementWriteKey.chars().anyMatch(character -> character < 32 || character > 126)) {
            throw new IOException("Dev 配置の更新キーの形式が不正です");
        }
        apiKey = settings.get("api_key").getAsString();
        if (apiKey.isBlank()) throw new IOException("APIの認証情報が空です");
        preferences = new PlayerPreferences(serverRoot);
        messages = MessageCatalog.load(serverRoot, "");
        pack = readObject(config.resolve("resource-pack.json"));
        if (!pack.get("sha1").getAsString().matches("[0-9a-fA-F]{40}") ||
                !"https".equalsIgnoreCase(URI.create(pack.get("url").getAsString()).getScheme())) {
            throw new IOException("リソースパックのURLまたはSHA-1が不正です");
        }
        transport = local == null ? https(config) : local;
    }

    private static Transport https(Path config) throws IOException {
        try (var cert = Files.newInputStream(config.resolve("api-ca.der"))) {
            KeyStore trust = KeyStore.getInstance(KeyStore.getDefaultType());
            trust.load(null, null);
            trust.setCertificateEntry("astral-api", CertificateFactory.getInstance("X.509").generateCertificate(cert));
            TrustManagerFactory managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            managers.init(trust);
            SSLContext tls = SSLContext.getInstance("TLS");
            tls.init(null, managers.getTrustManagers(), null);
            var http = HttpClient.newBuilder().sslContext(tls)
                    .connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER)
                    .version(HttpClient.Version.HTTP_1_1).build();
            return request -> {
                var r = http.send(request, HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofString(), 64L * 1024 * 1024));
                return new Reply(r.statusCode(), r.body());
            };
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

    private JsonElement send(HttpRequest request, boolean allowMissing, boolean allowCreated) throws IOException {
        try {
            var result = transport.send(request);
            if (allowMissing && result.status() == 404) return null;
            if (result.status() == 409) {
                String body = result.body();
                boolean lost = body.contains("Player session no longer owns state persistence") ||
                        body.contains("Player admin edit blocks gameplay snapshots") ||
                        body.contains("Only a pre-existing gameplay session may complete");
                boolean staleInventory = body.contains("Inventory entry baseline snapshot is stale.") ||
                        body.contains("Inventory metadata snapshot is stale.") ||
                        body.contains("Inventory entry snapshot is stale.");
                throw new SnapshotConflict("保存対象の版または保存権限が変更されました", lost, staleInventory);
            }
            if (result.status() >= 400 && result.status() < 500) throw new RequestRejected(result.status());
            if (result.status() != 200 && !(allowCreated && result.status() == 201))
                throw new IOException("APIがHTTP " + result.status() + "を返しました");
            return JsonParser.parseString(result.body());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("API通信が中断されました", interrupted);
        } catch (RuntimeException invalid) {
            throw new IOException("API応答の形式が不正です", invalid);
        }
    }

    public static final class SnapshotConflict extends IOException {
        private final boolean authorityLost;
        private final boolean staleInventory;

        public SnapshotConflict(String message) { this(message, false, false); }

        private SnapshotConflict(String message, boolean authorityLost, boolean staleInventory) {
            super(message);
            this.authorityLost = authorityLost;
            this.staleInventory = staleInventory;
        }

        public boolean staleInventoryVersion() { return staleInventory; }
    }

    public static final class RequestRejected extends IOException {
        RequestRejected(int status) { super("APIがHTTP " + status + "を返しました"); }
    }

    public JsonElement readMaster(String relativePath) throws IOException {
        URI uri = URI.create(relativePath);
        if (uri.isAbsolute() || uri.getRawAuthority() != null || uri.getFragment() != null ||
                !uri.getRawPath().matches("master-data/(health|runtime-filebase)|(?:Class|Item|Skill)/details|"
                        + "Mob(?:/[a-zA-Z0-9_-]+)?|enchant/[a-zA-Z0-9_-]+")) {
            throw new IOException("不明なマスターデータ要求です");
        }
        return get(api, relativePath, false);
    }

    public CharacterLoad loadCharacter(UUID playerId, MasterData.Snapshot masters) throws IOException {
        try {
            return new CharacterLoader((path, missing) -> get(api, path, missing), masters).load(playerId);
        } catch (RuntimeException invalid) {
            throw new IOException("キャラクターの読込データが不正です", invalid);
        }
    }

    public JsonObject loadQuestState(UUID accountId) throws IOException {
        JsonObject state = get(api, "account-quest/" + accountId, false).getAsJsonObject();
        if (!accountId.toString().equalsIgnoreCase(state.get("accountId").getAsString())) throw new IOException("クエストの所有者が一致しません");
        return state;
    }

    public synchronized void startCharacterRuntime() throws IOException {
        if (runtime == null) runtime = new CharacterRuntime(configDirectory, this::runtimeRequest, System::nanoTime);
        runtime.start();
    }

    private JsonElement runtimeRequest(String method,String path,JsonObject body,Map<String,String> headers) throws IOException {
        var req = HttpRequest.newBuilder(api.resolve(path)).timeout(Duration.ofSeconds(8)).header("X-Api-Key",apiKey);
        headers.forEach(req::header);
        if (body != null) req.header("Content-Type","application/json");
        return send(req.method(method,body == null ? HttpRequest.BodyPublishers.noBody() :
                HttpRequest.BodyPublishers.ofString(body.toString())).build(),false);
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
        if (runtime == null) throw new IOException("Dev2の保存セッションを開始していません");
        return runtime;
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
        var selected = new CharacterLoader((path, missing) -> get(api, path, missing), null).select(playerId);
        if (selected.account() == null || !accountId.toString().equalsIgnoreCase(selected.account().get("uuid").getAsString())
                || selected.account().get("mode").getAsInt() != 0) throw new SnapshotConflict("選択中のプレイ用キャラクターが一致しません");
        return selected.account();
    }

    public JsonElement inventoryGet(String path) throws IOException {
        String id="[0-9a-fA-F-]{36}";
        if(!path.matches("Inventory\\?account_id="+id+"|Inventory/"+id+"/entries|equipment/loadouts\\?account_id="+id+
                "&loadout_profile=GAME|equipment/(?:instances|loadouts)/"+id)) throw new IOException("不明な所持品API要求です");
        return get(api,path,false);
    }

    public String playerLanguage(UUID playerId) throws IOException { return preferences.language(playerId); }

    /**
     * 同じ UUID の有効なユーザーに管理者権限が設定されているかを照会します。
     * @param playerId 接続時に認証されたプレイヤーの UUID
     * @return 応答の UUID が一致し、未削除で、整数の権限値が 99 以上の場合のみ true
     * @throws IOException ユーザー API の通信結果を確認できない場合
     */
    public boolean hasAdministratorPermission(UUID playerId) throws IOException {
        JsonElement resolved = get(api, "User/" + playerId, true);
        if (resolved == null || !resolved.isJsonObject()) return false;
        try {
            var user = resolved.getAsJsonObject();
            var uuid = user.getAsJsonPrimitive("uuid");
            var deleted = user.getAsJsonPrimitive("isDeleted");
            var permission = user.getAsJsonPrimitive("permission");
            return uuid != null && uuid.isString() && playerId.toString().equalsIgnoreCase(uuid.getAsString())
                    && deleted != null && deleted.isBoolean() && !deleted.getAsBoolean()
                    && permission != null && permission.isNumber() && Integer.parseInt(permission.getAsString()) >= 99;
        } catch (ClassCastException | IllegalStateException | NumberFormatException invalid) {
            return false;
        }
    }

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
        payload.addProperty("serverId", "Dev2");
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

    /** 画面で操作する所持欄、ロードアウト、確認済みの個体破棄を一括保存する。 */
    public JsonObject saveInventorySnapshot(UUID player, UUID account, UUID lease, UUID operation, JsonObject sections) throws IOException {
        if (sections.isEmpty() || !Set.of("inventories", "loadouts", "equipment", "deletedEquipmentInstanceIds",
                "deletedPetInstanceIds").containsAll(sections.keySet()))
            throw new IOException("所持品スナップショットの対象が不正です");
        return submitSnapshot(player, account, lease, operation, sections);
    }

    public JsonObject findInventorySnapshot(UUID account, UUID operation) throws IOException {
        var saved = get(api, "player-state/snapshots/" + operation + "?accountId=" + account, true);
        if (saved == null) return null;
        if (!saved.isJsonObject()) throw new IOException("保存結果を確認できません");
        return snapshotAck(account, operation, saved.getAsJsonObject().get("ack"));
    }

    private JsonObject submitSnapshot(UUID playerId, UUID accountId, UUID lease, UUID snapshotId, JsonObject sections) throws IOException {
        if (!hasCharacterRuntime(playerId, accountId, lease)) throw new SnapshotConflict("現在の参加セッションでは保存できません");
        inventoryAccount(playerId,accountId);
        JsonObject proof = characterRuntime().proof(playerId,accountId,lease);
        var payload = sections.deepCopy();
        payload.addProperty("snapshotId", snapshotId.toString());
        payload.addProperty("accountId", accountId.toString());
        payload.addProperty("updatedBy", playerId.toString());
        payload.add("runtimeAuthority",proof);
        var req = HttpRequest.newBuilder(api.resolve("player-state/snapshots")).header("X-Api-Key", apiKey)
                .header("Content-Type", "application/json").timeout(Duration.ofSeconds(8))
                .POST(HttpRequest.BodyPublishers.ofString(payload.toString())).build();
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

    public JsonObject bootstrap(List<String> worldIds) throws IOException {
        JsonArray worlds = new JsonArray();
        for (String id : worldIds) {
            JsonObject world = get(api, "World/" + id, false).getAsJsonObject();
            if (!id.equals(world.get("id").getAsString())) throw new IOException("ワールドIDが一致しません");
            JsonObject spawn = world.getAsJsonObject("spawnLocation").deepCopy();
            spawn.addProperty("id", id);
            if (world.has("baseWorldPath") && !world.get("baseWorldPath").isJsonNull()) {
                String basePath = world.get("baseWorldPath").getAsString().replace('\\', '/');
                String folder = basePath.replaceFirst("/+$", "");
                String worldName = folder.substring(folder.lastIndexOf('/') + 1);
                if (!worldName.isBlank()) spawn.addProperty("world_name", worldName);
            }
            worlds.add(spawn);
        }
        var data = npcState(worldPlacements(), worldIds);
        data.add("worlds", worlds);
        data.add("pack", pack.deepCopy());
        data.add("messages", messages.japaneseMessages());
        return data;
    }

    public JsonObject worldPlacements() throws IOException {
        return validatePlacements(get(placements, "world-placements/dev", false));
    }

    public boolean canWriteWorldPlacements() {
        return !placementWriteKey.isBlank();
    }

    public JsonObject saveNpcPlacement(String revision, JsonObject placement) throws IOException {
        var body = new JsonObject();
        body.addProperty("expectedRevision", revision);
        body.add("placement", placement);
        String id = UUID.fromString(placement.get("placementId").getAsString()).toString();
        return confirmPlacementWrite("world-placements/dev/" + id, body,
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
        var saved = confirmPlacementWrite("world-placements/dev", body,
                snapshot -> snapshot.getAsJsonArray("placements").asList().stream()
                        .noneMatch(entry -> removed.contains(entry.getAsJsonObject().get("placementId").getAsString())));
        return new NpcRemoval(saved, removed.size());
    }

    private JsonObject confirmPlacementWrite(String path, JsonObject body, Predicate<JsonObject> confirmed) throws IOException {
        long expectedRevision = body.get("expectedRevision").getAsLong();
        IOException unknown;
        try {
            JsonObject result = putWorldPlacements(path, body);
            if (result.get("revision").getAsLong() > expectedRevision && confirmed.test(result)) return result;
            unknown = new IOException("Dev 配置の更新応答で確定結果を確認できません");
        } catch (SnapshotConflict | RequestRejected rejected) {
            throw rejected;
        } catch (IOException failure) {
            unknown = failure;
        } catch (RuntimeException invalid) {
            unknown = new IOException("Dev 配置の更新応答が不正です", invalid);
        }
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

    private JsonObject putWorldPlacements(String path, JsonObject body) throws IOException {
        if (!canWriteWorldPlacements()) throw new IOException("Dev 配置の更新キーが設定されていません");
        var request = HttpRequest.newBuilder(placements.resolve(path))
                .header("X-Api-Key", apiKey)
                .header("X-World-Placement-Key", placementWriteKey)
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(20))
                .PUT(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
        return validatePlacements(send(request, false));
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
            var master = masters.get(template);
            if (master == null) throw new IOException("NPCマスターがありません　" + template);
            var npc = new JsonObject();
            npc.add("id", p.get("placementId"));
            npc.addProperty("template", template);
            npc.add("name", master.get("name"));
            npc.add("entity_type", master.get("entityType"));
            npc.add("world", p.get("worldName"));
            npc.add("world_id", p.get("worldId"));
            for (String field : List.of("x", "y", "z", "yaw", "pitch")) npc.add(field, p.get(field));
            npcs.add(npc);
        }
        var data = new JsonObject();
        data.add("npcs", npcs);
        data.add("spawners", spawners);
        data.add("npc_templates", templates);
        return data;
    }

    /** 呼出元は接続プレイヤー本人のUUIDを渡す。返却する行は本人用の公開表示項目に限定する。 */
    public JsonObject player(UUID uuid, boolean join) throws IOException {
        String language = preferences.language(uuid);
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

    public JsonObject language(UUID uuid, String language) throws IOException {
        preferences.save(uuid, language);
        var lines = new JsonArray();
        lines.add(message(language, "language_" + language));
        return lines(language, lines);
    }

    private static JsonObject lines(String language, JsonArray lines) {
        var data = new JsonObject();
        data.addProperty("language", language);
        data.add("lines", lines);
        return data;
    }
}
