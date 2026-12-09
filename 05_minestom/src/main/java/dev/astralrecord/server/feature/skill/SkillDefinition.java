package dev.astralrecord.server.feature.skill;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.account.character.CharacterState;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.item.Material;

/** 共有マスターの表示情報と、習得個体ごとの発動値を同じ定義から取得する。 */
public final class SkillDefinition {
    private static final LegacyComponentSerializer COLORS = LegacyComponentSerializer.legacyAmpersand();
    private static final Pattern INDEXED_PARAM = Pattern.compile("(.+)\\[(\\d+)]");

    public enum Resource { MANA, ENERGY, GUARD }

    public record Ingredient(String id, int amount) {}

    public record Resolved(JsonObject params, Map<String, Double> bonuses, Set<String> sigils,
                           long castTicks, long cooldownTicks, Map<Resource, Double> costs) {}

    private final JsonObject master;

    public SkillDefinition(JsonObject master) {
        this.master = master;
    }

    public String id() { return text(master, "id"); }
    public String implementationId() { return text(master, "implementationId"); }
    public Component name() { return COLORS.deserialize(text(master, "name")); }
    public Component description() { return COLORS.deserialize(text(master, "description")); }
    public int requiredLevel() { return (int) number(master, "requiredLevel", 1); }
    public int maxLevel() { return (int) number(master, "maxLevel", 1); }
    public boolean passive() { return master.get("passive") instanceof JsonObject; }
    public boolean tagged(String tag) {
        for (var item : array(master, "tags")) if (tag.equalsIgnoreCase(item.getAsString())) return true;
        return false;
    }
    public boolean bindRequired() {
        JsonObject passive = object(master, "passive");
        return !passive.has("bindRequired") || passive.get("bindRequired").getAsBoolean();
    }

    public Material icon() {
        String key = text(master, "icon").toLowerCase(Locale.ROOT);
        Material icon = key.isBlank() ? null : Material.fromKey(key);
        return icon == null || icon == Material.AIR ? Material.ENCHANTED_BOOK : icon;
    }

    public String sound() { return text(object(master, "onCast"), "sound"); }

    public java.util.List<Ingredient> ingredients(boolean levelUp) {
        return array(master, levelUp ? "levelUpRequiredItems" : "learnRequiredItems").asList().stream()
                .map(JsonElement::getAsJsonObject)
                .map(item -> new Ingredient(reference(item.get("itemId")), (int) number(item, "amount", 1)))
                .toList();
    }

    public String cooldownId() {
        String key = text(master, "cooldownId");
        return key.isBlank() ? id() : key;
    }

    public boolean meetsStatuses(Map<String, Double> stats) {
        for (var requirement : array(master, "requiredStatuses")) {
            var row = requirement.getAsJsonObject();
            if (stats.getOrDefault(text(row, "status"), 0d) < number(row, "value", 0)) return false;
        }
        return true;
    }

    public Set<String> allowedSigils() {
        var ids = new LinkedHashSet<String>();
        for (var value : array(master, "allowedSigilIds")) ids.add(reference(value));
        return Set.copyOf(ids);
    }

    public int sigilSlots(int level) {
        int slots = 0;
        for (var value : array(master, "sigilSlotsByLevel")) {
            var row = value.getAsJsonObject();
            if (number(row, "level", 1) <= level) slots = Math.max(slots, (int) number(row, "slots", 0));
        }
        return slots;
    }

