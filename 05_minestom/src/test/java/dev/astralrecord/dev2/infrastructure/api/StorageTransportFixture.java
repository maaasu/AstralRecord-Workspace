package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/** 倉庫の保存試験に必要な版照合・一括確定・確定結果照会だけをメモリで再現する。 */
public final class StorageTransportFixture implements AstralApi.Transport {
    public static final String ORE = "fixture-ore", BLADE = "fixture-blade";
    static final String HERB = "fixture-herb";
    static final String TOKEN = "99a00009";
    public static final String COIN = "fixture-coin";
    public static final String PET = "fixture-pet", PET_EGG = "fixture-pet-egg";
    static final String ORIGINAL_DATE = "2026-11-30T12:00:00";
    private static final String SNAPSHOTS = "/api/player-state/snapshots";

    final UUID player = UUID.randomUUID(), account = UUID.randomUUID();
    private final UUID otherCharacter = UUID.randomUUID();
    private final CharacterRuntimeFixtureTest.Server runtime = new CharacterRuntimeFixtureTest.Server();
    private final Map<String, JsonObject> parents = new LinkedHashMap<>();
    private final Map<String, JsonObject> rows = new LinkedHashMap<>();
    private final Map<String, JsonObject> equipment = new LinkedHashMap<>();
    private final Map<String, PetInstance> pets = new LinkedHashMap<>();
    private final Map<String, JsonObject> deliveredPets = new LinkedHashMap<>();
    private final Map<String, JsonObject> mail = new LinkedHashMap<>();
    private String guideMailId;
    private boolean guideStepComplete;
    private boolean guideMailIssued;
    private int guideRewardPosts;

    private final Map<String, Receipt> receipts = new LinkedHashMap<>();
    private final Map<String, ReceiptLookup> lostAck = new LinkedHashMap<>();
    final List<JsonObject> posts = new ArrayList<>();
    final List<String> probes = new ArrayList<>();
    final List<Integer> postStatuses = new ArrayList<>();
    private final AtomicInteger inventoryReads = new AtomicInteger();
    private JsonObject questState;
    private boolean questReadsUnavailable;
    private JsonObject accountProgress;
    private volatile AccountControls accountControls = new AccountControls(0, 0, 0, 0);
    private UUID selected = account;
    private volatile int characterMode;
    private volatile boolean snapshotsUnavailable;
    private boolean failSettingsPost;
    private boolean loseControlsAuthority;
    private java.util.function.Consumer<JsonObject> nextPost;
    private UUID otherLease;

    public void failNextSettingsPost() { failSettingsPost = true; }
    public void loseAuthorityOnNextControlsPost() { loseControlsAuthority = true; }
    public void onNextPost(java.util.function.Consumer<JsonObject> observer) { nextPost = observer; }
    private volatile boolean settingsUnavailable;

    public void settingsUnavailable(boolean unavailable) { settingsUnavailable = unavailable; }

    public synchronized void updateSettingOutsideSession(String key, String json) {
        var copy = settings.deepCopy();
        var row = copy.asList().stream().map(e -> e.getAsJsonObject())
                .filter(e -> key.equals(text(e, "settingKey"))).findFirst().orElse(null);
        if (row == null) {
            row = new JsonObject();
            row.addProperty("userId", player.toString());
            row.addProperty("userSettingId", UUID.randomUUID().toString());
            row.addProperty("settingKey", key);
            row.addProperty("isDeleted", false);
            row.addProperty("version", 0);
            copy.add(row);
        }
        row.addProperty("version", row.get("version").getAsInt() + 1);
        row.addProperty("settingValueJson", json);
        settings = copy;
    }

    private volatile JsonArray settings = new JsonArray();
    private volatile boolean loseNextLeaseClose;
    private UUID lease;
    private volatile boolean administrator;
    private long revision;
    private CyclicBarrier simultaneousPosts;
    private ReceiptLookup nextReceiptLookup;
    private Runnable beforeNextMailClaim;

    private record Receipt(JsonObject request, JsonObject ack) {}
    private record PetInstance(String type, String itemId) {}
    private enum ReceiptLookup { FOUND, MISSING, INTERRUPTED }
    public record AccountControls(int version, int selectedHotbarSlot, float yaw, float pitch) {}

    public AstralApi connect(Path root) throws IOException {
        return connect(root, this);
    }

    public AstralApi connect(Path root, String japaneseMessages) throws IOException {
        return connect(root, this, japaneseMessages);
    }

    AstralApi connect(Path root, AstralApi.Transport transport) throws IOException {
        return connect(root, transport, null);
    }

    private AstralApi connect(Path root, AstralApi.Transport transport, String japaneseMessages) throws IOException {
        Path config = root.resolve("config");
        Files.createDirectories(config.resolve("lang"));
        Files.writeString(config.resolve("api.json"), """
                {"api_base":"http://127.0.0.1/api","placement_base":"http://127.0.0.1/api","api_key":"fixture"}
                """);
        Path japaneseCatalog = config.resolve("lang/ja.json");
        if (japaneseMessages == null) Files.copy(Path.of("config/lang/ja.json"), japaneseCatalog);
        else Files.writeString(japaneseCatalog, japaneseMessages);
        Files.writeString(config.resolve("resource-pack.json"), """
                {"url":"https://example.invalid/fixture.zip","sha1":"0000000000000000000000000000000000000000"}
                """);
        CharacterRuntimeFixtureTest.writeConfig(config);
        return new AstralApi(root, transport);
    }

    public UUID playerId() {
        return player;
    }

    public void failQuestReads() { questReadsUnavailable = true; }

    public UUID accountId() {
        return account;
    }

    public void characterMode(int mode) {
        characterMode = mode;
    }

    public void snapshotsUnavailable(boolean unavailable) {
        snapshotsUnavailable = unavailable;
    }

    public void loseNextLeaseClose() {
        loseNextLeaseClose = true;
    }

    public void setAdministrator(boolean administrator) {
        this.administrator = administrator;
    }

    public UUID join(AstralApi api) throws IOException {
        if (lease != null) api.closeCharacterRuntime(account, lease);
        lease = api.openCharacterRuntime(player, account);
        return lease;
    }

