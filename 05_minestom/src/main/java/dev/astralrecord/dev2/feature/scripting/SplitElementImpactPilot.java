package dev.astralrecord.dev2.feature.scripting;

import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.util.function.Consumer;
import org.graalvm.polyglot.Engine;

final class SplitElementImpactPilot implements ScriptGenerationPublisher.Loader<SplitElementImpactProgram> {
    static final ScriptRegistry.Key KEY = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, SplitElementImpactProgram.ID);
    private final CompiledDeclarationLoader<SplitElementImpactProgram> loader;

    SplitElementImpactPilot(Engine engine, GraalScriptRuntime.Limits limits, Consumer<GraalScriptRuntime> allocated) {
        loader = new CompiledDeclarationLoader<>(KEY, SplitElementImpactProgram.HOOK, engine, limits,
                allocated, SplitElementImpactProgram::parse);
    }

    @Override public SplitElementImpactProgram load(ScriptBundle bundle) throws Exception { return loader.load(bundle); }
}
