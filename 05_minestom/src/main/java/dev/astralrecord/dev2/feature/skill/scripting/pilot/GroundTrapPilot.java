package dev.astralrecord.dev2.feature.skill.scripting.pilot;

import dev.astralrecord.dev2.infrastructure.scripting.GraalScriptRuntime;
import dev.astralrecord.dev2.infrastructure.scripting.ScriptRegistry;
import java.util.function.Consumer;
import org.graalvm.polyglot.Engine;
import dev.astralrecord.dev2.feature.skill.scripting.program.GroundTrapProgram;
import dev.astralrecord.dev2.infrastructure.scripting.CompiledDeclarationLoader;
import dev.astralrecord.dev2.infrastructure.scripting.ScriptBundle;
import dev.astralrecord.dev2.infrastructure.scripting.ScriptGenerationPublisher;

public final class GroundTrapPilot implements ScriptGenerationPublisher.Loader<GroundTrapProgram> {
    public static final ScriptRegistry.Key KEY = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, GroundTrapProgram.ID);
    private final CompiledDeclarationLoader<GroundTrapProgram> loader;

    public GroundTrapPilot(Engine engine, GraalScriptRuntime.Limits limits, Consumer<GraalScriptRuntime> allocated) {
        loader = new CompiledDeclarationLoader<>(KEY, GroundTrapProgram.HOOK, engine, limits,
                allocated, GroundTrapProgram::parse);
    }

    @Override public GroundTrapProgram load(ScriptBundle bundle) throws Exception { return loader.load(bundle); }
}
