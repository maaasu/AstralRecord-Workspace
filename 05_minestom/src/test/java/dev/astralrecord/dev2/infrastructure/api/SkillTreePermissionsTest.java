package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class SkillTreePermissionsTest {
    @Rule public final TemporaryFolder directory = new TemporaryFolder();

    @Test public void appliesPaperBudgetsAndClassAncestryBeforeGrantingSkills() throws IOException {
        var state = object("""
                {"unlockedNodes":[{"nodeId":"1"},{"nodeId":"2"},{"nodeId":"12"},
                  {"nodeId":"21"},{"nodeId":"22"},{"nodeId":"24","consumedClassId":"advanced"},
                  {"nodeId":"26"},{"nodeId":"28"},{"nodeId":"29"},{"nodeId":"removed"}]}
                """);
        var options = new JsonObject();
        var permissions = new SkillTreePermissions(definition(), options);
        assertEquals(5, permissions.initialPoints().passive());
        assertEquals(4, permissions.initialPoints().classPoints());
        var progress = progress();
        assertEquals(Set.of("starter", "from-highest-level", "from-parent-class", "from-chosen-class"),
                permissions.unlockedSkills(state, progress));

        options.addProperty("initial_passive_points", 6);
        options.addProperty("initial_class_points", 5);
        assertEquals(6, new SkillTreePermissions(definition(), options).initialPoints().passive());
        assertEquals(5, new SkillTreePermissions(definition(), options).initialPoints().classPoints());
        assertEquals(Set.of("starter", "from-highest-level", "passive-overflow", "from-parent-class",
                        "class-overflow", "from-chosen-class"),
                new SkillTreePermissions(definition(), options).unlockedSkills(state, progress));
        options.addProperty("initial_class_points", -1);
        assertThrows(IOException.class, () -> new SkillTreePermissions(definition(), options));
    }

    @Test public void requiresCurrentGenerationAndExactLeaseToUseUnlockedNodes() throws IOException {
        var config = directory.getRoot().toPath();
        CharacterRuntimeFixtureTest.writeConfig(config, definition().toString());
        var fixture = new CharacterRuntimeFixtureTest.Server();
        var state = new AtomicReference<>("current");
        var player = UUID.randomUUID();
        var account = UUID.randomUUID();
        var runtime = new CharacterRuntime(config, "Dev2", (method, path, body, headers) -> {
            if (!path.equals("account-skilltree/" + account)) return fixture.request(method, path, body, headers);
            var unlocked = object("{\"unlockedNodes\":[{\"nodeId\":\"1\"}]}");
            unlocked.addProperty("accountId", account.toString());
            if ("legacy".equals(state.get())) unlocked.add("definitionGenerationId", JsonNull.INSTANCE);
            else unlocked.addProperty("definitionGenerationId", "current".equals(state.get())
                    ? headers.get("X-SkillTree-Generation") : "stale");
            return unlocked;
        }, System::nanoTime);
        try {
            runtime.start();
            UUID first = runtime.open(player, account);
            assertEquals(Set.of("starter"), runtime.skillPermissions(player, account, first, progress()));
            assertEquals(Set.of(), runtime.skillPermissions(UUID.randomUUID(), account, first, progress()));
            assertEquals(Set.of(), runtime.skillPermissions(player, account, UUID.randomUUID(), progress()));
            runtime.close(account, first);
            assertEquals(Set.of(), runtime.skillPermissions(player, account, first, progress()));

            state.set("legacy");
            UUID legacy = runtime.open(player, account);
            assertEquals(Set.of(), runtime.skillPermissions(player, account, legacy, progress()));
            runtime.close(account, legacy);

            state.set("stale");
            assertThrows(IOException.class, () -> runtime.open(player, account));
        } finally {
            runtime.stop();
        }
    }

    private static JsonObject definition() {
        var result = object("""
                {"classes":{
                  "advanced":{"unlockClassLevel":[{"classId":"adventurer"},{"classId":"mage"}]},
                  "mage":{"unlockClassLevel":[{"classId":"advanced"}]}}}
                """);
        var nodes = new JsonArray();
        nodes.add(node("1", "PASSIVE_POINT", 0, null, 0, "starter"));
        nodes.add(node("2", "PASSIVE_POINT", 5, null, 0, "from-highest-level"));
        nodes.add(node("12", "PASSIVE_POINT", 4, null, 0, "passive-overflow"));
        nodes.add(node("21", "CLASS_POINT", 4, "adventurer", 0, "from-parent-class"));
        nodes.add(node("22", "CLASS_POINT", 3, "adventurer", 0, "class-overflow"));
        nodes.add(node("24", "CLASS_POINT", 1, "mage", 0, "from-chosen-class"));
        nodes.add(node("26", "CLASS_POINT", 4, "mage", 0, "no-registered-class"));
        nodes.add(node("28", "CLASS_POINT", 0, "external", 0, "wrong-class"));
        nodes.add(node("29", "CLASS_POINT", 0, null, 3, "needs-current-level"));
        result.add("nodes", nodes);
        return result;
    }

    private static JsonObject node(String id, String points, int cost, String requiredClass, int level, String skill) {
        var node = object("""
                {"nodeId":"%s","pointType":"%s","pointCost":%d,"unlockCondition":{"playerLevel":%d},
                  "effects":[{"type":"skill","skillId":"%s"}]}
                """.formatted(id, points, cost, level, skill));
        node.getAsJsonObject("unlockCondition").addProperty("classId", requiredClass);
        return node;
    }

    private static JsonObject progress() {
        return object("""
                {"level":2,"highestLevel":4,"classId":"advanced","classLevel":1,
                  "classProgresses":[{"classId":"adventurer","level":2}]}
                """);
    }

    private static JsonObject object(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }
}
