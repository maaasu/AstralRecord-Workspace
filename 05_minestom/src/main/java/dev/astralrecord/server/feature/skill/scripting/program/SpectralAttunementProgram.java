package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.util.HashSet;
import java.util.Map;

/** Approved, inert normal-bow hit declaration. The guest is not invoked on hit. */
public final class SpectralAttunementProgram {
    public static final String ID = "phantom_archer_spectral_attunement";

    public record Published(dev.astralrecord.server.infrastructure.master.MasterData.Snapshot master,
                            String generation, SpectralAttunementProgram program) {
        public Published {
            java.util.Objects.requireNonNull(master);
            java.util.Objects.requireNonNull(generation);
            java.util.Objects.requireNonNull(program);
        }

        public boolean matches(dev.astralrecord.server.infrastructure.master.MasterData.Snapshot snapshot, String version) {
            return master == snapshot && generation.equals(version);
        }
    }
    public static final String HOOK = "compileSpectralAttunement";
    private static final Map<String, String> STRINGS = Map.of("operation", "addSharedSpectralMark",
            "phase", "effectiveNormalBowHit", "presentation", "spectralResonance");

    private SpectralAttunementProgram() {}

    public static SpectralAttunementProgram parse(String json) throws IOException {
        if (json.length() > 1024) throw new IOException("Oversized spectral attunement declaration");
        try (var r = new JsonReader(new StringReader(json))) {
            r.setStrictness(Strictness.STRICT);
            r.beginObject();
            var seen = new HashSet<String>();
            while (r.hasNext()) {
                String field = r.nextName();
                if (!seen.add(field)) throw new IOException("Duplicate spectral attunement field");
                if (field.equals("version")) {
                    if (r.peek() != JsonToken.NUMBER || !r.nextString().equals("1"))
                        throw new IOException("Unexpected spectral attunement version");
                } else if (!STRINGS.containsKey(field) || r.peek() != JsonToken.STRING
                        || !STRINGS.get(field).equals(r.nextString())) {
                    throw new IOException("Unexpected spectral attunement field");
                }
            }
            r.endObject();
            if (seen.size() != STRINGS.size() + 1 || r.peek() != JsonToken.END_DOCUMENT)
                throw new IOException("Incomplete spectral attunement declaration");
            return new SpectralAttunementProgram();
        } catch (IllegalStateException invalid) {
            throw new IOException("Invalid spectral attunement JSON", invalid);
        }
    }

    public boolean marks(boolean effective, boolean hasMob, boolean retainedBow, boolean bound) {
        return effective && hasMob && retainedBow && bound;
    }
}
