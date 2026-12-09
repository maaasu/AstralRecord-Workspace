package dev.astralrecord.server.feature.skill.scripting.pilot;

import dev.astralrecord.server.infrastructure.scripting.GraalScriptRuntime;
import dev.astralrecord.server.infrastructure.scripting.ScriptRegistry;
import java.util.function.Consumer;
import org.graalvm.polyglot.Engine;
import dev.astralrecord.server.feature.skill.scripting.program.PhantomMarkArrowProgram;
import dev.astralrecord.server.infrastructure.scripting.CompiledDeclarationLoader;
import dev.astralrecord.server.infrastructure.scripting.ScriptBundle;
import dev.astralrecord.server.infrastructure.scripting.ScriptGenerationPublisher;

public final class PhantomMarkArrowPilot implements ScriptGenerationPublisher.Loader<PhantomMarkArrowProgram> {
    public static final ScriptRegistry.Key SHADOW = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, PhantomMarkArrowProgram.SHADOW);
    public static final ScriptRegistry.Key SOUL = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, PhantomMarkArrowProgram.SOUL);

    private final CompiledDeclarationLoader<PhantomMarkArrowProgram> loader;

    public PhantomMarkArrowPilot(ScriptRegistry.Key key, Engine engine, GraalScriptRuntime.Limits limits,
                         Consumer<GraalScriptRuntime> allocated) {
        loader = new CompiledDeclarationLoader<>(key, PhantomMarkArrowProgram.HOOK, engine, limits,
                allocated, declaration -> PhantomMarkArrowProgram.parse(key.id(), declaration));
    }

    @Override
    public PhantomMarkArrowProgram load(ScriptBundle bundle) throws Exception {
        return loader.load(bundle);
    }
}
