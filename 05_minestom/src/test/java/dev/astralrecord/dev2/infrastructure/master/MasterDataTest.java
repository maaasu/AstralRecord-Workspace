package dev.astralrecord.dev2.infrastructure.master;

import static org.junit.Assert.assertThrows;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** ネットワーク不要の差し替え試験。引数にサーバールートを指定したときだけ実 API の GET も検証する。 */
public final class MasterDataTest {
    @org.junit.Test public void consistentMasterRefresh() throws Exception {
        main(new String[0]);
    }
    @org.junit.Test public void setEffectsFollowReferencedIdsAndRetainThePreviousGeneration() throws Exception {
        Fixture data = new Fixture();
        data.setId = "debug_armor_set";
        data.set = """
                {"id":"debug_armor_set","pieces":[{"count":4,
                  "stats":[{"status":"MAX_HEALTH","type":"FLAT","value":"20"}]}]}
                """;
        MasterData master = new MasterData(data);
        MasterData.Snapshot original = master.refresh();
        check(data.setRequests == 1, "同じセットへの参照は一度だけ取得");
        original.equipmentSet(data.setId).remove("pieces");
        check(original.equipmentSet(data.setId).getAsJsonArray("pieces").size() == 1,
                "セットの公開値は防御的コピー");

        data.revision = UUID.randomUUID().toString();
        String good = data.set;
        data.set = good.replace("debug_armor_set", "different");
        unchangedAfterFailure(master, original);
        data.set = "{\"id\":\"debug_armor_set\"}";
        unchangedAfterFailure(master, original);
        data.set = good.replace("\"20\"", "\"25\"");
        check(master.refreshIfChanged() && master.snapshot() != original, "新しい世代を公開");
        check(master.snapshot().equipmentSet(data.setId).toString().contains("\"25\""), "新しい効果");
    }

    private record Prepared(MasterData.Snapshot owner, String itemName) {}

