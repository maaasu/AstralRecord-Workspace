package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** 詠唱短縮率だけを計算する準備済み宣言。履歴やキャラクター情報は保持しない。 */
public final class ArcaneFlowProgram {
    private static final String MASTER_PERCENT = "castTimeReductionPercent";
    private static final Map<String, String> POLICY = Map.of(
            "phase", "beforeMagicCastTiming",
            "history", "lastAcceptedImplementation",
            "condition", "differentImplementation",
            "percentKey", MASTER_PERCENT,
            "missingOrNonNumeric", "legacyDefault",
            "nonFinite", "noReduction",
            "range", "legacyClamp");

    // 互換用の既定値と上限。通常の割合はレベル・シジル適用済みの REST マスターを使う。
    private static final double LEGACY_DEFAULT = 5d;
    private static final double LEGACY_MAXIMUM = 10d;

    private ArcaneFlowProgram() {}

    /** 同じRESTマスターでも、外部スクリプト更新前後の世代は異なる。 */
    public record Published(MasterData.Snapshot master, String generation, ArcaneFlowProgram program) {
        public Published {
            Objects.requireNonNull(master);
            if (Objects.requireNonNull(generation).isBlank()) throw new IllegalArgumentException("Blank cast script generation");
            Objects.requireNonNull(program);
        }

        public boolean matches(MasterData.Snapshot expectedMaster, String expectedGeneration) {
            return master == expectedMaster && generation.equals(expectedGeneration);
        }
    }

    public static ArcaneFlowProgram parse(String json) throws IOException {
        if (json.length() > 1024) throw new IOException("Arcane Flow declaration is too large");
        var missing = new HashMap<>(POLICY);
        boolean version = false;
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            reader.beginObject();
            while (reader.hasNext()) {
                String key = reader.nextName();
                if ("schemaVersion".equals(key)) {
                    if (version || reader.peek() != JsonToken.NUMBER || !"1".equals(reader.nextString()))
                        throw new IOException("Invalid Arcane Flow schema version");
                    version = true;
                } else {
                    String expected = missing.remove(key);
                    if (expected == null || reader.peek() != JsonToken.STRING || !expected.equals(reader.nextString()))
                        throw new IOException("Unknown, repeated or unsupported Arcane Flow field: " + key);
                }
            }
            reader.endObject();
            if (!version || !missing.isEmpty() || reader.peek() != JsonToken.END_DOCUMENT)
                throw new IOException("Incomplete Arcane Flow declaration");
            return new ArcaneFlowProgram();
        } catch (IllegalStateException | NumberFormatException malformed) {
            throw new IOException("Malformed Arcane Flow declaration", malformed);
        }
    }

    /**
     * null のマスター入力は未バインド、null の実装IDは履歴なし。ホストが同じキャラクターの現行値を渡す。
     * 履歴には物理スキルも含む。履歴更新、消費、クールタイム確定・丸めはここでは行わない。
     */
    public double castTimeReduction(String nextImplementationId, boolean magic, String lastAcceptedImplementationId,
                                    JsonObject boundResolvedParameters) {
        if (!magic || boundResolvedParameters == null || lastAcceptedImplementationId == null
                || lastAcceptedImplementationId.equals(nextImplementationId)) return 0d;
        var raw = boundResolvedParameters.get(MASTER_PERCENT);
        double value = raw instanceof JsonPrimitive numeric && numeric.isNumber() ? numeric.getAsDouble() : LEGACY_DEFAULT;
        return Double.isFinite(value) ? Math.clamp(value, 0d, LEGACY_MAXIMUM) : 0d;
    }
}