    public synchronized JsonObject startQuestFixture() {
        questState = JsonParser.parseString("""
                {"accountId":"%s","version":4,"activeQuests":[{"questId":"hunt","readyToTurnIn":true}],
                 "completions":[],"cooldowns":[]}
                """.formatted(account)).getAsJsonObject();
        accountProgress = JsonParser.parseString("""
                {"classId":"test","level":1,"highestLevel":1,"classLevel":1,
                 "totalExperience":603,"classExperience":0,"progressVersion":3}
                """).getAsJsonObject();
        return questState.deepCopy();
    }

    public synchronized void startClassSelectionFixture() {
        accountProgress = JsonParser.parseString("""
                {"classId":"test","level":25,"highestLevel":31,"classLevel":3,"classExperience":250,
                 "totalExperience":603,"progressVersion":3,"classProgresses":[
                    {"classId":"test","level":3,"experience":250},{"classId":"hunter","level":7,"experience":555}]}
                """).getAsJsonObject();
    }

    public synchronized JsonObject lastPostedSnapshot() { return posts.getLast().deepCopy(); }

    public synchronized void deliverMail(String id, boolean currencyClaimed) {
        var row = new JsonObject();
        row.addProperty("isRead", false);
        row.addProperty("currencyClaimed", currencyClaimed);
        mail.put(id, row);
    }

    public synchronized void guideRewardMailFixture(String id) {
        mail.clear();
        guideMailId = id;
    }

    public synchronized int guideRewardPosts() { return guideRewardPosts; }

    public synchronized void removeBagFixtureItem(UUID row) {
        var entry = rows.get(row.toString());
        if (entry == null || !text(entry, "inventoryId").equals(inventory(Kind.BAG).toString()))
            throw new AssertionError("バッグの検証用アイテムがありません");
        rows.remove(row.toString());
    }

    private synchronized AstralApi.Reply guideMailReply(HttpRequest request, String path) throws IOException {
        if (path.equals("/api/guide")) return ok(JsonParser.parseString("""
                [{"id":"beginner_onboarding","schemaVersion":3,"title":"導入",
                  "rewards":{"gold":0,"items":[{"itemId":"%s","category":"consumable","amount":62}]},
                  "steps":[{"id":"open_menu","text":"開く","condition":{"type":"MAIN_MENU_OPENED"}}]}]
                """.formatted(ORE)));
        String progressPath = "/api/account-guide/" + account;
        var step = new JsonObject();
        step.addProperty("accountId", account.toString());
        step.addProperty("guideId", "beginner_onboarding");
        step.addProperty("stepId", "open_menu");
        if (path.equals(progressPath)) {
            var row = new JsonObject();
            row.addProperty("accountId", account.toString());
            var completed = new JsonArray();
            if (guideStepComplete) completed.add(step);
            row.add("completedSteps", completed);
            return ok(row);
        }
        if (path.equals(progressPath + "/steps/complete")) {
            if (!request.method().equals("POST")) throw new AssertionError(path);
            guideStepComplete = true;
            return ok(step);
        }
        String endpoint = progressPath + "/guides/beginner_onboarding/completion-reward";
        if (path.equals(endpoint + "/claim")) {
            if (!request.method().equals("POST")) throw new AssertionError(path);
            guideRewardPosts++;
            var claim = CharacterRuntimeFixtureTest.body(request);
            assertEquals(player.toString(), claim.get("updatedBy").getAsString());
            var rewards = claim.getAsJsonObject("expectedRewards").getAsJsonArray("items");
            assertEquals(1, rewards.size());
            assertEquals(ORE, rewards.get(0).getAsJsonObject().get("itemId").getAsString());
            assertEquals(62, rewards.get(0).getAsJsonObject().get("amount").getAsInt());
            if (guideMailIssued) throw new AssertionError("受取確定後に報酬メールを再送した");
            guideMailIssued = true;
            deliverMail(guideMailId, false);
            // 共有APIでは報酬メールと受取記録が確定した後で応答を失う。
            throw new IOException("fixture: ガイド報酬メール確定後に応答を失った");
        }
        if (path.equals(endpoint)) {
            var row = new JsonObject();
            row.addProperty("accountId", account.toString());
            row.addProperty("guideId", "beginner_onboarding");
            row.addProperty("claimed", guideMailIssued);
            row.addProperty("canClaim", guideStepComplete && !guideMailIssued);
            return ok(row);
        }
        if (path.equals("/api/mail")) {
            if (!request.uri().getQuery().startsWith("account_id=" + account)) throw new AssertionError(request);
            if (mail.isEmpty()) return ok(new JsonArray());
            var state = mail.get(guideMailId);
            var row = JsonParser.parseString("""
                    {"id":"%s","icon":"PAPER","title":"ガイド章報酬","body":"章の達成報酬",
                     "isDeleted":false,"canClaimCurrency":false,"receiveOnRead":true,
                     "rewards":[{"itemId":"%s","category":"consumable","amount":62}]}
                    """.formatted(guideMailId, ORE)).getAsJsonObject();
            row.add("isRead", state.get("isRead"));
            row.add("currencyClaimed", state.get("currencyClaimed"));
            var result = new JsonArray();
            result.add(row);
            return ok(result);
        }
        throw new AssertionError("想定外のガイド報酬検証API " + path);
    }

    public synchronized boolean mailRead(String id) { return flag(mail.get(id), "isRead"); }

    public synchronized void beforeNextMailClaim(Runnable action) { beforeNextMailClaim = action; }

    public void switchCharacter() {
        selected = otherCharacter;
    }

    public void selectOriginalCharacter() { selected = account; }
    public void clearSelection() { selected = null; }

    void rendezvousAtNextTwoPosts() {
        simultaneousPosts = new CyclicBarrier(2);
    }

    void interruptAck(UUID operation, boolean firstLookupMissing) {
        lostAck.put(operation.toString(), firstLookupMissing ? ReceiptLookup.MISSING : ReceiptLookup.FOUND);
    }

    public synchronized void loseNextAcknowledgement() {
        nextReceiptLookup = ReceiptLookup.MISSING;
    }

    public synchronized void loseNextAcknowledgementAndLookup() {
        nextReceiptLookup = ReceiptLookup.INTERRUPTED;
    }

