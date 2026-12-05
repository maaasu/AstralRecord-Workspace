package dev.astralrecord.dev2.infrastructure.api;

import static dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture.*;
import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterLoad;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.feature.storage.service.StorageService;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Amount;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Entry;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import dev.astralrecord.dev2.feature.storage.service.StorageService.MoveRejected;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Reason;
import dev.astralrecord.dev2.feature.storage.service.StorageService.View;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class StorageTransportTest {
    private static final String BLADE_METADATA = "{\"fixtureMark\":6,\"origin\":\"test\"}";

    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    private final StorageTransportFixture state = new StorageTransportFixture();
    private AstralApi api;
    private InventoryStore bags;
    private MasterData.Snapshot masters;
    private UUID lease;

    @Before
    public void setup() throws IOException {
        api = state.connect(temp.getRoot().toPath());
        api.startCharacterRuntime();
        lease = state.join(api);
        bags = new InventoryStore(api);
        masters = masters();
    }

    @After
    public void stop() {
        if (api != null) api.stopCharacterRuntime();
    }

    /** GUIの上下段のクリックで照合できるよう、バッグと倉庫に各一行ある画面を読み込む。 */
    public static View menuView(Path root) throws IOException {
        return menuView(root, 1);
    }

    public static View menuView(Path root, int storageRows) throws IOException {
        var fixture = new StorageTransportFixture();
        fixture.addItem(Kind.BAG, 1, ORE, 2);
        for (int slot = 1; slot <= storageRows; slot++) fixture.addItem(Kind.STORAGE, slot, HERB, slot + 2);
        var local = fixture.connect(root);
        var definitions = masters();
        var bag = new InventoryStore(local).load(fixture.player, fixture.account, definitions);
        return StorageService.view(bag, definitions);
    }

    @Test
    public void firstDepositAndWithdrawalSurviveNewCharacterSession() throws IOException {
        UUID ore = state.addItem(Kind.BAG, 1, ORE, 7);
        UUID instance = UUID.randomUUID();
        UUID blade = state.addEquipment(Kind.HOTBAR, 3, instance, BLADE_METADATA);

        View initial = load();
        assertEquals(5, initial.maxPages());
        assertTrue(initial.entries(Kind.STORAGE).isEmpty());
        assertNull(state.inventory(Kind.STORAGE));
        assertEquals(1, move(initial, Kind.BAG, ore, Amount.ONE));
        assertEquals(UUID.nameUUIDFromBytes(("astralrecord:inventory:v1:" + state.account + ":GAME:STORAGE")
                .getBytes(StandardCharsets.UTF_8)), state.inventory(Kind.STORAGE));

        View deposited = load();
        assertEquals(6, quantity(deposited, Kind.BAG, ORE));
        Entry storedOre = deposited.entries(Kind.STORAGE).getFirst();
        assertEquals(1, storedOre.quantity());
        assertEquals(LocalDateTime.parse(ORIGINAL_DATE), LocalDateTime.parse(JsonParser.parseString(storedOre.metadataJson())
                .getAsJsonObject().get("acquiredAt").getAsString()));
        assertEquals(1, move(deposited, Kind.STORAGE, storedOre.id(), Amount.ONE));
        View withdrawn = load();
        assertEquals(7, quantity(withdrawn, Kind.BAG, ORE));
        assertTrue(withdrawn.entries(Kind.STORAGE).isEmpty());

        assertEquals(1, move(withdrawn, Kind.HOTBAR, blade, Amount.ALL));
        View storedBlade = load();
        Entry stored = instanceEntry(storedBlade, Kind.STORAGE, instance);
        assertBlade(stored);
        assertEquals(0, quantity(storedBlade, Kind.HOTBAR, BLADE));
        assertEquals(1, move(storedBlade, Kind.STORAGE, stored.id(), Amount.HALF));

        CharacterState joined = rejoin();
        assertEquals(7, joined.entries().stream()
                .filter(row -> "BAG".equals(row.inventory()) && ORE.equals(row.itemId()))
                .mapToLong(CharacterState.Entry::quantity).sum());
        assertEquals(List.of("BAG"), joined.entries().stream()
                .filter(row -> instance.equals(row.instanceId()))
                .map(CharacterState.Entry::inventory).toList());

        View reloaded = load();
        assertTrue(reloaded.entries(Kind.STORAGE).isEmpty());
        assertEquals(7, quantity(reloaded, Kind.BAG, ORE));
        assertBlade(instanceEntry(reloaded, Kind.BAG, instance));
        assertEquals(4, state.commitCount());
    }

    @Test
    public void removingABagRowCompactsTheFollowingRowsWithoutChangingTheirIds() throws IOException {
        UUID ore = state.addItem(Kind.BAG, 1, ORE, 1);
        UUID herb = state.addItem(Kind.BAG, 3, HERB, 2);
        UUID instance = UUID.randomUUID();
        UUID blade = state.addEquipment(Kind.BAG, 4, instance, BLADE_METADATA);
        UUID hotbar = state.addItem(Kind.HOTBAR, 3, HERB, 1);

        assertEquals(1, move(load(), Kind.BAG, ore, Amount.ONE));

        View saved = load();
        assertEquals(List.of(herb, blade), saved.entries(Kind.BAG).stream().map(Entry::id).toList());
        assertEquals(List.of(1, 2), saved.entries(Kind.BAG).stream().map(Entry::slot).toList());
        assertBlade(instanceEntry(saved, Kind.BAG, instance));
        assertEquals(hotbar, saved.entries(Kind.HOTBAR).getFirst().id());
        assertEquals(Integer.valueOf(3), saved.entries(Kind.HOTBAR).getFirst().slot());
    }

    @Test
    public void removingTheLastItemInABagSlotCompactsOnlyTheBagLikePaper() throws IOException {
        UUID ore = state.addItem(Kind.BAG, 1, ORE, 2);
        UUID herb = state.addItem(Kind.BAG, 3, HERB, 3);
        UUID instance = UUID.randomUUID();
        UUID blade = state.addEquipment(Kind.BAG, 4, instance, BLADE_METADATA);
        UUID hotbar = state.addItem(Kind.HOTBAR, 3, HERB, 4);

        assertEquals(1, move(load(), Kind.BAG, ore, Amount.ONE));
        View partial = load();
        assertEquals(Integer.valueOf(3), entry(partial, Kind.BAG, herb).slot());
        assertEquals(1, move(partial, Kind.BAG, ore, Amount.ONE));

        View after = load();
        assertEquals(Integer.valueOf(1), entry(after, Kind.BAG, herb).slot());
        assertEquals(3, entry(after, Kind.BAG, herb).quantity());
        Entry movedBlade = entry(after, Kind.BAG, blade);
        assertEquals(Integer.valueOf(2), movedBlade.slot());
        assertEquals(instance, movedBlade.instanceId());
        assertBlade(movedBlade);
        assertEquals(Integer.valueOf(3), entry(after, Kind.HOTBAR, hotbar).slot());
        assertEquals(2, quantity(after, Kind.STORAGE, ORE));
        assertEquals(2, state.commitCount());
    }

    private static Entry entry(View view, Kind kind, UUID id) {
        return view.entries(kind).stream().filter(row -> id.equals(row.id())).findFirst().orElseThrow();
    }

    @Test
    public void fullStorageAllowsExistingStackAndExpansionTokenAllowsNewRow() throws IOException {
        UUID ore = state.addItem(Kind.BAG, 1, ORE, 6);
        UUID herb = state.addItem(Kind.BAG, 2, HERB, 2);
        UUID instance = UUID.randomUUID();
        UUID blade = state.addEquipment(Kind.BAG, 3, instance, BLADE_METADATA);
        state.addItem(Kind.STORAGE, 1, ORE, 200);
        for (int slot = 2; slot <= 225; slot++) {
            state.addEquipment(Kind.STORAGE, slot, UUID.randomUUID(), null);
        }
        UUID existingStorage = state.inventory(Kind.STORAGE);

        View full = load();
        assertEquals(225, full.entryLimit());
        assertEquals(225, full.entries(Kind.STORAGE).size());
        assertEquals(Reason.NO_SPACE,
                assertThrows(MoveRejected.class, () -> move(full, Kind.BAG, herb, Amount.ONE)).reason());
        assertEquals(Reason.NO_SPACE,
                assertThrows(MoveRejected.class, () -> move(full, Kind.BAG, blade, Amount.ONE)).reason());
        assertTrue(state.posts.isEmpty());
        View unchanged = load();
        assertBlade(instanceEntry(unchanged, Kind.BAG, instance));
        assertTrue(unchanged.entries(Kind.STORAGE).stream().noneMatch(row -> instance.equals(row.instanceId())));
        assertEquals(6, move(full, Kind.BAG, ore, Amount.ALL));

        View merged = load();
        assertEquals(225, merged.entries(Kind.STORAGE).size());
        assertEquals(206, quantity(merged, Kind.STORAGE, ORE));
        assertEquals(0, quantity(merged, Kind.BAG, ORE));
        assertEquals(2, quantity(merged, Kind.BAG, HERB));
        assertEquals(existingStorage, state.inventory(Kind.STORAGE));

        state.addItem(Kind.CURRENCY, null, TOKEN, 1);
        View expanded = load();
        assertEquals(6, expanded.maxPages());
        assertEquals(270, expanded.entryLimit());
        assertEquals(1, move(expanded, Kind.BAG, herb, Amount.ONE));
        View saved = load();
        assertEquals(226, saved.entries(Kind.STORAGE).size());
        assertEquals(1, quantity(saved, Kind.STORAGE, HERB));
        assertEquals(1, quantity(saved, Kind.CURRENCY, TOKEN));
    }

    @Test
    public void fullBagWithdrawsOnlyWhatFitsItsExistingStack() throws IOException {
        state.addItem(Kind.BAG, 1, ORE, 63);
        for (int slot = 2; slot <= 35; slot++) state.addItem(Kind.BAG, slot, HERB, 16);
        state.addItem(Kind.BAG, null, HERB, 16);
        UUID stored = state.addItem(Kind.STORAGE, 7, ORE, 5);

        assertEquals(1, move(load(), Kind.STORAGE, stored, Amount.ALL));
        View capped = load();
        assertEquals(64, quantity(capped, Kind.BAG, ORE));
        assertEquals(4, quantity(capped, Kind.STORAGE, ORE));
        assertEquals(Reason.NO_SPACE,
                assertThrows(MoveRejected.class, () -> move(capped, Kind.STORAGE, stored, Amount.ONE)).reason());
        assertEquals(1, state.posts.size());
    }

    @Test
    public void overflowEquipmentDoesNotOccupyTheLastAvailableBagSlot() throws IOException {
        for (int slot = 1; slot <= 35; slot++) state.addItem(Kind.BAG, slot, HERB, 16);
        UUID overflow = UUID.randomUUID();
        UUID instance = UUID.randomUUID();
        state.addEquipment(Kind.BAG, 37, overflow, BLADE_METADATA);
        UUID stored = state.addEquipment(Kind.STORAGE, 1, instance, BLADE_METADATA);

        assertEquals(1, move(load(), Kind.STORAGE, stored, Amount.ONE));
        View saved = load();
        Entry withdrawn = instanceEntry(saved, Kind.BAG, instance);
        Entry archived = instanceEntry(saved, Kind.BAG, overflow);
        assertEquals(Integer.valueOf(36), withdrawn.slot());
        assertEquals(Integer.valueOf(37), archived.slot());
        assertBlade(withdrawn);
        assertBlade(archived);
        assertTrue(saved.entries(Kind.STORAGE).isEmpty());
    }

    @Test
    public void legacyPetsAndEggsGetTheirCanonicalItemIdOnWithdrawal() throws IOException {
        UUID pet = UUID.randomUUID();
        UUID egg = UUID.randomUUID();
        UUID petRow = state.addLegacyPet(1, pet, false);
        UUID eggRow = state.addLegacyPet(2, egg, true);

        View shown = load();
        assertEquals(2, shown.entries(Kind.STORAGE).size());
        shown.entries(Kind.STORAGE).forEach(entry -> assertNull(entry.itemId()));
        assertEquals(1, move(shown, Kind.STORAGE, petRow, Amount.ONE));
        assertEquals(1, move(load(), Kind.STORAGE, eggRow, Amount.ONE));

        View saved = load();
        assertTrue(saved.entries(Kind.STORAGE).isEmpty());
        assertPet(instanceEntry(saved, Kind.BAG, pet), PET, "PET");
        assertPet(instanceEntry(saved, Kind.BAG, egg), PET_EGG, "PET_EGG");
    }

    @Test
    public void sameDisplayedVersionCanOnlyCommitOneConcurrentClick() throws Exception {
        UUID ore = state.addItem(Kind.BAG, 1, ORE, 6);
        state.addItem(Kind.STORAGE, 1, ORE, 2);
        assertSingleConcurrentCommit(load(), ore);
        View current = load();
        assertEquals(5, quantity(current, Kind.BAG, ORE));
        assertEquals(3, quantity(current, Kind.STORAGE, ORE));
    }

    @Test
    public void concurrentClicksLeaveExactlyOneCopyOfTheEquipment() throws Exception {
        UUID instance = UUID.randomUUID();
        UUID blade = state.addEquipment(Kind.BAG, 1, instance, BLADE_METADATA);
        state.addItem(Kind.STORAGE, 1, ORE, 2);

        assertSingleConcurrentCommit(load(), blade);
        View current = load();
        assertEquals(0, quantity(current, Kind.BAG, BLADE));
        assertEquals(1, quantity(current, Kind.STORAGE, BLADE));
        assertBlade(instanceEntry(current, Kind.STORAGE, instance));
        assertEquals(List.of("STORAGE"), rejoin().entries().stream()
                .filter(row -> instance.equals(row.instanceId()))
                .map(CharacterState.Entry::inventory).toList());
    }

    @Test
    public void lostAcknowledgementReplaysCommittedRequestOnceAndKeepsItemIdentity() throws IOException {
        UUID ore = state.addItem(Kind.HOTBAR, 1, ORE, 9);
        UUID instance = UUID.randomUUID();
        UUID blade = state.addEquipment(Kind.BAG, 2, instance, BLADE_METADATA);
        UUID itemOperation = UUID.randomUUID(), instanceOperation = UUID.randomUUID();
        state.interruptAck(itemOperation, true);
        state.interruptAck(instanceOperation, true);

        assertEquals(1, move(load(), lease, itemOperation, Kind.HOTBAR, ore, Amount.ONE));
        assertEquals(1, move(load(), lease, instanceOperation, Kind.BAG, blade, Amount.ONE));
        assertEquals(List.of(itemOperation.toString(), instanceOperation.toString()), state.probes);
        assertEquals(4, state.posts.size());
        assertEquals(2, state.commitCount());
        assertEquals(state.posts.get(0), state.posts.get(1));
        assertEquals(state.posts.get(2), state.posts.get(3));

        CharacterState joined = rejoin();
        assertEquals(8, joined.hotbar().get(1).quantity());
        assertEquals(List.of("STORAGE"), joined.entries().stream()
                .filter(row -> instance.equals(row.instanceId()))
                .map(CharacterState.Entry::inventory).toList());
        View saved = load();
        assertEquals(8, quantity(saved, Kind.HOTBAR, ORE));
        assertEquals(1, quantity(saved, Kind.STORAGE, ORE));
        assertEquals(1, quantity(saved, Kind.STORAGE, BLADE));
        assertEquals(0, quantity(saved, Kind.BAG, BLADE));
        assertBlade(instanceEntry(saved, Kind.STORAGE, instance));
    }

    @Test
    public void staleLeaseAndSwitchedCharacterCannotPost() throws IOException {
        UUID ore = state.addItem(Kind.BAG, 1, ORE, 3);
        View shown = load();
        UUID oldLease = lease;
        rejoin();

        assertThrows(AstralApi.SnapshotConflict.class,
                () -> move(shown, oldLease, UUID.randomUUID(), Kind.BAG, ore, Amount.ONE));
        state.switchCharacter();
        assertThrows(AstralApi.SnapshotConflict.class,
                () -> move(shown, lease, UUID.randomUUID(), Kind.BAG, ore, Amount.ONE));
        assertTrue(state.posts.isEmpty());
        assertEquals(0, state.commitCount());
    }

    @Test
    public void currencyWithdrawalMergesIntoItsExistingCurrencyRow() throws IOException {
        UUID currencyRow = state.addItem(Kind.CURRENCY, null, COIN, 100);
        UUID stored = state.addItem(Kind.STORAGE, 1, COIN, 50);

        assertEquals(50, move(load(), Kind.STORAGE, stored, Amount.ALL));
        View saved = load();
        assertTrue(saved.entries(Kind.STORAGE).isEmpty());
        assertEquals(0, quantity(saved, Kind.BAG, COIN));
        assertEquals(1, saved.entries(Kind.CURRENCY).size());
        Entry currency = saved.entries(Kind.CURRENCY).getFirst();
        assertEquals(currencyRow, currency.id());
        assertNull(currency.slot());
        assertEquals(150, currency.quantity());
    }

    private void assertSingleConcurrentCommit(View shown, UUID source) throws Exception {
        state.rendezvousAtNextTwoPosts();

        try (var tasks = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = tasks.submit(() -> tryConcurrentDeposit(shown, source));
            var b = tasks.submit(() -> tryConcurrentDeposit(shown, source));
            assertEquals(1, a.get(10, TimeUnit.SECONDS) + b.get(10, TimeUnit.SECONDS));
        }

        assertEquals(List.of(200, 409), state.postStatuses);
        assertEquals(2, state.posts.size());
        assertNotEquals(state.posts.get(0).get("snapshotId"), state.posts.get(1).get("snapshotId"));
        assertEquals(1, state.commitCount());
    }

    private int tryConcurrentDeposit(View shown, UUID source) throws IOException {
        try {
            return Math.toIntExact(move(shown, Kind.BAG, source, Amount.ONE));
        } catch (AstralApi.SnapshotConflict stale) {
            return 0;
        }
    }

    private CharacterState rejoin() throws IOException {
        UUID oldLease = lease;
        lease = state.join(api);
        assertNotEquals(oldLease, lease);
        var loaded = api.loadCharacter(state.player, masters);
        assertEquals(CharacterLoad.Status.READY, loaded.status());
        assertEquals(state.account, loaded.state().accountId());
        return loaded.state();
    }

    private View load() throws IOException {
        return StorageService.view(bags.load(state.player, state.account, masters), masters);
    }

    private long move(View view, Kind from, UUID entry, Amount amount) throws IOException {
        return move(view, lease, UUID.randomUUID(), from, entry, amount);
    }

    private long move(View view, UUID lease, UUID operation, Kind from, UUID entry, Amount amount) throws IOException {
        var result = StorageService.transfer(view, operation, from, entry, amount);
        bags.save(view.inventory(), result.inventory(), lease, operation);
        return result.moved();
    }

    private static long quantity(View view, Kind kind, String item) {
        return view.entries(kind).stream().filter(row -> item.equals(row.itemId()))
                .mapToLong(Entry::quantity).sum();
    }

    private static Entry instanceEntry(View view, Kind kind, UUID instance) {
        List<Entry> found = view.entries(kind).stream()
                .filter(row -> Objects.equals(instance, row.instanceId())).toList();
        assertEquals(1, found.size());
        return found.getFirst();
    }

    private static void assertBlade(Entry entry) {
        assertEquals(BLADE, entry.itemId());
        assertEquals("EQUIPMENT", entry.instanceType());
        assertEquals(1, entry.quantity());
        var metadata = JsonParser.parseString(entry.metadataJson()).getAsJsonObject();
        assertEquals(6, metadata.get("fixtureMark").getAsInt());
        assertEquals("test", metadata.get("origin").getAsString());
    }

    private static void assertPet(Entry entry, String canonicalItem, String type) {
        assertEquals(1, entry.quantity());
        assertEquals(canonicalItem, entry.itemId());
        assertEquals(type, entry.instanceType());
    }
}
