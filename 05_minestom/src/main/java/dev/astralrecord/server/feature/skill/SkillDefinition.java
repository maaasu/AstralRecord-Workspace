package dev.astralrecord.server.feature.skill;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.feature.account.character.CharacterState;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.item.Material;

/** 共有マスターの表示情報と、習得個体ごとの発動値を同じ定義から取得する。 */
public final class SkillDefinition {
    private static final LegacyComponentSerializer COLORS =
            LegacyComponentSerializer.builder().character('&').hexColors().build();
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();
    private static final Pattern INDEXED_PARAM = Pattern.compile("(.+)\\[(\\d+)]");
    private static final Pattern PLACEHOLDER = Pattern.compile(
            "\\{(?:skill\\.)?([A-Za-z0-9_.-]+)(?:\\[(\\d+)])?(?::(integer|decimal|percent|seconds|list))?}");
    private static final Pattern PLACEHOLDER_TOKEN = Pattern.compile("\\uE000skill_placeholder_\\d+\\uE001");
    private static final Pattern LEGACY_COST_LINE = Pattern.compile(
            "^(?:消費[^:：]{0,8}[:：].*クールダウン[:：]|クールダウン[:：].*消費[^:：]{0,8}[:：])");

    public enum Resource { MANA, ENERGY, GUARD }

    public enum Kind { ACTIVE, PASSIVE, PASSIVE_NO_BIND }

    public record Ingredient(String id, int amount) {}

    public record StatusRequirement(String status, double value) {}

    public record ClassRequirement(String classId, int level) {}

    public record SigilSlotUnlock(int level, int slots) {}

    public record ConditionalLore(String requiredSkillId, List<String> lines) {}

    public record SigilBehavior(String id, JsonObject params) {
        public SigilBehavior {
            id = id == null ? "" : id.strip();
            params = params == null ? new JsonObject() : params.deepCopy();
        }
    }

    public record Resolved(JsonObject params, Map<String, Double> bonuses, Set<String> sigils,
                           List<SigilBehavior> behaviors,
                           long castTicks, long cooldownTicks, Map<Resource, Double> costs) {
        public Resolved {
            behaviors = behaviors == null ? List.of() : List.copyOf(behaviors);
        }

        public Resolved(JsonObject params, Map<String, Double> bonuses, Set<String> sigils,
                        long castTicks, long cooldownTicks, Map<Resource, Double> costs) {
            this(params, bonuses, sigils, List.of(), castTicks, cooldownTicks, costs);
        }
    }

    private record PlaceholderValue(String text, boolean numeric) {}

    private final JsonObject master;

    public SkillDefinition(JsonObject master) {
        this.master = master;
    }

    public String id() { return text(master, "id"); }
    public String implementationId() { return text(master, "implementationId"); }
    public Component name() { return COLORS.deserialize(text(master, "name").replace('§', '&')); }
    public String plainName() {
        String plain = PLAIN.serialize(name()).strip();
        return plain.isBlank() ? id() : plain;
    }
    public Component description() { return COLORS.deserialize(text(master, "description").replace('§', '&')); }
    public int requiredLevel() { return (int) number(master, "requiredLevel", 1); }
    public int maxLevel() { return (int) number(master, "maxLevel", 1); }
    public boolean passive() { return master.get("passive") instanceof JsonObject; }
    public Kind kind() { return passive() ? (bindRequired() ? Kind.PASSIVE : Kind.PASSIVE_NO_BIND) : Kind.ACTIVE; }

    public List<String> tags() {
        var result = new ArrayList<String>();
        for (var item : array(master, "tags")) {
            if (item.isJsonPrimitive() && item.getAsJsonPrimitive().isString()) {
                String value = item.getAsString().strip();
                if (!value.isEmpty()) result.add(value);
            }
        }
        return List.copyOf(result);
    }

