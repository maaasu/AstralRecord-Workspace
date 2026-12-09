package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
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
import java.util.LinkedHashSet;
import java.util.Set;

/** 着弾時の状態を参照し、承認された比率で二属性へ分ける。 */
public final class SplitElementImpactProgram {
    public static final String ID = "sharpshooter_thermal_break";
    public static final String HOOK = "compileSplitElementImpact";

    public record Plan(double range, double speed, double padding, double baseRatio, double conditionBonus,
                       int grantTicks, Set<String> matchAny, double fire, double ice) {
        public Plan { matchAny = Set.copyOf(matchAny); }
    }

    private final Set<String> matchAny;
    private final double fire;
    private final double ice;

    private SplitElementImpactProgram(Set<String> matchAny, double fire, double ice) {
        this.matchAny = Set.copyOf(matchAny);
        this.fire = fire;
        this.ice = ice;
    }

    public static SplitElementImpactProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var root = object(reader, 3);
            if (reader.peek() != JsonToken.END_DOCUMENT || !root.keySet().equals(
                    Set.of("version", "operation", "projectile", "damage", "inherited", "presentation"))
                    || !new JsonPrimitive(1).equals(root.get("version"))
                    || !text(root, "operation", "rangedSplitElementImpact")
                    || !fixed(root.get("projectile"), "range", "range", "speed", "projectileSpeed",
                            "padding", "projectileHitRadius", "trajectory", "straight", "collision", "firstEntityOrBlock")
                    || !fixed(root.get("inherited"), "anchor", "effectiveMobImpact", "target", "sameLivingTarget",
                            "multiplier", "inheritanceMastery", "grant", "commonGrantOnceOnAcceptedCast")
                    || !fixed(root.get("presentation"), "style", "thermalParadox", "impact", "entityOrBlock")
                    || !(root.get("damage") instanceof JsonObject damage)
                    || !damage.keySet().equals(Set.of("attack", "base", "conditionBonus", "matchAny", "split"))
                    || !text(damage, "attack", "RANGED") || !text(damage, "base", "damageRatio")
                    || !text(damage, "conditionBonus", "statusBonusRatio")
                    || !(damage.get("matchAny") instanceof JsonArray match)
                    || !(damage.get("split") instanceof JsonObject split)
                    || !split.keySet().equals(Set.of("FIRE", "ICE"))) throw invalid("宣言の形式");
            var conditions = new LinkedHashSet<String>();
            for (var element : match) {
                if (!(element instanceof JsonPrimitive scalar) || !scalar.isString()
                        || !Set.of("BURNING", "FROZEN").contains(scalar.getAsString())
                        || !conditions.add(scalar.getAsString())) throw invalid("特効の状態");
            }
            double fire = number(split, "FIRE"), ice = number(split, "ICE");
            if (conditions.isEmpty() || !in(fire, 0d, 1d) || !in(ice, 0d, 1d)
                    || Math.abs(fire + ice - 1d) > 1e-10) throw invalid("合計が1になる属性比率");
            return new SplitElementImpactProgram(conditions, fire, ice);
        } catch (IllegalStateException | IllegalArgumentException malformed) {
            throw new IOException("交差属性射撃の宣言が不正です", malformed);
        }
    }

    public Plan resolve(JsonObject params) {
        if (params == null) return null;
        double range = number(params, "range"), speed = number(params, "projectileSpeed");
        double padding = number(params, "projectileHitRadius"), base = number(params, "damageRatio");
        double bonus = number(params, "statusBonusRatio"), grant = number(params, "inheritanceDurationTicks");
        if (!in(range, .01, 128) || !in(speed, .01, 10) || !in(padding, .01, 4)
                || !in(base, .01, 40) || !in(bonus, 0, 40)
                || !in(grant, 1, 72_000) || grant != Math.rint(grant)) return null;
        return new Plan(range, speed, padding, base, bonus, (int) grant, matchAny, fire, ice);
    }

    public void validateMaster(SkillDefinition skill, InheritanceMasteryProgram.Plan mastery) throws IOException {
        if (skill == null || !ID.equals(skill.implementationId()) || skill.passive()
                || skill.maxLevel() < 1 || skill.maxLevel() > 200) throw invalid("スキル定義");
        for (var rule : mastery.rules())
            if (ID.equals(rule.sourceSkillId()) && (!rule.consumeSourceSkillResources() || rule.extraCount() != 0
                    || rule.gate() != InheritanceMasteryProgram.ImpactGate.EFFECTIVE_LIVE_TARGET))
                throw invalid("継承の有効命中・資源消費条件");
        try {
            for (int level = 1; level <= skill.maxLevel(); level++) {
                var learned = new CharacterState.Skill(skill.id(), level);
                if (resolve(skill.resolve(learned, ignored -> null).params()) == null) throw invalid("レベル " + level);
            }
        } catch (IllegalArgumentException | IllegalStateException malformed) {
            throw new IOException("交差属性射撃のマスタが不正です", malformed);
        }
    }

    private static JsonObject object(JsonReader reader, int remaining) throws IOException {
        if (remaining <= 0) throw invalid("宣言の深さ");
        var result = new JsonObject();
        reader.beginObject();
        while (reader.hasNext()) {
            var name = reader.nextName();
            if (result.has(name)) throw invalid(name);
            result.add(name, switch (reader.peek()) {
                case BEGIN_OBJECT -> object(reader, remaining - 1);
                case BEGIN_ARRAY -> {
                    var values = new JsonArray();
                    reader.beginArray();
                    while (reader.hasNext()) {
                        if (values.size() >= 2 || reader.peek() != JsonToken.STRING) throw invalid(name);
                        values.add(reader.nextString());
                    }
                    reader.endArray();
                    yield values;
                }
                case NUMBER -> new JsonPrimitive(new BigDecimal(reader.nextString()));
                case STRING -> new JsonPrimitive(reader.nextString());
                default -> throw invalid(name);
            });
        }
        reader.endObject();
        return result;
    }

    private static boolean fixed(JsonElement element, String... keys) {
        if (!(element instanceof JsonObject object) || object.size() != keys.length / 2) return false;
        for (int i = 0; i < keys.length; i += 2)
            if (!text(object, keys[i], keys[i + 1])) return false;
        return true;
    }

    private static boolean text(JsonObject row, String key, String expected) {
        return new JsonPrimitive(expected).equals(row.get(key));
    }

    private static double number(JsonObject params, String key) {
        return params.get(key) instanceof JsonPrimitive value && value.isNumber() ? value.getAsDouble() : Double.NaN;
    }
    private static boolean in(double value, double min, double max) { return value >= min && value <= max; }
    private static IOException invalid(String field) { return new IOException("交差属性射撃の設定が不正です: " + field); }
}
