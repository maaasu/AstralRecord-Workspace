package io.github.maaasu.astralrecordproxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.sun.net.httpserver.HttpServer;
import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.proxy.ConnectionRequestBuilder;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerInfo;
import java.io.OutputStream;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.UUID;
import org.slf4j.helpers.NOPLogger;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AstralRecordProxyPluginTest {
    @TempDir
    Path dataDirectory;

    @Test
    void realVelocityEventRejectsLegacyAndDirectUnreservedGameRoutesBeforeAdmission() throws Exception {
        ProxyConfig config = loadConfig("gameServers: [ch1, dev2]\nrouting: {gameServer: dev2}\n");
        var plugin = configuredPlugin(config);
        var playerId = UUID.randomUUID();
        var lobbyInfo = new ServerInfo("lobby", new InetSocketAddress("127.0.0.1", 25566));
        var lobby = namedStub(ServerConnection.class, "getServerInfo", ignored -> lobbyInfo);
        var player = stub(Player.class, name -> switch (name) {
            case "getUniqueId" -> playerId;
            case "getCurrentServer" -> Optional.of(lobby);
            default -> throw new AssertionError(name);
        });

        for (String target : List.of("ch1", "dev2")) {
            var event = new ServerPreConnectEvent(player, registered(target), null);
            plugin.onServerPreConnect(event);
            assertFalse(event.getResult().isAllowed(), target);
        }
        var redirected = new ServerPreConnectEvent(player, registered("lobby"), null);
        redirected.setResult(ServerPreConnectEvent.ServerResult.allowed(registered("ch1")));
        plugin.onRequiredBedrockPack(redirected);
        assertFalse(redirected.getResult().isAllowed());
    }

    @SuppressWarnings("unchecked")
    private AstralRecordProxyPlugin configuredPlugin(ProxyConfig config) throws Exception {
        var plugin = new AstralRecordProxyPlugin(null, null, dataDirectory);
        var local = AstralRecordProxyPlugin.class.getDeclaredField("config");
        local.setAccessible(true);
        local.set(plugin, config);
        var managed = AstralRecordProxyPlugin.class.getDeclaredField("managedSettings");
        managed.setAccessible(true);
        ((AtomicReference<ManagedNetworkSettings>) managed.get(plugin)).set(NetworkFixture.settings("ch1", "dev2"));
        return plugin;
    }

    private static RegisteredServer registered(String id) {
        var info = new ServerInfo(id, new InetSocketAddress("127.0.0.1", 25567));
        return namedStub(RegisteredServer.class, "getServerInfo", ignored -> info);
    }

    private static <T> T namedStub(Class<T> type, String required, Function<String, Object> answer) {
        return stub(type, name -> {
            if (!required.equals(name)) throw new AssertionError(name);
            return answer.apply(name);
        });
    }

    private static <T> T stub(Class<T> type, Function<String, Object> answer) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type },
            (ignored, method, arguments) -> answer.apply(method.getName())));
    }

    /**
     * 検証契約: 高速なRPG再接続は設定済み30秒クールタイムの残秒を返す。
     */
    @Test
    void directServerCommandUsesTransferCooldownWindow() {
        assertEquals(30L, AstralRecordProxyPlugin.cooldownRemainingSeconds(1_000L, 1_000L, 30L));
        assertEquals(1L, AstralRecordProxyPlugin.cooldownRemainingSeconds(1_000L, 30_001L, 30L));
        assertEquals(0L, AstralRecordProxyPlugin.cooldownRemainingSeconds(1_000L, 31_000L, 30L));
    }

    /**
     * 検証契約: 除外backendのチャットもProxy内へ配信し、Discord中継用APIへは登録しない。
     */
    @Test
    void excludedSourceServerKeepsProxyBroadcastButSkipsDiscordRelay() throws Exception {
        var config = NetworkFixture.settings(java.util.Set.of(), false, "dev");
        List<String> deliveries = new ArrayList<>();

        AstralRecordProxyPlugin.dispatchMinecraftChat(
            "dev",
            config,
            () -> deliveries.add("minecraft"),
            () -> deliveries.add("discord"));

        assertEquals(List.of("minecraft"), deliveries);
    }

    /**
     * 検証契約: 除外されていないbackendのチャットはProxy内配信後にDiscord中継用APIへ登録する。
     */
    @Test
    void nonExcludedSourceServerBroadcastsBeforeDiscordRelay() throws Exception {
        var config = NetworkFixture.settings("dev");
        List<String> deliveries = new ArrayList<>();

        AstralRecordProxyPlugin.dispatchMinecraftChat(
            "dev",
            config,
            () -> deliveries.add("minecraft"),
            () -> deliveries.add("discord"));

        assertEquals(List.of("minecraft", "discord"), deliveries);
    }

    /**
     * 検証契約: 初回Proxy接続と通常backend切替を別のDiscord通知文として生成する。
     */
    @Test
    void lifecycleMessagesDistinguishNetworkJoinAndBackendTransfer() throws Exception {
        var config = NetworkFixture.settings("ch1");

        assertEquals("Playerさんがサーバーに参加しました",
            AstralRecordProxyPlugin.lifecycleMessage("Player", null, "lobby", config));
        assertEquals("Playerさんがロビーからチャンネル1へ接続しました",
            AstralRecordProxyPlugin.lifecycleMessage("Player", "lobby", "ch1", config));
        assertEquals("Playerさんがサーバーから退出しました",
            AstralRecordProxyPlugin.disconnectMessage("Player", "ch1", config));

        assertEquals("join", AstralRecordProxyPlugin.lifecycleNotification(
            "Player", null, "lobby", config).action());
        assertEquals("channel_connect", AstralRecordProxyPlugin.lifecycleNotification(
            "Player", "lobby", "ch1", config).action());
        assertEquals("leave", AstralRecordProxyPlugin.disconnectNotification(
            "Player", "ch1", config).action());
    }

    /**
     * 検証契約: 切替元・切替先・切断元のいずれかが除外backendならライフサイクル通知を生成しない。
     */
    @Test
    void excludedBackendSuppressesTransfersAndDisconnects() throws Exception {
        var config = NetworkFixture.settings(java.util.Set.of(), false, "dev");

        assertNull(AstralRecordProxyPlugin.lifecycleMessage("Player", "lobby", "dev", config));
        assertNull(AstralRecordProxyPlugin.lifecycleMessage("Player", "dev", "lobby", config));
        assertNull(AstralRecordProxyPlugin.disconnectMessage("Player", "dev", config));
    }

    /**
     * 検証契約: Proxy経由でも変換前本文と灰色の括弧、金色斜体の変換後本文を維持する。
     */
    @Test
    void proxyChatBodyKeepsOriginalAndConvertedTextStyles() {
        Component body = AstralRecordProxyPlugin.chatBodyComponent("gakkou", "学校");

        assertEquals("gakkou[学校]", PlainTextComponentSerializer.plainText().serialize(body));
        Component converted = findText(body, "学校");
        Component bracket = findText(body, "[");
        assertNotNull(converted);
        assertNotNull(bracket);
        assertEquals(NamedTextColor.GOLD, converted.style().color());
        assertEquals(TextDecoration.State.TRUE, converted.style().decoration(TextDecoration.ITALIC));
        assertEquals(NamedTextColor.GRAY, bracket.style().color());
    }

    @Test
    void editingAdmissionUsesDedicatedDisconnectReason() {
        var admission = new NetworkApiClient.Admission(false, "player_editing", 0, false, null, null);

        assertEquals("管理者によるプレイヤー情報の編集が行われているため参加できません。管理者にお問い合わせください。",
            PlainTextComponentSerializer.plainText().serialize(
                AstralRecordProxyPlugin.admissionDenyComponent(admission)));
    }

    @Test
    void resourcePackKickPreservesBackendReasonAndFallback() {
        Component reason = Component.translatable("astralrecord.resource_pack.required",
            "参加にはリソースパックが必要です。");
        var event = new KickedFromServerEvent(
            unusedStub(Player.class), unusedStub(RegisteredServer.class), reason, true,
            KickedFromServerEvent.Notify.create(Component.empty()));

        new AstralRecordProxyPlugin(null, null, dataDirectory).onKickedFromServer(event);

        var result = assertInstanceOf(KickedFromServerEvent.DisconnectPlayer.class, event.getResult());
        assertSame(reason, result.getReasonComponent());
    }

    @Test
    void unrelatedKickReasonDoesNotMatchPackDenial() {
        assertFalse(AstralRecordProxyPlugin.isResourcePackDenial(Component.text("astralrecord.resource_pack.required")));
        assertFalse(AstralRecordProxyPlugin.isResourcePackDenial(Component.translatable("disconnect.timeout")));
        assertFalse(AstralRecordProxyPlugin.isResourcePackDenial(null));
    }

    /** Management DBの無期限BANは理由を含めて切断理由へ表示する。 */
    @Test
    void indefiniteBanDisconnectReasonIncludesReason() {
        Component reason = AstralRecordProxyPlugin.banDisconnectReason(
            true, null, "迷惑行為", OffsetDateTime.parse("2026-09-16T00:00:00Z"));

        assertEquals("このサーバーへの参加は禁止されています。\nBAN期限: 無期限\n理由: 迷惑行為",
            PlainTextComponentSerializer.plainText().serialize(reason));
    }

    /** Management DBの有期限BANは残日数、解除日時、理由を切断理由へ表示する。 */
    @Test
    void temporaryBanDisconnectReasonIncludesRemainingDaysAndExpiry() {
        Component reason = AstralRecordProxyPlugin.banDisconnectReason(false,
            OffsetDateTime.parse("2026-09-18T00:00:00Z"), "不正利用",
            OffsetDateTime.parse("2026-09-16T12:00:00Z"));

        assertEquals("このサーバーへの参加は禁止されています。\nBAN期限: あと2日\n解除日時: 2026年9月18日 9:00\n理由: 不正利用",
            PlainTextComponentSerializer.plainText().serialize(reason));
    }

    /** 26.3未満のJava版接続だけを警告対象とし、26.3以上・統合版・不明バージョンは除外する。 */
    @Test
    void warnsOnlyForNonBedrockClientsBelowRecommendedProtocol() {
        org.junit.jupiter.api.Assertions.assertTrue(
            AstralRecordProxyPlugin.isBelowRecommendedVersion(ProtocolVersion.MINECRAFT_1_21_11, false));
        org.junit.jupiter.api.Assertions.assertTrue(
            AstralRecordProxyPlugin.isBelowRecommendedProtocol(AstralRecordProxyPlugin.RECOMMENDED_PROTOCOL_VERSION - 1, false));
        assertFalse(
            AstralRecordProxyPlugin.isBelowRecommendedProtocol(AstralRecordProxyPlugin.RECOMMENDED_PROTOCOL_VERSION, false));
        assertFalse(
            AstralRecordProxyPlugin.isBelowRecommendedProtocol(AstralRecordProxyPlugin.RECOMMENDED_PROTOCOL_VERSION + 1, false));
        assertFalse(AstralRecordProxyPlugin.isBelowRecommendedVersion(ProtocolVersion.MINECRAFT_1_21_11, true));
        assertFalse(AstralRecordProxyPlugin.isBelowRecommendedVersion(ProtocolVersion.UNKNOWN, false));
        assertFalse(AstralRecordProxyPlugin.isBelowRecommendedVersion(null, false));
    }

    /** バージョン警告タイトルはMCバージョン不足と26.3推奨を明示する。 */
    @Test
    void versionWarningTitleStatesInsufficientVersionAndRecommended263() {
        Title warning = AstralRecordProxyPlugin.versionWarningTitle();
        assertEquals("MCバージョンが不足しています",
            PlainTextComponentSerializer.plainText().serialize(warning.title()));
        assertEquals("バージョン 26.3 が推奨されています",
            PlainTextComponentSerializer.plainText().serialize(warning.subtitle()));
    }

    /** ゲームサーバーで一般プレイヤーを外した際、ロビーへ参加可能な一般プレイヤーはロビーへ退避する。 */
    @Test
    void removingGeneralPlayersFromGameServerEvacuatesToLobbyWhenLobbyAllows() throws Exception {
        UUID playerId = UUID.randomUUID();
        CountDownLatch evacuated = new CountDownLatch(1);
        AtomicReference<String> redirectedTarget = new AtomicReference<>();
        AtomicReference<Component> disconnectReason = new AtomicReference<>();
        List<String> messages = java.util.Collections.synchronizedList(new ArrayList<>());

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/network/admissions/" + playerId, exchange -> {
            String query = exchange.getRequestURI().getQuery();
            boolean isLobby = query != null && query.contains("serverId=lobby");
            String body = isLobby
                ? "{\"admitted\":true,\"permission\":0,\"settingsInitialized\":true,\"channelKnown\":true}"
                : "{\"admitted\":false,\"denyReason\":\"role_not_allowed\",\"permission\":0,\"settingsInitialized\":true,\"channelKnown\":true}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream output = exchange.getResponseBody()) {
                output.write(bytes);
            }
        });
        server.start();
        try {
            var lobbyRegistered = registered("lobby");
            var prodConn = namedStub(ServerConnection.class, "getServerInfo",
                ignored -> new ServerInfo("prod", new InetSocketAddress("127.0.0.1", 25574)));
            Player player = accessTestPlayer(playerId, "GeneralUser", prodConn, redirectedTarget, disconnectReason, messages, evacuated);
            ProxyServer proxy = accessTestProxy(List.of(player), lobbyRegistered);
            var plugin = configuredAccessPlugin(proxy, server.getAddress().getPort());

            var channels = new LinkedHashMap<String, ManagedNetworkSettings.Channel>();
            channels.put("lobby", new ManagedNetworkSettings.Channel("lobby", "ロビー", false, null, true, false,
                Set.of("web_admin", "player")));
            channels.put("prod", new ManagedNetworkSettings.Channel("prod", "本番サーバー", true, null, true, false,
                Set.of("web_admin", "game_admin")));
            var updatedSettings = new ManagedNetworkSettings(2, "lobby", 30L, 2L, 10L, Set.of(), channels);

            plugin.enforceCurrentServerAccess(updatedSettings, true);

            org.junit.jupiter.api.Assertions.assertTrue(evacuated.await(5, TimeUnit.SECONDS));
            assertEquals("lobby", redirectedTarget.get());
            assertNull(disconnectReason.get());
            org.junit.jupiter.api.Assertions.assertTrue(messages.stream()
                .anyMatch(msg -> msg.contains("権限により本番サーバーから切断され、ロビーへ移動しました。")));
        } finally {
            server.stop(0);
        }
    }

    /** ゲームサーバーで一般プレイヤーを外しロビーも参加不可の場合、およびロビーから外された場合は切断する。 */
    @Test
    void removingGeneralPlayersDisconnectsWhenLobbyDeniedOrAlreadyInLobby() throws Exception {
        UUID gamePlayerId = UUID.randomUUID();
        UUID lobbyPlayerId = UUID.randomUUID();
        CountDownLatch disconnected = new CountDownLatch(2);
        AtomicReference<Component> gameDisconnect = new AtomicReference<>();
        AtomicReference<Component> lobbyDisconnect = new AtomicReference<>();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/network/admissions/", exchange -> {
            String body = "{\"admitted\":false,\"denyReason\":\"role_not_allowed\",\"permission\":0,\"settingsInitialized\":true,\"channelKnown\":true}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream output = exchange.getResponseBody()) {
                output.write(bytes);
            }
        });
        server.start();
        try {
            var lobbyRegistered = registered("lobby");
            var prodConn = namedStub(ServerConnection.class, "getServerInfo",
                ignored -> new ServerInfo("prod", new InetSocketAddress("127.0.0.1", 25574)));
            var lobbyConn = namedStub(ServerConnection.class, "getServerInfo",
                ignored -> new ServerInfo("lobby", new InetSocketAddress("127.0.0.1", 25566)));
            Player gamePlayer = accessTestPlayer(gamePlayerId, "GameGuest", prodConn, new AtomicReference<>(), gameDisconnect,
                java.util.Collections.synchronizedList(new ArrayList<>()), disconnected);
            Player lobbyPlayer = accessTestPlayer(lobbyPlayerId, "LobbyGuest", lobbyConn, new AtomicReference<>(), lobbyDisconnect,
                java.util.Collections.synchronizedList(new ArrayList<>()), disconnected);
            ProxyServer proxy = accessTestProxy(List.of(gamePlayer, lobbyPlayer), lobbyRegistered);
            var plugin = configuredAccessPlugin(proxy, server.getAddress().getPort());

            var channels = new LinkedHashMap<String, ManagedNetworkSettings.Channel>();
            channels.put("lobby", new ManagedNetworkSettings.Channel("lobby", "ロビー", false, null, true, false,
                Set.of("web_admin")));
            channels.put("prod", new ManagedNetworkSettings.Channel("prod", "本番サーバー", true, null, true, false,
                Set.of("web_admin")));
            var updatedSettings = new ManagedNetworkSettings(3, "lobby", 30L, 2L, 10L, Set.of(), channels);

            plugin.enforceCurrentServerAccess(updatedSettings, true);

            org.junit.jupiter.api.Assertions.assertTrue(disconnected.await(5, TimeUnit.SECONDS));
            assertNotNull(gameDisconnect.get());
            assertNotNull(lobbyDisconnect.get());
            org.junit.jupiter.api.Assertions.assertTrue(PlainTextComponentSerializer.plainText().serialize(gameDisconnect.get())
                .contains("権限によりサーバーから切断されました。"));
            org.junit.jupiter.api.Assertions.assertTrue(PlainTextComponentSerializer.plainText().serialize(lobbyDisconnect.get())
                .contains("権限によりサーバーから切断されました。"));
        } finally {
            server.stop(0);
        }
    }

    private AstralRecordProxyPlugin configuredAccessPlugin(ProxyServer proxy, int port) throws Exception {
        var plugin = new AstralRecordProxyPlugin(proxy, NOPLogger.NOP_LOGGER, dataDirectory);
        ProxyConfig config = new ProxyConfig(
            "http://127.0.0.1:" + port, "test-key", 3000, 500L, 5L, false,
            "mc.astralrecord.com", "proxy", "prod", "");
        var configField = AstralRecordProxyPlugin.class.getDeclaredField("config");
        configField.setAccessible(true);
        configField.set(plugin, config);
        var apiField = AstralRecordProxyPlugin.class.getDeclaredField("api");
        apiField.setAccessible(true);
        apiField.set(plugin, new NetworkApiClient(config));
        return plugin;
    }

    private static ProxyServer accessTestProxy(List<Player> players, RegisteredServer lobbyServer) {
        return (ProxyServer) Proxy.newProxyInstance(
            ProxyServer.class.getClassLoader(),
            new Class<?>[] { ProxyServer.class },
            (ignored, method, args) -> switch (method.getName()) {
                case "getAllPlayers" -> players;
                case "getServer" -> "lobby".equalsIgnoreCase(String.valueOf(args[0]))
                    ? Optional.of(lobbyServer) : Optional.empty();
                default -> throw new AssertionError(method.getName());
            });
    }

    private static Player accessTestPlayer(
        UUID playerId,
        String username,
        ServerConnection currentServer,
        AtomicReference<String> redirectedTarget,
        AtomicReference<Component> disconnectReason,
        List<String> messages,
        CountDownLatch completionLatch
    ) {
        return (Player) Proxy.newProxyInstance(
            Player.class.getClassLoader(),
            new Class<?>[] { Player.class },
            (ignored, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> playerId;
                case "getUsername" -> username;
                case "isActive" -> true;
                case "getCurrentServer" -> Optional.of(currentServer);
                case "disconnect" -> {
                    disconnectReason.set((Component) args[0]);
                    completionLatch.countDown();
                    yield null;
                }
                case "sendMessage" -> {
                    if (args != null && args.length > 0 && args[0] instanceof Component component) {
                        messages.add(PlainTextComponentSerializer.plainText().serialize(component));
                        completionLatch.countDown();
                    }
                    yield null;
                }
                case "createConnectionRequest" -> {
                    RegisteredServer target = (RegisteredServer) args[0];
                    redirectedTarget.set(target.getServerInfo().getName());
                    ConnectionRequestBuilder.Result result = stub(ConnectionRequestBuilder.Result.class,
                        name -> "isSuccessful".equals(name) ? true : null);
                    yield stub(ConnectionRequestBuilder.class, name -> switch (name) {
                        case "connect" -> CompletableFuture.completedFuture(result);
                        default -> throw new AssertionError(name);
                    });
                }
                default -> throw new AssertionError(method.getName());
            });
    }

    private ProxyConfig loadConfig(String content) throws Exception {
        Files.writeString(dataDirectory.resolve("config.yml"), content, StandardCharsets.UTF_8);
        return ProxyConfig.load(dataDirectory);
    }

    private static <T> T unusedStub(Class<T> type) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
            (proxy, method, args) -> {
                throw new AssertionError(method);
            }));
    }

    private Component findText(Component component, String text) {
        if (component instanceof TextComponent textComponent && text.equals(textComponent.content())) return component;
        for (Component child : component.children()) {
            Component found = findText(child, text);
            if (found != null) return found;
        }
        return null;
    }
}
