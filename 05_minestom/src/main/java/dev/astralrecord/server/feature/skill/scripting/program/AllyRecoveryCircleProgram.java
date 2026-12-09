package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/** 承認済みゲストの陣レシピ。RESTと一致してから発動へ渡す。ゲーム状態は持たない。 */
public final class AllyRecoveryCircleProgram {
    public static final String CAPABILITY = "shared-ally-recovery-circle-v1";
    public static final String HOOK = "declareAllyRecoveryCircle";
    public static final String BINDINGS = "scriptBindingsV2";
    public static final String FAMILY = "allyRecoveryCircle";
    private static final Pattern KEY = Pattern.compile("[a-z0-9][a-z0-9_.-]{0,95}");
    private static final Set<String> FIELDS = Set.of("capability", "pool", "art");

    public enum Art { ENCHANTED_HIT, HEART, END_ROD }
    public enum Pool {
        SHIELD(Art.ENCHANTED_HIT), HP(Art.HEART), ENG(Art.END_ROD);
        private final Art art;

        Pool(Art art) { this.art = art; }
    }

    private record LegacySlot(Pool pool, String scope) {}
    // 起動中の旧経路が作った陣も、同種の新発動で置き換える互換名。新しいIDは追加不要。
    private static final Map<String, LegacySlot> LEGACY = Map.of(
            "archmage_aegis_circle", new LegacySlot(Pool.SHIELD, "AEGIS"),
            "archmage_renewal_circle", new LegacySlot(Pool.HP, "RENEWAL"),
            "archmage_vigor_circle", new LegacySlot(Pool.ENG, "VIGOR"));

    public record Binding(String implementationId, Pool pool, Art art) {
        public Binding {
            if (!KEY.matcher(Objects.requireNonNull(implementationId)).matches()
                    || Objects.requireNonNull(pool).art != Objects.requireNonNull(art))
                throw new IllegalArgumentException("Invalid ally recovery circle binding");
            LegacySlot slot = LEGACY.get(implementationId);
            if (slot != null && slot.pool() != pool)
                throw new IllegalArgumentException("Incompatible ally recovery circle legacy scope");
        }

        public String scope() {
            var legacy = LEGACY.get(implementationId);
            return legacy == null ? CAPABILITY + ":" + implementationId : legacy.scope();
        }
    }

    public record Plan(Binding binding, double range, double radius, double power, int duration, int interval) {}

    /** 未照合のゲスト宣言だけで戦闘計画を作れないよう、公開側でREST照合済みの型へ変える。 */
    public static final class Approved {
        private final Binding binding;

        private Approved(Binding binding) { this.binding = binding; }

        public Binding binding() { return binding; }

        public Optional<Plan> resolve(JsonObject values) {
            var fields = marker(values);
            if (fields == null || !CAPABILITY.equals(text(fields, "capability"))
                    || !binding.pool().name().equals(text(fields, "pool")) || !binding.art().name().equals(text(fields, "art")))
                return Optional.empty();
            return resolveValues(binding, values);
        }
    }

    private final Binding guest;

    private AllyRecoveryCircleProgram(Binding guest) { this.guest = guest; }

    public Approved approve(Binding expectedMaster) throws IOException {
        if (!guest.equals(expectedMaster)) throw new IOException("REST and guest ally recovery circle bindings differ");
        return new Approved(guest);
    }

    public static Binding masterBinding(String rowId, JsonObject row) throws IOException {
        if (row == null || row.has("scriptBinding") || !"SKILL".equals(text(row, "type"))
                || rowId == null || !KEY.matcher(rowId).matches() || !rowId.equals(text(row, "id"))
                || (row.has("passive") && !row.get("passive").isJsonNull())
                || !(row.get("params") instanceof JsonObject params))
            throw new IOException("Invalid REST ally recovery circle binding");
        var fields = marker(params);
        if (fields == null) throw new IOException("Invalid REST ally recovery circle binding marker");
        var binding = binding(text(row, "implementationId"), text(fields, "capability"),
                text(fields, "pool"), text(fields, "art"));
        if (resolveValues(binding, params).isEmpty()) throw new IOException("Invalid REST ally recovery circle parameters");
        return binding;
    }

    public static AllyRecoveryCircleProgram parseGuest(String implementationId, String source) throws IOException {
        if (source == null || source.length() > 1024) throw new IOException("Invalid ally recovery circle declaration size");
        try (var reader = new JsonReader(new StringReader(source))) {
            reader.setStrictness(Strictness.STRICT);
            var fields = new HashMap<String, String>();
            reader.beginObject();
            while (reader.hasNext()) {
                String key = reader.nextName();
                if (!FIELDS.contains(key) || fields.containsKey(key) || reader.peek() != JsonToken.STRING)
                    throw new IOException("Invalid ally recovery circle field: " + key);
                fields.put(key, reader.nextString());
            }
            reader.endObject();
            if (!FIELDS.equals(fields.keySet()) || reader.peek() != JsonToken.END_DOCUMENT)
                throw new IOException("Incomplete ally recovery circle declaration");
            return new AllyRecoveryCircleProgram(binding(implementationId, fields.get("capability"),
                    fields.get("pool"), fields.get("art")));
        } catch (IllegalArgumentException | IllegalStateException failure) {
            throw new IOException("Invalid guest ally recovery circle declaration", failure);
        }
    }

    /** 旧JARが厳格に読む scriptBinding を変更せず、v2の当該能力だけを検査する。 */
    private static JsonObject marker(JsonObject params) {
        if (params == null || params.has("scriptBinding") || !(params.get(BINDINGS) instanceof JsonObject bindings)
                || !(bindings.get(FAMILY) instanceof JsonObject fields) || !FIELDS.equals(fields.keySet())) return null;
        return fields;
    }

    private static Binding binding(String id, String capability, String pool, String art) throws IOException {
        if (!CAPABILITY.equals(capability)) throw new IOException("Invalid ally recovery circle capability");
        try {
            return new Binding(id, Pool.valueOf(pool), Art.valueOf(art));
        } catch (IllegalArgumentException | NullPointerException failure) {
            throw new IOException("Invalid ally recovery circle pool or art", failure);
        }
    }

    private static Optional<Plan> resolveValues(Binding binding, JsonObject values) {
        double range = bounded(values, "range", 128);
        double radius = bounded(values, "radius", 32);
        double power = bounded(values, "power", 1);
        int duration = cadence(values, "durationTicks", 12000);
        int interval = cadence(values, "pulseTicks", 12000);
        if (range == 0 || radius == 0 || power == 0 || duration == 0 || interval == 0) return Optional.empty();
        return Optional.of(new Plan(binding, range, radius, power, duration, interval));
    }

    private static double bounded(JsonObject values, String key, double maximum) {
        if (values != null && values.get(key) instanceof JsonPrimitive value && value.isNumber()) {
            double number = value.getAsDouble();
            return Double.isFinite(number) && number > 0 && number <= maximum ? number : 0;
        }
        return 0;
    }

    private static int cadence(JsonObject values, String key, int maximum) {
        double value = bounded(values, key, maximum);
        return value >= 10 && value % 10 == 0 ? (int) value : 0;
    }

    private static String text(JsonObject values, String key) {
        return values.get(key) instanceof JsonPrimitive value && value.isString() ? value.getAsString() : "";
    }
}
