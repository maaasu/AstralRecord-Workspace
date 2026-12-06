package dev.astralrecord.dev2.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;
import static org.junit.Assert.*;

public class NavigationNpcActionsTest {
    @Test public void mapsOnlyKnownPublicRoutesFromTheSpecifiedInput() {
        assertEquals(NavigationNpcActions.Action.SKILL_TREE, NavigationNpcActions.resolve(npc("skilltree"), "rightClick"));
        assertEquals(NavigationNpcActions.Action.SKILL_TREE_BACK, NavigationNpcActions.resolve(npc("skilltree back"), "rightClick"));
        assertEquals(NavigationNpcActions.Action.GUIDE, NavigationNpcActions.resolve(npc("menu guide"), "rightClick"));
        assertEquals(NavigationNpcActions.Action.SERVER_RECORD, NavigationNpcActions.resolve(npc("serverrecord"), "rightClick"));
        assertNull(NavigationNpcActions.resolve(npc("skilltree"), "leftClick"));
        assertNull(NavigationNpcActions.resolve(npc("serverrecord remove leaderboard"), "rightClick"));
        assertNull(NavigationNpcActions.resolve(npc("menu storage"), "rightClick"));
    }

    private static JsonObject npc(String command) {
        return JsonParser.parseString("""
                {"interactions":{"rightClick":[{"id":"command","params":{"command":"%s"}}]}}
                """.formatted(command)).getAsJsonObject();
    }
}
