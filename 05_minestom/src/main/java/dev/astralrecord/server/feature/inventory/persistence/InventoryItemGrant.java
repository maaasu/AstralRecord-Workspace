package dev.astralrecord.server.feature.inventory.persistence;

import static dev.astralrecord.server.feature.inventory.persistence.InventoryStore.integer;
import static dev.astralrecord.server.feature.inventory.persistence.InventoryStore.text;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Container;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.feature.inventory.storage.service.StorageService;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** マスターから付与する所持行と装備個体を、同じ所持品状態へ追加する。 */
public final class InventoryItemGrant {
    public record Result(View view, int amount) {}
    record BagGrant(View view, long amount) {}

    private InventoryItemGrant() {}

    /** 個体用の外部APIに先行する保存で、新規キャラクターにも BAG を作る。 */
    public static View ensureBag(View view) throws IOException {
        return view.container("BAG") == null ? view.withContainers(Map.of("BAG", container(view, "BAG"))) : view;
    }

    public static Result grantAdmin(View view, JsonObject model, int requested) throws IOException {
        return grant(view, model, requested, true, NexusScriptureGrant.Origin.TEST_A);
    }

    static Result grant(View view, JsonObject model, int requested, boolean respectBagCapacity,
                        NexusScriptureGrant.Origin scriptureOrigin) throws IOException {
        String id = text(model, "id");
        String category = text(model, "category");
        if (requested <= 0 || id == null || id.isBlank() || category == null || category.isBlank())
            throw new IOException("アイテムの定義または付与数が不正です");
        category = category.toLowerCase(Locale.ROOT);
        if (category.equals("currency")) return currency(view, id, requested);
        if (dev.astralrecord.server.feature.world.stellaseed.StellaItemData.Kind.fromItemId(id) != null)
            throw new IOException("ステラシード固有アイテムは専用の生成経路から付与してください");
        switch (category) {
            case "pet", "pet_egg" -> throw new IOException("ペット個体の作成には専用APIが必要です");
            case "orb" -> {
                View stored = StorageService.storeAcquiredOrb(view, id, requested);
                if (stored != view) return new Result(stored, requested);
            }
        }
        var placed = addToBag(view, model, id, category, requested, UUID.randomUUID(), respectBagCapacity, scriptureOrigin);
        return new Result(placed.view(), Math.toIntExact(placed.amount()));
    }

    public static int freeBagSlots(View view) {
        var bag = container(view, "BAG");
        return bag.enabled() ? bagSlots(view, bag, true).free() : 0;
    }

    /** ステラシード固有アイテム個体（観測盤・ステラの種・結実の観測盤）をバッグの空き枠へ 1 個付与する。 */
    public static View grantStellaItem(
            View view,
            UUID instanceId,
            String itemId,
            String detailsJson,
            JsonObject snapshotPayload,
            UUID operation) throws IOException {
        var bag = container(view, "BAG");
        if (!bag.enabled()) throw new InventoryStore.InvalidMove("バッグが利用できません");
        var slots = bagSlots(view, bag, true);
        if (slots.free() <= 0) throw new InventoryStore.InvalidMove("バッグに空きがありません");
        int slot = 1;
        while (slots.occupied().contains(slot)) slot++;
        var rows = new ArrayList<>(bag.rows());
        rows.add(new Entry(
                stable(operation + ":STELLA:" + instanceId),
                "BAG",
                slot,
                itemId,
                "material",
                instanceId,
                "STELLA_ITEM",
                1L,
                detailsJson,
                null,
                Instant.now().toString()));
        return view.withContainers(Map.of("BAG", bag.withRows(rows)))
                .withNewStellaItem(instanceId, snapshotPayload);
    }

    private record BagSlots(int limit, Set<Integer> occupied, int free) {}

    private static BagSlots bagSlots(View view, Container bag, boolean respectBagCapacity) {
        int limit = respectBagCapacity ? view.unlockedBagSlots(bag) : view.unlockedBagSlots();
        var occupied = new HashSet<Integer>();
        int unassigned = 0;
        for (var row : bag.rows()) {
            Integer slot = row.slot();
            if (slot == null) unassigned++;
            else if (slot >= 1 && slot <= limit) occupied.add(slot);
        }
        return new BagSlots(limit, occupied, Math.max(0, limit - occupied.size() - unassigned));
    }

