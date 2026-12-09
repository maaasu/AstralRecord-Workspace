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
import java.util.List;
import java.util.Map;

/** ファントムショットの宣言と、各発射に固定する解決済みマスタ値。 */
public final class PhantomShotProgram {
    public static final String ID = "sharpshooter_phantom_shot";
    public static final String HOOK = "compilePhantomShot";

    private static final Map<String, String> PARAMETERS = Map.of(
            "range", "range", "speed", "projectileSpeed", "padding", "projectileHitRadius",
            "damage", "damageRatio", "count", "shotCount", "intervalTicks", "shotIntervalTicks",
            "windowTicks", "successiveHitWindowTicks", "recoveryRatio", "resourceRecoveryRatio");

    public record Plan(double range, double speed, double padding, double damage,
                       int count, int intervalTicks, int windowTicks, double recoveryRatio) {}

    private PhantomShotProgram() {}

    public Plan resolve(SkillDefinition.Resolved source) {
        return source == null ? null : resolve(source.params());
    }

    public Plan resolve(JsonObject params) {
        if (params == null) return null;
        double range = number(params, "range"), speed = number(params, "projectileSpeed");
        double padding = number(params, "projectileHitRadius"), damage = number(params, "damageRatio");
        double count = number(params, "shotCount"), interval = number(params, "shotIntervalTicks");
        double window = number(params, "successiveHitWindowTicks"), recovery = number(params, "resourceRecoveryRatio");
        if (!in(range, .01, 128) || !in(speed, .01, 10) || !in(padding, .01, 4) || !in(damage, .01, 40)
                || !integer(count, 8) || !integer(interval, 200) || (count - 1) * interval > 1_200
                || !integer(window, 600) || !in(recovery, 0, 1)) return null;
        return new Plan(range, speed, padding, damage, (int) count, (int) interval, (int) window, recovery);
    }

    public void validateMaster(SkillDefinition definition) throws IOException {
        if (definition == null || !ID.equals(definition.implementationId()) || definition.passive()
                || definition.maxLevel() < 1 || definition.maxLevel() > 200) throw invalid("スキル定義");
        try {
            for (int level = 1; level <= definition.maxLevel(); level++) {
                var learned = new CharacterState.Skill(definition.id(), level);
                if (resolve(definition.resolve(learned, ignored -> null)) == null) throw invalid("レベル " + level);
            }
        } catch (IllegalArgumentException | IllegalStateException malformed) {
            throw new IOException("ファントムショットのマスタが不正です", malformed);
        }
    }

    public static PhantomShotProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            var fields = new HashSet<String>();
            reader.beginObject();
            while (reader.hasNext()) {
                String field = reader.nextName();
                if (!fields.add(field)) throw invalid(field);
                switch (field) {
                    case "version" -> {
                        if (reader.peek() != JsonToken.NUMBER
                                || new BigDecimal(reader.nextString()).compareTo(BigDecimal.ONE) != 0) throw invalid(field);
                    }
                    case "operation" -> expect(reader, "rangedSuccessiveHitVolley");
                    case "parameters" -> strings(reader, PARAMETERS);
                    case "launch" -> strings(reader, Map.of("aim", "liveAtEachShot",
                            "owner", "sameActiveCastAndInstance", "collision", "firstEntityOrBlock"));
                    case "hit" -> hit(reader);
                    case "accepted" -> strings(reader, Map.of("inheritance", "commonGrantOnce"));
                    case "cooldown" -> strings(reader,
                            Map.of("trigger", "anyActiveInheritanceAtCast", "operation", "doubleBaseBeforeReduction"));
                    default -> throw invalid(field);
                }
            }
            reader.endObject();
            if (fields.size() != 7 || reader.peek() != JsonToken.END_DOCUMENT) throw invalid("宣言の過不足");
            return new PhantomShotProgram();
        } catch (IllegalStateException | IllegalArgumentException malformed) {
            throw new IOException("ファントムショットの宣言が不正です", malformed);
        }
    }

    private static void hit(JsonReader reader) throws IOException {
        var expected = Map.of("attack", "RANGED", "element", "NONE",
                "recovery", "nonEvadedHpOrShieldDamage", "scope", "sameCast",
                "window", "inclusiveSincePreviousEffectiveHit", "recoveryBase", "currentMaximum");
        var seen = new HashSet<String>();
        reader.beginObject();
        while (reader.hasNext()) {
            String key = reader.nextName();
            if (!seen.add(key)) throw invalid(key);
            if ("resources".equals(key)) {
                reader.beginArray();
                for (String resource : List.of("MP", "ENG")) expect(reader, resource);
                reader.endArray();
            } else {
                String value = expected.get(key);
                if (value == null) throw invalid(key);
                expect(reader, value);
            }
        }
        reader.endObject();
        if (seen.size() != expected.size() + 1) throw invalid("命中方針の過不足");
    }

    private static void strings(JsonReader reader, Map<String, String> expected) throws IOException {
        var seen = new HashSet<String>();
        reader.beginObject();
        while (reader.hasNext()) {
            String field = reader.nextName(), value = expected.get(field);
            if (value == null || !seen.add(field)) throw invalid(field);
            expect(reader, value);
        }
        reader.endObject();
        if (seen.size() != expected.size()) throw invalid("方針の過不足");
    }

    private static void expect(JsonReader reader, String expected) throws IOException {
        if (reader.peek() != JsonToken.STRING || !expected.equals(reader.nextString())) throw invalid(expected);
    }

    private static double number(JsonObject params, String key) {
        var value = params.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()
                ? value.getAsDouble() : Double.NaN;
    }

    private static boolean integer(double value, int max) {
        return in(value, 1, max) && Math.rint(value) == value;
    }

    private static boolean in(double value, double min, double max) {
        return Double.isFinite(value) && value >= min && value <= max;
    }

    private static IOException invalid(String field) {
        return new IOException("ファントムショットの設定が不正です: " + field);
    }
}
