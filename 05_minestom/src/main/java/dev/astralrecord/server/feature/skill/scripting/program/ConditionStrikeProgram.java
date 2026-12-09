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

/** ゲスト環境の解放後も利用できる状態異常追撃の不変計画。 */
public final class ConditionStrikeProgram {
    public static final String HOOK = "compileConditionStrike";
    public static final String BURN_METEOR = "wizard_burn_meteor_strike";
    public static final String LIGHTNING = "wizard_lightning_strike";

    public enum Trigger {
        BURNING(BURN_METEOR), SHOCKED(LIGHTNING);
        private final String id;
        Trigger(String id) { this.id = id; }
        public String id() { return id; }
    }

    public sealed interface Effect permits CompactMeteor, Lightning {}
    public record CompactMeteor(double radius, int delayTicks, double scale) implements Effect {}
    public record Lightning() implements Effect {}
    public record Plan(double range, double ratio, Effect effect) {}

    private final Trigger trigger;
    private final Effect effect;
    private final Parameter range;
    private final Parameter ratio;

    private ConditionStrikeProgram(Trigger trigger, Effect effect, Parameter range, Parameter ratio) {
        this.trigger = trigger;
        this.effect = effect;
        this.range = range;
        this.ratio = ratio;
    }

    public Trigger trigger() { return trigger; }
    public boolean needsAttackableTarget() { return effect instanceof Lightning; }

    public Plan resolve(Resolved skill) {
        return new Plan(range.resolve(skill.params()), ratio.resolve(skill.params()), effect);
    }

    public record Pair(ConditionStrikeProgram burning, ConditionStrikeProgram shocked) {
        public Pair {
            if (Objects.requireNonNull(burning).trigger() != Trigger.BURNING
                    || Objects.requireNonNull(shocked).trigger() != Trigger.SHOCKED)
                throw new IllegalArgumentException("Condition strike trigger order");
        }

        public ConditionStrikeProgram forTrigger(Trigger trigger) {
            return trigger == Trigger.BURNING ? burning : shocked;
        }
    }

    public record Published(MasterData.Snapshot master, String generation, Pair programs) {
        public Published {
            Objects.requireNonNull(master);
            if (Objects.requireNonNull(generation).isBlank()) throw new IllegalArgumentException("Blank generation");
            Objects.requireNonNull(programs);
        }
        public boolean matches(MasterData.Snapshot expectedMaster, String expectedGeneration) {
            return master == expectedMaster && generation.equals(expectedGeneration);
        }
    }

    public static ConditionStrikeProgram parse(String json, Trigger expected) throws IOException {
        if (json.length() > 1024) throw new IOException("Condition strike declaration is too large");
        try (var in = new JsonReader(new StringReader(json))) {
            in.setStrictness(Strictness.STRICT);
            var fields = new HashMap<String, String>();
            in.beginObject();
            while (in.hasNext()) {
                String key = in.nextName();
                boolean string = Set.of("on", "effect", "rangeKey", "ratioKey").contains(key);
                if (in.peek() != (string ? JsonToken.STRING : JsonToken.NUMBER)
                        || fields.putIfAbsent(key, in.nextString()) != null)
                    throw new IOException("Invalid condition strike field: " + key);
            }
            in.endObject();
            if (in.peek() != JsonToken.END_DOCUMENT || !"1".equals(fields.get("version"))
                    || !expected.name().equals(fields.get("on")))
                throw new IOException("Unexpected condition strike schema or trigger");
            if (expected == Trigger.BURNING && fields.keySet().equals(Set.of("version", "on", "effect",
                    "range", "ratio", "radius", "delayTicks", "scale"))
                    && "compactMeteorAtApplication".equals(fields.get("effect"))) {
                int delay = (int) number(fields, "delayTicks", 1200);
                if (delay < 4 || (delay & 1) != 0 || delay != number(fields, "delayTicks", 1200))
                    throw new IOException("Compact meteor delay must be even and at least four ticks");
                return new ConditionStrikeProgram(expected, new CompactMeteor(number(fields, "radius", 32), delay,
                        number(fields, "scale", 4)), new Parameter(null, number(fields, "range", 128)),
                        new Parameter(null, number(fields, "ratio", 100)));
            }
            if (expected == Trigger.SHOCKED && fields.keySet().equals(Set.of("version", "on", "effect",
                    "rangeKey", "ratioKey", "missingRange", "missingRatio"))
                    && "lightningOnApplicationTarget".equals(fields.get("effect"))
                    && "range".equals(fields.get("rangeKey")) && "damageRatio".equals(fields.get("ratioKey"))) {
                return new ConditionStrikeProgram(expected, new Lightning(),
                        new Parameter(fields.get("rangeKey"), number(fields, "missingRange", 128)),
                        new Parameter(fields.get("ratioKey"), number(fields, "missingRatio", 100)));
            }
            throw new IOException("Unsupported condition strike fields or effect");
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            throw new IOException("Malformed condition strike declaration", invalid);
        }
    }

    private static double number(Map<String, String> fields, String key, double maximum) throws IOException {
        double value = Double.parseDouble(fields.get(key));
        if (!Double.isFinite(value) || value <= 0 || value > maximum)
            throw new IOException("Out-of-range condition strike number: " + key);
        return value;
    }

    private record Parameter(String key, double fallback) {
        public double resolve(JsonObject params) {
            if (key == null) return fallback;
            if (!(params.get(key) instanceof JsonPrimitive numeric) || !numeric.isNumber()) return fallback;
            double value = numeric.getAsDouble();
            return Double.isFinite(value) && value > 0 ? value : fallback;
        }
    }
}
