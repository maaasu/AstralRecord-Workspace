package dev.astralrecord.dev2.feature.scripting;

import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.util.function.Consumer;
import org.graalvm.polyglot.Engine;

final class PhantomMarkArrowPilot implements ScriptGenerationPublisher.Loader<PhantomMarkArrowProgram> {
    static final ScriptRegistry.Key SHADOW = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, PhantomMarkArrowProgram.SHADOW);
    static final ScriptRegistry.Key SOUL = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, PhantomMarkArrowProgram.SOUL);

    private final CompiledDeclarationLoader<PhantomMarkArrowProgram> loader;

    PhantomMarkArrowPilot(ScriptRegistry.Key key, Engine engine, GraalScriptRuntime.Limits limits,
                         Consumer<GraalScriptRuntime> allocated) {
        loader = new CompiledDeclarationLoader<>(key, PhantomMarkArrowProgram.HOOK, engine, limits,
                allocated, declaration -> PhantomMarkArrowProgram.parse(key.id(), declaration));
    }

    @Override
    public PhantomMarkArrowProgram load(ScriptBundle bundle) throws Exception {
        return loader.load(bundle);
    }
}
