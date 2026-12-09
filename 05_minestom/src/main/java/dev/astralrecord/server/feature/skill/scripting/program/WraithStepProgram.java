package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.JsonObject;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** 承認済み宣言。戦闘では準備済みの能力だけを使う。 */
public final class WraithStepProgram {
    public static final String ID = "phantom_archer_wraith_step";
    public static final String RETREAT = "phantom_archer_mist_retreat";
    public static final String SHADOW = "phantom_archer_shadow_stitch";
    public static final String SOUL = "phantom_archer_soul_pierce";
    public static final String ECLIPSE = "phantom_archer_eclipse_shot";
    private static final List<String> RELEASE = List.of(SHADOW, SOUL, ECLIPSE);
    private static final Map<String, String> STRINGS = Map.ofEntries(
            Map.entry("operation", "reserveOnePhantomArrow"),
            Map.entry("armOn", RETREAT), Map.entry("armPhase", "successfulBackstep"),
            Map.entry("releasePhase", "afterPrimaryProjectileLaunch"),
            Map.entry("deadline", "exclusive"), Map.entry("replace", "one"),
            Map.entry("clearOn", "passiveDeactivationOrOwnerInvalidation"),
            Map.entry("weaponAtRelease", "usableBow"),
            Map.entry("durationParam", "readyDurationTicks"), Map.entry("ratioParam", "phantomDamageRatio"),
            Map.entry("impact", "singleUnmarkedRangedHit"));

    private final Set<String> releaseOn;

    private WraithStepProgram(List<String> releaseOn) { this.releaseOn = Set.copyOf(releaseOn); }

    public static boolean participant(String implementation) {
        return RETREAT.equals(implementation) || RELEASE.contains(implementation);
    }

    public static boolean validMaster(JsonObject master) {
        return master.get("params") instanceof JsonObject params && validParameters(params);
    }

    private static boolean validParameters(JsonObject params) {
        double duration = number(params, "readyDurationTicks");
        double multiplier = number(params, "phantomDamageRatio");
        return Double.isFinite(duration) && Math.rint(duration) == duration && duration >= 1 && duration <= 400
                && Double.isFinite(multiplier) && multiplier > 0;
    }

    public record Published(MasterData.Snapshot master, String generation, WraithStepProgram program) {
        public Published {
            Objects.requireNonNull(master);
            Objects.requireNonNull(generation);
            Objects.requireNonNull(program);
        }

        public boolean matches(MasterData.Snapshot snapshot, String version) {
            return master == snapshot && generation.equals(version);
        }

        public ArmPlan resolve(JsonObject params) {
            if (!validParameters(params)) return null;
            return new ArmPlan(this, (int) number(params, "readyDurationTicks"), number(params, "phantomDamageRatio"));
        }
    }

    public record ArmPlan(Published published, int ticks, double multiplier) {
        public Grant arm(long now, BooleanSupplier owner) {
            return new Grant(published, Math.addExact(now, ticks), multiplier, owner);
        }
    }

    public record Grant(Published published, long expiresAt, double multiplier, BooleanSupplier owner) {
        public boolean permits(String action) { return published.program().releaseOn.contains(action); }

        public double damage(String action, long now, boolean bound, boolean usableBow, double base) {
            if (!permits(action) || now >= expiresAt || !bound || !usableBow || !owner.getAsBoolean()) return 0d;
            double damage = base * multiplier;
            return Double.isFinite(damage) && damage > 0 ? damage : 0d;
        }
    }

    private static double number(JsonObject params, String name) {
        var value = params.get(name);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()
                ? value.getAsDouble() : Double.NaN;
    }

    public static WraithStepProgram parse(String json) throws IOException {
        if (json.length() > 2048) throw new IOException("Oversized Wraith Step declaration");
        try (var r = new JsonReader(new StringReader(json))) {
            r.setStrictness(Strictness.STRICT);
            r.beginObject();
            var seen = new HashSet<String>();
            var release = new ArrayList<String>(3);
            while (r.hasNext()) {
                String field = r.nextName();
                if (!seen.add(field)) throw new IOException("Duplicate Wraith Step field");
                switch (field) {
                    case "schemaVersion" -> {
                        if (r.peek() != JsonToken.NUMBER || !"1".equals(r.nextString()))
                            throw new IOException("Unexpected Wraith Step version");
                    }
                    case "releaseOn" -> {
                        r.beginArray();
                        while (r.hasNext()) {
                            if (r.peek() != JsonToken.STRING || release.size() == RELEASE.size())
                                throw new IOException("Unexpected Wraith Step release action");
                            String action = r.nextString();
                            if (!RELEASE.contains(action) || release.contains(action))
                                throw new IOException("Unsupported or duplicate Wraith Step release action");
                            release.add(action);
                        }
                        r.endArray();
                        if (release.isEmpty()) throw new IOException("Wraith Step needs a release action");
                    }
                    default -> {
                        if (!STRINGS.containsKey(field) || r.peek() != JsonToken.STRING
                                || !STRINGS.get(field).equals(r.nextString()))
                            throw new IOException("Unexpected Wraith Step field");
                    }
                }
            }
            r.endObject();
            if (seen.size() != STRINGS.size() + 2 || r.peek() != JsonToken.END_DOCUMENT)
                throw new IOException("Incomplete Wraith Step declaration");
            return new WraithStepProgram(release);
        } catch (IllegalStateException invalid) {
            throw new IOException("Invalid Wraith Step JSON", invalid);
        }
    }
}
