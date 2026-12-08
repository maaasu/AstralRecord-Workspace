package dev.astralrecord.dev2.feature.scripting;

import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.util.function.Consumer;
import org.graalvm.polyglot.Engine;

final class SpreadExplosionPilot implements ScriptGenerationPublisher.Loader<SpreadExplosionProgram> {
    static final ScriptRegistry.Key KEY = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, SpreadExplosionProgram.ID);
    private final CompiledDeclarationLoader<SpreadExplosionProgram> loader;

    SpreadExplosionPilot(Engine engine, GraalScriptRuntime.Limits limits, Consumer<GraalScriptRuntime> allocated) {
        loader = new CompiledDeclarationLoader<>(KEY, SpreadExplosionProgram.HOOK, engine, limits,
                allocated, SpreadExplosionProgram::parse);
    }

    @Override public SpreadExplosionProgram load(ScriptBundle bundle) throws Exception { return loader.load(bundle); }
}
