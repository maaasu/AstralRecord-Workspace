package io.github.maaasu.astralrecordproxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.UUID;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NetworkApiClientTest {
    private static final char[] STORE_PASSWORD = "changeit".toCharArray();

    @TempDir
    Path temporaryDirectory;

    @Test
    void onlyManagedApiAdmissionAllowsJoiningEvenWithPermissionZero() {
        var response = JsonParser.parseString("""
            {"admitted":true,"permission":99,"settingsInitialized":false,"channelKnown":true}
            """).getAsJsonObject();
        assertEquals(false, NetworkApiClient.Admission.fromJson(response).admitted());
        response.addProperty("settingsInitialized", true);
        response.addProperty("channelKnown", false);
        assertEquals(false, NetworkApiClient.Admission.fromJson(response).admitted());
        response.addProperty("channelKnown", true);
        response.addProperty("permission", 0);
        assertEquals(true, NetworkApiClient.Admission.fromJson(response).admitted());
        response.addProperty("admitted", false);
        assertEquals(false, NetworkApiClient.Admission.fromJson(response).admitted());
    }

    @Test
    void admissionRequiresValidTierAndFutureExpiryForVipSlots() {
        for (String tier : new String[] {"DONER", "ASTRALDER"}) {
            var admission = NetworkApiClient.Admission.fromJson(JsonParser.parseString(
                "{\"admitted\":true,\"vipTier\":\"" + tier + "\",\"vipExpiresAt\":\"2099-01-01T00:00:00Z\"}").getAsJsonObject());
            assertEquals(true, admission.hasActiveVip());
        }
        for (String body : new String[] {
            "{\"admitted\":true,\"permission\":5}",
            "{\"admitted\":true,\"vipTier\":\"DONER\",\"vipExpiresAt\":\"2000-01-01T00:00:00Z\"}",
            "{\"admitted\":true,\"vipTier\":\"UNKNOWN\",\"vipExpiresAt\":\"2099-01-01T00:00:00Z\"}",
            "{\"admitted\":true,\"vipTier\":\"ASTRALDER\"}"}) {
            assertEquals(false, NetworkApiClient.Admission.fromJson(JsonParser.parseString(body).getAsJsonObject()).hasActiveVip());
        }
    }

    @Test
    void insecureTlsAcceptsSelfSignedCertificateWithMismatchedHostName() throws Exception {
        SSLContext serverContext = createServerContext();
        byte[] responseBody = "{\"generationId\":\"test-generation\",\"messages\":[]}".getBytes(StandardCharsets.UTF_8);

        try (SSLServerSocket server = (SSLServerSocket) serverContext.getServerSocketFactory()
            .createServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
             ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<?> response = executor.submit(() -> serveOneRequest(server, responseBody));
            ProxyConfig config = new ProxyConfig(
                "https://127.0.0.1:" + server.getLocalPort(), "test-key", 3000, 500L, 5L, true,
                "mc.astralrecord.com", "proxy", "", "");

            NetworkApiClient.DiscordChatBatch batch = new NetworkApiClient(config).getDiscordChat(0L).get(5, TimeUnit.SECONDS);

            assertEquals("test-generation", batch.generationId());
            assertEquals(List.of(), batch.messages());
            response.get(5, TimeUnit.SECONDS);
        }
    }

    /**
     * 検証契約: Minecraft発言はDiscordスキン解決用のUUIDとMCIDをNetwork APIへ登録する。
     */
    @Test
    void minecraftChatRequestIncludesPlayerIdentity() {
        UUID messageId = UUID.randomUUID();
        UUID playerId = UUID.randomUUID();
        var chat = new BackendProtocol.Chat(
            messageId, playerId, "AstralRecord", "ch1", "AstralRecord#1", 10, "剣士",
            "konnichiha", "こんにちは");

        JsonObject body = NetworkApiClient.minecraftChatRequest(chat, "ch1");

        assertEquals(playerId.toString(), body.get("authorPlayerId").getAsString());
        assertEquals("AstralRecord", body.get("authorMinecraftName").getAsString());
        assertEquals("AstralRecord#1", body.get("authorName").getAsString());
        assertEquals("konnichiha[こんにちは]", body.get("message").getAsString());
    }

    /**
     * 検証契約: Lifecycle通知はプレイヤー識別情報とアクション種別をNetwork APIへ登録する。
     */
    @Test
    void lifecycleRequestIncludesPlayerIdentityAndAction() {
        UUID playerId = UUID.randomUUID();

        JsonObject body = NetworkApiClient.lifecycleRequest(
            "ch1", playerId, "AstralRecord", "channel_connect", "AstralRecordさんが接続しました");

        assertEquals(playerId.toString(), body.get("authorPlayerId").getAsString());
        assertEquals("AstralRecord", body.get("authorMinecraftName").getAsString());
        assertEquals("AstralRecord", body.get("authorName").getAsString());
        assertEquals("lifecycle", body.get("kind").getAsString());
        assertEquals("channel_connect", body.get("action").getAsString());
    }

    @Test
    void admissionParsesBanReasonAndUtcExpiry() {
        NetworkApiClient.Admission admission = NetworkApiClient.Admission.fromJson(JsonParser.parseString("""
            {"admitted":false,"denyReason":"banned","permission":0,"banIndefinite":false,
             "banExpiresAtUtc":"2026-09-18T00:00:00+00:00","banReason":"不正利用"}
            """).getAsJsonObject());

        assertEquals(false, admission.admitted());
        assertEquals("banned", admission.denyReason());
        assertEquals("2026-09-18T00:00Z", admission.banExpiresAtUtc().toString());
        assertEquals("不正利用", admission.banReason());
    }

    @Test
    void editDrainRequiresPositiveRpgSaveBeforeProxyDisconnect() {
        UUID editId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID playerId = UUID.randomUUID();
        String base = "{\"editSessionId\":\"" + editId + "\",\"accountId\":\"" + accountId
            + "\",\"userUuid\":\"" + playerId + "\"";

        var waiting = NetworkApiClient.EditDrain.fromJson(JsonParser.parseString(base + "}").getAsJsonObject());
        var saved = NetworkApiClient.EditDrain.fromJson(JsonParser.parseString(
            base + ",\"safeToDisconnect\":true}").getAsJsonObject());

        assertEquals(false, waiting.safeToDisconnect());
        assertEquals(true, saved.safeToDisconnect());
        assertEquals(accountId, saved.accountId());
        assertEquals(playerId, saved.userUuid());
    }

    @Test
    void runtimeRequestsUseCommonApiKeyWithoutDedicatedConfiguration() throws Exception {
        List<String> requests = java.util.Collections.synchronizedList(new ArrayList<>());
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            requests.add(path + "|" + exchange.getRequestHeaders().getFirst("X-Api-Key") + "|"
                + exchange.getRequestHeaders().getFirst("X-Player-Admin-Runtime-Key"));
            String payload = path.contains("/drains") ? "[]" : path.contains("/admissions/")
                ? "{\"admitted\":true,\"permission\":0}" : "{}";
            byte[] body = payload.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        server.start();
        try {
            ProxyConfig config = new ProxyConfig(
                "http://127.0.0.1:" + server.getAddress().getPort(), "common-key",
                3000, 500L, 5L, false, "mc.astralrecord.com", "proxy", "", "");
            NetworkApiClient api = new NetworkApiClient(config);
            UUID boot = UUID.randomUUID();
            UUID player = UUID.randomUUID();
            NetworkApiClient.EditDrain drain = new NetworkApiClient.EditDrain(
                UUID.randomUUID(), UUID.randomUUID(), player, true);

            api.registerRuntimeServer("proxy", boot).join();
            api.getEditDrains("proxy", boot).join();
            api.acknowledgeEditDrain("proxy", boot, drain, UUID.randomUUID()).join();
            api.getAdmission(player, "lobby").join();

            assertEquals(4, requests.size());
            requests.forEach(value -> assertEquals(true, value.endsWith("|common-key|null")));
            assertEquals(true, requests.get(0).startsWith("/api/player-admin/runtime/servers/proxy|"));
            assertEquals(true, requests.get(1).contains("/drains|"));
            assertEquals(true, requests.get(2).contains("/drain-ack|"));
            assertEquals(true, requests.get(3).startsWith("/api/network/admissions/"));
            assertEquals(true, requests.get(3).endsWith("|common-key|null"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void runtime503ReportsOnlyKnownDatabaseProblem() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/player-admin/runtime/servers/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String contentType = path.endsWith("/offline") ? "text/html" : "application/problem+json; charset=utf-8";
            exchange.getResponseHeaders().set("Content-Type", contentType);
            String payload = switch (path.substring(path.lastIndexOf('/') + 1)) {
                case "database" -> """
                    {"title":"Database unavailable","detail":"private SQL details"}
                    """;
                case "other" -> """
                    {"title":"internal deployment details"}
                    """;
                case "malformed" -> "{";
                default -> "<html>API is being deployed.</html>";
            };
            byte[] body = payload.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(503, body.length);
            try (OutputStream output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        server.start();
        try {
            ProxyConfig config = new ProxyConfig(
                "http://127.0.0.1:" + server.getAddress().getPort(), "common-key",
                3000, 500L, 5L, false, "mc.astralrecord.com", "proxy", "", "");
            NetworkApiClient api = new NetworkApiClient(config);
            UUID boot = UUID.randomUUID();
            for (String serverId : List.of("database", "other", "malformed", "offline")) {
                var failure = assertThrows(CompletionException.class,
                    () -> api.registerRuntimeServer(serverId, boot).join());
                String expected = "Network API returned HTTP 503"
                    + ("database".equals(serverId) ? " (Database unavailable)" : "");
                assertEquals(expected, NetworkApiClient.findHttpFailure(failure).getMessage());
            }
        } finally {
            server.stop(0);
        }
    }

    private SSLContext createServerContext() throws Exception {
        Path keyStorePath = temporaryDirectory.resolve("development-certificate.p12");
        Path keytool = Path.of(
            System.getProperty("java.home"),
            "bin",
            System.getProperty("os.name").toLowerCase().contains("win") ? "keytool.exe" : "keytool");
        Process process = new ProcessBuilder(
            keytool.toString(), "-genkeypair",
            "-alias", "development",
            "-keyalg", "RSA",
            "-storetype", "PKCS12",
            "-keystore", keyStorePath.toString(),
            "-storepass", String.valueOf(STORE_PASSWORD),
            "-keypass", String.valueOf(STORE_PASSWORD),
            "-dname", "CN=localhost",
            "-ext", "SAN=dns:localhost",
            "-validity", "1",
            "-noprompt")
            .redirectErrorStream(true)
            .start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (!process.waitFor(10, TimeUnit.SECONDS) || process.exitValue() != 0) {
            throw new IllegalStateException("keytool failed: " + output);
        }

        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(keyStorePath)) {
            keyStore.load(input, STORE_PASSWORD);
        }
        KeyManagerFactory keyManagerFactory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keyManagerFactory.init(keyStore, STORE_PASSWORD);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(keyManagerFactory.getKeyManagers(), null, null);
        return context;
    }

    private static void serveOneRequest(SSLServerSocket server, byte[] body) {
        try (SSLSocket socket = (SSLSocket) server.accept();
             BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
             OutputStream output = socket.getOutputStream()) {
            String line;
            do {
                line = reader.readLine();
            } while (line != null && !line.isEmpty());
            byte[] headers = ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: "
                + body.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
            output.write(headers);
            output.write(body);
            output.flush();
        } catch (Exception exception) {
            throw new IllegalStateException("Failed to serve test HTTPS response", exception);
        }
    }
}
