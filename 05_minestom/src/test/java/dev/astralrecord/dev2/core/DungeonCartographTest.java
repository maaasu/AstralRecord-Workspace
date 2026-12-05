package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.feature.challenge.ChallengeRuns.MapCorridor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.item.Material;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class DungeonCartographTest {
    @Test public void mixedSlotUsesPaperNorthEastOpenSouthClosedIcon() {
        var process = MinecraftServer.updateProcess();
        try {
            var icon = DungeonCartograph.corridorIcon(new MapCorridor(0, 12, 3, 4), "通路");
            assertEquals(Material.WHITE_STAINED_GLASS_PANE, icon.material());
            assertEquals(910145f, icon.get(DataComponents.CUSTOM_MODEL_DATA).floats().getFirst(), 0f);
        } finally {
            process.stop();
        }
    }
}
