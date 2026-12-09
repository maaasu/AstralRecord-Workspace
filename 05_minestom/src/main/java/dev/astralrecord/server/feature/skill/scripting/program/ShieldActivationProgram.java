package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** 通常シールドの上限だけを計算する検証済みの不変プラン。 */
public final class ShieldActivationProgram {
    public static final String ID = "swordsman_shield_activate";
    private static final Map<String, String> SYMBOLS = Map.of(
            "id", ID, "phase", "normalShieldMaximum", "targetStat", "MAX_SHIELD",
            "operation", "eligibleNonnegativeOrZero");
    private static final ShieldActivationProgram VALIDATED = new ShieldActivationProgram();

    private ShieldActivationProgram() {}

    /** マスターと同時に公開する不変値。ティックごとに作り直さない。 */
    public record Published(MasterData.Snapshot masters, ShieldActivationProgram program) {
        public Published {
            Objects.requireNonNull(masters);
            Objects.requireNonNull(program);
        }
    }

    public static ShieldActivationProgram parse(String declaration) throws IOException {
        if (declaration.length() > 512) throw new IOException("Shield activation declaration is too large");
        var remaining = new HashMap<>(SYMBOLS);
        boolean validVersion = false;
        try (var reader = new JsonReader(new StringReader(declaration))) {
            reader.setStrictness(Strictness.STRICT);
            reader.beginObject();
            while (reader.hasNext()) {
                String key = reader.nextName();
                if (key.equals("schemaVersion")) {
                    if (validVersion || reader.peek() != JsonToken.NUMBER || !reader.nextString().equals("1"))
                        throw new IOException("Unsupported or repeated shield activation schema");
                    validVersion = true;
                } else {
                    String expected = remaining.remove(key);
                    if (expected == null || reader.peek() != JsonToken.STRING || !expected.equals(reader.nextString()))
                        throw new IOException("Unsupported or repeated shield activation field: " + key);
                }
            }
            reader.endObject();
            if (!validVersion || !remaining.isEmpty() || reader.peek() != JsonToken.END_DOCUMENT)
                throw new IOException("Incomplete shield activation declaration");
            return VALIDATED;
        } catch (IllegalStateException malformed) {
            throw new IOException("Malformed shield activation declaration", malformed);
        }
    }

    /**
     * 習得・使用可否はゲーム側が現行のキャラクターに対して確認する。未設定の上限はホストが 0 を渡す。
     * 現在値・一時シールド・回復条件は変更しない。ゲスト評価・ロック・I/O は行わない。
     */
    public double normalMaximum(boolean eligible, double resolvedMaximum) {
        if (!Double.isFinite(resolvedMaximum)) throw new IllegalArgumentException("Non-finite shield maximum");
        return eligible ? Math.max(0d, resolvedMaximum) : 0d;
    }
}
