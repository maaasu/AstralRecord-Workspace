package io.github.maaasu.astralrecordproxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import java.io.OutputStream;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import org.slf4j.helpers.NOPLogger;

class ModerationCommandsTest {
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-09-16T00:00:00Z"), ZoneOffset.UTC);

    @Test
    void proxySystemMessagesFormatPrefixAndRoleColors() {
        Component success = ProxySystemMessages.success("完了しました。");
        assertEquals("[AstralRecord] 完了しました。", PlainTextComponentSerializer.plainText().serialize(success));
        assertNull(success.color());
        assertEquals(3, success.children().size());
        Component prefix = success.children().get(0);
        assertEquals(NamedTextColor.DARK_GRAY, prefix.color());
        assertEquals("[", ((TextComponent) prefix).content());
        assertEquals(NamedTextColor.GOLD, prefix.children().get(0).color());
        assertEquals("AstralRecord", ((TextComponent) prefix.children().get(0)).content());
        assertEquals(NamedTextColor.DARK_GRAY, prefix.children().get(1).color());
        assertEquals("]", ((TextComponent) prefix.children().get(1)).content());
        assertNull(success.children().get(1).color());
        assertEquals(NamedTextColor.GREEN, success.children().get(2).color());

        assertEquals(NamedTextColor.YELLOW, ProxySystemMessages.warn("注意").children().get(2).color());
        assertEquals(NamedTextColor.RED, ProxySystemMessages.error("エラー").children().get(2).color());
        assertEquals(NamedTextColor.GRAY, ProxySystemMessages.info("補足").children().get(2).color());
        Component usage = ProxySystemMessages.usage("/server");
        assertEquals("[AstralRecord] 使い方: /server", PlainTextComponentSerializer.plainText().serialize(usage));
        assertEquals(NamedTextColor.YELLOW, usage.children().get(2).color());
    }

    @Test
    void parsesBanDurationsAndRejectsInvalidValues() {
        var perm = ModerationCommands.parseBanDuration("permanent");
        assertNotNull(perm);
        assertTrue(perm.permanent());

        var seven = ModerationCommands.parseBanDuration("7");
        assertNotNull(seven);
        assertFalse(seven.permanent());
        assertEquals(7L, seven.days());

        var thirtyDays = ModerationCommands.parseBanDuration("30d");
        assertNotNull(thirtyDays);
        assertEquals(30L, thirtyDays.days());

        assertNull(ModerationCommands.parseBanDuration("0"));
        assertNull(ModerationCommands.parseBanDuration("-5"));
        assertNull(ModerationCommands.parseBanDuration("36501"));
        assertNull(ModerationCommands.parseBanDuration("abc"));
    }

    @Test
    void kickCommandEnforcesAuthoritySelfProtectionAndTabCompletion() {
        UUID adminId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        UUID guestId = UUID.randomUUID();
        List<String> adminMessages = new ArrayList<>();
        AtomicReference<Component> targetDisconnect = new AtomicReference<>();
        Player admin = stubPlayer(adminId, "AdminUser", adminMessages, new AtomicReference<>());
        Player target = stubPlayer(targetId, "TargetUser", new ArrayList<>(), targetDisconnect);
        Player guest = stubPlayer(guestId, "GuestUser", new ArrayList<>(), new AtomicReference<>());
        ProxyServer proxy = stubProxy(List.of(admin, target, guest));
        NetworkSettings settings = NetworkFixture.settings(Set.of(adminId), true, "prod");
        var commands = new ModerationCommands(
            proxy, NOPLogger.NOP_LOGGER, () -> settings, () -> null, Map::of, ignored -> { }, FIXED_CLOCK);
        SimpleCommand kick = commands.kickCommand();

        assertTrue(kick.hasPermission(invocation(admin, "kick")));
        assertFalse(kick.hasPermission(invocation(guest, "kick")));
        assertEquals(List.of("GuestUser", "TargetUser"), kick.suggest(invocation(admin, "kick")));
        assertEquals(List.of("TargetUser"), kick.suggest(invocation(admin, "kick", "tar")));
        assertEquals(List.of(), kick.suggest(invocation(guest, "kick", "")));

        kick.execute(invocation(admin, "kick"));
        assertEquals("[AstralRecord] 使い方: /kick <プレイヤー名> [理由]",
            adminMessages.get(adminMessages.size() - 1));

        kick.execute(invocation(admin, "kick", "AdminUser"));
        assertNull(targetDisconnect.get());
        assertEquals("[AstralRecord] 自分自身をキックすることはできません。",
            adminMessages.get(adminMessages.size() - 1));

        kick.execute(invocation(admin, "kick", "TargetUser", "迷惑行為"));
        assertNotNull(targetDisconnect.get());
        assertEquals("サーバーからキックされました。\n理由: 迷惑行為",
            PlainTextComponentSerializer.plainText().serialize(targetDisconnect.get()));
        assertEquals("[AstralRecord] TargetUser をキックしました。（理由: 迷惑行為）",
            adminMessages.get(adminMessages.size() - 1));
    }

