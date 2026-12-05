package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.google.gson.JsonObject;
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

    private ExternalInventoryActions.Pending pending(PlayerSessions.Session session) {
        var operation = new ExternalInventoryActions.Pending(player, UUID.randomUUID(), true, saved -> {
            throw new AssertionError("準備済みの操作を再構成してはいけません");
        });
        operation.uncertain = true;
        session.externalInventory = operation;
        return operation;
    }
}
