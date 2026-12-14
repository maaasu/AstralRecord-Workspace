package dev.astralrecord.server.infrastructure.perf;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.account.history.telemetry.LocalTelemetryWriter;
import java.time.Instant;

/** perf ストリームの共通エンベロープと数値の丸め。 */
final class PerfJson {
    private PerfJson() {}

    static JsonObject envelope(Instant timestamp, String serverId, String type) {
        var json = new JsonObject();
        json.addProperty("v", LocalTelemetryWriter.SCHEMA_VERSION);
        json.addProperty("ts", timestamp.toString());
        json.addProperty("serverId", serverId);
        json.addProperty("type", type);
        return json;
    }

    static double round(double value, int digits) {
        if (!Double.isFinite(value)) return 0.0;
        double scale = Math.pow(10, digits);
        return Math.round(value * scale) / scale;
    }

    static double millis(long nanos) {
        return round(nanos / 1_000_000.0, 3);
    }
}
