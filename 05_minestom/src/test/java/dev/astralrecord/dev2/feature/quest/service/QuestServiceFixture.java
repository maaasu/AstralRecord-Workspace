package dev.astralrecord.dev2.feature.quest.service;

import com.google.gson.*;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import java.io.IOException;
import java.util.*;

// 実サービスへの通信を行わず、既存DB形状と期待バージョン・snapshotId契約を検証する。
public final class QuestServiceFixture {
    private static final UUID PLAYER = UUID.randomUUID(), ACCOUNT = UUID.randomUUID(), OTHER = UUID.randomUUID();
    private static final UUID LEASE = UUID.randomUUID();
    private static final String BOARD = "village_elder_board", NPC = "village_elder";
    private static JsonObject json(String s) { return JsonParser.parseString(s).getAsJsonObject(); }
    private static void check(boolean test) { if (!test) throw new AssertionError(); }
    static final class Memory implements QuestService.Store {
        final Map<UUID,JsonObject> states = new HashMap<>(), writes = new HashMap<>();
        boolean fail;
        public JsonObject load(UUID account) {
            return states.computeIfAbsent(account,key -> {
                JsonObject state = json("{\"version\":0,\"activeQuests\":[],\"completions\":[],\"cooldowns\":[]}");
                state.addProperty("accountId",key.toString()); return state;
            }).deepCopy();
        }
        public boolean wasSaved(UUID account, UUID operation) {
            return writes.containsKey(operation);
        }

        public void save(UUID player,UUID account,UUID lease,UUID op,JsonObject section) throws IOException {
            check(LEASE.equals(lease) && PLAYER.equals(player) && account.toString().equals(section.get("accountId").getAsString()));
            JsonObject sent = writes.get(op);
            if (sent != null) {
                if (sent.equals(section)) return;
                throw new AstralApi.SnapshotConflict("duplicate");
            }
            if (fail) throw new IOException("fixture unavailable");
            int expected = section.get("expectedVersion").getAsInt();
            if (load(account).get("version").getAsInt() != expected) throw new AstralApi.SnapshotConflict("stale");
            JsonObject saved = load(account);
            for(String key : List.of("activeQuests","completions","cooldowns")) saved.add(key,section.get(key).deepCopy());
            saved.addProperty("version",expected+1);
            states.put(account,saved);
            writes.put(op,section.deepCopy());
        }
    }

    static QuestService menusService(Memory db) {
        var quest = json("""
                {"name":"討伐依頼","icon":"IRON_SWORD",
                 "objectives":[{"type":"KILL_MOB","targetId":"mob:boar","label":"イノシシ","amount":2}]}
                """);
        var board = json("""
                {"name":"村長の依頼","quests":[
                    {"questId":"quest:missing_slot","page":1},
                    {"questId":"quest:overwritten","page":1,"slot":9},
                    {"questId":"quest:hunt","page":1,"row":2,"column":3},
                    {"questId":"quest:invalid","page":1,"slot":28},
                    {"questId":"quest:other_page","page":2,"slot":27}]}
                """);
        var catalog = new QuestCatalog(Map.of("missing_slot", quest, "overwritten", quest,
                        "hunt", quest, "invalid", quest, "other_page", quest),
                Map.of(BOARD, board), (npc, boardId) -> NPC.equals(npc) && BOARD.equals(boardId), id -> null);
        return new QuestService(() -> catalog, db);
    }

