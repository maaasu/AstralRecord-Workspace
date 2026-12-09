package dev.astralrecord.server.feature.inventory.orb;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.random.RandomGenerator;

/** Paper の装備オーブの対象条件と、所持品を触らずに計算できる装備更新。 */
public final class OrbRules {
    public static final String BOOST_ITEM = "40a00043";
    public static final String REMOTE_TOKEN = "99a00023";
    public static final int MAX_BOOST = 20;
    private static final BigDecimal BOOST_RATE = new BigDecimal("0.02");

    private OrbRules() {}

    public enum Type {
        ENHANCE, REPAIR, TRANSCENDENCE, ENCHANT, RUNE_ATTACH, RUNE_DETACH,
        ENHANCE_BOOST, SIGIL_ATTACH, SIGIL_DETACH, PET_REVIVE, NEXUS_FUSION;

        public boolean equipment() {
            return switch (this) {
                case ENHANCE, REPAIR, TRANSCENDENCE, ENCHANT, RUNE_ATTACH, RUNE_DETACH -> true;
                default -> false;
            };
        }

        public boolean batch() { return this == ENHANCE || this == REPAIR || this == ENCHANT; }
    }

    public record Orb(Type type, JsonObject master, JsonObject effect) {
        public String id() { return text(master, "id"); }
        public String name() { return text(master, "name"); }
        public String enchantOperation() { return text(effect, "enchantOperation"); }
    }

    public record Target(UUID id, JsonObject master, JsonObject instance, boolean equipped) {
        public String itemId() { return text(master, "id"); }
        public String name() { return text(master, "name"); }
        public JsonObject equipment() { return object(master, "equipment"); }
        public int level() { return number(instance, "enhanceLevel"); }
        public int rank() { return number(instance, "transcendenceRank"); }
    }

    public record Plan(Orb orb, Target target, JsonObject detail, int value, long gold,
                       Map<String, Long> materials, BigDecimal baseRate, BigDecimal rate, int boosts,
                       Function<RandomGenerator, JsonArray> enchantMutation) {
        public String failAction() { return text(detail, "failAction"); }
        public String transitionName() {
            String name = text(detail, "name");
            return name.isEmpty() ? "次の状態" : name;
        }
    }

    public record RuneChoice(String itemId, Integer slot, JsonObject master) {}

    public record Mutation(JsonObject equipment, boolean enhancementSucceeded, String returnedRune) {}

    public static Orb from(JsonObject master) {
        if (!"orb".equalsIgnoreCase(text(master, "category"))) return null;
        var effect = object(object(master, "orb"), "effect");
        try {
            return new Orb(Type.valueOf(text(effect, "type").toUpperCase(Locale.ROOT)), master, effect);
        } catch (IllegalArgumentException missing) {
            return null;
        }
    }

    public static Plan plan(Orb orb, Target target, MasterData.Snapshot masters, int boostLimit) {
        if (target.equipment() == null) return null;
        return switch (orb.type()) {
            case ENHANCE -> enhancement(orb, target, boostLimit);
            case REPAIR -> repair(orb, target);
            case TRANSCENDENCE -> transcendence(orb, target);
            case ENCHANT -> enchant(orb, target, masters);
            case RUNE_ATTACH -> hasRuneSlot(target)
                    ? simple(orb, target, null, 0, 0, Map.of()) : null;
            case RUNE_DETACH -> objects(target.instance(), "runes").isEmpty()
                    ? null : simple(orb, target, null, 0, 0, Map.of());
            default -> null;
        };
    }

