package dev.astralrecord.dev2.feature.inventory.persistence;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.util.*;
import java.util.function.Function;

/** 外部の表示アイテムを受け取らず、本人の確定済みDB行だけを移動する。 */
public final class InventoryStore {
    /** 保存要求を送信する前に確定した拒否。再照会・操作変更ができる。 */
    public static final class InvalidMove extends IOException {
        public InvalidMove(String message) {
            super(message);
        }

        InvalidMove(String message, Throwable cause) {
            super(message, cause);
        }
    }

    static final Set<String> INVENTORIES = Set.of("BAG", "HOTBAR", "EQUIP_SLOT", "ACCESSORY_SLOT");
    private final AstralApi api;

    public InventoryStore(AstralApi api) {
        this.api = Objects.requireNonNull(api);
    }

    public record Slot(String type, int index) {
        public Slot {
            Objects.requireNonNull(type);
        }

        boolean inventory() {
            return type.equals("BAG") || type.equals("HOTBAR");
        }

        boolean gear() {
            return switch (type) {
                case "HEAD", "CHEST", "LEGS", "FEET", "SKILLBOOK" -> index == 0;
                case "ACCESSORY" -> index >= 0 && index <= 9;
                default -> false;
            };
        }

        Slot mirror() {
            return switch (type) {
                case "ACCESSORY" -> new Slot("ACCESSORY_SLOT", index + 1);
                case "HEAD" -> new Slot("EQUIP_SLOT", 2);
                case "CHEST" -> new Slot("EQUIP_SLOT", 3);
                case "LEGS" -> new Slot("EQUIP_SLOT", 4);
                case "FEET" -> new Slot("EQUIP_SLOT", 5);
                case "SKILLBOOK" -> new Slot("EQUIP_SLOT", 6);
                default -> this;
            };
        }
    }

    public record Entry(
            UUID id,
            String container,
            Integer slot,
            String itemId,
            String category,
            UUID instanceId,
            String instanceType,
            long quantity,
            String metadata,
            String updatedAt) {
        Entry at(Slot position, long amount, UUID row) {
            return new Entry(
                    row,
                    position.type(),
                    position.index(),
                    itemId,
                    category,
                    instanceId,
                    instanceType,
                    amount,
                    metadata,
                    row.equals(id) ? updatedAt : null);
        }
    }

    public record Equipped(Slot slot, String itemId, UUID instanceId) {}

    public record Preset(UUID id, String name, boolean active) {}

    record Container(
            UUID id,
            String type,
            Integer capacity,
            String metadata,
            String version,
            List<Entry> rows) {}

    record Loadout(Preset preset, String version, Map<Slot, UUID> slots) {}

    public static final class View {
        final UUID player, account;
        final int level, classLevel;
        final String classId;
        final Function<String, JsonObject> master;
        final Map<String, Container> containers;
        final Map<UUID, Loadout> loadouts;
        final Map<UUID, String> itemIds;
        final Loadout active;
        final int normalCapacity;
        private final int bagCapacity;

        View(
                UUID player,
                UUID account,
                int level,
                int classLevel,
                String classId,
                Function<String, JsonObject> master,
                Map<String, Container> containers,
                Map<UUID, Loadout> loadouts,
                Map<UUID, String> itemIds,
                int normalCapacity)
                throws IOException {
            this.player = player;
            this.account = account;
            this.level = level;
            this.classLevel = classLevel;
            this.classId = classId;
            this.master = master;
            this.containers = Map.copyOf(containers);
            this.loadouts = Map.copyOf(loadouts);
            this.itemIds = Map.copyOf(itemIds);
            this.normalCapacity = normalCapacity;
            var current = loadouts.values().stream().filter(l -> l.preset.active()).toList();
            if (current.size() > 1) throw new IOException("装備プリセットの選択が重複しています");
            active = current.isEmpty() ? null : current.getFirst();
            var bag = containers.get("BAG");
            int maxSlot =
                    bag == null
                            ? 0
                            : bag.rows.stream()
                                    .map(Entry::slot)
                                    .filter(Objects::nonNull)
                                    .max(Integer::compare)
                                    .orElse(0);
            this.bagCapacity = Math.max(normalCapacity, maxSlot);
        }

        public int unlockedBagSlots() { return normalCapacity; }

        public Entry equippedPet() {
            var equipment = containers.get("EQUIP_SLOT");
            if (equipment == null) return null;
            return equipment.rows().stream()
                    .filter(e -> Integer.valueOf(7).equals(e.slot()) && "PET".equals(e.instanceType()))
                    .findFirst().orElse(null);
        }

