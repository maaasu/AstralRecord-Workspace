package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.challenge.ChallengeRuns.State;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.nio.file.Path;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.network.packet.client.play.ClientPlayerActionPacket.Status;
import org.junit.Test;

public class ChallengeDropCancelTest {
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
