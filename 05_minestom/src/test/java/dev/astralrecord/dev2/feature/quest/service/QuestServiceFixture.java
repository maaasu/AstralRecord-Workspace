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
    private static final class Memory implements QuestService.Store {
        final Map<UUID,JsonObject> states = new HashMap<>(), writes = new HashMap<>();
        boolean fail;
        public JsonObject load(UUID account) {
            return states.computeIfAbsent(account,key -> {
                JsonObject state = json("{\"version\":0,\"activeQuests\":[],\"completions\":[],\"cooldowns\":[]}");
                state.addProperty("accountId",key.toString()); return state;
            }).deepCopy();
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
        check(restore.recordGathering(PLAYER,ACCOUNT,LEASE,3,first,"herb").version()==2);
        check("stale".equals(restore.recordGathering(PLAYER,ACCOUNT,LEASE,3,first,"herb").notice()));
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
