package dev.astralrecord.dev2.core;

import static dev.astralrecord.dev2.feature.mail.MailMenus.ClaimResult.*;
import static dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture.COIN;
import static dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture.ORE;
import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.mail.MailMenus;
import dev.astralrecord.dev2.feature.mail.MailMenus.ClaimResult;
import dev.astralrecord.dev2.feature.mail.MailService.ClaimReward;
import dev.astralrecord.dev2.feature.mail.MailService.Entry;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class MailClaimSnapshotTest {
    private static final String MAIL = "mail-reward";
    private static final ClaimReward ITEM_REWARD = new ClaimReward(ORE, "consumable", 2, null);
    private static final ClaimReward CURRENCY_REWARD = new ClaimReward(COIN, "CURRENCY", 7, null);

    @Rule public final TemporaryFolder temporary = new TemporaryFolder();
    private final StorageTransportFixture fixture = new StorageTransportFixture();
    private final PlayerSessions sessions = new PlayerSessions();
    private AstralApi api;
    private Player player;
    private PlayerSessions.Session session;
    private MailActions mail;

    @Before
    public void setUp() throws Exception {
        MinecraftServer.init();
        var root = temporary.getRoot().toPath();
        api = fixture.connect(root);
        for (String catalog : List.of("inventory-ja.json", "mail-ja.json"))
            Files.copy(Path.of("config/lang", catalog), root.resolve("config/lang").resolve(catalog));
        fixture.addItem(Kind.BAG, 1, ORE, 3);
        fixture.addItem(Kind.CURRENCY, null, COIN, 10);
        fixture.deliverMail(MAIL, false);
        api.startCharacterRuntime();
        var masters = StorageTransportFixture.masterData();
        var definitions = masters.refresh();
        mail = new MailActions(root, api, sessions, masters);
        mail.inventories = new InventoryActions(root, api, masters, sessions, new PlayerMenus(api, sessions, null, mail));
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        player = new Player(connection, new GameProfile(fixture.playerId(), "MailFixture"));
        session = sessions.begin(player);
        session.character = api.loadCharacter(player.getUuid(), definitions).state();
        session.joining = false;
        session.leaseAccount = session.character.accountId();
        session.leaseId = fixture.join(api);
        session.inventoryDefinitions = definitions;
        loadInventory();
    }

    @After
    public void close() {
        sessions.shutdown(player -> {
            var connected = sessions.remove(player);
            if (connected != null) connected.closeLease(api);
            return CompletableFuture.completedFuture(null);
        });
        if (api != null) api.stopCharacterRuntime();
        if (player != null) player.remove();
    }

    @Test
    public void oneSnapshotGrantsItemAndCurrencyAndDuplicateClicksDoNotWrite() {
        var entry = unread(ITEM_REWARD, CURRENCY_REWARD);
        fixture.beforeNextMailClaim(() -> {
            assertEquals(BUSY, claim(entry));
            assertQuantities(3, 10);
        });
        assertEquals(CLAIMED, claim(entry));
        assertEquals(READ, claim(entry));
        assertTrue(fixture.mailRead(MAIL));
        assertQuantities(5, 17);
        assertEquals(1, fixture.postCount());
        var request = fixture.lastPostedSnapshot();
        assertEquals(2, request.getAsJsonArray("inventories").size());
        var section = request.getAsJsonObject("mailClaim");
        assertEquals(fixture.accountId().toString(), section.get("accountId").getAsString());
        assertEquals(MAIL, section.get("mailId").getAsString());
        assertFalse(section.get("currencyAlreadyClaimed").getAsBoolean());
    }

    @Test
    public void aReadRowDoesNotSendASnapshotAndIsRemembered() {
        assertEquals(READ, claim(entry(true, true, false, Optional.of(List.of(ITEM_REWARD)))));
        assertEquals(READ, claim(unread(ITEM_REWARD)));
        assertEquals(0, fixture.postCount());
        assertQuantities(3, 10);
    }

    @Test
    public void lostReplyWithMissingReceiptResendsTheSameSnapshot() {
        fixture.loseNextAcknowledgementAndHideFirstReceipt();
        assertEquals(CLAIMED, claim(unread(ITEM_REWARD, CURRENCY_REWARD)));
        var ids = fixture.postedSnapshotIds();
        assertEquals(2, ids.size());
        assertEquals(ids.getFirst(), ids.getLast());
        assertEquals(List.of(ids.getFirst()), fixture.probedSnapshotIds());
        assertEquals(1, fixture.commitCount());
        assertTrue(fixture.mailRead(MAIL));
        assertQuantities(5, 17);
    }

    @Test
    public void unavailableReceiptLeavesTheOriginalOperationForBackgroundRetry() throws IOException {
        fixture.loseNextAcknowledgementAndLookup();
        var entry = unread(ITEM_REWARD, CURRENCY_REWARD);
        assertEquals(CONFIRMING, claim(entry));
        UUID operation = session.inventory.pendingSnapshotId();
        assertNotNull(operation);
        assertTrue(session.inventory.blocked());
        assertQuantities(3, 10);
        assertEquals(BUSY, claim(entry));

        mail.inventories.saveOne(session);
        assertFalse(session.inventory.blocked());
        assertEquals(READ, claim(entry));
        assertEquals(List.of(operation.toString()), fixture.postedSnapshotIds());
        assertEquals(List.of(operation.toString(), operation.toString()), fixture.probedSnapshotIds());
        assertEquals(1, fixture.commitCount());
        assertTrue(fixture.mailRead(MAIL));
        assertQuantities(5, 17);
    }

    @Test
    public void fullBagDiscardsTheWholePlanWithoutSaving() throws IOException {
        fixture.setBagSlotCapacity(1);
        loadInventory();
        assertEquals(NO_SPACE, claim(unread(CURRENCY_REWARD, new ClaimReward(ORE, "consumable", 62, null))));
        assertEquals(0, fixture.postCount());
        assertFalse(fixture.mailRead(MAIL));
        assertFalse(session.inventory.blocked());
        assertQuantities(3, 10);
    }

    @Test
    public void currencyClaimConflictDoesNotCommitEitherSectionAndAllowsRetry() throws IOException {
        fixture.deliverMail(MAIL, true);
        assertEquals(FAILED, claim(unread(ITEM_REWARD, CURRENCY_REWARD)));
        assertEquals(1, fixture.postCount());
        assertEquals(0, fixture.commitCount());
        assertFalse(fixture.mailRead(MAIL));
        assertFalse(session.inventory.blocked());
        assertQuantities(3, 10);
        loadInventory();
        assertQuantities(3, 10);

        assertEquals(CLAIMED, claim(entry(false, true, true, Optional.of(List.of(ITEM_REWARD)))));
        assertTrue(fixture.lastPostedSnapshot().getAsJsonObject("mailClaim").get("currencyAlreadyClaimed").getAsBoolean());
        assertTrue(fixture.mailRead(MAIL));
        assertQuantities(5, 10);
    }

    @Test
    public void receiveOnReadFalseOnlySavesMailClaim() {
        assertEquals(READ, claim(entry(false, false, false, Optional.of(List.of(ITEM_REWARD, CURRENCY_REWARD)))));
        assertEquals(1, fixture.postCount());
        assertEquals(Set.of("snapshotId", "accountId", "updatedBy", "runtimeAuthority", "mailClaim"),
                fixture.lastPostedSnapshot().keySet());
        assertTrue(fixture.mailRead(MAIL));
        assertQuantities(3, 10);
    }

    @Test
    public void unsupportedRewardsAndWrongAccountDoNotWrite() {
        for (var reward : List.of(new ClaimReward(ORE, "consumable", 1, UUID.randomUUID()),
                new ClaimReward("fixture-pet", "pet", 1, null),
                new ClaimReward("fixture-pet-egg", "PET_EGG", 1, null),
                new ClaimReward("missing-definition", "consumable", 1, null))) {
            assertEquals(UNSUPPORTED, claim(unread(ITEM_REWARD, reward)));
        }
        assertEquals(UNSUPPORTED, claim(entry(false, true, false, Optional.empty())));
        var wrongAccount = new MailMenus.Context(UUID.randomUUID(), fixture.playerId(), "ja", () -> true);
        assertEquals(FAILED, mail.claim(player, wrongAccount, unread(ITEM_REWARD), ignored -> {}));
        assertEquals(0, fixture.postCount());
        assertFalse(fixture.mailRead(MAIL));
        assertFalse(session.inventory.blocked());
        assertQuantities(3, 10);
    }

    @Test
    public void claimAcknowledgementRequiresBothMatchingIdsVersionAndReadAt() throws IOException {
        var section = new JsonObject();
        section.addProperty("clientRevision", UUID.randomUUID().toString());
        section.addProperty("mailId", MAIL);
        var valid = section.deepCopy();
        valid.addProperty("version", 2);
        valid.addProperty("readAt", "2026-12-05T12:00:00Z");
        var ack = new JsonObject();
        ack.add("mailClaim", valid);
        AstralApi.confirmMailClaimSnapshot(ack, section);
        for (String field : valid.keySet()) {
            var incomplete = valid.deepCopy();
            incomplete.remove(field);
            ack.add("mailClaim", incomplete);
            assertThrows(IOException.class, () -> AstralApi.confirmMailClaimSnapshot(ack, section));
        }
        for (String field : List.of("clientRevision", "mailId")) {
            var mismatched = valid.deepCopy();
            mismatched.addProperty(field, UUID.randomUUID().toString());
            ack.add("mailClaim", mismatched);
            assertThrows(IOException.class, () -> AstralApi.confirmMailClaimSnapshot(ack, section));
        }
    }

    private ClaimResult claim(Entry entry) {
        return mail.claim(player, new MailMenus.Context(fixture.accountId(), fixture.playerId(), "ja", () -> true),
                entry, ignored -> {});
    }

    private static Entry unread(ClaimReward... rewards) {
        return entry(false, true, false, Optional.of(List.of(rewards)));
    }

    private static Entry entry(boolean read, boolean receiveOnRead, boolean currencyClaimed,
                               Optional<List<ClaimReward>> rewards) {
        return new Entry(MAIL, "PAPER", null, "報酬メール", "本文", null, null, read, true,
                false, currencyClaimed, receiveOnRead, List.of(), rewards);
    }

    private void loadInventory() throws IOException {
        session.inventory.initialize(mail.inventories.store.load(player.getUuid(), fixture.accountId(),
                session.inventoryDefinitions));
    }

    private void assertQuantities(long bag, long currency) {
        assertEquals(bag, session.inventory.view().container("BAG").rows().getFirst().quantity());
        assertEquals(currency, session.inventory.view().container("CURRENCY").rows().getFirst().quantity());
    }
}
