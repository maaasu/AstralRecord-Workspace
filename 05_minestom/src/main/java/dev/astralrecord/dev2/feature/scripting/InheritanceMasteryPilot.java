package dev.astralrecord.dev2.feature.scripting;

import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.util.function.Consumer;
import org.graalvm.polyglot.Engine;

/** 継承の心得の承認済みTypeScript宣言。ゲーム処理にはGraal実行環境を持ち込まない。 */
final class InheritanceMasteryPilot implements ScriptGenerationPublisher.Loader<InheritanceMasteryProgram> {
    static final ScriptRegistry.Key KEY = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, InheritanceMasteryProgram.ID);
    private final CompiledDeclarationLoader<InheritanceMasteryProgram> loader;

    InheritanceMasteryPilot(Engine engine, GraalScriptRuntime.Limits limits, Consumer<GraalScriptRuntime> allocated) {
        loader = new CompiledDeclarationLoader<>(KEY, InheritanceMasteryProgram.HOOK, engine, limits,
                allocated, InheritanceMasteryProgram::parse);
    }

    @Override public InheritanceMasteryProgram load(ScriptBundle bundle) throws Exception {
        return loader.load(bundle);
    }
}
