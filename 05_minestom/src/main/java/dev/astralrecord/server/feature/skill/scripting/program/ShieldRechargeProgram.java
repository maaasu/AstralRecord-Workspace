package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.JsonObject;
import com.google.gson.JsonArray;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.skill.SkillDefinition;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** パッシブの設定値のみ。通常シールド・一時シールド・待機状態は保持しない。 */
public final class ShieldRechargeProgram {
    public static final String ID = "administrator_shield_recharge";
    private static final Set<String> STRINGS = Set.of("behavior", "maximumBonusParameter",
            "delaySecondsParameter", "percentPerSecondParameter");
    private final String maximumBonus, delaySeconds, rate;

    public record Published(MasterData.Snapshot master, String generation, ShieldRechargeProgram program) {
        public Published {
            Objects.requireNonNull(master);
            if (Objects.requireNonNull(generation).isBlank()) throw new IllegalArgumentException("Empty Shield Recharge generation");
            Objects.requireNonNull(program);
        }
        public boolean matches(MasterData.Snapshot expectedMaster, String expectedGeneration) {
            return master == expectedMaster && generation.equals(expectedGeneration);
        }
    }

    public record Plan(double bonusShield, int delayTicks, double percentPerSecond) {}

    private ShieldRechargeProgram(Map<String, String> fields) {
        if (new java.math.BigDecimal(fields.get("version")).intValueExact() != 1
                || !"increaseMaxShieldAndConfigureIncrementalRecharge".equals(fields.get("behavior")))
            throw new IllegalArgumentException("Unknown Shield Recharge policy");
        maximumBonus = reference(fields, "maximumBonusParameter");
        delaySeconds = reference(fields, "delaySecondsParameter");
        rate = reference(fields, "percentPerSecondParameter");
        Set.of(maximumBonus, delaySeconds, rate); // 同じREST値へ異なる単位を割り当てない。
    }

    private static String reference(Map<String, String> fields, String key) {
        String value = fields.get(key);
        if (!value.matches("[a-z][A-Za-z0-9]{0,63}")) throw new IllegalArgumentException(key);
        return value;
    }

    public static ShieldRechargeProgram parse(String json) throws IOException {
        if (json == null || json.length() > 512) throw new IOException("シールドリチャージ宣言が長すぎます");
        var fields = new HashMap<String, String>();
        try (var in = new JsonReader(new StringReader(json))) {
            in.setStrictness(Strictness.STRICT);
            in.beginObject();
            while (in.hasNext()) {
                String field = in.nextName();
                var type = "version".equals(field) ? JsonToken.NUMBER
                        : STRINGS.contains(field) ? JsonToken.STRING : null;
                if (type == null || fields.containsKey(field) || in.peek() != type)
                    throw new IOException("シールドリチャージ宣言の項目が不正です");
                fields.put(field, in.nextString());
            }
            in.endObject();
            if (fields.size() != STRINGS.size() + 1 || in.peek() != JsonToken.END_DOCUMENT)
                throw new IOException("シールドリチャージ宣言の項目に過不足があります");
            return new ShieldRechargeProgram(fields);
        } catch (IllegalArgumentException | IllegalStateException | ArithmeticException malformed) {
            throw new IOException("シールドリチャージ宣言を読み取れません", malformed);
        }
    }

    /** 公開準備中にだけ呼ぶ。実際のRESTスキルと宣言を不可分な候補として検証する。 */
    public void validateMaster(MasterData.Snapshot master) throws IOException {
        var row = master.skill(ID);
        if (row == null || !(row.get("params") instanceof JsonObject params))
            throw new IOException("Shield Recharge REST params are absent");
        requirePlan(params, "base");
        var definition = new SkillDefinition(row);
        try {
            int cap = definition.maxLevel();
            if (cap < 1) throw new IOException("Shield Recharge REST maximum level is not positive");
            // 実効値が変わるのは level 条件の境界だけ。マスターのmaxLevelを上限にした総当たりはしない。
            var levels = new java.util.TreeSet<Integer>();
            levels.add(1);
            if (row.get("levels") instanceof JsonArray definitions) {
                for (var value : definitions) {
                    var entry = value.getAsJsonObject();
                    int level = 1;
                    if (entry.has("level")) {
                        if (!finiteNumber(entry.get("level")))
                            throw new IOException("Shield Recharge REST level boundary is not numeric");
                        level = entry.get("level").getAsBigDecimal().intValueExact();
                        if (level < 1 || level > cap)
                            throw new IOException("Shield Recharge REST level boundary is outside learnable levels");
                    }
                    levels.add(level);
                    if (entry.get("paramDeltas") instanceof JsonObject deltas) {
                        for (String name : Set.of(maximumBonus, delaySeconds, rate)) {
                            if (deltas.has(name) && !finiteNumber(deltas.get(name)))
                                throw new IOException("Shield Recharge has a non-numeric REST level delta: " + name);
                        }
                    }
                }
            }
            for (int level : levels) {
                var resolved = definition.resolve(new CharacterState.Skill(ID, level), master::item);
                requirePlan(resolved.params(), "level " + level);
            }
        } catch (IllegalStateException | IllegalArgumentException | UnsupportedOperationException | ArithmeticException malformed) {
            throw new IOException("Shield Recharge REST level parameters cannot be resolved", malformed);
        }
    }

    private void requirePlan(JsonObject params, String stage) throws IOException {
        if (positive(params, maximumBonus) <= 0d)
            throw new IOException("Shield Recharge requires a positive REST value for " + maximumBonus + " (" + stage + ")");
        var delay = Math.ceil(positive(params, delaySeconds) * 20d);
        if (!(delay > 0d && delay <= Integer.MAX_VALUE))
            throw new IOException("Shield Recharge REST value is outside the tick range for " + delaySeconds + " (" + stage + ")");
        if (positive(params, rate) <= 0d)
            throw new IOException("Shield Recharge requires a positive REST value for " + rate + " (" + stage + ")");
    }

    private static boolean finiteNumber(com.google.gson.JsonElement value) {
        return value instanceof com.google.gson.JsonPrimitive number && number.isNumber()
                && Double.isFinite(number.getAsDouble());
    }

    public Plan resolve(JsonObject params) {
        double bonus = positive(params, maximumBonus);
        double delay = Math.ceil(positive(params, delaySeconds) * 20d);
        double perSecond = positive(params, rate);
        // 旧実装と同じ秒→tickの切り上げ。int範囲を超える誤設定は符号反転して1tickにしない。
        return bonus > 0d && delay > 0d && delay <= Integer.MAX_VALUE && perSecond > 0d
                ? new Plan(bonus, (int) delay, perSecond) : null;
    }

    private static double positive(JsonObject params, String key) {
        var value = params.get(key);
        if (!(value instanceof com.google.gson.JsonPrimitive number) || !number.isNumber()) return 0d;
        var parsed = number.getAsDouble();
        return Double.isFinite(parsed) && parsed > 0d ? parsed : 0d;
    }
}
