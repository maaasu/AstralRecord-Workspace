package dev.astralrecord.dev2.core;

import static dev.astralrecord.dev2.feature.playersetting.PlayerSettingKey.LANGUAGE;
import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.login.LoginPresentation;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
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

    @Test
    public void changesStillSaveWhenTheConfirmationIsMissingFromAnOlderDictionary() throws Exception {
        setup(null, "P_5321");
        api.startCharacterRuntime();
        session.character = api.loadCharacter(player.getUuid(), StorageTransportFixture.masterData().refresh()).state();
        session.settings = api.loadPlayerSettings(player.getUuid());
        var setting = dev.astralrecord.dev2.feature.playersetting.PlayerSettingKey.GUIDE_REMINDER;
        menus.settings.save(player, session, java.util.Map.of(setting, "OFF"), true).get(5, TimeUnit.SECONDS);
        assertEquals("OFF", api.loadPlayerSettings(player.getUuid()).explicit(setting));
        assertEquals(1, fixture.commitCount());
        assertTrue(chat.stream().map(PlainTextComponentSerializer.plainText()::serialize)
                .anyMatch(text -> text.startsWith("[AstralRecord] ") && text.contains("OFF")));
    }

    private void setup(String english) throws Exception { setup(english, null); }

    private void setup(String english, String omitJapaneseKey) throws Exception {
        MinecraftServer.init();
        var root = directory.getRoot().toPath();
        if (english != null) {
            var lang = Files.createDirectories(root.resolve("config/lang"));
            Files.writeString(lang.resolve("en.json"), english);
        }
        if (omitJapaneseKey == null) {
            api = fixture.connect(root);
        } else {
            var catalog = com.google.gson.JsonParser.parseString(Files.readString(Path.of("config/lang/ja.json"))).getAsJsonObject();
            catalog.remove(omitJapaneseKey);
            api = fixture.connect(root, catalog.toString());
        }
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

    @Test
    public void loginReadyUsesLanguageSelectedAfterBegin() throws Exception {
        setup(null);
        var root = directory.getRoot().toPath();
        var lang = root.resolve("config/lang");
        Files.copy(Path.of("config/lang/login-ja.json"), lang.resolve("login-ja.json"));
        Files.writeString(lang.resolve("login-en.json"), """
                {"prefix":"[EN]","loaded":"Loaded","terms":"Read terms","same_ip":"Same IP",
                 "joined":"Joined {0}","channel":"Channel {0} "}
                """);
        var login = new LoginPresentation(root);
        var attempt = login.begin(player, () -> session.language);
        var plain = PlainTextComponentSerializer.plainText();
        assertTrue(plain.serialize(chat.getFirst()).contains("ロード中"));
        chat.clear();

        session.language = "en";
        var character = api.loadCharacter(player.getUuid(), StorageTransportFixture.masterData().refresh()).state();
        var announcements = new ArrayList<Component>();
        login.ready(attempt, character, character.slotIndex(), true, announcements::add);
        assertTrue(plain.serialize(announcements.getFirst()).startsWith("Joined Channel Dev2"));
        assertEquals(List.of("[EN] Loaded", "[EN] Read terms", "[EN] Same IP"),
                chat.stream().map(plain::serialize).toList());
    }

    @Test
    public void settingsLanguageButtonShowsUnavailableOnlyWhenSwitchingToMissingEnglish() throws Exception {
        setup(null);
        menus.showSettings(player, false);
        assertEquals("英語表示は準備中です", settingsLanguageHint());
        session.language = "en";
        PlayerSettingMenu.refresh(player);
        assertEquals("クリックで切り替え", settingsLanguageHint());
    }

    @Test
    public void settingsLanguageButtonOffersSwitchWhenEnglishIsAvailable() throws Exception {
        setup("""
                {"option_en":"English"}
                """);
        menus.showSettings(player, false);
        assertEquals("クリックで切り替え", settingsLanguageHint());
    }

    private String settingsLanguageHint() {
        var lore = player.getOpenInventory().getItemStack(33).get(DataComponents.LORE);
        return PlainTextComponentSerializer.plainText().serialize(lore.get(1));
    }

    private void clickEnglish() {
        var event = new InventoryPreClickEvent(player.getOpenInventory(), player, new Click.Left(6));
        ActionMenu.click(event);
        assertTrue(event.isCancelled());
    }

    @Test
    public void offlineChoiceSurvivesDepartureAndOverridesSharedOnNextConnection() throws Exception {
        setup(null);
        api.startCharacterRuntime();
        var profiles = profiles();
        fixture.updateSettingOutsideSession("LANGUAGE", "{\"value\":\"en\"}");
        fixture.settingsUnavailable(true);
        menus.changeLanguage(player, "ja");
        flushOnDeparture();
        assertTrue(api.savedLanguagePreference(player.getUuid()).pending());

        fixture.settingsUnavailable(false);
        session = sessions.begin(player);
        profiles.begin(player, session);
        assertEquals("ja", session.pendingLanguage);
        PlayerSettingActions.loadSettings(player, session, api, sessions);
        MinecraftServer.getSchedulerManager().processTick();
        awaitQueue();
        assertEquals("ja", api.loadPlayerSettings(player.getUuid()).explicit(LANGUAGE));
        assertFalse(api.savedLanguagePreference(player.getUuid()).pending());
        assertEquals(1, fixture.commitCount());
    }

    @Test
    public void departureCanFetchSettingsAndConfirmPreviouslyOfflineChoice() throws Exception {
        setup(null);
        api.startCharacterRuntime();
        fixture.updateSettingOutsideSession("LANGUAGE", "{\"value\":\"en\"}");
        fixture.settingsUnavailable(true);
        menus.changeLanguage(player, "ja");
        awaitQueue();
        assertNull(session.settings);
        assertTrue(api.savedLanguagePreference(player.getUuid()).pending());
        fixture.settingsUnavailable(false);
        flushOnDeparture();
        assertEquals("ja", api.loadPlayerSettings(player.getUuid()).explicit(LANGUAGE));
        assertFalse(api.savedLanguagePreference(player.getUuid()).pending());
    }

    @Test
    public void profileLoadsLanguageWithoutCharacterAndDefersChoiceUntilSelection() throws Exception {
        setup(null);
        api.startCharacterRuntime();
        fixture.clearSelection();
        fixture.updateSettingOutsideSession("LANGUAGE", "{\"value\":\"en\"}");
        var profiles = profiles();
        profiles.begin(player, session);
        profiles.load(player, session, true);
        awaitQueue();
        MinecraftServer.getSchedulerManager().processTick();
        awaitQueue();
        assertEquals("en", session.language);
        assertNull(session.character);
        // 未投影の接続では停止準備取消時の再適用でも個人設定を公開しない。
        PlayerSettingActions.applyLoaded(player, session.settings);
        assertNull(player.getTag(dev.astralrecord.dev2.feature.playersetting.PlayerSettings.TAG));

        chat.clear();
        menus.changeLanguage(player, "ja");
        awaitQueue();
        MinecraftServer.getSchedulerManager().processTick();
        assertEquals(List.of(Component.text(api.message("ja", "language_ja"))), chat);
        assertTrue(session.settings.pending());
        assertTrue(api.savedLanguagePreference(player.getUuid()).pending());
        assertEquals(0, fixture.commitCount());

        fixture.selectOriginalCharacter();
        // キャラクターの選択を反映する読込経路で、次の tick の画面更新より先に保存される。
        profiles.load(player, session, false);
        awaitQueue();
        assertEquals("ja", api.loadPlayerSettings(player.getUuid()).explicit(LANGUAGE));
        assertFalse(api.savedLanguagePreference(player.getUuid()).pending());
        assertEquals(1, fixture.commitCount());
        MinecraftServer.getSchedulerManager().processTick();
        assertSame(session.settings, player.getTag(dev.astralrecord.dev2.feature.playersetting.PlayerSettings.TAG));
    }

    @Test
    public void failedRemoteSaveBeforeCharacterProjectionKeepsChoiceQuietly() throws Exception {
        setup(null);
        api.startCharacterRuntime();
        session.settings = api.loadPlayerSettings(player.getUuid());
        fixture.failNextSettingsPost();
        menus.changeLanguage(player, "ja");
        awaitQueue();
        MinecraftServer.getSchedulerManager().processTick();
        assertEquals(List.of(Component.text(api.message("ja", "language_ja"))), chat);
        assertTrue(session.settings.pending());
        assertTrue(api.savedLanguagePreference(player.getUuid()).pending());
    }

    @Test
    public void cacheConfirmationFailureRetriesLocallyWithoutResendingSettings() throws Exception {
        setup(null);
        api.startCharacterRuntime();
        fixture.clearSelection();
        session.settings = api.loadPlayerSettings(player.getUuid());
        menus.changeLanguage(player, "ja");
        awaitQueue();
        fixture.selectOriginalCharacter();
        var file = directory.getRoot().toPath().resolve("data/player-settings").resolve(player.getUuid() + ".json");
        var backup = file.resolveSibling("pending.json");
        Files.move(file, backup);
        Files.createDirectory(file);
        try {
            assertThrows(IOException.class, () -> session.flushSettings(api));
            assertEquals(1, fixture.commitCount());
            assertFalse(session.settings.pending());
            assertTrue(session.settingsSaveDue());
        } finally {
            Files.delete(file);
            Files.move(backup, file);
        }
        session.flushSettings(api);
        assertFalse(api.savedLanguagePreference(player.getUuid()).pending());
        assertFalse(session.settingsSaveDue());
        assertEquals(1, fixture.postCount());
    }

    @Test
    public void concurrentSharedChoiceReplacesMigrationInSessionAndLocalCache() throws Exception {
        setup(null);
        api.startCharacterRuntime();
        api.savePlayerLanguageCache(player.getUuid(), "en");
        profiles().begin(player, session);
        PlayerSettingActions.loadSettings(player, session, api, sessions);
        fixture.updateSettingOutsideSession("LANGUAGE", "{\"value\":\"ja\"}");

        MinecraftServer.getSchedulerManager().processTick();
        awaitQueue();
        MinecraftServer.getSchedulerManager().processTick();
        awaitQueue();
        assertEquals("ja", session.language);
        assertEquals("ja", api.savedPlayerLanguage(player.getUuid()));
        assertEquals("ja", api.loadPlayerSettings(player.getUuid()).explicit(LANGUAGE));
        assertFalse(session.settings.pending());
        assertEquals(0, fixture.commitCount());
    }

    private PlayerProfiles profiles() throws IOException {
        var root = directory.getRoot().toPath();
        for (String file : List.of("login-ja.json", "inventory-ja.json"))
            Files.copy(Path.of("config/lang", file), root.resolve("config/lang").resolve(file));
        var masters = StorageTransportFixture.masterData();
        masters.refresh();
        var inventory = new InventoryActions(root, api, masters, sessions, menus);
        var login = new LoginPresentation(root);
        var transfers = new LobbyTransfers(api, sessions, login, inventory, root);
        return new PlayerProfiles(api, masters, inventory, sessions, login, transfers,
                new TrashActions(api, sessions, inventory), ignored -> {}, ignored -> {});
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
