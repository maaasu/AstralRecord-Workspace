package dev.astralrecord.dev2.feature.guide;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.guide.GuideService.Context;
import dev.astralrecord.dev2.feature.guide.GuideService.Key;
import dev.astralrecord.dev2.feature.guide.GuideService.Progress;
import dev.astralrecord.dev2.feature.guide.GuideService.Signal;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public final class GuideServiceTest {
    private static final UUID PLAYER = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID ACCOUNT = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final String PROGRESS = "account-guide/" + ACCOUNT;
    private static final Context CONTEXT = new Context(PLAYER, ACCOUNT, "ja");
    private static final String INTRO = "beginner_onboarding";
    private static final String HUNT = "beginner_grassboar_hunt";

    @Test
    public void questReportAlsoRecordsAnOldMissingAcceptance() throws Exception {
        var api = new Api("""
                [{
                  "id":"beginner_grassboar_hunt","schemaVersion":3,"title":"討伐依頼",
                  "steps":[
                    {"id":"accept_hunt_quest","text":"受ける","condition":{"type":"QUEST_ACCEPTED","targetIds":["grass","night"]}},
                    {"id":"report_hunt_quest","text":"報告する","condition":{"type":"QUEST_COMPLETED","targetIds":["grass","night"]}}
                  ]
                }]
                """);
        var service = api.service();
        advance(service, new Progress(ACCOUNT), new Signal("QUEST_COMPLETED", "night"));
        assertEquals(Set.of(new Key(HUNT, "accept_hunt_quest"), new Key(HUNT, "report_hunt_quest")), api.saved);
    }

    @Test
    public void legacyHuntAndOldSkillRowsAreKeptAndSupplemented() throws Exception {
        var api = new Api("[]");
        var oldHunt = new Key(HUNT, "report_nightbone_quest");
        var oldSkill = new Key("beginner_astral_edge", "cast_astral_edge");
        api.saved.addAll(Set.of(oldHunt, oldSkill));
        var service = api.service();

        advance(service, new Progress(ACCOUNT), new Signal("PLAYER_LOGGED_IN", null));

        assertTrue(api.saved.containsAll(Set.of(oldHunt, oldSkill, new Key(HUNT, "accept_hunt_quest"),
                new Key(HUNT, "report_hunt_quest"), new Key(HUNT, "cast_astral_edge"))));
        assertFalse(api.saved.contains(new Key(INTRO, "open_menu")));
    }

    @Test
    public void oldTutorialOnlyBackfillsWhenEveryHistoricalStepWasCompleted() {
        var old = new HashSet<>(List.of(
                "login", "open_guide", "claim_login_bonus", "receive_welcome_mail", "open_initial_bundle",
                "buy_starter_weapon", "buy_starter_armor_helmet", "buy_starter_armor_chest", "buy_starter_armor_legs",
                "buy_starter_armor_boots", "unlock_free_node", "learn_astral_edge", "learn_smash", "enhance_skill",
                "bind_skill_to_action_ring", "cast_astral_edge", "defeat_grassboar", "buy_hoe", "accept_gathering_quest",
                "report_gathering_quest", "freely_explore_and_change_class").stream().map(step -> new Key(INTRO, step)).toList());
        assertEquals(Set.of(new Key(INTRO, "open_menu"), new Key(INTRO, "equip_starter_weapon")),
                LegacyGuideProgress.remaining(old));
        old.remove(new Key(INTRO, "defeat_grassboar"));
        assertTrue(LegacyGuideProgress.remaining(old).isEmpty());
    }

    @Test
    public void lostStepAndRewardResponsesAreReconciledWithoutDuplicateWrites() throws Exception {
        var api = new Api("""
                [{"id":"beginner_onboarding","schemaVersion":3,"title":"導入",
                  "rewards":{"gold":1500,"items":[{"itemId":"40a00011","category":"orb","amount":10}]},
                  "steps":[{"id":"open_menu","text":"開く","condition":{"type":"MAIN_MENU_OPENED"}}]}]
                """);
        api.loseStep = true;
        api.loseReward = true;
        var service = api.service();

        var finished = advance(service, new Progress(ACCOUNT), new Signal("MAIN_MENU_OPENED", null));
        assertEquals(1, api.stepPosts);
        assertEquals(1, api.rewardPosts);
        assertEquals(1, finished.newlyCompleted().size());
        assertEquals(1, finished.rewardsSent().size());
        assertTrue(finished.view().chapters().getFirst().rewardSent());
        assertEquals(1500, api.expectedReward.get("gold").getAsInt());
        assertEquals("40a00011", api.expectedReward.getAsJsonArray("items").get(0).getAsJsonObject().get("itemId").getAsString());

        var rejoined = advance(service, new Progress(ACCOUNT), new Signal("MAIN_MENU_OPENED", null));
        assertTrue(rejoined.view().chapters().getFirst().rewardSent());
        assertTrue(rejoined.rewardsSent().isEmpty());
        assertEquals(1, api.stepPosts);
        assertEquals(1, api.rewardPosts);
    }

    @Test
    public void mismatchedOrEndedSessionCannotWriteProgress() throws Exception {
        var api = new Api("""
                [{"id":"beginner_onboarding","schemaVersion":3,"title":"導入",
                  "steps":[{"id":"open_menu","text":"開く","condition":{"type":"MAIN_MENU_OPENED"}}]}]
                """);
        var service = api.service();
        var signal = new Signal("MAIN_MENU_OPENED", null);
        api.owner = PLAYER;
        assertThrows(IOException.class, () -> advance(service, new Progress(ACCOUNT), signal));
        api.owner = ACCOUNT;
        service.update(CONTEXT, new Progress(ACCOUNT), List.of(signal), false, () -> false);
        assertEquals(0, api.stepPosts);
    }

    @Test
    public void departureSavesTheObservedEventWhenOriginalWorkIsStillQueued() throws Exception {
        checkDepartureSave(0, 0);
    }

    @Test
    public void departureRetriesAfterATemporaryApiFailureWithoutLosingTheObservedEvent() throws Exception {
        checkDepartureSave(1, 0);
    }

    @Test
    public void repeatedDepartureSaveFailureRemainsVisibleWithoutALoop() throws Exception {
        checkDepartureSave(2, 0);
    }

    @Test
    public void departingGuideRetriesTemporaryRewardFailureWithoutResavingProgress() throws Exception {
        checkDepartureSave(0, 1);
    }

    @Test
    public void repeatedDepartureRewardFailureRemainsVisibleWithoutResavingProgress() throws Exception {
        checkDepartureSave(0, 2);
    }

    private void checkDepartureSave(int failures, int rewardFailures) throws Exception {
        MinecraftServer.init();
        var api = new Api("""
                [{"id":"beginner_onboarding","schemaVersion":3,"title":"導入",
                  "rewards":{"gold":1500,"items":[]},
                  "steps":[{"id":"open_menu","text":"開く","condition":{"type":"MAIN_MENU_OPENED"}}]}]
                """);
        var player = new Player(new PlayerConnection() {
            @Override
            public void sendPacket(SendablePacket packet) {}

            @Override
            public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        }, new GameProfile(PLAYER, "GuideTester"));
        var queued = new ArrayDeque<GuideMenus.Work>();
        var menus = new GuideMenus(api.service(), (source, work) -> queued.offer(work),
                (source, id) -> {}, (source, id) -> {}, (language, key) -> key, id -> id);

        menus.record(player, new Signal("MAIN_MENU_OPENED", null));
        GuideMenus.Work departure = menus.detach(player);
        assertNotNull(departure);
        assertNull(queued.remove().run(CONTEXT));
        assertTrue(api.saved.isEmpty());

        api.stepFailuresBeforeCommit = failures;
        api.rewardFailuresBeforeCommit = rewardFailures;
        if (failures == 2) {
            var error = assertThrows(IOException.class, () -> departure.run(CONTEXT));
            assertEquals(1, error.getSuppressed().length);
            assertTrue(api.saved.isEmpty());
        } else if (rewardFailures == 2) {
            var error = assertThrows(IOException.class, () -> departure.run(CONTEXT));
            assertEquals(1, error.getSuppressed().length);
            assertTrue(error.getMessage().contains("報酬API"));
            assertEquals(Set.of(new Key(INTRO, "open_menu")), api.saved);
            assertEquals(2, api.rewardPosts);
            assertFalse(api.rewardSent);
        } else {
            assertNull(departure.run(CONTEXT));
            assertEquals(Set.of(new Key(INTRO, "open_menu")), api.saved);
            assertTrue(api.rewardSent);
            assertEquals(rewardFailures + 1, api.rewardPosts);
        }
        assertEquals(failures == 0 ? 1 : 2, api.stepPosts);
        assertNull(menus.detach(player));
    }

    private static GuideService.Update advance(GuideService service, Progress progress, Signal... signals) throws IOException {
        return service.update(CONTEXT, progress, List.of(signals), false, () -> true);
    }

    private static final class Api implements GuideService.Requests {
        final Set<Key> saved = new HashSet<>();
        final JsonElement chapters;
        UUID owner = ACCOUNT;
        int stepPosts;
        int stepFailuresBeforeCommit;
        int rewardPosts;
        int rewardFailuresBeforeCommit;
        boolean loseStep;
        boolean loseReward;
        boolean rewardSent;
        JsonObject expectedReward;

        Api(String json) { chapters = JsonParser.parseString(json); }

        GuideService service() {
            return new GuideService(this);
        }

        @Override
        public JsonElement request(String method, String path, JsonObject body) throws IOException {
            if (path.equals("guide") && method.equals("GET")) return chapters.deepCopy();
            if (path.equals(PROGRESS) && method.equals("GET")) {
                var response = owner();
                var rows = new JsonArray();
                saved.forEach(key -> rows.add(step(key)));
                response.add("completedSteps", rows);
                return response;
            }
            if (method.equals("POST") && path.equals(PROGRESS + "/steps/complete")) {
                assertEquals(PLAYER.toString(), body.get("updatedBy").getAsString());
                stepPosts++;
                if (stepFailuresBeforeCommit > 0) {
                    stepFailuresBeforeCommit--;
                    throw new IOException("fixture: 保存APIが一時的に利用できません");
                }
                var key = new Key(body.get("guideId").getAsString(), body.get("stepId").getAsString());
                saved.add(key);
                if (loseStep) throw new IOException("応答なし");
                return step(key);
            }
            String rewardPath = PROGRESS + "/guides/" + INTRO + "/completion-reward";
            if (method.equals("GET") && path.equals(rewardPath)) return reward();
            if (method.equals("POST") && path.equals(rewardPath + "/claim")) {
                assertEquals(PLAYER.toString(), body.get("updatedBy").getAsString());
                rewardPosts++;
                if (rewardFailuresBeforeCommit > 0) {
                    rewardFailuresBeforeCommit--;
                    throw new IOException("fixture: 報酬APIが一時的に利用できません");
                }
                expectedReward = body.getAsJsonObject("expectedRewards");
                rewardSent = true;
                if (loseReward) throw new IOException("応答なし");
                return reward();
            }
            throw new AssertionError(method + " " + path);
        }

        private JsonObject owner() {
            var object = new JsonObject();
            object.addProperty("accountId", owner.toString());
            return object;
        }

        private JsonObject step(Key key) {
            var row = owner();
            row.addProperty("guideId", key.guideId());
            row.addProperty("stepId", key.stepId());
            return row;
        }

        private JsonObject reward() {
            var reward = owner();
            reward.addProperty("guideId", INTRO);
            reward.addProperty("claimed", rewardSent);
            reward.addProperty("canClaim", !rewardSent);
            return reward;
        }
    }
}