    @Test
    void banAndUnbanPersistViaApiAndDisconnectOnlineTarget() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        AtomicReference<JsonObject> lastPutBody = new AtomicReference<>();
        AtomicReference<String> lastPutHeader = new AtomicReference<>();
        AtomicReference<String> lastPutQuery = new AtomicReference<>();
        AtomicReference<Boolean> bannedState = new AtomicReference<>(false);
        AtomicReference<Integer> revision = new AtomicReference<>(0);
        CountDownLatch banDone = new CountDownLatch(1);
        CountDownLatch unbanDone = new CountDownLatch(1);

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/network/players/resolve", exchange -> {
            String body = "{\"userUuid\":\"" + targetId + "\",\"mcid\":\"TargetUser\"}";
            respond(exchange, 200, body);
        });
        server.createContext("/api/network/bans/" + targetId, exchange -> {
            if ("GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                if (revision.get() == 0) {
                    respond(exchange, 404, "{}");
                } else {
                    String body = """
                        {"userUuid":"%s","mcid":"TargetUser","revision":%d,"isBanned":%s,"isActive":%s,"isIndefinite":false,"expiresAtUtc":"2026-09-23T00:00:00Z","reason":"不正行為"}
                        """.formatted(targetId, revision.get(), bannedState.get(), bannedState.get());
                    respond(exchange, 200, body);
                }
                return;
            }
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            JsonObject parsed = JsonParser.parseString(reqBody).getAsJsonObject();
            lastPutBody.set(parsed);
            lastPutHeader.set(exchange.getRequestHeaders().getFirst("X-Network-Moderation-Key"));
            lastPutQuery.set(exchange.getRequestURI().getQuery());
            boolean nextBanned = parsed.get("isBanned").getAsBoolean();
            bannedState.set(nextBanned);
            int nextRevision = revision.updateAndGet(value -> value + 1);
            String expires = parsed.has("expiresAtUtc") && !parsed.get("expiresAtUtc").isJsonNull()
                ? "\"" + parsed.get("expiresAtUtc").getAsString() + "\"" : "null";
            String reason = parsed.has("reason") && !parsed.get("reason").isJsonNull()
                ? "\"" + parsed.get("reason").getAsString() + "\"" : "null";
            boolean indefinite = nextBanned && "null".equals(expires);
            String resp = """
                {"userUuid":"%s","mcid":"TargetUser","revision":%d,"isBanned":%s,"isActive":%s,"isIndefinite":%s,"expiresAtUtc":%s,"reason":%s}
                """.formatted(targetId, nextRevision, nextBanned, nextBanned, indefinite, expires, reason);
            respond(exchange, 200, resp);
        });
        server.start();
        try {
            ProxyConfig config = new ProxyConfig(
                "http://127.0.0.1:" + server.getAddress().getPort(), "shared-key",
                3000, 500L, 5L, false, "mc.astralrecord.com", "proxy", "", "", "mod-secret");
            NetworkApiClient api = new NetworkApiClient(config);
            Map<UUID, NetworkApiClient.BanState> activeBans = new ConcurrentHashMap<>();
            List<String> adminMessages = java.util.Collections.synchronizedList(new ArrayList<>());
            AtomicReference<Component> targetDisconnect = new AtomicReference<>();
            Player admin = stubPlayer(adminId, "AdminUser", adminMessages, new AtomicReference<>(), banDone, unbanDone);
            Player target = stubPlayer(targetId, "TargetUser", new ArrayList<>(), targetDisconnect);
            ProxyServer proxy = stubProxy(List.of(admin, target));
            NetworkSettings settings = NetworkFixture.settings(Set.of(adminId), true, "prod");
            var commands = new ModerationCommands(
                proxy, NOPLogger.NOP_LOGGER, () -> settings, () -> api, () -> activeBans,
                state -> {
                    if (state.active()) activeBans.put(state.playerId(), state);
                    else activeBans.remove(state.playerId());
                },
                FIXED_CLOCK);

            SimpleCommand ban = commands.banCommand();
            SimpleCommand unban = commands.unbanCommand();
            assertEquals(List.of("permanent", "1", "7", "30"), ban.suggest(invocation(admin, "ban", "TargetUser", "")));
            assertEquals(List.of("permanent"), ban.suggest(invocation(admin, "ban", "TargetUser", "per")));

            ban.execute(invocation(admin, "ban", "TargetUser", "7", "不正行為"));
            assertTrue(banDone.await(5, TimeUnit.SECONDS));
            assertEquals("mod-secret", lastPutHeader.get());
            assertEquals("actor_user_uuid=" + adminId, lastPutQuery.get());
            assertEquals(true, lastPutBody.get().get("isBanned").getAsBoolean());
            assertEquals("2026-09-23T00:00:00Z", lastPutBody.get().get("expiresAtUtc").getAsString());
            assertEquals("不正行為", lastPutBody.get().get("reason").getAsString());
            assertEquals("TargetUser", lastPutBody.get().get("mcid").getAsString());
            assertNotNull(targetDisconnect.get());
            assertTrue(PlainTextComponentSerializer.plainText().serialize(targetDisconnect.get()).contains("不正行為"));
            assertEquals(List.of("TargetUser"), unban.suggest(invocation(admin, "unban", "tar")));

            unban.execute(invocation(admin, "unban", "TargetUser"));
            assertTrue(unbanDone.await(5, TimeUnit.SECONDS));
            assertEquals(false, lastPutBody.get().get("isBanned").getAsBoolean());
            assertTrue(activeBans.isEmpty());
            assertTrue(adminMessages.stream().anyMatch(msg -> msg.equals("[AstralRecord] TargetUser の BAN を解除しました。")));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void banRejectsMissingOrSharedModerationKey() {
        UUID adminId = UUID.randomUUID();
        List<String> messages = new ArrayList<>();
        Player admin = stubPlayer(adminId, "AdminUser", messages, new AtomicReference<>());
        ProxyServer proxy = stubProxy(List.of(admin));
        NetworkSettings settings = NetworkFixture.settings(Set.of(adminId), true, "prod");
        ProxyConfig badConfig = new ProxyConfig(
            "http://127.0.0.1:5261", "same-key", 3000, 500L, 5L, false,
            "mc.astralrecord.com", "proxy", "", "", "same-key");
        NetworkApiClient api = new NetworkApiClient(badConfig);
        var commands = new ModerationCommands(
            proxy, NOPLogger.NOP_LOGGER, () -> settings, () -> api, Map::of, ignored -> { }, FIXED_CLOCK);

        commands.banCommand().execute(invocation(admin, "ban", "Someone", "permanent"));

        assertTrue(messages.stream().anyMatch(msg -> msg.contains("api.moderationKey")));
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, int status, String body) throws java.io.IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    private static SimpleCommand.Invocation invocation(CommandSource source, String alias, String... args) {
        return new SimpleCommand.Invocation() {
            @Override
            public CommandSource source() {
                return source;
            }

            @Override
            public String alias() {
                return alias;
            }

            @Override
            public String[] arguments() {
                return args;
            }
        };
    }

    private static ProxyServer stubProxy(Collection<Player> players) {
        return (ProxyServer) Proxy.newProxyInstance(
            ProxyServer.class.getClassLoader(),
            new Class<?>[] { ProxyServer.class },
            (ignored, method, args) -> switch (method.getName()) {
                case "getAllPlayers" -> players;
                case "getPlayer" -> {
                    if (args[0] instanceof UUID id) {
                        yield players.stream().filter(p -> p.getUniqueId().equals(id)).findFirst();
                    }
                    yield players.stream().filter(p -> p.getUsername().equalsIgnoreCase(String.valueOf(args[0]))).findFirst();
                }
                default -> throw new AssertionError(method.getName());
            });
    }

    private static Player stubPlayer(
        UUID uuid,
        String username,
        List<String> messages,
        AtomicReference<Component> disconnectReason,
        CountDownLatch... notifyLatches
    ) {
        return (Player) Proxy.newProxyInstance(
            Player.class.getClassLoader(),
            new Class<?>[] { Player.class },
            (ignored, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> uuid;
                case "getUsername" -> username;
                case "sendMessage" -> {
                    if (args != null && args.length > 0 && args[0] instanceof Component component) {
                        String text = PlainTextComponentSerializer.plainText().serialize(component);
                        messages.add(text);
                        for (CountDownLatch latch : notifyLatches) {
                            if (text.contains("BAN に設定しました") && latch == notifyLatches[0]) latch.countDown();
                            if (text.contains("BAN を解除しました") && notifyLatches.length > 1 && latch == notifyLatches[1]) latch.countDown();
                        }
                    }
                    yield null;
                }
                case "disconnect" -> {
                    disconnectReason.set((Component) args[0]);
                    yield null;
                }
                case "equals" -> args[0] == ignored;
                case "hashCode" -> uuid.hashCode();
                default -> throw new AssertionError(method.getName());
            });
    }
}
