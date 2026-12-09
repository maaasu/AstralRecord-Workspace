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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** 検証済みの追矢宣言。発射にはRESTから解決済みの値だけを渡す。 */
public final class StarweaveFollowupProgram {
    public static final String ID = "archer_starweave_followup";
    private static final Map<String, String> FIXED = Map.ofEntries(
            Map.entry("operation", "scheduleSecondaryHomingArrow"),
            Map.entry("trigger", "effectiveNormalBowHit"),
            Map.entry("binding", "strongestEquippedPassive"),
            Map.entry("target", "originalManagedMob"),
            Map.entry("selectionOrigin", "ownerEye"),
            Map.entry("collision", "previousFrameToNext"),
            Map.entry("bonus", "ownedMarkOrActiveInheritanceOnce"),
            Map.entry("cooldown", "atLaunchKeepOnCancellation"),
            Map.entry("energy", "noAdditionalCost"),
            Map.entry("damage", "rangedNeutralWithoutSecondaryTriggers"),
            Map.entry("fireGeneration", "sameMasterAndOwnerShotEpoch"),
            Map.entry("update", "flightPinsApprovedPlan"));
    private static final List<String> PARAMS = List.of("rangeParam", "flightParam", "ratioParam", "bonusParam");

    private final Map<String, String> refs;
    private StarweaveFollowupProgram(Map<String, String> refs) { this.refs = Map.copyOf(refs); }

    public record Plan(double range, int flightTicks, double ratio, double comboBonus, long cooldownTicks) {
        public double ratio(boolean mark, boolean inheritance) {
            return ratio + ((mark || inheritance) ? comboBonus : 0d);
        }
        public int frameIntervalTicks() { return 2; }
        public double launchOffset() { return .35; }
    }

    public record Published(MasterData.Snapshot master, String generation, StarweaveFollowupProgram program) {
        public Published {
            Objects.requireNonNull(master);
            if (Objects.requireNonNull(generation).isBlank()) throw new IllegalArgumentException("Empty Starweave generation");
            Objects.requireNonNull(program);
        }

        public boolean matches(MasterData.Snapshot expected, String candidate) {
            return master == expected && generation.equals(candidate);
        }
    }

    public Plan resolve(SkillDefinition.Resolved input) {
        if (input == null || !input.costs().equals(Map.of(SkillDefinition.Resource.ENERGY, 0d))
                || input.cooldownTicks() != 120) return null;
        var params = input.params();
        double range = number(params, refs.get("rangeParam"));
        double duration = number(params, refs.get("flightParam"));
        double ratio = number(params, refs.get("ratioParam"));
        double bonus = number(params, refs.get("bonusParam"));
        if (!in(range, 1, 40) || duration != 6 || !in(ratio, 0, 2) || !in(bonus, 0, 1)) return null;
        return new Plan(range, (int) duration, ratio, bonus, input.cooldownTicks());
    }

    public void validateMaster(JsonObject master) throws IOException {
        if (master == null) throw new IOException("Missing Starweave REST definition");
        try {
            var definition = new SkillDefinition(master);
            if (!ID.equals(definition.implementationId()) || !definition.passive() || !definition.bindRequired()
                    || number(master, "maxLevel") != 5 || number(master, "resourceCost") != 0
                    || number(master, "cooldownTicks") != 120) throw new IOException("Invalid Starweave REST contract");
            for (int level = 1; level <= definition.maxLevel(); level++) {
                var learned = new CharacterState.Skill(ID, level, UUID.randomUUID(), 1, List.of());
                if (resolve(definition.resolve(learned, ignored -> null)) == null)
                    throw new IOException("Invalid Starweave REST values at level " + level);
            }
        } catch (IllegalArgumentException | IllegalStateException malformed) {
            throw new IOException("Malformed Starweave REST plan", malformed);
        }
    }

    private static double number(JsonObject o, String key) {
        var value = o.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()
                ? value.getAsDouble() : Double.NaN;
    }

    private static boolean in(double value, double low, double high) {
        return Double.isFinite(value) && value >= low && value <= high;
    }

    public static StarweaveFollowupProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw new IOException("Oversized or missing Starweave declaration");
        try (var r = new JsonReader(new StringReader(json))) {
            r.setStrictness(Strictness.STRICT);
            var seen = new HashSet<String>();
            var refs = new HashMap<String, String>();
            r.beginObject();
            while (r.hasNext()) {
                String field = r.nextName();
                if (!seen.add(field)) throw new IOException("Duplicate Starweave declaration field");
                if (field.equals("schemaVersion") || field.equals("frameIntervalTicks") || field.equals("launchOffset")) {
                    double expected = field.equals("schemaVersion") ? 1 : field.equals("frameIntervalTicks") ? 2 : .35;
                    if (r.peek() != JsonToken.NUMBER || r.nextDouble() != expected)
                        throw new IOException("Invalid Starweave declaration number");
                } else if (FIXED.containsKey(field) && r.peek() == JsonToken.STRING) {
                    if (!FIXED.get(field).equals(r.nextString())) throw new IOException("Invalid Starweave declaration field");
                } else if (PARAMS.contains(field) && r.peek() == JsonToken.STRING) {
                    String value = r.nextString();
                    if (!value.matches("[a-z][A-Za-z0-9]{0,63}")) throw new IOException("Invalid Starweave REST parameter");
                    refs.put(field, value);
                } else throw new IOException("Unexpected Starweave declaration field");
            }
            r.endObject();
            if (seen.size() != FIXED.size() + PARAMS.size() + 3 || refs.size() != PARAMS.size()
                    || Set.copyOf(refs.values()).size() != PARAMS.size() || r.peek() != JsonToken.END_DOCUMENT)
                throw new IOException("Incomplete Starweave declaration");
            return new StarweaveFollowupProgram(refs);
        } catch (IllegalStateException | IllegalArgumentException invalid) {
            throw new IOException("Invalid Starweave declaration", invalid);
        }
    }
}
