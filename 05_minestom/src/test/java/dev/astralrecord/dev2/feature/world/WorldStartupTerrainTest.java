package dev.astralrecord.dev2.feature.world;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class WorldStartupTerrainTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test public void distinguishesMissingMasterFromIncompleteTerrainWithoutChangingWorldSelection() throws Exception {
        var root = folder.getRoot().toPath();
        var definitions = JsonParser.parseString("""
                [{"id":"arneria_island","baseWorldPath":"plugins/AstralRecord/worlds/overworld/arneria_island"}]
                """).getAsJsonArray();
        var before = Worlds.inspectStartupTerrain(root,definitions);
        assertEquals(List.of(new Worlds.MissingTravelWorld("arneria_island",Worlds.MissingWorldReason.TERRAIN),
                new Worlds.MissingTravelWorld("eriva_supercontinent",Worlds.MissingWorldReason.MASTER)),
                before.missingTravelWorlds());
        assertEquals(Worlds.availableWorlds(root,definitions),before.worldIds());

        var categorized = root.resolve("overworld/arneria_island");
        Files.createDirectories(categorized.resolve("dimensions/minecraft/overworld/region"));
        Files.createFile(categorized.resolve("level.dat"));
        var next = Worlds.inspectStartupTerrain(root,definitions);
        assertTrue(next.worldIds().contains("arneria_island"));
        assertEquals(List.of(new Worlds.MissingTravelWorld("eriva_supercontinent",Worlds.MissingWorldReason.MASTER)),
                next.missingTravelWorlds());
    }
    @Test public void flatBossTerrainIsAnArenaTemplateNotAStartupWorld() throws Exception {
        var root = folder.getRoot().toPath();
        var definitions = JsonParser.parseString("""
                [
                  {"id":"midgard_boss_savanna_field","worldType":"BOSS_FIELD","instanceEnabled":true,"baseWorldPath":"plugins/AstralRecord/worlds/boss_field/midgard_boss_savanna_field"},
                  {"id":"arneria_island","worldType":"OVERWORLD","baseWorldPath":"plugins/AstralRecord/worlds/overworld/arneria_island"}
                ]
                """).getAsJsonArray();
        for (var name : List.of("midgard_boss_savanna_field", "arneria_island")) {
            var flat = root.resolve(name);
            Files.createDirectories(flat.resolve("region"));
            Files.createFile(flat.resolve("level.dat"));
        }
        var startupWorlds = Worlds.availableWorlds(root, definitions);
        assertTrue(startupWorlds.contains("arneria_island"));
        assertFalse(startupWorlds.contains("midgard_boss_savanna_field"));
    }
}
