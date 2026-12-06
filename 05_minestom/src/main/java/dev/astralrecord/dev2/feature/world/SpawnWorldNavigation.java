package dev.astralrecord.dev2.feature.world;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;
import java.util.function.Predicate;
import net.minestom.server.coordinate.Pos;

/** 旧Paperのスポーン入口とワールド選択に必要な公開マスター情報。 */
public final class SpawnWorldNavigation {
    private SpawnWorldNavigation() {}

    public record Destination(String id, int slot, String name, String icon, String description,
                              String requirement, boolean consumes) {
        public boolean selectable(boolean mounted, Predicate<String> owns) {
            return mounted && !consumes && (requirement == null || !requirement.isBlank() && owns.test(requirement));
        }
    }

    public static boolean near(Pos spawn, Pos feet) {
        double x = spawn.x() - feet.x(), z = spawn.z() - feet.z();
        return x * x + z * z <= 4;
    }

    static List<Destination> destinations(JsonArray definitions) {
        var bySlot = new TreeMap<Integer, Destination>();
        definitions.asList().stream().map(row -> row.getAsJsonObject())
                .filter(row -> "OVERWORLD".equalsIgnoreCase(string(row, "worldType")))
                .sorted(Comparator.comparing(row -> string(row, "id")))
                .forEach(row -> {
                    if (!(row.get("overworldTeleportGui") instanceof JsonObject config)
                            || !config.has("slot") || !config.get("slot").isJsonPrimitive()) return;
                    int slot;
                    try {
                        slot = config.get("slot").getAsBigDecimal().intValueExact();
                    } catch (ArithmeticException | NumberFormatException invalid) { return; }
                    if (slot < 0 || slot >= 45) return;
                    String id = string(row, "id"), name = string(row, "displayName");
                    String required = null;
                    var value = row.get("requiredItemId");
                    if (value != null && !value.isJsonNull()) {
                        required = value instanceof JsonObject ref ? string(ref, "ref") : string(row, "requiredItemId");
                        if (required.startsWith("item:")) required = required.substring(5);
                    }
                    boolean consumes = row.has("consumeRequiredItem") && !row.get("consumeRequiredItem").isJsonNull()
                            && row.get("consumeRequiredItem").getAsBoolean();
                    bySlot.putIfAbsent(slot, new Destination(id, slot, name.isBlank() ? id : name,
                            string(row, "guiIconMaterial"), string(row, "description"), required,
                            required != null && consumes));
                });
        return List.copyOf(bySlot.values());
    }

    private static String string(JsonObject row, String field) {
        var value = row.get(field);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString().strip() : "";
    }
}
