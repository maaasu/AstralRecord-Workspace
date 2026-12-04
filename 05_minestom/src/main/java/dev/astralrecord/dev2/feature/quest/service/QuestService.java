package dev.astralrecord.dev2.feature.quest.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

public final class QuestService {
    interface Store {
        JsonObject load(UUID account) throws IOException;
        void save(UUID player, UUID account, UUID lease, UUID operation, JsonObject questState) throws IOException;
    }
    public enum Status { AVAILABLE, ACTIVE, READY, COMPLETED, COOLDOWN, LOCKED }
    public record Page(QuestCatalog catalog, JsonObject state, int limit, String notice) {
        public int version() { return state.get("version").getAsInt(); }
        public JsonObject active(String id) { return find(state.getAsJsonArray("activeQuests"),"questId",id); }
        public int count() {
            int n = 0;
            for (JsonElement row : state.getAsJsonArray("activeQuests")) {
                if (catalog.quests.containsKey(row.getAsJsonObject().get("questId").getAsString())) n++;
            }
            return n;
        }
        public long remaining(String id) {
            JsonObject row = find(state.getAsJsonArray("cooldowns"),"questId",id);
            return row == null ? 0 : Math.max(0, (row.get("cooldownUntilEpochMillis").getAsLong() - System.currentTimeMillis() + 999)/1000);
        }
        public Status status(QuestCatalog.Quest quest) {
            JsonObject active = active(quest.id());
            if (active != null) return active.get("readyToTurnIn").getAsBoolean() ? Status.READY : Status.ACTIVE;
            if (remaining(quest.id()) > 0) return Status.COOLDOWN;
            if ("ONCE".equals(quest.repeat()) && find(state.getAsJsonArray("completions"),"questId",quest.id()) != null) return Status.COMPLETED;
            // 受注アイテム条件はキャラクターの在庫と同じトランザクションで検証・消費する必要がある。
            return quest.requirements().isEmpty() ? Status.AVAILABLE : Status.LOCKED;
        }
        Page notice(String key) { return new Page(catalog,state,limit,key); }
    }

    private final Supplier<QuestCatalog> catalog;
    private final Store store;

    public QuestService(MasterData masters, AstralApi api) {
        this(() -> {
            var snapshot = masters.snapshot();
            return new QuestCatalog(snapshot.quests(), snapshot.questBoards(),
                    (npc,board) -> board.equals(snapshot.boardForNpc(npc,"rightClick")) || board.equals(snapshot.boardForNpc(npc,"leftClick")),
                    snapshot::item);
        }, new Store() {
            public JsonObject load(UUID account) throws IOException { return api.loadQuestState(account); }
            public void save(UUID owner, UUID account, UUID lease, UUID op, JsonObject section) throws IOException {
                api.saveQuestSnapshot(owner, account, op, section, lease);
            }
        });
    }
    QuestService(Supplier<QuestCatalog> catalog, Store store) { this.catalog = catalog; this.store = store; }

    public Page load(UUID account, int limit) throws IOException {
        JsonObject data = store.load(account).deepCopy();
        if (!account.toString().equalsIgnoreCase(QuestCatalog.text(data,"accountId",""))
                || !data.has("version") || data.get("version").getAsInt() < 0) {
            throw new IOException("クエスト状態のアカウントまたはバージョンが一致しません。");
        }
        for (String key : new String[]{"activeQuests","completions","cooldowns"}) {
            if (!data.has(key) || !data.get(key).isJsonArray()) throw new IOException("クエスト状態の形式が不正です。");
        }
        return new Page(catalog.get(), data, Math.max(3,limit), null);
    }

    public Page accept(UUID player, UUID account, UUID lease, int limit, int shownVersion, String board, String npc, String id) throws IOException {
        Page page = load(account,limit);
        if (page.version() != shownVersion) return page.notice("stale");
        var q = page.catalog.quests.get(id);
        if (q == null || !page.catalog.offers(npc,board,id) || page.status(q) != Status.AVAILABLE) return page.notice("not_available");
        if (page.count() >= page.limit) return page.notice("limit");
        JsonObject active = entry("questId", id);
        active.addProperty("acceptedAtEpochMillis",System.currentTimeMillis());
        active.addProperty("acceptedNpcId",npc);
        active.addProperty("readyToTurnIn",false);
        JsonArray objectives = new JsonArray();
        for (var o : q.objectives()) {
            JsonObject progress = entry("objectiveId",o.id());
            progress.addProperty("progress",0);
            objectives.add(progress);
        }
        active.add("objectiveProgress",objectives);
        page.state.getAsJsonArray("activeQuests").add(active);
        return save(player, account, lease, UUID.randomUUID(), page,"accepted");
    }

