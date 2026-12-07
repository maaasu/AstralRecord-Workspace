package dev.astralrecord.dev2.feature.scripting;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.graalvm.polyglot.Engine;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class PhantomArcherCurseWeavingGuestTest {
    private static final String ID = "phantom_archer_curse_weaving";
    private static final String HOOK = "compileCurseWeaving";
    private static final String SOUL = "phantom_archer_soul_pierce";
    private static final String ECLIPSE = "phantom_archer_eclipse_shot";

    @Test public void compiledGuestMatchesPaperAndMinestomMarkedHitPredicate() throws Exception {
        var property = System.getProperty("astralrecord.curseWeavingGuest");
        var source = property == null ? ScriptBundle.readBundled().entries().stream()
                .filter(entry -> ID.equals(entry.id())).findFirst().orElseThrow().source() : Files.readString(Path.of(property));
        var sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("curse-weaving-fixture",List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL,ID,sha,source)));
        var key = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL,ID);
        var limits = new GraalScriptRuntime.Limits(1,Duration.ofSeconds(8),Duration.ofSeconds(2),100_000,4096,4096);
        try (var engine = Engine.create()) {
            var runtime = new GraalBundleLoader(engine,limits,Map.of(ScriptRegistry.Kind.SKILL,Set.of(HOOK)),ignored -> {}).load(bundle);
            try {
                var data = JsonParser.parseString(runtime.invoke(key,HOOK,"{}").toCompletableFuture().get()).getAsJsonObject();
                assertEquals(1,data.get("version").getAsInt());
                assertEquals("beforeMarkedArrowDamage",data.get("phase").getAsString());
                assertEquals("addToPerMarkBeforeConditionMultiplier",data.get("order").getAsString());
                var parameter = data.getAsJsonObject("parameter");
                assertEquals("markBonusRatio",parameter.get("key").getAsString());
                assertEquals(.25,parameter.get("fallback").getAsDouble(),0);
                assertEquals(3,data.get("maxSharedMarks").getAsInt());
                var schemaActions = data.getAsJsonArray("actions");
                var rows = data.getAsJsonArray("eligible");
                assertEquals(2,schemaActions.size());
                assertEquals(2,rows.size());
                var actions = List.of(SOUL,ECLIPSE);
                for (int action = 0; action < actions.size(); action++) {
                    assertEquals(actions.get(action),schemaActions.get(action).getAsString());
                    var eligible = rows.get(action).getAsJsonArray();
                    assertEquals(8,eligible.size());
                    for (int bound = 0; bound <= 1; bound++) for (int marks = 0; marks <= 3; marks++) {
                        boolean expected = action == 0 && bound == 1 && marks > 0;
                        boolean accepted = eligible.get(bound * 4 + marks).getAsBoolean();
                        assertEquals(expected,accepted);
                        for (double restRatio : new double[]{.25,.43}) {
                            double base = 2.8, existingPerMark=.65;
                            for (boolean weaknessOrBlindness : new boolean[]{false,true}) {
                                double conditionMultiplier = action == 0 && weaknessOrBlindness ? 1.4 : 1;
                                double paper = (base + marks * (existingPerMark + (expected ? restRatio : 0))) * conditionMultiplier;
                                double compiled = (base + marks * (existingPerMark + (accepted ? restRatio : 0))) * conditionMultiplier;
                                assertEquals(paper,compiled,0);
                            }
                        }
                    }
                }
            } finally {
                runtime.close();
                runtime.termination().toCompletableFuture().get(10,TimeUnit.SECONDS);
            }
        }
    }
}
