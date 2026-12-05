package dev.astralrecord.dev2.feature.guide;

import static dev.astralrecord.dev2.feature.playersetting.PlayerSettingKey.GUIDE_DISPLAY;
import static dev.astralrecord.dev2.feature.playersetting.PlayerSettingKey.GUIDE_REMINDER;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.guide.GuideService.Context;
import dev.astralrecord.dev2.feature.guide.GuideService.Signal;
import dev.astralrecord.dev2.feature.playersetting.PlayerSettings;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.BeforeClass;
import org.junit.Test;

public final class GuideReminderTest {
    private static final UUID PLAYER = new UUID(0, 41);
    private static final UUID ACCOUNT = new UUID(0, 42);
    private static final String INTRO = "beginner_onboarding";
    private static final String LINK = "[AstralRecord] チャプターの進行は /guide で確認できます。選ぶとガイドを開きます。";
    private static final String CHAPTER = "[AstralRecord] 現在のチャプター: 導入";
    private static final String HINT = "[AstralRecord] 次のステップ: メインメニューを開く";
    private static final String TUTORIAL = """
            {"id":"beginner_onboarding","schemaVersion":3,"title":"導入","steps":[
              {"id":"open_menu","text":"&fメインメニューを開く","condition":{"type":"MAIN_MENU_OPENED"}},
              {"id":"receive_welcome_mail","text":"贈り物を受け取る","condition":{"type":"MAIL_RECEIVED","targetId":"welcome_mail"}},
              {"id":"open_initial_bundle","text":"支給品を開く","condition":{"type":"BUNDLE_OPENED","targetId":"50a00001"}},
              {"id":"buy_starter_weapon","text":"武器を買う","condition":{"type":"SHOP_PURCHASED","targetId":"nox_weapon"}},
              {"id":"equip_starter_weapon","text":"武器を装備する","condition":{"type":"ITEM_EQUIPPED","targetId":"20a00001"}},
              {"id":"defeat_grassboar","text":"討伐する","condition":{"type":"MOB_DEFEATED",
                "targetIds":["midgard_grassboar","arneria_nightbone"]}}
            ]}
            """;
    private static final List<String> TUTORIAL_STEPS = List.of("open_menu", "receive_welcome_mail",
            "open_initial_bundle", "buy_starter_weapon", "equip_starter_weapon", "defeat_grassboar");

    @BeforeClass
    public static void initializeMinestom() { MinecraftServer.init(); }

    @Test
    public void enabledReminderSendsClickableLinkAndPaperChapterAndStep() throws Exception {
        var fixture = new Fixture(TUTORIAL, List.of());
        fixture.load();

        fixture.remind();

        assertEquals(List.of(LINK, CHAPTER, HINT), fixture.messages());
        assertTrue(runsGuide(fixture.player.chat.getFirst()));
        assertTrue(fixture.player.chat.subList(1, 3).stream().noneMatch(GuideReminderTest::runsGuide));
    }

    @Test
    public void eitherSettingOffSilencesBothMessages() throws Exception {
        var fixture = new Fixture(TUTORIAL, List.of());
        fixture.load();
        fixture.settings.edit(Map.of(GUIDE_REMINDER, "OFF"));
        fixture.remind();
        assertTrue(fixture.messages().isEmpty());

        fixture.settings.edit(Map.of(GUIDE_REMINDER, "ON", GUIDE_DISPLAY, "OFF"));
        fixture.remind();
        assertTrue(fixture.messages().isEmpty());
    }

    @Test
    public void pendingOpeningSuppressesOnlyTheLink() throws Exception {
        var fixture = new Fixture(TUTORIAL, List.of());
        fixture.load();
        fixture.menus.record(fixture.player, new Signal("GUIDE_OPENED", null));

        fixture.remind();

        assertEquals(List.of(CHAPTER, HINT), fixture.messages());
        assertEquals(1, fixture.queued.size());
    }

    @Test
    public void completedTutorialStillRemindsBeforeFirstOpening() throws Exception {
        var fixture = new Fixture(TUTORIAL, TUTORIAL_STEPS);
        fixture.load();
        fixture.remind();
        assertEquals(List.of(LINK), fixture.messages());

        var opened = new ArrayList<>(TUTORIAL_STEPS);
        opened.add("open_guide");
        var openedFixture = new Fixture(TUTORIAL, opened);
        openedFixture.load();
        openedFixture.remind();
        assertTrue(openedFixture.messages().isEmpty());
    }

    @Test
    public void otherSixStepDefinitionAndLockedSeventhChapterDoNotTriggerReminder() throws Exception {
        String seventh = """
                {"id":"beginner_moss_tomb_ruins","schemaVersion":3,"title":"遺跡","steps":[
                  {"id":"clear_ruins","text":"遺跡を攻略する","condition":{"type":"DUNGEON_CLEARED"}}
                ]}
                """;
        var fixture = new Fixture(TUTORIAL.replace("nox_weapon", "different_weapon") + "," + seventh, TUTORIAL_STEPS);
        fixture.load();

        fixture.remind();

        assertTrue(fixture.messages().isEmpty());
    }

    @Test
    public void missingProgressDifferentCharacterAndDisconnectedPlayerDoNotReceiveReminders() throws Exception {
        var fixture = new Fixture(TUTORIAL, List.of());
        fixture.remind();
        fixture.menus.record(fixture.player, new Signal("PLAYER_LOGGED_IN", null));
        fixture.remind();
        assertTrue(fixture.messages().isEmpty());
        assertEquals(1, fixture.queued.size());

        fixture.finishLoad();
        fixture.menus.sendReminder(fixture.player, new UUID(0, 43), "ja");
        fixture.player.online = false;
        fixture.remind();
        assertTrue(fixture.messages().isEmpty());
    }

