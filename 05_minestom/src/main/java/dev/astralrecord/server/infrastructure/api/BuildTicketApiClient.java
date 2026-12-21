package dev.astralrecord.server.infrastructure.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 建築チケット API（/api/build-tickets）との通信クライアント。 */
public final class BuildTicketApiClient {
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private final AstralApi api;

    public record Bounds(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        public int sizeX() { return maxX - minX + 1; }
        public int sizeY() { return maxY - minY + 1; }
        public int sizeZ() { return maxZ - minZ + 1; }
        public double centerX() { return (minX + maxX) / 2.0 + 0.5; }
        public double centerY() { return (minY + maxY) / 2.0 + 0.5; }
        public double centerZ() { return (minZ + maxZ) / 2.0 + 0.5; }
    }

    public record TeleportCommand(
            UUID requestId, UUID userUuid, UUID ticketId, String shortId, String worldId, Bounds bounds) {}

    public record ApplyCommand(
            UUID requestId, UUID ticketId, String shortId, String worldId, Bounds bounds, int revision, String sourceLabel) {}

    public record LoadedWorldReport(
            String worldId,
            String displayName,
            String category,
            boolean isTemporary,
            String iconMaterial,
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
            double spawnX,
            double spawnY,
            double spawnZ,
            String createdAtUtc) {}

    public record WorldActionCommand(
            UUID requestId, String actionType, String worldId, UUID requestedByUuid, String payloadJson) {}

    public record WorldTeleportCommand(
            UUID requestId, UUID userUuid, String worldId) {}

    public record RuntimeSyncResult(
            List<TeleportCommand> teleportCommands,
            List<String> openTicketShortIds,
            List<ApplyCommand> applyCommands,
            List<WorldActionCommand> worldActionCommands,
            List<WorldTeleportCommand> worldTeleportCommands) {}

    public record TicketSummary(
            UUID ticketId, String shortId, String title, String status, String worldId,
            Bounds bounds, int dataVersion, UUID ownerUuid, String ownerMcid,
            String assignedToMcid, int latestRevision, String expiresAtUtc) {}

    public BuildTicketApiClient(AstralApi api) {
        this.api = api;
    }

    public boolean isConfigured() {
        return api.httpClient() != null && !api.builderDevKey().isBlank();
    }

    public List<TicketSummary> listTickets() throws IOException {
        HttpRequest request = baseBuilder("build-tickets").GET().build();
        HttpResponse<String> response = sendString(request);
        if (response.statusCode() != 200) throw apiError(response.statusCode(), response.body());
        JsonArray array = JsonParser.parseString(response.body()).getAsJsonArray();
        List<TicketSummary> list = new ArrayList<>(array.size());
        for (JsonElement element : array) {
            list.add(parseSummary(element.getAsJsonObject()));
        }
        return list;
    }

    public TicketSummary getTicket(String idOrShortId) throws IOException {
        HttpRequest request = baseBuilder("build-tickets/" + encode(idOrShortId)).GET().build();
        HttpResponse<String> response = sendString(request);
        if (response.statusCode() == 404) return null;
        if (response.statusCode() != 200) throw apiError(response.statusCode(), response.body());
        return parseSummary(JsonParser.parseString(response.body()).getAsJsonObject());
    }