        public boolean canUseEquipment(JsonObject gear) { return equipmentDenial(gear) == null; }

        String equipmentDenial(JsonObject gear) {
            if (gear.has("requiredLevel") && level < gear.get("requiredLevel").getAsInt())
                return "装備に必要なレベルが不足しています";
            var classes = gear.getAsJsonArray("requiredClasses");
            if (classes != null && !classes.isEmpty() && classes.asList().stream()
                    .map(v -> v.getAsJsonObject())
                    .noneMatch(c -> classId.equalsIgnoreCase(text(c, "classId")) && classLevel >= c.get("level").getAsInt()))
                return "現在の職業または職業レベルが装備条件を満たしていません";
            var statuses = gear.getAsJsonArray("requiredStatuses");
            // Paperは装備自身を除いた能力値を使う。全補正を確認できない条件は受け付けない。
            return statuses == null || statuses.isEmpty() ? null : "この装備の必要能力値を確認できません";
        }

        public int bagCapacity() {
            return bagCapacity;
        }

        public List<Entry> entries() {
            return containers.values().stream()
                    .filter(i -> i.type.equals("BAG") || i.type.equals("HOTBAR"))
                    .flatMap(i -> i.rows.stream())
                    .sorted(
                            Comparator.comparing(Entry::container)
                                    .thenComparing(
                                            Entry::slot, Comparator.nullsLast(Integer::compare)))
                    .toList();
        }

        Map<Slot, UUID> currentGear() throws IOException {
            if (active != null && !active.slots.isEmpty()) return active.slots;
            var fallback = new HashMap<Slot, UUID>();
            for (Slot gear : gearSlots()) {
                var mirror = gear.mirror();
                var c = containers.get(mirror.type());
                if (c == null) continue;
                for (Entry e : c.rows)
                    if (Objects.equals(e.slot, mirror.index())
                            && e.instanceId != null
                            && "EQUIPMENT".equals(e.instanceType)) {
                        if (fallback.put(gear, e.instanceId) != null)
                            throw new IOException("旧装備欄の個体が重複しています");
                    }
            }
            return fallback;
        }

        public List<Equipped> equipped() {
            try {
                return currentGear().entrySet().stream()
                        .map(e -> new Equipped(e.getKey(), itemIds.get(e.getValue()), e.getValue()))
                        .toList();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }

        public List<Preset> presets() {
            return loadouts.values().stream()
                    .map(Loadout::preset)
                    .sorted(Comparator.comparing(Preset::name))
                    .toList();
        }

        public boolean canMerge(Entry source, Entry target) {
            if (source == null
                    || target == null
                    || source.id.equals(target.id)
                    || source.instanceId != null
                    || target.instanceId != null
                    || !Objects.equals(source.itemId, target.itemId)
                    || !Objects.equals(source.category, target.category)
                    || !Objects.equals(source.metadata, target.metadata)) return false;
            JsonObject item = master.apply(source.itemId);
            return item != null && target.quantity < item.get("maxStack").getAsLong();
        }
    }

    static List<Slot> gearSlots() {
        var slots = new ArrayList<Slot>();
        for (var type : List.of("HEAD", "CHEST", "LEGS", "FEET", "SKILLBOOK"))
            slots.add(new Slot(type, 0));
        for (int i = 0; i < 10; i++) slots.add(new Slot("ACCESSORY", i));
        return slots;
    }

