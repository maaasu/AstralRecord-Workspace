package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.feature.pet.PetFeature;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class PetMenuNavigationTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @BeforeClass public static void start() {
        MinecraftServer.init();
    }

    @Test public void delayedFacilityDoesNotReopenAfterAnotherMenuWasVisited() throws Exception {
        verifyFacility(true);
    }

    @Test public void delayedFacilityOpensWhenPlayerKeepsWaiting() throws Exception {
        verifyFacility(false);
    }

    private void verifyFacility(boolean visitElsewhere) throws Exception {
        var fixture = new StorageTransportFixture();
        var loading = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var api = fixture.connect(temp.newFolder().toPath(), request -> {
            String path = request.uri().getPath();
            if (path.equals("/api/pet/master")) {
                return new AstralApi.Reply(200, "{\"rules\":{\"facilityId\":\"pet_center\"}}");
            }
            if (path.equals("/api/pet/accounts/" + fixture.accountId())) {
                loading.countDown();
                if (!release.await(5, TimeUnit.SECONDS)) throw new IOException("fixture reply timed out");
                return new AstralApi.Reply(200, "{\"accountId\":\"" + fixture.accountId() + "\"}");
            }
            return fixture.send(request);
        });
        var master = StorageTransportFixture.masterDataWithItems(List.of());
        master.refresh();
        var inventory = new InventoryStore(api).load(fixture.playerId(), fixture.accountId(), master.snapshot());
        var access = new PetFeature.Access(new Object(), fixture.accountId(), "ja", inventory);
        var player = new Player(new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        }, new GameProfile(fixture.playerId(), "PetFixture"));
        var examined = new CountDownLatch(1);
        try (var pets = new PetFeature(api, p -> access, (p, mutation) -> {
            throw new AssertionError("Opening a facility must not save anything");
        }, p -> {}, (p, id) -> {}, (s, c) -> false, p -> null)) {
            pets.openFacility(player, "pet_center", () -> {
                examined.countDown();
                return true;
            });
            var scheduler = MinecraftServer.getSchedulerManager();
            scheduler.processTick();
            assertTrue("pet request started", loading.await(5, TimeUnit.SECONDS));
            if (visitElsewhere) {
                BedrockInventoryBridge.open(player,
                        new ActionMenu(InventoryType.CHEST_3_ROW, Component.text("別画面")));
                player.closeInventory();
            }
            release.countDown();
            // A second request below must use the refreshed cached account data, proving
            // the original response was actually consumed even when its UI is suppressed.
            long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(350);
            do {
                scheduler.processTick();
                Thread.sleep(5);
            } while (examined.getCount() > 0 && System.nanoTime() < until);
            if (visitElsewhere) {
                assertNull(player.getOpenInventory());
                assertEquals(1, examined.getCount());
                pets.openFacility(player, "pet_center", () -> true);
                until = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
                do {
                    scheduler.processTick();
                    Thread.sleep(5);
                } while (player.getOpenInventory() == null && System.nanoTime() < until);
            }
            assertNotNull(player.getOpenInventory());
        } finally {
            release.countDown();
        }
    }
}
