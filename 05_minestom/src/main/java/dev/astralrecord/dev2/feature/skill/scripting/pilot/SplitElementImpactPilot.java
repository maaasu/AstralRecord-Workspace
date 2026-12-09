package dev.astralrecord.dev2.feature.skill.scripting.pilot;

import dev.astralrecord.dev2.infrastructure.scripting.GraalScriptRuntime;
import dev.astralrecord.dev2.infrastructure.scripting.ScriptRegistry;
import java.util.function.Consumer;
import org.graalvm.polyglot.Engine;
import dev.astralrecord.dev2.feature.skill.scripting.program.SplitElementImpactProgram;
import dev.astralrecord.dev2.infrastructure.scripting.CompiledDeclarationLoader;
import dev.astralrecord.dev2.infrastructure.scripting.ScriptBundle;
import dev.astralrecord.dev2.infrastructure.scripting.ScriptGenerationPublisher;

public final class SplitElementImpactPilot implements ScriptGenerationPublisher.Loader<SplitElementImpactProgram> {
    public static final ScriptRegistry.Key KEY = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, SplitElementImpactProgram.ID);
    private final CompiledDeclarationLoader<SplitElementImpactProgram> loader;

    public SplitElementImpactPilot(Engine engine, GraalScriptRuntime.Limits limits, Consumer<GraalScriptRuntime> allocated) {
        loader = new CompiledDeclarationLoader<>(KEY, SplitElementImpactProgram.HOOK, engine, limits,
                allocated, SplitElementImpactProgram::parse);
    }

    @Override public SplitElementImpactProgram load(ScriptBundle bundle) throws Exception { return loader.load(bundle); }
}