    public View load(UUID player, UUID account, MasterData.Snapshot masters) throws IOException {
        JsonObject a = api.inventoryAccount(player, account);
        int level = a.get("level").getAsInt(), classLevel = a.get("classLevel").getAsInt();
        String classId = text(a, "classId");
        var ids = new HashMap<UUID, String>();
        var cs = new HashMap<String, Container>();
        var loadouts = new LinkedHashMap<UUID, Loadout>();
        for (var raw : api.inventoryGet("Inventory?account_id=" + account).getAsJsonArray()) {
            var i = raw.getAsJsonObject();
            owned(i, account);
            String type = text(i, "inventoryType");
            if (!INVENTORIES.contains(type)
                    || !"GAME".equals(text(i, "inventoryProfile"))
                    || i.get("isDeleted").getAsBoolean()
                    || !i.get("isEnabled").getAsBoolean()) continue;
            UUID inventory = uuid(i, "inventoryId");
            var rows = new ArrayList<Entry>();
            var seen = new HashSet<Integer>();
            for (var rawEntry :
                    api.inventoryGet("Inventory/" + inventory + "/entries").getAsJsonArray()) {
                var e = rawEntry.getAsJsonObject();
                if (!inventory.equals(uuid(e, "inventoryId")))
                    throw new IOException("所持枠の所有者が一致しません");
                if (e.get("isDeleted").getAsBoolean()) continue;
                Integer slot = integer(e, "slotIndex");
                String iid = text(e, "itemId"), instanceType = text(e, "instanceType");
                UUID instance = uuid(e, "instanceId");
                if (instance != null && "EQUIPMENT".equals(instanceType) && iid == null)
                    iid = readInstance(account, instance);
                if (instance != null && "EQUIPMENT".equals(instanceType)) ids.put(instance, iid);
                if (slot != null && !seen.add(slot)) throw new IOException("同じ所持枠に複数の行があります");
                if (uuid(e, "inventoryEntryId") == null
                        || text(e, "updatedAt") == null
                        || e.get("quantity").getAsLong() < 1)
                    throw new IOException("所持行の識別子・版または数量が不正です");
                rows.add(
                        new Entry(
                                uuid(e, "inventoryEntryId"),
                                type,
                                slot,
                                iid,
                                text(e, "itemCategory"),
                                instance,
                                instanceType,
                                e.get("quantity").getAsLong(),
                                text(e, "metadataJson"),
                                text(e, "updatedAt")));
            }
            if (inventory == null || text(i, "updatedAt") == null)
                throw new IOException("所持欄の識別子または版がありません");
            if (cs.put(
                            type,
                            new Container(
                                    inventory,
                                    type,
                                    integer(i, "slotCapacity"),
                                    text(i, "metadataJson"),
                                    text(i, "updatedAt"),
                                    List.copyOf(rows)))
                    != null) throw new IOException("同じ種類の所持欄が複数あります");
        }
        for (var row :
                api.inventoryGet(
                                "equipment/loadouts?account_id="
                                        + account
                                        + "&loadout_profile=GAME")
                        .getAsJsonArray()) {
            var l = row.getAsJsonObject();
            owned(l, account);
            if (l.get("isDeleted").getAsBoolean() || !"GAME".equals(text(l, "loadoutProfile")))
                continue;
            UUID id = uuid(l, "equipmentLoadoutId");
            if (id == null || text(l, "updatedAt") == null)
                throw new IOException("装備セットの識別子または版がありません");
            var slots = new HashMap<Slot, UUID>();
            var occupied = new HashSet<UUID>();
            for (var raw : l.getAsJsonArray("slots")) {
                var s = raw.getAsJsonObject();
                if (s.get("isDeleted").getAsBoolean()) continue;
                if (!id.equals(uuid(s, "equipmentLoadoutId")))
                    throw new IOException("装備プリセットの所有者が一致しません");
                var slot = new Slot(text(s, "slotType"), s.get("slotIndex").getAsInt());
                UUID instance = uuid(s, "equipmentInstanceId");
                if (slots.put(slot, instance) != null || !occupied.add(instance))
                    throw new IOException("装備プリセットに重複があります");
                if (!ids.containsKey(instance)) ids.put(instance, readInstance(account, instance));
            }
            loadouts.put(
                    id,
                    new Loadout(
                            new Preset(
                                    id, text(l, "loadoutName"), l.get("isActive").getAsBoolean()),
                            text(l, "updatedAt"),
                            Map.copyOf(slots)));
        }
        var view =
                new View(
                        player,
                        account,
                        level,
                        classLevel,
                        classId,
                        masters::item,
                        cs,
                        loadouts,
                        ids,
                        bagSlots(level, classLevel, masters.characterClass(classId)));
        view.currentGear();
        return view;
    }

    static int bagSlots(int level, int classLevel, JsonObject cls) {
        double capacity = 36 + Math.max(0, level) / 5;

        if (cls != null)
            for (var key : List.of("baseStats", "growthPerLevel"))
                for (var raw : cls.getAsJsonArray(key)) {
                    var stat = raw.getAsJsonObject();
                    if ("INVENTORY_SLOTS".equals(text(stat, "status")))
                        capacity +=
                                stat.get("value").getAsDouble()
                                        * (key.equals("baseStats")
                                                ? 1
                                                : Math.max(0, classLevel - 1));
                }
        return Math.max(1, (int) Math.floor(capacity));
    }

