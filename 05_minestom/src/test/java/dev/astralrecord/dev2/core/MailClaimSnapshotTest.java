package dev.astralrecord.dev2.core;

import static dev.astralrecord.dev2.feature.mail.MailMenus.ClaimResult.*;
import static dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture.BLADE;
import static dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture.COIN;
import static dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture.ORE;
import static dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture.PET;
import static dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture.PET_EGG;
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
import java.util.ArrayList;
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
    private record GuideSignal(Player player, String type, String id) {}

    private static final String MAIL = "mail-reward";
    private static final ClaimReward ITEM_REWARD = new ClaimReward(ORE, "consumable", 2, null);
    private static final ClaimReward CURRENCY_REWARD = new ClaimReward(COIN, "CURRENCY", 7, null);

    @Rule public final TemporaryFolder temporary = new TemporaryFolder();
    private final StorageTransportFixture fixture = new StorageTransportFixture();
    private final PlayerSessions sessions = new PlayerSessions();
    private final List<GuideSignal> guideSignals = new ArrayList<>();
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
        mail.guideSignals((recipient, type, id) -> guideSignals.add(new GuideSignal(recipient, type, id)));
        mail.inventories = new InventoryActions(root, api, masters, sessions, new PlayerMenus(api, sessions, null, mail));
        connectFixturePlayer(definitions);
    }

    private void connectFixturePlayer(dev.astralrecord.dev2.infrastructure.master.MasterData.Snapshot definitions)
            throws Exception {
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
    public void guideRewardMailSurvivesLostResponseReconnectAndAFullBagThenGrantsOnce() throws Exception {
        String guideMail = "fixture-guide-reward";
        fixture.guideRewardMailFixture(guideMail);
        var masters = StorageTransportFixture.masterData();
        var definitions = masters.refresh();
        var guide = new GuideActions(api, sessions, masters, null, (p, id) -> {});
        guide.refreshReminderDefinitions(); // 本番のマスターワーカーと同じく、同じ版の定義を先に公開する。
        int unlocked = session.inventory.view().unlockedBagSlots();
        UUID freed = null;
        for (int slot = 2; slot <= unlocked; slot++) freed = fixture.addItem(Kind.BAG, slot, ORE, 64);
        assertNotNull(freed);
        loadInventory();

        guide.record(player, "MAIN_MENU_OPENED", null);
        guide.finish(player);
        awaitMailWork();
        assertEquals(1, fixture.guideRewardPosts());
        assertFalse(fixture.mailRead(guideMail));
        assertEquals(0, fixture.postCount());

        var priorPlayer = player;
        assertSame(session, sessions.remove(player));
        session.closeLease(api);
        priorPlayer.remove();
        connectFixturePlayer(definitions);
        assertNotSame(priorPlayer, player);
        guide.record(player, "MAIN_MENU_OPENED", null);
        awaitMailWork();
        assertEquals(1, fixture.guideRewardPosts());

        openGuideRewardMail();
        assertFalse(fixture.mailRead(guideMail));
        assertEquals(0, fixture.postCount());
        assertEquals(unlocked, session.inventory.view().container("BAG").rows().size());

        fixture.removeBagFixtureItem(freed);
        loadInventory();
        long before = totalBagOre();
        openGuideRewardMail();
        assertTrue(fixture.mailRead(guideMail));
        assertEquals(before + 62, totalBagOre());
        assertEquals(1, fixture.postCount());

        openGuideRewardMail();
        assertEquals(before + 62, totalBagOre());
        assertEquals(1, fixture.guideRewardPosts());
        assertEquals(1, fixture.postCount());
    }

    private void openGuideRewardMail() throws Exception {
        player.closeInventory();
        mail.open(player);
        awaitMailWork();
        var inventory = player.getOpenInventory();
        assertNotNull(inventory);
        var title = inventory.getItemStack(0).get(net.minestom.server.component.DataComponents.CUSTOM_NAME);
        assertNotNull(title);
        assertTrue(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(title).contains("ガイド章報酬"));
        dev.astralrecord.dev2.shared.gui.ActionMenu.click(new net.minestom.server.event.inventory.InventoryPreClickEvent(
                inventory, player, new net.minestom.server.inventory.click.Click.Left(0)));
        awaitMailWork();
    }

    private void awaitMailWork() throws Exception {
        for (int tick = 0; tick < 4; tick++) {
            sessions.finish(session, () -> {}).get(5, java.util.concurrent.TimeUnit.SECONDS);
            MinecraftServer.getSchedulerManager().processTick();
        }
    }

    private long totalBagOre() {
        return session.inventory.view().container("BAG").rows().stream().filter(row -> ORE.equals(row.itemId()))
                .mapToLong(row -> row.quantity()).sum();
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
        assertTrue(guideSignals.isEmpty());
        assertGuideSignals(new GuideSignal(player, "MAIL_RECEIVED", MAIL));
    }

    @Test
    public void builtInGoldOutsideTheItemMasterClaimsMixedMailExactlyOnce() throws Exception {
        session.inventoryDefinitions = StorageTransportFixture.masterDataWithoutBuiltInCurrencies().refresh();
        assertNull(session.inventoryDefinitions.item("99a00001"));
        loadInventory();
        var invalidCategory = new ClaimReward("99a00001", "consumable", 3000, null);
        assertEquals(UNSUPPORTED, claim(unread(ITEM_REWARD, invalidCategory)));
        var identifiedCurrency = new ClaimReward("99a00001", "currency", 3000, UUID.randomUUID());
        assertEquals(UNSUPPORTED, claim(unread(ITEM_REWARD, identifiedCurrency)));
        assertEquals(0, fixture.postCount());
        assertFalse(fixture.mailRead(MAIL));
        assertQuantities(3, 10);

        var entry = unread(ITEM_REWARD, new ClaimReward("99a00001", "currency", 3000, null));
        assertEquals(CLAIMED, claim(entry));
        assertEquals(READ, claim(entry));
        assertTrue(fixture.mailRead(MAIL));
        assertEquals(5, totalBagOre());
        var currency = session.inventory.view().container("CURRENCY").rows().stream()
                .filter(row -> row.itemId().equals("99a00001")).findFirst().orElseThrow();
        assertEquals(3000, currency.quantity());
        assertNull(currency.instanceId());
        assertEquals(1, fixture.postCount());
    }

    @Test
    public void existingMailGearIsMovedWithoutRecreatingItAfterLostReceipt() throws IOException {
        UUID id = UUID.randomUUID();
        fixture.deliveredEquipment(id, fixture.accountId(), BLADE);
        var entry = unread(ITEM_REWARD, new ClaimReward(BLADE, "equipment", 1, id));
        fixture.loseNextAcknowledgementAndLookup();
        assertEquals(CONFIRMING, claim(entry));
        assertNull(session.inventory.view().equipmentInstance(id));
        assertTrue(session.inventory.blocked());
        mail.inventories.saveOne(session);
        assertFalse(session.inventory.blocked());
        assertEquals(READ, claim(entry));
        assertTrue(fixture.mailRead(MAIL));
        assertEquals(1, fixture.commitCount());
        assertEquals(1, fixture.postCount());
        assertFalse(fixture.lastPostedSnapshot().has("equipment"));
        assertEquals(67, session.inventory.view().equipmentInstance(id).get("durabilityValue").getAsInt());
        assertEquals(1, session.inventory.view().container("BAG").rows().stream()
                .filter(row -> id.equals(row.instanceId()) && "EQUIPMENT".equals(row.instanceType())).count());
        assertEquals(5, totalBagOre());
    }

    @Test
    public void existingMailGearCannotUseLockedBagSlots() throws IOException {
        UUID id = UUID.randomUUID();
        fixture.deliveredEquipment(id, fixture.accountId(), BLADE);
        for (int slot = 2; slot <= session.inventory.view().unlockedBagSlots(); slot++)
            fixture.addItem(Kind.BAG, slot, ORE, 64);
        loadInventory();
        assertEquals(NO_SPACE, claim(unread(new ClaimReward(BLADE, "equipment", 1, id))));
        assertEquals(0, fixture.postCount());
        assertFalse(fixture.mailRead(MAIL));
        assertNull(session.inventory.view().equipmentInstance(id));
    }

    @Test
    public void existingMailGearFromAnotherAccountNeverWrites() {
        UUID id = UUID.randomUUID();
        fixture.deliveredEquipment(id, UUID.randomUUID(), BLADE);
        var reward = new ClaimReward(BLADE, "equipment", 1, id);
        assertEquals(UNSUPPORTED, claim(unread(reward, reward)));
        assertEquals(FAILED, claim(unread(ITEM_REWARD, reward)));
        assertEquals(0, fixture.postCount());
        assertFalse(fixture.mailRead(MAIL));
        assertQuantities(3, 10);
    }

    @Test
    public void wildPetAndEggAreReceivedWithOriginalIdsOnce() {
        UUID pet = UUID.randomUUID(), egg = UUID.randomUUID();
        fixture.deliveredPet(pet, fixture.accountId(), false, "WILD");
        fixture.deliveredPet(egg, fixture.accountId(), true, "WILD");
        var entry = unread(new ClaimReward(PET, "pet", 1, pet), new ClaimReward(PET_EGG, "pet_egg", 1, egg));
        fixture.loseNextAcknowledgementAndHideFirstReceipt();
        assertEquals(CLAIMED, claim(entry));
        assertEquals(READ, claim(entry));
        assertEquals(1, fixture.commitCount());
        assertEquals(2, fixture.postCount());
        assertEquals(fixture.postedSnapshotIds().getFirst(), fixture.postedSnapshotIds().getLast());
        assertFalse(fixture.lastPostedSnapshot().has("equipment"));
        var rows = session.inventory.view().container("BAG").rows();
        assertEquals(1, rows.stream().filter(row -> pet.equals(row.instanceId())
                && "PET".equals(row.instanceType()) && PET.equals(row.itemId())).count());
        assertEquals(1, rows.stream().filter(row -> egg.equals(row.instanceId())
                && "PET_EGG".equals(row.instanceType()) && PET_EGG.equals(row.itemId())).count());
    }

    @Test
    public void invalidMailPetNeverMovesAnyAttachment() {
        UUID bred = UUID.randomUUID(), foreign = UUID.randomUUID(), egg = UUID.randomUUID();
        fixture.deliveredPet(bred, fixture.accountId(), false, "BRED");
        fixture.deliveredPet(foreign, UUID.randomUUID(), false, "WILD");
        fixture.deliveredPet(egg, fixture.accountId(), true, "WILD");
        assertEquals(FAILED, claim(unread(ITEM_REWARD, new ClaimReward(PET, "pet", 1, bred))));
        assertEquals(FAILED, claim(unread(ITEM_REWARD, new ClaimReward(PET, "pet", 1, foreign))));
        assertEquals(FAILED, claim(unread(ITEM_REWARD, new ClaimReward(PET, "pet", 1, egg))));
        assertEquals(UNSUPPORTED, claim(unread(new ClaimReward(PET_EGG, "pet_egg", 2, egg))));
        assertEquals(0, fixture.postCount());
        assertFalse(fixture.mailRead(MAIL));
        assertQuantities(3, 10);
    }

    @Test
    public void aReadRowDoesNotSendASnapshotAndIsRemembered() {
        assertEquals(READ, claim(entry(true, true, false, Optional.of(List.of(ITEM_REWARD)))));
        assertEquals(READ, claim(unread(ITEM_REWARD)));
        assertEquals(0, fixture.postCount());
        assertQuantities(3, 10);
        assertGuideSignals();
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
        assertGuideSignals(new GuideSignal(player, "MAIL_RECEIVED", MAIL));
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
        assertGuideSignals();
        assertEquals(READ, claim(entry(true, true, false, Optional.of(List.of(ITEM_REWARD, CURRENCY_REWARD)))));

        mail.inventories.saveOne(session);
        assertFalse(session.inventory.blocked());
        assertEquals(READ, claim(entry));
        assertEquals(List.of(operation.toString()), fixture.postedSnapshotIds());
        assertEquals(List.of(operation.toString(), operation.toString()), fixture.probedSnapshotIds());
        assertEquals(1, fixture.commitCount());
        assertTrue(fixture.mailRead(MAIL));
        assertQuantities(5, 17);
        assertGuideSignals(new GuideSignal(player, "MAIL_RECEIVED", MAIL));
    }

    @Test
    public void guideSignalIsSkippedAfterCharacterSwitch() throws IOException {
        fixture.loseNextAcknowledgementAndLookup();
        assertEquals(CONFIRMING, claim(unread(ITEM_REWARD)));
        session.characterGeneration++;

        mail.inventories.saveOne(session);
        assertTrue(fixture.mailRead(MAIL));
        assertGuideSignals();
    }

    @Test
    public void guideSignalIsSkippedAfterDisconnect() {
        assertEquals(CLAIMED, claim(unread(ITEM_REWARD)));
        player.remove();

        assertFalse(player.isOnline());
        assertTrue(fixture.mailRead(MAIL));
        assertGuideSignals();
    }

    @Test
    public void fullBagDiscardsTheWholePlanWithoutSaving() throws IOException {
        int unlocked = session.inventory.view().unlockedBagSlots();
        for (int slot = 2; slot <= unlocked; slot++) fixture.addItem(Kind.BAG, slot, ORE, 64);
        loadInventory();
        assertEquals(unlocked, session.inventory.view().container("BAG").rows().size());
        assertEquals(NO_SPACE, claim(unread(CURRENCY_REWARD, new ClaimReward(ORE, "consumable", 62, null))));
        assertEquals(0, fixture.postCount());
        assertFalse(fixture.mailRead(MAIL));
        assertFalse(session.inventory.blocked());
        assertQuantities(3, 10);
        assertGuideSignals();
    }

    @Test
    public void mailFitsInUnlockedSlotsBeyondTheSavedBagCapacity() throws IOException {
        fixture.setBagSlotCapacity(1);
        loadInventory();
        assertTrue(session.inventory.view().unlockedBagSlots() > 1);

        assertEquals(CLAIMED, claim(unread(new ClaimReward(ORE, "consumable", 62, null))));
        assertTrue(fixture.mailRead(MAIL));
        var inventory = fixture.lastPostedSnapshot().getAsJsonArray("inventories").get(0).getAsJsonObject();
        assertFalse(inventory.has("slotCapacity"));

        loadInventory();
        var bag = session.inventory.view().container("BAG");
        assertEquals(Integer.valueOf(1), bag.capacity());
        assertEquals(65, bag.rows().stream().mapToLong(row -> row.quantity()).sum());
        assertTrue(bag.rows().stream().anyMatch(row -> Integer.valueOf(2).equals(row.slot()) && row.quantity() == 1));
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
        assertGuideSignals();

        assertEquals(CLAIMED, claim(entry(false, true, true, Optional.of(List.of(ITEM_REWARD)))));
        assertTrue(fixture.lastPostedSnapshot().getAsJsonObject("mailClaim").get("currencyAlreadyClaimed").getAsBoolean());
        assertTrue(fixture.mailRead(MAIL));
        assertQuantities(5, 10);
        assertGuideSignals(new GuideSignal(player, "MAIL_RECEIVED", MAIL));
    }

    @Test
    public void receiveOnReadFalseOnlySavesMailClaim() {
        assertEquals(READ, claim(entry(false, false, false, Optional.of(List.of(ITEM_REWARD, CURRENCY_REWARD)))));
        assertEquals(1, fixture.postCount());
        assertEquals(Set.of("snapshotId", "accountId", "updatedBy", "runtimeAuthority", "mailClaim"),
                fixture.lastPostedSnapshot().keySet());
        assertTrue(fixture.mailRead(MAIL));
        assertQuantities(3, 10);
        assertGuideSignals();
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
        long generation = session.characterGeneration;
        var context = new MailMenus.Context(fixture.accountId(), fixture.playerId(), "ja",
                () -> session.characterGeneration == generation);
        return mail.claim(player, context, entry, ignored -> {});
    }

    private void assertGuideSignals(GuideSignal... expected) {
        MinecraftServer.getSchedulerManager().processTick();
        assertEquals(List.of(expected), guideSignals);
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
