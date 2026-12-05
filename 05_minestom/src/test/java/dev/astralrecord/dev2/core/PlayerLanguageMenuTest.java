package dev.astralrecord.dev2.core;

import static dev.astralrecord.dev2.feature.playersetting.PlayerSettingKey.LANGUAGE;
import static org.junit.Assert.*;

import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class PlayerLanguageMenuTest {
    @Rule public final TemporaryFolder directory = new TemporaryFolder();

    private final PlayerSessions sessions = new PlayerSessions();
    private final StorageTransportFixture fixture = new StorageTransportFixture();
    private final List<Component> chat = new ArrayList<>();
    private AstralApi api;
    private Player player;
    private PlayerSessions.Session session;
    private PlayerMenus menus;

    @After
    public void cleanup() {
        sessions.shutdown(p -> sessions.finish(session, () -> session.closeLease(api)));
        if (api != null) api.stopCharacterRuntime();
    }

    @Test
    public void unavailableEnglishDoesNotChangeAnExistingSelection() throws Exception {
        setup(null);
        fixture.updateSettingOutsideSession("LANGUAGE", "{\"value\":\"en\"}");
        session.settings = api.loadPlayerSettings(player.getUuid());
        session.language = "en";
        assertFalse(api.englishAvailable());
        menus.showLanguageMenu(player);
        var window = player.getOpenInventory();
        var button = window.getItemStack(6);
        assertEquals(Material.BARRIER, button.material());
        var plain = PlainTextComponentSerializer.plainText();
        assertEquals("English（準備中）", plain.serialize(button.get(DataComponents.CUSTOM_NAME)));
        assertEquals(List.of("英語表示は準備中です"), button.get(DataComponents.LORE).stream().map(plain::serialize).toList());
        clickEnglish();
        assertSame(window, player.getOpenInventory());
        var unavailable = Component.text("英語表示は準備中です。英語の辞書が用意できるまで日本語で表示します。");
        assertEquals(List.of(unavailable), chat);

        GameCommands.registerSettings(menus);
        MinecraftServer.getCommandManager().execute(player, "setting language en");
        assertEquals(List.of(unavailable, unavailable), chat);
        assertFalse(menus.settings.canSuggest(player, LANGUAGE));
        menus.settings.change(player, "LANGUAGE", "ja");
        assertTrue(PlainTextComponentSerializer.plainText().serialize(chat.getLast()).contains("設定値が不正です"));
        awaitQueue();
        assertEquals("en", session.language);
        assertEquals("en", session.settings.explicit(LANGUAGE));
        assertNull(api.savedPlayerLanguage(player.getUuid()));
        assertEquals(0, fixture.postCount());
    }

    @Test
    public void availableEnglishIsAppliedAndSavedEvenBeforeACharacterIsProjected() throws Exception {
        setup("""
                {"option_en":"English","language_en":"English selected."}
                """);
        api.startCharacterRuntime();
        session.settings = api.loadPlayerSettings(player.getUuid());
        assertTrue(api.englishAvailable());
        assertNull(session.character);
        menus.showLanguageMenu(player);
        assertEquals(Material.BOOK, player.getOpenInventory().getItemStack(6).material());
        clickEnglish();
        assertEquals("en", session.language);
        assertEquals(List.of(Component.text("English selected.")), chat);
        assertNull(player.getOpenInventory());

        awaitQueue();
        assertEquals("en", api.savedPlayerLanguage(player.getUuid()));
        assertEquals("en", api.loadPlayerSettings(player.getUuid()).explicit(LANGUAGE));
        assertEquals(1, fixture.commitCount());
    }

    @Test
    public void choiceMadeBeforeLoadingWinsOverSharedLanguage() throws Exception {
        setup("{}");
        api.startCharacterRuntime();
        fixture.updateSettingOutsideSession("LANGUAGE", "{\"value\":\"en\"}");
        assertFalse(api.englishAvailable());
        menus.changeLanguage(player, "ja");
        awaitQueue();
        assertEquals("ja", api.savedPlayerLanguage(player.getUuid()));
        assertEquals("ja", session.pendingLanguage);
        assertEquals(0, fixture.postCount());

        PlayerSettingActions.loadSettings(player, session, api, sessions);
        MinecraftServer.getSchedulerManager().processTick();
        awaitQueue();
        assertNull(session.pendingLanguage);
        assertEquals("ja", session.language);
        assertEquals("ja", api.loadPlayerSettings(player.getUuid()).explicit(LANGUAGE));
        assertEquals(1, fixture.commitCount());
    }

    @Test
    public void departureFlushSavesTheChoiceBeforeTheLoadCallbackCanRun() throws Exception {
        setup(null);
        api.startCharacterRuntime();
        fixture.updateSettingOutsideSession("LANGUAGE", "{\"value\":\"en\"}");
        menus.changeLanguage(player, "ja");
        PlayerSettingActions.loadSettings(player, session, api, sessions);
        assertEquals("ja", session.pendingLanguage);
        assertEquals("en", session.settings.explicit(LANGUAGE));
        flushOnDeparture();
        assertNull(session.pendingLanguage);
        assertEquals("ja", api.loadPlayerSettings(player.getUuid()).explicit(LANGUAGE));
        assertEquals(1, fixture.commitCount());
    }

    @Test
    public void departureFlushMigratesAnExistingFileBeforeTheLoadCallbackCanRun() throws Exception {
        setup(null);
        api.startCharacterRuntime();
        api.savePlayerLanguageCache(player.getUuid(), "en");
        PlayerSettingActions.loadSettings(player, session, api, sessions);
        assertNull(session.pendingLanguage);
        assertNull(session.settings.explicit(LANGUAGE));
        flushOnDeparture();
        assertEquals("en", api.loadPlayerSettings(player.getUuid()).explicit(LANGUAGE));
        assertEquals(1, fixture.commitCount());
    }

    private void setup(String english) throws Exception {
        MinecraftServer.init();
        var root = directory.getRoot().toPath();
        if (english != null) {
            var lang = Files.createDirectories(root.resolve("config/lang"));
            Files.writeString(lang.resolve("en.json"), english);
        }
        api = fixture.connect(root);
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        player = new Player(connection, new GameProfile(fixture.playerId(), "LanguageTest")) {
            @Override public void sendMessage(Component message) { chat.add(message); }
        };
        connection.setPlayer(player);
        session = sessions.begin(player);
        menus = new PlayerMenus(api, sessions, null, null);
        menus.settings = new PlayerSettingActions(api, sessions, null, p -> false);
    }

    private void clickEnglish() {
        var event = new InventoryPreClickEvent(player.getOpenInventory(), player, new Click.Left(6));
        ActionMenu.click(event);
        assertTrue(event.isCancelled());
    }

    private void awaitQueue() throws Exception {
        sessions.finish(session, () -> {}).get(5, TimeUnit.SECONDS);
    }

    private void flushOnDeparture() throws Exception {
        session.transferring = true;
        assertSame(session, sessions.remove(player));
        sessions.finish(session, () -> {
            try {
                session.flushSettings(api);
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }).get(5, TimeUnit.SECONDS);
    }
}
