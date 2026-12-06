package dev.astralrecord.dev2.feature.inventory.persistence;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.currency.GoldCurrency;
import dev.astralrecord.dev2.feature.skilltree.view.SkillTreeViewEvaluation.RelockDraft;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.Test;

public class SkillTreeRelockSettlementTest {
    private final UUID player = UUID.randomUUID(), account = UUID.randomUUID(), operation = UUID.randomUUID();
    private final UUID container = UUID.randomUUID(), row = UUID.randomUUID();
    private final RelockDraft draft = new RelockDraft(account,"generation","2",3,100,
            JsonParser.parseString("[{\"nodeId\":\"1\"}]").getAsJsonArray());

    private InventoryStore.View balance(long quantity, UUID owner) throws IOException {
        var coins = new InventoryStore.Entry(row,"CURRENCY",1,"99a00001","currency",null,null,quantity,
                null,"fixture-version");
        return new InventoryStore.View(player, owner, 1, 1, "adventurer", id -> null,
                Map.of("CURRENCY",new InventoryStore.Container(container,"CURRENCY",36,null,"fixture-ver",List.of(coins))),
                Map.of(),Map.of(),36);
    }

    private JsonObject authority(String generation) {
        var result = new JsonObject();
        result.addProperty("definitionGenerationId", generation);
        return result;
    }

    @Test public void goldAndNodeRemovalShareOneDeterministicSnapshotWithoutChangingLiveView() throws Exception {
        var original = balance(250,account);
        var built = SkillTreeRelockSettlement.prepare(original,draft,authority("generation"),operation,8);
        assertEquals(250,GoldCurrency.balance(original));
        assertEquals(150,GoldCurrency.balance(built.after()));
        assertEquals(operation,built.operation());
        var sections = built.sections();
        assertEquals(java.util.Set.of("inventories","skillTree"),sections.keySet());
        assertEquals(1,sections.getAsJsonArray("inventories").size());
        var tree = sections.getAsJsonObject("skillTree");
        assertEquals(3, tree.get("expectedVersion").getAsInt());
        assertEquals(4, tree.get("targetVersion").getAsInt());
        assertEquals(draft.remaining(),tree.getAsJsonArray("unlockedNodes"));
        assertEquals(sections,SkillTreeRelockSettlement.prepare(original,draft,authority("generation"),operation,8).sections());
        sections.remove("inventories");
        assertTrue(built.sections().has("inventories"));
    }

    @Test public void insufficientGoldOtherAccountOrDifferentDefinitionNeverProduceASnapshot() throws Exception {
        assertThrows(IOException.class, () -> SkillTreeRelockSettlement.prepare(
                balance(99,account),draft,authority("generation"),operation,8));
        assertThrows(IOException.class, () -> SkillTreeRelockSettlement.prepare(
                balance(250,UUID.randomUUID()),draft,authority("generation"),operation,8));
        assertThrows(IOException.class, () -> SkillTreeRelockSettlement.prepare(
                balance(250,account),draft,authority("other"),operation,8));
    }

    @Test public void confirmsOnlyMatchedGoldAndRelockReceiptsTogether() throws Exception {
        var original = balance(250,account);
        var built = SkillTreeRelockSettlement.prepare(original,draft,authority("generation"),operation,8);
        var ack = JsonParser.parseString("""
                {"snapshotId":"%s","accountId":"%s",
                 "inventories":[{"inventoryId":"%s","updatedAt":"version-2"}],
                 "entries":[{"inventoryEntryId":"%s","isDeleted":false,"updatedAt":"row-2"}],
                 "skillTree":{"version":4,"clientRevision":8}}
                """.formatted(operation,account,container,row)).getAsJsonObject();
        assertEquals(150,GoldCurrency.balance(built.confirm(ack)));
        assertEquals(250,GoldCurrency.balance(original));
        var onlyTree = ack.deepCopy();
        onlyTree.remove("inventories");
        onlyTree.remove("entries");
        assertThrows(IOException.class, () -> built.confirm(onlyTree));
        var onlyGold = ack.deepCopy();
        onlyGold.remove("skillTree");
        assertThrows(IOException.class, () -> built.confirm(onlyGold));
        var wrongVersion = ack.deepCopy();
        wrongVersion.getAsJsonObject("skillTree").addProperty("version",4.1);
        assertThrows(IOException.class, () -> built.confirm(wrongVersion));
    }
}
