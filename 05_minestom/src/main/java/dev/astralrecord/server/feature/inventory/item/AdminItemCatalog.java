package dev.astralrecord.server.feature.inventory.item;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.item.ItemAppearance;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 付与・検索・管理画面で共用する、公開品と組み込み通貨の一覧。 */
public final class AdminItemCatalog {
    private static final Map<String, String> CATEGORY_NAMES = Map.ofEntries(
            Map.entry("bundle", "バンドル"), Map.entry("currency", "通貨"), Map.entry("equipment", "装備"),
            Map.entry("pet", "ペット"), Map.entry("pet_egg", "ペットの卵"), Map.entry("material", "素材"),
            Map.entry("orb", "オーブ"), Map.entry("consumable", "消耗品"), Map.entry("rune", "ルーン"),
            Map.entry("sigil", "シジル"));
    private static final List<BuiltInCurrency> BUILT_IN_CURRENCIES = List.of(
            new BuiltInCurrency("99a00001", "&6ルーンの金片", "GOLD_NUGGET", true, List.of("gold", "ast_gold")),
            new BuiltInCurrency("99a00008", "アストラルド", "AMETHYST_SHARD", false, List.of("astrald")));
    private static final Map<String, String> CURRENCY_IDS = currencyIds();

    private record BuiltInCurrency(String id, String name, String icon, boolean gold, List<String> aliases) {
        JsonObject model() {
            var model = new JsonObject();
            model.addProperty("schemaVersion", 1);
            model.addProperty("id", id);
            model.addProperty("name", name);
            model.addProperty("category", "currency");
            model.addProperty("icon", icon);
            model.addProperty("rarity", gold ? "common" : "rare");
            model.addProperty("maxStack", 64);
            model.addProperty("saleValue", 0);
            model.addProperty("unTradeable", !gold);
            model.addProperty("unSellable", true);
            if (!gold) model.addProperty("customModelData", 233008);
            var currency = new JsonObject();
            currency.addProperty("type", gold ? "GOLD" : "astrald");
            currency.addProperty("group", gold ? "gold" : "donation");
            model.add("currency", currency);
            var lore = new JsonArray();
            if (gold) {
                lore.add("&7各国で広く流通する基礎通貨。");
                lore.add("&7ショップや取引、各種手数料の支払いに使える。");
            } else {
                lore.add("サーバへの支援で受け取れる特別な通貨です。");
            }
            model.add("lore", lore);
            return model;
        }
    }

    public record Entry(String id, String name, String category, String categoryLabel, JsonObject model) {
        public String taggedName() {
            return "[" + categoryLabel + "]" + name;
        }
    }

    private final List<Entry> entries;
    private final Map<String, Entry> ids = new HashMap<>();
    private final Map<String, Entry> names = new HashMap<>();

    public AdminItemCatalog(MasterData.Snapshot snapshot) {
        snapshot.items().forEach((id, model) -> {
            String key = normalize(id);
            if (key.equals(canonicalCurrencyId(key))) ids.put(key, entry(id, model));
        });
        for (var currency : BUILT_IN_CURRENCIES) {
            ids.computeIfAbsent(currency.id(), id -> entry(id, currency.model()));
        }
        entries = ids.values().stream().sorted(Comparator.comparing(Entry::id)).toList();
        for (Entry entry : entries) {
            names.putIfAbsent(normalize(entry.name()), entry);
            names.putIfAbsent(normalize(entry.taggedName()), entry);
        }
    }

    public List<Entry> entries() {
        return entries;
    }

    public Entry byId(String id) {
        return ids.get(canonicalCurrencyId(normalize(id)));
    }

    /** 公開マスターに無くても解決できる正式 ID と旧互換 ID を判定する。 */
    public static boolean isBuiltInCurrency(String id) {
        return builtInCurrencyId(id) != null;
    }

    public static String builtInCurrencyId(String id) {
        return id == null ? null : CURRENCY_IDS.get(normalize(id));
    }

    public Entry find(String identifier) {
        Entry byId = byId(identifier);
        if (byId != null) return byId;
        // カテゴリー名とアイテム名の間は空白を入れても検索できる。
        return names.get(normalize(identifier).replaceFirst("^(\\[[^\\]]+\\])\\s+", "$1"));
    }

    private static Entry entry(String id, JsonObject model) {
        var categoryValue = model.get("category");
        String category = categoryValue != null && categoryValue.isJsonPrimitive()
                ? normalize(categoryValue.getAsString()) : "unknown";
        var nameValue = model.get("name");
        String label = nameValue != null && nameValue.isJsonPrimitive() ? nameValue.getAsString() : id;
        String name = ItemAppearance.plainName(model, id, label, null);
        return new Entry(id, name.isBlank() ? id : name, category, CATEGORY_NAMES.getOrDefault(category, "不明"), model);
    }

    private static String normalize(String value) {
        return value.strip().toLowerCase(Locale.ROOT);
    }

    private static String canonicalCurrencyId(String id) {
        return CURRENCY_IDS.getOrDefault(id, id);
    }

    private static Map<String, String> currencyIds() {
        var result = new HashMap<String, String>();
        for (var currency : BUILT_IN_CURRENCIES) {
            result.put(currency.id(), currency.id());
            currency.aliases().forEach(alias -> result.put(alias, currency.id()));
        }
        return Map.copyOf(result);
    }
}
