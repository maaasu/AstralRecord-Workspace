package dev.astralrecord.dev2.feature.playerclass;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.quest.service.QuestRewardProgress;
import java.io.IOException;
import java.util.UUID;
import org.junit.Test;

public class AdministrativeProgressTest {
    private static final UUID ACCOUNT = UUID.fromString("34567abc-0000-4000-8000-000000000001");

    @Test
    public void levelSetsStartExperienceClearsRebirthAndPreservesClassAndHighestLevel() throws Exception {
        var source = state();
        source.addProperty("rebirthOriginalLevel", 15);
        source.addProperty("rebirthExperienceRemainder", 42);
        var plan = AdministrativeProgress.level(ACCOUNT, source, AdministrativeProgress.parseLevel("+3"));
        assertEquals(7, plan.level());
        assertEquals(4, plan.previousLevel());
        assertEquals(QuestRewardProgress.playerThreshold(ACCOUNT, 7, false), plan.experience());
        var section = plan.snapshot();
        assertEquals(20, section.get("highestLevel").getAsInt());
        assertFalse(section.get("rebirthActive").getAsBoolean());
        assertEquals(0, section.get("rebirthExperienceRemainder").getAsInt());
        assertEquals(9, section.get("expectedProgressVersion").getAsInt());
        assertEquals(10, section.get("clientRevision").getAsLong());
        assertEquals("hunter", section.get("classId").getAsString());
        assertEquals(6, section.get("classLevel").getAsInt());
        assertEquals(340, section.get("classExperience").getAsLong());
        assertFalse(section.has("classProgresses"));
    }

    @Test
    public void levelClampsButRejectsMalformedAndRelativeOverflow() throws Exception {
        assertEquals(1, AdministrativeProgress.level(ACCOUNT, state(), AdministrativeProgress.parseLevel("-999")).level());
        assertEquals(100, AdministrativeProgress.level(ACCOUNT, state(), AdministrativeProgress.parseLevel("999")).level());
        assertThrows(ArithmeticException.class, () -> AdministrativeProgress.level(ACCOUNT, state(),
                AdministrativeProgress.parseLevel("+9223372036854775807")));
        assertThrows(NumberFormatException.class, () -> AdministrativeProgress.parseLevel("5.2"));
        assertThrows(NumberFormatException.class, () -> AdministrativeProgress.parseExperience("0"));
        assertThrows(NumberFormatException.class, () -> AdministrativeProgress.parseExperience("-1"));
        assertThrows(NumberFormatException.class, () -> AdministrativeProgress.parseExperience("2147483648"));
    }

    @Test
    public void experienceRaisesPlayerLevelWithoutClassExperienceAndValidatesOwnerAndVersion() throws Exception {
        var source = state();
        long next = QuestRewardProgress.playerThreshold(ACCOUNT, 5, false);
        source.addProperty("totalExperience", next - 50);
        var plan = AdministrativeProgress.experience(ACCOUNT, source, AdministrativeProgress.parseExperience("50"));
        assertEquals(5, plan.level());
        assertEquals(next, plan.experience());
        assertEquals(340, plan.snapshot().get("classExperience").getAsLong());
        assertFalse(plan.snapshot().has("classProgresses"));
        assertFalse(plan.snapshot().has("rebirthActive"));
        assertThrows(IOException.class, () -> AdministrativeProgress.experience(UUID.randomUUID(), source, 50));
        source.addProperty("progressVersion", 9.5);
        assertThrows(IOException.class, () -> AdministrativeProgress.experience(ACCOUNT, source, 50));
    }

    @Test
    public void rebirthConvertsOnlyEligibleExperienceAndRetainsOverflowInOrdinaryCurve() throws Exception {
        var source = state();
        source.addProperty("rebirthOriginalLevel", 5);
        source.addProperty("rebirthExperienceRemainder", 70);
        source.addProperty("totalExperience", QuestRewardProgress.playerThreshold(ACCOUNT, 5, true) - 40);
        var mid = AdministrativeProgress.experience(ACCOUNT, source, 30);
        assertEquals(1, mid.expPoints());
        assertTrue(mid.snapshot().get("rebirthActive").getAsBoolean());
        assertEquals(0, mid.snapshot().get("rebirthExperienceRemainder").getAsInt());
        var complete = AdministrativeProgress.experience(ACCOUNT, source, 200);
        assertTrue(complete.rebirthCompleted());
        assertEquals(1, complete.expPoints());
        assertEquals(5, complete.level());
        assertEquals(QuestRewardProgress.playerThreshold(ACCOUNT, 5, false) + 160, complete.experience());
        assertFalse(complete.snapshot().get("rebirthActive").getAsBoolean());
        assertEquals(0, complete.snapshot().get("rebirthExperienceRemainder").getAsInt());
    }

    private static JsonObject state() {
        var state = new JsonObject();
        state.addProperty("uuid", ACCOUNT.toString());
        state.addProperty("progressVersion", 9);
        state.addProperty("level", 4);
        state.addProperty("highestLevel", 20);
        state.addProperty("totalExperience", QuestRewardProgress.playerThreshold(ACCOUNT, 4, false));
        state.addProperty("classId", "hunter");
        state.addProperty("classLevel", 6);
        state.addProperty("classExperience", 340);
        return state;
    }
}
