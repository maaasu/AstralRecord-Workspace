package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.Test;

public class SeleneaSupportHudTest {
    @Test public void legacyCountdownKeepsAllFourRoleNamesAndExpiredRolesVisiblyMarked() throws Exception {
        var root=Files.isDirectory(Path.of("config","lang"))?Path.of("."):Path.of("05_minestom");
        var dictionary=MessageCatalog.load(root,"selenea","P_7682","P_7751");
        var frame=new SeleneaSupportCountdown.Frame(1,10,.05f,true,List.of());
        var result=SeleneaSupportHud.title(dictionary,"ja",frame,Set.of(SeleneaSupportWaves.Role.MERCY));
        var plain=PlainTextComponentSerializer.plainText().serialize(result);
        assertEquals("写本守 1/4 封護 月癒 烈怒 慈癒 爆発まで 10秒",plain);
        assertTrue(net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacyAmpersand()
                .serialize(result).contains("&m封護"));
    }
}
