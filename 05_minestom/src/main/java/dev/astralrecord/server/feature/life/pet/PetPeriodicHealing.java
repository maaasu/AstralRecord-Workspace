package dev.astralrecord.server.feature.life.pet;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;

/** Paper の定期回復。効果の係数だけを決め、実際の回復は共通リソースへ委ねる。 */
final class PetPeriodicHealing {
    enum Pool { HP, MP, ENERGY, ALL }
    record Skill(String id, String name, Pool pool, double ratio, double chance, long cooldownMillis, int durationTicks) {}
    record Recovery(String name, Pool pool, double ratio) {}

    private PetPeriodicHealing() {}

    static Map<String, Skill> parse(JsonElement input) {
        if (input == null || !input.isJsonArray()) return Map.of();
        var found = new LinkedHashMap<String, Skill>();
        for (var raw : input.getAsJsonArray()) {
            if (!raw.isJsonObject()) continue;
            var row = raw.getAsJsonObject();
            if (!"PERIODIC".equals(PetData.text(row, "trigger", ""))) continue;
            Pool pool = switch (PetData.text(row, "effect", "")) {
                case "HEAL_HP" -> Pool.HP;
                case "HEAL_MP" -> Pool.MP;
                case "HEAL_ENERGY" -> Pool.ENERGY;
                case "HEAL_ALL" -> Pool.ALL;
                default -> null;
            };
            String id = PetData.text(row, "id", "");
            if (pool == null || id.isBlank()) continue;
            double ratio = number(row, "value", 0d);
            double chance = number(row, "chance", 1d);
            double cooldown = number(row, "cooldownSeconds", 10d);
            double duration = number(row, "durationSeconds", 0d);
            if (!(ratio > 0 && ratio <= 1 && chance >= 0 && chance <= 1 && cooldown > 0 && cooldown <= 3600
                    && duration >= 0 && duration <= 60)) continue;
            var skill = new Skill(id, PetData.text(row, "name", "ペットスキル"), pool, ratio, chance,
                    Math.max(250, (long) (cooldown * 1000d)),
                    (int) (duration * 20d));
            if (found.putIfAbsent(id, skill) != null) throw new IllegalArgumentException("Duplicate pet healing skill");
        }
        return Map.copyOf(found);
    }

    static final class State {
        private final Map<String, Long> readyAt = new HashMap<>();

        void restore(String id, long until) { readyAt.merge(id, until, Math::max); }
        private final Map<String, Pulse> pulses = new HashMap<>();
        private long nextScan = Long.MIN_VALUE;

        void tick(long tick, long nowMillis, Map<String, Skill> definitions, List<String> learned, double support,
                  BooleanSupplier available, DoubleSupplier random, Consumer<Recovery> recover) {
            if (!available.getAsBoolean()) {
                pulses.clear();
                return;
            }
            var active = pulses.entrySet().iterator();
            while (active.hasNext()) {
                var entry = active.next();
                var pulse = entry.getValue();
                if (tick >= pulse.until() || !learned.contains(entry.getKey()) || !definitions.containsKey(entry.getKey())) {
                    active.remove();
                } else if (tick >= pulse.next()) {
                    recover.accept(pulse.recovery());
                    entry.setValue(new Pulse(pulse.recovery(), tick + 20, pulse.until()));
                }
            }
            if (tick < nextScan) return;
            nextScan = tick + 20;
            for (var id : learned) {
                var skill = definitions.get(id);
                if (skill == null || readyAt.getOrDefault(id, Long.MIN_VALUE) > nowMillis
                        || random.getAsDouble() >= skill.chance()) continue;
                double amount = skill.ratio() * (1 + support);
                if (!Double.isFinite(amount) || amount <= 0) continue;
                Recovery recovery = new Recovery(skill.name(), skill.pool(), amount);
                recover.accept(recovery);
                readyAt.put(id, nowMillis + skill.cooldownMillis());
                if (skill.pool() == Pool.ALL && skill.durationTicks() > 20)
                    pulses.put(id, new Pulse(recovery, tick + 20, tick + skill.durationTicks()));
            }
        }
    }

    private record Pulse(Recovery recovery, long next, long until) {}

    private static double number(JsonObject row, String key, double fallback) {
        var value = row.get(key);
        if (value == null) return fallback;
        return value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() ? value.getAsDouble() : Double.NaN;
    }
}
