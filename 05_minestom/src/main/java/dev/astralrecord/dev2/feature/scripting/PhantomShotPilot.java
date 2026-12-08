package dev.astralrecord.dev2.feature.scripting;

import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.util.function.Consumer;
import org.graalvm.polyglot.Engine;

/** 承認済みのファントムショット宣言を起動・更新時に一度読み込む。 */
final class PhantomShotPilot implements ScriptGenerationPublisher.Loader<PhantomShotProgram> {
    static final ScriptRegistry.Key KEY = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, PhantomShotProgram.ID);
    private final CompiledDeclarationLoader<PhantomShotProgram> loader;

    PhantomShotPilot(Engine engine, GraalScriptRuntime.Limits limits, Consumer<GraalScriptRuntime> allocated) {
        loader = new CompiledDeclarationLoader<>(KEY, PhantomShotProgram.HOOK, engine, limits,
                allocated, PhantomShotProgram::parse);
    }

    @Override public PhantomShotProgram load(ScriptBundle bundle) throws Exception {
        return loader.load(bundle);
    }
}
