package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.util.HashSet;

/** Tick 側に引き渡す不変の宣言。プレイヤー、待機中の権利、ゲスト環境は保持しない。 */
public final class HunterSpellStepProgram {
    public static final String ID = "hunter_spell_step";
    private final String windowParam;

    private HunterSpellStepProgram(String windowParam) { this.windowParam = windowParam; }

    public static HunterSpellStepProgram parse(String input) throws IOException {
        if (input == null || input.length() > 512) throw invalid();
        String windowParam = null;
        var fields = new HashSet<String>();
        try (var reader = new JsonReader(new StringReader(input))) {
            reader.setStrictness(Strictness.STRICT);
            reader.beginObject();
            while (reader.hasNext()) {
                String key = reader.nextName();
                if (!fields.add(key)) throw invalid();
                switch (key) {
                    case "schemaVersion" -> {
                        if (reader.peek() != JsonToken.NUMBER || !"1".equals(reader.nextString())) throw invalid();
                    }
                    case "arm" -> require(reader, "acceptedRangedCast");
                    case "windowParam" -> windowParam = require(reader, "windowTicks");
                    case "deadline" -> require(reader, "exclusive");
                    case "consume" -> require(reader, "afterSuccessfulGroundSpend");
                    default -> throw invalid();
                }
            }
            reader.endObject();
            if (fields.size() != 5 || reader.peek() != JsonToken.END_DOCUMENT) throw invalid();
            return new HunterSpellStepProgram(windowParam);
        } catch (IllegalStateException | IllegalArgumentException malformed) {
            throw new IOException("スペルステップ宣言が不正です", malformed);
        }
    }

    private static String require(JsonReader reader, String expected) throws IOException {
        if (reader.peek() != JsonToken.STRING || !expected.equals(reader.nextString())) throw invalid();
        return expected;
    }

    private static IOException invalid() { return new IOException("スペルステップ宣言が不正です"); }

    /** null は既存の待機状態を上書きしない。値は必ず現在のバインド個体から受け取る。 */
    public Long armExpiry(long now, boolean accepted, boolean ranged, boolean bound, boolean sourcePresent,
                          JsonObject resolvedParams, long legacyWindowFallback) {
        if (!accepted || !ranged || !bound || !sourcePresent || now < 0) return null;
        long ticks = legacyWindowFallback;
        if (resolvedParams.get(windowParam) instanceof JsonPrimitive raw && raw.isNumber()) {
            double value = raw.getAsDouble();
            if (Double.isFinite(value)) ticks = (long) value;
        }
        // 既存の Java 側の変換・時刻と同じ。正常マスターでは正の短い受付時間。
        return now + ticks;
    }

    /** 見積もりだけ。チャージや ENG の残量・消費は既存の地上ドッジが決める。 */
    public boolean quoteFree(Long armedUntil, long now, boolean bound, boolean stateOwnerPresent,
                             boolean sourcePresent) {
        return armedUntil != null && now >= 0 && armedUntil > now && bound && stateOwnerPresent && sourcePresent;
    }

    /** 消費後の適格性も確認。true の場合だけホストが所有中の権利を破棄し、従来の演出を出す。 */
    public boolean consumeFree(Long armedUntil, long now, boolean bound, boolean stateOwnerPresent,
                               boolean sourcePresent, boolean quotedFree, boolean groundSpendSucceeded) {
        return quotedFree && groundSpendSucceeded && quoteFree(armedUntil, now, bound, stateOwnerPresent, sourcePresent);
    }
}
