package dev.astralrecord.dev2.feature.scripting;

import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.graalvm.polyglot.Engine;

/** 移植候補の単独ステージング。契約が成立しなければ出版せず、戦闘に未接続。 */
public final class PaladinDefensePilot implements ScriptGenerationPublisher.Loader<PassiveDefenseProgram> {
    public static final ScriptRegistry.Key KEY = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, "paladin_defense_conversion");
    private static final String HOOK = "compileDefense";
    private final GraalBundleLoader loader;

    public PaladinDefensePilot(Engine engine, GraalScriptRuntime.Limits limits) {
        loader = new GraalBundleLoader(engine, limits, Map.of(ScriptRegistry.Kind.SKILL, Set.of(HOOK)));
    }

    /** 公開候補だけを処理する。戦闘tickやキャラクター状態を持つスレッドでは呼ばない。 */
    @Override public PassiveDefenseProgram load(ScriptBundle bundle) throws Exception {
        if (bundle.entries().size() != 1) throw new IOException("Expected a bundle containing only the defense pilot");
        var entry = bundle.entries().getFirst();
        if (entry.kind() != ScriptBundle.Kind.SKILL || !entry.id().equals(KEY.id()))
            throw new IOException("Defense pilot entry is absent");
        var runtime = loader.load(bundle);
        try (runtime) {
            var json = runtime.invoke(KEY, HOOK, "{}").toCompletableFuture().get();
            return PassiveDefenseProgram.parse(json);
        } finally {
            runtime.termination().toCompletableFuture().get(10, TimeUnit.SECONDS);
        }
    }
}
