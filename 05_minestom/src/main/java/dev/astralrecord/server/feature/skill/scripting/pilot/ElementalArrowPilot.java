package dev.astralrecord.server.feature.skill.scripting.pilot;

import dev.astralrecord.server.infrastructure.scripting.GraalScriptRuntime;
import dev.astralrecord.server.infrastructure.scripting.ScriptRegistry;
import java.util.function.Consumer;
import org.graalvm.polyglot.Engine;
import dev.astralrecord.server.feature.skill.scripting.program.ElementalArrowProgram;
import dev.astralrecord.server.infrastructure.scripting.CompiledDeclarationLoader;
import dev.astralrecord.server.infrastructure.scripting.ScriptBundle;
import dev.astralrecord.server.infrastructure.scripting.ScriptGenerationPublisher;

public final class ElementalArrowPilot implements ScriptGenerationPublisher.Loader<ElementalArrowProgram> {
    public static final ScriptRegistry.Key FIRE_KEY = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, ElementalArrowProgram.FIRE_ID);
    public static final ScriptRegistry.Key ICE_KEY = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, ElementalArrowProgram.ICE_ID);
    private final CompiledDeclarationLoader<ElementalArrowProgram> loader;

    public ElementalArrowPilot(ScriptRegistry.Key key, Engine engine, GraalScriptRuntime.Limits limits,
                       Consumer<GraalScriptRuntime> allocated) {
        loader = new CompiledDeclarationLoader<>(key, ElementalArrowProgram.HOOK, engine, limits,
                allocated, json -> ElementalArrowProgram.parse(key.id(), json));
    }

    @Override public ElementalArrowProgram load(ScriptBundle bundle) throws Exception {
        return loader.load(bundle);
    }
}
