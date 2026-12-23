package dev.astralrecord.server.feature.inventory.persistence;

import static dev.astralrecord.server.feature.inventory.persistence.InventoryStore.*;

import com.google.gson.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** 読込済みの所有状態を作業コピー上で変更し、確定前に複数コンテナにまたがる1要求へ変換する。 */
final class InventoryStorePlan {
    private static final Slot OFFHAND = new Slot("ACCESSORY", 0);
    private static final Slot OLD_OFFHAND = new Slot("HOTBAR", 10);
    private final View view;
    private final UUID operation;
    private final Map<Slot, Entry> original = new LinkedHashMap<>(), board = new LinkedHashMap<>();
    private final Map<Slot, UUID> initialGear;

    InventoryStorePlan(View view, UUID operation) throws IOException {
        this.view = view;
        this.operation = Objects.requireNonNull(operation);
        initialGear = view.currentGear();
        for (var row : view.entries())
            if (row.slot() != null && row.slot() > 0) {
                Slot key = logical(new Slot(row.container(), row.slot()));
                original.put(key, row);
            }
        for (var gear : initialGear.entrySet()) {
            Slot position = gear.getKey();
            if (!position.gear()) continue;
            UUID id = gear.getValue();
            var mirror = atMirror(position);
            if (mirror != null && !id.equals(mirror.instanceId())) throw invalid("装備欄と保存個体が一致しません");
            Entry overlap = original.get(position);
            if (overlap != null && !id.equals(overlap.instanceId()))
                throw invalid("オフハンドに別々の個体があります");
            var entry =
                    mirror != null
                            ? mirror
                            : overlap != null
                                    ? overlap
                                    : new Entry(
                                            stable("owned/" + id),
                                            position.type(),
                                            position.index(),
                                            view.itemIds.get(id),
                                            "equipment",
                                            id,
                                            "EQUIPMENT",
                                            1,
                                            null,
                                            null);
            original.put(position, entry);
        }
        Set<UUID> owned = new HashSet<>();
        for (Entry e : original.values())
            if (e.instanceId() != null && !owned.add(e.instanceId()))
                throw invalid("同じ個体が複数の所持枠にあります");
        board.putAll(original);
    }

    void move(Slot from, Slot to) throws IOException {
        from = logical(from);
        to = logical(to);
        if (from.equals(to)) throw invalid("移動元と移動先が同じです");
        var a = board.get(from);
        var b = board.get(to);
        if (a == null) throw invalid("移動元のアイテムがありません");
        allow(a, to);
        if (to.inventory() && b != null && view.canMerge(a, b)) {
            long room = maxStack(a) - b.quantity();
            long amount = Math.min(a.quantity(), room);
            board.put(to, b.at(to, b.quantity() + amount, b.id()));
            if (amount == a.quantity()) {
                board.remove(from);
                if (from.type().equals("BAG")) compactBagSlots();
            }
            else board.put(from, a.at(from, a.quantity() - amount, a.id()));
        } else if (to.type().equals("HOTBAR") && a.quantity() > maxStack(a)) {
            if (b != null) throw invalid("スタックを分ける空き枠が必要です");
            long part = maxStack(a);
            board.put(from, a.at(from, a.quantity() - part, a.id()));
            board.put(to, a.at(to, part, stable("split/" + a.id())));
        } else if (from.inventory() && to.gear()) {
            board.remove(from);
            if (from.type().equals("BAG")) compactBagSlots();
            if (b != null) returnToBag(b);
            board.put(to, a);
        } else {
            if (b != null) {
                allow(b, from);
                if (from.type().equals("HOTBAR") && b.quantity() > maxStack(b))
                    throw invalid("交換先のスタック上限を超えます");
                board.put(from, b);
            } else board.remove(from);
            board.put(to, a);
            if (b == null && from.type().equals("BAG") && !to.type().equals("BAG")) compactBagSlots();
        }
    }

    void preset(UUID presetId) throws IOException {
        var target = view.loadouts.get(presetId);
        if (target == null) throw invalid("このキャラクターの装備セットではありません");
        if (target.preset().active()) return;
        if (!target.slots().keySet().stream().allMatch(Slot::gear))
            throw invalid("この装備セットに未対応の部位があります");
        // 先に必要な全個体と装着条件を解決する。所持していない参考プリセットは確定しない。
        var desired = new LinkedHashMap<Slot, Entry>();
        for (var pos : gearSlots()) {
            UUID id = target.slots().get(pos);
            if (id == null) continue;
            var found =
                    original.entrySet().stream()
                            .filter(e -> id.equals(e.getValue().instanceId()))
                            .findFirst()
                            .orElseThrow(() -> invalid("セットの装備個体がバッグ・手持ち・着用中にありません"));
            allow(found.getValue(), pos);
            desired.put(pos, found.getValue());
        }
        var wanted = new HashSet<UUID>();
        desired.values().forEach(e -> wanted.add(e.instanceId()));
        board.entrySet().removeIf(e -> wanted.contains(e.getValue().instanceId()));
        compactBagSlots();
        var returning = new ArrayList<Entry>();
        for (var pos : gearSlots()) {
            var old = board.remove(pos);
            if (old != null) returning.add(old);
        }
        board.putAll(desired);
        for (var old : returning) returnToBag(old);
    }

