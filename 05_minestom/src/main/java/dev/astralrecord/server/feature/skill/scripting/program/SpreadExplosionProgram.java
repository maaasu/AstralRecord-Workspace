package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.skill.SkillDefinition;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

public final class SpreadExplosionProgram {
    public static final String ID = "sharpshooter_spreading_ambition";
    public static final String HOOK = "compileSpreadExplosion";
    private static final String MUZZLE = "muzzleAdvance";
    private static final String BONUSED = "anyConditionMultiplier";
    private static final String SHOTS = "normalProjectileCount";
    private static final String ANGLE = "normalSpreadAngle";
    private record Bound(double min, double max, boolean integer) {}
    private static final Map<String, Object> SCHEMA = Map.of(
            "version", 1, "operation", "rangedSpreadExplosion", "presentation", "verdantBurst",
            "projectile", Map.of("range", "range", "speed", "projectileSpeed", "padding", "projectileHitRadius",
                    "count", "pelletCount", "angle", "spreadAngle", "trajectory", "straight",
                    MUZZLE, new Bound(0d, 3d, false)),
            "impact", Map.ofEntries(
                    Map.entry("trigger", "firstEntityOrBlockPerProjectile"), Map.entry("onMiss", "none"),
                    Map.entry("recordDirectTarget", "excludeFromItsOwnSplash"),
                    Map.entry("separateProjectilesCanHitSameTarget", true), Map.entry("directDamage", "damageRatio"),
                    Map.entry("explosionDamage", "explosionDamageRatio"), Map.entry("visibleRadius", "explosionRadius"),
                    Map.entry("maxSplashTargets", "maxExplosionTargets"), Map.entry("attack", "RANGED"),
                    Map.entry("element", "NONE"), Map.entry(BONUSED, new Bound(1d, 4d, false))),
            "inherited", Map.of("grant", "commonGrantOnceOnAcceptedCast",
                    SHOTS, new Bound(1d, 5d, true), ANGLE, new Bound(0d, 60d, false),
                    "durationCost", "firstImpactIncludingBlockOrEvade", "onMiss", "keepDuration",
                    "additionalResourceCost", false, "inheritsExplosion", false));

    public record Inherited(int shots, double angle, int grantTicks) {}
    public record Plan(double range, double speed, double padding, int projectileCount, double angle,
                       double muzzleAdvance, double direct, double splash, double radius, int limit,
                       double conditionMultiplier, Inherited inherited) {}

    private final double muzzle;
    private final double conditionMultiplier;
    private final int extraShots;
    private final double extraAngle;

    private SpreadExplosionProgram(double muzzle, double conditionMultiplier, int extraShots, double extraAngle) {
        this.muzzle = muzzle;
        this.conditionMultiplier = conditionMultiplier;
        this.extraShots = extraShots;
        this.extraAngle = extraAngle;
    }

    public Plan resolve(JsonObject p) {
        if (p == null) return null;
        double range = number(p, "range"), speed = number(p, "projectileSpeed"), padding = number(p, "projectileHitRadius");
        double count = number(p, "pelletCount"), angle = number(p, "spreadAngle");
        double direct = number(p, "damageRatio"), splash = number(p, "explosionDamageRatio");
        double radius = number(p, "explosionRadius"), limit = number(p, "maxExplosionTargets");
        double duration = number(p, "inheritanceDurationTicks");
        if (!in(range, .01, 128) || !in(speed, .01, 10) || !in(padding, .01, 4)
                || !oddShots(count) || !in(angle, 0, 60) || !in(direct, .01, 40) || !in(splash, .01, 40)
                || !in(radius, .01, 64) || !integer(limit, 64) || !integer(duration, 72_000)) return null;
        return new Plan(range, speed, padding, (int) count, angle, muzzle, direct, splash, radius,
                (int) limit, conditionMultiplier, new Inherited(extraShots, extraAngle, (int) duration));
    }

    public void validateMaster(SkillDefinition skill, InheritanceMasteryProgram.Plan mastery) throws IOException {
        if (skill == null || !ID.equals(skill.implementationId()) || skill.passive()
                || skill.maxLevel() < 1 || skill.maxLevel() > 200) throw invalid("スキル定義");
        for (var rule : mastery.rules())
            if (ID.equals(rule.sourceSkillId()) && (rule.consumeSourceSkillResources() || rule.extraCount() != 0
                    || rule.gate() != InheritanceMasteryProgram.ImpactGate.ANY_IMPACT)) throw invalid("継承の着弾条件");
        try {
            for (int level = 1; level <= skill.maxLevel(); level++)
                if (resolve(skill.resolve(new CharacterState.Skill(skill.id(), level), ignored -> null).params()) == null)
                    throw invalid("レベル " + level);
        } catch (IllegalArgumentException | IllegalStateException malformed) {
            throw new IOException("拡散射撃のマスタが不正です", malformed);
        }
    }

    public static SpreadExplosionProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var settings = new HashMap<String, Double>();
            expect(reader, SCHEMA, "宣言", settings);
            if (reader.peek() != JsonToken.END_DOCUMENT || settings.size() != 4 || !oddShots(settings.get(SHOTS)))
                throw invalid("宣言の過不足");
            return new SpreadExplosionProgram(settings.get(MUZZLE), settings.get(BONUSED),
                    settings.get(SHOTS).intValue(), settings.get(ANGLE));
        } catch (IllegalArgumentException | IllegalStateException malformed) {
            throw new IOException("拡散射撃の宣言が不正です", malformed);
        }
    }

    private static void expect(JsonReader reader, Object wanted, String name, Map<String, Double> settings) throws IOException {
        if (wanted instanceof Map<?, ?> object) {
            var seen = new HashSet<String>();
            reader.beginObject();
            while (reader.hasNext()) {
                var key = reader.nextName();
                if (!seen.add(key)) throw invalid(key);
                expect(reader, object.get(key), key, settings);
            }
            reader.endObject();
            if (seen.size() != object.size()) throw invalid(name);
        } else if (wanted instanceof String text) {
            if (reader.peek() != JsonToken.STRING || !text.equals(reader.nextString())) throw invalid(name);
        } else if (wanted instanceof Boolean flag) {
            if (reader.peek() != JsonToken.BOOLEAN || flag != reader.nextBoolean()) throw invalid(name);
        } else if (wanted instanceof Integer version) {
            if (reader.peek() != JsonToken.NUMBER
                    || BigDecimal.valueOf(version).compareTo(new BigDecimal(reader.nextString())) != 0) throw invalid(name);
        } else if (wanted instanceof Bound bound) {
            if (reader.peek() != JsonToken.NUMBER) throw invalid(name);
            double value = new BigDecimal(reader.nextString()).doubleValue();
            if (!in(value, bound.min(), bound.max()) || bound.integer() && value != Math.rint(value)) throw invalid(name);
            settings.put(name, value);
        } else {
            throw invalid(name);
        }
    }

    private static double number(JsonObject p, String key) {
        return p.get(key) instanceof JsonPrimitive value && value.isNumber() ? value.getAsDouble() : Double.NaN;
    }
    private static boolean in(double x, double min, double max) { return x >= min && x <= max; }
    private static boolean integer(double x, int max) { return in(x, 1, max) && x == Math.rint(x); }
    private static boolean oddShots(double x) { return integer(x, 5) && ((int) x & 1) != 0; }
    private static IOException invalid(String key) { return new IOException("拡散射撃の設定が不正です: " + key); }
}