    public synchronized void loseNextAcknowledgementAndHideFirstReceipt() {
        nextReceiptLookup = ReceiptLookup.MISSING;
    }

    public synchronized int postCount() {
        return posts.size();
    }

    public synchronized int probeCount() {
        return probes.size();
    }

    public synchronized int commitCount() {
        return receipts.size();
    }

    public synchronized List<String> postedSnapshotIds() {
        return posts.stream().map(post -> text(post, "snapshotId")).toList();
    }

    public synchronized List<String> probedSnapshotIds() {
        return List.copyOf(probes);
    }

    public synchronized void updateQuantityOutsideSession(UUID rowId, long quantity) {
        var row = rows.get(rowId.toString());
        assertNotNull(row);
        row.addProperty("quantity", quantity);
        row.addProperty("updatedAt", stamp());
    }

    public synchronized void updateControlsOutsideSession(int selectedHotbarSlot, float yaw, float pitch) {
        accountControls = new AccountControls(accountControls.version() + 1, selectedHotbarSlot, yaw, pitch);
    }

    public AccountControls controls() {
        return accountControls;
    }

    public int inventoryReadCount() {
        return inventoryReads.get();
    }

    UUID inventory(Kind kind) {
        return parents.values().stream()
                .filter(parent -> kind.name().equals(text(parent, "inventoryType")))
                .map(parent -> UUID.fromString(text(parent, "inventoryId")))
                .findFirst().orElse(null);
    }

    public UUID addItem(Kind kind, Integer slot, String item, long amount) {
        return seed(kind, slot, item, amount, null, null, null);
    }

    public void setBagSlotCapacity(int capacity) {
        parents.get(inventory(Kind.BAG).toString()).addProperty("slotCapacity", capacity);
    }

    public UUID addEquipment(Kind kind, int slot, UUID instance, String metadata) {
        return addEquipment(kind, slot, instance, BLADE, metadata);
    }

    public UUID addEquipment(Kind kind, int slot, UUID instance, String item, String metadata) {
        JsonObject owned = new JsonObject();
        owned.addProperty("accountId", account.toString());
        owned.addProperty("equipmentInstanceId", instance.toString());
        owned.addProperty("itemId", item);
        equipment.put(instance.toString(), owned);
        UUID row = seed(kind, slot, item, 1, "EQUIPMENT", instance, metadata);
        rows.get(row.toString()).addProperty("itemCategory", "equipment");
        return row;
    }

    public void deliveredEquipment(UUID instance, UUID owner, String item) {
        var owned = new JsonObject();
        owned.addProperty("accountId", owner.toString());
        owned.addProperty("equipmentInstanceId", instance.toString());
        owned.addProperty("itemId", item);
        owned.addProperty("updatedAt", stamp());
        owned.addProperty("durabilityMax", 100);
        owned.addProperty("durabilityValue", 67);
        equipment.put(instance.toString(), owned);
    }

    public void deliveredPet(UUID instance, UUID owner, boolean egg, String origin) {
        String item = egg ? PET_EGG : PET;
        var owned = new JsonObject();
        owned.addProperty("accountId", owner.toString());
        owned.addProperty("instanceId", instance.toString());
        owned.addProperty("itemId", item);
        owned.addProperty("isEgg", egg);
        owned.addProperty("origin", origin);
        owned.addProperty("version", 2);
        deliveredPets.put(instance.toString(), owned);
        pets.put(instance.toString(), new PetInstance(egg ? "PET_EGG" : "PET", item));
    }

    public void markEquipmentProtected(UUID instance) {
        equipment.get(instance.toString()).addProperty("isProtected", true);
    }

    public void setEquipmentDurability(UUID instance, int max, int value) {
        var row = equipment.get(instance.toString());
        row.addProperty("updatedAt", stamp());
        row.addProperty("durabilityMax", max);
        row.addProperty("durabilityValue", value);
    }

    UUID addLegacyPet(int slot, UUID instance, boolean egg) {
        String type = egg ? "PET_EGG" : "PET";
        String item = egg ? PET_EGG : PET;
        pets.put(instance.toString(), new PetInstance(type, item));
        UUID row = seed(Kind.STORAGE, slot, item, 1, type, instance, null);
        rows.get(row.toString()).add("itemId", JsonNull.INSTANCE);
        return row;
    }

    synchronized UUID addBagPet(UUID instance, boolean egg) {
        var parent = inventory(Kind.BAG);
        assertNotNull("ペット作成の前に BAG が保存されている", parent);
        String type = egg ? "PET_EGG" : "PET";
        String item = egg ? PET_EGG : PET;
        pets.put(instance.toString(), new PetInstance(type, item));
        UUID row = seed(Kind.BAG, null, item, 1, type, instance, null);
        parents.get(parent.toString()).addProperty("updatedAt", stamp());
        return row;
    }

    private UUID seed(Kind kind, Integer slot, String item, long amount, String type, UUID instance, String metadata) {
        UUID parent = inventory(kind);
        if (parent == null) {
            parent = UUID.randomUUID(); // Paperで作られた既存親のUUIDは新規採番規約と異なる場合がある。
            JsonObject inventory = parent(parent.toString(), kind.name());
            inventory.addProperty("updatedAt", stamp());
            parents.put(parent.toString(), inventory);
        }
        UUID id = UUID.randomUUID();
        JsonObject entry = new JsonObject();
        entry.addProperty("inventoryEntryId", id.toString());
        entry.addProperty("inventoryId", parent.toString());
        entry.addProperty("slotIndex", slot);
        entry.addProperty("itemId", item);
        entry.addProperty("itemCategory", category(item));
        entry.addProperty("quantity", amount);
        entry.addProperty("instanceType", type);
        entry.addProperty("instanceId", instance == null ? null : instance.toString());
        entry.addProperty("metadataJson", metadata);
        entry.addProperty("isDeleted", false);
        entry.addProperty("createdAt", ORIGINAL_DATE);
        entry.addProperty("updatedAt", stamp());
        rows.put(id.toString(), entry);
        return id;
    }

    private volatile Runnable loginBonusRead;

    public void onLoginBonusRead(Runnable hook) {
        loginBonusRead = hook;
    }

