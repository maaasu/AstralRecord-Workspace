package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;
import com.google.gson.JsonObject;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.Test;

public class ChallengeCountdownViewTest {
    @Test public void shippedShaderFontAndAudioRequireMatchingPackVersion() {
        String hash = "1111111111111111111111111111111111111111";
        var manifest = new JsonObject();
        manifest.addProperty("challengeCountdown", "1");
        assertFalse(ServerResourcePack.features(hash, manifest).challengeCountdown());
        manifest.addProperty("sha1", hash);
        assertTrue(ServerResourcePack.features(hash, manifest).challengeCountdown());
        manifest.addProperty("challengeCountdown", "50");
        assertFalse(ServerResourcePack.features(hash, manifest).challengeCountdown());
    }

    @Test public void usesLegacyGlyphsAndCueAndKeepsNameColorOnFallback() {
        var dungeon = ChallengeCountdownView.title("&dノクス", false, 3, true);
        var text = PlainTextComponentSerializer.plainText();
        assertEquals("\uE913\uE9FF", text.serialize(dungeon.title()));
        assertEquals(Key.key("astralrecord:challenge_countdown"), dungeon.title().font());
        assertEquals("ノクス", text.serialize(dungeon.subtitle()));
        assertEquals(TextColor.color(0x71E1DA), dungeon.subtitle().color());
        assertEquals("astralrecord:challenge.countdown.three", ChallengeCountdownView.soundKey(3, true).asString());
        assertEquals("minecraft:block.note_block.hat", ChallengeCountdownView.soundKey(3, false).asString());
        var boss = ChallengeCountdownView.title("&6モルグラス", true, 0, false);
        assertEquals("挑戦開始！", text.serialize(boss.title()));
        assertEquals(TextColor.color(0xF3C970), boss.subtitle().color());
    }
}
