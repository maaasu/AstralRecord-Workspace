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
        CountDownLatch blocked;
        CountDownLatch release;

        public JsonElement get(String path) throws IOException {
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