    static QuestMenusTest.Scope menusScope() {
        return new QuestMenusTest.Scope(PLAYER, ACCOUNT, LEASE, BOARD, NPC);
    }
    static void defeatProgressAndPaidReport() throws Exception {
        var q = json("""
                {"name":"討伐","objectives":[
                    {"id":"boar","type":"KILL_MOB","targetId":"mob:midgard_grassboar","amount":2,"level":2},
                    {"id":"bone","type":"KILL_MOB","targetId":"mob:arneria_nightbone","amount":1}],
                 "completion":{"mode":"NPC","turnInNpcId":"mob:village_elder"},"rewards":{"exp":120,"gold":75}}
                """);
        var board = json("{\"quests\":[{\"questId\":\"quest:hunt\"}]}");
        var catalog = new QuestCatalog(Map.of("hunt", q), Map.of(BOARD, board),
                (npc, boardId) -> BOARD.equals(boardId), id -> null);
        var db = new Memory();
        var service = new QuestService(() -> catalog, db);
        var accepted = service.accept(PLAYER, ACCOUNT, LEASE, 3, 0, BOARD, NPC, "hunt");
        check(accepted.version() == 1);
        long defeatedAt = accepted.active("hunt").get("acceptedAtEpochMillis").getAsLong();
        check(service.load(ACCOUNT, 3).tracksKill("midgard_grassboar", 2, defeatedAt));
        check(!service.load(ACCOUNT, 3).tracksKill("midgard_grassboar", 1, defeatedAt));
        check(service.recordKill(PLAYER, ACCOUNT, LEASE, 3, UUID.randomUUID(), "midgard_grassboar", 1, defeatedAt).version() == 1);
        check(service.recordKill(PLAYER, ACCOUNT, LEASE, 3, UUID.randomUUID(), "random_pig", 2, defeatedAt).version() == 1);
        UUID first = UUID.randomUUID();
        check(service.recordKill(PLAYER, ACCOUNT, LEASE, 3, first, "midgard_grassboar", 2, defeatedAt).version() == 2);
        QuestService rejoined = new QuestService(() -> catalog, db);
        var replay = rejoined.recordKill(PLAYER, ACCOUNT, LEASE, 3, first, "midgard_grassboar", 2, defeatedAt);
        check(replay.version() == 2 && QuestService.progress(replay.active("hunt"), "boar") == 1);
        rejoined.recordKill(PLAYER, ACCOUNT, LEASE, 3, UUID.randomUUID(), "midgard_grassboar", 2, defeatedAt);
        var ready = rejoined.recordKill(PLAYER, ACCOUNT, LEASE, 3, UUID.randomUUID(), "arneria_nightbone", 4, defeatedAt);
        check(ready.status(catalog.quest("hunt")) == QuestService.Status.READY);
        check(!ready.tracksKill("midgard_grassboar", 2, defeatedAt));

        int shown = ready.version();
        check("wrong_npc".equals(rejoined.report(PLAYER, ACCOUNT, LEASE, 3, shown, BOARD, "other", "hunt",
                (id, section, quest) -> { throw new AssertionError(); }).notice()));
        var full = rejoined.report(PLAYER, ACCOUNT, LEASE, 3, shown, BOARD, NPC, "hunt",
                (id, section, quest) -> { throw new QuestService.RewardUnavailable("reward_no_space"); });
        check("reward_no_space".equals(full.notice()) && full.status(catalog.quest("hunt")) == QuestService.Status.READY);
        check(rejoined.load(ACCOUNT, 3).version() == shown);
        var reported = rejoined.report(PLAYER, ACCOUNT, LEASE, 3, shown, BOARD, NPC, "hunt", (id, section, quest) -> {
            check(quest.exp() == 120 && quest.gold() == 75);
            check(section.getAsJsonArray("activeQuests").isEmpty());
            check(section.getAsJsonArray("completions").size() == 1);
            db.save(PLAYER, ACCOUNT, LEASE, id, section);
        });
        check(reported.status(catalog.quest("hunt")) == QuestService.Status.COMPLETED);
        check(rejoined.load(ACCOUNT, 3).status(catalog.quest("hunt")) == QuestService.Status.COMPLETED);
        check("stale".equals(rejoined.report(PLAYER, ACCOUNT, LEASE, 3, shown, BOARD, NPC, "hunt",
                (id, section, quest) -> { throw new AssertionError(); }).notice()));
    }