    public Page abandon(UUID player, UUID account, UUID lease, int limit, int shownVersion, String id) throws IOException {
        Page page = load(account,limit);
        if (page.version() != shownVersion) return page.notice("stale");
        JsonObject active = page.active(id);
        if (active == null) return page.notice("not_active");
        page.state.getAsJsonArray("activeQuests").remove(active);
        return save(player,account,lease,UUID.randomUUID(),page,"abandoned");
    }

    // 呼び出し元はサーバーで成功が確定した採集1回ごとに一つのUUIDを割り当てる。
    Page recordGathering(UUID player, UUID account, UUID lease, int limit, UUID eventId, String gatheringId) throws IOException {
        Objects.requireNonNull(eventId);
        Page page = load(account,limit);
        boolean changed = false;
        for (var q : page.catalog.quests.values()) {
            JsonObject active = page.active(q.id());
            if (active == null || active.get("readyToTurnIn").getAsBoolean()) continue;
            boolean advanced = false;
            for (var objective : q.objectives()) {
                if (!objective.type().equals("GATHERING") || !objective.target().equalsIgnoreCase(gatheringId)) continue;
                JsonArray counters = active.getAsJsonArray("objectiveProgress");
                JsonObject value = find(counters,"objectiveId",objective.id());
                int current = value == null ? 0 : value.get("progress").getAsInt();
                if (current >= objective.amount()) continue;
                if (value == null) { value = entry("objectiveId",objective.id()); counters.add(value); }
                value.addProperty("progress",Math.max(0,current)+1);
                advanced = true;
            }
            if (advanced && achieved(q,active)) {
                active.addProperty("readyToTurnIn",true);
                if ("AUTO".equals(q.completion()) && !q.hasRewards()) finish(page,q,active);
            }
            changed |= advanced;
        }
        return changed ? save(player,account,lease,eventId,page,"progressed") : page;
    }

    public Page report(UUID player, UUID account, UUID lease, int limit, int shownVersion, String board, String npc, String id) throws IOException {
        Page page = load(account,limit);
        if (page.version() != shownVersion) return page.notice("stale");
        var q = page.catalog.quests.get(id);
        JsonObject active = page.active(id);
        if (q == null || active == null || !page.catalog.offers(npc,board,id)
                || !active.get("readyToTurnIn").getAsBoolean() || !achieved(q,active)) return page.notice("not_ready");
        String required = q.npc().isEmpty() ? QuestCatalog.text(active,"acceptedNpcId","") : q.npc();
        if (!required.isEmpty() && !required.equalsIgnoreCase(npc)) return page.notice("wrong_npc");
        if (q.hasRewards()) return page.notice("reward_pending");
        finish(page,q,active);
        return save(player,account,lease,UUID.randomUUID(),page,"completed");
    }

    public static int progress(JsonObject active, String objectiveId) {
        if (active == null) return 0;
        JsonObject value = find(active.getAsJsonArray("objectiveProgress"),"objectiveId",objectiveId);
        return value == null ? 0 : Math.max(0,value.get("progress").getAsInt());
    }
    private static boolean achieved(QuestCatalog.Quest q, JsonObject active) {
        return !q.objectives().isEmpty() && q.objectives().stream().allMatch(o -> progress(active,o.id()) >= o.amount());
    }
    private static void finish(Page page, QuestCatalog.Quest q, JsonObject active) {
        long now = System.currentTimeMillis();
        page.state.getAsJsonArray("activeQuests").remove(active);
        upsertTime(page.state.getAsJsonArray("completions"),q.id(),"completedAtEpochMillis",now);
        if (q.repeat().equals("COOLDOWN") && q.cooldown() > 0)
            upsertTime(page.state.getAsJsonArray("cooldowns"),q.id(),"cooldownUntilEpochMillis",now + q.cooldown()*1000);
    }
    private static void upsertTime(JsonArray rows, String id, String field, long time) {
        JsonObject row = find(rows,"questId",id);
        if (row == null) { row = entry("questId",id); rows.add(row); }
        row.addProperty(field,time);
    }

    private Page save(UUID owner, UUID account, UUID lease, UUID operation, Page page, String notice) throws IOException {
        JsonObject section = new JsonObject();
        section.addProperty("accountId",account.toString());
        section.addProperty("expectedVersion",page.version());
        section.addProperty("clientRevision", (long)page.version()+1);
        for (String field : new String[]{"activeQuests","completions","cooldowns"}) section.add(field,page.state.get(field));
        try {
            store.save(owner,account,lease,operation,section);
        } catch (AstralApi.SnapshotConflict conflict) {
            return load(account,page.limit).notice("stale");
        }
        page.state.addProperty("version",page.version()+1);
        return page.notice(notice);
    }
    private static JsonObject find(JsonArray values,String key,String id) {
        for (JsonElement element : values) {
            JsonObject row = element.getAsJsonObject();
            if (id.equalsIgnoreCase(row.get(key).getAsString())) return row;
        }
        return null;
    }
    private static JsonObject entry(String key,String id) { JsonObject row = new JsonObject(); row.addProperty(key,id); return row; }
}
