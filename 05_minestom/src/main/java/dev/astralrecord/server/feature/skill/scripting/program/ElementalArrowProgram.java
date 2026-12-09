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
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

/** 承認済みの属性矢を、発動時の解決済みマスタ値と組み合わせる。 */
public final class ElementalArrowProgram {
    public static final String FIRE_ID = "sharpshooter_fire_arrow";
    public static final String ICE_ID = "sharpshooter_ice_arrow";
    public static final String HOOK = "compileElementalArrow";
    private static final String GATE = "nonEvadedHpOrShieldDamage";

    public enum Palette {
        FIRE("BURNING", "fireArrow"), ICE("FROZEN", "iceArrow");

        private final String condition;
        private final String presentation;

        Palette(String condition, String presentation) {
            this.condition = condition;
            this.presentation = presentation;
        }

        public String condition() { return condition; }
    }

    public record Inherited(Palette palette, double chance, int conditionTicks, int grantTicks) {}
    public record Plan(double range, double speed, double padding, double damage,
                       double directChance, Inherited inherited) {}

    private static final Map<String, Object> PROJECTILE = Map.of(
            "attack", "RANGED", "trajectory", "straight", "collision", "firstEntityOrBlock",
            "range", "range", "speed", "projectileSpeed", "padding", "projectileHitRadius", "damage", "damageRatio");
    private static final Map<String, Object> DIRECT = Map.of(
            "chance", "conditionChance", "durationTicks", "conditionDurationTicks", "gate", GATE);
    private static final Map<String, Object> INHERITED = Map.of(
            "grant", "commonGrantOnceOnAcceptedCast", "damage", "addToNormalAttack", "extraProjectile", false,
            "durationCost", "firstImpactIncludingBlockOrEvade", "onNoImpact", "keepDuration",
            "additionalResourceCost", false, "chance", "inheritedConditionChance",
            "durationTicks", "conditionDurationTicks", "gate", GATE);

    private final String id;
    private final Palette palette;

    private ElementalArrowProgram(String id, Palette palette) {
        this.id = id;
        this.palette = palette;
    }

    public String id() { return id; }

    public Plan resolve(JsonObject params) {
        if (params == null) return null;
        double range = number(params, "range"), speed = number(params, "projectileSpeed");
        double padding = number(params, "projectileHitRadius"), damage = number(params, "damageRatio");
        double direct = number(params, "conditionChance"), inherited = number(params, "inheritedConditionChance");
        double conditionTicks = number(params, "conditionDurationTicks"), grantTicks = number(params, "inheritanceDurationTicks");
        if (!in(range, .01, 128) || !in(speed, .01, 10) || !in(padding, .01, 4) || !in(damage, .01, 40)
                || !in(direct, 0, 100) || !in(inherited, 0, 100) || !integer(conditionTicks, 1200)
                || !integer(grantTicks, 72_000)) return null;
        return new Plan(range, speed, padding, damage, direct,
                new Inherited(palette, inherited, (int) conditionTicks, (int) grantTicks));
    }

    public void validateMaster(SkillDefinition definition) throws IOException {
        if (definition == null || !id.equals(definition.implementationId()) || definition.passive()
                || definition.maxLevel() < 1 || definition.maxLevel() > 200) throw invalid("スキル定義");
        try {
            for (int level = 1; level <= definition.maxLevel(); level++) {
                var learned = new CharacterState.Skill(definition.id(), level);
                if (resolve(definition.resolve(learned, ignored -> null).params()) == null)
                    throw invalid("レベル " + level);
            }
        } catch (IllegalArgumentException | IllegalStateException malformed) {
            throw new IOException("属性矢のマスタが不正です", malformed);
        }
    }

    public void verifyInheritance(InheritanceMasteryProgram.Plan mastery) throws IOException {
        for (var rule : mastery.rules()) {
            if (!id.equals(rule.sourceSkillId())) continue;
            if (rule.consumeSourceSkillResources() || rule.extraCount() != 0
                    || rule.gate() != InheritanceMasteryProgram.ImpactGate.ANY_IMPACT)
                throw invalid("継承の心得と発動条件が一致しません: " + id);
        }
    }

    public static ElementalArrowProgram parse(String id, String json) throws IOException {
        if (!FIRE_ID.equals(id) && !ICE_ID.equals(id)) throw invalid("未対応の実装ID");
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var expected = Map.of("version", 1, "operation", "rangedElementalArrow",
                    "projectile", PROJECTILE, "direct", DIRECT, "inherited", INHERITED);
            var seen = new HashSet<String>();
            var variants = new HashMap<String, String>();
            reader.beginObject();
            while (reader.hasNext()) {
                String name = reader.nextName();
                if (!seen.add(name)) throw invalid(name);
                if (name.equals("element") || name.equals("condition") || name.equals("presentation")) {
                    if (reader.peek() != JsonToken.STRING) throw invalid(name);
                    variants.put(name, reader.nextString());
                } else {
                    expect(reader, expected.get(name), name);
                }
            }
            reader.endObject();
            if (seen.size() != 8 || variants.size() != 3 || reader.peek() != JsonToken.END_DOCUMENT)
                throw invalid("宣言の過不足");
            Palette palette = Palette.valueOf(variants.get("element"));
            if (!palette.condition.equals(variants.get("condition"))
                    || !palette.presentation.equals(variants.get("presentation"))) throw invalid("属性と演出の組み合わせ");
            return new ElementalArrowProgram(id, palette);
        } catch (IllegalArgumentException | IllegalStateException malformed) {
            throw new IOException("属性矢の宣言が不正です", malformed);
        }
    }

    private static void expect(JsonReader reader, Object value, String key) throws IOException {
        if (value instanceof Map<?, ?> map) {
            var seen = new HashSet<String>();
            reader.beginObject();
            while (reader.hasNext()) {
                String name = reader.nextName();
                if (!seen.add(name)) throw invalid(name);
                expect(reader, map.get(name), name);
            }
            reader.endObject();
            if (seen.size() != map.size()) throw invalid(key);
        } else if (value instanceof String string) {
            if (reader.peek() != JsonToken.STRING || !string.equals(reader.nextString())) throw invalid(key);
        } else if (value instanceof Boolean flag) {
            if (reader.peek() != JsonToken.BOOLEAN || flag != reader.nextBoolean()) throw invalid(key);
        } else if (value instanceof Integer integer) {
            if (reader.peek() != JsonToken.NUMBER
                    || BigDecimal.valueOf(integer).compareTo(new BigDecimal(reader.nextString())) != 0) throw invalid(key);
        } else {
            throw invalid(key);
        }
    }

    private static IOException invalid(String field) { return new IOException("属性矢の宣言またはマスタが不正です: " + field); }
    private static double number(JsonObject params, String key) {
        var value = params.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()
                ? value.getAsDouble() : Double.NaN;
    }
    private static boolean in(double value, double min, double max) { return value >= min && value <= max; }
    private static boolean integer(double value, int max) { return in(value, 1, max) && value == Math.rint(value); }
}