    static void delayedDefeatOnlyCountsForOriginalAcceptances() throws Exception {
        var quest = json("""
                {"name":"討伐","objectives":[{"id":"boar","type":"KILL_MOB","targetId":"mob:midgard_grassboar","amount":2}]}
                """);
        var board = json("""
                {"quests":[{"questId":"quest:hunt"},{"questId":"quest:other_hunt"}]}
                """);
        var catalog = new QuestCatalog(Map.of("hunt", quest, "other_hunt", quest), Map.of(BOARD, board),
                (npc, boardId) -> NPC.equals(npc) && BOARD.equals(boardId), id -> null);
        var db = new Memory();
        var service = new QuestService(() -> catalog, db);
        service.accept(PLAYER, ACCOUNT, LEASE, 3, 0, BOARD, NPC, "hunt");
        var before = service.accept(PLAYER, ACCOUNT, LEASE, 3, 1, BOARD, NPC, "other_hunt");
        long defeatedAt = before.active("hunt").get("acceptedAtEpochMillis").getAsLong() - 1;
        // 旧受注は討伐と同じ時刻に存在した状態にし、時計の刻みを待たずに再受注の前後関係を作る。
        for (var active : db.states.get(ACCOUNT).getAsJsonArray("activeQuests"))
            active.getAsJsonObject().addProperty("acceptedAtEpochMillis", defeatedAt);

        UUID pending = UUID.randomUUID();
        db.fail = true;
        try {
            service.recordKill(PLAYER, ACCOUNT, LEASE, 3, pending, "midgard_grassboar", 2, defeatedAt);
            throw new AssertionError("保存失敗が必要です");
        } catch (IOException expected) {
            check("fixture unavailable".equals(expected.getMessage()));
        }
        db.fail = false;
        service.abandon(PLAYER, ACCOUNT, LEASE, 3, before.version(), "hunt");
        var reaccepted = service.accept(PLAYER, ACCOUNT, LEASE, 3, before.version() + 1, BOARD, NPC, "hunt");
        long newAcceptance = reaccepted.active("hunt").get("acceptedAtEpochMillis").getAsLong();
        check(newAcceptance > defeatedAt && reaccepted.tracksKill("midgard_grassboar", 2, defeatedAt));

        var progressed = service.recordKill(PLAYER, ACCOUNT, LEASE, 3, pending, "midgard_grassboar", 2, defeatedAt);
        check(QuestService.progress(progressed.active("other_hunt"), "boar") == 1);
        check(QuestService.progress(progressed.active("hunt"), "boar") == 0);
        var current = service.recordKill(PLAYER, ACCOUNT, LEASE, 3, UUID.randomUUID(), "midgard_grassboar", 2,
                newAcceptance);
        check(QuestService.progress(current.active("hunt"), "boar") == 1);
    }

