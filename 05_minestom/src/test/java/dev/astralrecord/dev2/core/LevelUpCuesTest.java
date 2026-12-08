package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;

import com.google.gson.JsonObject;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.Test;

public final class LevelUpCuesTest {
    @Test public void combinesBothLevelsUnderOnePlayerCueAndKeepsClassAndRebirthDistinct() {
        var p = PlainTextComponentSerializer.plainText();
        var both = LevelUpCues.cue(8, false, 3, true);
        assertEquals("レベルアップ", p.serialize(both.title().title()));
        assertEquals("Lv.8 ／ クラス Lv.3", p.serialize(both.title().subtitle()));
        assertEquals(Key.key("astralrecord:level_up.player"), both.sound().name());
        assertEquals(Key.key("minecraft:entity.generic.explode"), LevelUpCues.cue(8, false, 0, false).sound().name());
        assertEquals(Key.key("minecraft:block.amethyst_block.chime"), LevelUpCues.cue(8, true, 3, false).sound().name());
        var clazz = LevelUpCues.cue(0, true, 3, false);
        assertEquals("クラスレベルアップ", p.serialize(clazz.title().title()));
        assertEquals("クラス Lv.3", p.serialize(clazz.title().subtitle()));
        assertEquals(Key.key("minecraft:block.note_block.chime"), clazz.sound().name());
    }

    @Test public void levelUpParticlesKeepPaperShapeAndRespectViewerDensity() {
        var normal = LevelUpParticles.frames(8, false);
        assertEquals(java.util.List.of(0, 3, 6, 11, 17),
                normal.stream().map(LevelUpParticles.Frame::delay).toList());
        assertEquals(java.util.List.of(12, 48, 32, 32, 16),
                normal.stream().map(frame -> frame.points().size()).toList());
        assertEquals(java.util.List.of(0, 5),
                LevelUpParticles.frames(8, true).stream().map(LevelUpParticles.Frame::delay).toList());
        assertEquals(java.util.List.of(0, 4, 8),
                LevelUpParticles.frames(0, true).stream().map(LevelUpParticles.Frame::delay).toList());

        var points = normal.getFirst().points();
        assertEquals(java.util.List.of(), LevelUpParticles.sample(points, 0, true));
        assertEquals(java.util.List.of(points.get(0), points.get(2), points.get(4), points.get(6), points.get(8), points.get(10)),
                LevelUpParticles.sample(points, .5, false));
        assertEquals(96, LevelUpParticles.sample(normal.get(1).points(), 2, true).size());
        var longShape = new java.util.ArrayList<>(normal.get(1).points());
        longShape.addAll(longShape);
        assertEquals(96, LevelUpParticles.sample(longShape, 2, true).size());
    }

    @Test public void levelSoundMarkerRequiresExactHashAndStringVersion() {
        var hash = "1".repeat(40);
        var manifest = new JsonObject();
        manifest.addProperty("sha1", hash);
        manifest.addProperty("levelUpSounds", 1);
        assertEquals("", ServerResourcePack.features(hash, manifest).levelUpSoundsSha1());
        manifest.addProperty("levelUpSounds", "1");
        assertEquals(hash, ServerResourcePack.features(hash, manifest).levelUpSoundsSha1());
        assertEquals("", ServerResourcePack.features("0".repeat(40), manifest).levelUpSoundsSha1());
    }
}
