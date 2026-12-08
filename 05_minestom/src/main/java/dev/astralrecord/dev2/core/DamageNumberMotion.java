package dev.astralrecord.dev2.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Javaの配布パックと同じ定義から、クライアント補間の到達点を読み込む。 */
record DamageNumberMotion(double initialScale, List<Frame> normal, List<Frame> critical) {
    record Frame(int ticks, double rise, double scale, int opacity) {
        Frame {
            if (ticks <= 0 || !Double.isFinite(rise) || !Double.isFinite(scale) || scale <= 0
                    || opacity < 0 || opacity > 255) throw new IllegalArgumentException("Invalid damage-number frame");
        }
    }

    static DamageNumberMotion load() {
        try (var stream = DamageNumberMotion.class.getResourceAsStream("damage-number-motion.json")) {
            if (stream == null) throw new IOException("damage-number-motion.json");
            var definition = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            double initialScale = definition.get("initialScale").getAsDouble();
            if (!Double.isFinite(initialScale) || initialScale <= 0) {
                throw new IllegalArgumentException("Invalid initial damage-number scale");
            }
            return new DamageNumberMotion(initialScale, frames(definition.getAsJsonArray("normal")),
                    frames(definition.getAsJsonArray("critical")));
        } catch (IOException | RuntimeException failure) {
            System.getLogger(DamageNumberMotion.class.getName()).log(System.Logger.Level.WARNING,
                    "ダメージ数値のアニメーション定義を読み込めません。通常の数値表示を使用します。", failure);
            return new DamageNumberMotion(1.0, List.of(), List.of());
        }
    }

    List<Frame> frames(boolean isCritical) {
        return isCritical ? critical : normal;
    }

    private static List<Frame> frames(JsonArray array) {
        var frames = new ArrayList<Frame>();
        for (var element : array) {
            var frame = element.getAsJsonObject();
            frames.add(new Frame(frame.get("ticks").getAsInt(), frame.get("rise").getAsDouble(),
                    frame.get("scale").getAsDouble(), frame.get("opacity").getAsInt()));
        }
        return List.copyOf(frames);
    }
}
