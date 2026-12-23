package dev.astralrecord.server.feature.quest.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

public final class QuestService {
    interface Store {
        JsonObject load(UUID account) throws IOException;
        void save(UUID player, UUID account, UUID lease, UUID operation, JsonObject questState) throws IOException;

        default boolean wasSaved(UUID account, UUID operation) throws IOException { return false; }
    }

    @FunctionalInterface
    public interface RewardCommit {
        void save(UUID operation, JsonObject questState, QuestCatalog.Quest quest) throws IOException;
    }

    public static final class RewardUnavailable extends IOException {
        private final String notice;

        public RewardUnavailable(String notice) {
            super(notice);
            this.notice = notice;
        }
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
        public boolean tracksKill(String target, int level, long defeatedAt) {
            return tracksObjective("KILL_MOB", target, level, defeatedAt);
        }

        public boolean tracksGathering(String target, long occurredAt) {
            return tracksObjective("GATHERING", target, null, occurredAt);
        }

        private boolean tracksObjective(String type, String target, Integer level, long defeatedAt) {
            return catalog.quests.values().stream().anyMatch(quest -> {
                var active = active(quest.id());
                return active != null && !active.get("readyToTurnIn").getAsBoolean()
                        && acceptedBy(active, defeatedAt) && quest.objectives().stream().anyMatch(objective ->
                                matches(objective, type, target, level)
                                        && progress(active, objective.id()) < objective.amount());
            });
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

            public boolean wasSaved(UUID account, UUID operation) throws IOException {
                var ack = api.findInventorySnapshot(account, operation);
                return ack != null && ack.get("questState") instanceof JsonObject;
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
        return recordGathering(player, account, lease, limit, eventId, gatheringId, System.currentTimeMillis());
    }

    public Page recordGathering(UUID player, UUID account, UUID lease, int limit, UUID eventId, String gatheringId,
                                long occurredAt) throws IOException {
        return recordObjective(player, account, lease, limit, eventId, "GATHERING", gatheringId, null, occurredAt);
    }

    public Page recordKill(UUID player, UUID account, UUID lease, int limit, UUID eventId, String mobId, int level,
                           long defeatedAt) throws IOException {
        return recordObjective(player, account, lease, limit, eventId, "KILL_MOB", mobId, level, defeatedAt);
    }

    private Page recordObjective(UUID player, UUID account, UUID lease, int limit, UUID eventId,
                                 String type, String target, Integer level, long occurredAt) throws IOException {
        Objects.requireNonNull(eventId);
        Page page = load(account,limit);
        if (!page.tracksObjective(type, target, level, occurredAt) || store.wasSaved(account, eventId)) return page;
        return advanceObjective(page, type, target, level, occurredAt)
                ? save(player, account, lease, eventId, page, "progressed") : page;
    }

    /** Prepares quest changes for the same transaction as gathering rewards without saving them separately. */
    public JsonObject prepareGatheringSnapshot(UUID account, int limit, UUID operation, String gatheringId,
                                               long occurredAt) throws IOException {
        Objects.requireNonNull(operation);
        var page = load(account, limit);
        if (!page.tracksObjective("GATHERING", gatheringId, null, occurredAt)
                || store.wasSaved(account, operation)) return null;
        return advanceObjective(page, "GATHERING", gatheringId, null, occurredAt) ? snapshot(account, page) : null;
    }

    private static boolean advanceObjective(Page page, String type, String target, Integer level, long occurredAt) {
        boolean changed = false;
        for (var q : page.catalog.quests.values()) {
            JsonObject active = page.active(q.id());
            if (active == null || active.get("readyToTurnIn").getAsBoolean() || !acceptedBy(active, occurredAt))
                continue;
            boolean advanced = false;
            for (var objective : q.objectives()) {
                if (!matches(objective, type, target, level)) continue;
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
        return changed;
    }

    private static boolean acceptedBy(JsonObject active, long occurredAt) {
        var acceptedAt = active.get("acceptedAtEpochMillis");
        return acceptedAt == null || acceptedAt.isJsonNull() || acceptedAt.getAsLong() <= occurredAt;
    }

    private static boolean matches(QuestCatalog.Objective objective, String type, String target, Integer level) {
        return objective.type().equals(type) && objective.target().equalsIgnoreCase(target)
                && (objective.level() == null || objective.level().equals(level));
    }

    public Page report(UUID player, UUID account, UUID lease, int limit, int shownVersion, String board, String npc, String id) throws IOException {
        return report(player, account, lease, limit, shownVersion, board, npc, id, null);
    }

    public Page report(UUID player, UUID account, UUID lease, int limit, int shownVersion, String board, String npc,
                       String id, RewardCommit rewards) throws IOException {
        Page page = load(account,limit);
        if (page.version() != shownVersion) return page.notice("stale");
        var q = page.catalog.quests.get(id);
        JsonObject active = page.active(id);
        if (q == null || active == null || !page.catalog.offers(npc,board,id)
                || !active.get("readyToTurnIn").getAsBoolean() || !achieved(q,active)) return page.notice("not_ready");
        String required = q.npc().isEmpty() ? QuestCatalog.text(active,"acceptedNpcId","") : q.npc();
        if (!required.isEmpty() && !required.equalsIgnoreCase(npc)) return page.notice("wrong_npc");
        UUID operation = UUID.randomUUID();
        if (!q.hasRewards()) {
            finish(page,q,active);
            return save(player,account,lease,operation,page,"completed");
        }
        if (rewards == null) return page.notice("reward_pending");

        var completed = new Page(page.catalog(), page.state().deepCopy(), page.limit(), null);
        finish(completed, q, completed.active(id));
        try {
            rewards.save(operation, snapshot(account, completed), q);
        } catch (RewardUnavailable unavailable) {
            return page.notice(unavailable.notice);
        } catch (AstralApi.SnapshotConflict conflict) {
            return load(account, limit).notice("stale");
        }
        return saved(completed, "completed");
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

    private static JsonObject snapshot(UUID account, Page page) {
        JsonObject section = new JsonObject();
        section.addProperty("accountId",account.toString());
        section.addProperty("expectedVersion",page.version());
        section.addProperty("clientRevision", (long)page.version()+1);
        for (String field : new String[]{"activeQuests","completions","cooldowns"}) section.add(field,page.state.get(field));
        return section;
    }

    private Page save(UUID owner, UUID account, UUID lease, UUID operation, Page page, String notice) throws IOException {
        try {
            store.save(owner,account,lease,operation,snapshot(account, page));
        } catch (AstralApi.SnapshotConflict conflict) {
            return load(account,page.limit).notice("stale");
        }
        return saved(page, notice);
    }

    private static Page saved(Page page, String notice) {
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
