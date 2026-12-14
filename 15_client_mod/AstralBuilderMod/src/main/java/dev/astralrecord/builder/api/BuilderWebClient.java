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

    public String requestBrowserLoginUrl(AstralBuilderConfig config, String returnPath) throws IOException {
        String safePath = (returnPath == null || !returnPath.startsWith("/")) ? "/Builder/Tickets" : returnPath;
        HttpRequest req = requestBuilder(config, "/api/builder-mod/browser-session?returnUrl=" + encode(safePath))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        HttpResponse<String> res = sendString(req);
        if (res.statusCode() != 200) throw new IOException("自動ログインURLの取得に失敗しました (HTTP " + res.statusCode() + ")");
        JsonObject obj = JsonParser.parseString(res.body()).getAsJsonObject();
        String loginPath = obj.get("loginPath").getAsString();
        String base = config.webBaseUrl.endsWith("/") ? config.webBaseUrl.substring(0, config.webBaseUrl.length() - 1) : config.webBaseUrl;
        return base + loginPath;
    }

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
