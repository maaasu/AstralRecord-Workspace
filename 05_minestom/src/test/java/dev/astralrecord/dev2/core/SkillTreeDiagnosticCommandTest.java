package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.feature.skilltree.view.SkillTreeDisplays.Diagnostic;
import dev.astralrecord.dev2.feature.skilltree.view.SkillTreeDisplays.DiagnosticState;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.nio.file.Path;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.Test;

public final class SkillTreeDiagnosticCommandTest {
    @Test public void distinguishesDisabledOutsideAndStillLoadingWithoutClaimingAView() throws Exception {
        assertTrue(line(null).contains("表示が無効"));
        assertTrue(line(new Diagnostic(DiagnosticState.OUTSIDE, 0, 0, 0, 0, 0, false)).contains("入ってから"));
        assertTrue(line(new Diagnostic(DiagnosticState.WAITING, 0, 0, 0, 0, 0, false)).contains("準備中"));
    }

    @Test public void differentiatesJavaSentDisplaysFromBedrockCandidatesNotNativeRendering() throws Exception {
        assertTrue(line(new Diagnostic(DiagnosticState.READY, 7, 5, 23, 13, 3, false))
                .contains("ノード 7、ラベル 5、エッジ表示 13/23、ビーコン 3"));
        assertTrue(line(new Diagnostic(DiagnosticState.READY, 7, 5, 23, 0, 3, true))
                .contains("粒子エッジ候補 23（上限16）、ビーコン 3。端末の描画は未判定。"));
    }

    private static String line(Diagnostic value) throws Exception {
        var messages = MessageCatalog.load(Path.of("."), "");
        return PlainTextComponentSerializer.plainText().serialize(SkillTreeDiagnosticCommand.describe(messages, "ja", value));
    }
}
