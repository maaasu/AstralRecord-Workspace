package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.JsonObject;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.skill.SkillDefinition;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.io.StringReader;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public final class MeleeDualCrestProgram {
    public static final String ID = "melee_dual_crest";
    private static final Map<String, String> CONTRACT = Map.of(
            "operation", "reserveMeleeFollowup", "accumulateOn", "effectiveDirectMeleeMobHit",
            "target", "thresholdHitOriginalMob", "clock", "exclusiveOwnerTicks",
            "settle", "oneTickAfterPrimarySpend", "reset", "clearMarksKeepCooldownInOwnerSession",
            "failure", "keepPriorUnexpiredMarksNoSpend", "secondary", "noSkillbookHitNotification",
            "settlement", "resolvedEnergyAndCooldown");
    private static final List<String> PARAMS = List.of(
            "thresholdParameter", "hitIntervalParameter", "durationParameter", "rangeParameter", "ratioParameter");

    private final Map<String, String> refs;
    private MeleeDualCrestProgram(Map<String, String> refs) { this.refs = Map.copyOf(refs); }

    public record Published(MasterData.Snapshot master, String generation, MeleeDualCrestProgram program) {
        public Published {
            Objects.requireNonNull(master);
            if (Objects.requireNonNull(generation).isBlank()) throw new IllegalArgumentException("Empty Dual Crest generation");
            Objects.requireNonNull(program);
        }
        public boolean matches(MasterData.Snapshot expected, String version) {
            return master == expected && generation.equals(version);
        }
    }

    /** All the content's numbers come from the chosen resolved master level. */
    public record Plan(int threshold, int interval, int duration, double range, double ratio,
                       double energy, long cooldown) {
        public double energyAfterReduction(double reduction) {
            return energy * (1d - (Double.isFinite(reduction) ? Math.clamp(reduction, 0d, 100d) : 0d) / 100d);
        }
    }

    public Plan resolve(SkillDefinition.Resolved input) {
        if (input == null || input.costs().size() != 1) return null;
        double energy = input.costs().getOrDefault(SkillDefinition.Resource.ENERGY, 0d);
        var params = input.params();
        double threshold = number(params, refs.get("thresholdParameter"));
        double interval = number(params, refs.get("hitIntervalParameter"));
        double duration = number(params, refs.get("durationParameter"));
        double range = number(params, refs.get("rangeParameter"));
        double ratio = number(params, refs.get("ratioParameter"));
        if (!ticks(threshold) || threshold < 2 || !ticks(interval) || !ticks(duration)
                || !positive(range) || !Double.isFinite(range * range) || !positive(ratio)
                || !positive(energy) || !ticks(input.cooldownTicks())) return null;
        return new Plan((int) threshold, (int) interval, (int) duration, range, ratio, energy, input.cooldownTicks());
    }

    // Run on the preparation worker, before publishing a package/master pair.
    public void validateMaster(JsonObject master) throws IOException {
        var definition = new SkillDefinition(master);
        var level = master.get("maxLevel");
        var cd = master.get("cooldownTicks");
        var cost = master.get("resourceCost");
        if (level == null || cd == null || cost == null || !definition.passive() || !definition.bindRequired()
                || !ticks(number(master, "maxLevel")) || definition.maxLevel() > 100
                || !ticks(number(master, "cooldownTicks")) || !positive(number(master, "resourceCost")))
            throw new IOException("Dual Crest requires valid bound REST parameters");
        try {
            for (int i = 1; i <= definition.maxLevel(); i++)
                if (resolve(definition.resolve(new CharacterState.Skill(ID, i, UUID.randomUUID(), 1, List.of()),
                        ignored -> null)) == null) throw new IOException("Invalid Dual Crest values in REST level " + i);
        } catch (IllegalArgumentException | IllegalStateException malformed) {
            throw new IOException("Invalid Dual Crest REST plan", malformed);
        }
    }

    private static double number(JsonObject params, String key) {
        var e = params.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? e.getAsDouble() : Double.NaN;
    }
    private static boolean positive(double v) { return Double.isFinite(v) && v > 0; }
    private static boolean ticks(double v) { return positive(v) && v == Math.rint(v) && v <= Integer.MAX_VALUE; }

    public static MeleeDualCrestProgram parse(String json) throws IOException {
        if (json.length() > 2048) throw new IOException("Oversized Dual Crest declaration");
        try (var r = new JsonReader(new StringReader(json))) {
            r.setStrictness(Strictness.STRICT);
            var fields = new HashMap<String, String>();
            r.beginObject();
            while (r.hasNext()) {
                String field = r.nextName();
                if (fields.containsKey(field)) throw new IOException("Duplicate Dual Crest field");
                if (field.equals("schemaVersion")) {
                    if (r.peek() != JsonToken.NUMBER || !"1".equals(r.nextString()))
                        throw new IOException("Invalid Dual Crest version");
                    fields.put(field, "1");
                } else if (r.peek() == JsonToken.STRING && (CONTRACT.containsKey(field) || PARAMS.contains(field))) {
                    String value = r.nextString();
                    if (CONTRACT.containsKey(field) ? !CONTRACT.get(field).equals(value)
                            : !value.matches("[a-z][A-Za-z0-9]{0,63}")) throw new IOException("Invalid Dual Crest field");
                    fields.put(field, value);
                } else throw new IOException("Unknown Dual Crest field");
            }
            r.endObject();
            if (fields.size() != CONTRACT.size() + PARAMS.size() + 1 || r.peek() != JsonToken.END_DOCUMENT)
                throw new IOException("Incomplete Dual Crest declaration");
            Set.of(PARAMS.stream().map(fields::get).toArray(String[]::new));
            return new MeleeDualCrestProgram(fields);
        } catch (IllegalStateException | IllegalArgumentException invalid) {
            throw new IOException("Invalid Dual Crest declaration", invalid);
        }
    }
}
