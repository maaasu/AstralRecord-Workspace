package dev.astralrecord.server.feature.economy.shop;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/** ショップとレシピを同じ公開版のマスターから解決する。 */
public final class ShopCatalog {
    public record Cost(String itemId, String category, long amount) {}
    public record Product(String id, String itemId, String category, int amount, int page, int slot,
                          long gold, List<Cost> costs, boolean available) {}
    public record Shop(String id, String name, boolean exchange, List<Product> products) {}

    private record CostKey(String itemId, String category) {}

    private ShopCatalog() {}

    public static List<String> suggestions(MasterData.Snapshot masters) {
        if (masters == null) return List.of();
        return masters.shops().values().stream().filter(ShopCatalog::commandAccessible)
                .flatMap(row -> Stream.of(text(row, "id"), plain(text(row, "name"))))
                .filter(value -> !value.isBlank()).distinct().sorted().toList();
    }

    public static Shop commandShop(MasterData.Snapshot masters, String input) {
        String key = lookup(input);
        if (masters == null || key.isEmpty()) return null;
        var shops = masters.shops();
        var definition = shops.get(key);
        if (definition == null || !commandAccessible(definition)) {
            definition = shops.values().stream().filter(ShopCatalog::commandAccessible)
                    .filter(row -> key.equals(lookup(text(row, "name"))))
                    .min(Comparator.comparing(row -> text(row, "id"))).orElse(null);
        }
        return definition == null ? null : parse(definition, masters, masters.shopRecipes());
    }

    public static Shop npcShop(MasterData.Snapshot masters, String id) {
        if (masters == null) return null;
        JsonObject row = masters.shops().get(id);
        return row == null ? null : parse(row, masters, masters.shopRecipes());
    }

    static Shop parse(JsonObject row, MasterData.Snapshot masters, Map<String, JsonObject> recipes) {
        var products = new ArrayList<Product>();
        for (var raw : array(row, "items")) {
            var entry = raw.getAsJsonObject();
            String id = text(entry, "id");
            String item = reference(entry.get("itemId"));
            String category = text(entry, "category").toLowerCase(Locale.ROOT);
            if (id.isBlank() || item.isBlank() || category.isBlank()) continue;

            String recipeId = reference(entry.get("recipeId"));
            JsonObject recipe = recipes.get(recipeId);
            boolean available = (recipeId.isEmpty() || recipe != null) && masters.item(item) != null;
            var costs = new LinkedHashMap<CostKey, Long>();
            addCosts(costs, array(entry, "requiredItems"), null);
            addCosts(costs, array(recipe, "ingredients"), "material");
            long gold = Math.addExact(nonNegative(entry, "priceGold"), nonNegative(recipe, "requiredCurrency"));
            var required = costs.entrySet().stream()
                    .map(cost -> new Cost(cost.getKey().itemId(), cost.getKey().category(), cost.getValue()))
                    .toList();
            products.add(new Product(id, item, category, positive(entry, "amount"), positive(entry, "page"),
                    displaySlot(entry), gold, required, available));
        }
        String id = text(row, "id");
        String name = text(row, "name");
        return new Shop(id, name.isBlank() ? id : name,
                "EXCHANGE".equalsIgnoreCase(text(row, "mode")), List.copyOf(products));
    }

    private static int displaySlot(JsonObject entry) {
        if (entry.has("slot") && !entry.get("slot").isJsonNull()) return number(entry, "slot", -1);
        int row = number(entry, "row", 0);
        int column = number(entry, "column", 0);
        return row >= 1 && row <= 4 && column >= 1 && column <= 7 ? (row - 1) * 7 + column - 1 : -1;
    }

    private static boolean commandAccessible(JsonObject row) {
        String access = text(row, "access");
        return access.isEmpty() || "PUBLIC".equalsIgnoreCase(access);
    }

    public static String lookup(String input) {
        return plain(input).toLowerCase(Locale.ROOT);
    }

    private static String plain(String input) {
        return input.replaceAll("(?i)(?:[&§]#[0-9a-f]{6}|[&§][0-9a-fk-orx])", "").strip()
                .replaceAll("\\s+", " ");
    }

    private static void addCosts(Map<CostKey, Long> result, JsonArray rows, String defaultCategory) {
        for (var raw : rows) {
            var row = raw.getAsJsonObject();
            String item = reference(row.get("itemId"));
            String category = defaultCategory == null ? text(row, "category") : defaultCategory;
            if (item.isBlank() || category.isBlank()) continue;
            result.merge(new CostKey(item, category.toLowerCase(Locale.ROOT)),
                    (long) positive(row, "amount"), Math::addExact);
        }
    }

    private static String reference(JsonElement element) {
        if (element instanceof JsonObject row) element = row.get("ref");
        if (element == null || element.isJsonNull()) return "";
        String text = element.getAsString().strip();
        return text.substring(text.indexOf(':') + 1).toLowerCase(Locale.ROOT);
    }

    private static int positive(JsonObject data, String key) {
        return Math.max(1, number(data, key, 1));
    }

    private static long nonNegative(JsonObject data, String key) {
        var field = data == null ? null : data.get(key);
        return field == null || field.isJsonNull() ? 0 : Math.max(0, field.getAsLong());
    }

    static int number(JsonObject data, String key, int fallback) {
        var field = data == null ? null : data.get(key);
        return field == null || field.isJsonNull() ? fallback : field.getAsInt();
    }

    public static String text(JsonObject data, String key) {
        var field = data == null ? null : data.get(key);
        return field == null || field.isJsonNull() || !field.isJsonPrimitive() ? "" : field.getAsString();
    }

    private static JsonArray array(JsonObject data, String key) {
        return data != null && data.get(key) instanceof JsonArray rows ? rows : new JsonArray();
    }
}