    private volatile Runnable webMarketRead;
    private final UUID webMarketOrder = UUID.randomUUID(), webMarketListing = UUID.randomUUID();
    private final java.util.concurrent.atomic.AtomicInteger webMarketPosts = new java.util.concurrent.atomic.AtomicInteger();

    public void onWebMarketRead(Runnable hook) { webMarketRead = hook; }
    public int webMarketPosts() { return webMarketPosts.get(); }

    @Override
    public AstralApi.Reply send(HttpRequest request) throws IOException, InterruptedException {
        assertEquals("fixture", request.headers().firstValue("X-Api-Key").orElseThrow());
        String path = request.uri().getPath();
        var webRead = webMarketRead;
        if (webRead != null && request.method().equals("GET") && path.equals("/api/market/web-purchases/pending/" + account)) {
            webRead.run();
            return new AstralApi.Reply(200, """
                    [{"operationId":"%s","buyerAccountId":"%s","listingId":"%s","quantity":1}]
                    """.formatted(webMarketOrder, account, webMarketListing));
        }
        if (webRead != null && request.method().equals("POST") && path.equals("/api/market/web-purchases/" + webMarketOrder + "/process")) {
            webMarketPosts.incrementAndGet();
            return new AstralApi.Reply(200, """
                    {"transactionId":"%s","listingId":"%s","buyerAccountId":"%s"}
                    """.formatted(webMarketOrder, webMarketListing, account));
        }
        var bonusRead = loginBonusRead;
        if (bonusRead != null && request.method().equals("GET") && path.equals("/api/login-bonus/claims")) {
            bonusRead.run();
            return new AstralApi.Reply(200, "[]");
        }
        if (guideMailId != null && (path.equals("/api/guide") || path.startsWith("/api/account-guide/")
                || path.equals("/api/mail"))) return guideMailReply(request, path);
        if (path.equals(SNAPSHOTS) && request.method().equals("POST") && nextPost != null) {
            var observer = nextPost;
            nextPost = null;
            observer.accept(CharacterRuntimeFixtureTest.body(request));
        }
        if (path.endsWith("/session-close") && loseNextLeaseClose) {
            loseNextLeaseClose = false;
            throw new IOException("保存リース終了要求の通信断を模擬");
        }
        if (path.startsWith(SNAPSHOTS) && snapshotsUnavailable) throw new IOException("退出保存の通信断を模擬");
        AstralApi.Reply runtimeReply;
        synchronized (runtime) {
            runtimeReply = runtime.handle(request);
        }
        if (runtimeReply != null) {
            if (path.equals("/api/" + CharacterRuntimeFixtureTest.DEFAULT_ROOT + "/accounts/" + otherCharacter + "/sessions")
                    && request.method().equals("POST") && runtimeReply.status() == 200)
                otherLease = UUID.fromString(text(CharacterRuntimeFixtureTest.body(request), "accountSessionId"));
            if (path.equals("/api/" + CharacterRuntimeFixtureTest.DEFAULT_ROOT + "/accounts/" + account + "/sessions")
                    && request.method().equals("POST") && runtimeReply.status() == 200)
                lease = UUID.fromString(text(CharacterRuntimeFixtureTest.body(request), "accountSessionId"));
            return runtimeReply;
        }

        String query = request.uri().getQuery();
        if (path.equals(SNAPSHOTS) && request.method().equals("POST")) {
            if (simultaneousPosts != null) {
                try {
                    simultaneousPosts.await(5, TimeUnit.SECONDS);
                } catch (BrokenBarrierException | TimeoutException error) {
                    throw new AssertionError("両方の保存要求が API に到達する必要があります", error);
                }
            }
            return save(CharacterRuntimeFixtureTest.body(request));
        }
        if (path.equals("/api/Account/" + account) && request.method().equals("PUT")) {
            JsonObject change = CharacterRuntimeFixtureTest.body(request);
            assertEquals(Set.of("updatedBy", "mode"), change.keySet());
            assertEquals(player.toString(), text(change, "updatedBy"));
            characterMode = change.get("mode").getAsInt();
            return ok(character(account, 0));
        }
        assertEquals("GET", request.method());
        if (path.equals("/api/network/admissions/" + player) && "serverId=Dev2".equals(query)) {
            return ok(JsonParser.parseString("""
                    {"uuid":"%s","settingsInitialized":true,"channelKnown":true,"registered":true,
                     "admitted":true,"permission":%d,"debugUser":false}
                    """.formatted(player, administrator ? 99 : 0)));
        }
        if (path.equals("/api/player-setting")) {
            assertEquals("user_id=" + player, query);
            if (settingsUnavailable) throw new IOException("設定取得の通信断を模擬");
            return ok(settings.deepCopy());
        }
        if (path.equals("/api/User/" + player)) {
            var user = JsonParser.parseString("""
                    {"uuid":"%s","accountId":"%s","mcid":"Fixture","permission":%d,"isDeleted":false}
                    """.formatted(player, selected, administrator ? 99 : 0)).getAsJsonObject();
            if (selected == null) user.remove("accountId");
            return ok(user);
        }
        if (path.equals("/api/Account") && query.equals("user_id=" + player)) {
            JsonObject active = character(account, 0);
            if (accountProgress != null) accountProgress.entrySet().forEach(e -> active.add(e.getKey(), e.getValue()));
            return ok(array(List.of(active, character(otherCharacter, 1))));
        }
        if (path.equals("/api/account-quest/" + account)) {
            if (questReadsUnavailable) throw new IOException("fixture: quest API unavailable");
            if (questState != null) return ok(questState);
        }
        if (path.equals("/api/equipment/loadouts") && (query.equals("account_id=" + account + "&loadout_profile=GAME")
                || query.equals("account_id=" + otherCharacter + "&loadout_profile=GAME"))
                || path.equals("/api/account-skills/" + account) || path.equals("/api/account-skills/" + otherCharacter)) {
            return ok(new JsonArray());
        }
        return readStorage(path, query);
    }

