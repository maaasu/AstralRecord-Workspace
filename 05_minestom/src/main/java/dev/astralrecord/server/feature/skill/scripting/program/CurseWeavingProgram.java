package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.io.StringReader;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** 稼働中の着弾ではGraalを使用せず、承認済みTypeScriptの適用表だけを参照する。 */
public final class CurseWeavingProgram {
    public static final String ID = "phantom_archer_curse_weaving";
    public static final String SOUL = "phantom_archer_soul_pierce";
    private static final String ECLIPSE = "phantom_archer_eclipse_shot";
    private static final String RATIO = "markBonusRatio";
    private static final int MARK_MAX = 3;
    private final boolean[] soulBound;
    private final double fallback;

    public record Published(MasterData.Snapshot master, String generation, CurseWeavingProgram program) {
        public Published { Objects.requireNonNull(master); Objects.requireNonNull(generation); Objects.requireNonNull(program); }
        public boolean matches(MasterData.Snapshot expected, String expectedGeneration) {
            return master == expected && generation.equals(expectedGeneration);
        }
    }

    public record Plan(CurseWeavingProgram program, double ratio) {
        public double perMark(int marks) {
            return marks > 0 && marks <= MARK_MAX && program.soulBound[marks] ? ratio : 0;
        }
    }
    private CurseWeavingProgram(boolean[] soulBound, double fallback) {
        this.soulBound = soulBound;
        this.fallback = fallback;
    }

    public Plan resolve(JsonObject params) {
        var raw = params.get(RATIO);
        double value = raw == null ? fallback : ratio(raw);
        return value > 0 ? new Plan(this,value) : null;
    }

    private static double ratio(com.google.gson.JsonElement raw) {
        if (!(raw instanceof JsonPrimitive number) || !number.isNumber()) return 0;
        double value = number.getAsDouble();
        // Three stacks must remain representable before the existing combat calculation.
        return Double.isFinite(value) && value > 0 && Double.isFinite(value * MARK_MAX) ? value : 0;
    }

    public static boolean validMaster(JsonObject row) {
        var def = new dev.astralrecord.server.feature.skill.SkillDefinition(row);
        return def.bindRequired() && def.maxLevel() == 1 && def.allowedSigils().isEmpty() && def.sigilSlots(1) == 0
                && row.get("params") instanceof JsonObject p && ratio(p.get(RATIO)) > 0;
    }

    public static CurseWeavingProgram parse(String source) throws IOException {
        if (source == null || source.length() > 2048) throw new IOException("Curse Weaving declaration too large");
        try (var r = new JsonReader(new StringReader(source))) {
            r.setStrictness(Strictness.STRICT);
            var seen = new HashSet<String>();
            boolean[] soulBound = null;
            double fallback = 0;
            r.beginObject();
            while (r.hasNext()) {
                var key = r.nextName();
                if (!seen.add(key)) throw new IOException("Duplicate Curse Weaving field");
                switch (key) {
                    case "version" -> expect(r,JsonToken.NUMBER,"1");
                    case "phase" -> expect(r,JsonToken.STRING,"beforeMarkedArrowDamage");
                    case "order" -> expect(r,JsonToken.STRING,"addToPerMarkBeforeConditionMultiplier");
                    case "maxSharedMarks" -> expect(r,JsonToken.NUMBER,"3");
                    case "actions" -> {
                        r.beginArray();
                        for (var id : List.of(SOUL,ECLIPSE)) expect(r,JsonToken.STRING,id);
                        r.endArray();
                    }
                    case "eligible" -> {
                        soulBound = new boolean[4];
                        r.beginArray();
                        for (int action = 0; action < 2; action++) {
                            r.beginArray();
                            for (int slot = 0; slot < 8; slot++) {
                                if (r.peek() != JsonToken.BOOLEAN) throw new IOException("Expected eligibility boolean");
                                boolean allowed = r.nextBoolean();
                                if (allowed && (action != 0 || slot <= 4))
                                    throw new IOException("Unsafe Curse Weaving eligibility");
                                if (action == 0 && slot > 4) soulBound[slot - 4] = allowed;
                            }
                            r.endArray();
                        }
                        r.endArray();
                    }
                    case "parameter" -> {
                        var parameters = new HashSet<String>();
                        r.beginObject();
                        while (r.hasNext()) {
                            var parameter = r.nextName();
                            if (!parameters.add(parameter)) throw new IOException("Duplicate Curse Weaving parameter");
                            switch (parameter) {
                                case "key" -> expect(r,JsonToken.STRING,RATIO);
                                case "fallback" -> {
                                    if (r.peek() != JsonToken.NUMBER) throw new IOException("Invalid Curse Weaving ratio");
                                    fallback = r.nextDouble();
                                }
                                default -> throw new IOException("Unknown Curse Weaving parameter");
                            }
                        }
                        r.endObject();
                        if (!parameters.equals(Set.of("key","fallback"))) throw new IOException("Incomplete parameter");
                    }
                    default -> throw new IOException("Unknown Curse Weaving field");
                }
            }
            r.endObject();
            if (r.peek() != JsonToken.END_DOCUMENT || seen.size() != 7 || soulBound == null
                    || !Double.isFinite(fallback * MARK_MAX) || fallback <= 0) throw new IOException("Incomplete declaration");
            return new CurseWeavingProgram(soulBound,fallback);
        } catch (IllegalStateException | IllegalArgumentException bad) {
            throw new IOException("Invalid Curse Weaving declaration",bad);
        }
    }

    private static void expect(JsonReader r, JsonToken type, String expected) throws IOException {
        if (r.peek() != type || !expected.equals(r.nextString())) throw new IOException("Unexpected Curse Weaving declaration");
    }
}
