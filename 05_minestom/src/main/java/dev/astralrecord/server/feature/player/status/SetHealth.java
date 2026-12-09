package dev.astralrecord.server.feature.player.status;

import com.google.gson.JsonObject;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/** セット効果のうち、最大HPに影響する2種類だけを従来版の順序で集計する。 */
final class SetHealth {
    private SetHealth() {}

    static void count(Map<String, Integer> sets, EquipmentHealth piece) {
        if (!piece.setId().isEmpty()) sets.merge(piece.setId(), 1, Integer::sum);
    }

    static EquipmentHealth.Bonus calculate(Map<String, Integer> counts, Function<String, JsonObject> lookup,
                                           double baseHealth, double baseVitality) {
        double health = 0, vitality = 0;
        for (var entry : counts.entrySet()) {
            var definition = lookup.apply(entry.getKey());
            if (definition == null) continue;
            for (var row : definition.getAsJsonArray("pieces")) {
                var piece = row.getAsJsonObject();
                int threshold = piece.get("count").getAsInt();
                if (threshold <= 0 || threshold > entry.getValue()) continue;
                for (var raw : piece.getAsJsonArray("stats")) {
                    var stat = raw.getAsJsonObject();
                    String status = stat.get("status").getAsString().strip().replace('-', '_').replace(' ', '_')
                            .toUpperCase(Locale.ROOT);
                    if (!"MAX_HEALTH".equals(status) && !"VITALITY".equals(status)) continue;
                    double value = firstNumber(stat.get("value").getAsString());
                    String type = stat.get("type").getAsString();
                    if ("SCALAR".equalsIgnoreCase(type)) {
                        value *= "MAX_HEALTH".equals(status) ? baseHealth : baseVitality;
                    } else if (!"FLAT".equalsIgnoreCase(type)) continue;
                    if ("MAX_HEALTH".equals(status)) health += value;
                    else vitality += value;
                }
            }
        }
        return new EquipmentHealth.Bonus(new EquipmentHealth.Range(health, health),
                new EquipmentHealth.Range(vitality, vitality));
    }

    private static double firstNumber(String input) {
        try {
            double first = Double.parseDouble(input.split("~", 2)[0].strip());
            return Double.isFinite(first) ? first : 0;
        } catch (NumberFormatException invalid) {
            return 0;
        }
    }
}
