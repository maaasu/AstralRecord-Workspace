package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.challenge.ChallengeCatalog;
import dev.astralrecord.dev2.feature.challenge.ChallengeRuns;
import dev.astralrecord.dev2.feature.challenge.ChallengeRuns.State;
import dev.astralrecord.dev2.feature.challenge.ChallengeType;
import dev.astralrecord.dev2.feature.challenge.DungeonRunFixture;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.GuiSound;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.instance.block.BlockFace;
import net.minestom.server.network.packet.client.play.ClientPlayerActionPacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.packet.server.play.SystemChatPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerActionPacket.Status;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ChallengeDropCancelTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test public void dungeonExitProvidesFeedbackForDropAndFinishing() throws Exception {
        var root = temporary.getRoot().toPath();
        var storage = new StorageTransportFixture();
        var memberStorage = new StorageTransportFixture();
        var api = storage.connect(root);
        var masters = StorageTransportFixture.masterData();
        masters.refresh();
        var sessions = new PlayerSessions();
        try (var fixture = new DungeonRunFixture()) {
            var leaderSounds = new ArrayList<String>();
            var leaderMessages = new ArrayList<String>();
            var memberSounds = new ArrayList<String>();
            var leader = fixture.join("leader", storage.playerId(), packet -> {
                if (packet instanceof SoundEffectPacket sound) leaderSounds.add(sound.soundEvent().key().asString());
                if (packet instanceof SystemChatPacket chat)
                    leaderMessages.add(PlainTextComponentSerializer.plainText().serialize(chat.message()));
            });
            var member = fixture.join("member", memberStorage.playerId(), packet -> {
                if (packet instanceof SoundEffectPacket sound) memberSounds.add(sound.soundEvent().key().asString());
            });
            var lead = sessions.begin(leader);
            lead.character = api.loadCharacter(leader.getUuid(), masters.snapshot()).state();
            lead.joining = false;
            var team = sessions.begin(member);
            team.character = memberStorage.connect(temporary.newFolder().toPath()).loadCharacter(member.getUuid(), masters.snapshot()).state();
            team.joining = false;
            var actions = new ChallengeActions(root, api, masters, null, sessions, null, null, null,
                    new AdminCommandAccess(api, sessions, null), null, null, new FieldAfk(System::currentTimeMillis));
            try {
                var field = ChallengeActions.class.getDeclaredField("runs");
                field.setAccessible(true);
                var runs = (ChallengeRuns) field.get(actions);
                var raw = JsonParser.parseString("""
                        {"generation":{"roomCount":{"min":3,"max":3}},"encounter":{"mobsPerRoom":{"min":1,"max":1},
                         "normalMobPool":[{"mobId":"mob:test","level":1,"weight":1}],"bossMobId":"mob:boss","bossMobLevel":2}}
                        """).getAsJsonObject();
                var dungeon = new ChallengeCatalog.Definition(ChallengeType.DUNGEON, "test", "試験",
                        new ChallengeCatalog.Entrance("lobby", Pos.ZERO, 5), null, null, null,
                        1, 4, 900, 0, 5, 1, raw);
                var started = runs.start(dungeon, UUID.randomUUID(), List.of(leader, member), leader);
                fixture.await(started::isDone);
                var run = started.join();
                fixture.await(() -> run.state() == State.RUNNING);
                var exit = run.returnPosition().add(.5, 0, 0);
                leader.teleport(exit).join();
                member.teleport(exit).join();
                GuiSound.applied(leader, true);
                leaderSounds.clear();
                memberSounds.clear();

                var packet = new ClientPlayerActionPacket(Status.DROP_ITEM, Vec.ZERO, BlockFace.TOP, 1);
                var denied = new PlayerPacketEvent(member, packet);
                EventDispatcher.call(denied);
                assertTrue(denied.isCancelled());
                assertNull(member.getOpenInventory());
                var opened = new PlayerPacketEvent(leader, packet);
                EventDispatcher.call(opened);
                assertTrue(opened.isCancelled());
                assertNotNull(leader.getOpenInventory());
                assertEquals(List.of("minecraft:block.note_block.bass"), memberSounds);
                assertEquals(List.of("astralrecord:gui.open"), leaderSounds);
                leader.closeInventory();

                // 攻略結果は確定済みとして、報酬計算ではなく退出ボタンの反応を確認する。
                var state = ChallengeRuns.Run.class.getDeclaredField("state");
                var outcome = ChallengeRuns.Run.class.getDeclaredField("outcome");
                state.setAccessible(true);
                outcome.setAccessible(true);
                state.set(run, State.RESULT);
                outcome.set(run, ChallengeRuns.Outcome.VICTORY);
                EventDispatcher.call(new PlayerPacketEvent(leader, packet));
                assertNotNull(leader.getOpenInventory());
                leaderMessages.clear();
                leaderSounds.clear();
                ActionMenu.click(new InventoryPreClickEvent(leader.getOpenInventory(), leader, new Click.Left(13)));
                assertTrue("終了を中止と区別して通知する: " + leaderMessages,
                        leaderMessages.stream().anyMatch(m -> m.endsWith("ダンジョンを終了しました。")));
                assertTrue(leaderMessages.stream().noneMatch(m -> m.endsWith("ダンジョンを中止しました。")));
                assertTrue(leaderSounds.stream().noneMatch("astralrecord:gui.success"::equals));
            } finally {
                var stopped = actions.suspend();
                fixture.await(stopped::isDone);
                stopped.join();
                actions.flush();
                actions.finish();
            }
        }
    }

    @Test public void onlyDropTypesAreHandled() {
        assertTrue(ChallengeActions.isDropShortcut(Status.DROP_ITEM));
        assertTrue(ChallengeActions.isDropShortcut(Status.DROP_ITEM_STACK));
        assertFalse(ChallengeActions.isDropShortcut(Status.SWAP_ITEM_HAND));
        assertFalse(ChallengeActions.isDropShortcut(Status.STARTED_DIGGING));
    }

    @Test public void requiresSameArenaAndOldControllerRadius() {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var arena = manager.createInstanceContainer();
        var elsewhere = manager.createInstanceContainer();
        var center = new Pos(10, 60, 10);
        try {
            assertTrue(ChallengeActions.canOpenCancel(State.RUNNING, arena, arena, center.add(3.5, 0, 0), center));
            assertTrue(ChallengeActions.canOpenCancel(State.RESULT, arena, arena, center, center));
            assertFalse(ChallengeActions.canOpenCancel(State.RUNNING, elsewhere, arena, center, center));
            assertFalse(ChallengeActions.canOpenCancel(State.RUNNING, arena, arena, center.add(3.51, 0, 0), center));
            assertFalse(ChallengeActions.canOpenCancel(State.COUNTDOWN, arena, arena, center, center));
            assertFalse(ChallengeActions.canOpenCancel(State.RUNNING, arena, arena, center, null));
        } finally {
            manager.unregisterInstance(arena);
            manager.unregisterInstance(elsewhere);
        }
    }

    @Test public void legacyControlsReadColoredDictionaryNotLiteralCodes() throws Exception {
        var messages = MessageCatalog.load(Path.of(""), "");
        var plain = PlainTextComponentSerializer.plainText();
        assertEquals("ボス挑戦操作", plain.serialize(messages.component("ja", "P_7726")));
        assertEquals("ダンジョンを中止", plain.serialize(messages.component("ja", "P_7038")));
        assertTrue(plain.serialize(messages.system("ja", "P_7030")).endsWith("ダンジョンを中止しました。"));
        assertTrue(plain.serialize(messages.system("ja", "P_7727")).endsWith("ボス挑戦を終了しました。"));
        assertTrue(plain.serialize(messages.system("ja", "P_7730")).endsWith("ダンジョンを終了しました。"));
    }
    @Test public void emergencyShortcutOnlyListsEligibleRoomsWhenReady() {
        var start = room(0, dev.astralrecord.dev2.feature.challenge.DungeonLayout.RoomRole.START, "AVAILABLE");
        var unlocked = room(1, dev.astralrecord.dev2.feature.challenge.DungeonLayout.RoomRole.NORMAL, "AVAILABLE");
        var active = room(2, dev.astralrecord.dev2.feature.challenge.DungeonLayout.RoomRole.NORMAL, "ACTIVE");
        var locked = room(3, dev.astralrecord.dev2.feature.challenge.DungeonLayout.RoomRole.NORMAL, "LOCKED");
        var rooms = java.util.List.of(start, unlocked, active, locked);
        assertEquals(java.util.List.of(unlocked, active), DungeonCartograph.emergencyOptions(
                new dev.astralrecord.dev2.feature.challenge.ChallengeRuns.DungeonMap(rooms, 0, 0, java.util.List.of())));
        assertTrue(DungeonCartograph.emergencyOptions(
                new dev.astralrecord.dev2.feature.challenge.ChallengeRuns.DungeonMap(rooms, 0, 1, java.util.List.of())).isEmpty());
    }

    private static dev.astralrecord.dev2.feature.challenge.ChallengeRuns.MapRoom room(int id,
            dev.astralrecord.dev2.feature.challenge.DungeonLayout.RoomRole role, String state) {
        return new dev.astralrecord.dev2.feature.challenge.ChallengeRuns.MapRoom(id, Pos.ZERO,
                dev.astralrecord.dev2.feature.challenge.DungeonMapRoomState.valueOf(state), role, null, 0, id);
    }

    @Test public void dungeonHintSeparatesPersonalReturnFromLeaderControlsBeforeAndAfterVictory() throws Exception {
        var messages = MessageCatalog.load(Path.of(""), "");
        var plain = PlainTextComponentSerializer.plainText();
        for (boolean result : new boolean[]{false, true}) {
            var dungeon = plain.serialize(ChallengeActions.challengeControlHint(false, result,
                    key -> messages.component("ja", key)));
            assertEquals("帰還ゲート\n中でスニークして自分だけ受付へ戻る\nダンジョン挑戦操作\nリーダーはドロップで"
                    + (result ? "終了" : "中止") + "メニューを開く", dungeon);
            assertEquals(messages.component("ja", result ? "P_7721" : "P_7720"),
                    ChallengeActions.challengeControlHint(true, result, key -> messages.component("ja", key)));
        }
    }
}
