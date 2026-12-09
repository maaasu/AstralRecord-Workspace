package dev.astralrecord.dev2.feature.skill.scripting.pilot;

import dev.astralrecord.dev2.infrastructure.scripting.GraalScriptRuntime;
import dev.astralrecord.dev2.infrastructure.scripting.ScriptRegistry;
import java.util.function.Consumer;
import org.graalvm.polyglot.Engine;
import dev.astralrecord.dev2.feature.skill.scripting.program.SpreadExplosionProgram;
import dev.astralrecord.dev2.infrastructure.scripting.CompiledDeclarationLoader;
import dev.astralrecord.dev2.infrastructure.scripting.ScriptBundle;
import dev.astralrecord.dev2.infrastructure.scripting.ScriptGenerationPublisher;

public final class SpreadExplosionPilot implements ScriptGenerationPublisher.Loader<SpreadExplosionProgram> {
    public static final ScriptRegistry.Key KEY = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, SpreadExplosionProgram.ID);
    private final CompiledDeclarationLoader<SpreadExplosionProgram> loader;

    public SpreadExplosionPilot(Engine engine, GraalScriptRuntime.Limits limits, Consumer<GraalScriptRuntime> allocated) {
        loader = new CompiledDeclarationLoader<>(KEY, SpreadExplosionProgram.HOOK, engine, limits,
                allocated, SpreadExplosionProgram::parse);
    }

    @Override public SpreadExplosionProgram load(ScriptBundle bundle) throws Exception { return loader.load(bundle); }
}