    private synchronized AstralApi.Reply readStorage(String path, String query) throws IOException {
        if (path.startsWith("/api/Inventory")) inventoryReads.incrementAndGet();
        if (path.equals("/api/Inventory") && query.equals("account_id=" + account)) {
            return ok(array(parents.values()));
        }
        if (path.equals("/api/Inventory") && query.equals("account_id=" + otherCharacter)) return ok(new JsonArray());
        for (String parent : parents.keySet()) {
            if (path.equals("/api/Inventory/" + parent + "/entries")) {
                return ok(array(rows.values().stream().filter(row -> liveIn(row, parent)).toList()));
            }
        }
        String petInstancePath = "/api/pet/instances/";
        if (path.startsWith(petInstancePath)) {
            var pet = deliveredPets.get(path.substring(petInstancePath.length()));
            if (pet == null || !query.equals("account_id=" + text(pet, "accountId")))
                return new AstralApi.Reply(404, "");
            return ok(pet);
        }
        String instancePath = "/api/equipment/instances/";
        if (path.startsWith(instancePath)) {
            JsonObject instance = equipment.get(path.substring(instancePath.length()));
            assertNotNull(instance);
            return ok(instance);
        }
        if (path.startsWith(SNAPSHOTS + "/")) {
            String id = path.substring(SNAPSHOTS.length() + 1);
            probes.add(id);
            Receipt receipt = receipts.get(id);
            if (receipt != null && !query.equals("accountId=" + text(receipt.request(), "accountId")))
                return new AstralApi.Reply(404, "");
            ReceiptLookup lookup = lostAck.remove(id);
            if (lookup == ReceiptLookup.INTERRUPTED) throw new IOException("確定結果の照会喪失を模擬");
            if (lookup == ReceiptLookup.MISSING || receipt == null) {
                return new AstralApi.Reply(404, "");
            }
            JsonObject result = new JsonObject();
            result.add("ack", receipt.ack());
            return ok(result);
        }
        throw new AssertionError("想定外の模擬API要求 " + path);
    }