    public boolean tagged(String tag) {
        String expected = reference(tag == null ? null : new JsonPrimitive(tag));
        if (expected.isBlank()) return false;
        for (var item : array(master, "tags")) {
            if (expected.equalsIgnoreCase(reference(item))) return true;
        }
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

    public List<Ingredient> ingredients(boolean levelUp) {
        return array(master, levelUp ? "levelUpRequiredItems" : "learnRequiredItems").asList().stream()
                .map(JsonElement::getAsJsonObject)
                .map(item -> new Ingredient(reference(item.get("itemId")), (int) number(item, "amount", 1)))
                .toList();
    }

    /** 同一素材の重複指定を合算した必要素材一覧を返す。 */
    public List<Ingredient> aggregatedIngredients(boolean levelUp) {
        var totals = new LinkedHashMap<String, Integer>();
        for (var ingredient : ingredients(levelUp)) {
            if (ingredient.id().isBlank() || ingredient.amount() <= 0) continue;
            totals.merge(ingredient.id(), ingredient.amount(), Integer::sum);
        }
        return totals.entrySet().stream()
                .map(entry -> new Ingredient(entry.getKey(), entry.getValue()))
                .toList();
    }

    public String cooldownId() {
        String key = text(master, "cooldownId");
        return key.isBlank() ? id() : key;
    }

    public List<StatusRequirement> requiredStatuses() {
        var result = new ArrayList<StatusRequirement>();
        for (var requirement : array(master, "requiredStatuses")) {
            if (!(requirement instanceof JsonObject row)) continue;
            String status = text(row, "status");
            if (!status.isBlank()) result.add(new StatusRequirement(status, number(row, "value", 0)));
        }
        return List.copyOf(result);
    }

    public boolean meetsStatuses(Map<String, Double> stats) {
        for (var requirement : requiredStatuses()) {
            if (stats.getOrDefault(requirement.status(), 0d) < requirement.value()) return false;
        }
        return true;
    }

    public List<ClassRequirement> requiredClasses() {
        var result = new ArrayList<ClassRequirement>();
        for (var element : array(master, "requiredClasses")) {
            if (element instanceof JsonObject row) {
                String classId = reference(row.get("classId"));
                if (!classId.isBlank()) result.add(new ClassRequirement(classId, Math.max(1, (int) number(row, "level", 1))));
            } else if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
                String classId = reference(element);
                if (!classId.isBlank()) result.add(new ClassRequirement(classId, 1));
            }
        }
        return List.copyOf(result);
    }

    public boolean meetsClasses(String classId, int classLevel) {
        var requirements = requiredClasses();
        if (requirements.isEmpty()) return true;
        String current = classId == null ? "" : classId.strip().toLowerCase(Locale.ROOT);
        int colon = current.indexOf(':');
        if (colon >= 0) current = current.substring(colon + 1);
        for (var req : requirements) {
            if (req.classId().equalsIgnoreCase(current) && classLevel >= req.level()) return true;
        }
        return false;
    }

    public Set<String> allowedSigils() {
        var ids = new LinkedHashSet<String>();
        for (var value : array(master, "allowedSigilIds")) ids.add(reference(value));
        return Set.copyOf(ids);
    }

    /** シジル側の3階層適用条件（ALL / TAG / SKILL）と旧 allowedSigilIds 互換で装着可否を判定する。 */
    public boolean allowsSigil(JsonObject itemMaster) {
        if (itemMaster == null || !"sigil".equalsIgnoreCase(text(itemMaster, "category"))) return false;
        if (!(itemMaster.get("sigil") instanceof JsonObject sigil)) return false;
        String scope = text(sigil, "targetScope").toUpperCase(Locale.ROOT);
        if (scope.isBlank()) {
            String itemId = reference(itemMaster.get("id"));
            return !itemId.isBlank() && allowedSigils().contains(itemId);
        }
        return switch (scope) {
            case "ALL" -> true;
            case "TAG" -> {
                var required = array(sigil, "requiredTags");
                if (required.isEmpty()) yield false;
                boolean matchedAll = true;
                for (var element : required) {
                    String tag = reference(element);
                    if (tag.isBlank() || !tagged(tag)) {
                        matchedAll = false;
                        break;
                    }
                }
                yield matchedAll;
            }
            case "SKILL" -> {
                var targets = array(sigil, "targetSkillIds");
                String selfId = id().strip().toLowerCase(Locale.ROOT);
                if (selfId.isBlank() || targets.isEmpty()) yield false;
                boolean matched = false;
                for (var element : targets) {
                    if (selfId.equalsIgnoreCase(reference(element))) {
                        matched = true;
                        break;
                    }
                }
                yield matched;
            }
            default -> false;
        };
    }

