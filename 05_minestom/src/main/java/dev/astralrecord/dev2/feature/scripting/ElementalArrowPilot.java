package dev.astralrecord.dev2.feature.scripting;

import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.util.function.Consumer;
import org.graalvm.polyglot.Engine;

final class ElementalArrowPilot implements ScriptGenerationPublisher.Loader<ElementalArrowProgram> {
    static final ScriptRegistry.Key FIRE_KEY = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, ElementalArrowProgram.FIRE_ID);
    static final ScriptRegistry.Key ICE_KEY = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, ElementalArrowProgram.ICE_ID);
    private final CompiledDeclarationLoader<ElementalArrowProgram> loader;

    ElementalArrowPilot(ScriptRegistry.Key key, Engine engine, GraalScriptRuntime.Limits limits,
                       Consumer<GraalScriptRuntime> allocated) {
        loader = new CompiledDeclarationLoader<>(key, ElementalArrowProgram.HOOK, engine, limits,
                allocated, json -> ElementalArrowProgram.parse(key.id(), json));
    }

    @Override public ElementalArrowProgram load(ScriptBundle bundle) throws Exception {
        return loader.load(bundle);
    }
}