    public void move(View view, Slot from, Slot to, UUID lease, UUID operationId)
            throws IOException {
        var plan = new InventoryStorePlan(view, operationId);
        plan.move(from, to);
        commit(view, lease, operationId, plan);
    }

    public void applyPreset(View view, UUID presetId, UUID lease, UUID operationId)
            throws IOException {
        Loadout target = view.loadouts.get(presetId);
        if (target == null) throw new InvalidMove("このキャラクターの装備セットではありません");
        JsonObject actual;
        try {
            actual = api.inventoryGet("equipment/loadouts/" + presetId).getAsJsonObject();
            owned(actual, view.account);
        } catch (IOException | RuntimeException failure) {
            throw new InvalidMove("装備セットを再確認できませんでした", failure);
        }
        if (!presetId.equals(uuid(actual, "equipmentLoadoutId"))
                || actual.get("isDeleted").getAsBoolean()
                || !target.version().equals(text(actual, "updatedAt")))
            throw new AstralApi.SnapshotConflict("装備セットが更新されました。もう一度選択してください");
        var plan = new InventoryStorePlan(view, operationId);
        plan.preset(presetId);
        commit(view, lease, operationId, plan);
    }

    private void commit(View view, UUID lease, UUID operation, InventoryStorePlan plan)
            throws IOException {
        JsonObject body;
        try {
            body = plan.payload();
        } catch (InvalidMove rejected) {
            throw rejected;
        } catch (IOException | RuntimeException failure) {
            throw new InvalidMove("保存前の所持品データ確認に失敗しました", failure);
        }
        if (body.isEmpty()) return;
        var ack = api.saveInventorySnapshot(view.player, view.account, lease, operation, body);
        for (var pair :
                Map.of("inventories", "inventoryId", "loadouts", "equipmentLoadoutId").entrySet()) {
            if (!body.has(pair.getKey())) continue;
            var actual = new HashSet<String>();
            if (!ack.has(pair.getKey())) throw new IOException("持物または装備の保存結果がありません");
            for (var r : ack.getAsJsonArray(pair.getKey()))
                actual.add(text(r.getAsJsonObject(), pair.getValue()));
            for (var s : body.getAsJsonArray(pair.getKey()))
                if (!actual.contains(text(s.getAsJsonObject(), pair.getValue())))
                    throw new IOException("持物または装備の保存対象が応答と一致しません");
        }
        if (body.has("inventories")) {
            var expected = new HashSet<String>();
            var remain = new HashSet<String>();
            for (var i : body.getAsJsonArray("inventories")) {
                for (var e : i.getAsJsonObject().getAsJsonArray("expectedEntries"))
                    expected.add(text(e.getAsJsonObject(), "inventoryEntryId"));
                for (var e : i.getAsJsonObject().getAsJsonArray("entries"))
                    remain.add(text(e.getAsJsonObject(), "inventoryEntryId"));
            }
            expected.addAll(remain);
            var recognized = new HashSet<String>();
            if (!ack.has("entries")) throw new IOException("所持行の確定応答がありません");
            for (var r : ack.getAsJsonArray("entries")) {
                var row = r.getAsJsonObject();
                String id = text(row, "inventoryEntryId");
                if (expected.contains(id)
                        && row.has("updatedAt")
                        && row.get("isDeleted").getAsBoolean() != remain.contains(id))
                    recognized.add(id);
            }
            if (!recognized.equals(expected)) throw new IOException("所持行の確定応答が一致しません");
        }
    }

    private String readInstance(UUID account, UUID id) throws IOException {
        var i = api.inventoryGet("equipment/instances/" + id).getAsJsonObject();
        owned(i, account);
        if (!id.equals(uuid(i, "equipmentInstanceId"))) throw new IOException("装備個体IDが一致しません");
        return text(i, "itemId");
    }

    private static void owned(JsonObject o, UUID account) throws IOException {
        if (!account.equals(uuid(o, "accountId"))) throw new IOException("キャラクターの所有者が一致しません");
    }

    static String text(JsonObject o, String k) {
        var f = o.get(k);
        return f == null || f.isJsonNull() ? null : f.getAsString();
    }

    static UUID uuid(JsonObject o, String k) {
        var v = text(o, k);
        return v == null ? null : UUID.fromString(v);
    }

    static Integer integer(JsonObject o, String k) {
        var v = o.get(k);
        return v == null || v.isJsonNull() ? null : v.getAsInt();
    }
}