    private static Plan enhancement(Orb orb, Target target, int boostLimit) {
        if (!matchesSlot(orb, target, false) || !matchesRank(orb, target.rank())) return null;
        int max = enhanceCap(target);
        if (target.level() < 0 || target.level() >= max) return null;
        int next = target.level() + 1;
        var detail = enhanceLevels(target).stream()
                .filter(level -> number(level, "level") == next).findFirst().orElse(null);
        if (detail == null) return null;
        BigDecimal base = decimal(detail, "successRate", BigDecimal.ONE).max(BigDecimal.ZERO).min(BigDecimal.ONE);
        double rateValue = base.doubleValue();
        if (rateValue == (double) (float) rateValue) base = new BigDecimal(Float.toString((float) rateValue));
        int needed = BigDecimal.ONE.subtract(base).divide(BOOST_RATE, 0, RoundingMode.CEILING).intValueExact();
        int boosts = Math.min(needed, Math.clamp(boostLimit, 0, MAX_BOOST));
        BigDecimal rate = base.add(BOOST_RATE.multiply(BigDecimal.valueOf(boosts))).min(BigDecimal.ONE);
        return new Plan(orb, target, detail, next, saleCost(orb), Map.of(), base, rate, boosts, null);
    }

    private static Plan repair(Orb orb, Target target) {
        if (!matchesSlot(orb, target, true) || !matchesRank(orb, target.rank())) return null;
        if (!present(target.instance(), "durabilityValue")) return null;
        int max = number(target.instance(), "durabilityMax");
        int durability = number(target.instance(), "durabilityValue");
        if (max <= 0 || durability < 0 || durability >= max) return null;
        boolean full = bool(orb.effect(), "repairFull");
        int repaired = full ? max - durability : Math.min(max - durability, number(orb.effect(), "repairAmount"));
        return repaired > 0 ? simple(orb, target, null, repaired, saleCost(orb), Map.of()) : null;
    }

    private static Plan transcendence(Orb orb, Target target) {
        var next = transitions(target).stream().filter(row -> number(row, "rank") > target.rank())
                .findFirst().orElse(null);
        if (next == null || !present(orb.effect(), "rank")) return null;
        int rank = number(next, "rank");
        boolean current = "CURRENT".equalsIgnoreCase(text(orb.effect(), "rankBasis"));
        if (!matchesRank(orb, current ? target.rank() : rank)
                || target.level() < enhanceCap(target)
                || target.level() < number(next, "requiredEnhanceLevel")) return null;
        var materials = new LinkedHashMap<String, Long>();
        for (var row : objects(next, "requiredMaterials")) {
            String id = reference(text(row, "itemId"));
            long amount = count(row, "amount");
            if (!id.isBlank() && amount > 0) materials.merge(id, amount, Math::addExact);
        }
        long gold = Math.addExact(saleCost(orb), Math.max(0, count(next, "requiredCurrency")));
        return simple(orb, target, next, rank, gold, Map.copyOf(materials));
    }

    private static Plan enchant(Orb orb, Target target, MasterData.Snapshot masters) {
        var master = masters.enchant(reference(text(orb.effect(), "enchantMasterId")));
        var mutation = OrbEnchantments.plan(orb.enchantOperation(), target, master);
        return mutation == null ? null
                : new Plan(orb, target, null, 0, 0, Map.of(), BigDecimal.ZERO, BigDecimal.ZERO, 0, mutation);
    }

    private static Plan simple(Orb orb, Target target, JsonObject detail, int value, long gold, Map<String, Long> materials) {
        return new Plan(orb, target, detail, value, gold, materials, BigDecimal.ZERO, BigDecimal.ZERO, 0, null);
    }