    @org.junit.Test public void attachmentAndRestDefinitionsPublishAsOneIdentity() throws Exception {
        var data = new Fixture();
        var key = new MasterData.AttachmentKey<>(Prepared.class);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var preparing = new AtomicReference<MasterData.Snapshot>();
        var pause = new AtomicBoolean(false);
        var master = new MasterData(data, key, candidate -> {
            preparing.set(candidate);
            check(candidate.attachment(key).isEmpty(), "公開前に添付は見えない");
            var item = candidate.item("100");
            String name = item.get("fixtureName").getAsString();
            item.remove("fixtureName");
            if (pause.get()) {
                entered.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) throw new IOException("試験待機がタイムアウト");
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new IOException(error);
                }
            }
            return new Prepared(candidate, name);
        });
        var original = master.refresh();
        check(original == preparing.get(), "最初の候補と公開オブジェクトが同一");
        check(original.attachment(key).orElseThrow().owner() == original, "添付に結び付いた世代が同一");
        check(original.attachment(new MasterData.AttachmentKey<>(Prepared.class)).isEmpty(), "キーの同一性を検証");
        check(original.item("100").get("fixtureName").getAsString().equals("old"), "候補から読んだJSONはコピー");

        data.itemName = "next";
        data.revision = UUID.randomUUID().toString();
        pause.set(true);
        var failed = new AtomicReference<Throwable>();
        Thread task = Thread.ofVirtual().start(() -> {
            try { check(master.refreshIfChanged(), "変更の実行"); }
            catch (Throwable error) { failed.set(error); }
        });
        try {
            check(entered.await(5, TimeUnit.SECONDS), "新しい追加データを準備中");
            check(master.snapshot() == original && preparing.get() != original, "準備が終わるまで旧版のみ公開");
            check(master.snapshot().attachment(key).orElseThrow().itemName().equals("old"), "旧版の添付も維持");
            check(master.snapshot().item("100").get("fixtureName").getAsString().equals("old"), "旧版のREST定義も維持");
        } finally {
            release.countDown();
            task.join(5000);
        }
        check(!task.isAlive() && failed.get() == null, "準備の完了");
        var published = master.snapshot();
        check(published == preparing.get() && published != original, "次の公開版も候補そのもの");
        check(published.attachment(key).orElseThrow().owner() == published, "次の添付とRESTは同じ版");
        check(published.attachment(key).orElseThrow().itemName().equals("next") &&
                published.item("100").get("fixtureName").getAsString().equals("next"), "新しい定義を一括更新");
    }

    @org.junit.Test public void rejectsIncompleteAttachmentAndSeedChangeWhilePreparing() throws Exception {
        var data = new Fixture();
        var key = new MasterData.AttachmentKey<>(Prepared.class);
        var reject = new AtomicBoolean(true);
        var switchRevision = new AtomicBoolean(false);
        var master = new MasterData(data, key, candidate -> {
            if (reject.get()) throw new IOException("準備したスキル定義が不正です");
            if (switchRevision.get()) data.revision = UUID.randomUUID().toString();
            return new Prepared(candidate, candidate.item("0").get("fixtureName").getAsString());
        });
        var stages = new ArrayList<MasterData.LoadStage>();
        assertThrows(IOException.class, () -> master.refresh(stages::add));
        assertThrows(IllegalStateException.class, master::snapshot);
        check(!stages.contains(MasterData.LoadStage.PUBLISHED), "初回の準備に失敗した版は公開しない");

        reject.set(false);
        var original = master.refresh();
        data.revision = UUID.randomUUID().toString();
        data.itemName = "next";
        reject.set(true);
        unchangedAfterFailure(master, original);
        reject.set(false);
        switchRevision.set(true);
        unchangedAfterFailure(master, original);
        check(original.attachment(key).orElseThrow().itemName().equals("old"), "失敗した版は旧版の添付を変えない");

        switchRevision.set(false);
        check(master.refreshIfChanged(), "準備が成功した版だけ公開");
        check(master.snapshot().attachment(key).orElseThrow().itemName().equals("next"), "再試行時の添付を公開");
    }

    @org.junit.Test public void omittedAttachmentPreservesRestFetchesAndPreparationCannotReenterRefresh() throws Exception {
        var plainData = new Fixture();
        var key = new MasterData.AttachmentKey<>(Prepared.class);
        var plain = new MasterData(plainData).refresh();
        check(plain.attachment(key).isEmpty() && plain.itemCount() == 101, "添付のない通常ロード");

        var attachedData = new Fixture();
        var owner = new AtomicReference<MasterData>();
        var nestedGuard = new MasterData(attachedData, key, candidate -> {
            assertThrows(IOException.class, owner.get()::refresh);
            assertThrows(IOException.class, owner.get()::refreshIfChanged);
            return new Prepared(candidate, "typed");
        });
        owner.set(nestedGuard);
        check(nestedGuard.refresh().attachment(key).isPresent(), "再帰更新を防いだあと通常公開");
        check(attachedData.requests.equals(plainData.requests), "添付を準備してもREST取得は同じ");
        check(!nestedGuard.refreshIfChanged(), "同じ成功版は準備し直さない");

        var nullPreparation = new MasterData(new Fixture(), key, candidate -> null);
        assertThrows(IOException.class, nullPreparation::refresh);
        assertThrows(IllegalStateException.class, nullPreparation::snapshot);
    }

    private enum ApprovalChange { NONE, PREPARE, REST_TAIL, SEED_TAIL }
    private record Approved(MasterData.Snapshot owner, String hash) {}

    @org.junit.Test public void validatesApprovalAfterBothRestChecksAndRetainsPublishedPairOnRejection() throws Exception {
        var events = new ArrayList<String>();
        var change = new AtomicReference<>(ApprovalChange.NONE);
        var approval = new AtomicReference<>("a".repeat(64));
        var prepared = new AtomicBoolean();
        var owner = new AtomicReference<MasterData>();
        var previous = new AtomicReference<MasterData.Snapshot>();
        var candidate = new AtomicReference<MasterData.Snapshot>();
        var data = new Fixture() {
            @Override public JsonElement get(String path) throws IOException {
                if (prepared.get() && path.startsWith("Class/details?offset=0&limit=1&generation=")) {
                    events.add("rest-tail");
                    if (change.get() == ApprovalChange.REST_TAIL) approval.set("b".repeat(64));
                }
                if (prepared.get() && path.equals("master-data/health")) {
                    events.add("seed-tail");
                    if (change.get() == ApprovalChange.SEED_TAIL) approval.set("b".repeat(64));
                }
                return super.get(path);
            }
        };
        var key = new MasterData.AttachmentKey<>(Approved.class);
        var master = new MasterData(data, key, ready -> {
            events.add("prepare");
            var value = new Approved(ready, approval.get());
            candidate.set(ready);
            if (change.get() == ApprovalChange.PREPARE) approval.set("b".repeat(64));
            prepared.set(true);
            return value;
        }, (ready, value) -> {
            events.add("validate");
            check(Thread.holdsLock(owner.get()), "公開側と同じrefreshモニター");
            check(ready == value.owner() && ready == candidate.get(), "準備した値・候補を同じ組で再検証");
            check(ready.attachment(key).isEmpty(), "再検証中も未インストール");
            if (previous.get() != null)
                check(owner.get().snapshot() == previous.get(), "再検証中は旧版だけ公開");
            if (!value.hash().equals(approval.get())) throw new IOException("承認ハッシュが変更されました");
        });
        owner.set(master);
        var initial = master.refresh(stage -> {
            if (stage == MasterData.LoadStage.PUBLISHED) events.add("published");
        });
        previous.set(initial);
        check(events.equals(List.of("prepare", "rest-tail", "seed-tail", "validate", "published")),
                "準備→REST最終照合→Seeder最終照合→承認再検証→公開");
        check(initial.attachment(key).orElseThrow().hash().equals("a".repeat(64)), "初期承認済み添付");
        data.itemName = "next";

        for (var at : List.of(ApprovalChange.PREPARE, ApprovalChange.REST_TAIL, ApprovalChange.SEED_TAIL)) {
            events.clear();
            prepared.set(false);
            approval.set("a".repeat(64));
            change.set(at);
            data.revision = UUID.randomUUID().toString();
            var error = assertThrows(IOException.class, () -> master.refresh(stage -> {
                if (stage == MasterData.LoadStage.PUBLISHED) events.add("published");
            }));
            check(error.getMessage().equals("承認ハッシュが変更されました"), "拒否理由を保持");
            check(events.equals(List.of("prepare", "rest-tail", "seed-tail", "validate")), "拒否候補は公開しない");
            check(master.snapshot() == initial && initial.attachment(key).orElseThrow().owner() == initial,
                    "承認変更で公開ペアを変更しない");
            check(initial.item("100").get("fixtureName").getAsString().equals("old"), "旧版REST定義を維持");
            check(candidate.get() != initial && candidate.get().attachment(key).isEmpty(), "拒否した候補は添付しない");
        }

        events.clear();
        prepared.set(false);
        change.set(ApprovalChange.NONE);
        check(master.refreshIfChanged(), "新しい承認で再試行できる");
        check(events.equals(List.of("prepare", "rest-tail", "seed-tail", "validate")), "再試行も同じ順序");
        var published = master.snapshot();
        check(published == candidate.get() && published.attachment(key).orElseThrow().owner() == published,
                "新しい添付とREST定義を一括公開");
        check(published.attachment(key).orElseThrow().hash().equals("b".repeat(64))
                && published.item("100").get("fixtureName").getAsString().equals("next"), "再承認の版を公開");
        check(events.equals(List.of("prepare", "rest-tail", "seed-tail", "validate")), "getterでは再検証しない");
    }

    @org.junit.Test public void finalValidatorCannotReenterAndIsSkippedWhenRestRevisionFails() throws Exception {
        var data = new Fixture();
        var key = new MasterData.AttachmentKey<>(Prepared.class);
        var owner = new AtomicReference<MasterData>();
        var checks = new AtomicInteger();
        var rejectFirst = new AtomicBoolean(true);
        var master = new MasterData(data, key, ready -> new Prepared(ready, "data"), (ready, value) -> {
            checks.incrementAndGet();
            assertThrows(IOException.class, owner.get()::refresh);
            assertThrows(IOException.class, owner.get()::refreshIfChanged);
            if (rejectFirst.get()) throw new IOException("初回承認なし");
        });
        owner.set(master);
        assertThrows(IOException.class, master::refresh);
        assertThrows(IllegalStateException.class, master::snapshot);
        check(checks.get() == 1, "初回失敗でも再帰しない");

        rejectFirst.set(false);
        var initial = master.refresh();
        check(checks.get() == 2, "再試行時だけ承認を確認");
        data.revision = UUID.randomUUID().toString();
        data.changeSeedAtEnd = true;
        unchangedAfterFailure(master, initial);
        check(checks.get() == 2, "RESTの末尾Seeder版が不一致なら承認検証前に拒否");
    }

    @org.junit.Test public void observerSeesThePublishedSnapshotAndIdenticalAttachmentOnlyAfterValidation() throws Exception {
        var data = new Fixture();
        var key = new MasterData.AttachmentKey<>(Prepared.class);
        var owner = new AtomicReference<MasterData>();
        var latestPrepared = new AtomicReference<Prepared>();
        var observed = new AtomicReference<MasterData.Snapshot>();
        var disallow = new AtomicBoolean();
        var order = new ArrayList<String>();
        var master = new MasterData(data, key, candidate -> {
            order.add("prepare");
            var prepared = new Prepared(candidate, candidate.item("100").get("fixtureName").getAsString());
            latestPrepared.set(prepared);
            return prepared;
        }, (candidate, value) -> {
            order.add("validate");
            check(candidate == value.owner() && value == latestPrepared.get(), "検証の候補と登録値");
            check(candidate.attachment(key).isEmpty(), "検証より前に添付を公開しない");
            if (disallow.get()) throw new IOException("承認なし");
        }, (published, value) -> {
            order.add("observe");
            var current = owner.get();
            check(Thread.holdsLock(current), "公開後観測もrefreshモニターの内側");
            check(current.snapshot() == published && observed.get() != published, "すでに新しい版を読み取れる");
            check(value == latestPrepared.get() && value == published.attachment(key).orElseThrow()
                    && value.owner() == published, "登録した値をそのまま観測");
            assertThrows(IOException.class, current::refresh);
            assertThrows(IOException.class, current::refreshIfChanged);
            observed.set(published);
        });
        owner.set(master);
        var original = master.refresh(stage -> {
            if (stage == MasterData.LoadStage.PUBLISHED) order.add("progress");
        });
        check(order.equals(List.of("prepare", "validate", "observe", "progress")), "検証→公開→観測→進捗通知");
        check(observed.get() == original && master.snapshot() == original, "通常 getter は再観測しない");

        order.clear();
        disallow.set(true);
        data.revision = UUID.randomUUID().toString();
        data.itemName = "new";
        unchangedAfterFailure(master, original);
        check(order.equals(List.of("prepare", "validate")), "公開前で失敗した候補は観測しない");
        check(observed.get() == original, "失敗後も実際に公開した旧版だけ観測");

        order.clear();
        disallow.set(false);
        check(master.refreshIfChanged(), "同じ候補を再試行");
        var next = master.snapshot();
        check(next == observed.get() && next != original, "再試行で公開に成功した版だけ観測");
        check(next.attachment(key).orElseThrow().itemName().equals("new"), "観測した添付は最新版");
        check(order.equals(List.of("prepare", "validate", "observe")), "定期更新でも同じ順序で一度だけ");
        check(!master.refreshIfChanged() && order.size() == 3, "同じ版のチェックでは観測し直さない");
    }

    @org.junit.Test public void observerExceptionsCannotTurnAnAlreadyPublishedRefreshIntoFailure() throws Exception {
        var data = new Fixture();
        var key = new MasterData.AttachmentKey<>(Prepared.class);
        var observed = new AtomicInteger();
        var master = new MasterData(data, key, candidate -> new Prepared(candidate, "ready"), (candidate, value) -> {},
                (candidate, value) -> {
                    if (observed.incrementAndGet() == 1) throw new IOException("not for logging");
                    throw new IllegalStateException("not for logging");
                });
        var stages = new ArrayList<MasterData.LoadStage>();
        var original = master.refresh(stages::add);
        check(stages.contains(MasterData.LoadStage.PUBLISHED) && master.snapshot() == original,
                "checked例外後も初回公開は成功");
        data.revision = UUID.randomUUID().toString();
        check(master.refreshIfChanged() && master.snapshot() != original, "runtime例外後も定期公開は成功");
        check(master.snapshot().attachment(key).orElseThrow().owner() == master.snapshot(), "新ペアを維持");
        check(observed.get() == 2, "成功した公開ごとに一度だけ観測");
    }

    private static final String QUEST = """
        schemaVersion: 1
        id: q
        type: QUEST
        objectives: [{id: win, type: KILL_MOB, targetId: {ref: 'mob:dummy'}, amount: 2}]
        rewards: {gold: 10, items: [{itemId: {ref: 'item:0'}, amount: 1}]}
        """;
    private static final String BOARD = """
        schemaVersion: 1
        id: board
        type: QUEST_BOARD
        quests: [{questId: {ref: 'quest:q'}, slot: 0}]
        """;

    private static class Fixture implements MasterData.Source {
        String revision = UUID.randomUUID().toString();
        String seedStatus = "SUCCEEDED";
        String successTime = "2026-12-05T00:00:00Z";
        String board = BOARD;
        String boardParams = "\"boardId\":\"board\"";
        boolean mixedGeneration, failItems, changeSeedAtEnd;
        int healthReads, pinnedSecondPage, setRequests;
        String setId, set;
        String itemName = "old";
        final List<String> requests = new ArrayList<>();
        CountDownLatch blocked;
        CountDownLatch release;

        public JsonElement get(String path) throws IOException {
            requests.add(path);
            if (path.equals("master-data/health")) {
                JsonObject h = new JsonObject();
                h.addProperty("lastSeedRunId", changeSeedAtEnd && ++healthReads > 1 ? UUID.randomUUID().toString() : revision);
                h.addProperty("lastSeedRunStatus", seedStatus);
                h.addProperty("lastSucceededAt", successTime);
                return h;
            }
            if (path.contains("/details?")) {
                if (failItems && path.startsWith("Item/")) throw new IOException("模擬 API 障害");
                if (blocked != null && path.startsWith("Item/")) {
                    blocked.countDown();
                    try { if (!release.await(5, TimeUnit.SECONDS)) throw new IOException("試験待機がタイムアウト"); }
                    catch (InterruptedException error) { Thread.currentThread().interrupt(); throw new IOException(error); }
                }
                boolean item = path.startsWith("Item/");
                boolean second = path.contains("offset=100&");
                if (second && path.contains("generation=g")) pinnedSecondPage++;
                int total = item ? 101 : 1;
                int n = item && !second ? 100 : 1;
                JsonObject page = new JsonObject();
                page.addProperty("generation", mixedGeneration && second ? "moved" : "g");
                page.addProperty("total", total);
                JsonArray rows = new JsonArray();
                for (int i = 0; i < n; i++) {
                    JsonObject row = new JsonObject(), wrapper = new JsonObject();
                    row.addProperty("schemaVersion", 1); row.addProperty("id", String.valueOf((second ? 100 : 0) + i));
                    if (item) row.addProperty("fixtureName", itemName);
                    if (item && setId != null && i < 2) {
                        JsonObject equipment = new JsonObject();
                        equipment.addProperty("setId", setId);
                        row.add("equipment", equipment);
                    }
                    wrapper.add("master", row); rows.add(wrapper);
                }
                page.add("items", rows); return page;
            }
            if (path.equals("seteffect/" + setId)) {
                setRequests++;
                return JsonParser.parseString(set);
            }
            if (path.equals("master-data/runtime-filebase")) {
                JsonObject files = new JsonObject(); files.addProperty("schemaVersion", 1);
                JsonArray entries = new JsonArray();
                entries.add(file("51.features.quest/v1.q.yml", QUEST));
                entries.add(file("52.features.quest_board/v1.b.yml", board));
                entries.add(file("41.features.mob.spawner/ignored.yml", "this is not: [yaml"));
                entries.add(file("42.features.gathering/harvesting/herb.yml",
                        "schemaVersion: 1\nid: herb\ntype: GATHERING\nname: herb"));
                entries.add(file("42.features.gathering/mining/ore.yml",
                        "schemaVersion: 1\nid: ore\ntype: GATHERING\nname: ore"));
                entries.add(file("43.features.gathering.spawner/patch.yml",
                        "schemaVersion: 1\nid: patch\ntype: GATHERING_SPAWNER"));
                files.add("files", entries); return files;
            }
            if (path.equals("Mob?category=NPC")) return JsonParser.parseString("[{\"id\":\"villager\"}]");
            if (path.equals("Mob/villager")) return JsonParser.parseString("""
                {"id":"villager","category":"NPC","interactions":{"leftClick":[{"id":"message","params":{}},
                {"id":"gui","params":{"type":"MARKET"}}],
                "rightClick":[{"id":"gui","params":{"type":"QUEST",%s}},{"id":"gui","params":{"type":"LOGIN_BONUS"}}]}}
                """.formatted(boardParams));
            throw new IOException("想定外の要求: " + path);
        }

        private JsonObject file(String name, String text) {
            JsonObject file = new JsonObject(); file.addProperty("path", name); file.addProperty("content", text); return file;
        }
    }

    public static void main(String[] args) throws Exception {
        Fixture data = new Fixture();
        MasterData master = new MasterData(data);
        var progress = new ArrayList<Integer>();
        MasterData.Snapshot original = master.refresh(stage -> {
            progress.add(stage.percent());
            if (stage == MasterData.LoadStage.PUBLISHED) {
                check(master.snapshot().revision().equals(data.revision), "100%通知時には公開済み");
            }
        });
        check(progress.equals(List.of(0, 14, 28, 42, 57, 71, 85, 100)), "読み込み工程の進捗");
        check(original.itemCount() == 101 && original.item("100") != null && data.pinnedSecondPage == 1, "ページング");
        check(original.questCount() == 1 && "board".equals(original.boardForNpc("villager", "rightClick")), "受付");
        check(original.boardForNpc("villager", "leftClick") == null, "クリックの分離");
        check(original.loginBonusForNpc("villager", "rightClick")
                && !original.loginBonusForNpc("villager", "leftClick"), "ログイン報酬受付のクリック定義");
        check(original.economyForNpc("villager", "rightClick") == null, "クエスト受付をマーケットとして扱わない");
        check(original.economyForNpc("villager", "leftClick").type() == MasterData.EconomyNpcType.MARKET,
                "マーケット NPC のクリック定義");
        check(original.gathering().keySet().equals(java.util.Set.of("herb", "ore")), "採集の両カテゴリを読込");
        check(original.gatheringSpawners().containsKey("patch"), "採集スポナーを読込");
        original.gathering().get("herb").remove("name");
        check(original.gathering().get("herb").has("name"), "採集定義の防御的コピー");
        original.quests().get("q").remove("rewards");
        check(original.quest("q").getAsJsonObject("rewards").get("gold").getAsInt() == 10, "公開値のコピー");
        check(!master.refreshIfChanged() && master.snapshot() == original, "同じ成功版");
        for (String params : new String[]{
                "\"questBoardId\":\"board\"",
                "\"boardId\":\"  \",\"questBoardId\":\"board\"",
                "\"boardId\":\"board\",\"questBoardId\":\"unused-old-id\""}) {
            Fixture legacy = new Fixture();
            legacy.boardParams = params;
            check("board".equals(new MasterData(legacy).refresh().boardForNpc("villager", "rightClick")),
                    "旧受付キーへのフォールバックと現行キーの優先");
        }

        data.revision = UUID.randomUUID().toString();
        data.seedStatus = "RUNNING";
        check(!master.refreshIfChanged() && master.snapshot() == original, "更新中の Seeder");
        data.seedStatus = "FAILED";
        check(!master.refreshIfChanged() && master.snapshot() == original, "失敗した Seeder");
        data.seedStatus = "SUCCEEDED"; data.successTime = null;
        check(!master.refreshIfChanged(), "成功日時未確定");
        data.successTime = "2026-12-05T01:00:00Z";

        data.failItems = true; unchangedAfterFailure(master, original); data.failItems = false;
        data.mixedGeneration = true; unchangedAfterFailure(master, original); data.mixedGeneration = false;
        data.board = BOARD.replace("quest:q", "quest:missing"); unchangedAfterFailure(master, original);
        data.board = BOARD + "\nid: duplicate\n"; unchangedAfterFailure(master, original); data.board = BOARD;
        data.changeSeedAtEnd = true;
        progress.clear();
        assertThrows(IOException.class, () -> master.refresh(stage -> progress.add(stage.percent())));
        check(progress.getLast() == 85 && master.snapshot() == original, "世代照合に失敗したときは100%未到達で前回値を維持");
        data.changeSeedAtEnd = false;

        data.blocked = new CountDownLatch(1); data.release = new CountDownLatch(1);
        AtomicReference<Throwable> jobError = new AtomicReference<>();
        Thread thread = Thread.ofVirtual().start(() -> {
            try { check(master.refreshIfChanged(), "成功済みの新しい版"); } catch (Throwable error) { jobError.set(error); }
        });
        check(data.blocked.await(5, TimeUnit.SECONDS) && master.snapshot() == original, "読込中の旧スナップショット");
        data.release.countDown(); thread.join(5000);
        check(!thread.isAlive() && jobError.get() == null, "バックグラウンド読込の完了");
        check(master.snapshot() != original && master.snapshot().revision().equals(data.revision), "全件の一括公開");
        System.out.println("マスターのページング、更新検知、前回値維持、参照整合性、同時読み取りの試験が成功しました。");

        if (args.length == 1) {
            MasterData live = new MasterData(new AstralApi(Path.of(args[0]))::readMaster);
            MasterData.Snapshot snapshot = live.refresh();
            check(!live.refreshIfChanged(), "実 API の版照合");
            System.out.printf("seed=%s generation=%s classes=%d items=%d skills=%d quests=%d boards=%d elderRight=%s%n",
                    snapshot.revision(), snapshot.generation(), snapshot.classCount(), snapshot.itemCount(), snapshot.skillCount(),
                    snapshot.questCount(), snapshot.boardCount(), snapshot.boardForNpc("village_elder", "rightClick"));
        }
    }

    private static void unchangedAfterFailure(MasterData master, MasterData.Snapshot original) {
        try { master.refreshIfChanged(); throw new AssertionError("異常な版を受け入れました"); }
        catch (IOException expected) { check(master.snapshot() == original, "失敗時の前回値維持"); }
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }
}
