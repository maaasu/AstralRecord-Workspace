package dev.astralrecord.server.feature.skill.scripting.pilot;

import dev.astralrecord.server.infrastructure.scripting.GraalScriptRuntime;
import dev.astralrecord.server.infrastructure.scripting.ScriptRegistry;
import java.util.function.Consumer;
import org.graalvm.polyglot.Engine;
import dev.astralrecord.server.feature.skill.scripting.program.SpreadExplosionProgram;
import dev.astralrecord.server.infrastructure.scripting.CompiledDeclarationLoader;
import dev.astralrecord.server.infrastructure.scripting.ScriptBundle;
import dev.astralrecord.server.infrastructure.scripting.ScriptGenerationPublisher;

public final class SpreadExplosionPilot implements ScriptGenerationPublisher.Loader<SpreadExplosionProgram> {
    public static final ScriptRegistry.Key KEY = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, SpreadExplosionProgram.ID);
    private final CompiledDeclarationLoader<SpreadExplosionProgram> loader;

    public SpreadExplosionPilot(Engine engine, GraalScriptRuntime.Limits limits, Consumer<GraalScriptRuntime> allocated) {
        loader = new CompiledDeclarationLoader<>(KEY, SpreadExplosionProgram.HOOK, engine, limits,
                allocated, SpreadExplosionProgram::parse);
    }

    @Override public SpreadExplosionProgram load(ScriptBundle bundle) throws Exception { return loader.load(bundle); }
}