    public static Mutation apply(Plan plan, RuneChoice rune, RandomGenerator random) {
        var next = plan.target().instance().deepCopy();
        boolean succeeded = false;
        String returned = null;
        switch (plan.orb().type()) {
            case ENHANCE -> {
                succeeded = plan.rate().compareTo(BigDecimal.ONE) >= 0 || random.nextDouble() < plan.rate().doubleValue();
                var target = plan.target();
                int level = succeeded ? plan.value() : switch (plan.failAction()) {
                    case "SET_LEVEL" -> present(plan.detail(), "failTargetLevel")
                            ? Math.clamp(number(plan.detail(), "failTargetLevel"), 0,
                                    enhanceCap(target))
                            : target.level();
                    case "DECREASE_ONE" -> Math.max(0, target.level() - 1);
                    default -> target.level();
                };
                updateEnhanceLevel(next, target, level);
            }
            case REPAIR -> next.addProperty("durabilityValue", number(next, "durabilityValue") + plan.value());
            case TRANSCENDENCE -> next.addProperty("transcendenceRank", plan.value());
            case ENCHANT -> next.add("enchants", plan.enchantMutation().apply(random));
            case RUNE_ATTACH -> {
                if (rune == null || !canAttach(plan.target(), rune.master())) return null;
                var attached = array(next, "runes");
                var entry = new JsonObject();
                entry.addProperty("runeId", UUID.randomUUID().toString());
                entry.addProperty("slotIndex", nextRuneSlot(plan.target()));
                entry.addProperty("itemId", rune.itemId());
                attached.add(entry);
                next.add("runes", attached);
            }
            case RUNE_DETACH -> {
                if (rune == null || rune.slot() == null) return null;
                var attached = array(next, "runes");
                var selected = objects(next, "runes").stream().filter(row -> number(row, "slotIndex") == rune.slot()
                        && rune.itemId().equals(text(row, "itemId"))).findFirst().orElse(null);
                if (selected == null || !attached.remove(selected)) return null;
                returned = rune.itemId();
            }
            default -> { return null; }
        }
        return new Mutation(next, succeeded, returned);
    }

    public static boolean canAttach(Target target, JsonObject runeMaster) {
        var rune = object(runeMaster, "rune");
        if (rune == null || !hasRuneSlot(target) || target.level() < number(rune, "requiredEnhanceLevel")) return false;
        String slot = text(target.equipment(), "slot"), tag = text(target.equipment(), "tag");
        var tags = strings(rune, "targetTags");
        return strings(rune, "targetSlots").stream().anyMatch(s -> s.equalsIgnoreCase("ANY") || s.equalsIgnoreCase(slot))
                && (tags.isEmpty() || tags.contains(tag));
    }

    public static List<RuneChoice> attachedRunes(Target target, MasterData.Snapshot masters) {
        return objects(target.instance(), "runes").stream()
                .sorted(Comparator.comparingInt(rune -> number(rune, "slotIndex")))
                .map(row -> {
                    String id = text(row, "itemId");
                    return new RuneChoice(id, number(row, "slotIndex"), id.isBlank() ? null : masters.item(id));
                })
                .filter(rune -> rune.master() != null)
                .toList();
    }

    private static boolean hasRuneSlot(Target target) {
        return object(target.equipment(), "rune") != null && nextRuneSlot(target) >= 0;
    }

    private static int nextRuneSlot(Target target) {
        var slots = objects(target.instance(), "runes").stream().map(row -> number(row, "slotIndex")).toList();
        int limit = number(target.instance(), "runeMaxSlots");
        if (slots.size() >= limit) return -1;
        for (int slot = 0; slot < limit; slot++) if (!slots.contains(slot)) return slot;
        return -1;
    }

    static int effectiveMax(Target target, String section, String field, String override) {
        int max = number(object(target.equipment(), section), field);
        for (var row : transitions(target)) {
            if (number(row, "rank") > target.rank()) break;
            var overrides = object(object(row, "overrides"), section);
            if (present(overrides, field)) max = number(overrides, field);
            else if (present(row, override)) max = number(row, override);
        }
        return Math.max(0, max);
    }

    private static List<JsonObject> transitions(Target target) {
        return objects(target.equipment(), "transcendence").stream()
                .sorted(Comparator.comparingInt(row -> number(row, "rank"))).toList();
    }

    private static int enhanceCap(Target target) {
        return effectiveMax(target, "enhance", "maxLevel", "overridesEnhanceMaxLevel");
    }

    private static List<JsonObject> enhanceLevels(Target target) {
        return objects(object(target.equipment(), "enhance"), "levels");
    }

