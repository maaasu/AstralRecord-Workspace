package dev.astralrecord.dev2.feature.skill.scripting.pilot;

import dev.astralrecord.dev2.infrastructure.scripting.GraalScriptRuntime;
import dev.astralrecord.dev2.infrastructure.scripting.ScriptRegistry;
import java.util.function.Consumer;
import org.graalvm.polyglot.Engine;
import dev.astralrecord.dev2.feature.skill.scripting.program.PhantomMarkArrowProgram;
import dev.astralrecord.dev2.infrastructure.scripting.CompiledDeclarationLoader;
import dev.astralrecord.dev2.infrastructure.scripting.ScriptBundle;
import dev.astralrecord.dev2.infrastructure.scripting.ScriptGenerationPublisher;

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
