package dev.astralrecord.server.feature.economy.market;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.feature.economy.market.MarketService.Source;
import dev.astralrecord.server.feature.inventory.orb.OrbPayments;
import dev.astralrecord.server.feature.inventory.storage.service.StorageService;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** 出品元と受取余地を、決済直前の所持品から確認します。 */
public final class MarketInventory {
    private static final Set<String> CATEGORIES =
            Set.of("bundle", "equipment", "pet", "pet_egg", "material", "orb", "consumable", "rune", "sigil");
    private static final Comparator<Entry> CONSUMPTION = Comparator.comparing(Entry::container)
            .thenComparing(Entry::slot, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(Entry::id);

    private MarketInventory() {}

    public record Selection(Entry item, List<Source> candidates, long maxQuantity, long minPrice) {
        public List<Source> sources(long count) throws IOException {
            if (count < 1 || count > maxQuantity) throw new IOException("出品できる数量を超えています");
            var picked = new ArrayList<Source>();
            long remaining = count;
            for (Source source : candidates) {
                long take = Math.min(source.amount(), remaining);
                picked.add(new Source(source.entryId(), take));
                remaining -= take;
                if (remaining == 0) return List.copyOf(picked);
            }
            throw new IOException("出品する品が不足しています");
        }
    }

    public static List<Entry> candidates(View view, MasterData.Snapshot definitions) {
        var equipped = equipped(view);
        return view.entries().stream().filter(row -> row.itemId() != null && eligible(view, row, definitions.item(row.itemId()), equipped)).toList();
    }

    public static Selection selection(View view, MasterData.Snapshot definitions, UUID entryId) {
        Entry row = view.row(entryId);
        if (row == null || row.itemId() == null) return null;
        var definition = definitions.item(row.itemId());
        if (!eligible(view, row, definition, equipped(view))) return null;
        long minimum = minimumPrice(definition);
        if (row.instanceId() != null)
            return new Selection(row, List.of(new Source(row.id(), 1)), 1, minimum);
        var sources = view.entries().stream()
                .filter(other -> OrbPayments.isNormal(other) && other.quantity() > 0
                        && row.itemId().equalsIgnoreCase(other.itemId())
                        && row.category().equalsIgnoreCase(other.category()))
                .sorted(CONSUMPTION)
                .map(other -> new Source(other.id(), other.quantity()))
                .toList();
        long maximum = Math.min(Integer.MAX_VALUE, Long.MAX_VALUE / minimum);
        long count = 0;
        for (Source source : sources) {
            count += Math.min(maximum - count, source.amount());
        }
        return new Selection(row, sources, count, minimum);
    }

    public static boolean canReceive(View view, MasterData.Snapshot definitions, MarketService.Listing listing,
                                     long quantity, boolean purchase) {
        var item = definitions.item(listing.itemId());
        if (quantity < 1 || quantity > Integer.MAX_VALUE || item == null) return false;
        if (purchase && "orb".equalsIgnoreCase(listing.category()) && listing.instance() == null
                && OrbPayments.hasRemoteToken(view) && canStoreOrb(view, definitions, listing.itemId()))
            return true;

        var bag = view.container("BAG");
        if (bag == null || !bag.enabled()) return false;
        int unlocked = view.unlockedBagSlots();
        long maxStack = listing.instance() == null ? Math.clamp(number(item, "maxStack", 1), 1, 99) : 1;
        long free = Math.max(0, unlocked - bag.rows().size()) * maxStack;
        if (listing.instance() == null) {
            for (Entry row : bag.rows()) {
                if (row.slot() != null && row.slot() >= 1 && row.slot() <= unlocked && OrbPayments.isNormal(row)
                        && listing.itemId().equalsIgnoreCase(row.itemId())
                        && listing.category().equalsIgnoreCase(row.category()))
                    free += Math.max(0, maxStack - row.quantity());
            }
        }
        return free >= quantity;
    }

    private static boolean canStoreOrb(View view, MasterData.Snapshot definitions, String itemId) {
        var storage = view.container("STORAGE");
        if (storage == null) return true; // 共有APIは遠隔トークンを持つプレイヤーの初回収納欄を作成する。
        if (!storage.enabled()) return false;
        if (storage.rows().stream().anyMatch(row -> row.instanceId() == null && row.instanceType() == null
                && itemId.equalsIgnoreCase(row.itemId()))) return true;
        return storage.rows().size() < StorageService.view(view, definitions).entryLimit();
    }

    private static boolean eligible(View view, Entry row, JsonObject definition, Set<UUID> equipped) {
        if (definition == null || row.category() == null || !CATEGORIES.contains(row.category().toLowerCase(Locale.ROOT))
                || (!"BAG".equals(row.container()) && !"HOTBAR".equals(row.container()))
                || row.itemId() == null || row.itemId().isBlank() || row.quantity() < 1
                || flag(definition, "unTradeable") || minimumPrice(definition) < 1)
            return false;
        if (row.instanceId() == null) return OrbPayments.isNormal(row);
        if (row.quantity() != 1 || !"equipment".equalsIgnoreCase(row.category())
                || !"EQUIPMENT".equalsIgnoreCase(row.instanceType()) || equipped.contains(row.instanceId()))
            return false;
        var instance = view.equipmentInstance(row.instanceId());
        return instance != null && !flag(instance, "isProtected");
    }

    private static Set<UUID> equipped(View view) {
        var result = new HashSet<UUID>();
        view.equipped().forEach(gear -> result.add(gear.instanceId()));
        return result;
    }

    private static long minimumPrice(JsonObject item) {
        long sell = number(item, "saleValue", 0);
        return sell == Long.MAX_VALUE ? 0 : Math.max(1, sell + 1);
    }

    private static long number(JsonObject item, String key, long fallback) {
        return item.get(key) instanceof JsonPrimitive value ? value.getAsLong() : fallback;
    }

    private static boolean flag(JsonObject item, String key) {
        return item.get(key) instanceof JsonPrimitive value && value.getAsBoolean();
    }
}
