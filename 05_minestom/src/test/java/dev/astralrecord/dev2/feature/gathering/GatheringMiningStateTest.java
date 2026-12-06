package dev.astralrecord.dev2.feature.gathering;

import org.junit.Test;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import static org.junit.Assert.*;

public final class GatheringMiningStateTest {
    @Test public void usesSharedHpAndEmitsACompletionOnlyOnceForDistinctContributors() {
        var state = new GatheringMiningState(6, 1, Set.of("HOE"));
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        var aTool = tool(" hoe ", 1, 2);
        var bTool = tool("HOE", 1, 2);
        assertEquals(4, state.start(a, aTool, 10, true).remaining());
        assertEquals(GatheringMiningState.Status.ACTIVE, state.start(a, aTool, 11, true).status());
        assertEquals(2, state.start(b, bTool, 11, true).remaining());
        assertEquals(2, state.pulse(a, aTool, 17, true).remaining());
        var result = state.pulse(a, aTool, 18, true);
        assertEquals(GatheringMiningState.Status.BROKEN, result.status());
        assertEquals(List.of(new GatheringMiningState.Contribution(a, aTool.equipment()),
                new GatheringMiningState.Contribution(b, bTool.equipment())), result.contributions());
        assertTrue(state.pulse(b, bTool, 19, true).contributions().isEmpty());
        assertTrue(state.start(a, aTool, 100, true).contributions().isEmpty());
    }

    @Test public void lastCancellationResetsHpAndPartialParticipantsDoNotGetDroppedEarly() {
        var state = new GatheringMiningState(6, 1, Set.of("HOE"));
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        var aTool = tool("HOE", 1, 2);
        var bTool = tool("HOE", 1, 2);
        state.start(a, aTool, 0, true);
        state.start(b, bTool, 1, true);
        state.stop(a);
        assertEquals(2, state.pulse(b, bTool, 8, true).remaining());
        assertEquals(6, state.pulse(b, bTool, 9, false).remaining()); // looked away
        assertEquals(4, state.start(a, aTool, 10, true).remaining());
        assertEquals(6, state.pulse(a, tool("HOE", 1, 2), 18, true).remaining()); // different tool instance
    }

    @Test public void rejectsWrongToolOrInsufficientGatheringLevelWithoutDamagingNode() {
        var state = new GatheringMiningState(6, 4, Set.of("HOE"));
        var player = UUID.randomUUID();
        assertEquals(GatheringMiningState.Status.MISS, state.start(player, tool("PICKAXE", 9, 9), 0, true).status());
        var low = state.start(player, tool("HOE", 3, 9), 0, true);
        assertEquals(GatheringMiningState.Status.LEVEL_REQUIRED, low.status());
        assertEquals(6, low.remaining());
        assertEquals(5, state.start(player, tool("HOE", 4, 0), 0, true).remaining());
    }

    @Test public void publishedGatheringMasterInitiatesIndependentMiningStatePerNode() throws Exception {
        var row = com.google.gson.JsonParser.parseString("""
                {"id":"glimmercap_cluster","name":"灯茸の群生","level":1,"maxHealth":6,
                 "displayBlock":"brown_mushroom_block","requiredToolTags":["HOE"]}
                """).getAsJsonObject();
        var definition = GatheringDefinitions.objects(java.util.Map.of("glimmercap_cluster", row)).get("glimmercap_cluster");
        var a = definition.mining();
        var b = definition.mining();
        var player = UUID.randomUUID();
        assertEquals(4, a.start(player, tool("HOE", 1, 2), 0, true).remaining());
        assertEquals(6, b.start(player, tool("PICKAXE", 99, 99), 0, true).remaining());
    }

    private static GatheringMiningState.Tool tool(String tag, int level, int damage) {
        return new GatheringMiningState.Tool("fixture-tool", UUID.randomUUID(), tag, level, damage, true);
    }
}
