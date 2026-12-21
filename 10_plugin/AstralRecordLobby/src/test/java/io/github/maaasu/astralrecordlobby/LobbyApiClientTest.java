package io.github.maaasu.astralrecordlobby;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import com.sun.net.httpserver.HttpServer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Instant;
import java.util.List;
import java.util.ArrayList;
import java.util.UUID;
import com.google.gson.JsonParser;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LobbyApiClientTest {
    private static final char[] STORE_PASSWORD = "changeit".toCharArray();

    @TempDir
    Path temporaryDirectory;

    @Test
    void accountRequestsRegisterMissingUserCreateFixedSlotAndSelectReturnedAccount() throws Exception {
        UUID playerId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        List<String> requests = new ArrayList<>();
        List<String> bodies = new ArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String route = exchange.getRequestMethod() + " " + exchange.getRequestURI();
            requests.add(route);
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String payload = route.startsWith("GET /api/account") ? "[]" : route.startsWith("POST /api/account")
                ? "{\"uuid\":\"" + accountId + "\",\"accountName\":\"MinecraftName2\"}" : "{}";
            int status = route.startsWith("GET /api/user/") ? 404 : 200;
            byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream output = exchange.getResponseBody()) { output.write(bytes); }
        });
        server.start();
        try {
            YamlConfiguration config = new YamlConfiguration();
            config.set("api.baseUrl", "http://127.0.0.1:" + server.getAddress().getPort());
            LobbyApiClient api = new LobbyApiClient(config);

            assertTrue(api.getAccounts(playerId).isEmpty());
            api.ensureUser(playerId, "MinecraftName", "192.0.2.1");
            var created = api.createAccount(playerId, "MinecraftName");
            api.selectAccount(playerId, created.uuid());

            assertEquals(List.of("GET /api/account?user_id=" + playerId, "GET /api/user/" + playerId,
                "POST /api/user", "POST /api/account", "PUT /api/user/" + playerId), requests);
            var user = JsonParser.parseString(bodies.get(2)).getAsJsonObject();
            assertEquals(playerId.toString(), user.get("uuid").getAsString());
            assertEquals("MinecraftName", user.get("mcid").getAsString());
            assertEquals("192.0.2.1", user.get("globalIp").getAsString());
            var account = JsonParser.parseString(bodies.get(3)).getAsJsonObject();
            assertEquals(playerId.toString(), account.get("userId").getAsString());
            assertEquals(playerId.toString(), account.get("createdBy").getAsString());
            assertEquals("MinecraftName", account.get("accountName").getAsString());
            assertEquals(0, account.get("slotIndex").getAsInt());
            assertEquals(0, account.get("mode").getAsInt());
            assertEquals("MinecraftName2", created.accountName());
            var selection = JsonParser.parseString(bodies.get(4)).getAsJsonObject();
            assertEquals(accountId.toString(), selection.get("accountId").getAsString());
            assertEquals(playerId.toString(), selection.get("updatedBy").getAsString());
        } finally { server.stop(0); }
    }

    @Test
    void issuesWebLoginCodeThroughCommonApiWithMinecraftIdentity() throws Exception {
        UUID playerId = UUID.randomUUID();
        List<String> requests = new ArrayList<>();
        Instant expiry = Instant.now().plusSeconds(300);
        var loginUrl = new AtomicReference<>("https://example.com/Login");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/web-auth/challenges", exchange -> {
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI());
            requests.add(exchange.getRequestHeaders().getFirst("X-Api-Key"));
            requests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = """
                {"loginCode":"ABCD-EFGH","expiresAt":"%s","loginUrl":"%s"}
                """.formatted(expiry, loginUrl.get()).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(201, bytes.length);
            try (OutputStream output = exchange.getResponseBody()) { output.write(bytes); }
        });
        server.start();
        try {
            YamlConfiguration config = new YamlConfiguration();
            config.set("api.baseUrl", "http://127.0.0.1:" + server.getAddress().getPort());
            config.set("api.apiKey", "test-key");
            var api = new LobbyApiClient(config);
            var issued = api.issueWebLoginCode(playerId, "MinecraftName", "lobby");

            assertEquals("POST /api/web-auth/challenges", requests.get(0));
            assertEquals("test-key", requests.get(1));
            var request = JsonParser.parseString(requests.get(2)).getAsJsonObject();
            assertEquals(playerId.toString(), request.get("userUuid").getAsString());
            assertEquals("MinecraftName", request.get("mcid").getAsString());
            assertEquals("lobby", request.get("serverId").getAsString());
            assertTrue(Instant.parse(request.get("requestedAt").getAsString()).isBefore(expiry));
            assertEquals("ABCD-EFGH", issued.code());
            assertEquals(expiry, issued.expiresAt());
            assertEquals("https://example.com/Login", issued.loginUrl().toString());
            loginUrl.set("http://example.com/Login");
            assertThrows(IllegalStateException.class, () -> api.issueWebLoginCode(playerId, "MinecraftName", "lobby"));
        } finally { server.stop(0); }
    }

    @Test
    void accountListRejectsNullAndHttpFailureInsteadOfAssumingNoAccount() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        java.util.concurrent.atomic.AtomicInteger status = new java.util.concurrent.atomic.AtomicInteger(200);
        server.createContext("/", exchange -> {
            byte[] bytes = "null".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status.get(), bytes.length);
            try (OutputStream output = exchange.getResponseBody()) { output.write(bytes); }
        });
        server.start();
        try {
            YamlConfiguration config = new YamlConfiguration();
            config.set("api.baseUrl", "http://127.0.0.1:" + server.getAddress().getPort());
            LobbyApiClient api = new LobbyApiClient(config);
            assertThrows(RuntimeException.class, () -> api.getAccounts(UUID.randomUUID()));
            status.set(503);
            assertThrows(IllegalStateException.class, () -> api.getAccounts(UUID.randomUUID()));
        } finally { server.stop(0); }
    }

    @Test
    void onlyManagedApiAdmissionAllowsJoiningEvenWithPermissionZero() {
        var response = JsonParser.parseString("""
            {"admitted":true,"permission":99,"settingsInitialized":false,"channelKnown":true}
            """).getAsJsonObject();
        assertEquals(false, LobbyApiClient.parseAdmission(response).admitted());
        response.addProperty("settingsInitialized", true);
        response.addProperty("channelKnown", false);
        assertEquals(false, LobbyApiClient.parseAdmission(response).admitted());
        response.addProperty("channelKnown", true);
        response.addProperty("permission", 0);
        assertEquals(true, LobbyApiClient.parseAdmission(response).admitted());
        response.addProperty("admitted", false);
        assertEquals(false, LobbyApiClient.parseAdmission(response).admitted());
    }

    @Test
    void vipAdmissionRejectsExpiredMissingAndUnknownTiers() {
        assertTrue(new LobbyApiClient.Admission(true, 0, null, "DONER", "2099-01-01T00:00:00Z").hasActiveVip());
        assertTrue(new LobbyApiClient.Admission(true, 0, null, "ASTRALDER", "2099-01-01T00:00:00Z").hasActiveVip());
        assertFalse(new LobbyApiClient.Admission(true, 5, null, null, null).hasActiveVip());
        assertFalse(new LobbyApiClient.Admission(true, 0, null, "DONER", "2000-01-01T00:00:00Z").hasActiveVip());
        assertFalse(new LobbyApiClient.Admission(true, 0, null, "UNKNOWN", "2099-01-01T00:00:00Z").hasActiveVip());
        assertFalse(new LobbyApiClient.Admission(true, 0, null, "DONER", "invalid").hasActiveVip());
    }

    @Test
    void editDrainDefaultsToUnsafeUntilRpgSaveAcknowledged() {
        UUID editId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID playerId = UUID.randomUUID();
        String base = "{\"editSessionId\":\"" + editId + "\",\"accountId\":\"" + accountId
            + "\",\"userUuid\":\"" + playerId + "\"";

        var waiting = LobbyApiClient.EditDrain.fromJson(JsonParser.parseString(base + "}").getAsJsonObject());
        var saved = LobbyApiClient.EditDrain.fromJson(JsonParser.parseString(
            base + ",\"safeToDisconnect\":true}").getAsJsonObject());

        assertFalse(waiting.safeToDisconnect());
        assertTrue(saved.safeToDisconnect());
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
            YamlConfiguration config = new YamlConfiguration();
            config.set("api.baseUrl", "http://127.0.0.1:" + server.getAddress().getPort());
            config.set("api.apiKey", "common-key");
            LobbyApiClient api = new LobbyApiClient(config);
            UUID boot = UUID.randomUUID();
            UUID player = UUID.randomUUID();
            LobbyApiClient.EditDrain drain = new LobbyApiClient.EditDrain(
                UUID.randomUUID(), UUID.randomUUID(), player, true);

            api.registerRuntimeServer("lobby", boot);
            api.getEditDrains("lobby", boot);
            api.acknowledgeEditDrain("lobby", boot, drain, UUID.randomUUID());
            api.getAdmission(player);

            assertEquals(4, requests.size());
            requests.forEach(value -> assertTrue(value.endsWith("|common-key|null")));
            assertTrue(requests.get(0).startsWith("/api/player-admin/runtime/servers/lobby|"));
            assertTrue(requests.get(1).contains("/drains|"));
            assertTrue(requests.get(2).contains("/drain-ack|"));
            assertTrue(requests.get(3).startsWith("/api/network/admissions/"));
            assertTrue(requests.get(3).endsWith("|common-key|null"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void insecureTlsAcceptsSelfSignedCertificateWithMismatchedHostName() throws Exception {
        SSLContext serverContext = createServerContext();
        UUID playerId = UUID.randomUUID();
        byte[] responseBody = ("{\"generationId\":\"test-generation\",\"messages\":["
            + "{\"sequence\":1,\"sourceServerId\":\"ch1\",\"authorName\":\"AstralRecord#1\","
            + "\"message\":\"こんにちは\",\"kind\":\"chat\",\"authorPlayerId\":\"" + playerId + "\","
            + "\"authorMinecraftName\":\"AstralRecord\"},"
            + "{\"sequence\":2,\"sourceServerId\":\"proxy\",\"authorName\":\"LegacyPlayer\","
            + "\"message\":\"LegacyPlayerさんがサーバーに参加しました\",\"kind\":\"lifecycle\","
            + "\"authorPlayerId\":\"" + playerId + "\",\"authorMinecraftName\":\"LegacyPlayer\","
            + "\"action\":\"join\"},"
            + "{\"sequence\":3,\"sourceServerId\":\"ch2\",\"authorName\":\"LegacyPlayer\","
            + "\"message\":\"legacy\",\"kind\":\"chat\"}]}")
            .getBytes(StandardCharsets.UTF_8);

        try (SSLServerSocket server = (SSLServerSocket) serverContext.getServerSocketFactory()
            .createServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
             ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<?> response = executor.submit(() -> serveOneRequest(server, responseBody));
            YamlConfiguration config = new YamlConfiguration();
            config.set("api.baseUrl", "https://127.0.0.1:" + server.getLocalPort());
            config.set("api.apiKey", "test-key");
            config.set("api.timeoutMillis", 3000);
            config.set("api.allowInsecureTls", true);

            LobbyApiClient.ChatBatch batch = new LobbyApiClient(config).getMinecraftChat(0L);

            assertEquals("test-generation", batch.generationId());
            assertEquals(3, batch.messages().size());
            assertEquals(playerId, batch.messages().get(0).authorPlayerId());
            assertEquals("AstralRecord", batch.messages().get(0).authorMinecraftName());
            assertEquals("join", batch.messages().get(1).action());
            assertEquals(null, batch.messages().get(2).authorPlayerId());
            assertEquals(null, batch.messages().get(2).authorMinecraftName());
            response.get(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void serverPresenceCalculatesViewerSpecificLimit() {
        LobbyApiClient.ServerPresence presence =
            new LobbyApiClient.ServerPresence("ch1", "online", 32, 40, 5, 1);

        assertEquals(40, presence.limitFor(0));
        assertEquals(40, presence.limitFor(5));
        assertEquals(45, presence.limitFor(0, true));
        assertEquals(46, presence.limitFor(99));
        assertEquals(0, presence.extraFor(0));
        assertEquals(5, presence.extraFor(0, true));
        assertEquals(6, presence.extraFor(99));
        assertFalse(presence.fullFor(0));

        LobbyApiClient.ServerPresence fullForPlayer =
            new LobbyApiClient.ServerPresence("ch1", "online", 40, 40, 5, 1);
        assertTrue(fullForPlayer.fullFor(0));
        assertFalse(fullForPlayer.fullFor(0, true));

        LobbyApiClient.ServerPresence maximumValues = new LobbyApiClient.ServerPresence(
            "ch1", "online", Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE);
        assertEquals(Integer.MAX_VALUE, maximumValues.extraFor(99));
        assertEquals(Integer.MAX_VALUE, maximumValues.limitFor(99));
        assertTrue(maximumValues.fullFor(99));
    }

    /**
     * ホスト名がlocalhostだけの自己署名サーバー証明書を生成する。
     *
     * @return テストHTTPSサーバー用TLSコンテキスト
     * @throws Exception keytoolまたは鍵ストア初期化に失敗した場合
     */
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

    /**
     * テスト用HTTPS接続を1件受け付けて固定JSONを返す。
     *
     * @param server 待受中のTLSサーバーソケット
     * @param body 送信するレスポンス本文
     * @throws IllegalStateException 通信に失敗した場合
     */
    private static void serveOneRequest(SSLServerSocket server, byte[] body) {
        try (SSLSocket socket = (SSLSocket) server.accept();
             BufferedReader reader = new BufferedReader(
                 new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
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
