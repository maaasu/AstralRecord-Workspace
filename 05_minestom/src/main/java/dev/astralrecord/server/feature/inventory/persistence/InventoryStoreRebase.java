package dev.astralrecord.server.feature.inventory.persistence;

import static dev.astralrecord.server.feature.inventory.persistence.InventoryStore.*;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.util.*;
import java.util.function.BiPredicate;

/** 版競合後に、DBとセッションの変更が同じ行や枠を使わない場合だけ合流する。 */
final class InventoryStoreRebase {
    private InventoryStoreRebase() {}

    record Rebased(View baseline, View contents) {}

    static Rebased merge(View baseline, View local, View latest) throws IOException {
        if (!baseline.account.equals(latest.account) || !baseline.account.equals(local.account)
                || !baseline.player.equals(latest.player) || !baseline.player.equals(local.player)
                || baseline.level != latest.level || baseline.classLevel != latest.classLevel
                || !baseline.classId.equals(latest.classId) || baseline.normalCapacity != latest.normalCapacity)
            throw conflict();

        var baselineRows = rows(baseline);
        var localRows = rows(local);
        var latestRows = rows(latest);
        var byContainer = new HashMap<String, List<Entry>>();
        var possessions = new HashMap<UUID, Entry>();
        for (UUID id : keys(baselineRows, localRows, latestRows)) {
            var original = baselineRows.get(id);
            var saved = latestRows.get(id);
            var row = select(original, localRows.get(id), saved, Entry::sameContents);
            if (row == null) continue;
            if (row.instanceId() != null) {
                var previous = possessions.putIfAbsent(row.instanceId(), row);
                if (previous != null && !offhandMirror(previous, row) && !offhandMirror(row, previous)) throw conflict();
            }
            byContainer.computeIfAbsent(row.container(), ignored -> new ArrayList<>())
                    .add(row.withVersion(saved == null ? null : saved.updatedAt()));
        }

        var containers = new HashMap<String, Container>();
        for (String type : keys(baseline.containers, local.containers, latest.containers)) {
            var saved = latest.container(type);
            var holder = select(baseline.container(type), local.container(type), saved, InventoryStoreRebase::sameParent);
            var contained = byContainer.remove(type);
            if (contained != null && (holder == null || !holder.enabled())) throw conflict();
            if (holder == null) continue;
            var ordered = new ArrayList<>(contained == null ? List.<Entry>of() : contained);
            ordered.sort(Comparator.comparing(Entry::slot, Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(Entry::id));
            var used = new HashSet<Integer>();
            for (var row : ordered)
                if (row.slot() != null && !used.add(row.slot())) throw conflict();
            containers.put(type, new Container(holder.id(), type, holder.capacity(), holder.metadata(),
                    saved == null ? null : saved.version(), ordered, holder.enabled()));
        }
        if (!byContainer.isEmpty()) throw conflict();
        if (size(local.container("STORAGE")) > size(baseline.container("STORAGE"))
                && (size(latest.container("STORAGE")) > size(baseline.container("STORAGE"))
                || !sameContainer(baseline.container("CURRENCY"), latest.container("CURRENCY"))))
            throw conflict();

        var loadouts = new HashMap<UUID, Loadout>();
        for (UUID id : keys(baseline.loadouts, local.loadouts, latest.loadouts)) {
            var saved = latest.loadouts.get(id);
            var loadout = select(baseline.loadouts.get(id), local.loadouts.get(id), saved,
                    InventoryStoreRebase::sameLoadout);
            if (loadout != null)
                loadouts.put(id, new Loadout(loadout.preset(), saved == null ? null : saved.version(), loadout.slots()));
        }
        for (UUID id : local.discardedEquipment) {
            if (baseline.discardedEquipment.contains(id)) continue;
            if (possessions.containsKey(id) || loadouts.values().stream().anyMatch(
                    loadout -> loadout.preset().active() && loadout.slots().containsValue(id))) throw conflict();
        }
        for (UUID id : local.discardedPets)
            if (!baseline.discardedPets.contains(id) && possessions.containsKey(id)) throw conflict();
        for (UUID id : local.discardedStellaItems)
            if (!baseline.discardedStellaItems.contains(id) && possessions.containsKey(id)) throw conflict();

        var baselineStellaIds = new HashSet<UUID>();
        for (var row : baselineRows.values()) {
            if (row.instanceId() != null && "STELLA_ITEM".equalsIgnoreCase(row.instanceType()))
                baselineStellaIds.add(row.instanceId());
        }
        var latestStellaIds = new HashSet<UUID>();
        for (var row : latestRows.values()) {
            if (row.instanceId() != null && "STELLA_ITEM".equalsIgnoreCase(row.instanceType()))
                latestStellaIds.add(row.instanceId());
        }
        var newStella = new HashMap<UUID, JsonObject>();
        for (var pair : local.newStellaItems.entrySet()) {
            UUID id = pair.getKey();
            if (baseline.newStellaItems.containsKey(id) || baselineStellaIds.contains(id)
                    || latestStellaIds.contains(id) || local.discardedStellaItems.contains(id)) continue;
            if (!possessions.containsKey(id)) throw conflict();
            newStella.put(id, pair.getValue().deepCopy());
        }

        var instances = new HashMap<UUID, JsonObject>();
        for (UUID id : keys(baseline.equipmentInstances, local.equipmentInstances, latest.equipmentInstances)) {
            var original = baseline.equipmentInstances.get(id);
            var saved = latest.equipmentInstances.get(id);
            var equipment = select(original, local.equipmentInstances.get(id), saved, InventoryStoreRebase::sameEquipment);
            if (local.discardedEquipment.contains(id) && !baseline.discardedEquipment.contains(id)
                    && !sameEquipment(original, saved)) throw conflict();
            if (equipment != null) {
                if (saved == null) {
                    if (!local.discardedEquipment.contains(id)) {
                        if (!possessions.containsKey(id)) throw conflict();
                        instances.put(id, equipment);
                    }
                    continue;
                }
                var versioned = equipment.deepCopy();
                var version = saved.get("updatedAt");
                if (version != null) versioned.add("updatedAt", version.deepCopy());
                instances.put(id, versioned);
            }
        }

        var confirmed = latest.withState(latest.containers, latest.loadouts,
                baseline.discardedEquipment, baseline.discardedPets, baseline.discardedStellaItems);
        var merged = latest.withState(containers, loadouts, local.discardedEquipment, local.discardedPets,
                        local.discardedStellaItems)
                .withInstances(instances)
                .withNewStellaItems(newStella);
        // 正規の配置検査も通し、別の枠へ同じ装備個体が移った結果を受け入れない。
        new InventoryStorePlan(merged, UUID.randomUUID());
        if (!sameContainer(baseline.container("BAG"), local.container("BAG")))
            merged = InventoryStore.normalizeBag(merged);
        return new Rebased(confirmed, merged);
    }

    private static <K> Set<K> keys(Map<K, ?> baseline, Map<K, ?> local, Map<K, ?> latest) {
        var all = new HashSet<>(baseline.keySet());
        all.addAll(local.keySet());
        all.addAll(latest.keySet());
        return all;
    }

    private static Map<UUID, Entry> rows(View view) throws IOException {
        var rows = new HashMap<UUID, Entry>();
        for (var container : view.containers.values())
            for (var row : container.rows())
                if (rows.put(row.id(), row) != null) throw conflict();
        return rows;
    }

    private static <T> T select(T original, T local, T latest, BiPredicate<T, T> same) throws IOException {
        if (same.test(original, local)) return latest;
        // 例えば別々の操作で同じ行から1個ずつ引いた場合、結果の数量が同じでも合流できない。
        if (!same.test(original, latest)) throw conflict();
        return local;
    }

    private static boolean sameParent(Container left, Container right) {
        return left == right || left != null && right != null && left.id().equals(right.id())
                && left.type().equals(right.type()) && left.enabled() == right.enabled()
                && Objects.equals(left.capacity(), right.capacity()) && Objects.equals(left.metadata(), right.metadata());
    }

    private static int size(Container parent) { return parent == null ? 0 : parent.rows().size(); }

    private static boolean offhandMirror(Entry hotbar, Entry accessory) {
        return hotbar.container().equals("HOTBAR") && Integer.valueOf(10).equals(hotbar.slot())
                && accessory.container().equals("ACCESSORY_SLOT") && Integer.valueOf(1).equals(accessory.slot());
    }

    private static boolean sameContainer(Container left, Container right) {
        if (!sameParent(left, right)) return false;
        if (left == null) return true;
        if (size(left) != size(right)) return false;
        var rows = new HashMap<UUID, Entry>();
        for (var row : left.rows()) rows.put(row.id(), row);
        return right.rows().stream().allMatch(row -> Entry.sameContents(rows.get(row.id()), row));
    }

    private static boolean sameLoadout(Loadout left, Loadout right) {
        return left == right || left != null && right != null && left.preset().equals(right.preset())
                && left.slots().equals(right.slots());
    }

    private static boolean sameEquipment(JsonObject left, JsonObject right) {
        return left == right || left != null && right != null && equipmentData(left).equals(equipmentData(right));
    }

    private static JsonObject equipmentData(JsonObject equipment) {
        var content = equipment.deepCopy();
        InventoryStoreSnapshot.normalizeDurability(content);
        removeVersions(content);
        for (String type : List.of("statRolls", "enchants", "runes"))
            for (var row : array(content, type))
                if (row instanceof JsonObject item) removeVersions(item);
        return content;
    }

    private static void removeVersions(JsonObject row) {
        for (var stamp : List.of("updatedAt", "updatedBy", "createdAt", "createdBy")) row.remove(stamp);
    }

    private static IOException conflict() {
        return new IOException("所持品の変更が外部の更新と重なっているため保存を保留しました");
    }
}