    private void returnToBag(Entry entry) throws IOException {
        int slots = view.unlockedBagSlots();
        for (int i = 1; i <= slots; i++) {
            var candidate = new Slot("BAG", i);
            if (!board.containsKey(candidate)) {
                allow(entry, candidate);
                board.put(candidate, entry);
                return;
            }
        }
        throw invalid("外す装備を戻すバッグの空きがありません");
    }

    private void compactBagSlots() {
        var positions = board.keySet().stream().filter(slot -> slot.type().equals("BAG")).toList();
        var rows = positions.stream().map(position -> {
            var entry = board.remove(position);
            return entry.at(position, entry.quantity(), entry.id());
        }).toList();
        InventoryStore.compactBag(rows).forEach(entry -> board.put(new Slot("BAG", entry.slot()), entry));
    }

    View replaceProgressionSlots(Map<Slot, Entry> replacement) throws IOException {
        for (var row : replacement.entrySet()) {
            var slot = row.getKey();
            if (slot.gear() || slot.equals(new Slot("HOTBAR", 1))) allow(row.getValue(), slot);
        }
        board.clear();
        board.putAll(replacement);
        return result();
    }

    private void allow(Entry item, Slot dest) throws IOException {
        var container = view.container(dest.mirror().type());
        if (container != null && !container.enabled()) throw invalid("移動先の所持欄が無効です");
        if (dest.type().equals("BAG")) {
            if (dest.index() < 1
                    || dest.index() > view.unlockedBagSlots() && !original.containsKey(dest))
                throw invalid("バッグの容量を超えています");
            return;
        }
        JsonObject m = view.master.apply(item.itemId());
        if (m == null) throw invalid("アイテムマスターを確認できません");
        JsonObject gear =
                m.has("equipment") && m.get("equipment").isJsonObject()
                        ? m.getAsJsonObject("equipment")
                        : null;
        if (dest.type().equals("HOTBAR") && dest.index() >= 1 && dest.index() <= 9) {
            if (gear == null
                    && Set.of("consumable", "bundle")
                            .contains(Objects.toString(item.category(), "").toLowerCase(Locale.ROOT))) return;
            if (gear != null && NexusScriptureGrant.ITEM_ID.equalsIgnoreCase(item.itemId())) return;
            if (gear != null && Set.of("WEAPON", "TOOL")
                    .contains(Objects.toString(text(gear, "slot"), ""))) {
                checkRequirements(item, gear);
                return;
            }
            throw invalid("このアイテムはホットバーに割り当てられません");
        }
        if (!dest.gear() || gear == null || item.instanceId() == null || item.quantity() != 1)
            throw invalid("装備個体を選んでください");
        String slot = text(gear, "slot");
        boolean compatible = dest.type().equals(slot);
        if (dest.type().equals("ACCESSORY")) {
            if (dest.index() == 0) compatible = "SUBWEAPON".equals(slot) || "OFF_HAND".equals(slot);
            else {
                String tag =
                        switch (dest.index()) {
                            case 1 -> "AMULET";
                            case 2, 3 -> "TALISMAN";
                            case 4, 5, 6 -> "CHARM";
                            case 7 -> "CORE";
                            case 8, 9 -> "RELIC";
                            default -> "";
                        };
                compatible = "ACCESSORY".equals(slot) && tag.equalsIgnoreCase(text(gear, "tag"));
            }
        }
        if (!compatible) throw invalid("装備部位またはアクセサリの種類が一致しません");
        checkRequirements(item, gear);
    }

    private void checkRequirements(Entry item, JsonObject gear) throws IOException {
        if (item.instanceId() == null || !"EQUIPMENT".equals(item.instanceType()))
            throw invalid("装備個体が確認できません");
        var denial = view.equipmentDenial(gear);
        if (denial != null) throw new InvalidMove(denial);
    }

    private long maxStack(Entry e) throws IOException {
        if (e.instanceId() != null) return 1;
        var m = view.master.apply(e.itemId());
        if (m == null) throw invalid("アイテムマスターを確認できません");
        var count = m.get("maxStack");
        return count == null || count.isJsonNull() ? 1 : Math.max(1, count.getAsLong());
    }

