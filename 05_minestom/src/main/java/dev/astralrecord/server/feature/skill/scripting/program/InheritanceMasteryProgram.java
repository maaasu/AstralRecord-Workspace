package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.skill.SkillDefinition;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 継承の心得の純粋な公開宣言。付与・残時間・資源・矢の状態は保持しない。 */
public final class InheritanceMasteryProgram {
    public static final String ID = "sharpshooter_inheritance_mastery";
    public static final String HOOK = "compileInheritanceMastery";
    private static final String NORMAL = "normalAttackDamageMultiplier";
    private static final String INHERITED = "inheritedSkillDamageMultiplier";
    private static final String RULES = "inheritanceBuffs";
    private static final String GATES = "impactGates";
    private static final String DEFAULT_CONSUMPTION = "consumeSourceSkillResourcesByDefault";
    private static final Map<String, String> STRING_FIELDS = Map.of(
            "normalBowDamageMultiplierParameter", NORMAL,
            "inheritedSkillDamageMultiplierParameter", INHERITED,
            "inheritanceRulesParameter", RULES,
            "inheritanceOrder", "masterOrder");
    private static final Set<String> RULE_FIELDS = Set.of("buffId", "sourceSkillId", "durationConsumptionTicks",
            "consumeSourceSkillResources", "normalAttackExtraCount", "normalAttackExtraIntervalTicks");

    /** 承認済みのマスタとスクリプト世代を、解決済みの不変計画に結び付ける。 */
    public record Published(MasterData.Snapshot master, String generation, Plan plan) {
        public Published {
            Objects.requireNonNull(master);
            if (Objects.requireNonNull(generation).isBlank()) throw new IllegalArgumentException("Empty Inheritance Mastery generation");
            Objects.requireNonNull(plan);
        }

        public boolean matches(MasterData.Snapshot expectedMaster, String expectedGeneration) {
            return master == expectedMaster && generation.equals(expectedGeneration);
        }
    }

    public enum ImpactGate { ANY_IMPACT, LIVE_TARGET, EFFECTIVE_LIVE_TARGET }

    public record Rule(String buffId, String sourceSkillId, int durationConsumptionTicks,
                       boolean consumeSourceSkillResources, int extraCount, int extraIntervalTicks, ImpactGate gate) {
        public Rule { Objects.requireNonNull(gate); }
    }

    public record Plan(double normalBowDamageMultiplier, double inheritedSkillDamageMultiplier, List<Rule> rules) {
        public Plan { rules = List.copyOf(rules); }
    }

    private final boolean consumeByDefault;
    private final Map<String, ImpactGate> impactGates;

    private InheritanceMasteryProgram(boolean consumeByDefault, Map<String, ImpactGate> impactGates) {
        this.consumeByDefault = consumeByDefault;
        this.impactGates = Map.copyOf(impactGates);
    }

