package dev.astralrecord.dev2.feature.skill.scripting.pilot;

import dev.astralrecord.dev2.infrastructure.scripting.GraalScriptRuntime;
import dev.astralrecord.dev2.infrastructure.scripting.ScriptRegistry;
import java.util.function.Consumer;
import org.graalvm.polyglot.Engine;
import dev.astralrecord.dev2.feature.skill.scripting.program.PhantomShotProgram;
import dev.astralrecord.dev2.infrastructure.scripting.CompiledDeclarationLoader;
import dev.astralrecord.dev2.infrastructure.scripting.ScriptBundle;
import dev.astralrecord.dev2.infrastructure.scripting.ScriptGenerationPublisher;

/** 承認済みのファントムショット宣言を起動・更新時に一度読み込む。 */
public final class PhantomShotPilot implements ScriptGenerationPublisher.Loader<PhantomShotProgram> {
    public static final ScriptRegistry.Key KEY = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, PhantomShotProgram.ID);
    private final CompiledDeclarationLoader<PhantomShotProgram> loader;

    public PhantomShotPilot(Engine engine, GraalScriptRuntime.Limits limits, Consumer<GraalScriptRuntime> allocated) {
        loader = new CompiledDeclarationLoader<>(KEY, PhantomShotProgram.HOOK, engine, limits,
                allocated, PhantomShotProgram::parse);
    }

    @Override public PhantomShotProgram load(ScriptBundle bundle) throws Exception {
        return loader.load(bundle);
    }
}
