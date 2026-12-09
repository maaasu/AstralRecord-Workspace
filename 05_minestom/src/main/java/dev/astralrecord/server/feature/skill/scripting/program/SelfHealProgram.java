package dev.astralrecord.server.feature.skill.scripting.program;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** 自己回復に限定したステージ済みの値。JSON・ゲスト環境・実ゲームのオブジェクトを保持しない。 */
public final class SelfHealProgram {
    private static final Map<String, String> TEXT = Map.of(
            "phase", "selfHealBeforeSettlement", "target", "self", "percentKey", "healPercent",
            "initialRingParticle", "end_rod", "initialPointParticle", "heart",
            "recoveredLineParticle", "end_rod", "recoveredSound", "block.beacon.activate");
    private static final Set<String> NUMBERS = Set.of("schemaVersion", "fallbackPercent", "capPercent",
            "initialRingRadius", "initialRingPoints", "initialPointHeight", "recoveredLineHeight", "recoveredLineStep",
            "recoveredSoundVolume", "recoveredSoundPitch");

    public record Opening(double radius, int points, double heartHeight) {}
    public record RecoveryCue(double lineHeight, double lineStep, float volume, float pitch) {}

    private final double fallbackPercent;
    private final double capPercent;
    private final Opening opening;
    private final RecoveryCue recoveryCue;

    private SelfHealProgram(double fallbackPercent, double capPercent, Opening opening, RecoveryCue recoveryCue) {
        this.fallbackPercent = fallbackPercent;
        this.capPercent = capPercent;
        this.opening = opening;
        this.recoveryCue = recoveryCue;
    }

    public static SelfHealProgram parse(String declaration) throws IOException {
        if (declaration.length() > 4096) throw new IOException("Self-heal declaration is too large");
        var numbers = new HashMap<String, BigDecimal>();
        var symbols = new HashMap<>(TEXT);
        try (var reader = new JsonReader(new StringReader(declaration))) {
            reader.setStrictness(Strictness.STRICT);
            reader.beginObject();
            while (reader.hasNext()) {
                String key = reader.nextName();
                String symbol = symbols.remove(key);
                if (symbol != null) {
                    if (reader.peek() != JsonToken.STRING || !symbol.equals(reader.nextString()))
                        throw new IOException("Unsupported self-heal phase, target, parameter or cue");
                } else {
                    if (!NUMBERS.contains(key) || numbers.containsKey(key) || reader.peek() != JsonToken.NUMBER)
                        throw new IOException("Unknown, duplicate or non-numeric self-heal field");
                    numbers.put(key, new BigDecimal(reader.nextString()));
                }
            }
            reader.endObject();
            if (!symbols.isEmpty() || !numbers.keySet().equals(NUMBERS) || reader.peek() != JsonToken.END_DOCUMENT
                    || !BigDecimal.ONE.equals(numbers.get("schemaVersion"))) throw new IOException("Invalid self-heal declaration schema");
            double cap = bounded(numbers, "capPercent", 0.01, 100);
            double fallback = bounded(numbers, "fallbackPercent", 0.01, cap);
            int points = numbers.get("initialRingPoints").intValueExact();
            if (points < 3 || points > 128) throw new IOException("Self-heal ring point count is outside its limit");
            return new SelfHealProgram(fallback, cap, new Opening(bounded(numbers, "initialRingRadius", 0.05, 8),
                    points, bounded(numbers, "initialPointHeight", 0, 4)),
                    new RecoveryCue(bounded(numbers, "recoveredLineHeight", 0.05, 4),
                            bounded(numbers, "recoveredLineStep", 0.05, 4),
                            (float) bounded(numbers, "recoveredSoundVolume", 0, 1),
                            (float) bounded(numbers, "recoveredSoundPitch", 0.01, 2)));
        } catch (IllegalStateException | NumberFormatException | ArithmeticException malformed) {
            throw new IOException("Malformed self-heal declaration", malformed);
        }
    }

    public Opening opening() { return opening; }
    public RecoveryCue recoveryCue() { return recoveryCue; }

    /** レベルやシジル適用済みの正本を使う。空・非数値・非正値の場合にだけ旧版の補完値を使う。 */
    public double baseAmount(double maxHealth, JsonObject resolved) {
        if (!Double.isFinite(maxHealth) || maxHealth < 0d) throw new IllegalArgumentException("Invalid maximum health");
        double percent = fallbackPercent;
        if (resolved.get("healPercent") instanceof JsonPrimitive raw && raw.isNumber()) {
            double value = raw.getAsDouble();
            if (Double.isFinite(value) && value > 0d) percent = value;
        }
        return maxHealth * (Math.min(capPercent, percent) / 100d);
    }

    private static double bounded(Map<String, BigDecimal> numbers, String name, double lower, double upper)
            throws IOException {
        var raw = numbers.get(name);
        double value = raw.doubleValue();
        if (!Double.isFinite(value) || raw.compareTo(BigDecimal.valueOf(lower)) < 0
                || raw.compareTo(BigDecimal.valueOf(upper)) > 0 || value == 0d && raw.signum() != 0)
            throw new IOException("Self-heal field is outside its limits: " + name);
        return value;
    }
}
