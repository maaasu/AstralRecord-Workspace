package dev.astralrecord.dev2.feature.scripting;

import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.util.function.Consumer;
import org.graalvm.polyglot.Engine;

final class GroundTrapPilot implements ScriptGenerationPublisher.Loader<GroundTrapProgram> {
    static final ScriptRegistry.Key KEY = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, GroundTrapProgram.ID);
    private final CompiledDeclarationLoader<GroundTrapProgram> loader;

    GroundTrapPilot(Engine engine, GraalScriptRuntime.Limits limits, Consumer<GraalScriptRuntime> allocated) {
        loader = new CompiledDeclarationLoader<>(KEY, GroundTrapProgram.HOOK, engine, limits,
                allocated, GroundTrapProgram::parse);
    }

    @Override public GroundTrapProgram load(ScriptBundle bundle) throws Exception { return loader.load(bundle); }
}
