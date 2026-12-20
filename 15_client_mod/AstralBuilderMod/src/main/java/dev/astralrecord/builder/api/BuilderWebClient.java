package dev.astralrecord.builder.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.builder.config.AstralBuilderConfig;
import dev.astralrecord.builder.world.TicketWorldMeta;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** AstralRecordWeb の BFF（/api/builder-mod/*）と X-Builder-Token で通信するクライアント。 */
public final class BuilderWebClient {
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public record TicketItem(
            String ticketId, String shortId, String title, String status, String worldId,
            int minX, int minY, int minZ, int maxX, int maxY, int maxZ,
            int dataVersion, String ownerMcid, String assignedToMcid, int latestRevision) {
        public TicketWorldMeta toMeta() {
            return new TicketWorldMeta(ticketId, shortId, title, worldId,
                    minX, minY, minZ, maxX, maxY, maxZ, dataVersion);
        }
    }

    public record LoadedWorldChoice(String worldId, String displayName, boolean isTemporary) {}

    public record WorldsOverview(boolean serverOnline, String serverId, List<LoadedWorldChoice> loadedWorlds) {}

    public record CreateTempWorldPayload(
            String worldId,
            String displayName,
            String description,
            String generatorType,
            String dimension,
            Long seed,
            String flatPreset,
            String flatLayers,
            String sourceWorldId,
            boolean daylightCycle,
            int fixedTime,
            String weather,
            Double spawnX,
            Double spawnY,
            Double spawnZ,
            boolean teleportCreator) {}

    public record WorldActionQueued(
            String requestId, boolean queued, boolean serverOnline, String status, String worldId, String message) {}

    public record WorldActionStatus(
            String requestId, String status, String resultWorldId, String errorMessage) {}

    public List<TicketItem> listTickets(AstralBuilderConfig config) throws IOException {
        HttpRequest req = requestBuilder(config, "/api/builder-mod/tickets").GET().build();
        HttpResponse<String> res = sendString(req);
        if (res.statusCode() != 200) throw new IOException("チケット一覧の取得に失敗しました (HTTP " + res.statusCode() + ")");
        JsonArray arr = JsonParser.parseString(res.body()).getAsJsonArray();
        List<TicketItem> result = new ArrayList<>(arr.size());
        for (JsonElement el : arr) {
            result.add(parseItem(el.getAsJsonObject()));
        }
        return result;
    }

    public byte[] downloadSource(AstralBuilderConfig config, String shortId) throws IOException {
        HttpRequest req = requestBuilder(config, "/api/builder-mod/tickets/" + encode(shortId) + "/source").GET().build();
        HttpResponse<byte[]> res = sendBytes(req);
        if (res.statusCode() != 200) throw new IOException("source.schem の取得に失敗しました (HTTP " + res.statusCode() + ")");
        return res.body();
    }