    private synchronized AstralApi.Reply save(JsonObject request) throws IOException {
        var keys = new HashSet<>(Set.of("snapshotId", "accountId", "updatedBy", "runtimeAuthority"));
        var controls = request.getAsJsonObject("accountControls");
        boolean classOnly = request.has("accountProgress") && !request.has("questState");
        if (classOnly) keys.add("accountProgress");
        if (request.has("playerSettings")) keys.add("playerSettings");
        if (request.has("learnedSkills")) keys.add("learnedSkills");
        if (request.has("inventories") || (!classOnly && !request.has("playerSettings") && !request.has("learnedSkills")
                && !request.has("equipment") && controls == null && !request.has("mailClaim"))) keys.add("inventories");
        if (controls != null) keys.add("accountControls");
        if (request.has("equipment")) keys.add("equipment");
        if (request.has("deletedEquipmentInstanceIds")) keys.add("deletedEquipmentInstanceIds");
        if (request.has("mailClaim")) keys.add("mailClaim");
        boolean updatesQuest = !classOnly && questState != null && (controls == null || request.has("questState"));
        if (updatesQuest) keys.addAll(Set.of("questState", "accountProgress"));
        assertEquals(keys, request.keySet());
        UUID destination = request.has("playerSettings") ? selected : account;
        assertEquals(destination.toString(), text(request, "accountId"));
        assertEquals(player.toString(), text(request, "updatedBy"));
        JsonObject proof = request.getAsJsonObject("runtimeAuthority");
        assertEquals("Dev2", text(proof, "serverId"));
        assertEquals((destination.equals(account) ? lease : otherLease).toString(), text(proof, "accountSessionId"));
        posts.add(request);
        if (request.has("playerSettings") && failSettingsPost) {
            failSettingsPost = false;
            snapshotsUnavailable = true;
            throw new IOException("設定の受領前に通信断");
        }
        String snapshot = text(request, "snapshotId");
        Receipt prior = receipts.get(snapshot);
        if (prior != null) {
            return prior.request().equals(request) ? committed(prior.ack()) : conflict();
        }

        AccountControls nextControls = accountControls;
        if (controls != null) {
            assertEquals(Set.of("accountId", "expectedVersion", "selectedHotbarSlot", "viewYaw", "viewPitch"),
                    controls.keySet());
            assertEquals(account.toString(), text(controls, "accountId"));
            int expectedVersion = controls.get("expectedVersion").getAsInt();
            if (loseControlsAuthority) {
                loseControlsAuthority = false;
                return conflict("Player session no longer owns state persistence.");
            }
            if (!account.equals(selected)) return conflict();
            if (expectedVersion != accountControls.version())
                return conflict("accountControls section conflicts with current state.");
            nextControls = new AccountControls(expectedVersion + 1, controls.get("selectedHotbarSlot").getAsInt(),
                    controls.get("viewYaw").getAsFloat(), controls.get("viewPitch").getAsFloat());
        }

        var mailClaim = request.getAsJsonObject("mailClaim");
        JsonObject mailState = null;
        if (mailClaim != null) {
            if (beforeNextMailClaim != null) {
                var action = beforeNextMailClaim;
                beforeNextMailClaim = null;
                action.run();
            }
            assertEquals(Set.of("accountId", "clientRevision", "mailId", "currencyAlreadyClaimed"), mailClaim.keySet());
            assertEquals(account.toString(), text(mailClaim, "accountId"));
            UUID.fromString(text(mailClaim, "clientRevision"));
            mailState = mail.get(text(mailClaim, "mailId"));
            if (mailState == null || flag(mailState, "isRead")
                    || flag(mailState, "currencyClaimed") != flag(mailClaim, "currencyAlreadyClaimed")) return conflict();
        }

        String version = stamp();
        Map<String, JsonObject> nextParents = new LinkedHashMap<>(parents);
        Map<String, JsonObject> nextRows = new LinkedHashMap<>(rows);
        Map<String, JsonObject> nextEquipment = new LinkedHashMap<>(equipment);
        Set<String> touchedEquipment = new HashSet<>();
        for (JsonObject write : objects(request, "equipment")) {
            String id = text(write, "equipmentInstanceId");
            assertTrue(touchedEquipment.add(id));
            var previous = equipment.get(id);
            boolean creating = flag(write, "isNew");
            if (creating != (previous == null)
                    || !Objects.equals(text(write, "expectedUpdatedAt"), previous == null ? null : text(previous, "updatedAt")))
                return conflict();
            if (creating) {
                assertNotNull(text(write, "itemId"));
                assertTrue(write.has("statRolls"));
            } else {
                assertFalse(write.has("itemId"));
                assertFalse(write.has("statRolls"));
            }
            var updated = creating ? new JsonObject() : previous.deepCopy();
            write.entrySet().forEach(field -> updated.add(field.getKey(), field.getValue().deepCopy()));
            updated.remove("isNew");
            updated.remove("expectedUpdatedAt");
            updated.addProperty("accountId", account.toString());
            updated.addProperty("updatedAt", version);
            if (creating) updated.addProperty("createdAt", version);
            nextEquipment.put(id, updated);
        }
        Set<String> touchedParents = new HashSet<>(), expectedIds = new HashSet<>(), writtenIds = new HashSet<>();
        List<JsonObject> changes = objects(request, "inventories");
        for (JsonObject change : changes) {
            String id = text(change, "inventoryId");
            assertTrue(touchedParents.add(id));
            if (!prepareParent(change, id, version, nextParents)) return conflict();
            if (!prepareRows(change, id, version, nextRows, expectedIds)) {
                postStatuses.add(409);
                return new AstralApi.Reply(409, "{\"detail\":\"Inventory entry baseline snapshot is stale.\"}");
            }
        }
        for (JsonObject change : changes) {
            String parent = text(change, "inventoryId");
            for (JsonObject write : objects(change, "entries")) {
                String id = text(write, "inventoryEntryId");
                assertTrue(writtenIds.add(id));
                JsonObject old = rows.get(id);
                if (old == null) {
                    assertNull(text(write, "expectedUpdatedAt"));
                } else if (!expectedIds.contains(id) || old.get("isDeleted").getAsBoolean()
                        || !Objects.equals(text(write, "expectedUpdatedAt"), text(old, "updatedAt"))) {
                    return conflict();
                }
                nextRows.put(id, writtenRow(write, parent, old, version, nextEquipment));
            }
        }
        if (request.has("deletedEquipmentInstanceIds")) {
            for (var discarded : request.getAsJsonArray("deletedEquipmentInstanceIds")) {
                String id = discarded.getAsString();
                assertFalse(touchedEquipment.contains(id));
                assertFalse(nextRows.values().stream().anyMatch(row -> id.equals(text(row, "instanceId"))
                        && !row.get("isDeleted").getAsBoolean()));
                assertNotNull(nextEquipment.remove(id));
            }
        }

        // No-op照合もACKの対象。削除された行は削除フラグと確定版を返す。
        expectedIds.addAll(writtenIds);
        JsonObject ack = new JsonObject();
        ack.addProperty("snapshotId", snapshot);
        ack.addProperty("accountId", destination.toString());
        if (request.has("learnedSkills")) {
            var saved = new JsonObject();
            saved.add("clientRevision", request.getAsJsonObject("learnedSkills").get("clientRevision"));
            saved.add("entries", new JsonArray());
            var deleted = new JsonArray();
            for (var skill : objects(request.getAsJsonObject("learnedSkills"), "deletedSkills"))
                deleted.add(skill.get("learnedSkillId"));
            saved.add("deletedIds", deleted);
            ack.add("learnedSkills", saved);
        }
        if (controls != null) {
            var saved = new JsonObject();
            saved.addProperty("accountId", account.toString());
            saved.addProperty("version", nextControls.version());
            ack.add("accountControls", saved);
        }
        if (request.has("playerSettings")) {
            var section = request.getAsJsonObject("playerSettings");
            assertEquals(player.toString(), text(section, "userId"));
            var result = new JsonArray();
            var existing = new LinkedHashMap<String, JsonObject>();
            settings.forEach(row -> existing.put(text(row.getAsJsonObject(), "userSettingId"), row.getAsJsonObject()));
            for (var submitted : objects(section, "settings")) {
                var old = existing.remove(text(submitted, "userSettingId"));
                if (old == null ? submitted.has("expectedVersion") : !old.get("version").equals(submitted.get("expectedVersion"))
                        || !text(old, "settingKey").equalsIgnoreCase(text(submitted, "settingKey"))) return conflict();
                var entry = submitted.deepCopy();
                entry.addProperty("version", entry.has("expectedVersion") ? entry.get("expectedVersion").getAsInt() + 1 : 1);
                entry.remove("expectedVersion");
                entry.addProperty("userId", player.toString());
                entry.addProperty("isDeleted", false);
                result.add(entry);
            }
            if (!existing.isEmpty()) return conflict();
            settings = result;
            var saved = new JsonObject();
            saved.add("clientRevision", section.get("clientRevision"));
            saved.add("settings", result.deepCopy());
            ack.add("playerSettings", saved);
        }
        ack.add("inventories", ackRows(touchedParents, nextParents, "inventoryId", false));
        ack.add("entries", ackRows(expectedIds, nextRows, "inventoryEntryId", true));
        if (!touchedEquipment.isEmpty())
            ack.add("equipment", ackRows(touchedEquipment, nextEquipment, "equipmentInstanceId", false));
        if (classOnly) {
            var progress = request.getAsJsonObject("accountProgress");
            if (accountProgress == null || accountProgress.get("progressVersion").getAsInt()
                    != progress.get("expectedProgressVersion").getAsInt()) return conflict();
            for (var key : Set.of("classId", "classLevel", "classExperience", "level", "totalExperience", "highestLevel"))
                accountProgress.add(key, progress.get(key).deepCopy());
            if (progress.get("classProgresses") instanceof JsonArray entries) {
                var saved = accountProgress.getAsJsonArray("classProgresses");
                for (var entry : entries) {
                    var id = text(entry.getAsJsonObject(), "classId");
                    for (int index = saved.size() - 1; index >= 0; index--) {
                        if (id.equalsIgnoreCase(text(saved.get(index).getAsJsonObject(), "classId"))) saved.remove(index);
                    }
                    saved.add(entry.deepCopy());
                }
            }
            accountProgress.addProperty("progressVersion", progress.get("expectedProgressVersion").getAsInt() + 1);
            ack.add("accountProgress", acceptedSection("progressVersion", accountProgress, progress));
        }
        if (updatesQuest) {
            var quest = request.getAsJsonObject("questState");
            var progress = request.getAsJsonObject("accountProgress");
            if (questState.get("version").getAsInt() != quest.get("expectedVersion").getAsInt()
                    || accountProgress.get("progressVersion").getAsInt() != progress.get("expectedProgressVersion").getAsInt())
                return conflict();
            questState = quest.deepCopy();
            questState.addProperty("version", quest.get("expectedVersion").getAsInt() + 1);
            accountProgress = progress.deepCopy();
            accountProgress.addProperty("progressVersion", progress.get("expectedProgressVersion").getAsInt() + 1);
            ack.add("questState", acceptedSection("version", questState, quest));
            ack.add("accountProgress", acceptedSection("progressVersion", accountProgress, progress));
        }
        parents.putAll(nextParents);
        rows.putAll(nextRows);
        equipment.clear();
        equipment.putAll(nextEquipment);
        if (mailState != null) {
            mailState.addProperty("isRead", true);
            var saved = new JsonObject();
            saved.add("clientRevision", mailClaim.get("clientRevision"));
            saved.add("mailId", mailClaim.get("mailId"));
            saved.addProperty("version", 2);
            saved.addProperty("readAt", version);
            ack.add("mailClaim", saved);
        }
        accountControls = nextControls;
        receipts.put(snapshot, new Receipt(request, ack));
        if (nextReceiptLookup != null) {
            lostAck.put(snapshot, nextReceiptLookup);
            nextReceiptLookup = null;
        }
        if (lostAck.containsKey(snapshot)) throw new IOException("確定後の応答喪失を模擬");
        return committed(ack);
    }

