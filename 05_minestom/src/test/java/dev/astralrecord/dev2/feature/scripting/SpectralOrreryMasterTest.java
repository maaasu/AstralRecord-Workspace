package dev.astralrecord.dev2.feature.scripting;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.assertThrows;

public class SpectralOrreryMasterTest {
    private static final String GOOD = """
            {"id":"wizard_spectral_orrery","implementationId":"wizard_spectral_orrery","passive":{"bindRequired":true},
             "resourceType":"MANA","resourceCost":12,"cooldownTicks":160,"castTimeTicks":0,"maxLevel":5,
             "params":{"damageRatio":0.4,"radius":2.5,"range":24,"maxTargets":3,"chainWindowTicks":200},
             "levels":[{"level":2,"paramDeltas":{"damageRatio":0.05}},{"level":3,"paramDeltas":{"damageRatio":0.05}},
                       {"level":4,"paramDeltas":{"damageRatio":0.05}},{"level":5,"paramDeltas":{"damageRatio":0.05}}]}
            """;

    @Test public void rejectsInvalidMasterAndResolvedLevelBeforePublication() throws IOException {
        validate(GOOD);
        validate(GOOD.replace("\"resourceCost\":12","\"resourceCost\":100")
                .replace("\"cooldownTicks\":160","\"cooldownTicks\":40"));
        for (String bad : List.of(GOOD.replace("MANA","ENERGY"),GOOD.replace("\"resourceCost\":12","\"resourceCost\":0"),
                GOOD.replace("\"cooldownTicks\":160","\"cooldownTicks\":39"),
                GOOD.replace("\"cooldownTicks\":160","\"cooldownTicks\":160.5"),
                GOOD.replace("\"chainWindowTicks\":200","\"chainWindowTicks\":401"),
                GOOD.replace("\"maxTargets\":3","\"maxTargets\":\"3\""),
                GOOD.replace("\"damageRatio\":0.05","\"damageRatio\":2"),
                GOOD.replace("\"level\":2","\"level\":2,\"resourceCostDelta\":100"),
                GOOD.replace("\"level\":2","\"level\":2,\"cooldownTicksDelta\":-140"))) {
            assertThrows(IOException.class,() -> validate(bad));
        }
    }

    private static void validate(String json) throws IOException {
        SpectralOrreryProgram.validateMaster(JsonParser.parseString(json).getAsJsonObject());
    }
}
