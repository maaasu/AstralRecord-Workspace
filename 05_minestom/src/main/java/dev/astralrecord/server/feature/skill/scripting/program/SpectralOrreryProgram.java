package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.*;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.skill.SkillDefinition;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.Set;

/** Approved guest declaration. The hit path only reads validated immutable data. */
public final class SpectralOrreryProgram {
    public static final String ID = "wizard_spectral_orrery";
    public record Published(MasterData.Snapshot master, String generation, SpectralOrreryProgram program) {
        public Published { Objects.requireNonNull(master); Objects.requireNonNull(generation); Objects.requireNonNull(program); }
        public boolean matches(MasterData.Snapshot expected, String expectedGeneration) {
            return master == expected && generation.equals(expectedGeneration);
        }
    }
    public record Transition(int retained, int added, boolean reserve) {}
    public record Values(double range, double radius, int maxTargets, int window, double ratio) {}
    public record Visual(double chargeY, double chargeRadius, double radiusPerLayer, int chargePoints,
                         int ringPoints, int upperRingPoints, double upperY, double upperScale, float volume, float pitch) {}
    private record Parameter(String key, double fallback, double min, double max, boolean integer) {
        public double resolve(JsonObject params) {
            var raw = params.get(key);
            if (!(raw instanceof JsonPrimitive p) || !p.isNumber()) return fallback;
            double n = p.getAsDouble();
            return Double.isFinite(n) && n >= min && n <= max && (!integer || n == Math.rint(n)) ? n : fallback;
        }
    }

    private final Transition[] transitions = new Transition[56];
    private final Parameter range, radius, targets, window, ratio;
    private final Visual visual;
    private final int delay;

    private SpectralOrreryProgram(JsonObject root) {
        fields(root,"version","phase","elements","transitions","chain","parameters","settlement","standardEffects");
        integer(root.get("version"),1,1);
        label(root,"phase","effectiveDirectMagicMobHit");
        labels(root,"elements","FIRE","ICE","LIGHTNING");
        var table = root.getAsJsonArray("transitions");
        if (table.size() != transitions.length) throw new IllegalArgumentException("Orrery table size");
        for (int i = 0; i < transitions.length; i++) {
            int n = integer(table.get(i),0,127), previous = i / 8, incoming = i % 8;
            int retained = n & 7, added = n >> 3 & 7;
            boolean reserve = (n & 64) != 0;
            if (retained == 7 || (added & ~incoming) != 0 || (added & previous) != 0
                    || reserve && (retained != 0 || added == 0 || (previous | added) != 7)
                    || !reserve && retained != (previous | added)) throw new IllegalArgumentException("Orrery transition");
            transitions[i] = new Transition(retained,added,reserve);
        }
        var chain = root.getAsJsonObject("chain");
        fields(chain,"expiry","start","delayedReleaseTicks");
        label(chain,"expiry","afterWindow");
        label(chain,"start","firstNewElement");
        delay = integer(chain.get("delayedReleaseTicks"),1,1);
        var parameters = root.getAsJsonObject("parameters");
        fields(parameters,"range","radius","maxTargets","window","ratio");
        range = param(parameters,"range","range",1,32,false);
        radius = param(parameters,"radius","radius",.1,5,false);
        targets = param(parameters,"maxTargets","maxTargets",1,5,true);
        window = param(parameters,"window","chainWindowTicks",20,400,true);
        ratio = param(parameters,"ratio","damageRatio",.01,2,false);
        var settle = root.getAsJsonObject("settlement");
        fields(settle,"cost","cooldown","recursion");
        label(settle,"cost","resolvedPassive");
        label(settle,"cooldown","onSuccessfulSettlement");
        label(settle,"recursion","suppress");
        var fx = root.getAsJsonObject("standardEffects");
        fields(fx,"charge","release","hitParticle");
        label(fx,"hitParticle","ENCHANTED_HIT");
        var charge = fx.getAsJsonObject("charge");
        fields(charge,"y","startRadius","stepRadius","points","particles");
        labels(charge,"particles","FLAME","SNOWFLAKE","ELECTRIC_SPARK");
        var release = fx.getAsJsonObject("release");
        fields(release,"lowPoints","highPoints","highY","highRadiusMultiplier","particles","sound","volume","pitch");
        labels(release,"particles","END_ROD","ELECTRIC_SPARK");
        label(release,"sound","block.amethyst_block.resonate");
        visual = new Visual(number(charge.get("y"),-2,2),number(charge.get("startRadius"),.05,3),
                number(charge.get("stepRadius"),0,2),integer(charge.get("points"),1,64),
                integer(release.get("lowPoints"),1,64),integer(release.get("highPoints"),1,64),
                number(release.get("highY"),-2,2),number(release.get("highRadiusMultiplier"),.05,2),
                (float) number(release.get("volume"),0,2),(float) number(release.get("pitch"),.1,2));
    }

    public Transition transition(int previous,int incoming) { return transitions[previous * 8 + incoming]; }
    public int delay() { return delay; }
    public Visual visual() { return visual; }
    public Values resolve(JsonObject p) {
        return new Values(range.resolve(p),radius.resolve(p),(int) targets.resolve(p),(int) window.resolve(p),ratio.resolve(p));
    }