    public Resolved resolve(CharacterState.Skill learned, Function<String, JsonObject> itemMaster) {
        var params = object(master, "params").deepCopy();
        var bonuses = new LinkedHashMap<String, Double>();
        var deltas = new LinkedHashMap<String, Double>();
        long cast = (long) number(master, "castTimeTicks", 0);
        long cooldown = (long) number(master, "cooldownTicks", 0);
        var resource = resource(params);
        double mana = number(master, "manaCost", 0);
        double cost = number(master, "resourceCost", number(params, "resourceCost", mana));
        for (var value : array(master, "levels")) {
            var level = value.getAsJsonObject();
            if (number(level, "level", 1) > learned.level()) continue;
            cast += (long) number(level, "castTimeTicksDelta", 0);
            cooldown += (long) number(level, "cooldownTicksDelta", 0);
            cost += number(level, "resourceCostDelta", 0);
            object(level, "paramDeltas").entrySet().forEach(
                    change -> deltas.merge(change.getKey(), change.getValue().getAsDouble(), Double::sum));
            addModifiers(bonuses, array(level, "statusModifiers"));
        }
        deltas.forEach((key, delta) -> {
            if (!INDEXED_PARAM.matcher(key).matches()) params.addProperty(key, number(params, key, 0) + delta);
        });
        deltas.forEach((key, delta) -> {
            var indexed = INDEXED_PARAM.matcher(key);
            if (!indexed.matches()) return;
            var values = array(params, indexed.group(1));
            int index = Integer.parseInt(indexed.group(2));
            if (index < values.size() && values.get(index).isJsonPrimitive()
                    && values.get(index).getAsJsonPrimitive().isNumber()) {
                values.set(index, new com.google.gson.JsonPrimitive(values.get(index).getAsDouble() + delta));
            }
        });

        var sigilIds = new LinkedHashSet<String>();
        var groups = new LinkedHashSet<String>();
        var allowed = allowedSigils();
        int slots = sigilSlots(learned.level());
        for (var attached : learned.sigils()) {
            if (attached.slotIndex() < 0 || attached.slotIndex() >= slots || !allowed.contains(attached.id())) continue;
            var item = itemMaster.apply(attached.id());
            if (item == null) continue;
            var sigil = object(item, "sigil");
            String group = text(sigil, "equipGroupId");
            if (!group.equalsIgnoreCase(attached.equipGroupId()) || !groups.add(group.toLowerCase(Locale.ROOT))) continue;
            sigilIds.add(attached.id());
            addModifiers(bonuses, array(sigil, "modifiers"));
        }

        var costs = new EnumMap<Resource, Double>(Resource.class);
        costs.put(resource, Math.max(0d, cost) * (1 + sigilIds.size()));
        if (resource == Resource.ENERGY && mana > 0d) costs.put(Resource.MANA, mana * (1 + sigilIds.size()));
        return new Resolved(params, Map.copyOf(bonuses), Set.copyOf(sigilIds), Math.max(0, cast),
                Math.max(0, cooldown), Map.copyOf(costs));
    }

    private Resource resource(JsonObject params) {
        String declared = text(master, "resourceType");
        if (declared.isBlank()) declared = text(params, "resourceType");
        return declared.isBlank() ? Resource.MANA : Resource.valueOf(declared.toUpperCase(Locale.ROOT));
    }

    private static void addModifiers(Map<String, Double> bonuses, JsonArray modifiers) {
        for (var value : modifiers) {
            var modifier = value.getAsJsonObject();
            bonuses.merge(text(modifier, "status"), number(modifier, "value", 0), Double::sum);
        }
    }

    public static String reference(JsonElement value) {
        if (value instanceof JsonObject reference) value = reference.get("ref");
        if (value == null || value.isJsonNull()) return "";
        String raw = value.getAsString().strip().toLowerCase(Locale.ROOT);
        return raw.substring(raw.indexOf(':') + 1);
    }

    static JsonArray array(JsonObject parent, String key) {
        return parent.get(key) instanceof JsonArray array ? array : new JsonArray();
    }

    static JsonObject object(JsonObject parent, String key) {
        return parent.get(key) instanceof JsonObject object ? object : new JsonObject();
    }

    static String text(JsonObject parent, String key) {
        return parent.get(key) instanceof com.google.gson.JsonPrimitive value ? value.getAsString().strip() : "";
    }

    static double number(JsonObject parent, String key, double fallback) {
        return parent.get(key) instanceof com.google.gson.JsonPrimitive value ? value.getAsDouble() : fallback;
    }
}
