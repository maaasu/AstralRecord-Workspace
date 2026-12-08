package dev.astralrecord.dev2.feature.playerclass;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.UUID;
import org.junit.Test;

public final class AdministrativeClassLevelTest {
    private final UUID account = UUID.randomUUID();
    private final JsonObject profile = JsonParser.parseString("""
            {"uuid":"%s","progressVersion":21,"classId":"test","level":25,"highestLevel":88,"totalExperience":2040,
             "classLevel":7,"classExperience":1100,"rebirthOriginalLevel":88,"rebirthExperienceRemainder":11,
             "classProgresses":[{"classId":"hunter","level":3,"experience":157}]}
            """.formatted(account)).getAsJsonObject();

    @Test public void classMaxRateAndMilestoneAreReadFromMasterWithoutRebirthOrPlayerProgressMutation() throws Exception {
        var master = JsonParser.parseString("""
                {"id":"hunter","maxLevel":11,"expRate":120}
                """).getAsJsonObject();
        var level = AdministrativeClassLevel.plan(account, profile, master, AdministrativeProgress.parseLevel("+900"));
        assertEquals(3, level.previousLevel());
        assertEquals(11, level.maxLevel());
        assertEquals(11, level.level());
        var row = level.snapshot().getAsJsonArray("classProgresses").get(0).getAsJsonObject();
        assertEquals(4560, row.get("experience").getAsLong());
        assertEquals("test", level.snapshot().get("classId").getAsString());
        assertEquals(7, level.snapshot().get("classLevel").getAsInt());
        assertEquals(1100, level.snapshot().get("classExperience").getAsLong());
        assertEquals(21, level.snapshot().get("expectedProgressVersion").getAsInt());
        assertEquals(22, level.snapshot().get("clientRevision").getAsLong());
        assertEquals(88, level.snapshot().get("highestLevel").getAsInt());
        assertEquals(2040, level.snapshot().get("totalExperience").getAsLong());
        assertFalse(level.snapshot().has("rebirthActive"));
        assertFalse(level.snapshot().has("rebirthOriginalLevel"));
        assertFalse(level.snapshot().has("rebirthExperienceRemainder"));
        assertFalse(level.snapshot().has("mode"));
    }

    @Test public void negativeDeltaClampsAtOneAndSelfClassUpdatesBothCopies() throws Exception {
        var master = JsonParser.parseString("""
                {"id":"test","maxLevel":125,"expRate":185}
                """).getAsJsonObject();
        var level = AdministrativeClassLevel.plan(account, profile, master, AdministrativeProgress.parseLevel("-100"));
        assertEquals(7, level.previousLevel());
        assertEquals(1, level.level());
        assertEquals(0, level.snapshot().get("classExperience").getAsLong());
        assertEquals(1, level.snapshot().get("classLevel").getAsInt());
        assertEquals(0, level.snapshot().getAsJsonArray("classProgresses").get(0).getAsJsonObject().get("experience").getAsLong());
    }

    @Test public void wrongAccountMalformedMasterAndRelativeOverflowFailClosed() {
        var master = JsonParser.parseString("""
                {"id":"test","maxLevel":125,"expRate":185}
                """).getAsJsonObject();
        assertThrows(IOException.class, () -> AdministrativeClassLevel.plan(UUID.randomUUID(), profile, master,
                AdministrativeProgress.parseLevel("99")));
        assertThrows(ArithmeticException.class, () -> AdministrativeClassLevel.plan(account, profile, master,
                AdministrativeProgress.parseLevel("+9223372036854775807")));
        master.addProperty("expRate", 8.5);
        assertThrows(IOException.class, () -> AdministrativeClassLevel.plan(account, profile, master,
                AdministrativeProgress.parseLevel("99")));
    }
}