    /** Incompatible REST never replaces the last approved master/program pair. */
    public static void validateMaster(JsonObject row) throws IOException {
        try {
            var definition = new SkillDefinition(row);
            int maximum = row.has("maxLevel") ? integer(row.get("maxLevel"),1,100) : 1;
            if (!definition.bindRequired() || !definition.allowedSigils().isEmpty() || definition.sigilSlots(maximum) != 0)
                throw new IllegalArgumentException("Invalid binding or sigils");
            label(row,"resourceType","MANA");
            number(row.get("resourceCost"),1,100);
            integer(row.get("cooldownTicks"),40,1200);
            if (row.has("castTimeTicks")) integer(row.get("castTimeTicks"),0,0);
            if (row.has("params")) validateParameters(row.getAsJsonObject("params"));
            if (row.has("levels")) {
                for (var item : row.getAsJsonArray("levels")) {
                    var level = item.getAsJsonObject();
                    integer(level.get("level"),2,maximum);
                    if (level.has("cooldownTicksDelta")) integer(level.get("cooldownTicksDelta"),-1200,1200);
                    if (level.has("castTimeTicksDelta")) integer(level.get("castTimeTicksDelta"),0,0);
                    if (level.has("resourceCostDelta")) number(level.get("resourceCostDelta"),-100,100);
                    if (level.has("paramDeltas")) {
                        for (var delta : level.getAsJsonObject("paramDeltas").entrySet())
                            number(delta.getValue(),-400,400);
                    }
                }
            }
            for (int level = 1; level <= maximum; level++) {
                var resolved = definition.resolve(new CharacterState.Skill(ID,level),ignored -> null);
                var costs = resolved.costs();
                double mana = costs.getOrDefault(SkillDefinition.Resource.MANA,Double.NaN);
                if (costs.size() != 1 || !Double.isFinite(mana) || mana < 1 || mana > 100
                        || resolved.cooldownTicks() < 40 || resolved.cooldownTicks() > 1200 || resolved.castTicks() != 0)
                    throw new IllegalArgumentException("Invalid resolved settlement");
                validateParameters(resolved.params());
            }
        } catch (IllegalStateException | IllegalArgumentException | ArithmeticException | NullPointerException bad) {
            throw new IOException("Invalid Spectral Orrery REST master",bad);
        }
    }

    private static void validateParameters(JsonObject p) {
        if (p.has("damageRatio")) number(p.get("damageRatio"),.01,2);
        if (p.has("radius")) number(p.get("radius"),.1,5);
        if (p.has("range")) number(p.get("range"),1,32);
        if (p.has("maxTargets")) integer(p.get("maxTargets"),1,5);
        if (p.has("chainWindowTicks")) integer(p.get("chainWindowTicks"),20,400);
    }

    public static SpectralOrreryProgram parse(String json) throws IOException {
        if (json == null || json.length() > 4096) throw new IOException("Orrery declaration exceeds its limit");
        try (var in = new JsonReader(new StringReader(json))) {
            in.setStrictness(Strictness.STRICT);
            var root = read(in,0).getAsJsonObject();
            if (in.peek() != JsonToken.END_DOCUMENT) throw new IOException("Trailing Orrery values");
            return new SpectralOrreryProgram(root);
        } catch (IllegalStateException | IllegalArgumentException | ArithmeticException | NullPointerException bad) {
            throw new IOException("Invalid Orrery declaration",bad);
        }
    }

    private static JsonElement read(JsonReader in,int depth) throws IOException {
        if (depth > 8) throw new IOException("Orrery nesting too deep");
        return switch (in.peek()) {
            case BEGIN_OBJECT -> {
                var object = new JsonObject();
                in.beginObject();
                while (in.hasNext()) {
                    var key = in.nextName();
                    if (object.has(key)) throw new IOException("Duplicate Orrery key");
                    object.add(key,read(in,depth + 1));
                }
                in.endObject();
                yield object;
            }
            case BEGIN_ARRAY -> {
                var array = new JsonArray();
                in.beginArray();
                while (in.hasNext()) array.add(read(in,depth + 1));
                in.endArray();
                yield array;
            }
            case STRING -> new JsonPrimitive(in.nextString());
            case NUMBER -> new JsonPrimitive(new BigDecimal(in.nextString()));
            default -> throw new IOException("Unexpected Orrery value");
        };
    }

    private static void fields(JsonObject o,String... names) {
        if (!o.keySet().equals(Set.of(names))) throw new IllegalArgumentException("Orrery fields");
    }
    private static void label(JsonObject o,String key,String value) {
        if (!new JsonPrimitive(value).equals(o.get(key))) throw new IllegalArgumentException(key);
    }
    private static void labels(JsonObject o,String key,String... values) {
        var a = o.getAsJsonArray(key);
        if (a.size() != values.length) throw new IllegalArgumentException(key);
        for (int i = 0; i < a.size(); i++)
            if (!new JsonPrimitive(values[i]).equals(a.get(i))) throw new IllegalArgumentException(key);
    }
    private static double number(JsonElement raw,double min,double max) {
        if (!(raw instanceof JsonPrimitive p) || !p.isNumber()) throw new IllegalArgumentException("Expected number");
        double n = p.getAsDouble();
        if (!Double.isFinite(n) || n < min || n > max) throw new IllegalArgumentException("Out of bounds");
        return n;
    }
    private static int integer(JsonElement raw,int min,int max) {
        number(raw,min,max);
        return raw.getAsBigDecimal().intValueExact();
    }
    private static Parameter param(JsonObject o,String name,String key,double min,double max,boolean integer) {
        var value = o.getAsJsonObject(name);
        fields(value,"key","fallback");
        label(value,"key",key);
        return new Parameter(key,integer ? integer(value.get("fallback"),(int) min,(int) max)
                : number(value.get("fallback"),min,max),min,max,integer);
    }
}