    /** クエスト報酬も同じ空き枠・最大スタックを使い、全量入るときだけ結果を採用する。 */
    static BagGrant addToBag(View view, JsonObject model, String itemId, String category, long requested,
                             UUID operation) throws IOException {
        return addToBag(view, model, itemId, category, requested, operation, true, null);
    }

    private static BagGrant addToBag(View view, JsonObject model, String itemId, String category, long requested,
                                    UUID operation, boolean respectBagCapacity, NexusScriptureGrant.Origin scriptureOrigin)
            throws IOException {
        var bag = container(view, "BAG");
        if (!bag.enabled()) return new BagGrant(view, 0);
        boolean equipment = category.equals("equipment");
        boolean scripture = equipment && NexusScriptureGrant.ITEM_ID.equalsIgnoreCase(itemId);
        if (scripture && scriptureOrigin == null) return new BagGrant(view, 0);
        var slots = bagSlots(view, bag, respectBagCapacity);
        long maxStack = equipment ? 1 : Math.max(1, Objects.requireNonNullElse(integer(model, "maxStack"), 64));
        long remaining = requested;
        var rows = new ArrayList<>(bag.rows());
        for (int index = 0; index < rows.size(); index++) {
            var row = rows.get(index);
            Integer slot = row.slot();
            if (slot == null || slot < 1 || slot > slots.limit()) continue;
            if (!equipment && remaining > 0 && stackOf(row, itemId, category) && row.quantity() < maxStack) {
                long added = Math.min(remaining, maxStack - row.quantity());
                rows.set(index, row.withQuantity(row.quantity() + added));
                remaining -= added;
            }
        }
        int free = slots.free();
        var instances = equipment ? new HashMap<>(view.equipmentInstances) : view.equipmentInstances;
        String createdAt = equipment ? Instant.now().toString() : null;
        int slot = 1;
        while (remaining > 0 && free-- > 0) {
            while (slots.occupied().contains(slot)) slot++;
            UUID id = equipment ? UUID.randomUUID() : null;
            if (equipment) {
                var gear = InventoryEquipmentCreation.create(model, id, view.accountId(), createdAt);
                if (scripture) gear.getAsJsonArray("nexusOrigins").add(scriptureOrigin.id);
                instances.put(id, gear);
            }
            long added = Math.min(remaining, maxStack);
            rows.add(new Entry(stable(operation + ":BAG:" + slot + ":" + itemId), "BAG", slot++, itemId, category, id,
                    equipment ? "EQUIPMENT" : null, added, null, null, createdAt));
            remaining -= added;
        }
        if (remaining == requested) return new BagGrant(view, 0);
        return new BagGrant(view.withContainers(Map.of("BAG", bag.withRows(rows))).withInstances(instances),
                requested - remaining);
    }

    static Result currency(View view, String itemId, int requested) throws IOException {
        var currency = container(view, "CURRENCY");
        if (!currency.enabled()) return new Result(view, 0);
        var matches = currency.rows().stream().filter(row -> stackOf(row, itemId, "currency"))
                .sorted(Comparator.comparing(Entry::slot, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Entry::createdAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Entry::id)).toList();
        long previous = 0;
        for (var row : matches) {
            if (row.quantity() > Long.MAX_VALUE - previous) return new Result(view, 0);
            previous += row.quantity();
        }
        int added = (int) Math.min(requested, Long.MAX_VALUE - previous);
        if (added == 0) return new Result(view, 0);
        var rows = new ArrayList<>(currency.rows());
        if (matches.isEmpty()) {
            rows.add(new Entry(UUID.randomUUID(), "CURRENCY", null, itemId, "currency", null,
                    null, added, null, null, Instant.now().toString()));
        } else {
            var first = matches.getFirst();
            rows.removeAll(matches);
            rows.add(first.withQuantity(previous + added));
        }
        return new Result(view.withContainers(Map.of("CURRENCY", currency.withRows(rows))), added);
    }

    static Container container(View view, String type) {
        var existing = view.container(type);
        return existing == null
                ? new Container(stable("astralrecord:inventory:v1:" + view.accountId() + ":GAME:" + type),
                        type, null, null, null, List.of())
                : existing;
    }

    static boolean stackOf(Entry row, String id, String category) {
        return row.instanceId() == null && (row.instanceType() == null || row.instanceType().isBlank())
                && (row.metadata() == null || row.metadata().isBlank())
                && id.equalsIgnoreCase(row.itemId()) && category.equalsIgnoreCase(row.category());
    }

    private static UUID stable(String key) {
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
    }
}
