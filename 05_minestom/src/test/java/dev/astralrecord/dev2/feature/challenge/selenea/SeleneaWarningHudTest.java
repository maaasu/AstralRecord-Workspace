package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;

public class SeleneaWarningHudTest {
    @Test public void legacyTextPreservesWaveDirectionSealNumbersAndCueNames() throws Exception {
        Path root=Files.isDirectory(Path.of("config","lang"))?Path.of("."):Path.of("05_minestom");
        var messages=MessageCatalog.load(root,"selenea","P_7731","P_7656");
        var area=new SeleneaAttackArea(SeleneaAttackArea.Shape.INNER,UUID.randomUUID(),new Vec(0,64,0),new Vec(1,0,0),List.of(),18,false);
        var ultimate=new SeleneaEncounter.Warning(SeleneaCadence.Move.ULTIMATE,10,110,area,List.of(),new SeleneaCadence.Wave(3,1));
        var text=PlainTextComponentSerializer.plainText();
        var none=SeleneaWarningHud.SealProgress.EMPTY;
        assertEquals("月蝕大術 2/6波 | 外側へ移動",text.serialize(SeleneaWarningHud.title(messages,"ja",ultimate,2,none)));
        assertEquals(BossBar.Color.RED,SeleneaWarningHud.color(ultimate.move()));
        assertEquals(.5f,SeleneaWarningHud.progress(ultimate,60),0);
        assertEquals("minecraft:block.bell.use",SeleneaWarningHud.cues(ultimate).getFirst().name().asString());
        assertEquals(.6f,SeleneaWarningHud.cues(ultimate).getFirst().pitch(),0);
        var seals=new SeleneaEncounter.Warning(SeleneaCadence.Move.SEALS,0,220,area,List.of(),null);
        assertTrue(text.serialize(SeleneaWarningHud.title(messages,"en",seals,1,new SeleneaWarningHud.SealProgress(1,2,50)))
                .contains("封頁 1/2 紫の文字が舞う輪でスニークを1.5秒 保持 50%"));
    }
}
