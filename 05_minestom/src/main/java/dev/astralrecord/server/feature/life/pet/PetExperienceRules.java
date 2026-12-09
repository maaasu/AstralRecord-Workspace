package dev.astralrecord.server.feature.life.pet;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;

/** The client computes unmodified activity EXP; the server API owns individual growth and level-ups. */
record PetExperienceRules(double base, double quadratic, int tierInterval, double tierBonus, List<Double> wave,
                          int milestoneInterval, double milestoneBase, double milestoneLinear,
                          Gain combat, Gain gathering) {
    record Gain(double base, double perLevel) {
        long experience(int level) { return checked(base + perLevel * Math.max(1, level)); }
    }
    record Progress(long current, long required, double ratio, boolean maxed) {}

    static PetExperienceRules parse(JsonObject root) {
        var wave = new ArrayList<Double>();
        for (var sample : PetData.array(root, "wave")) {
            if (!sample.isJsonPrimitive() || !sample.getAsJsonPrimitive().isNumber()
                    || !Double.isFinite(sample.getAsDouble())) {
                wave.clear();
                break;
            }
            wave.add(sample.getAsDouble());
        }
        return new PetExperienceRules(number(root, "base", 500), number(root, "quadratic", 120),
                (int) number(root, "tierInterval", 10), number(root, "tierBonus", 850), List.copyOf(wave),
                (int) number(root, "milestoneInterval", 5), number(root, "milestoneBase", 600),
                number(root, "milestoneLinear", 80), gain(root, "combatGain", 50, 25),
                gain(root, "gatheringGain", 20, 10));
    }

    Progress progress(int level, long current, int ceiling) {
        if (ceiling < 1 || level < 1) return null;
        if (level >= ceiling) return new Progress(0, 0, 1, true);
        if (wave.isEmpty() || tierInterval < 1 || milestoneInterval < 1) return null;
        double milestone = level % milestoneInterval == 0 ? milestoneBase + milestoneLinear * level : 0d;
        try {
            long required = checked(base + level * (double) level * quadratic + level / tierInterval * tierBonus
                    + wave.get((level - 1) % wave.size()) + milestone);
            long excess = Math.clamp(current, 0, required);
            return new Progress(excess, required, required == 0 ? 1d : excess / (double) required, false);
        } catch (ArithmeticException invalid) {
            return null;
        }
    }

    private static Gain gain(JsonObject root, String key, double base, double perLevel) {
        var row = PetData.object(root, key);
        return new Gain(number(row, "base", base), number(row, "perLevel", perLevel));
    }

    private static double number(JsonObject root, String name, double fallback) {
        var value = root.get(name);
        if (value == null) return fallback;
        return value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() ? value.getAsDouble() : Double.NaN;
    }

    private static long checked(double amount) {
        if (!Double.isFinite(amount) || amount < 0 || amount >= Long.MAX_VALUE)
            throw new ArithmeticException("Pet experience exceeds the supported range");
        return (long) Math.floor(amount);
    }
}