    JsonObject payload() throws IOException {
        return InventoryStoreSnapshot.payload(view, result());
    }

    View result() throws IOException {
        var changed = new LinkedHashSet<>(original.keySet());
        changed.addAll(board.keySet());
        changed.removeIf(s -> Objects.equals(original.get(s), board.get(s)));
        if (changed.isEmpty()) return view;
        var cs = new LinkedHashMap<>(view.containers);
        var rows = new HashMap<String, Map<UUID, Entry>>();
        var metadata = new HashMap<String, String>();
        cs.forEach(
                (k, c) -> {
                    var map = new LinkedHashMap<UUID, Entry>();
                    c.rows().forEach(e -> map.put(e.id(), e));
                    rows.put(k, map);
                });
        var finalGear = new LinkedHashMap<>(initialGear);
        boolean changedGear = false;
        for (Slot pos : changed) {
            var before = original.get(pos);
            if (pos.gear()) {
                changedGear = true;
                var mirror = pos.mirror();
                Entry legacy = atMirror(pos);
                if (legacy != null) {
                    if (before == null || !Objects.equals(before.instanceId(), legacy.instanceId()))
                        throw invalid("旧装備欄に別の個体があります");
                    rows.get(mirror.type()).remove(legacy.id());
                }
                if (pos.equals(OFFHAND)) removeOldOffhand(rows);
                Container c = cs.get(mirror.type());
                if (c != null && c.metadata() != null) {
                    String previous = metadata.getOrDefault(c.type(), c.metadata());
                    String updated =
                            InventoryStorePaperMetadata.remove(
                                    previous,
                                    mirror.index(),
                                    before == null ? null : before.instanceId());
                    if (!Objects.equals(updated, previous)) metadata.put(c.type(), updated);
                }
                if (board.containsKey(pos)) finalGear.put(pos, board.get(pos).instanceId());
                else finalGear.remove(pos);
            } else if (before != null) rows.get(pos.type()).remove(before.id());
        }
        for (Slot pos : changed) {
            Entry item = board.get(pos);
            if (item == null) continue;
            Slot physical = pos.mirror();
            if (!cs.containsKey(physical.type())) {
                int cap =
                        switch (physical.type()) {
                            case "HOTBAR", "ACCESSORY_SLOT" -> 10;
                            case "EQUIP_SLOT" -> 7;
                            default -> view.unlockedBagSlots();
                        };
                cs.put(
                        physical.type(),
                        new Container(
                                stable("container/" + physical.type()),
                                physical.type(),
                                physical.type().equals("BAG") ? null : cap,
                                null,
                                null,
                                List.of()));
                rows.put(physical.type(), new LinkedHashMap<>());
            }
            rows.get(physical.type()).put(item.id(), item.at(physical, item.quantity(), item.id()));
        }
        cs.replaceAll((type, c) -> new Container(c.id(), type, c.capacity(),
                metadata.getOrDefault(type, c.metadata()), c.version(),
                List.copyOf(rows.get(type).values()), c.enabled()));
        var loadouts = new LinkedHashMap<>(view.loadouts);
        if (changedGear) {
            var current = view.active;
            if (current == null) {
                if (!view.loadouts.isEmpty()) throw invalid("アクティブな装備セットが選択されていません");
                current = new Loadout(new Preset(stable("loadout"), "標準", true), null, Map.of());
            }
            loadouts.put(current.preset().id(), new Loadout(current.preset(), current.version(), Map.copyOf(finalGear)));
        }
        return view.withState(cs, loadouts, view.discardedEquipment, view.discardedPets);
    }

    private void removeOldOffhand(Map<String, Map<UUID, Entry>> rows) {
        var c = view.containers.get("HOTBAR");
        if (c != null)
            for (Entry row : c.rows())
                if (Objects.equals(row.slot(), 10)) rows.get("HOTBAR").remove(row.id());
    }

    private Entry atMirror(Slot gear) {
        var p = gear.mirror();
        var c = view.containers.get(p.type());
        if (c == null) return null;
        return c.rows().stream()
                .filter(e -> Objects.equals(e.slot(), p.index()))
                .findFirst()
                .orElse(null);
    }

    private UUID stable(String seed) {
        return UUID.nameUUIDFromBytes((operation + "/" + seed).getBytes(StandardCharsets.UTF_8));
    }

    private static Slot logical(Slot s) {
        return OLD_OFFHAND.equals(s) ? OFFHAND : s;
    }

    private static IOException invalid(String s) {
        return new InventoryStore.InvalidMove(s);
    }
}
