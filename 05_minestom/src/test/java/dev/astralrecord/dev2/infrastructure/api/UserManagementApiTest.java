package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.user.UserAccess;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class UserManagementApiTest {
    private static final UUID USER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID DEBUG = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final InetAddress IP = InetAddress.getLoopbackAddress();
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void refusesUnknownChannelAndNetworkFailuresWithoutRegistration() throws Exception {
        Path root = fixture();
        var answer = new AtomicReference<>(admission(false, true, false, 0, false));
        var access = new UserAccess(root, new AstralApi(root, request -> {
            assertEquals("/api/network/admissions/" + USER, request.uri().getPath());
            assertEquals("serverId=Dev2", request.uri().getQuery());
            assertEquals("GET", request.method());
            if (answer.get() == null) throw new IOException("fixture");
            return ok(answer.get());
        }));

        assertNotNull(access.admit(USER, "Taken", IP));
        answer.set(admission(true, false, true, 99, false));
        assertNotNull(access.admit(USER, "Taken", IP));
        assertFalse(access.isAdministrator(USER));
        answer.set(null);
        assertThrows(IOException.class, () -> access.admit(USER, "Taken", IP));
    }

    @Test
    public void registersOnlyAfterAdmissionAndUpdatesExistingUserWithoutTouchingSelection() throws Exception {
        Path root = fixture();
        var calls = new AtomicInteger();
        var access = new UserAccess(root, new AstralApi(root, request -> {
            return switch (calls.getAndIncrement()) {
                case 0 -> ok(admission(true, true, false, 0, false));
                case 1 -> {
                    assertEquals("POST", request.method());
                    assertEquals("/api/User", request.uri().getPath());
                    var body = body(request);
                    assertEquals(Set.of("uuid", "mcid", "joinDate", "lastJoinDate", "globalIp", "createdBy"), body.keySet());
                    assertEquals(USER.toString(), body.get("uuid").getAsString());
                    assertEquals(body.get("joinDate"), body.get("lastJoinDate"));
                    assertEquals(UserManagementApi.SYSTEM_USER.toString(), body.get("createdBy").getAsString());
                    yield new AstralApi.Reply(201, user("First", USER, 0).toString());
                }
                case 2 -> ok(admission(true, true, true, 0, true));
                case 3 -> {
                    assertEquals("PUT", request.method());
                    assertEquals("/api/User/" + USER, request.uri().getPath());
                    var body = body(request);
                    assertEquals(Set.of("mcid", "lastJoinDate", "globalIp", "updatedBy"), body.keySet());
                    assertEquals("Renamed", body.get("mcid").getAsString());
                    assertEquals(IP.getHostAddress(), body.get("globalIp").getAsString());
                    yield ok(user("Renamed", USER, 0));
                }
                default -> throw new AssertionError("Unexpected request: " + request);
            };
        }));

        assertNull(access.admit(USER, "First", IP));
        assertFalse(access.maySuggest(USER, true));
        assertNull(access.admit(USER, "Renamed", IP));
        assertTrue(access.maySuggest(USER, true));
        assertFalse(access.maySuggest(USER, false));
        assertEquals(4, calls.get());
    }

    @Test
    public void localPlayerAndDebugPermissionsFollowSavedWhitelist() throws Exception {
        Path root = fixture();
        Path settings = root.resolve("config/user-management.yml");
        Files.writeString(settings, """
                network:
                  enabled: false
                plugin:
                  debugUsers: [%s]
                  whitelistEnabled: false
                  whitelistUsers: []
                api:
                  networkModerationKey: harmless-fixture
                """.formatted(DEBUG));
        var permission = new AtomicInteger();
        var api = new AstralApi(root, request -> {
            String path = request.uri().getPath();
            assertEquals("GET", request.method());
            if (path.equals("/api/User/" + USER)) return ok(user("Member", USER, permission.get()));
            if (path.equals("/api/User/" + DEBUG)) return ok(user("Debug", DEBUG, 0));
            if (path.equals("/api/network/authorities")) return new AstralApi.Reply(200, "[]");
            throw new AssertionError("Unexpected request: " + request);
        });
        var access = new UserAccess(root, api);
        assertFalse(access.isAdministrator(USER));
        assertFalse(access.canChangePermission(USER));
        assertTrue(access.canChangePermission(DEBUG));
        assertFalse(access.isAdministrator(DEBUG));
        permission.set(99);
        assertTrue(access.isAdministrator(USER));

        access.setWhitelistEnabled(null);
        assertFalse(access.allowsLocally(USER));
        assertTrue(access.allowsLocally(DEBUG));
        assertNotNull(access.admit(USER, "Member", IP));
        access.setWhitelistUser(USER, true);
        var loaded = new UserAccess(root, api);
        assertTrue(loaded.allowsLocally(USER));
        assertTrue(loaded.isAdministrator(USER));
        loaded.setWhitelistUser(USER, false);
        assertNotNull(new UserAccess(root, api).admit(USER, "Member", IP));
        assertTrue(Files.readString(settings).contains("networkModerationKey: harmless-fixture"));
    }

    @Test
    public void updatesCentralBanWithItsRevisionAndReasonAndChecksExpiry() throws Exception {
        Path root = fixture();
        Instant expiry = Instant.parse("2050-12-05T14:00:00Z");
        var calls = new AtomicInteger();
        var api = new UserManagementApi(new AstralApi(root, request -> {
            assertEquals("/api/network/bans/" + USER, request.uri().getPath());
            JsonObject state = JsonParser.parseString("""
                    {"userUuid":"%s","revision":4,"reason":"reviewed","isActive":false,"isIndefinite":false}
                    """.formatted(USER)).getAsJsonObject();
            if (calls.getAndIncrement() == 0) {
                assertEquals("GET", request.method());
                return ok(state);
            }
            assertEquals("PUT", request.method());
            assertEquals("fixture-moderation", request.headers().firstValue("X-Network-Moderation-Key").orElseThrow());
            assertEquals("actor_user_uuid=" + DEBUG + "&serverId=Dev2", request.uri().getQuery());
            JsonObject update = body(request);
            assertEquals(4, update.get("expectedRevision").getAsInt());
            assertTrue(update.get("isBanned").getAsBoolean());
            assertEquals("reviewed", update.get("reason").getAsString());
            assertEquals(expiry.toString(), update.get("expiresAtUtc").getAsString());
            state.addProperty("revision", 5);
            state.addProperty("isActive", true);
            state.addProperty("expiresAtUtc", "2050-12-05T14:00:00+00:00");
            return ok(state);
        }));
        assertEquals(expiry, api.setNetworkBan(USER, expiry, DEBUG, "fixture-moderation").expiry());

        var date = LocalDateTime.of(2050, 12, 5, 23, 0);
        var local = new UserManagementApi.User(USER, "Banned", 0, false, date);
        assertTrue(local.bannedAt(date.minusNanos(1)));
        assertFalse(local.bannedAt(date));
        assertTrue(new UserManagementApi.User(USER, "Banned", 0, true, null).bannedAt(date));
    }

    @Test
    public void admissionAndBanUseServerIdRegardlessOfBoostChannel() throws Exception {
        Path root = fixture();
        Path config = root.resolve("config/api.json");
        var settings = JsonParser.parseString(Files.readString(config)).getAsJsonObject();
        settings.addProperty("server_id", "Runtime-Blue_2");
        for (String channel : new String[] {"boost.1", "boost.2"}) {
            settings.addProperty("channel_name", channel);
            Files.writeString(config, settings.toString());
            var api = new UserManagementApi(new AstralApi(root, request -> {
                return switch (request.method() + " " + request.uri().getPath()) {
                    case String route when route.equals("GET /api/network/admissions/" + USER) -> {
                        assertEquals("serverId=Runtime-Blue_2", request.uri().getRawQuery());
                        yield ok(admission(true, true, true, 0, false));
                    }
                    case String route when route.equals("GET /api/network/bans/" + USER) -> ok(networkBan(4, null));
                    case String route when route.equals("PUT /api/network/bans/" + USER) -> {
                        assertEquals("actor_user_uuid=" + DEBUG + "&serverId=Runtime-Blue_2", request.uri().getRawQuery());
                        yield ok(networkBan(5, Instant.parse("2050-12-05T14:00:00Z")));
                    }
                    default -> throw new AssertionError(request);
                };
            }));
            assertTrue(api.admission(USER).admitted());
            assertEquals(5, api.setNetworkBan(USER, Instant.parse("2050-12-05T14:00:00Z"),
                    DEBUG, "fixture-moderation").revision());
        }
    }

    @Test
    public void confirmsStoredLocalBanAfterLostResponse() throws Exception {
        Path root = fixture();
        Files.writeString(root.resolve("config/user-management.yml"), "network:\n  enabled: false\n");
        var calls = new AtomicInteger();
        var access = new UserAccess(root, new AstralApi(root, request -> {
            assertEquals("/api/User/" + USER, request.uri().getPath());
            return switch (calls.incrementAndGet()) {
                case 1 -> {
                    assertEquals("PUT", request.method());
                    var update = body(request);
                    assertTrue(update.get("banIndefinite").getAsBoolean());
                    assertTrue(update.get("banDate").isJsonNull());
                    throw new IOException("BAN response lost");
                }
                case 2 -> {
                    assertEquals("GET", request.method());
                    var saved = user("Member", USER, 0);
                    saved.addProperty("banIndefinite", true);
                    yield ok(saved);
                }
                default -> throw new AssertionError("Unexpected request: " + request);
            };
        }));

        assertTrue(access.ban(USER, UserAccess.BanWindow.indefinite(), DEBUG));
        assertEquals(2, calls.get());
    }

    @Test
    public void confirmsStoredNetworkBanAfterUnusableResponse() throws Exception {
        Path root = fixture();
        Instant expiry = Instant.parse("2050-12-05T14:00:00Z");
        var calls = new AtomicInteger();
        var api = new UserManagementApi(new AstralApi(root, request -> {
            assertEquals("/api/network/bans/" + USER, request.uri().getPath());
            return switch (calls.incrementAndGet()) {
                case 1 -> {
                    assertEquals("GET", request.method());
                    yield ok(networkBan(4, null));
                }
                case 2 -> {
                    assertEquals("PUT", request.method());
                    assertEquals(4, body(request).get("expectedRevision").getAsInt());
                    yield new AstralApi.Reply(200, "");
                }
                case 3 -> {
                    assertEquals("GET", request.method());
                    yield ok(networkBan(5, expiry));
                }
                default -> throw new AssertionError("Unexpected request: " + request);
            };
        }));

        assertEquals(5, api.setNetworkBan(USER, expiry, DEBUG, "fixture-moderation").revision());
        assertEquals(3, calls.get());
    }

    @Test
    public void keepsOriginalBanFailureIfStateDiffersOrCannotBeRead() throws Exception {
        Path root = fixture();
        var lost = new IOException("BAN response lost");
        var unavailable = new IOException("BAN status unavailable");
        LocalDateTime expiry = LocalDateTime.of(2050, 12, 5, 23, 0);
        for (boolean readable : new boolean[] {true, false}) {
            var calls = new AtomicInteger();
            var api = new UserManagementApi(new AstralApi(root, request -> {
                assertEquals("/api/User/" + USER, request.uri().getPath());
                if (calls.incrementAndGet() == 1) {
                    assertEquals("PUT", request.method());
                    throw lost;
                }
                assertEquals("GET", request.method());
                if (!readable) throw unavailable;
                var saved = user("Member", USER, 0);
                saved.addProperty("banDate", expiry.plusDays(1).toString());
                return ok(saved);
            }));

            assertSame(lost, assertThrows(IOException.class, () -> api.setLegacyBan(USER, expiry, DEBUG)));
            assertEquals(2, calls.get());
        }
        assertSame(unavailable, lost.getSuppressed()[0]);
    }

    @Test
    public void doesNotRetryOrConfirmExplicitNetworkBanRejections() throws Exception {
        Path root = fixture();
        for (int status : new int[] {403, 404, 409}) {
            var calls = new AtomicInteger();
            var api = new UserManagementApi(new AstralApi(root, request -> {
                assertEquals("/api/network/bans/" + USER, request.uri().getPath());
                if (calls.incrementAndGet() == 1) {
                    assertEquals("GET", request.method());
                    return ok(networkBan(4, null));
                }
                assertEquals("PUT", request.method());
                return new AstralApi.Reply(status, "{}");
            }));
            switch (status) {
                case 403 -> assertThrows(AstralApi.RequestRejected.class,
                        () -> api.setNetworkBan(USER, null, DEBUG, "fixture-moderation"));
                case 404 -> assertNull(api.setNetworkBan(USER, null, DEBUG, "fixture-moderation"));
                case 409 -> assertThrows(AstralApi.SnapshotConflict.class,
                        () -> api.setNetworkBan(USER, null, DEBUG, "fixture-moderation"));
                default -> throw new AssertionError(status);
            }
            assertEquals(2, calls.get());
        }
    }

    private static JsonObject networkBan(int revision, Instant expiry) {
        var result = new JsonObject();
        result.addProperty("userUuid", USER.toString());
        result.addProperty("revision", revision);
        result.addProperty("isActive", expiry != null);
        result.addProperty("isIndefinite", false);
        result.addProperty("expiresAtUtc", expiry == null ? null : expiry.toString());
        return result;
    }

    private Path fixture() throws IOException {
        Path root = temp.newFolder().toPath();
        Path config = Files.createDirectories(root.resolve("config"));
        Path lang = Files.createDirectory(config.resolve("lang"));
        Files.writeString(lang.resolve("ja.json"), "{}");
        Files.copy(Path.of("config/lang/user-management-ja.json"), lang.resolve("user-management-ja.json"));
        Files.writeString(config.resolve("api.json"), """
                {"api_base":"http://127.0.0.1/api","placement_base":"http://127.0.0.1/api","api_key":"fixture"}
                """);
        Files.writeString(config.resolve("resource-pack.json"), """
                {"url":"https://example.invalid/p.zip","sha1":"%s"}
                """.formatted("0".repeat(40)));
        return root;
    }

    private static JsonObject user(String mcid, UUID id, int permission) {
        return JsonParser.parseString("""
                {"uuid":"%s","mcid":"%s","permission":%d,"isDeleted":false,"banIndefinite":false,"banDate":null}
                """.formatted(id, mcid, permission)).getAsJsonObject();
    }

    private static JsonObject admission(boolean known, boolean admitted, boolean registered,
                                        int permission, boolean debug) {
        return JsonParser.parseString("""
                {"uuid":"%s","settingsInitialized":true,"channelKnown":%b,"admitted":%b,
                 "registered":%b,"permission":%d,"debugUser":%b}
                """.formatted(USER, known, admitted, registered, permission, debug)).getAsJsonObject();
    }

    private static AstralApi.Reply ok(JsonObject body) {
        return new AstralApi.Reply(200, body.toString());
    }

    private static JsonObject body(HttpRequest request) {
        var bytes = new ByteArrayOutputStream();
        var completed = new CompletableFuture<Void>();
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<ByteBuffer>() {
            @Override public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override public void onNext(ByteBuffer buffer) {
                byte[] copy = new byte[buffer.remaining()];
                buffer.get(copy);
                bytes.writeBytes(copy);
            }

            @Override public void onError(Throwable failure) {
                completed.completeExceptionally(failure);
            }

            @Override public void onComplete() {
                completed.complete(null);
            }
        });
        completed.join();
        return JsonParser.parseString(bytes.toString(StandardCharsets.UTF_8)).getAsJsonObject();
    }
}