    private boolean prepareParent(JsonObject change, String id, String version, Map<String, JsonObject> next) {
        JsonObject parent = parents.get(id);
        if (flag(change, "isNew")) {
            String kind = text(change, "inventoryType");
            if (parent != null || inventory(Kind.valueOf(kind)) != null) return false;
            assertEquals("GAME", text(change, "inventoryProfile"));
            assertTrue(flag(change, "isEnabled"));
            parent = parent(id, kind);
            parent.add("metadataJson", field(change, "metadataJson"));
            parent.add("slotCapacity", field(change, "slotCapacity"));
        } else if (parent == null) {
            return false;
        } else if (flag(change, "metadataDirty")) {
            if (!text(parent, "updatedAt").equals(text(change, "expectedUpdatedAt"))) return false;
            parent = parent.deepCopy();
            parent.add("metadataJson", field(change, "metadataJson"));
        } else {
            return true;
        }
        parent.addProperty("updatedAt", version);
        next.put(id, parent);
        return true;
    }

    private boolean prepareRows(JsonObject change, String parent, String version,
            Map<String, JsonObject> next, Set<String> expectedAcrossParents) {
        Set<String> baseline = new HashSet<>();
        for (JsonObject expected : objects(change, "expectedEntries")) {
            String id = text(expected, "inventoryEntryId");
            JsonObject old = rows.get(id);
            assertTrue(baseline.add(id) && expectedAcrossParents.add(id));
            if (old == null || !liveIn(old, parent)
                    || !text(old, "updatedAt").equals(text(expected, "updatedAt"))) {
                return false;
            }
        }
        if ("DELTA".equalsIgnoreCase(text(change, "entryMode"))) {
            if (change.has("deletedEntryIds")) {
                for (JsonElement value : change.getAsJsonArray("deletedEntryIds")) {
                    String id = value.getAsString();
                    assertTrue(baseline.contains(id));
                    markDeleted(id, next, version);
                }
            }
            return true;
        }
        if (rows.values().stream().filter(row -> liveIn(row, parent)).count() != baseline.size()) return false;
        for (String id : baseline) markDeleted(id, next, version);
        return true;
    }

    private static void markDeleted(String id, Map<String, JsonObject> next, String version) {
        JsonObject deleted = next.get(id).deepCopy();
        deleted.addProperty("isDeleted", true);
        deleted.addProperty("updatedAt", version);
        next.put(id, deleted);
    }

    private JsonObject writtenRow(JsonObject write, String parent, JsonObject old, String version,
                                  Map<String, JsonObject> nextEquipment) {
        JsonObject row = write.deepCopy();
        row.remove("expectedUpdatedAt");
        row.addProperty("inventoryId", parent);
        row.addProperty("updatedAt", version);
        row.addProperty("createdAt", old == null ? version : text(old, "createdAt"));
        row.addProperty("isDeleted", false);
        row.add("slotIndex", field(write, "slotIndex"));
        assertTrue(write.get("quantity").getAsLong() > 0);
        String type = text(write, "instanceType");
        if ("EQUIPMENT".equals(type)) {
            JsonObject instance = nextEquipment.get(text(write, "instanceId"));
            assertNotNull(instance);
            assertEquals(1, write.get("quantity").getAsLong());
            String item = text(instance, "itemId");
            if (text(write, "itemId") != null) assertEquals(item, text(write, "itemId"));
            row.addProperty("itemId", item);
        } else if ("PET".equals(type) || "PET_EGG".equals(type)) {
            PetInstance instance = pets.get(text(write, "instanceId"));
            assertNotNull(instance);
            assertEquals(instance.type(), type);
            assertEquals(category(instance.itemId()), text(write, "itemCategory"));
            assertEquals(1, write.get("quantity").getAsLong());
            if (text(write, "itemId") != null) assertEquals(instance.itemId(), text(write, "itemId"));
            row.addProperty("itemId", instance.itemId());
        }
        return row;
    }

    private static JsonArray ackRows(Set<String> ids, Map<String, JsonObject> state, String key, boolean entry) {
        JsonArray result = new JsonArray();
        for (String id : ids) {
            JsonObject source = state.get(id);
            JsonObject row = new JsonObject();
            row.addProperty(key, id);
            row.add("updatedAt", source.get("updatedAt"));
            if (entry) row.add("isDeleted", source.get("isDeleted"));
            result.add(row);
        }
        return result;
    }

    private AstralApi.Reply committed(JsonObject ack) {
        postStatuses.add(200);
        return ok(ack);
    }

    private static JsonObject acceptedSection(String versionKey, JsonObject state, JsonObject request) {
        var ack = new JsonObject();
        ack.add("clientRevision", request.get("clientRevision"));
        ack.add(versionKey, state.get(versionKey));
        return ack;
    }

