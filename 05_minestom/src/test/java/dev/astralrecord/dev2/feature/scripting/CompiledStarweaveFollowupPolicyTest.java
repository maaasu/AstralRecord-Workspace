package dev.astralrecord.dev2.feature.scripting;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import org.graalvm.polyglot.Engine;
import org.junit.Test;

import static org.junit.Assert.*;

public class CompiledStarweaveFollowupPolicyTest {
    private static JsonObject master() {
        return JsonParser.parseString("""
            {"schemaVersion":1,"id":"archer_starweave_followup","implementationId":"archer_starweave_followup",
             "maxLevel":5,"resourceType":"ENERGY","resourceCost":0,"cooldownTicks":120,"passive":{"bindRequired":true},
             "params":{"range":30,"flightTicks":6,"followupRatio":0.8,"comboBonusRatio":0.4},
             "levels":[{"level":2,"paramDeltas":{"followupRatio":0.1}},{"level":3,"paramDeltas":{"followupRatio":0.1}},
               {"level":4,"paramDeltas":{"followupRatio":0.1}},{"level":5,"paramDeltas":{"followupRatio":0.1}}]}
            """).getAsJsonObject();
    }

    private static StarweaveFollowupProgram load() throws Exception {
        String artifact = System.getProperty("astralrecord.test.starweaveArtifact");
        org.junit.Assume.assumeTrue("an independently generated Starweave artifact is required", artifact != null);
        var bundle = ScriptBundle.read(Path.of(artifact));
        try (var engine = Engine.create()) {
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(5), Duration.ofSeconds(2), 100_000, 4096, 4096);
            return new StarweaveFollowupPilot(engine, limits, ignored -> {}).load(bundle);
        }
    }

    @Test public void approvedGuestUsesCurrentRestRatiosAtAllRanks() throws Exception {
        var program = load();
        var master = master();
        program.validateMaster(master);
        var def = new SkillDefinition(master);
        var first = program.resolve(def.resolve(new CharacterState.Skill(StarweaveFollowupProgram.ID, 1), ignored -> null));
        var last = program.resolve(def.resolve(new CharacterState.Skill(StarweaveFollowupProgram.ID, 5), ignored -> null));
        assertNotNull(first);
        assertNotNull(last);
        assertEquals(0.8d, first.ratio(false, false), 1e-12);
        assertEquals(1.2d, first.ratio(true, true), 1e-12);
        assertEquals(1.2d, last.ratio(false, false), 1e-12);
        assertEquals(1.6d, last.ratio(false, true), 1e-12);
        assertEquals(6, first.flightTicks());
        assertEquals(2, first.frameIntervalTicks());
        assertEquals(120, first.cooldownTicks());
    }

    @Test public void malformedRestIsRejectedWithoutJavaFallback() throws Exception {
        var program = load();
        var invalid = master();
        invalid.addProperty("resourceCost", 1);
        assertThrows(IOException.class, () -> program.validateMaster(invalid));
        var unknown = master();
        unknown.getAsJsonObject("params").addProperty("range", "30");
        assertThrows(IOException.class, () -> program.validateMaster(unknown));
        var late = master();
        late.addProperty("cooldownTicks", 100);
        assertThrows(IOException.class, () -> program.validateMaster(late));
    }
}
