package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.skill.SkillDefinition;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;

/** 印を付ける霊矢と、印を消費する貫通霊矢の承認済み計画。 */
public final class PhantomMarkArrowProgram {
    public static final String SHADOW = "phantom_archer_shadow_stitch";
    public static final String SOUL = "phantom_archer_soul_pierce";
    public static final String HOOK = "compilePhantomMarkArrow";

    public enum Variant { SHADOW, SOUL }
    public record Plan(Variant variant, double range, double speed, double padding, double damage, int maxHits,
                       double weaknessChance, int weaknessTicks, double markBonus, double conditionBonus) {}

    private final String id;
    private final Variant variant;

    private PhantomMarkArrowProgram(String id, Variant variant) {
        this.id = id;
        this.variant = variant;
    }

    public String id() { return id; }

    public Plan resolve(JsonObject p) {
        if (p == null) return null;
        double range = number(p, "range"), speed = number(p, "projectileSpeed");
        double padding = number(p, "projectileHitRadius"), damage = number(p, "damageRatio");
        if (!in(range, .01, 128) || !in(speed, .01, 10) || !in(padding, .01, 4) || !in(damage, .01, 64))
            return null;
        if (variant == Variant.SHADOW) {
            double chance = number(p, "conditionChance"), duration = number(p, "conditionTicks");
            if (!in(chance, 0, 100) || !integer(duration, 400)) return null;
            return new Plan(variant, range, speed, padding, damage, 1, chance, (int) duration, 0d, 0d);
        }
        double hits = number(p, "maxHits"), mark = number(p, "markDamageRatio"), bonus = number(p, "conditionBonusRatio");
        if (!integer(hits, 8) || !in(mark, 0, 16) || !in(bonus, 0, 16)) return null;
        return new Plan(variant, range, speed, padding, damage, (int) hits, 0d, 0, mark, bonus);
    }

    public void validateMaster(SkillDefinition definition) throws IOException {
        if (definition == null || !id.equals(definition.implementationId()) || definition.passive()
                || definition.maxLevel() < 1 || definition.maxLevel() > 200) throw invalid("スキル定義");
        try {
            for (int level = 1; level <= definition.maxLevel(); level++)
                if (resolve(definition.resolve(new CharacterState.Skill(definition.id(), level), ignored -> null).params()) == null)
                    throw invalid("レベル " + level);
        } catch (IllegalArgumentException | IllegalStateException malformed) {
            throw new IOException("霊矢のマスタが不正です", malformed);
        }
    }

    public static PhantomMarkArrowProgram parse(String id, String json) throws IOException {
        var variant = switch (id) {
            case SHADOW -> Variant.SHADOW;
            case SOUL -> Variant.SOUL;
            default -> throw invalid("実装ID");
        };
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var declaration = object(reader, 3);
            if (reader.peek() != JsonToken.END_DOCUMENT || !expected(variant == Variant.SHADOW).equals(declaration))
                throw invalid("宣言と実行経路の不一致");
            return new PhantomMarkArrowProgram(id, variant);
        } catch (IllegalArgumentException | IllegalStateException malformed) {
            throw new IOException("霊矢の宣言が不正です", malformed);
        }
    }

    private static JsonObject expected(boolean shadow) {
        return JsonParser.parseString("""
                {"version":1,"operation":"phantomMarkArrow","action":"%s",
                 "projectile":{"range":"range","speed":"projectileSpeed","padding":"projectileHitRadius","trajectory":"straight","maxHits":%s,"stopAtBlock":true},
                 "damage":{"attack":"RANGED","element":"NONE","base":"damageRatio","reaction":"%s",
                    "markBase":%s,"conditionBonus":%s,"cursePassive":%s},
                 "onEffectiveHit":%s,
                 "phantom":{"source":"boundWraithStep","trigger":"consumeEligibleReadyOnce","multiplier":"pinnedWraithStep",
                    "lateralOffset":0.35,"projectileLimit":1,"modifiesMarks":false,"usesConditionBonus":false},
                 "lifecycle":{"mode":"ownerAndBowRetained","blockImpact":"visualOnly"}}
                """.formatted(shadow ? "shadowStitch" : "soulPierce", shadow ? "1" : "\"maxHits\"",
                shadow ? "none" : "markedAndWeakenedOrBlinded", shadow ? "null" : "\"markDamageRatio\"",
                shadow ? "null" : "\"conditionBonusRatio\"", shadow ? "null" : "\"currentBoundCurseWeaving\"",
                shadow ? """
                {"mark":"addOneForOwner","condition":"WEAKNESS","conditionChance":"conditionChance","conditionDuration":"conditionTicks"}
                """ : """
                {"mark":"consumeOwnerMarks","condition":null}
                """)).getAsJsonObject();
    }

    private static JsonObject object(JsonReader reader, int depth) throws IOException {
        if (depth <= 0) throw invalid("宣言の深さ");
        var result = new JsonObject();
        reader.beginObject();
        while (reader.hasNext()) {
            var key = reader.nextName();
            if (result.has(key)) throw invalid(key);
            result.add(key, switch (reader.peek()) {
                case BEGIN_OBJECT -> object(reader, depth - 1);
                case STRING -> new JsonPrimitive(reader.nextString());
                case NUMBER -> new JsonPrimitive(new BigDecimal(reader.nextString()));
                case BOOLEAN -> new JsonPrimitive(reader.nextBoolean());
                case NULL -> { reader.nextNull(); yield JsonNull.INSTANCE; }
                default -> throw invalid(key);
            });
        }
        reader.endObject();
        return result;
    }

    private static double number(JsonObject p, String key) {
        return p.get(key) instanceof JsonPrimitive value && value.isNumber() ? value.getAsDouble() : Double.NaN;
    }
    private static boolean in(double x, double min, double max) { return x >= min && x <= max; }
    private static boolean integer(double x, int max) { return in(x, 1, max) && x == Math.rint(x); }
    private static IOException invalid(String key) { return new IOException("霊矢の設定が不正です: " + key); }
}