    public static void main(String[] args) throws Exception {
        String fixture = """
            {"name":"採集","objectives":[{"id":"herb","type":"GATHERING","targetId":{"ref":"gathering:herb"},"amount":2}],
            "repeat":{"mode":"COOLDOWN","cooldownSeconds":60},"completion":{"mode":"NPC","turnInNpcId":{"ref":"mob:village_elder"}}}
            """;
        JsonObject gather = json(fixture), paid = json(fixture), locked = json(fixture), auto = json(fixture);
        paid.add("rewards",json("{\"gold\":5}"));
        locked.add("acceptRequirements",json("{\"items\":[{\"itemId\":\"item:herb\",\"amount\":2,\"consume\":true}]}"));
        auto.add("completion",json("{\"mode\":\"AUTO\"}"));
        var board = json("{\"quests\":[{\"questId\":\"quest:gather\"},{\"questId\":\"quest:paid\"},{\"questId\":\"quest:locked\"},{\"questId\":\"quest:auto\"}]}");
        var catalog = new QuestCatalog(Map.of("gather",gather,"paid",paid,"locked",locked,"auto",auto),
                Map.of(BOARD,board),(npc,boardId) -> NPC.equals(npc) && BOARD.equals(boardId),id -> null);
        Memory db = new Memory();
        // Preserve retired quest rows, their counters, completed IDs and cooldowns in a replacement snapshot.
        JsonObject initial = db.load(ACCOUNT);
        initial.getAsJsonArray("activeQuests").add(json("{\"questId\":\"retired\",\"readyToTurnIn\":false,\"objectiveProgress\":[{\"objectiveId\":\"legacy\",\"progress\":2}]}"));
        initial.getAsJsonArray("completions").add(json("{\"questId\":\"past\",\"completedAtEpochMillis\":7}"));
        db.states.put(ACCOUNT,initial);
        QuestService service = new QuestService(() -> catalog,db);
        check("not_available".equals(service.accept(PLAYER,ACCOUNT,LEASE,3,0,BOARD,"other","gather").notice()));
        check("not_available".equals(service.accept(PLAYER,ACCOUNT,LEASE,3,0,BOARD,NPC,"locked").notice()));
        check(service.accept(PLAYER,ACCOUNT,LEASE,3,0,BOARD,NPC,"gather").version()==1);
        JsonObject capped = db.load(OTHER);
        for (String id : List.of("paid","auto","locked")) {
            JsonObject a = json("{\"readyToTurnIn\":false,\"objectiveProgress\":[]}");
            a.addProperty("questId",id);
            capped.getAsJsonArray("activeQuests").add(a);
        }
        db.states.put(OTHER,capped);
        check("limit".equals(service.accept(PLAYER,OTHER,LEASE,3,0,BOARD,NPC,"gather").notice()));
        db.states.remove(OTHER);
        check("stale".equals(service.accept(PLAYER,ACCOUNT,LEASE,3,0,BOARD,NPC,"gather").notice()));
        var restore = new QuestService(() -> catalog,db);
        var current=restore.load(ACCOUNT,3);
        check(current.count()==1 && "village_elder".equals(current.active("gather").get("acceptedNpcId").getAsString()));
        check(restore.load(OTHER,3).count()==0);
        UUID first = UUID.randomUUID();
        long acceptedAt = current.active("gather").get("acceptedAtEpochMillis").getAsLong();
        check(restore.recordGathering(PLAYER,ACCOUNT,LEASE,3,UUID.randomUUID(),"herb",acceptedAt-1).version()==1);
        check(restore.prepareGatheringSnapshot(ACCOUNT,3,first,"herb",acceptedAt-1)==null);
        var staged = restore.prepareGatheringSnapshot(ACCOUNT,3,first,"herb",acceptedAt);
        check(staged != null && staged.get("expectedVersion").getAsInt()==1 && !db.writes.containsKey(first));
        check(restore.load(ACCOUNT,3).version()==1);
        check(restore.recordGathering(PLAYER,ACCOUNT,LEASE,3,first,"herb",acceptedAt).version()==2);
        check(restore.prepareGatheringSnapshot(ACCOUNT,3,first,"herb",acceptedAt)==null);
        check(restore.recordGathering(PLAYER,ACCOUNT,LEASE,3,first,"herb",acceptedAt).version()==2);
        check(!restore.load(ACCOUNT,3).active("gather").get("readyToTurnIn").getAsBoolean());
        check("not_ready".equals(restore.report(PLAYER,ACCOUNT,LEASE,3,2,BOARD,NPC,"gather").notice()));
        check(restore.recordGathering(PLAYER,ACCOUNT,LEASE,3,UUID.randomUUID(),"herb").active("gather").get("readyToTurnIn").getAsBoolean());
        check("completed".equals(restore.report(PLAYER,ACCOUNT,LEASE,3,3,BOARD,NPC,"gather").notice()));
        check(restore.load(ACCOUNT,3).status(catalog.quests.get("gather"))==QuestService.Status.COOLDOWN);
        check("stale".equals(restore.report(PLAYER,ACCOUNT,LEASE,3,3,BOARD,NPC,"gather").notice()));
        check(restore.accept(PLAYER,ACCOUNT,LEASE,3,4,BOARD,NPC,"paid").version()==5);
        restore.recordGathering(PLAYER,ACCOUNT,LEASE,3,UUID.randomUUID(),"herb");
        restore.recordGathering(PLAYER,ACCOUNT,LEASE,3,UUID.randomUUID(),"herb");
        check("reward_pending".equals(restore.report(PLAYER,ACCOUNT,LEASE,3,7,BOARD,NPC,"paid").notice()));
        db.fail=true;
        try { restore.abandon(PLAYER,ACCOUNT,LEASE,3,7,"paid"); throw new AssertionError(); } catch(IOException expected) {}
        db.fail=false;
        check(restore.load(ACCOUNT,3).active("paid")!=null);
        var done=restore.abandon(PLAYER,ACCOUNT,LEASE,3,7,"paid");
        check(done.count()==0 && done.active("retired")!=null && done.state().getAsJsonArray("completions").size()==2);
        check(restore.accept(PLAYER,ACCOUNT,LEASE,3,8,BOARD,NPC,"auto").version()==9);
        restore.recordGathering(PLAYER,ACCOUNT,LEASE,3,UUID.randomUUID(),"herb");
        var automatic=restore.recordGathering(PLAYER,ACCOUNT,LEASE,3,UUID.randomUUID(),"herb");
        check(automatic.active("auto")==null && automatic.state().getAsJsonArray("completions").size()==3);
        System.out.println("クエストfixture成功　受注・本人分離・再ログイン・採集・重複再送・NPC報告・自動完了・報酬保留・失敗時保存・破棄");
    }
}
