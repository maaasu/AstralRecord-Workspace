package dev.astralrecord.dev2.feature.skill.disk;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonParser;
import java.io.IOException;
import org.junit.Test;

public final class CastDiskSettingsTest {
    @Test
    public void readsThePaperIndicesAndChecksCurrentUnlockCount() {
        var settings = CastDiskSettings.read("""
                {"castDisk":{"actionSlot":10,"weaponHotbarSlot":8}}
                """);
        assertEquals(new CastDiskSettings(10, 8), settings);
        assertFalse(settings.complete(10));
        assertTrue(settings.complete(11));
        assertEquals(new CastDiskSettings(-1, 0), CastDiskSettings.read("""
                {"castDisk":{"actionSlot":12,"weaponHotbarSlot":0}}
                """));
        assertEquals(new CastDiskSettings(-1, -1), CastDiskSettings.read("""
                {"castDisk":{"actionSlot":5.5,"weaponHotbarSlot":4294967296}}
                """));
    }

    @Test
    public void changesTheDiskIndicesWhileKeepingOtherMetadata() throws IOException {
        var settings = new CastDiskSettings(11, 4);
        var next = JsonParser.parseString(settings.write("""
                {"castDisk":{"actionSlot":2,"weaponHotbarSlot":1,"futureMode":"PAPER"},
                 "flags":["KEEP"],"arbitrary":{"nested":true}}
                """)).getAsJsonObject();
        assertEquals(JsonParser.parseString("""
                {"castDisk":{"actionSlot":11,"weaponHotbarSlot":4,"futureMode":"PAPER"},
                 "flags":["KEEP"],"arbitrary":{"nested":true}}
                """), next);
        assertEquals(settings, CastDiskSettings.read(next.toString()));
        assertThrows(IOException.class, () -> settings.write("[1,2,3]"));
    }
}
