package dev.astralrecord.server.feature.skill.scripting.pilot;

import dev.astralrecord.server.infrastructure.scripting.GraalScriptRuntime;
import dev.astralrecord.server.infrastructure.scripting.ScriptRegistry;
import java.util.function.Consumer;
import org.graalvm.polyglot.Engine;
import dev.astralrecord.server.feature.skill.scripting.program.InheritanceMasteryProgram;
import dev.astralrecord.server.infrastructure.scripting.CompiledDeclarationLoader;
import dev.astralrecord.server.infrastructure.scripting.ScriptBundle;
import dev.astralrecord.server.infrastructure.scripting.ScriptGenerationPublisher;

/** 継承の心得の承認済みTypeScript宣言。ゲーム処理にはGraal実行環境を持ち込まない。 */
public final class InheritanceMasteryPilot implements ScriptGenerationPublisher.Loader<InheritanceMasteryProgram> {
    public static final ScriptRegistry.Key KEY = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, InheritanceMasteryProgram.ID);
    private final CompiledDeclarationLoader<InheritanceMasteryProgram> loader;

    public InheritanceMasteryPilot(Engine engine, GraalScriptRuntime.Limits limits, Consumer<GraalScriptRuntime> allocated) {
        loader = new CompiledDeclarationLoader<>(KEY, InheritanceMasteryProgram.HOOK, engine, limits,
                allocated, InheritanceMasteryProgram::parse);
    }

    @Override public InheritanceMasteryProgram load(ScriptBundle bundle) throws Exception {
        return loader.load(bundle);
    }
}