    /** コンパイラーが返したデータのみを読み込む。型強制・重複・余計な項目は認めない。 */
    public static InheritanceMasteryProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw invalid("宣言サイズ");
        var seen = new HashSet<String>();
        var gates = new HashMap<String, ImpactGate>();
        boolean consume = false;
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            reader.beginObject();
            while (reader.hasNext()) {
                var key = reader.nextName();
                if (!seen.add(key)) throw invalid(key);
                var expected = STRING_FIELDS.get(key);
                if (expected != null) {
                    if (reader.peek() != JsonToken.STRING || !expected.equals(reader.nextString())) throw invalid(key);
                } else if ("version".equals(key)) {
                    if (reader.peek() != JsonToken.NUMBER || new java.math.BigDecimal(reader.nextString()).compareTo(java.math.BigDecimal.valueOf(2)) != 0) throw invalid(key);
                } else if (DEFAULT_CONSUMPTION.equals(key)) {
                    if (reader.peek() != JsonToken.BOOLEAN) throw invalid(key);
                    consume = reader.nextBoolean();
                } else if (GATES.equals(key)) {
                    reader.beginObject();
                    while (reader.hasNext()) {
                        var source = reader.nextName();
                        if (!source.matches("[a-z0-9_][a-z0-9_.-]{0,95}") || reader.peek() != JsonToken.STRING)
                            throw invalid(key);
                        var gate = switch (reader.nextString()) {
                            case "liveTarget" -> ImpactGate.LIVE_TARGET;
                            case "effectiveLiveTarget" -> ImpactGate.EFFECTIVE_LIVE_TARGET;
                            default -> throw invalid(key);
                        };
                        if (gates.putIfAbsent(source, gate) != null) throw invalid(key);
                    }
                    reader.endObject();
                } else throw invalid(key);
            }
            reader.endObject();
            if (seen.size() != STRING_FIELDS.size() + 3 || reader.peek() != JsonToken.END_DOCUMENT)
                throw invalid("宣言の過不足");
            return new InheritanceMasteryProgram(consume, gates);
        } catch (IllegalStateException | NumberFormatException malformed) {
            throw new IOException("継承の心得の宣言が不正です", malformed);
        }
    }

    /** 公開準備用。元スキルの存在も同一世代で検証する。バフの解決は既存の管理側が行う。 */
    public Plan validateMaster(MasterData.Snapshot master) throws IOException {
        var row = master.skill(ID);
        var plan = resolveMasterRow(row);
        for (Rule rule : plan.rules()) {
            if (master.skill(rule.sourceSkillId()) == null) throw invalid("未登録の付与元: " + rule.sourceSkillId());
        }
        return plan;
    }

    public Plan resolveMasterRow(JsonObject row) throws IOException {
        if (row == null || !ID.equals(string(row.get("implementationId")))
                || !(row.get("params") instanceof JsonObject)) throw invalid(ID);
        var definition = new SkillDefinition(row);
        if (!definition.bindRequired() || definition.maxLevel() != 1 || definition.sigilSlots(1) != 0)
            throw invalid("パッシブの装備条件");
        return resolve(definition.resolve(new CharacterState.Skill(definition.id(), 1), ignored -> null).params());
    }

    /** 解決済み REST 値で計画を組む。定義順を保ち、値の欠落を固定数値で隠さない。 */
    public Plan resolve(JsonObject params) throws IOException {
        if (params == null) throw invalid("params");
        double normal = positive(params, NORMAL);
        double inherited = positive(params, INHERITED);
        if (!(params.get(RULES) instanceof com.google.gson.JsonArray rows)) throw invalid(RULES);
        var rules = new ArrayList<Rule>(rows.size());
        var sources = new HashSet<String>();
        var buffs = new HashSet<String>();
        for (JsonElement element : rows) {
            if (!(element instanceof JsonObject row) || !RULE_FIELDS.containsAll(row.keySet())) throw invalid(RULES);
            String source = reference(row.get("sourceSkillId"), "skill");
            String buff = reference(row.get("buffId"), "buff");
            if (!sources.add(source) || !buffs.add(buff)) throw invalid("重複: " + source + "/" + buff);
            int duration = integer(row, "durationConsumptionTicks", Integer.MAX_VALUE);
            boolean consume = consumeByDefault;
            if (row.has("consumeSourceSkillResources")) {
                if (!(row.get("consumeSourceSkillResources") instanceof JsonPrimitive flag) || !flag.isBoolean())
                    throw invalid("consumeSourceSkillResources");
                consume = flag.getAsBoolean();
            }
            int count = 0, interval = 0;
            if (row.has("normalAttackExtraCount") || row.has("normalAttackExtraIntervalTicks")) {
                if (consume) throw invalid("追撃の資源消費設定");
                count = integer(row, "normalAttackExtraCount", 4);
                // 既存の発射スケジューラーは int で回数×間隔を計算する。
                interval = integer(row, "normalAttackExtraIntervalTicks", Integer.MAX_VALUE / count);
            }
            rules.add(new Rule(buff, source, duration, consume, count, interval,
                    impactGates.getOrDefault(source, ImpactGate.ANY_IMPACT)));
        }
        return new Plan(normal, inherited, rules);
    }

    private static double positive(JsonObject row, String key) throws IOException {
        if (!(row.get(key) instanceof JsonPrimitive number) || !number.isNumber()) throw invalid(key);
        double value = number.getAsDouble();
        if (!Double.isFinite(value) || value <= 0d) throw invalid(key);
        return value;
    }

    private static int integer(JsonObject row, String key, int maximum) throws IOException {
        if (!(row.get(key) instanceof JsonPrimitive number) || !number.isNumber()) throw invalid(key);
        try {
            int value = number.getAsBigDecimal().intValueExact();
            if (value <= 0 || value > maximum) throw invalid(key);
            return value;
        } catch (ArithmeticException | NumberFormatException malformed) {
            throw invalid(key);
        }
    }

    private static String reference(JsonElement value, String kind) throws IOException {
        if (value instanceof JsonObject wrapper) value = wrapper.get("ref");
        String ref = string(value);
        if (ref == null) throw invalid(kind + "参照");
        if (ref.startsWith(kind + ":")) ref = ref.substring(kind.length() + 1);
        if (!ref.matches("[a-z0-9_][a-z0-9_.-]*")) throw invalid(kind + "参照");
        return ref;
    }

    private static String string(JsonElement value) {
        return value instanceof JsonPrimitive primitive && primitive.isString() ? primitive.getAsString() : null;
    }

    private static IOException invalid(String field) {
        return new IOException("継承の心得の設定が不正です: " + field);
    }
}
