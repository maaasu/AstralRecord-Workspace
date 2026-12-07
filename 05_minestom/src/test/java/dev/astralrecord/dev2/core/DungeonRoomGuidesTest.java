package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;
import static dev.astralrecord.dev2.feature.challenge.DungeonMapRoomState.*;

import dev.astralrecord.dev2.feature.challenge.ChallengeRuns.RoomGuide;
import dev.astralrecord.dev2.feature.challenge.DungeonLayout.RoomRole;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class DungeonRoomGuidesTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test public void roomGuideUsesSharedProgressAndUpdatesWithoutDuplicatingLabel() throws Exception {
        var root = temp.getRoot().toPath();
        Files.copy(Path.of("config/lang/ja.json"), Files.createDirectories(root.resolve("config/lang")).resolve("ja.json"));
        var messages = MessageCatalog.load(root, "", "P_7076", "P_7079");
        var plain = PlainTextComponentSerializer.plainText();
        var start = new Pos(3.5, 67, 3.5);
        assertEquals("区画 1 - 入口\n安全地帯", plain.serialize(DungeonRoomGuides.render(
                new RoomGuide(1, start, RoomRole.START, CLEARED), messages, "ja")));
        assertEquals("区画 4 - 最深部\n未開放", plain.serialize(DungeonRoomGuides.render(
                new RoomGuide(4, start, RoomRole.BOSS, LOCKED), messages, "ja")));

        MinecraftServer.init();
        var instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        var guides = new DungeonRoomGuides();
        UUID run = UUID.randomUUID();
        try {
            instance.loadChunk(start).join();
            guides.refresh(run, instance, List.of(new RoomGuide(2, start, RoomRole.NORMAL, AVAILABLE)), messages, "ja");
            assertEquals(1, instance.getEntities().size());
            var label = instance.getEntities().iterator().next();
            var meta = (TextDisplayMeta) label.getEntityMeta();
            assertEquals("区画 2 - 通常区画\n進入可能", plain.serialize(meta.getText()));
            assertFalse(meta.isSeeThrough());
            guides.refresh(run, instance, List.of(new RoomGuide(2, start, RoomRole.NORMAL, ACTIVE)), messages, "ja");
            assertSame(label, instance.getEntities().iterator().next());
            assertEquals("区画 2 - 通常区画\n攻略中の部屋", plain.serialize(meta.getText()));
            guides.refresh(run, instance, List.of(new RoomGuide(2, start, RoomRole.NORMAL, CLEARED)), messages, "ja");
            assertEquals("区画 2 - 通常区画\n攻略済みの部屋", plain.serialize(meta.getText()));
        } finally {
            guides.close(run);
            assertTrue(instance.getEntities().isEmpty());
            MinecraftServer.getInstanceManager().unregisterInstance(instance);
        }
    }
}
