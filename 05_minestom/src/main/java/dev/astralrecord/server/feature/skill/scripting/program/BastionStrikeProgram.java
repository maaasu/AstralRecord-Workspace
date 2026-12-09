package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.astralrecord.server.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 発動条件を候補世代の準備時に読み、被弾スレッドでは検証済みの値だけを使う。 */
public final class BastionStrikeProgram {
    public static final String ID = "swordsman_bastion_strike";
    public static final String HOOK = "compileBastionStrike";
    private static final Map<String, String> POLICY = Map.of(
            "trigger", "livingSourceShieldBreak", "operation", "negateAndRefillOnAimedHit",
            "target", "nearestOnAim", "masterRange", "range", "masterDamageRatio", "damageRatio",
            "masterManaThreshold", "levelFiveRequiredManaRatio", "masterConsumeAllMana", "consumeAllCurrentMana");
    private static final Set<String> NUMBERS = Set.of("version", "reducedManaFromLevel", "earlierManaRatio", "manaEpsilon",
            "legacyRange", "legacyDamageRatio", "legacyReducedManaRatio", "trailSpacing", "soundVolume", "soundPitch");

    private final double earlierManaRatio, manaEpsilon, legacyRange, legacyRatio, legacyReducedMana;
    private final int reducedManaFromLevel;
    private final Cues cues;

    private BastionStrikeProgram(int reducedManaFromLevel, double earlierManaRatio, double manaEpsilon,
                                 double legacyRange, double legacyRatio, double legacyReducedMana, Cues cues) {
        this.reducedManaFromLevel = reducedManaFromLevel;
        this.earlierManaRatio = earlierManaRatio;
        this.manaEpsilon = manaEpsilon;
        this.legacyRange = legacyRange;
        this.legacyRatio = legacyRatio;
        this.legacyReducedMana = legacyReducedMana;
        this.cues = cues;
    }

    public record Cues(double trailSpacing, float soundVolume, float soundPitch) {}
    public record Plan(double range, double ratio, double manaThreshold, double manaEpsilon, boolean consumeAllCurrentMana,
                       Cues cues) {
        public boolean admitsMana(double current, double maximum) {
            return !(maximum <= 0 || !Double.isFinite(current) || current + manaEpsilon < maximum * manaThreshold);
        }

        public double spentMana(double current) {
            return current > 0 && consumeAllCurrentMana ? current : 0;
        }
    }

    public record Published(MasterData.Snapshot master, String generation, BastionStrikeProgram program) {
        public Published {
            Objects.requireNonNull(master);
            if (Objects.requireNonNull(generation).isBlank()) throw new IllegalArgumentException("Blank generation");
            Objects.requireNonNull(program);
        }
        public boolean matches(MasterData.Snapshot expectedMaster, String expectedGeneration) {
            return master == expectedMaster && generation.equals(expectedGeneration);
        }
    }

    public static boolean shieldBreaking(boolean livingSource, double shield, double damageAfterReduction) {
        return livingSource && shield > 0 && damageAfterReduction >= shield;
    }

    public Plan resolve(Resolved skill, int level) {
        var params = skill.params();
        double threshold = level < reducedManaFromLevel ? earlierManaRatio
                : Math.clamp(value(params, POLICY.get("masterManaThreshold"), legacyReducedMana), 0, 1);
        var flag = params.get(POLICY.get("masterConsumeAllMana"));
        return new Plan(value(params, POLICY.get("masterRange"), legacyRange),
                value(params, POLICY.get("masterDamageRatio"), legacyRatio), threshold, manaEpsilon,
                flag instanceof JsonPrimitive primitive && primitive.isBoolean() && primitive.getAsBoolean(), cues);
    }

    public static BastionStrikeProgram parse(String json) throws IOException {
        if (json.length() > 2048) throw new IOException("Bastion Strike declaration is too large");
        try (var in = new JsonReader(new StringReader(json))) {
            in.setStrictness(Strictness.STRICT);
            var transientPolicy = new HashMap<>(POLICY);
            var numbers = new HashMap<String, String>();
            in.beginObject();
            while (in.hasNext()) {
                String key = in.nextName();
                if (NUMBERS.contains(key)) {
                    if (in.peek() != JsonToken.NUMBER || numbers.putIfAbsent(key, in.nextString()) != null)
                        throw new IOException("Invalid Bastion Strike number " + key);
                } else {
                    String expected = transientPolicy.remove(key);
                    if (expected == null || in.peek() != JsonToken.STRING || !expected.equals(in.nextString()))
                        throw new IOException("Unsupported Bastion Strike policy " + key);
                }
            }
            in.endObject();
            if (in.peek() != JsonToken.END_DOCUMENT || !transientPolicy.isEmpty() || !numbers.keySet().equals(NUMBERS)
                    || !"1".equals(numbers.get("version"))) throw new IOException("Incomplete Bastion Strike declaration");
            double level = number(numbers, "reducedManaFromLevel", 1, 5);
            if (level != (int) level) throw new IOException("Bastion Strike level must be integral");
            return new BastionStrikeProgram((int) level, number(numbers, "earlierManaRatio", 0, 1),
                    number(numbers, "manaEpsilon", 0, 0.01), number(numbers, "legacyRange", 0.1, 128),
                    number(numbers, "legacyDamageRatio", 0, 100), number(numbers, "legacyReducedManaRatio", 0, 1),
                    new Cues(number(numbers, "trailSpacing", 0.05, 2),
                            (float) number(numbers, "soundVolume", 0, 4), (float) number(numbers, "soundPitch", 0.01, 4)));
        } catch (IllegalArgumentException | IllegalStateException malformed) {
            throw new IOException("Malformed Bastion Strike declaration", malformed);
        }
    }

    private static double number(Map<String, String> numbers, String key, double minimum, double maximum) throws IOException {
        double value = Double.parseDouble(numbers.get(key));
        if (!Double.isFinite(value) || value < minimum || value > maximum)
            throw new IOException("Out-of-range Bastion Strike number: " + key);
        return value;
    }

    private static double value(JsonObject params, String key, double fallback) {
        if (!(params.get(key) instanceof JsonPrimitive numeric) || !numeric.isNumber()) return fallback;
        double value = numeric.getAsDouble();
        return Double.isFinite(value) ? value : fallback;
    }
}