    /** 現在の超越上限まで、1 から連続する強化定義の最大値を返す。 */
    public static int reachableEnhanceLevel(Target target) {
        int cap = enhanceCap(target);
        int reachable = 0;
        var levels = enhanceLevels(target).stream().mapToInt(row -> number(row, "level")).distinct().sorted().toArray();
        for (int level : levels) {
            if (level <= reachable) continue;
            if (level > cap || (long) level != (long) reachable + 1) break;
            reachable = level;
        }
        return reachable;
    }

    /** 装備の個体情報を保ち、強化値と累積耐久補正を反映したコピーを返す。 */
    public static JsonObject withEnhanceLevel(Target target, int level) {
        var next = target.instance().deepCopy();
        updateEnhanceLevel(next, target, level);
        return next;
    }

    private static void updateEnhanceLevel(JsonObject next, Target target, int level) {
        if (level == target.level()) return;
        long delta = durabilityBonus(target, level) - durabilityBonus(target, target.level());
        next.addProperty("enhanceLevel", level);
        // 耐久を持たない個体の null は差分がない限り保持する。
        if (delta == 0) return;
        int max = Math.toIntExact(Math.max(0L, number(next, "durabilityMax") + delta));
        int value = (int) Math.clamp(number(next, "durabilityValue") + delta, 0L, max);
        next.addProperty("durabilityMax", max);
        next.addProperty("durabilityValue", value);
    }

    private static long durabilityBonus(Target target, int level) {
        return enhanceLevels(target).stream()
                .filter(row -> number(row, "level") <= level).mapToLong(row -> count(row, "durabilityBonus")).sum();
    }

    private static boolean matchesSlot(Orb orb, Target target, boolean allowAny) {
        var slots = strings(orb.effect(), "targetSlots");
        return allowAny && slots.isEmpty() || slots.contains(text(target.equipment(), "slot"));
    }

    private static boolean matchesRank(Orb orb, int rank) {
        if (!present(orb.effect(), "rank")) return true;
        int expected = number(orb.effect(), "rank");
        return "AT_MOST".equalsIgnoreCase(text(orb.effect(), "rankMode")) ? rank <= expected : rank == expected;
    }

    private static long saleCost(Orb orb) {
        return bool(orb.effect(), "chargeSaleValue") ? Math.max(0, count(orb.master(), "saleValue")) : 0;
    }

    static String reference(String value) {
        return value.substring(value.indexOf(':') + 1).trim();
    }

    static JsonObject object(JsonObject root, String field) {
        return root != null && root.get(field) instanceof JsonObject value ? value : null;
    }

    static JsonArray array(JsonObject root, String field) {
        return root != null && root.get(field) instanceof JsonArray value ? value : new JsonArray();
    }

    static List<JsonObject> objects(JsonObject root, String field) {
        return array(root, field).asList().stream().filter(JsonElement::isJsonObject).map(JsonElement::getAsJsonObject).toList();
    }

    static List<String> strings(JsonObject root, String field) {
        return array(root, field).asList().stream().filter(JsonElement::isJsonPrimitive).map(JsonElement::getAsString).toList();
    }

    public static String text(JsonObject root, String field) {
        return present(root, field) ? root.get(field).getAsString() : "";
    }

    public static int number(JsonObject root, String field) {
        return present(root, field) ? root.get(field).getAsInt() : 0;
    }

    private static long count(JsonObject root, String field) {
        return present(root, field) ? root.get(field).getAsLong() : 0;
    }

    static boolean bool(JsonObject root, String field) {
        return present(root, field) && root.get(field).getAsBoolean();
    }

    private static BigDecimal decimal(JsonObject root, String field, BigDecimal fallback) {
        return present(root, field) ? root.get(field).getAsBigDecimal() : fallback;
    }

    private static boolean present(JsonObject root, String field) {
        return root != null && root.get(field) instanceof com.google.gson.JsonPrimitive;
    }
}