    public int uploadCandidate(AstralBuilderConfig config, String shortId, String note, byte[] schemBytes) throws IOException {
        String boundary = "----AstralBuilderMod" + UUID.randomUUID().toString().replace("-", "");
        ByteArrayOutputStream out = new ByteArrayOutputStream(schemBytes.length + 512);
        if (note != null && !note.isBlank()) {
            out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
            out.write("Content-Disposition: form-data; name=\"note\"\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            out.write(note.trim().getBytes(StandardCharsets.UTF_8));
            out.write("\r\n".getBytes(StandardCharsets.UTF_8));
        }
        out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; name=\"file\"; filename=\"" + shortId + "-candidate.schem\"\r\n")
                .getBytes(StandardCharsets.UTF_8));
        out.write("Content-Type: application/octet-stream\r\n\r\n".getBytes(StandardCharsets.UTF_8));
        out.write(schemBytes);
        out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        HttpRequest req = requestBuilder(config, "/api/builder-mod/tickets/" + encode(shortId) + "/candidate")
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .PUT(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray()))
                .build();
        HttpResponse<String> res = sendString(req);
        if (res.statusCode() != 200) throw new IOException("候補のアップロードに失敗しました (HTTP " + res.statusCode() + ")");
        JsonObject obj = JsonParser.parseString(res.body()).getAsJsonObject();
        return obj.get("latestRevision").getAsInt();
    }

    public WorldsOverview fetchWorldsOverview(AstralBuilderConfig config) throws IOException {
        HttpRequest req = requestBuilder(config, "/api/builder-mod/worlds").GET().build();
        HttpResponse<String> res = sendString(req);
        if (res.statusCode() != 200) throw new IOException("ワールド一覧の取得に失敗しました (HTTP " + res.statusCode() + ")");
        JsonObject obj = JsonParser.parseString(res.body()).getAsJsonObject();
        boolean serverOnline = obj.has("serverOnline") && obj.get("serverOnline").getAsBoolean();
        String serverId = optString(obj, "serverId");
        List<LoadedWorldChoice> choices = new ArrayList<>();
        if (obj.has("temporaryWorlds") && obj.get("temporaryWorlds").isJsonArray()) {
            for (JsonElement el : obj.getAsJsonArray("temporaryWorlds")) {
                JsonObject w = el.getAsJsonObject();
                choices.add(new LoadedWorldChoice(
                        w.get("worldId").getAsString(),
                        optString(w, "displayName"),
                        true));
            }
        }
        if (obj.has("masterWorlds") && obj.get("masterWorlds").isJsonArray()) {
            for (JsonElement el : obj.getAsJsonArray("masterWorlds")) {
                JsonObject w = el.getAsJsonObject();
                if (!w.has("loaded") || !w.get("loaded").getAsBoolean()) continue;
                choices.add(new LoadedWorldChoice(
                        w.get("worldId").getAsString(),
                        optString(w, "displayName"),
                        false));
            }
        }
        return new WorldsOverview(serverOnline, serverId, List.copyOf(choices));
    }

    public WorldActionQueued createTemporaryWorld(AstralBuilderConfig config, CreateTempWorldPayload payload) throws IOException {
        JsonObject body = new JsonObject();
        if (payload.worldId() != null && !payload.worldId().isBlank()) body.addProperty("worldId", payload.worldId().trim());
        body.addProperty("displayName", payload.displayName().trim());
        if (payload.description() != null && !payload.description().isBlank()) body.addProperty("description", payload.description().trim());
        body.addProperty("generatorType", payload.generatorType());
        body.addProperty("dimension", payload.dimension());
        if (payload.seed() != null) body.addProperty("seed", payload.seed());
        if (payload.flatPreset() != null && !payload.flatPreset().isBlank()) body.addProperty("flatPreset", payload.flatPreset());
        if (payload.flatLayers() != null && !payload.flatLayers().isBlank()) body.addProperty("flatLayers", payload.flatLayers().trim());
        if (payload.sourceWorldId() != null && !payload.sourceWorldId().isBlank()) body.addProperty("sourceWorldId", payload.sourceWorldId().trim());
        body.addProperty("daylightCycle", payload.daylightCycle());
        body.addProperty("fixedTime", payload.fixedTime());
        body.addProperty("weather", payload.weather());
        if (payload.spawnX() != null) body.addProperty("spawnX", payload.spawnX());
        if (payload.spawnY() != null) body.addProperty("spawnY", payload.spawnY());
        if (payload.spawnZ() != null) body.addProperty("spawnZ", payload.spawnZ());
        body.addProperty("teleportCreator", payload.teleportCreator());

        HttpRequest req = requestBuilder(config, "/api/builder-mod/worlds/temp")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> res = sendString(req);
        if (res.statusCode() != 200 && res.statusCode() != 201) {
            throw new IOException(extractError(res.body(), "ワールド作成に失敗しました (HTTP " + res.statusCode() + ")"));
        }
        JsonObject obj = JsonParser.parseString(res.body()).getAsJsonObject();
        return new WorldActionQueued(
                optString(obj, "requestId"),
                obj.has("queued") && obj.get("queued").getAsBoolean(),
                obj.has("serverOnline") && obj.get("serverOnline").getAsBoolean(),
                optString(obj, "status"),
                optString(obj, "worldId"),
                optString(obj, "message"));
    }

    public WorldActionStatus getWorldAction(AstralBuilderConfig config, String requestId) throws IOException {
        HttpRequest req = requestBuilder(config, "/api/builder-mod/worlds/actions/" + encode(requestId)).GET().build();
        HttpResponse<String> res = sendString(req);
        if (res.statusCode() != 200) throw new IOException("作成状態の取得に失敗しました (HTTP " + res.statusCode() + ")");
        JsonObject obj = JsonParser.parseString(res.body()).getAsJsonObject();
        return new WorldActionStatus(
                optString(obj, "requestId"),
                optString(obj, "status"),
                optString(obj, "resultWorldId"),
                optString(obj, "errorMessage"));
    }

    private static String extractError(String body, String fallback) {
        try {
            JsonObject obj = JsonParser.parseString(body).getAsJsonObject();
            String msg = optString(obj, "detail");
            if (msg == null || msg.isBlank()) msg = optString(obj, "message");
            if (msg != null && !msg.isBlank()) return msg;
        } catch (RuntimeException ignored) {
            // Fall back to status code message.
        }
        return fallback;
    }

    private HttpRequest.Builder requestBuilder(AstralBuilderConfig config, String path) throws IOException {
        if (!config.isConfigured()) {
            throw new IOException("config/astral-builder.json に webBaseUrl と builderToken を設定してください。");
        }
        String base = config.webBaseUrl.endsWith("/") ? config.webBaseUrl.substring(0, config.webBaseUrl.length() - 1) : config.webBaseUrl;
        return HttpRequest.newBuilder(URI.create(base + path))
                .timeout(TIMEOUT)
                .header("X-Builder-Token", config.builderToken.trim());
    }

    private HttpResponse<String> sendString(HttpRequest req) throws IOException {
        try {
            return http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("通信が中断されました。", interrupted);
        }
    }

    private HttpResponse<byte[]> sendBytes(HttpRequest req) throws IOException {
        try {
            return http.send(req, HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("通信が中断されました。", interrupted);
        }
    }

    private static TicketItem parseItem(JsonObject obj) {
        JsonObject b = obj.getAsJsonObject("bounds");
        return new TicketItem(
                obj.get("ticketId").getAsString(),
                obj.get("shortId").getAsString(),
                optString(obj, "title"),
                obj.get("status").getAsString(),
                obj.get("worldId").getAsString(),
                b.get("minX").getAsInt(), b.get("minY").getAsInt(), b.get("minZ").getAsInt(),
                b.get("maxX").getAsInt(), b.get("maxY").getAsInt(), b.get("maxZ").getAsInt(),
                obj.get("dataVersion").getAsInt(),
                obj.get("ownerMcid").getAsString(),
                optString(obj, "assignedToMcid"),
                obj.get("latestRevision").getAsInt());
    }

    private static String optString(JsonObject obj, String key) {
        JsonElement el = obj.get(key);
        return el == null || el.isJsonNull() ? null : el.getAsString();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
