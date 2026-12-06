package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.Test;

public final class TabProfilesTest {
    private static final UUID PLAYER = UUID.randomUUID();
    private static final UUID ACCOUNT = UUID.randomUUID();

    @Test
    public void velocityReadsBothLevelsAndMasterShortNameInThePaperProtocolOrder() throws Exception {
        var profile = TabProfiles.PublicProfile.from(character(0, "hunter", 24, 10), job("&a狩人 & 狩猟", 10), true);
        try (var input = payload(profile)) {
            assertEquals("metadata", input.readUTF());
            assertEquals(PLAYER.toString(), input.readUTF());
            assertEquals("MinecraftName", input.readUTF());
            assertEquals("Dev2", input.readUTF());
            assertEquals("アルネ#0", input.readUTF());
            assertEquals(10, input.readInt());
            assertEquals("§a狩人 & 狩猟", input.readUTF());
            assertTrue(input.readBoolean());
            assertEquals(0, input.readInt());
            assertTrue(input.readBoolean());
            assertFalse(input.readBoolean());
            assertEquals("NONE", input.readUTF());
            assertEquals(24, input.readInt());
            assertEquals(-1, input.read());
        }
    }

    @Test
    public void unchangedProjectionIsEqualButLevelUpAndJobSwitchChangeItsValue() {
        var before = TabProfiles.PublicProfile.from(character(0, "hunter", 24, 10), job("&a狩人", 20), false);
        var same = TabProfiles.PublicProfile.from(character(0, "hunter", 24, 10), job("&a狩人", 20), false);
        var levelUp = TabProfiles.PublicProfile.from(character(0, "hunter", 25, 11), job("&a狩人", 20), false);
        var jobChanged = TabProfiles.PublicProfile.from(character(0, "mage", 25, 1), job("&b魔術師", 20), false);
        assertEquals(before, same);
        assertNotEquals(before, levelUp);
        assertEquals(25, levelUp.playerLevel().intValue());
        assertEquals(11, levelUp.classLevel());
        assertNotEquals(levelUp, jobChanged);
        assertEquals("§b魔術師", jobChanged.job());
        assertEquals(1, jobChanged.classLevel());
        assertFalse(jobChanged.classLevelMax());
    }

    @Test
    public void adminAndUnselectedRowsDoNotExposeClassOrAfk() {
        var admin = TabProfiles.PublicProfile.from(character(2, "hidden", 8, 7), job("&c内部職", 7), true);
        assertEquals(new TabProfiles.PublicProfile("アルネ#0", 0, "", false, false, true, 8), admin);
        var unselected = TabProfiles.PublicProfile.unselected("MinecraftName");
        assertEquals(new TabProfiles.PublicProfile("MinecraftName", 0, "", false, false, true, null), unselected);
        assertNotEquals(admin, unselected);
    }

    private static DataInputStream payload(TabProfiles.PublicProfile profile) {
        return new DataInputStream(new ByteArrayInputStream(
                TabProfiles.encode(PLAYER, "MinecraftName", "Dev2", profile)));
    }

    private static CharacterState character(int mode, String job, int level, int classLevel) {
        return new CharacterState(PLAYER, ACCOUNT, "アルネ", 0, mode, level, 0, job, "長い職業名", classLevel, 0,
                0, 0, 0, 0, false, Map.of(), List.of(), Map.of(), List.of(), List.of(),
                new CharacterHealth(20, Map.of()));
    }

    private static JsonObject job(String name, int maxLevel) {
        var job = new JsonObject();
        job.addProperty("shortName", name);
        job.addProperty("maxLevel", maxLevel);
        return job;
    }
}