    public TicketSummary createTicket(
            UUID ownerUuid, String title, String worldId, Bounds bounds, int dataVersion, byte[] sourceSchem) throws IOException {
        String boundary = "----AstralBuildTicket" + UUID.randomUUID().toString().replace("-", "");
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("ownerUuid", ownerUuid.toString());
        if (title != null && !title.isBlank()) fields.put("title", title.trim());
        fields.put("worldId", worldId);
        fields.put("minX", Integer.toString(bounds.minX()));
        fields.put("minY", Integer.toString(bounds.minY()));
        fields.put("minZ", Integer.toString(bounds.minZ()));
        fields.put("maxX", Integer.toString(bounds.maxX()));
        fields.put("maxY", Integer.toString(bounds.maxY()));
        fields.put("maxZ", Integer.toString(bounds.maxZ()));
        fields.put("dataVersion", Integer.toString(dataVersion));

        byte[] payload = buildMultipart(boundary, fields, "file", "source.schem", sourceSchem);
        HttpRequest request = baseBuilder("build-tickets")
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(payload))
                .build();
        HttpResponse<String> response = sendString(request);
        if (response.statusCode() != 201 && response.statusCode() != 200) {
            throw apiError(response.statusCode(), response.body());
        }
        return parseSummary(JsonParser.parseString(response.body()).getAsJsonObject());
    }

    public byte[] downloadCandidate(String idOrShortId) throws IOException {
        return downloadCandidate(idOrShortId, null);
    }

    public byte[] downloadCandidate(String idOrShortId, Integer revision) throws IOException {
        String path = "build-tickets/" + encode(idOrShortId) + "/candidate"
                + (revision != null && revision > 0 ? "?revision=" + revision : "");
        HttpRequest request = baseBuilder(path).GET().build();
        HttpResponse<byte[]> response = sendBytes(request);
        if (response.statusCode() == 404) return null;
        if (response.statusCode() != 200) {
            throw apiError(response.statusCode(), new String(response.body(), StandardCharsets.UTF_8));
        }
        return response.body();
    }

    public void markApplied(String idOrShortId) throws IOException {
        HttpRequest request = baseBuilder("build-tickets/" + encode(idOrShortId) + "/mark-applied")
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        HttpResponse<String> response = sendString(request);
        if (response.statusCode() != 200) throw apiError(response.statusCode(), response.body());
    }

    public boolean deleteTicket(String idOrShortId) throws IOException {
        HttpRequest request = baseBuilder("build-tickets/" + encode(idOrShortId)).DELETE().build();
        HttpResponse<String> response = sendString(request);
        if (response.statusCode() == 404) return false;
        if (response.statusCode() != 204 && response.statusCode() != 200) {
            throw apiError(response.statusCode(), response.body());
        }
        return true;
    }

    public RuntimeSyncResult syncRuntime(
            String serverId, List<UUID> onlineBuilderUuids, List<LoadedWorldReport> loadedWorlds) throws IOException {
        JsonObject body = new JsonObject();
        body.addProperty("serverId", serverId == null || serverId.isBlank() ? "dev" : serverId);
        JsonArray uuids = new JsonArray();
        if (onlineBuilderUuids != null) {
            for (UUID id : onlineBuilderUuids) {
                uuids.add(id.toString());
            }
        }
        body.add("onlineBuilderUuids", uuids);
        if (loadedWorlds != null) {
            JsonArray worldsArr = new JsonArray();
            for (LoadedWorldReport w : loadedWorlds) {
                JsonObject wo = new JsonObject();
                wo.addProperty("worldId", w.worldId());
                wo.addProperty("displayName", w.displayName());
                wo.addProperty("category", w.category());
                wo.addProperty("isTemporary", w.isTemporary());
                if (w.iconMaterial() != null) wo.addProperty("iconMaterial", w.iconMaterial());
                if (w.description() != null) wo.addProperty("description", w.description());
                if (w.generatorType() != null) wo.addProperty("generatorType", w.generatorType());
                if (w.dimension() != null) wo.addProperty("dimension", w.dimension());
                if (w.seed() != null) wo.addProperty("seed", w.seed());
                if (w.flatPreset() != null) wo.addProperty("flatPreset", w.flatPreset());
                if (w.flatLayers() != null) wo.addProperty("flatLayers", w.flatLayers());
                if (w.sourceWorldId() != null) wo.addProperty("sourceWorldId", w.sourceWorldId());
                wo.addProperty("daylightCycle", w.daylightCycle());
                wo.addProperty("fixedTime", w.fixedTime());
                wo.addProperty("weather", w.weather() == null ? "CLEAR" : w.weather());
                wo.addProperty("spawnX", w.spawnX());
                wo.addProperty("spawnY", w.spawnY());
                wo.addProperty("spawnZ", w.spawnZ());
                if (w.createdAtUtc() != null) wo.addProperty("createdAtUtc", w.createdAtUtc());
                worldsArr.add(wo);
            }
            body.add("loadedWorlds", worldsArr);
        }
        HttpRequest request = baseBuilder("build-tickets/runtime/sync")
                .timeout(Duration.ofSeconds(8))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = sendString(request);
        if (response.statusCode() != 200) throw apiError(response.statusCode(), response.body());
        JsonObject obj = JsonParser.parseString(response.body()).getAsJsonObject();
        List<TeleportCommand> commands = new ArrayList<>();
        JsonElement cmdsEl = obj.get("teleportCommands");
        if (cmdsEl != null && cmdsEl.isJsonArray()) {
            for (JsonElement el : cmdsEl.getAsJsonArray()) {
                JsonObject c = el.getAsJsonObject();
                JsonObject b = c.getAsJsonObject("bounds");
                Bounds bounds = new Bounds(
                        b.get("minX").getAsInt(), b.get("minY").getAsInt(), b.get("minZ").getAsInt(),
                        b.get("maxX").getAsInt(), b.get("maxY").getAsInt(), b.get("maxZ").getAsInt());
                commands.add(new TeleportCommand(
                        UUID.fromString(c.get("requestId").getAsString()),
                        UUID.fromString(c.get("userUuid").getAsString()),
                        UUID.fromString(c.get("ticketId").getAsString()),
                        c.get("shortId").getAsString(),
                        c.get("worldId").getAsString(),
                        bounds));
            }
        }
        List<String> openIds = new ArrayList<>();
        JsonElement idsEl = obj.get("openTicketShortIds");
        if (idsEl != null && idsEl.isJsonArray()) {
            for (JsonElement el : idsEl.getAsJsonArray()) {
                openIds.add(el.getAsString());
            }
        }
        List<ApplyCommand> applyCommands = new ArrayList<>();
        JsonElement applyEl = obj.get("applyCommands");
        if (applyEl != null && applyEl.isJsonArray()) {
            for (JsonElement el : applyEl.getAsJsonArray()) {
                JsonObject a = el.getAsJsonObject();
                JsonObject b = a.getAsJsonObject("bounds");
                Bounds bounds = new Bounds(
                        b.get("minX").getAsInt(), b.get("minY").getAsInt(), b.get("minZ").getAsInt(),
                        b.get("maxX").getAsInt(), b.get("maxY").getAsInt(), b.get("maxZ").getAsInt());
                applyCommands.add(new ApplyCommand(
                        UUID.fromString(a.get("requestId").getAsString()),
                        UUID.fromString(a.get("ticketId").getAsString()),
                        a.get("shortId").getAsString(),
                        a.get("worldId").getAsString(),
                        bounds,
                        a.get("revision").getAsInt(),
                        optString(a, "sourceLabel")));
            }
        }
        List<WorldActionCommand> worldActions = new ArrayList<>();
        JsonElement actionsEl = obj.get("worldActionCommands");
        if (actionsEl != null && actionsEl.isJsonArray()) {
            for (JsonElement el : actionsEl.getAsJsonArray()) {
                JsonObject wa = el.getAsJsonObject();
                String reqBy = optString(wa, "requestedByUuid");
                worldActions.add(new WorldActionCommand(
                        UUID.fromString(wa.get("requestId").getAsString()),
                        wa.get("actionType").getAsString(),
                        wa.get("worldId").getAsString(),
                        reqBy == null || reqBy.isBlank() ? null : UUID.fromString(reqBy),
                        optString(wa, "payloadJson")));
            }
        }
        List<WorldTeleportCommand> worldTeleports = new ArrayList<>();
        JsonElement wtpEl = obj.get("worldTeleportCommands");
        if (wtpEl != null && wtpEl.isJsonArray()) {
            for (JsonElement el : wtpEl.getAsJsonArray()) {
                JsonObject wt = el.getAsJsonObject();
                worldTeleports.add(new WorldTeleportCommand(
                        UUID.fromString(wt.get("requestId").getAsString()),
                        UUID.fromString(wt.get("userUuid").getAsString()),
                        wt.get("worldId").getAsString()));
            }
        }
        return new RuntimeSyncResult(
                List.copyOf(commands), List.copyOf(openIds), List.copyOf(applyCommands),
                List.copyOf(worldActions), List.copyOf(worldTeleports));
    }

    public void reportWorldActionResult(UUID requestId, boolean succeeded, String resultWorldId, String errorMessage)
            throws IOException {
        JsonObject body = new JsonObject();
        body.addProperty("succeeded", succeeded);
        if (resultWorldId != null && !resultWorldId.isBlank()) {
            body.addProperty("resultWorldId", resultWorldId);
        }
        if (errorMessage != null && !errorMessage.isBlank()) {
            body.addProperty("errorMessage", errorMessage);
        }
        HttpRequest request = baseBuilder("builder-worlds/actions/" + encode(requestId.toString()) + "/complete")
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = sendString(request);
        if (response.statusCode() != 200) throw apiError(response.statusCode(), response.body());
    }

    public void reportApplyResult(
            UUID requestId, boolean succeeded, int changedBlocks, int appliedBlockEntities, int appliedEntities, String errorMessage)
            throws IOException {
        JsonObject body = new JsonObject();
        body.addProperty("succeeded", succeeded);
        body.addProperty("changedBlocks", changedBlocks);
        body.addProperty("appliedBlockEntities", appliedBlockEntities);
        body.addProperty("appliedEntities", appliedEntities);
        if (errorMessage != null && !errorMessage.isBlank()) {
            body.addProperty("errorMessage", errorMessage);
        }
        HttpRequest request = baseBuilder("build-tickets/apply-requests/" + encode(requestId.toString()) + "/complete")
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = sendString(request);
        if (response.statusCode() != 200) throw apiError(response.statusCode(), response.body());
    }

    private HttpRequest.Builder baseBuilder(String path) throws IOException {
        if (!isConfigured()) {
            throw new IOException("config/api.json に builder_dev_key が設定されていません。");
        }
        URI target = api.apiBaseUri().resolve(path);
        return HttpRequest.newBuilder(target)
                .timeout(TIMEOUT)
                .header("X-Api-Key", api.apiKey())
                .header("X-Builder-Dev-Key", api.builderDevKey());
    }

    private HttpResponse<String> sendString(HttpRequest request) throws IOException {
        try {
            HttpClient client = api.httpClient();
            return client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("API 通信が中断されました。", interrupted);
        }
    }

    private HttpResponse<byte[]> sendBytes(HttpRequest request) throws IOException {
        try {
            HttpClient client = api.httpClient();
            return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("API 通信が中断されました。", interrupted);
        }
    }

    private static byte[] buildMultipart(
            String boundary, Map<String, String> fields, String fileField, String fileName, byte[] fileBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(fileBytes.length + 1024);
        for (var entry : fields.entrySet()) {
            out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(("Content-Disposition: form-data; name=\"" + entry.getKey() + "\"\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
            out.write("\r\n".getBytes(StandardCharsets.UTF_8));
        }
        out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; name=\"" + fileField + "\"; filename=\"" + fileName + "\"\r\n")
                .getBytes(StandardCharsets.UTF_8));
        out.write("Content-Type: application/octet-stream\r\n\r\n".getBytes(StandardCharsets.UTF_8));
        out.write(fileBytes);
        out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return out.toByteArray();
    }

    private static TicketSummary parseSummary(JsonObject obj) {
        JsonObject b = obj.getAsJsonObject("bounds");
        Bounds bounds = new Bounds(
                b.get("minX").getAsInt(), b.get("minY").getAsInt(), b.get("minZ").getAsInt(),
                b.get("maxX").getAsInt(), b.get("maxY").getAsInt(), b.get("maxZ").getAsInt());
        return new TicketSummary(
                UUID.fromString(obj.get("ticketId").getAsString()),
                obj.get("shortId").getAsString(),
                optString(obj, "title"),
                obj.get("status").getAsString(),
                obj.get("worldId").getAsString(),
                bounds,
                obj.get("dataVersion").getAsInt(),
                UUID.fromString(obj.get("ownerUuid").getAsString()),
                obj.get("ownerMcid").getAsString(),
                optString(obj, "assignedToMcid"),
                obj.get("latestRevision").getAsInt(),
                optString(obj, "expiresAtUtc"));
    }

    private static String optString(JsonObject obj, String key) {
        JsonElement el = obj.get(key);
        return el == null || el.isJsonNull() ? null : el.getAsString();
    }

    private static IOException apiError(int status, String body) {
        String message = "建築チケットAPIエラー (HTTP " + status + ")";
        try {
            JsonObject obj = JsonParser.parseString(body).getAsJsonObject();
            String msg = optString(obj, "message");
            if (msg != null && !msg.isBlank()) message = msg;
        } catch (RuntimeException ignored) {
            // エラー本文が JSON でない場合は HTTP ステータスのみを返す。
        }
        if (ApiServerException.isServerOrTransientStatus(status)) {
            return new ApiServerException(status, message);
        }
        return new IOException(message);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
