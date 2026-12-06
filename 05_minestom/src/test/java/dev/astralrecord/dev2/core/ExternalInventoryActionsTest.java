package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class ExternalInventoryActionsTest {
    private final PlayerSessions sessions = new PlayerSessions();
    private final ExternalInventoryActions actions = new ExternalInventoryActions(null, sessions, null);
    private Player player;

    @Before public void createPlayer() {
        MinecraftServer.init();
        player = new Player(new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        }, new GameProfile(UUID.randomUUID(), "fixture"));
    }

    @After public void closeSessions() {
        sessions.shutdown(ignored -> CompletableFuture.completedFuture(null));
    }

    @Test public void disconnectedSessionOnlyChecksForAnExistingReceipt() throws Exception {
        var lookups = new AtomicInteger();
        var session = new PlayerSessions.Session();
        var operation = pending(session);
        operation.request = new ExternalInventoryActions.Request() {
            @Override public JsonObject submit() {
                fail("切断済みの接続から消費してはいけません");
                return null;
            }
            @Override public JsonObject findReceipt() {
                lookups.incrementAndGet();
                return null;
            }
        };
        actions.reconcile(session);
        assertEquals(1, lookups.get());
        assertTrue(operation.result.isCompletedExceptionally());
        assertNull(session.externalInventory);
    }

    @Test public void knownReceiptUnlocksTheOldSessionWithoutReloadingItsInventory() throws Exception {
        var session = new PlayerSessions.Session();
        var operation = pending(session);
        JsonObject receipt = new JsonObject();
        receipt.addProperty("status", "COMPLETED");
        operation.request = new ExternalInventoryActions.Request() {
            @Override public JsonObject submit() {
                fail("取得済みの確定結果を返します");
                return null;
            }
            @Override public JsonObject findReceipt() { return receipt; }
        };
        actions.reconcile(session);
        assertEquals(receipt, operation.result.join());
        assertNull(session.externalInventory);
    }

    @Test public void receiptOnlyRequestKeepsTheLiveInventoryBlockedUntilConfirmation() throws Exception {
        var session = sessions.begin(player);
        var operation = new ExternalInventoryActions.Pending(player, UUID.randomUUID(), false, saved -> {
            throw new AssertionError("準備済みの要求を作り直してはいけません");
        });
        session.externalInventory = operation;
        operation.uncertain = true;
        var lookups = new AtomicInteger();
        var receipt = new JsonObject();
        receipt.addProperty("status", "COMPLETED");
        operation.request = new ExternalInventoryActions.Request() {
            @Override public JsonObject submit() { throw new AssertionError("応答不明後に再送してはいけません"); }
            @Override public boolean readReceiptOnlyAfterUncertain() { return true; }
            @Override public JsonObject findReceipt() { return lookups.incrementAndGet() == 1 ? null : receipt; }
        };
        assertThrows(IOException.class, () -> actions.reconcile(session));
        assertSame(operation, session.externalInventory);
        assertTrue(session.uncertainInventory);
        assertFalse(operation.result.isDone());

        actions.reconcile(session);
        assertEquals(2, lookups.get());
        assertEquals(receipt, operation.result.join());
        assertFalse(session.uncertainInventory);
        assertNull(session.externalInventory);
    }

    @Test public void oldConfirmedReceiptCannotReloadTheCurrentlySelectedOtherCharacter() throws Exception {
        var session = sessions.begin(player);
        var operation = pending(session);
        var newAccount = UUID.randomUUID();
        var next = new dev.astralrecord.dev2.feature.character.CharacterState(player.getUuid(), newAccount,
                "NewCharacter", 0, 0, 1, 0, "adventurer", "冒険者", 1, 0, 0, 0, 0, 0, false,
                java.util.Map.of(), java.util.List.of(), java.util.Map.of(), java.util.List.of(), java.util.List.of(),
                new dev.astralrecord.dev2.feature.status.CharacterHealth(20, java.util.Map.of()));
        session.character = next;
        var bag = dev.astralrecord.dev2.feature.inventory.persistence.InventoryStoreFixtures
                .mainHandMenus(player.getUuid(), newAccount, false);
        session.inventory.initialize(bag, false);
        var receipt = new JsonObject();
        receipt.addProperty("status", "COMPLETED");
        operation.request = new ExternalInventoryActions.Request() {
            @Override public JsonObject submit() { throw new AssertionError("確認済み取引を再送しない"); }
            @Override public JsonObject findReceipt() { return receipt; }
        };

        actions.reconcile(session); // 誤って再読込すると未設定の試験用 InventoryActions に触れて失敗する。
        assertEquals(receipt, operation.result.join());
        assertSame(next, session.character);
        assertSame(bag, session.inventory.view());
        assertNull(session.externalInventory);
    }

    private ExternalInventoryActions.Pending pending(PlayerSessions.Session session) {
        var operation = new ExternalInventoryActions.Pending(player, UUID.randomUUID(), true, saved -> {
            throw new AssertionError("準備済みの操作を再構成してはいけません");
        });
        operation.uncertain = true;
        session.externalInventory = operation;
        return operation;
    }
}
