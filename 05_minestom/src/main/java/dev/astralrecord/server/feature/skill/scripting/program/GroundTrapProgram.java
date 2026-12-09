package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.JsonObject;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.skill.SkillDefinition;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Map;

/** 位置を固定した遅延範囲効果を、承認宣言と解決済みマスタから組み立てる。 */
public final class GroundTrapProgram {
    public static final String ID = "sharpshooter_glacial_trap";
    public static final String HOOK = "compileGroundTrap";
    private static final Object TICKS = new Object();
    private static final Map<String, Object> SCHEMA = Map.of(
            "version", 1, "operation", "delayedGroundTrap", "presentation", "frostTrap",
            "direct", Map.of("anchor", "groundUnderAim", "range", "range"),
            "inherited", Map.of("anchor", "effectiveMobImpact", "multiplier", "inheritanceMastery",
                    "grant", "commonGrantOnceOnAcceptedCast"),
            "field", Map.of("attack", "RANGED", "element", "ICE", "selection", "visibleSphere", "radius", "radius",
                    "maxTargets", "maxTargets", "damage", "damageRatio", "armTicks", TICKS,
                    "condition", Map.of("type", "FROZEN", "chance", "conditionChance",
                            "durationTicks", "conditionTicks", "gate", "nonEvadedHpOrShieldDamage")),
            "lifecycle", Map.of("anchor", "fixedInCapturedInstance", "cancel", "ownerLeavesOrDies"));

    public record Plan(double range, double radius, int maxTargets, double damage,
                       double chance, int durationTicks, int armTicks, int grantTicks) {}

    private final int armTicks;

    private GroundTrapProgram(int armTicks) { this.armTicks = armTicks; }

    public Plan resolve(JsonObject values) {
        if (values == null) return null;
        double range = number(values, "range"), radius = number(values, "radius"), damage = number(values, "damageRatio");
        double targets = number(values, "maxTargets"), chance = number(values, "conditionChance");
        double duration = number(values, "conditionTicks"), grant = number(values, "inheritanceDurationTicks");
        if (!in(range, .01, 128) || !in(radius, .01, 64) || !in(damage, .01, 40) || !in(chance, 0, 100)
                || !integer(targets, 10) || !integer(duration, 600) || !integer(grant, 72_000)) return null;
        return new Plan(range, radius, (int) targets, damage, chance, (int) duration, armTicks, (int) grant);
    }

    public void validateMaster(SkillDefinition definition, InheritanceMasteryProgram.Plan mastery) throws IOException {
        if (definition == null || !ID.equals(definition.implementationId()) || definition.passive()
                || definition.maxLevel() < 1 || definition.maxLevel() > 200) throw invalid("スキル定義");
        for (var rule : mastery.rules()) {
            if (ID.equals(rule.sourceSkillId()) && (!rule.consumeSourceSkillResources() || rule.extraCount() != 0
                    || rule.gate() != InheritanceMasteryProgram.ImpactGate.EFFECTIVE_LIVE_TARGET))
                throw invalid("継承の心得に必要な有効命中・資源消費条件");
        }
        try {
            for (int level = 1; level <= definition.maxLevel(); level++) {
                var learned = new CharacterState.Skill(definition.id(), level);
                if (resolve(definition.resolve(learned, ignored -> null).params()) == null) throw invalid("レベル " + level);
            }
        } catch (IllegalArgumentException | IllegalStateException malformed) {
            throw new IOException("遅延トラップのマスタが不正です", malformed);
        }
    }

    public static GroundTrapProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var ticks = new int[1];
            match(reader, SCHEMA, "宣言", ticks);
            if (ticks[0] == 0 || reader.peek() != JsonToken.END_DOCUMENT) throw invalid("宣言の過不足");
            return new GroundTrapProgram(ticks[0]);
        } catch (IllegalStateException | IllegalArgumentException | ArithmeticException malformed) {
            throw new IOException("遅延トラップの宣言が不正です", malformed);
        }
    }

    private static void match(JsonReader reader, Object expected, String key, int[] ticks) throws IOException {
        if (expected instanceof Map<?, ?> map) {
            var seen = new HashSet<String>();
            reader.beginObject();
            while (reader.hasNext()) {
                String name = reader.nextName();
                if (!seen.add(name)) throw invalid(name);
                match(reader, map.get(name), name, ticks);
            }
            reader.endObject();
            if (seen.size() != map.size()) throw invalid(key);
        } else if (expected instanceof String string) {
            if (reader.peek() != JsonToken.STRING || !string.equals(reader.nextString())) throw invalid(key);
        } else if (expected == TICKS || expected instanceof Integer) {
            if (reader.peek() != JsonToken.NUMBER) throw invalid(key);
            int value = new BigDecimal(reader.nextString()).intValueExact();
            if (expected instanceof Integer version) {
                if (value != version) throw invalid(key);
            } else {
                if (value < 1 || value > 80) throw invalid(key);
                ticks[0] = value;
            }
        } else {
            throw invalid(key);
        }
    }

    private static IOException invalid(String key) { return new IOException("遅延トラップの設定が不正です: " + key); }
    private static double number(JsonObject row, String key) {
        var value = row.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()
                ? value.getAsDouble() : Double.NaN;
    }
    private static boolean in(double value, double min, double max) { return value >= min && value <= max; }
    private static boolean integer(double value, int max) { return in(value, 1, max) && value == Math.rint(value); }
}
