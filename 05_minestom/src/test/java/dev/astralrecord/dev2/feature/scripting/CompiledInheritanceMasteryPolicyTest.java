package dev.astralrecord.dev2.feature.scripting;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.graalvm.polyglot.Engine;
import org.junit.Assume;
import org.junit.Test;
import static org.junit.Assert.*;

public final class CompiledInheritanceMasteryPolicyTest {
    @Test public void readsTheBuiltDeclarationAndDisposesTheGuestBeforeReturningTheRules() throws Exception {
        String artifact = System.getProperty("astralrecord.test.inheritanceMasteryArtifact");
        Assume.assumeNotNull(artifact);
        var runtime = new AtomicReference<GraalScriptRuntime>();
        try (var engine = Engine.create()) {
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(5), Duration.ofSeconds(2),
                    100_000, 8192, 8192);
            var program = new InheritanceMasteryPilot(engine, limits, runtime::set)
                    .load(ScriptBundle.read(Path.of(artifact)));
            assertNotNull(runtime.get());
            assertTrue(runtime.get().termination().toCompletableFuture().isDone());
            var plan=program.resolve(JsonParser.parseString("""
                    {"normalAttackDamageMultiplier":0.5,"inheritedSkillDamageMultiplier":0.75,"inheritanceBuffs":[
                    {"buffId":"fixture_buff","sourceSkillId":"fixture_source","durationConsumptionTicks":600}]}
                    """).getAsJsonObject());
            assertEquals(.5, plan.normalBowDamageMultiplier(), 0);
            assertEquals(.75, plan.inheritedSkillDamageMultiplier(), 0);
            assertTrue(plan.rules().getFirst().consumeSourceSkillResources());
        }
    }
}
