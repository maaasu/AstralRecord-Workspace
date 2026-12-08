package dev.astralrecord.dev2.feature.inventory.persistence;

import static dev.astralrecord.dev2.feature.fishing.service.FishingSettlement.State.*;
import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.fishing.service.FishingFileJournal;
import dev.astralrecord.dev2.feature.fishing.service.FishingSettlement;
import java.io.IOException;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class FishingSnapshotTransportTest {
    @Rule public final TemporaryFolder files = new TemporaryFolder();
    private final UUID player = UUID.randomUUID(), account = UUID.randomUUID(), lease = UUID.randomUUID(),
            operation = UUID.randomUUID(), bag = UUID.randomUUID(), row = UUID.randomUUID();
    private final FishingSettlement.Intent intent = new FishingSettlement.Intent(operation, account, lease, "fish",1);
    private final FishingInventorySnapshot frozen = new FishingInventorySnapshot(operation, player, account, lease,
            "fish", 1, 0, 2, true, """
                    {"inventories":[{"inventoryId":"%s","entries":[{"inventoryEntryId":"%s","quantity":1}]}]}
                    """.formatted(bag,row));

    private class Endpoint implements FishingSnapshotTransport.Snapshots {
        boolean authority = true;
        boolean dropReply;
        JsonObject found;
        int writes, reads;
        @Override public boolean hasAuthority(UUID p, UUID a, UUID l) {
            assertEquals(player,p);
            assertEquals(account,a);
            assertEquals(lease,l);
            return authority;
        }
        @Override public JsonObject submit(UUID p, UUID a, UUID l, UUID o, JsonObject body) throws IOException {
            assertEquals(player,p);
            assertEquals(account,a);
            assertEquals(lease,l);
            assertEquals(operation,o);
            assertEquals(frozen.body(),body);
            writes++;
            if (dropReply) throw new IOException("connection closed");
            return ack();
        }
        @Override public JsonObject find(UUID a, UUID o) {
            assertEquals(account,a);
            assertEquals(operation,o);
            reads++;
            return found;
        }
    }

    private JsonObject ack() {
        var value = new JsonObject();
        value.addProperty("snapshotId",operation.toString());
        value.addProperty("accountId",account.toString());
        var bags = new JsonArray();
        var savedBag = new JsonObject();
        savedBag.addProperty("inventoryId",bag.toString());
        savedBag.addProperty("updatedAt","version");
        bags.add(savedBag);
        value.add("inventories",bags);
        var rows = new JsonArray();
        var savedRow = new JsonObject();
        savedRow.addProperty("inventoryEntryId",row.toString());
        savedRow.addProperty("updatedAt","row-version");
        savedRow.addProperty("isDeleted",false);
        rows.add(savedRow);
        value.add("entries",rows);
        return value;
    }

    @Test public void unknownPostOnlyLooksUpPinnedResultAfterJournalReopen() throws Exception {
        var root = files.newFolder().toPath();
        var endpoint = new Endpoint();
        endpoint.dropReply = true;
        var plans = new FishingSnapshotFiles(root);
        plans.freeze(frozen);
        var transport = new FishingSnapshotTransport(plans,endpoint);
        var before = new FishingSettlement(new FishingFileJournal(root),transport);
        assertThrows(IOException.class, () -> before.advance(intent,lease));
        var recovered = new FishingSnapshotTransport(new FishingSnapshotFiles(root), endpoint);
        var after = new FishingSettlement(new FishingFileJournal(root), recovered);
        endpoint.authority = false;
        assertEquals(PENDING,after.advance(intent,UUID.randomUUID()).state());
        assertEquals(1,endpoint.writes);
        assertEquals(1,endpoint.reads);
        endpoint.found = ack();
        assertEquals(SAVED,after.advance(intent,null).state());
        assertEquals(1,endpoint.writes);
    }

    @Test public void missingOrMismatchedPlanAndInactiveAuthorityNeverPost() throws Exception {
        var endpoint = new Endpoint();
        var missing = new FishingSnapshotTransport(operation -> null,endpoint);
        assertThrows(IOException.class, () -> missing.submit(intent));
        assertThrows(IOException.class, () -> missing.find(intent));
        var wrongLease = new FishingSettlement.Intent(operation,account,UUID.randomUUID(),"fish",1);
        var stored = new FishingSnapshotTransport(operation -> frozen,endpoint);
        assertThrows(IOException.class, () -> stored.submit(wrongLease));
        endpoint.authority = false;
        assertTrue(stored.submit(intent).notSubmitted());
        assertEquals(0,endpoint.writes);
        assertEquals(0,endpoint.reads);
    }

    @Test public void aDifferentFrozenPlanCannotOverwriteTheOriginalAndCorruptionFailsClosed() throws Exception {
        var root = files.newFolder().toPath();
        var plans = new FishingSnapshotFiles(root);
        assertNull(plans.read(operation));
        plans.freeze(frozen);
        new FishingSnapshotFiles(root).freeze(frozen);
        var changed = new FishingInventorySnapshot(operation,player,account,lease,"other",1,0,2,true,frozen.frozenBody());
        assertThrows(IOException.class, () -> new FishingSnapshotFiles(root).freeze(changed));
        assertEquals(frozen, plans.read(operation));
        var path = root.resolve(operation + ".plan.json");
        java.nio.file.Files.writeString(path, "broken");
        assertThrows(IOException.class, () -> plans.freeze(frozen));
        assertEquals("broken", java.nio.file.Files.readString(path));
    }
}
