package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.inventory.gui.InventoryMenus;
import dev.astralrecord.dev2.feature.skill.input.ActionRing;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.kyori.adventure.resource.ResourcePackStatus;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.event.player.PlayerResourcePackStatusEvent;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.common.ResourcePackPushPacket;
import net.minestom.server.network.packet.server.play.CloseWindowPacket;
import net.minestom.server.network.packet.server.play.OpenWindowPacket;
import net.minestom.server.network.packet.server.play.SystemChatPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class FrontendParityTest {
    @Rule public final TemporaryFolder root = new TemporaryFolder();
    private final PlayerSessions sessions = new PlayerSessions();
    private AstralApi api;

    @Before
    public void setup() throws Exception {
        MinecraftServer.init();
        api = new StorageTransportFixture().connect(root.getRoot().toPath(),
                Files.readString(Path.of("config/lang/ja.json")));
    }

    @After
    public void cleanup() {
        sessions.shutdown(player -> CompletableFuture.completedFuture(null));
    }

    private record Client(Player player, List<SendablePacket> packets) {}

    private Client client(boolean bedrock) {
        return client(bedrock ? new UUID(0, 793) : UUID.randomUUID(), bedrock);
    }

    private Client client(UUID id, boolean bedrock) {
        var packets = new ArrayList<SendablePacket>();
        var conn = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                packets.add(packet);
            }
            @Override public SocketAddress getRemoteAddress() {
                return new InetSocketAddress("127.0.0.1", 0);
            }
        };
        var player = new Player(conn, new GameProfile(
                id, bedrock ? ".UiFixture" : "UiFixture"));
        sessions.begin(player);
        return new Client(player, packets);
    }

    private static void click(Player player, int slot) {
        var event = new InventoryPreClickEvent(player.getOpenInventory(), player, new Click.Left(slot));
        ActionMenu.click(event);
        assertTrue(event.isCancelled());
    }

    @Test
    public void languageMenuReturnsToExactOriginInSameBedrockWindow() {
        var client = client(true);
        var player = client.player();
        var origin = new ActionMenu(InventoryType.CHEST_6_ROW, Component.text("直前の画面"));
        var window = BedrockInventoryBridge.open(player, origin);
        client.packets().clear();
        new PlayerMenus(api, sessions, null, null).showLanguageMenu(player);
        assertSame(window, player.getOpenInventory());
        assertNotSame(origin, BedrockInventoryBridge.page(window));
        click(player, 4);
        assertSame(window, player.getOpenInventory());
        assertSame(origin, BedrockInventoryBridge.page(window));
        assertFalse(client.packets().stream().anyMatch(packet ->
                packet instanceof OpenWindowPacket || packet instanceof CloseWindowPacket));
    }

    @Test
    public void languageDoesNotReopenAnOriginWhoseVisitEndedOnReplacement() {
        var player = client(true).player();
        var origin = new ActionMenu(InventoryType.CHEST_6_ROW, Component.text("終了済みの保管画面"));
        var ended = new java.util.concurrent.atomic.AtomicBoolean();
        BedrockInventoryBridge.onReplace(origin, () -> ended.set(true));
        BedrockInventoryBridge.open(player, origin);
        new PlayerMenus(api, sessions, null, null).showLanguageMenu(player);
        assertTrue(ended.get());
        click(player, 4);
        assertNull(player.getOpenInventory());
    }

    @Test
    public void languageMenuCannotRestoreAPageFromThePreviousCharacterGeneration() {
        var client = client(true);
        var player = client.player();
        var origin = new ActionMenu(InventoryType.CHEST_6_ROW, Component.text("再読込前の画面"));
        BedrockInventoryBridge.open(player, origin);
        new PlayerMenus(api, sessions, null, null).showLanguageMenu(player);
        sessions.get(player).characterGeneration++;
        click(player, 4);
        assertNull(player.getOpenInventory());
    }

    @Test
    public void languageCommandBackClosesWhenThereIsNoPreviousWindow() {
        var player = client(false).player();
        new PlayerMenus(api, sessions, null, null).showLanguageMenu(player);
        assertEquals(9, player.getOpenInventory().getSize());
        click(player, 4);
        assertNull(player.getOpenInventory());
    }

    @Test
    public void javaRingPanelCanBeUsedWithoutTheLabelVersion() {
        String sha1 = "1".repeat(40);
        var published = new JsonObject();
        published.addProperty("sha1", sha1);
        published.addProperty("actionRingPanel", ActionRing.javaHudRevision());
        var panelOnly = ServerResourcePack.features(sha1, published);
        assertTrue(panelOnly.actionRing());
        assertFalse(panelOnly.actionRingLabel());

        published.addProperty("actionRingLabel", "1");
        var withLabel = ServerResourcePack.features(sha1, published);
        assertTrue(withLabel.actionRing());
        assertTrue(withLabel.actionRingLabel());
        assertEquals(ServerResourcePack.Features.NONE, ServerResourcePack.features("2".repeat(40), published));

        published.addProperty("actionRingPanel", "incompatible");
        var wrongPanel = ServerResourcePack.features(sha1, published);
        assertFalse(wrongPanel.actionRing());
        assertFalse(wrongPanel.actionRingLabel());
    }

    @Test
    public void javaPackWaitsForFinalStatusAndNeverPushesToBedrock() throws Exception {
        var inventories = new InventoryMenus(Path.of("."),
                (who, old, shown, op, selection, reply) -> fail("パック応答で所持品を取得しない"),
                (who, slot) -> true, who -> false, (who, role) -> {});
        var pack = new ServerResourcePack(JsonParser.parseString("""
                {"url":"https://example.invalid/fixture.zip","sha1":"0000000000000000000000000000000000000000","force":false}
                """).getAsJsonObject());
        var bedrock = client(true);
        var bedrockSession = sessions.get(bedrock.player());
        pack.offer(bedrock.player(), bedrockSession);
        assertFalse(bedrockSession.waitingForPack.get());
        assertTrue(bedrock.packets().stream().noneMatch(ResourcePackPushPacket.class::isInstance));

        var java = client(false);
        var player = java.player();
        var session = sessions.get(player);
        pack.offer(player, session);
        var offer = java.packets().stream().filter(ResourcePackPushPacket.class::isInstance)
                .map(ResourcePackPushPacket.class::cast).findFirst().orElseThrow();
        assertEquals("https://example.invalid/fixture.zip", offer.url());
        assertTrue(session.waitingForPack.get());
        pack.handle(new PlayerResourcePackStatusEvent(player, UUID.randomUUID(), ResourcePackStatus.SUCCESSFULLY_LOADED),
                sessions, inventories, api);
        pack.handle(new PlayerResourcePackStatusEvent(player, offer.id(), ResourcePackStatus.ACCEPTED),
                sessions, inventories, api);
        assertTrue(session.waitingForPack.get());
        assertFalse(session.guiPackReady);
        pack.handle(new PlayerResourcePackStatusEvent(player, offer.id(), ResourcePackStatus.SUCCESSFULLY_LOADED),
                sessions, inventories, api);
        assertFalse(session.waitingForPack.get());
        assertTrue(session.guiPackReady);

        for (var rejected : List.of(ResourcePackStatus.DECLINED, ResourcePackStatus.FAILED_DOWNLOAD)) {
            var retry = client(false);
            var retrySession = sessions.get(retry.player());
            pack.offer(retry.player(), retrySession);
            pack.handle(new PlayerResourcePackStatusEvent(retry.player(), offeredTo(retry).id(), rejected),
                    sessions, inventories, api);
            assertFalse(retrySession.waitingForPack.get());
            assertFalse(retrySession.guiPackReady);
        }
    }
    @Test
    public void optionalJavaPackOutcomesRemainUsableWithAnOlderCatalog() throws Exception {
        var staleRoot = root.newFolder("older-language-catalog").toPath();
        var staleApi = new StorageTransportFixture().connect(staleRoot, "{}");
        var inventories = new InventoryMenus(Path.of("."),
                (who, old, shown, op, selection, reply) -> fail("パック応答で所持品を取得しない"),
                (who, slot) -> true, who -> false, (who, role) -> {});
        var pack = new ServerResourcePack(JsonParser.parseString("""
                {"url":"https://example.invalid/fixture.zip","sha1":"0000000000000000000000000000000000000000"}
                """).getAsJsonObject());

        for (var status : List.of(ResourcePackStatus.SUCCESSFULLY_LOADED, ResourcePackStatus.DECLINED,
                ResourcePackStatus.FAILED_DOWNLOAD)) {
            var client = client(false);
            var player = client.player();
            var session = sessions.get(player);
            pack.offer(player, session);
            var previous = System.err;
            var captured = new java.io.ByteArrayOutputStream();
            try (var output = new java.io.PrintStream(captured, true, java.nio.charset.StandardCharsets.UTF_8)) {
                System.setErr(output);
                pack.handle(new PlayerResourcePackStatusEvent(player, offeredTo(client).id(), status),
                        sessions, inventories, staleApi);
            } finally {
                System.setErr(previous);
            }
            assertFalse(session.waitingForPack.get());
            assertEquals(status == ResourcePackStatus.SUCCESSFULLY_LOADED, ServerResourcePack.isApplied(player));
            var stderr = captured.toString(java.nio.charset.StandardCharsets.UTF_8);
            if (status == ResourcePackStatus.FAILED_DOWNLOAD) assertTrue(stderr, stderr.contains("FAILED_DOWNLOAD"));
            else assertEquals("", stderr);
            var expected = switch (status) {
                case SUCCESSFULLY_LOADED -> "リソースパックを適用しました。";
                case DECLINED -> "リソースパックの適用を辞退しました。";
                default -> "リソースパックを適用できませんでした。";
            };
            assertEquals(List.of(Component.text(expected)), client.packets().stream()
                    .filter(SystemChatPacket.class::isInstance).map(SystemChatPacket.class::cast)
                    .map(SystemChatPacket::message).toList());
        }
    }

    @Test
    public void challengeCountdownUsesItsAppliedPackEvenWithChestThemeDisabled() throws Exception {
        var pack = new ServerResourcePack(JsonParser.parseString("""
                {"url":"https://example.invalid/fixture.zip","sha1":"0000000000000000000000000000000000000000",
                "gui_theme":false}
                """).getAsJsonObject());
        var inventories = new InventoryMenus(Path.of("."),
                (who, old, shown, op, selection, reply) -> fail("パック応答で所持品を取得しない"),
                (who, slot) -> true, who -> false, (who, role) -> {});
        var java = client(false);
        var player = java.player();
        var session = sessions.get(player);
        pack.offer(player, session);
        var offered = offeredTo(java).id();
        assertEquals(List.of("minecraft:block.note_block.hat"), countdownSounds(java, true));

        pack.handle(new PlayerResourcePackStatusEvent(player, offered,
                ResourcePackStatus.SUCCESSFULLY_LOADED), sessions, inventories, api);
        assertTrue(ServerResourcePack.isApplied(player));
        assertFalse(session.guiPackReady);
        assertEquals(List.of("astralrecord:challenge.countdown.three"), countdownSounds(java, true));
        var title = java.packets().stream()
                .filter(net.minestom.server.network.packet.server.play.SetTitleTextPacket.class::isInstance)
                .map(net.minestom.server.network.packet.server.play.SetTitleTextPacket.class::cast)
                .findFirst().orElseThrow();
        assertEquals(net.kyori.adventure.key.Key.key("astralrecord:challenge_countdown"), title.title().font());
        assertEquals(List.of("minecraft:block.note_block.hat"), countdownSounds(java, false));

        var bedrock = client(true);
        pack.markApplied(bedrock.player(), true);
        assertEquals(List.of("minecraft:block.note_block.hat"), countdownSounds(bedrock, true));
    }

    @Test
    public void bedrockCountdownUsesTheExistingProxyMarkerOnlyForTheCurrentApprovedSession() throws Exception {
        var bedrock = client(true);
        var player = bedrock.player();
        var wire = player.getPlayerConnection();
        wire.setClientState(net.minestom.server.network.ConnectionState.PLAY);
        wire.setServerState(net.minestom.server.network.ConnectionState.PLAY);
        assertFalse(ChallengeBedrockReadiness.safeRoute(false, new net.minestom.server.Auth.Velocity("fixture")));
        assertTrue(ChallengeBedrockReadiness.safeRoute(true, new net.minestom.server.Auth.Velocity("fixture")));
        var current = new java.util.concurrent.atomic.AtomicReference<>(player);
        var readiness = new ChallengeBedrockReadiness(p -> p == current.get(), true, true);
        var payload = new java.io.ByteArrayOutputStream();
        try (var marker = new java.io.DataOutputStream(payload)) {
            marker.writeUTF("challenge_countdown_v1_ready");
        }
        String channel = "astralrecord:network";
        assertEquals(List.of("minecraft:block.note_block.hat"), countdownSounds(bedrock, false, readiness::ready));
        assertFalse(readiness.accept(player, channel, java.util.Arrays.copyOf(payload.toByteArray(), payload.size() + 1)));
        assertTrue(readiness.accept(player, channel, payload.toByteArray()));
        assertEquals(List.of("astralrecord:challenge.countdown.three"), countdownSounds(bedrock, false, readiness::ready));
        var title = bedrock.packets().stream()
                .filter(net.minestom.server.network.packet.server.play.SetTitleTextPacket.class::isInstance)
                .map(net.minestom.server.network.packet.server.play.SetTitleTextPacket.class::cast)
                .findFirst().orElseThrow();
        assertEquals(Component.text("arcd1:d:3"), title.title());
        assertEquals(Component.text("arcd1:b:0"),
                ChallengeCountdownView.title("モルグラス", true, 0, ChallengeCountdownView.Style.BEDROCK).title());
        var javaPlayer = client(false).player();
        var javaWire = javaPlayer.getPlayerConnection();
        javaWire.setClientState(net.minestom.server.network.ConnectionState.PLAY);
        javaWire.setServerState(net.minestom.server.network.ConnectionState.PLAY);
        current.set(javaPlayer);
        assertFalse(readiness.accept(javaPlayer, channel, payload.toByteArray()));
        current.set(null);
        assertFalse(readiness.ready(player));
        assertEquals(List.of("minecraft:block.note_block.hat"), countdownSounds(bedrock, false, readiness::ready));
        current.set(player);
        readiness.clear(player);
        assertFalse(readiness.ready(player));
    }

    @Test
    public void dungeonClearSoundUsesOnlyItsOwnPackCapabilityAndKeepsThePaperFallback() throws Exception {
        String vanilla = "minecraft:ui.toast.challenge_complete";
        String custom = "astralrecord:dungeon.clear";
        String hash = "0".repeat(40);
        var manifest = JsonParser.parseString("""
                {"sha1":"%s","challengeCountdown":"1","dungeonClearSound":"1"}
                """.formatted(hash)).getAsJsonObject();
        assertTrue(ServerResourcePack.features(hash, manifest).dungeonClearSound());
        assertFalse(ServerResourcePack.features("1".repeat(40), manifest).dungeonClearSound());
        manifest.addProperty("dungeonClearSound", 1);
        assertFalse(ServerResourcePack.features(hash, manifest).dungeonClearSound());

        var pack = new ServerResourcePack(JsonParser.parseString("""
                {"url":"https://example.invalid/fixture.zip","sha1":"%s"}
                """.formatted(hash)).getAsJsonObject());
        var java = client(false);
        assertEquals(vanilla, dungeonClearSound(java, true, p -> false));
        pack.markApplied(java.player(), true);
        assertEquals(custom, dungeonClearSound(java, true, p -> false));
        assertEquals(vanilla, dungeonClearSound(java, false, p -> false));

        var bedrock = client(true);
        var player = bedrock.player();
        player.getPlayerConnection().setServerState(net.minestom.server.network.ConnectionState.PLAY);
        player.getPlayerConnection().setClientState(net.minestom.server.network.ConnectionState.PLAY);
        var readiness = new ChallengeBedrockReadiness(p -> p == player, true, true);
        String channel = "astralrecord:network";
        var bytes = new java.io.ByteArrayOutputStream();
        try (var marker = new java.io.DataOutputStream(bytes)) {
            marker.writeUTF("challenge_countdown_v1_ready");
            assertTrue(readiness.accept(player, channel, bytes.toByteArray()));
            assertEquals(vanilla, dungeonClearSound(bedrock, true, readiness::dungeonClearReady));
            bytes.reset();
            marker.writeUTF("dungeon_clear_sound_v1_ready");
            assertFalse(new ChallengeBedrockReadiness(p -> p == player, true, false)
                    .accept(player, channel, bytes.toByteArray()));
            assertTrue(readiness.accept(player, channel, bytes.toByteArray()));
            assertEquals(custom, dungeonClearSound(bedrock, false, readiness::dungeonClearReady));
        }
        readiness.clear(player);
        assertEquals(vanilla, dungeonClearSound(bedrock, true, readiness::dungeonClearReady));
    }

    @Test public void campfireSoundRequiresItsMarkerAndTheExactAppliedJavaPack() throws Exception {
        String hash = "a".repeat(40);
        var manifest = JsonParser.parseString("""
                {"sha1":"%s","campfireRecovery":"1"}
                """.formatted(hash)).getAsJsonObject();
        var pack = new ServerResourcePack(JsonParser.parseString("""
                {"url":"https://example.invalid/fixture.zip","sha1":"%s"}
                """.formatted(hash)).getAsJsonObject());
        var java = client(false).player();
        var features = ServerResourcePack.features(hash, manifest);
        assertFalse(ServerResourcePack.javaCampfireRecoveryReady(java, features));
        pack.markApplied(java, true);
        assertTrue(ServerResourcePack.javaCampfireRecoveryReady(java, features));
        var bedrock = client(true).player();
        pack.markApplied(bedrock, true);
        assertFalse(ServerResourcePack.javaCampfireRecoveryReady(bedrock, features));
        assertFalse(ServerResourcePack.javaCampfireRecoveryReady(java,
                ServerResourcePack.features("b".repeat(40), manifest)));
        manifest.addProperty("campfireRecovery", 1);
        assertFalse(ServerResourcePack.javaCampfireRecoveryReady(java, ServerResourcePack.features(hash, manifest)));
        pack.markApplied(java, false);
        assertFalse(ServerResourcePack.javaCampfireRecoveryReady(java, features));
    }

    private String dungeonClearSound(Client client, boolean javaPack, java.util.function.Predicate<Player> bedrockPack) {
        client.packets().clear();
        ChallengeActions.playDungeonClear(client.player(), javaPack, bedrockPack);
        var sounds = client.packets().stream().filter(net.minestom.server.network.packet.server.play.SoundEffectPacket.class::isInstance)
                .map(net.minestom.server.network.packet.server.play.SoundEffectPacket.class::cast).toList();
        assertEquals(1, sounds.size());
        assertEquals(.9f, sounds.getFirst().volume(), 0);
        assertEquals(1f, sounds.getFirst().pitch(), 0);
        return sounds.getFirst().soundEvent().key().asString();
    }

    private List<String> countdownSounds(Client client, boolean supported) {
        return countdownSounds(client, supported, p -> false);
    }

    private List<String> countdownSounds(Client client, boolean supported,
                                          java.util.function.Predicate<Player> bedrockPack) {
        client.packets().clear();
        ChallengeActions.showCountdown(client.player(), sessions.get(client.player()), supported, bedrockPack, "ノクス", false, 3);
        return client.packets().stream().filter(net.minestom.server.network.packet.server.play.SoundEffectPacket.class::isInstance)
                .map(net.minestom.server.network.packet.server.play.SoundEffectPacket.class::cast)
                .map(packet -> packet.soundEvent().key().asString()).toList();
    }

    @Test
    public void requiredJavaPackDoesNotGateBedrock() throws Exception {
        var pack = new ServerResourcePack(JsonParser.parseString("""
                {"url":"https://example.invalid/fixture.zip","sha1":"0000000000000000000000000000000000000000",
                 "force":true}
                """).getAsJsonObject());
        var bedrock = client(true);
        var session = sessions.get(bedrock.player());
        pack.configure(bedrock.player(), api);
        pack.offer(bedrock.player(), session);
        assertNull(session.packRequestId);
        assertFalse(session.waitingForPack.get());
        assertTrue(bedrock.packets().stream().noneMatch(ResourcePackPushPacket.class::isInstance));
    }

    @Test
    public void javaPackWithoutGuiThemeKeepsVanillaMenusAfterSuccessfulLoad() throws Exception {
        var inventories = new InventoryMenus(Path.of("."),
                (who, old, shown, op, selection, reply) -> fail("不要なロード"),
                (who, slot) -> true, who -> false, (who, role) -> {});
        var distribution = new ServerResourcePack(JsonParser.parseString("""
                {"url":"https://example.invalid/fixture.zip","sha1":"0000000000000000000000000000000000000000",
                 "force":false,"gui_theme":false,"gameplay_sounds":true}
                """).getAsJsonObject());
        var java = client(false);
        var session = sessions.get(java.player());
        distribution.offer(java.player(), session);
        distribution.handle(new PlayerResourcePackStatusEvent(java.player(), offeredTo(java).id(),
                ResourcePackStatus.SUCCESSFULLY_LOADED), sessions, inventories, api);
        assertFalse(session.waitingForPack.get());
        assertFalse(session.guiPackReady);
    }

    @Test
    public void javaReconnectDoesNotTreatThePreviousPackReplyAsThisSessionsResult() throws Exception {
        var inventories = new InventoryMenus(Path.of("."),
                (who, old, shown, op, selection, reply) -> fail("不要なロード"),
                (who, slot) -> true, who -> false, (who, role) -> {});
        var distribution = new ServerResourcePack(JsonParser.parseString("""
                {"url":"https://example.invalid/fixture.zip","sha1":"0000000000000000000000000000000000000000","force":false}
                """).getAsJsonObject());
        UUID account = UUID.randomUUID();
        var first = client(account, false);
        var second = client(account, false);
        var oldSession = sessions.get(first.player());
        var newSession = sessions.get(second.player());
        distribution.offer(first.player(), oldSession);
        sessions.remove(first.player());
        distribution.offer(second.player(), newSession);

        var previousPack = offeredTo(first);
        var currentPack = offeredTo(second);
        distribution.handle(new PlayerResourcePackStatusEvent(second.player(), previousPack.id(),
                ResourcePackStatus.SUCCESSFULLY_LOADED), sessions, inventories, api);
        assertTrue("過去の接続の応答で現在の待機を解除しない", newSession.waitingForPack.get());
        assertFalse(newSession.guiPackReady);
        assertNotEquals(previousPack.id(), currentPack.id());
        assertEquals(previousPack.hash(), currentPack.hash());
        distribution.handle(new PlayerResourcePackStatusEvent(second.player(), currentPack.id(),
                ResourcePackStatus.SUCCESSFULLY_LOADED), sessions, inventories, api);
        assertTrue(newSession.guiPackReady);
    }

    private static ResourcePackPushPacket offeredTo(Client client) {
        return client.packets().stream().filter(ResourcePackPushPacket.class::isInstance)
                .map(ResourcePackPushPacket.class::cast).findFirst().orElseThrow();
    }

}
