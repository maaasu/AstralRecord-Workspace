package dev.astralrecord.server.infrastructure.api;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Dev2 の建築ファイル登録。ファイルと判定の API は既存の Dev 用契約を使用します。 */
public final class BuilderSchematicApi {
    private static final int MAX_BODY_BYTES = 1024 * 1024;
    private final URI base;
    private final HttpClient http;
    private final String apiKey;
    private final String devKey;
    private final ApiConnectionStatus connection;

    BuilderSchematicApi(URI apiBase, HttpClient http, String apiKey, String devKey, ApiConnectionStatus connection) {
        base = apiBase.resolve("builder-schematics/");
        this.http = http;
        this.apiKey = apiKey;
        this.devKey = devKey;
        this.connection = connection;
    }

    public record Entry(UUID id, String name) {}

    public String issueTicket(UUID owner) throws IOException {
        var payload = new JsonObject();
        payload.addProperty("userUuid", owner.toString());
        var response = json(require(send(post("tickets", payload)), 201));
        try {
            String token = response.getAsJsonObject().get("token").getAsString();
            if (token.matches("[A-Za-z0-9_-]{24,128}")) return token;
        } catch (RuntimeException invalid) {
            throw new IOException("建築登録リンクの応答形式が不正です", invalid);
        }
        throw new IOException("建築登録リンクの応答形式が不正です");
    }

    public List<Entry> registered(UUID owner) throws IOException {
        return entries("registered?userUuid=" + owner);
    }

    public List<Entry> pending() throws IOException {
        return entries("pending");
    }

    public byte[] read(UUID id, UUID owner) throws IOException {
        String query = owner == null ? "" : "?userUuid=" + owner;
        var response = send(request("files/" + id + query).GET().build());
        return owner == null && response.statusCode() == 404 ? null : require(response, 200);
    }

    public void decide(UUID id, String error) throws IOException {
        var payload = new JsonObject();
        payload.addProperty("accepted", error == null);
        if (error != null) payload.addProperty("error", error);
        var response = send(post("decisions/" + id, payload));
        if (response.statusCode() != 404) require(response, 204);
    }

    private List<Entry> entries(String path) throws IOException {
        var response = json(require(send(request(path).GET().build()), 200));
        var entries = new ArrayList<Entry>();
        try {
            for (var row : response.getAsJsonArray()) {
                var entry = row.getAsJsonObject();
                entries.add(new Entry(UUID.fromString(entry.get("id").getAsString()), entry.get("name").getAsString()));
            }
            return List.copyOf(entries);
        } catch (RuntimeException invalid) {
            throw new IOException("建築ファイル一覧の応答形式が不正です", invalid);
        }
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(10))
                .header("X-Api-Key", apiKey).header("X-Builder-Dev-Key", devKey);
    }

    private HttpRequest post(String path, JsonObject body) {
        return request(path).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
    }

    private HttpResponse<byte[]> send(HttpRequest request) throws IOException {
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), MAX_BODY_BYTES));
            connection.response(response.statusCode());
            return response;
        } catch (IOException failure) {
            connection.transportError(failure);
            throw failure;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("建築ファイルの通信が中断されました", interrupted);
        }
    }

    private static byte[] require(HttpResponse<byte[]> response, int expected) throws IOException {
        if (response.statusCode() != expected) throw new IOException("建築ファイルAPIがHTTP " + response.statusCode() + "を返しました");
        return response.body();
    }

    private static JsonElement json(byte[] bytes) throws IOException {
        try {
            return JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8));
        } catch (RuntimeException invalid) {
            throw new IOException("建築ファイルAPIの応答形式が不正です", invalid);
        }
    }
}
