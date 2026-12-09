package dev.astralrecord.server.feature.life.pet;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.HashMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.DoubleSupplier;
import java.util.function.Predicate;

/** Paper の追撃・反撃の抽選。基本攻撃、補助効果、通常起動から独立した状態。 */
final class PetStrikeTriggers {
    enum Trigger { OWNER_HIT, OWNER_DODGE }

    record Skill(String id, Trigger trigger, double ratio, double chance, long cooldownMillis, int hitCount,
                 int attackCount) {}

    static Map<String, Skill> parseSkills(JsonElement input) {
        var skills = new LinkedHashMap<String, Skill>();
        if (input == null || !input.isJsonArray()) return Map.of();
        for (var raw : input.getAsJsonArray()) {
            if (!raw.isJsonObject()) continue;
            var entry = raw.getAsJsonObject();
            String id = word(entry.get("id"));
            String trigger = word(entry.get("trigger"));
            String effect = word(entry.get("effect"));
            Trigger type = "FOLLOW_UP".equals(effect) && "OWNER_HIT".equals(trigger) ? Trigger.OWNER_HIT
                    : "COUNTER".equals(effect) && "OWNER_DODGE".equals(trigger) ? Trigger.OWNER_DODGE : null;
            if (type == null || id == null || id.isBlank()) continue;
            double ratio = number(entry, "value", 0);
            double chance = number(entry, "chance", 1);
            double cooldown = number(entry, "cooldownSeconds", 10);
            int hits = positiveInteger(entry, "hitCount");
            int every = positiveInteger(entry, "attackCount");
            if (!Double.isFinite(ratio) || !Double.isFinite(chance) || !Double.isFinite(cooldown)
                    || ratio <= 0 || chance < 0 || chance > 1 || cooldown <= 0 || cooldown >= Long.MAX_VALUE / 1000d
                    || hits <= 0 || every <= 0) continue;
            var skill = new Skill(id, type, ratio, chance, Math.max(250, (long) (cooldown * 1000)), hits, every);
            if (skills.putIfAbsent(id, skill) != null) throw new IllegalArgumentException("Duplicate pet strike skill");
        }
        return Map.copyOf(skills);
    }

    static List<String> learned(JsonElement input) {
        if (input == null || !input.isJsonArray()) return List.of();
        var out = new java.util.ArrayList<String>();
        for (var raw : input.getAsJsonArray()) {
            if (!raw.isJsonObject()) continue;
            String id = word(raw.getAsJsonObject().get("id"));
            if (id != null && !id.isBlank()) out.add(id);
        }
        return out.stream().distinct().toList();
    }

    static final class State {
        private final Map<String, Integer> counters = new HashMap<>();
        private final Map<String, Long> due = new HashMap<>();

        void restore(String id, long until) { due.merge(id, until, Math::max); }

        /** 適用可能な技能だけを処理し、成功した場合にだけクールタイムを確定する。 */
        void attack(Trigger trigger, Map<String, Skill> definitions, List<String> learned, long now,
                    DoubleSupplier random, Predicate<Skill> apply) {
            for (var id : learned) {
                var skill = definitions.get(id);
                if (skill == null || skill.trigger() != trigger || due.getOrDefault(id, Long.MIN_VALUE) > now) continue;
                if (counters.merge(id, 1, Integer::sum) < skill.attackCount()) continue;
                counters.remove(id);
                if (random.getAsDouble() >= skill.chance() || !apply.test(skill)) continue;
                long interval = skill.cooldownMillis();
                due.put(id, now > Long.MAX_VALUE - interval ? Long.MAX_VALUE : now + interval);
            }
        }
    }

    private static String word(JsonElement entry) {
        return entry != null && entry.isJsonPrimitive() && entry.getAsJsonPrimitive().isString() ? entry.getAsString() : null;
    }

    private static double number(JsonObject entry, String key, double fallback) {
        var value = entry.get(key);
        if (value == null) return fallback;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return Double.NaN;
        double number = value.getAsDouble();
        return Double.isFinite(number) ? number : Double.NaN;
    }

    private static int positiveInteger(JsonObject entry, String key) {
        double value = number(entry, key, 1);
        return value >= 1 && value <= 32 && value == Math.rint(value) ? (int) value : 0;
    }
}
