package dev.astralrecord.dev2.feature.playerclass;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.quest.service.QuestRewardProgress;
import java.io.IOException;
import java.util.UUID;
import org.junit.Test;
import static org.junit.Assert.*;

public class FieldDeathExperienceTest {
    private static final UUID ACCOUNT = new UUID(0L, 18L);

    @Test public void usesCurrentLevelProgressAndKeepsClassAndAccountVersion() throws Exception {
        long floor = QuestRewardProgress.playerThreshold(ACCOUNT, 17, false);
        var state = state(17, floor + 255);
        var loss = FieldDeathExperience.plan(ACCOUNT, state).orElseThrow();
        assertEquals(floor + 230, loss.get("totalExperience").getAsLong());
        assertEquals(17, loss.get("level").getAsInt());
        assertEquals(7, loss.get("expectedProgressVersion").getAsInt());
        assertEquals(8, loss.get("clientRevision").getAsInt());
        assertEquals("adventurer", loss.get("classId").getAsString());
        assertEquals(3, loss.get("classLevel").getAsInt());
        assertEquals(240, loss.get("classExperience").getAsLong());
        assertEquals(floor + 255, state.get("totalExperience").getAsLong());
    }

    @Test public void usesRebirthFloorAndNeverResetsRebirthOrHighestLevel() throws Exception {
        long floor = QuestRewardProgress.playerThreshold(ACCOUNT, 17, true);
        var state = state(17, floor + 19);
        state.addProperty("highestLevel", 34);
        state.addProperty("rebirthOriginalLevel", 34);
        state.addProperty("rebirthExperienceRemainder", 9);
        var loss = FieldDeathExperience.plan(ACCOUNT, state).orElseThrow();
        assertEquals(floor + 18, loss.get("totalExperience").getAsLong());
        assertFalse(loss.has("rebirthActive"));
        assertFalse(loss.has("rebirthExperienceRemainder"));
        assertFalse(loss.has("highestLevel"));
    }

    @Test public void neverLosesTheLevelAndSkipsAZeroBalance() throws Exception {
        long floor = QuestRewardProgress.playerThreshold(ACCOUNT, 5, false);
        assertTrue(FieldDeathExperience.plan(ACCOUNT, state(5, floor)).isEmpty());
        assertEquals(floor, FieldDeathExperience.plan(ACCOUNT, state(5, floor + 1)).orElseThrow()
                .get("totalExperience").getAsLong());
    }

    @Test public void rejectsAMismatchedAccountAndDoesNotOverflowLargeBalances() throws Exception {
        assertThrows(IOException.class, () -> FieldDeathExperience.plan(new UUID(0, 19), state(1, 100)));
        assertEquals(Long.MAX_VALUE - Long.MAX_VALUE / 10,
                FieldDeathExperience.plan(ACCOUNT, state(1, Long.MAX_VALUE)).orElseThrow()
                        .get("totalExperience").getAsLong());
    }

    private static JsonObject state(int level, long experience) {
        var state = new JsonObject();
        state.addProperty("uuid", ACCOUNT.toString());
        state.addProperty("level", level);
        state.addProperty("totalExperience", experience);
        state.addProperty("progressVersion", 7);
        state.addProperty("classId", "adventurer");
        state.addProperty("classLevel", 3);
        state.addProperty("classExperience", 240);
        return state;
    }
}