    private AstralApi.Reply conflict() {
        return conflict("");
    }

    private AstralApi.Reply conflict(String detail) {
        postStatuses.add(409);
        return new AstralApi.Reply(409, detail.isEmpty() ? "" : "{\"detail\":\"" + detail + "\"}");
    }

    private JsonObject parent(String id, String kind) {
        return JsonParser.parseString("""
                {"inventoryId":"%s","accountId":"%s","inventoryType":"%s","inventoryProfile":"GAME",
                 "slotCapacity":null,"metadataJson":null,"isEnabled":true,"isDeleted":false}
                """.formatted(id, account, kind)).getAsJsonObject();
    }

    private JsonObject character(UUID id, int slot) {
        var character = JsonParser.parseString("""
                {"uuid":"%s","userId":"%s","accountName":"fixture","mode":%d,"classId":"test","level":1,
                 "classLevel":1,"totalExperience":0,"classExperience":0,"controlsVersion":0,
                 "selectedHotbarSlot":0,"viewYaw":0,"viewPitch":0,"slotIndex":%d,"isActive":false,"isDeleted":false}
                """.formatted(id, player, characterMode, slot)).getAsJsonObject();
        if (id.equals(account)) {
            var controls = accountControls;
            character.addProperty("controlsVersion", controls.version());
            character.addProperty("selectedHotbarSlot", controls.selectedHotbarSlot());
            character.addProperty("viewYaw", controls.yaw());
            character.addProperty("viewPitch", controls.pitch());
        }
        return character;
    }

    static MasterData.Snapshot masters() throws IOException {
        return masterData().refresh();
    }

    public static MasterData masterData() {
        return masterDataWithItems(List.of());
    }

    public static MasterData masterDataWithItems(List<JsonObject> extra) {
        return masterDataWithItemsAndClasses(extra, List.of());
    }

    public static MasterData masterDataWithItemsAndClasses(List<JsonObject> extra, List<JsonObject> moreClasses) {
        return masterDataWithItemsAndClasses(extra, moreClasses, true);
    }

    public static MasterData masterDataWithoutBuiltInCurrencies() {
        return masterDataWithItemsAndClasses(List.of(), List.of(), false);
    }

    private static MasterData masterDataWithItemsAndClasses(List<JsonObject> extra, List<JsonObject> moreClasses,
                                                            boolean includeBuiltInCurrencies) {
        String revision = UUID.randomUUID().toString();
        return new MasterData(path -> {
            if (path.equals("master-data/health")) {
                return JsonParser.parseString("""
                        {"lastSeedRunId":"%s","lastSeedRunStatus":"SUCCEEDED","lastSucceededAt":"2026-12-05T00:00:00Z"}
                        """.formatted(revision));
            }
            if (path.equals("master-data/runtime-filebase")) {
                return JsonParser.parseString("{\"schemaVersion\":1,\"files\":[]}");
            }
            if (path.equals("Mob?category=NPC")) return new JsonArray();
            if (path.startsWith("Skill/details?")) return detailPage(List.of());
            if (path.startsWith("Item/details?")) {
                var items = new java.util.ArrayList<>(List.of(item(ORE, 64), item(HERB, 16), item(BLADE, 1), item(TOKEN, 64),
                        item(COIN, 64), item(PET, 1), item(PET_EGG, 1)));
                if (includeBuiltInCurrencies) items.addAll(List.of(item("99a00001", 64), item("99a00002", 64)));
                items.addAll(extra);
                return detailPage(items);
            }
            if (path.startsWith("Class/details?")) {
                var classes = new java.util.ArrayList<>(moreClasses);
                classes.add(JsonParser.parseString("""
                        {"schemaVersion":1,"id":"test","name":"fixture","baseStats":[],"growthPerLevel":[]}
                        """).getAsJsonObject());
                return detailPage(classes);
            }
            throw new AssertionError("想定外の模擬マスター要求 " + path);
        });
    }

    private static JsonObject detailPage(List<JsonObject> masters) {
        JsonObject page = new JsonObject();
        page.addProperty("generation", "fixture");
        page.addProperty("total", masters.size());
        JsonArray rows = new JsonArray();
        masters.forEach(master -> {
            JsonObject wrapper = new JsonObject();
            wrapper.add("master", master);
            rows.add(wrapper);
        });
        page.add("items", rows);
        return page;
    }

    private static JsonObject item(String id, int maxStack) {
        return JsonParser.parseString("""
                {"schemaVersion":1,"id":"%s","name":"%s","category":"%s","maxStack":%d}
                """.formatted(id, id, category(id), maxStack)).getAsJsonObject();
    }

    private static String category(String item) {
        return switch (item) {
            case BLADE -> "equipment";
            case TOKEN, COIN, "99a00001", "99a00002" -> "currency";
            case PET -> "pet";
            case PET_EGG -> "pet_egg";
            default -> "consumable";
        };
    }

    private String stamp() {
        return LocalDateTime.of(2026, 12, 4, 0, 0).plusSeconds(++revision).toString();
    }

    private static boolean liveIn(JsonObject row, String inventory) {
        return inventory.equals(text(row, "inventoryId")) && !row.get("isDeleted").getAsBoolean();
    }

    private static List<JsonObject> objects(JsonObject object, String key) {
        var rows = object.getAsJsonArray(key);
        return rows == null ? List.of() : rows.asList().stream().map(JsonElement::getAsJsonObject).toList();
    }

    private static JsonElement field(JsonObject object, String name) {
        JsonElement value = object.get(name);
        return value == null ? JsonNull.INSTANCE : value;
    }

    private static String text(JsonObject object, String name) {
        JsonElement value = field(object, name);
        return value.isJsonNull() ? null : value.getAsString();
    }

    private static boolean flag(JsonObject object, String name) {
        return object.has(name) && object.get(name).getAsBoolean();
    }

    private static JsonArray array(Iterable<? extends JsonElement> rows) {
        JsonArray result = new JsonArray();
        rows.forEach(result::add);
        return result;
    }

    private static AstralApi.Reply ok(JsonElement value) {
        return new AstralApi.Reply(200, value.toString());
    }
}
