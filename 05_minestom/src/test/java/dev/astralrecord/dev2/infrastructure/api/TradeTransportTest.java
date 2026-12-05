package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import dev.astralrecord.dev2.feature.trade.TradeMenus.GoldInput;
import dev.astralrecord.dev2.feature.trade.TradeService;
import dev.astralrecord.dev2.feature.trade.TradeService.Item;
import dev.astralrecord.dev2.feature.trade.TradeService.Offer;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minestom.server.inventory.click.Click;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class TradeTransportTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void lostResponseReusesSourceRowsAccountsAndOperationId() throws IOException {
        var sourceFixture = new StorageTransportFixture();
        var targetFixture = new StorageTransportFixture();
        UUID row = sourceFixture.addItem(Kind.BAG, 1, StorageTransportFixture.ORE, 7);
        var definitions = StorageTransportFixture.masters();
        var sourceRoot = temp.newFolder("sender").toPath();
        var targetRoot = temp.newFolder("receiver").toPath();
        var source = new InventoryStore(sourceFixture.connect(sourceRoot))
                .load(sourceFixture.playerId(), sourceFixture.accountId(), definitions);
        var target = new InventoryStore(targetFixture.connect(targetRoot))
                .load(targetFixture.playerId(), targetFixture.accountId(), definitions);
        UUID operation = UUID.randomUUID();
        var calls = new ArrayList<JsonObject>();
        var api = new AstralApi(sourceRoot, request -> {
            assertEquals("/api/trade/commit", request.uri().getPath());
            assertEquals("POST", request.method());
            calls.add(CharacterRuntimeFixtureTest.body(request));
            if (calls.size() == 1) throw new IOException("取引確定後の応答喪失を再現");
            return new AstralApi.Reply(200, "{\"operationId\":\"" + operation + "\"}");
        });
        var service = new TradeService(api);
        var offer = new Offer(List.of(new Item(source.row(row), 3)), 0);

        assertThrows(AstralApi.CommerceUncertain.class, () -> service.send(source, target, operation, offer, definitions));
        assertEquals(offer, service.send(source, target, operation, offer, definitions));

        assertEquals(2, calls.size());
        var body = calls.getFirst();
        assertEquals(body, calls.getLast());
        assertEquals(operation.toString(), body.get("operationId").getAsString());
        assertEquals(source.accountId().toString(), body.get("playerAAccountId").getAsString());
        assertEquals(target.accountId().toString(), body.get("playerBAccountId").getAsString());
        assertEquals(0L, body.get("playerBGold").getAsLong());
        assertEquals(0, body.getAsJsonArray("playerBItems").size());
        var item = body.getAsJsonArray("playerAItems").get(0).getAsJsonObject();
        assertEquals(row.toString(), item.get("sourceInventoryEntryId").getAsString());
        assertEquals(3L, item.get("quantity").getAsLong());
        assertEquals(7L, source.row(row).quantity());
    }

    @Test
    public void goldAdjustmentsStayWithinLongAndAvailableBalance() {
        var atLimit = new GoldInput(Long.MAX_VALUE - 1, Long.MAX_VALUE, 1_000_000_000_000_000_000L);
        assertEquals(Long.MAX_VALUE, atLimit.adjust(15, new Click.RightShift(15)).amount());
        assertEquals(Long.MAX_VALUE, atLimit.adjust(14, new Click.Left(14)).amount());
        var low = new GoldInput(4, 8, 2);
        assertEquals(0, low.adjust(11, new Click.Right(11)).amount());
        assertEquals(8, low.adjust(15, new Click.Right(15)).amount());
    }
}