    public List<SigilSlotUnlock> sigilSlotUnlockLevels() {
        var result = new ArrayList<SigilSlotUnlock>();
        for (var value : array(master, "sigilSlotsByLevel")) {
            if (!(value instanceof JsonObject row)) continue;
            result.add(new SigilSlotUnlock((int) number(row, "level", 1), (int) number(row, "slots", 0)));
        }
        result.sort(Comparator.comparingInt(SigilSlotUnlock::level));
        return List.copyOf(result);
    }

    public int sigilSlots(int level) {
        int slots = 0;
        for (var unlock : sigilSlotUnlockLevels()) {
            if (unlock.level() <= level) slots = Math.max(slots, unlock.slots());
        }
        return slots;
    }

    public List<String> rawLore() {
        var result = new ArrayList<String>();
        for (var element : array(master, "lore")) {
            if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
                String line = element.getAsString();
                if (!line.isBlank()) result.add(line);
            }
        }
        return List.copyOf(result);
    }

    public List<ConditionalLore> conditionalLore() {
        var result = new ArrayList<ConditionalLore>();
        for (var element : array(master, "conditionalLore")) {
            if (!(element instanceof JsonObject row)) continue;
            String requiredSkillId = reference(row.get("requiredSkillId"));
            var lines = new ArrayList<String>();
            for (var line : array(row, "lines")) {
                if (line.isJsonPrimitive() && line.getAsJsonPrimitive().isString() && !line.getAsString().isBlank()) {
                    lines.add(line.getAsString());
                }
            }
            if (!requiredSkillId.isBlank() && !lines.isEmpty()) {
                result.add(new ConditionalLore(requiredSkillId, List.copyOf(lines)));
            }
        }
        return List.copyOf(result);
    }

    /** 指定レベル（未習得時は Lv.1）でスキル定義を解決する。 */
    public Resolved resolveForLevel(int level, Function<String, JsonObject> itemMaster) {
        return resolve(new CharacterState.Skill(id(), Math.max(1, level), null, 0, List.of()), itemMaster);
    }

    /** 解決済みパラメータを差し込んだ概要文を返す。 */
    public Component description(Resolved resolved, int level) {
        String raw = text(master, "description");
        if (raw.isBlank()) return Component.empty();
        return renderLine(raw, descriptionValues(resolved, level));
    }

    /** 解決済みパラメータを差し込んだ効果説明行（旧コスト結合行を除く）を返す。 */
    public List<Component> lore(Resolved resolved, int level) {
        var values = descriptionValues(resolved, level);
        var result = new ArrayList<Component>();
        for (var line : rawLore()) {
            Component rendered = renderLine(line, values);
            String plain = PLAIN.serialize(rendered).stripLeading();
            if (plain.isBlank() || LEGACY_COST_LINE.matcher(plain).find()) continue;
            result.add(rendered);
        }
        return List.copyOf(result);
    }

    /** 使用許可を満たす条件付き効果の説明行を返す。 */
    public List<Component> conditionalLore(Resolved resolved, int level, Set<String> permittedSkillIds) {
        var conditionals = conditionalLore();
        if (conditionals.isEmpty() || permittedSkillIds == null || permittedSkillIds.isEmpty()) return List.of();
        var normalized = new LinkedHashSet<String>();
        for (var permitted : permittedSkillIds) {
            if (permitted == null) continue;
            String value = permitted.strip().toLowerCase(Locale.ROOT);
            int colon = value.indexOf(':');
            normalized.add(colon >= 0 ? value.substring(colon + 1) : value);
        }
        var values = descriptionValues(resolved, level);
        var result = new ArrayList<Component>();
        for (var block : conditionals) {
            if (!normalized.contains(block.requiredSkillId())) continue;
            for (var line : block.lines()) {
                Component rendered = renderLine(line, values);
                if (!PLAIN.serialize(rendered).isBlank()) result.add(rendered);
            }
        }
        return List.copyOf(result);
    }

    private Map<String, Object> descriptionValues(Resolved resolved, int level) {
        var values = new HashMap<String, Object>();
        JsonObject params = resolved != null ? resolved.params() : object(master, "params");
        for (var entry : params.entrySet()) {
            Object converted = toPlaceholderObject(entry.getValue());
            if (converted != null) values.put(entry.getKey(), converted);
        }
        if ("wizard_rime_nova".equals(id())) {
            values.putIfAbsent("frozenTicks", 40d);
        }
        double damageIncrease = resolved == null ? 0d : resolved.bonuses().getOrDefault("SKILL_DAMAGE_INCREASE", 0d);
        long cooldownTicks = resolved != null ? resolved.cooldownTicks() : (long) number(master, "cooldownTicks", 0);
        long castTimeTicks = resolved != null ? resolved.castTicks() : (long) number(master, "castTimeTicks", 0);
        values.put("name", plainName());
        values.put("cooldownTicks", (double) cooldownTicks);
        values.put("castTimeTicks", (double) castTimeTicks);
        values.put("level", (double) Math.max(1, level));
        values.put("maxLevel", (double) maxLevel());
        values.put("skillDamageIncrease", damageIncrease);
        values.put("damageIncrease", damageIncrease);

        if (values.get("damageRatio") instanceof Number number) {
            values.put("effectiveDamageRatio", number.doubleValue() * (1d + damageIncrease / 100d));
        }
        if (values.get("chainDamageRatio") instanceof Number number) {
            values.put("effectiveChainDamageRatio", number.doubleValue() * (1d + damageIncrease / 100d));
        }
        if (values.get("damageRatios") instanceof Collection<?> collection) {
            var effective = new ArrayList<Double>();
            for (var item : collection) {
                if (item instanceof Number number) {
                    effective.add(number.doubleValue() * (1d + damageIncrease / 100d));
                }
            }
            values.put("effectiveDamageRatios", List.copyOf(effective));
            values.put("maxHits", (double) effective.size());
            if (values.get("bounceCount") instanceof Number bounce) {
                values.put("bounceCount", (double) Math.min(Math.max(0, bounce.intValue()), Math.max(0, effective.size() - 1)));
            }
        }
        return values;
    }

    private static Object toPlaceholderObject(JsonElement element) {
        if (element == null || element.isJsonNull()) return null;
        if (element instanceof JsonPrimitive primitive) {
            if (primitive.isNumber()) return primitive.getAsDouble();
            if (primitive.isBoolean()) return primitive.getAsBoolean();
            return primitive.getAsString();
        }
        if (element instanceof JsonArray arr) {
            var list = new ArrayList<Object>();
            for (var item : arr) {
                Object converted = toPlaceholderObject(item);
                if (converted != null) list.add(converted);
            }
            return List.copyOf(list);
        }
        return null;
    }

    private static Component renderLine(String raw, Map<String, Object> values) {
        if (raw == null || raw.isBlank()) return Component.empty();
        Matcher matcher = PLACEHOLDER.matcher(raw);
        var template = new StringBuilder();
        var replacements = new LinkedHashMap<String, PlaceholderValue>();
        int tokenIndex = 0;
        while (matcher.find()) {
            Object value = values.get(matcher.group(1));
            Integer index = matcher.group(2) == null ? null : Integer.valueOf(matcher.group(2));
            String format = matcher.group(3);
            String token = "\uE000skill_placeholder_" + tokenIndex++ + "\uE001";
            replacements.put(token, new PlaceholderValue(formatPlaceholderValue(value, index, format), isNumericValue(value, index)));
            matcher.appendReplacement(template, Matcher.quoteReplacement(token));
        }
        matcher.appendTail(template);
        Component component = COLORS.deserialize(template.toString().replace('§', '&'));
        if (replacements.isEmpty()) return component;
        return component.replaceText(TextReplacementConfig.builder()
                .match(PLACEHOLDER_TOKEN)
                .replacement((match, ignored) -> {
                    var value = replacements.get(match.group());
                    if (value == null) return Component.text("?");
                    var text = Component.text(value.text());
                    return value.numeric()
                            ? Component.empty().append(text.color(NamedTextColor.YELLOW).decorate(TextDecoration.BOLD))
                            : text;
                })
                .build());
    }

    private static boolean isNumericValue(Object value, Integer index) {
        if (index != null) {
            return value instanceof List<?> list && index >= 0 && index < list.size() && list.get(index) instanceof Number;
        }
        if (value instanceof Collection<?> collection) {
            return !collection.isEmpty() && collection.stream().allMatch(item -> item instanceof Number);
        }
        return value instanceof Number;
    }

    private static String formatPlaceholderValue(Object value, Integer index, String format) {
        if (value == null) return "?";
        if (index != null) {
            if (!(value instanceof List<?> list) || index < 0 || index >= list.size()) return "?";
            return formatScalar(list.get(index), format);
        }
        if (value instanceof Collection<?> collection) {
            String itemFormat = "percent".equals(format) ? "percent" : "decimal";
            var parts = new ArrayList<String>();
            for (var item : collection) parts.add(formatScalar(item, itemFormat));
            return String.join(" / ", parts);
        }
        return formatScalar(value, format);
    }

    private static String formatScalar(Object value, String format) {
        if (value instanceof Boolean || value instanceof String) return String.valueOf(value);
        if (!(value instanceof Number number) || !Double.isFinite(number.doubleValue())) return "?";
        double numeric = number.doubleValue();
        if ("percent".equals(format)) numeric *= 100d;
        if ("seconds".equals(format)) numeric /= 20d;
        if ("integer".equals(format)) {
            return BigDecimal.valueOf(numeric).setScale(0, RoundingMode.HALF_UP).toPlainString();
        }
        return BigDecimal.valueOf(numeric).setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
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
                values.set(index, new JsonPrimitive(values.get(index).getAsDouble() + delta));
            }
        });

        var sigilIds = new LinkedHashSet<String>();
        var sigilBehaviors = new ArrayList<SigilBehavior>();
        var seenBehaviors = new LinkedHashSet<String>();
        var groups = new LinkedHashSet<String>();
        int slots = sigilSlots(learned.level());
        for (var attached : learned.sigils()) {
            if (attached.slotIndex() < 0 || attached.slotIndex() >= slots) continue;
            var item = itemMaster.apply(attached.id());
            if (item == null || !allowsSigil(item)) continue;
            var sigil = object(item, "sigil");
            String group = text(sigil, "equipGroupId");
            if (!group.equalsIgnoreCase(attached.equipGroupId()) || !groups.add(group.toLowerCase(Locale.ROOT))) continue;
            sigilIds.add(attached.id());
            addModifiers(bonuses, array(sigil, "modifiers"));
            for (var entry : array(sigil, "behaviors")) {
                if (!(entry instanceof JsonObject behavior)) continue;
                String behaviorId = text(behavior, "id");
                if (behaviorId.isBlank() || !seenBehaviors.add(behaviorId.toLowerCase(Locale.ROOT))) continue;
                sigilBehaviors.add(new SigilBehavior(behaviorId, object(behavior, "params")));
            }
        }

        var costs = new EnumMap<Resource, Double>(Resource.class);
        costs.put(resource, Math.max(0d, cost) * (1 + sigilIds.size()));
        if (resource == Resource.ENERGY && mana > 0d) costs.put(Resource.MANA, mana * (1 + sigilIds.size()));
        return new Resolved(params, Map.copyOf(bonuses), Set.copyOf(sigilIds), List.copyOf(sigilBehaviors),
                Math.max(0, cast), Math.max(0, cooldown), Map.copyOf(costs));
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
        int colon = raw.indexOf(':');
        return colon >= 0 ? raw.substring(colon + 1).strip() : raw;
    }

    static JsonArray array(JsonObject parent, String key) {
        return parent.get(key) instanceof JsonArray array ? array : new JsonArray();
    }

    static JsonObject object(JsonObject parent, String key) {
        return parent.get(key) instanceof JsonObject object ? object : new JsonObject();
    }

    static String text(JsonObject parent, String key) {
        return parent.get(key) instanceof JsonPrimitive value ? value.getAsString().strip() : "";
    }

    static double number(JsonObject parent, String key, double fallback) {
        return parent.get(key) instanceof JsonPrimitive value ? value.getAsDouble() : fallback;
    }
}