    @Test
    public void reminderUsesNewlyPublishedMasterWithoutReloadingProgress() throws Exception {
        var fixture = new Fixture(TUTORIAL, List.of("open_menu"));
        fixture.load();
        fixture.remind();
        assertEquals(List.of(LINK, CHAPTER, "[AstralRecord] 次のステップ: 贈り物を受け取る"), fixture.messages());
        fixture.player.chat.clear();

        assertFalse(fixture.masters.refreshIfChanged());
        assertEquals(1, fixture.guideReads);
        fixture.definitions = JsonParser.parseString("[" + TUTORIAL.replace("導入", "冒険の始まり")
                .replace("贈り物を受け取る", "支給メールを受け取る") + "]");
        fixture.revision = new UUID(0, 52);
        assertTrue(fixture.masters.refreshIfChanged());
        fixture.remind();

        assertEquals(List.of(LINK, "[AstralRecord] 現在のチャプター: 冒険の始まり",
                "[AstralRecord] 次のステップ: 支給メールを受け取る"), fixture.messages());
        assertEquals(2, fixture.guideReads);
        assertTrue(fixture.queued.isEmpty());
    }

    @Test
    public void failedGuideMasterRefreshKeepsPublishedReminder() throws Exception {
        var fixture = new Fixture(TUTORIAL, List.of());
        fixture.load();
        var previous = fixture.masters.snapshot();

        fixture.definitions = new JsonObject();
        fixture.revision = new UUID(0, 52);
        assertThrows(IOException.class, fixture.masters::refreshIfChanged);
        fixture.remind();

        assertEquals(previous, fixture.masters.snapshot());
        assertEquals(List.of(LINK, CHAPTER, HINT), fixture.messages());
    }

    private static boolean runsGuide(Component component) {
        return ClickEvent.runCommand("/guide").equals(component.clickEvent())
                || component.children().stream().anyMatch(GuideReminderTest::runsGuide);
    }

    private static final class Fixture {
        final RecordingPlayer player = new RecordingPlayer();
        final ArrayDeque<GuideMenus.Work> queued = new ArrayDeque<>();
        final PlayerSettings settings;
        final GuideMenus menus;
        final MasterData masters;
        JsonElement definitions;
        UUID revision = new UUID(0, 51);
        int guideReads;
        boolean loading;

        Fixture(String chapters, List<String> completed) throws IOException {
            definitions = JsonParser.parseString("[" + chapters + "]");
            var progress = new JsonObject();
            progress.addProperty("accountId", ACCOUNT.toString());
            var rows = new JsonArray();
            for (String step : completed) {
                var row = new JsonObject();
                row.addProperty("accountId", ACCOUNT.toString());
                row.addProperty("guideId", INTRO);
                row.addProperty("stepId", step);
                rows.add(row);
            }
            progress.add("completedSteps", rows);
            masters = new MasterData(this::readMaster, (method, path, body) -> {
                assertEquals("GET", method);
                assertEquals("guide", path);
                guideReads++;
                return definitions;
            });
            masters.refresh();
            var service = new GuideService((method, path, body) -> {
                if (loading && method.equals("GET") && path.equals("account-guide/" + ACCOUNT)) return progress;
                throw new AssertionError("定期通知の実行中に API を呼び出しました: " + method + " " + path);
            }, () -> masters.snapshot().guides());
            settings = new PlayerSettings(PLAYER, new JsonArray());
            player.setTag(PlayerSettings.TAG, settings);
            var messages = MessageCatalog.load(Path.of("."), "", "P_5600", "P_5185", "P_5186");
            menus = new GuideMenus(service, (source, work) -> queued.offer(work),
                    (source, id) -> {}, (source, id) -> {}, messages::text, id -> id);
        }

        private JsonElement readMaster(String path) {
            if (path.contains("/details?")) {
                return JsonParser.parseString("{\"generation\":\"fixture\",\"total\":0,\"items\":[]}");
            }
            return switch (path) {
                case "master-data/health" -> JsonParser.parseString("""
                        {"lastSeedRunStatus":"SUCCEEDED","lastSucceededAt":"2026-12-05","lastSeedRunId":"%s"}
                        """.formatted(revision));
                case "master-data/runtime-filebase" -> JsonParser.parseString("{\"schemaVersion\":1,\"files\":[]}");
                default -> throw new AssertionError("想定外のマスター要求: " + path);
            };
        }

        void load() throws IOException {
            menus.record(player, new Signal("PLAYER_LOGGED_IN", null));
            finishLoad();
        }

        void finishLoad() throws IOException {
            loading = true;
            try {
                queued.remove().run(new Context(PLAYER, ACCOUNT, "ja")).run();
            } finally {
                loading = false;
            }
            player.chat.clear();
        }

        void remind() { menus.sendReminder(player, ACCOUNT, "ja"); }

        List<String> messages() {
            return player.chat.stream().map(PlainTextComponentSerializer.plainText()::serialize).toList();
        }
    }

    private static final class RecordingPlayer extends Player {
        final List<Component> chat = new ArrayList<>();
        boolean online = true;

        RecordingPlayer() {
            super(new PlayerConnection() {
                @Override public void sendPacket(SendablePacket packet) {}
                @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
            }, new GameProfile(PLAYER, "GuideReminder"));
        }

        @Override public boolean isOnline() { return online; }
        @Override public void sendMessage(Component message) { chat.add(message); }
    }
}
