package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;
import static dev.astralrecord.dev2.feature.playersetting.PlayerSettingKey.NIGHT_VISION;
import static dev.astralrecord.dev2.feature.playersetting.PlayerSettingKey.GUIDE_DISPLAY;
import static dev.astralrecord.dev2.feature.playersetting.PlayerSettingKey.DAMAGE_NUMBER_SIZE;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterLoad;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.login.LoginPresentation;
import dev.astralrecord.dev2.feature.skill.SkillLoadout;
import dev.astralrecord.dev2.feature.storage.service.StorageService.Kind;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.feature.inventory.gui.InventoryMenus;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.shared.gui.GuiSound;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.entity.metadata.other.InteractionMeta;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.entity.EntityAttackEvent;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.event.player.PlayerEntityInteractEvent;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.inventory.AbstractInventory;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.SystemChatPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.tag.Tag;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class StorageIntegrationTest {
    private static final Pos NPC_POSITION = new Pos(8.5, 64, 8.5);
    private static final Pos PLAYER_POSITION = new Pos(8.5, 64, 10.75);
    private static final Tag<String> PROJECTED_INSTANCE = Tag.String("astralrecord.instance");
    private static final PlayerControls.Values DEPARTURE_CONTROLS = new PlayerControls.Values(4, 70, -20);
    private static final StorageTransportFixture.AccountControls EXTERNAL_CONTROLS =
            new StorageTransportFixture.AccountControls(1, 6, -80, 25);

    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    private final StorageTransportFixture fixture = new StorageTransportFixture();
    private final UUID equipment = UUID.randomUUID();
    private PlayerSessions sessions = new PlayerSessions();
    private AstralApi api;
    private MasterData definitions;
    private InventoryActions inventory;
    private InstanceContainer instance;
    private Entity npc;
    private Player player;
    private final List<String> npcMessages = new ArrayList<>();
    private final List<String> equipmentSounds = new ArrayList<>();

    @Before
    public void setup() throws Exception {
        MinecraftServer.init();
        Path root = temporary.getRoot().toPath();
        fixture.addItem(Kind.BAG, 1, StorageTransportFixture.ORE, 3);
        fixture.addEquipment(Kind.HOTBAR, 3, equipment, "{\"fixtureMark\":6}");
        api = fixture.connect(root);
        Files.copy(Path.of("config/lang/inventory-ja.json"), root.resolve("config/lang/inventory-ja.json"));
        api.startCharacterRuntime();
        definitions = StorageTransportFixture.masterDataWithItems(List.of(com.google.gson.JsonParser.parseString("""
                {"schemaVersion":1,"id":"fixture-helmet","name":"試験兜","category":"equipment","icon":"iron_helmet",
                 "maxStack":1,"equipment":{"slot":"HEAD"}}
                """).getAsJsonObject()));
        definitions.refresh();
        inventory = new InventoryActions(root, api, definitions, sessions, new PlayerMenus(api, sessions, null, null));
        var storage = new StorageActions(api, sessions, inventory);
        GameEvents.inventory(sessions, inventory.menus, storage);

        // 地形とソケットを使わず、一チャンクの中で同じNPC当たり判定を利用する。
        instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        instance.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        instance.enableAutoChunkLoad(false);
        npc = new Entity(EntityType.INTERACTION);
        var hitbox = (InteractionMeta) npc.getEntityMeta();
        hitbox.setWidth(1);
        hitbox.setHeight(1);
        npc.setNoGravity(true);
        npc.setHasPhysics(false);
        npc.setInstance(instance, NPC_POSITION).get(5, TimeUnit.SECONDS);
        JsonObject npcDefinition = new JsonObject();
        npcDefinition.addProperty("template", "storage");
        GameEvents.storage(storage, target -> target == npc ? npcDefinition : null);
        join();
    }

    @After
    public void cleanup() {
        sessions.shutdown(connection -> {
            var session = sessions.remove(connection);
            if (session != null) session.closeLease(api);
            return CompletableFuture.completedFuture(null);
        });
        if (api != null) api.stopCharacterRuntime();
        if (player != null) player.remove();
        if (npc != null) npc.remove();
        if (instance != null) MinecraftServer.getInstanceManager().unregisterInstance(instance);
    }

    @Test public void actualHelmetEquipAndRemoveEachSendOneCueAndPreserveItsIdentity() throws Exception {
        UUID helmet = UUID.randomUUID();
        fixture.addEquipment(Kind.BAG, 2, helmet, "fixture-helmet", null);
        inventory.menus.openEquipment(player);
        awaitSave();
        assertNotNull(player.getOpenInventory());
        equipmentSounds.clear();
        click(player.getInventory(), 10);
        assertEquals(1, equipmentSounds.size());
        assertEquals("minecraft:item.armor.equip_generic", equipmentSounds.getFirst());
        assertEquals(helmet, sessions.get(player).inventory.view().equipped().stream()
                .filter(row -> row.slot().type().equals("HEAD")).findFirst().orElseThrow().instanceId());

        click(player.getOpenInventory(), 11);
        assertEquals(List.of("minecraft:item.armor.equip_generic", "minecraft:item.armor.equip_leather"), equipmentSounds);
        assertFalse(sessions.get(player).inventory.view().equipped().stream()
                .anyMatch(row -> row.slot().type().equals("HEAD")));
        assertTrue(sessions.get(player).inventory.view().entries().stream()
                .anyMatch(row -> "BAG".equals(row.container()) && helmet.equals(row.instanceId())));
    }

    @Test public void equipmentAudioDoesNotTreatOrdinaryInventoryMovementAsEquipping() {
        var bag = new InventoryStore.Slot("BAG", 1);
        var hotbar = new InventoryStore.Slot("HOTBAR", 1);
        var helmet = new InventoryStore.Slot("HEAD", 0);
        assertEquals(GuiSound.EQUIP,
                InventoryActions.equipmentMoveCue(new InventoryMenus.Move(bag, helmet), false));
        assertEquals(GuiSound.UNEQUIP,
                InventoryActions.equipmentMoveCue(new InventoryMenus.Move(helmet, bag), false));
        assertNull(InventoryActions.equipmentMoveCue(new InventoryMenus.Move(bag, hotbar), false));
        assertEquals(GuiSound.UNEQUIP, InventoryActions.equipmentMoveCue(
                new InventoryMenus.Move(new InventoryStore.Slot("HOTBAR", 10), bag), false));
        assertEquals(GuiSound.EQUIP,
                InventoryActions.equipmentMoveCue(new InventoryMenus.Move(bag, hotbar), true));
    }

    @Test
    public void leftClickStorageShowsPaperHelpOnlyWhenWithinSight() throws Exception {
        npcMessages.clear();
        player.setView(0, 0);
        EventDispatcher.call(new EntityAttackEvent(player, npc));
        assertTrue(npcMessages.isEmpty());
        lookAtNpc();
        instance.setBlock(8, 65, 9, Block.STONE);
        EventDispatcher.call(new EntityAttackEvent(player, npc));
        assertTrue(npcMessages.isEmpty());
        instance.setBlock(8, 65, 9, Block.AIR);
        EventDispatcher.call(new EntityAttackEvent(player, npc));
        assertEquals(List.of("ストレージ: 右クリックでストレージを開けます。"), npcMessages);
        assertNull("左クリックでは倉庫を開かない", player.getOpenInventory());
        openVault();
    }

    @Test
    public void npcAndNativeInventoryRoundTripKeepTheSameEquipmentAfterRejoining() throws Exception {
        interact(PlayerHand.OFF);
        assertNull(player.getOpenInventory());
        player.setView(0, 0);
        interact(PlayerHand.MAIN);
        assertNull(player.getOpenInventory());
        lookAtNpc();
        instance.setBlock(8, 64, 9, Block.STONE);
        instance.setBlock(8, 65, 9, Block.STONE);
        interact(PlayerHand.MAIN);
        assertNull(player.getOpenInventory());
        instance.setBlock(8, 64, 9, Block.AIR);
        instance.setBlock(8, 65, 9, Block.AIR);
        openVault();
        assertEquals(3, player.getInventory().getItemStack(9).amount());
        assertEquals(equipment.toString(), player.getInventory().getItemStack(2).getTag(PROJECTED_INSTANCE));

        int reads = fixture.inventoryReadCount();
        fixture.loseNextAcknowledgement();
        click(player.getInventory(), 9);
        click(player.getInventory(), 9);
        assertEquals(1, player.getInventory().getItemStack(9).amount());
        assertEquals(2, player.getOpenInventory().getItemStack(0).amount());

        click(player.getInventory(), 2);
        assertNull(player.getInventory().getItemStack(2).getTag(PROJECTED_INSTANCE));

        click(player.getOpenInventory(), 1);
        assertEquals(equipment, inventory.menus.storageSource(player, 10).instanceId());
        assertEquals(reads, fixture.inventoryReadCount());
        assertEquals(0, fixture.postCount());

        closeVault();
        assertNull(player.getOpenInventory());
        assertEquals(1, fixture.commitCount());
        assertEquals(2, fixture.postCount());
        assertEquals(2, count("STORAGE", StorageTransportFixture.ORE));

        Player oldPlayer = player;
        UUID retiredLease = sessions.remove(oldPlayer).leaseId;
        inventory.menus.forget(oldPlayer);
        oldPlayer.remove();
        join();
        assertNotEquals(retiredLease, sessions.get(player).leaseId);
        openVault();
        assertEquals(1, player.getInventory().getItemStack(9).amount());
        assertEquals(equipment, inventory.menus.storageSource(player, 10).instanceId());
        click(player.getOpenInventory(), 0);
        click(player.getOpenInventory(), 0);
        assertEquals(1, fixture.commitCount());
        assertEquals(3, player.getInventory().getItemStack(9).amount());
        closeVault();
        assertEquals(2, fixture.commitCount());
        assertEquals(3, fixture.postCount());
        assertEquals(3, count("BAG", StorageTransportFixture.ORE));
        assertEquals(0, count("STORAGE", StorageTransportFixture.ORE));
        var roundTrip = soleEquipment();
        assertEquals("BAG", roundTrip.inventory());
        assertEquals(1, roundTrip.quantity());
        assertEquals(equipment, roundTrip.instanceId());
        assertEquals(3, player.getInventory().getItemStack(9).amount());
    }

    @Test
    public void reopeningKeepsTheLocalDepositAndClosingRetriesTheSameSaveAfterLostReplies() throws Exception {
        openVault();
        fixture.loseNextAcknowledgementAndLookup();

        click(player.getInventory(), 9);
        int reads = fixture.inventoryReadCount();
        closeVault();
        assertNull(player.getOpenInventory());
        assertEquals(1, fixture.postCount());
        assertEquals(1, fixture.probeCount());
        assertEquals(1, fixture.commitCount());

        openVault();
        assertEquals(2, player.getInventory().getItemStack(9).amount());
        assertEquals(1, player.getOpenInventory().getItemStack(0).amount());
        assertEquals(reads, fixture.inventoryReadCount());
        closeVault();
        assertEquals(2, count("BAG", StorageTransportFixture.ORE));
        assertEquals(1, count("STORAGE", StorageTransportFixture.ORE));
        assertEquals(1, fixture.postCount());
        assertEquals(2, fixture.probeCount());
        assertEquals(1, fixture.commitCount());
    }

    @Test
    public void shutdownWaitsForDepartingInventoryAndRecoversTheSameReceipt() throws Exception {
        openVault();
        click(player.getInventory(), 9);
        fixture.loseNextAcknowledgementAndLookup();

        Path root = temporary.getRoot().toPath();
        Files.copy(Path.of("config/lang/login-ja.json"), root.resolve("config/lang/login-ja.json"));
        var transfers = new LobbyTransfers(api, sessions, new LoginPresentation(root), inventory, root);
        var gate = new CountDownLatch(1);
        assertTrue(sessions.submit(sessions.get(player), () -> {
            try {
                if (!gate.await(5, TimeUnit.SECONDS)) fail("退出前の処理を待機できませんでした");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError(interrupted);
            }
        }));
        var departed = transfers.endSession(player);
        var shutdown = CompletableFuture.supplyAsync(transfers::prepareShutdown);
        try {
            assertThrows(TimeoutException.class, () -> shutdown.get(200, TimeUnit.MILLISECONDS));
            assertFalse(departed.isDone());
        } finally {
            gate.countDown();
        }
        assertTrue(shutdown.get(5, TimeUnit.SECONDS));
        assertEquals(1, fixture.postCount());
        assertEquals(2, fixture.probeCount());
        assertEquals(1, fixture.commitCount());
        assertEquals(1, count("STORAGE", StorageTransportFixture.ORE));
    }

    private LobbyTransfers transfers() throws Exception {
        Path root = temporary.getRoot().toPath();
        Files.copy(Path.of("config/lang/login-ja.json"), root.resolve("config/lang/login-ja.json"));
        return new LobbyTransfers(api, sessions, new LoginPresentation(root), inventory, root);
    }

    @Test
    public void restoresDepartureWithAnOrdinaryHotbarItem() throws Exception {
        fixture.addItem(Kind.HOTBAR, 1, StorageTransportFixture.ORE, 2);
        var session = sessions.get(player);
        session.character = character();
        assertTrue(session.character.hotbar().values().stream().anyMatch(item ->
                StorageTransportFixture.ORE.equals(item.id()) && item.instance() == null));
        openVault();
        click(player.getInventory(), 9);
        fixture.snapshotsUnavailable(true);
        transfers().endSession(player).get(5, TimeUnit.SECONDS);
        Path file = soleDeparture();

        fixture.snapshotsUnavailable(false);
        restartTransfers().retryDeparture(fixture.playerId());
        assertEquals(1, count("STORAGE", StorageTransportFixture.ORE));
        assertFalse(Files.exists(file));
    }

    @Test
    public void keepsExternallyChangedSettingAfterDeparture() throws Exception {
        assertDepartedSettingMerge(false);
    }

    @Test
    public void keepsExternallyChangedSettingAfterRestart() throws Exception {
        assertDepartedSettingMerge(true);
    }

    private void assertDepartedSettingMerge(boolean restart) throws Exception {
        var transfers = transfers();
        var session = sessions.get(player);
        fixture.updateSettingOutsideSession("DAMAGE_NUMBER_SIZE", "{\"value\":\"NORMAL\"}");
        session.settings = api.loadPlayerSettings(player.getUuid());
        session.settings.edit(restart ? Map.of(DAMAGE_NUMBER_SIZE, "LARGE", NIGHT_VISION, "ON")
                : Map.of(DAMAGE_NUMBER_SIZE, "LARGE"));
        fixture.failNextSettingsPost();
        assertThrows(IOException.class, () -> session.flushSettings(api));
        assertTrue(session.settings.pending());
        transfers.endSession(player).get(5, TimeUnit.SECONDS);
        Path file = soleDeparture();
        String external = "{\"value\":\"SMALL\",\"paper\":true}";
        fixture.updateSettingOutsideSession("DAMAGE_NUMBER_SIZE", external);
        fixture.snapshotsUnavailable(false);

        (restart ? restartTransfers() : transfers).retryDeparture(fixture.playerId());
        var latest = api.loadPlayerSettings(fixture.playerId());
        assertEquals("SMALL", latest.value(DAMAGE_NUMBER_SIZE));
        if (restart) {
            assertEquals("ON", latest.value(NIGHT_VISION));
            var rows = fixture.lastPostedSnapshot().getAsJsonObject("playerSettings").getAsJsonArray("settings");
            assertTrue(rows.asList().stream().map(row -> row.getAsJsonObject())
                    .anyMatch(row -> external.equals(row.get("settingValueJson").getAsString())));
        }
        assertEquals(restart ? 1 : 0, fixture.commitCount());
        assertFalse(Files.exists(file));
    }

    @Test
    public void savesOrdinaryInventoryBeforeStagingSkill() throws Exception {
        var session = sessions.get(player);
        openVault();
        click(player.getInventory(), 9);
        assertTrue(session.inventory.dirty());
        assertFalse(session.inventory.hasPendingSave());
        var presets = java.util.stream.IntStream.rangeClosed(1, SkillLoadout.PRESET_COUNT)
                .mapToObj(index -> new SkillLoadout.Preset(index, List.of(), null, List.of(), true, 0)).toList();
        var learned = new CharacterState.Skill("fixture-skill", 1, UUID.randomUUID(), 1, List.of());
        var skills = new SkillLoadout(fixture.accountId(), List.of(learned), presets, 1, 0, 8, 0);
        UUID operation = UUID.randomUUID();
        var skill = inventory.stageSkill(player, session, fixture.accountId(), session.leaseId, operation,
                view -> api.prepareForgetSkill(session.character, skills, view, learned.learnedId()));
        assertEquals(1, fixture.commitCount());
        assertTrue(fixture.lastPostedSnapshot().has("inventories"));
        assertEquals(1, count("STORAGE", StorageTransportFixture.ORE));
        inventory.saveStagedSkill(session);
        assertTrue(skill.get(5, TimeUnit.SECONDS).skills().isEmpty());
        var submitted = fixture.lastPostedSnapshot();
        assertEquals(operation.toString(), submitted.get("snapshotId").getAsString());
        assertEquals(learned.learnedId().toString(), submitted.getAsJsonObject("learnedSkills")
                .getAsJsonArray("deletedSkills").get(0).getAsJsonObject().get("learnedSkillId").getAsString());
        assertFalse(submitted.has("inventories"));
    }

    @Test
    public void recordsUnacknowledgedInventoryBeforeTheFirstDeparturePost() throws Exception {
        var transfers = transfers();
        var session = sessions.get(player);
        openVault();
        click(player.getInventory(), 9);
        fixture.snapshotsUnavailable(true);
        assertThrows(IOException.class, () -> inventory.saveOne(session));
        UUID pending = session.inventory.pendingSnapshotId();
        assertNotNull(pending);
        fixture.snapshotsUnavailable(false);
        assertJournalAtNextInventoryPost();

        transfers.endSession(player).get(5, TimeUnit.SECONDS);
        assertEquals(List.of(pending.toString()), fixture.postedSnapshotIds());
        assertEquals(1, fixture.commitCount());
    }

    private void assertJournalAtNextInventoryPost() {
        fixture.onNextPost(post -> {
            try {
                assertEquals(post.get("snapshotId").getAsString(), inventoryOperation(soleDeparture()));
            } catch (Exception failure) {
                throw new AssertionError("送信前に所持品の操作IDが記録されていません", failure);
            }
        });
    }

    @Test
    public void retriesControlsAfterLosingDepartureLease() throws Exception {
        assertTransientControlsConflict(false);
    }

    @Test
    public void retriesControlsAfterSelectionChangesDuringDeparturePost() throws Exception {
        assertTransientControlsConflict(true);
    }

    @Test
    public void retriesControlsAfterLosingLeaseWhileConnected() throws Exception {
        var transfers = transfers();
        var session = sessions.get(player);
        session.controls = new PlayerControls(session.character);
        player.setHeldItemSlot((byte) 4);
        fixture.loseAuthorityOnNextControlsPost();
        var values = LobbyTransfers.captureControls(player);
        assertThrows(AstralApi.SnapshotConflict.class, () -> transfers.flushControls(session, session.character, values));
        transfers.endSession(player).get(5, TimeUnit.SECONDS);
        var operations = fixture.postedSnapshotIds();
        assertEquals(2, operations.size());
        assertEquals(operations.getFirst(), operations.getLast());
        assertEquals(4, fixture.controls().selectedHotbarSlot());
    }

    private void assertTransientControlsConflict(boolean switchSelection) throws Exception {
        var transfers = transfers();
        var session = sessions.get(player);
        session.controls = new PlayerControls(session.character);
        player.setHeldItemSlot((byte) 4);
        if (switchSelection) fixture.onNextPost(post -> fixture.switchCharacter());
        else fixture.loseAuthorityOnNextControlsPost();
        transfers.endSession(player).get(5, TimeUnit.SECONDS);
        Path file = soleDeparture();
        assertEquals(0, fixture.commitCount());
        String operation = fixture.postedSnapshotIds().getFirst();
        fixture.selectOriginalCharacter();
        transfers.retryDeparture(fixture.playerId());
        assertEquals(List.of(operation, operation), fixture.postedSnapshotIds());
        assertEquals(4, fixture.controls().selectedHotbarSlot());
        assertEquals(1, fixture.commitCount());
        assertFalse(Files.exists(file));
    }

    @Test
    public void waitsForSelectionWithoutBlockingRejoin() throws Exception {
        var transfers = transfers();
        var session = sessions.get(player);
        session.controls = new PlayerControls(session.character);
        player.setHeldItemSlot((byte) 4);
        openVault();
        click(player.getInventory(), 9);
        fixture.snapshotsUnavailable(true);
        transfers.endSession(player).get(5, TimeUnit.SECONDS);
        Path file = soleDeparture();
        fixture.snapshotsUnavailable(false);
        fixture.clearSelection();
        transfers.retryDeparture(fixture.playerId());
        assertTrue(Files.exists(file));
        assertEquals(0, fixture.commitCount());

        fixture.selectOriginalCharacter();
        transfers.retryDeparture(fixture.playerId());
        assertEquals(1, count("STORAGE", StorageTransportFixture.ORE));
        assertEquals(4, fixture.controls().selectedHotbarSlot());
        assertFalse(Files.exists(file));
    }

    @Test
    public void waitsForSelectionWithPendingSettingsAndControls() throws Exception {
        var transfers = transfers();
        var session = sessions.get(player);
        session.settings = api.loadPlayerSettings(fixture.playerId());
        session.settings.edit(Map.of(NIGHT_VISION, "ON"));
        session.controls = new PlayerControls(session.character);
        player.setHeldItemSlot((byte) 4);
        fixture.failNextSettingsPost();
        transfers.endSession(player).get(5, TimeUnit.SECONDS);
        Path file = soleDeparture();
        fixture.snapshotsUnavailable(false);
        fixture.clearSelection();
        transfers.retryDeparture(fixture.playerId());
        assertTrue(Files.exists(file));
        assertEquals(0, fixture.commitCount());

        fixture.selectOriginalCharacter();
        transfers.retryDeparture(fixture.playerId());
        assertEquals("ON", api.loadPlayerSettings(fixture.playerId()).value(NIGHT_VISION));
        assertEquals(4, fixture.controls().selectedHotbarSlot());
        assertFalse(Files.exists(file));
    }

    @Test
    public void retriesDepartureDespiteControlsVersionConflict() throws Exception {
        var transfers = transfers();
        Path file = deferDepartureWithControlsConflict(transfers);

        transfers.retryDeparture(fixture.playerId());

        assertDepartureCompletedAfterControlsConflict(file);
    }

    @Test
    public void shutsDownDespiteDepartedControlsVersionConflict() throws Exception {
        var transfers = transfers();
        Path file = deferDepartureWithControlsConflict(transfers);

        assertTrue(transfers.prepareShutdown());

        assertDepartureCompletedAfterControlsConflict(file);
    }

    @Test
    public void retriesRestoredDepartureDespiteControlsVersionConflict() throws Exception {
        Path file = deferDepartureWithControlsConflict(transfers());

        restartTransfers().retryDeparture(fixture.playerId());

        assertDepartureCompletedAfterControlsConflict(file);
    }

    private Path deferDepartureWithControlsConflict(LobbyTransfers transfers) throws Exception {
        var session = sessions.get(player);
        session.controls = new PlayerControls(session.character);
        openVault();
        click(player.getInventory(), 9);
        assertNotEquals(session.character.selectedHotbarSlot(), DEPARTURE_CONTROLS.slot());
        player.setHeldItemSlot((byte) DEPARTURE_CONTROLS.slot());
        player.setView(DEPARTURE_CONTROLS.yaw(), DEPARTURE_CONTROLS.pitch());

        fixture.snapshotsUnavailable(true);
        transfers.endSession(player).get(5, TimeUnit.SECONDS);
        Path file = soleDeparture();
        assertEquals(0, fixture.commitCount());
        assertEquals(3, count("BAG", StorageTransportFixture.ORE));
        assertEquals(0, count("STORAGE", StorageTransportFixture.ORE));

        fixture.updateControlsOutsideSession(EXTERNAL_CONTROLS.selectedHotbarSlot(), EXTERNAL_CONTROLS.yaw(),
                EXTERNAL_CONTROLS.pitch());
        fixture.snapshotsUnavailable(false);
        return file;
    }

    private void assertDepartureCompletedAfterControlsConflict(Path file) throws Exception {
        assertEquals(2, fixture.postCount());
        var submitted = fixture.lastPostedSnapshot().getAsJsonObject("accountControls");
        assertNotNull(submitted);
        assertEquals(EXTERNAL_CONTROLS.version() - 1, submitted.get("expectedVersion").getAsInt());
        assertEquals(DEPARTURE_CONTROLS.slot(), submitted.get("selectedHotbarSlot").getAsInt());
        assertEquals(DEPARTURE_CONTROLS.yaw(), submitted.get("viewYaw").getAsFloat(), 0f);
        assertEquals(DEPARTURE_CONTROLS.pitch(), submitted.get("viewPitch").getAsFloat(), 0f);
        assertEquals(EXTERNAL_CONTROLS, fixture.controls());
        assertEquals(1, fixture.commitCount());
        assertEquals(2, count("BAG", StorageTransportFixture.ORE));
        assertEquals(1, count("STORAGE", StorageTransportFixture.ORE));
        assertFalse(Files.exists(file));
    }

    @Test
    public void restoresInventoryAndSettingsAfterProcessRestart() throws Exception {
        var transfers = transfers();
        var session = sessions.get(player);
        openVault();
        click(player.getInventory(), 9);
        session.settings = api.loadPlayerSettings(player.getUuid());
        session.settings.edit(Map.of(NIGHT_VISION, "ON"));
        fixture.failNextSettingsPost();
        transfers.endSession(player).get(5, TimeUnit.SECONDS);

        Path file = soleDeparture();
        String settingId = fixture.postedSnapshotIds().getFirst();
        assertEquals(0, fixture.commitCount());
        var restored = restartTransfers();
        assertThrows(IOException.class, () -> restored.retryDeparture(fixture.playerId()));
        assertTrue(Files.exists(file));
        fixture.snapshotsUnavailable(false);
        restored.retryDeparture(fixture.playerId());

        assertEquals("ON", api.loadPlayerSettings(fixture.playerId()).value(NIGHT_VISION));
        assertEquals(1, count("STORAGE", StorageTransportFixture.ORE));
        assertEquals(2, count("BAG", StorageTransportFixture.ORE));
        assertTrue(fixture.probedSnapshotIds().contains(settingId));
        assertEquals(2, fixture.commitCount());
        assertFalse(Files.exists(file));
    }

    @Test
    public void acknowledgesCommittedInventoryAfterProcessRestartWithoutPostingAgain() throws Exception {
        var transfers = transfers();
        openVault();
        click(player.getInventory(), 9);
        fixture.loseNextAcknowledgementAndLookup();
        transfers.endSession(player).get(5, TimeUnit.SECONDS);

        Path file = soleDeparture();
        String accepted = fixture.postedSnapshotIds().getFirst();
        assertEquals(1, fixture.commitCount());
        var restored = restartTransfers();
        fixture.clearSelection();
        restored.retryDeparture(fixture.playerId());
        fixture.selectOriginalCharacter();

        assertEquals(List.of(accepted), fixture.postedSnapshotIds());
        assertEquals(List.of(accepted, accepted), fixture.probedSnapshotIds());
        assertEquals(1, fixture.commitCount());
        assertEquals(1, count("STORAGE", StorageTransportFixture.ORE));
        assertFalse(Files.exists(file));
    }

    @Test
    public void restoresRebasedInventoryIdAfterAnotherLostReplyAndRestart() throws Exception {
        var transfers = transfers();
        String herb = "fixture-herb";
        var other = fixture.addItem(Kind.BAG, 2, herb, 4);
        openVault();
        click(player.getInventory(), 9);
        fixture.snapshotsUnavailable(true);
        transfers.endSession(player).get(5, TimeUnit.SECONDS);
        Path file = soleDeparture();
        String first = inventoryOperation(file);

        fixture.updateQuantityOutsideSession(other, 10);
        var restored = restartTransfers();
        fixture.snapshotsUnavailable(false);
        fixture.loseNextAcknowledgementAndLookup();
        assertThrows(IOException.class, () -> restored.retryDeparture(fixture.playerId()));

        String replacement = inventoryOperation(file);
        assertNotEquals(first, replacement);
        assertEquals(List.of(first, replacement), fixture.postedSnapshotIds());
        assertEquals(1, fixture.commitCount());
        restartTransfers().retryDeparture(fixture.playerId());
        assertEquals(List.of(first, replacement), fixture.postedSnapshotIds());
        assertEquals(replacement, fixture.probedSnapshotIds().getLast());
        assertEquals(1, fixture.commitCount());
        assertEquals(1, count("STORAGE", StorageTransportFixture.ORE));
        assertEquals(10, count("BAG", herb));
        assertFalse(Files.exists(file));
    }

    @Test
    public void waitsForJournalReplacementBeforePostingTheRebasedInventory() throws Exception {
        var transfers = transfers();
        String herb = "fixture-herb";
        var other = fixture.addItem(Kind.BAG, 2, herb, 4);
        openVault();
        click(player.getInventory(), 9);
        fixture.snapshotsUnavailable(true);
        transfers.endSession(player).get(5, TimeUnit.SECONDS);
        Path file = soleDeparture();
        String first = inventoryOperation(file);
        fixture.updateQuantityOutsideSession(other, 10);

        // 元の記録を退避し、新しいIDのファイルへの置換を失敗させる。
        Path previous = Files.move(file, file.resolveSibling("previous.bak"));
        Files.createDirectory(file);
        Path blocker = Files.createFile(file.resolve("block"));
        fixture.snapshotsUnavailable(false);
        try {
            assertThrows(IOException.class, () -> transfers.retryDeparture(fixture.playerId()));
            assertEquals(List.of(first), fixture.postedSnapshotIds());
            assertEquals(0, fixture.commitCount());
        } finally {
            Files.delete(blocker);
            Files.delete(file);
            Files.move(previous, file);
        }

        transfers.retryDeparture(fixture.playerId());
        assertEquals(2, fixture.postCount());
        assertNotEquals(first, fixture.postedSnapshotIds().getLast());
        assertEquals(1, fixture.commitCount());
        assertEquals(1, count("STORAGE", StorageTransportFixture.ORE));
        assertEquals(10, count("BAG", herb));
        assertFalse(Files.exists(file));
    }

    @Test
    public void retriesInMemoryWhenTheFirstDepartureFileCannotBeCreated() throws Exception {
        var transfers = transfers();
        openVault();
        click(player.getInventory(), 9);
        Path directory = temporary.getRoot().toPath().resolve("data/pending-departures");
        Files.createDirectories(directory);
        Path blocker = Files.createFile(directory.resolve(fixture.playerId().toString()));

        transfers.endSession(player).get(5, TimeUnit.SECONDS);
        assertEquals(0, fixture.postCount());
        assertThrows(IOException.class, () -> transfers.retryDeparture(fixture.playerId()));
        assertEquals(0, fixture.postCount());
        Files.delete(blocker);
        assertJournalAtNextInventoryPost();
        transfers.retryDeparture(fixture.playerId());
        try (var files = Files.list(directory.resolve(fixture.playerId().toString()))) {
            assertEquals(0, files.count());
        }
        assertEquals(1, fixture.commitCount());
        assertEquals(2, count("BAG", StorageTransportFixture.ORE));
        assertEquals(1, count("STORAGE", StorageTransportFixture.ORE));
    }

    @Test
    public void restoresValidDepartureAlongsideDamagedAndMisplacedFiles() throws Exception {
        var transfers = transfers();
        openVault();
        click(player.getInventory(), 9);
        fixture.snapshotsUnavailable(true);
        transfers.endSession(player).get(5, TimeUnit.SECONDS);
        Path valid = soleDeparture();
        Path damaged = Files.writeString(valid.resolveSibling(UUID.randomUUID() + ".json"), "{");
        Path wrongName = Files.copy(valid, valid.resolveSibling(UUID.randomUUID() + ".json"));
        Path wrongOwner = Files.copy(valid, Files.createDirectory(
                valid.getParent().resolveSibling(UUID.randomUUID().toString())).resolve(valid.getFileName()));

        fixture.snapshotsUnavailable(false);
        var errors = new ByteArrayOutputStream();
        var stderr = System.err;
        try (var capture = new PrintStream(errors, true, StandardCharsets.UTF_8)) {
            System.setErr(capture);
            restartTransfers().retryDeparture(fixture.playerId());
        } finally {
            System.setErr(stderr);
        }

        String log = errors.toString(StandardCharsets.UTF_8);
        for (Path rejected : List.of(damaged, wrongName, wrongOwner)) {
            assertTrue(Files.exists(rejected));
            assertTrue(log, log.contains(rejected.toString()));
        }
        assertEquals("{", Files.readString(damaged));
        assertFalse(Files.exists(valid));
        assertEquals(1, fixture.commitCount());
        assertEquals(1, count("STORAGE", StorageTransportFixture.ORE));
    }

    private Path soleDeparture() throws Exception {
        Path owner = temporary.getRoot().toPath().resolve("data/pending-departures").resolve(fixture.playerId().toString());
        try (var files = Files.list(owner)) {
            var records = files.toList();
            assertEquals(1, records.size());
            Path file = records.getFirst();
            assertTrue(file.getFileName().toString().endsWith(".json"));
            return file;
        }
    }

    private String inventoryOperation(Path file) throws Exception {
        return JsonParser.parseString(Files.readString(file)).getAsJsonObject()
                .getAsJsonObject("inventory").get("id").getAsString();
    }

    private LobbyTransfers restartTransfers() throws Exception {
        Path root = temporary.getRoot().toPath();
        sessions.shutdown(p -> { throw new AssertionError("退出済みの接続が残っています"); });
        api.stopCharacterRuntime();
        api = fixture.connect(root, Files.readString(root.resolve("config/lang/ja.json")));
        api.startCharacterRuntime();
        sessions = new PlayerSessions();
        inventory = new InventoryActions(root, api, definitions, sessions, new PlayerMenus(api, sessions, null, null));
        var transfers = new LobbyTransfers(api, sessions, new LoginPresentation(root), inventory, root);
        transfers.restoreDepartures();
        return transfers;
    }

    @Test
    public void retriesDepartedUserSettingsOnTheNewSelection() throws Exception {
        var transfers = transfers();
        var session = sessions.get(player);
        openVault();
        click(player.getInventory(), 9);
        assertTrue(session.inventory.dirty());
        session.settings = api.loadPlayerSettings(player.getUuid());
        session.settings.edit(Map.of(NIGHT_VISION, "ON"));
        fixture.failNextSettingsPost();
        transfers.endSession(player).get(5, TimeUnit.SECONDS);
        assertTrue(session.settings.pending());
        var retired = session.settings.nextSnapshot(fixture.accountId());
        fixture.switchCharacter();
        fixture.updateSettingOutsideSession("PAPER_ONLY", "{\"future\":2}");
        fixture.snapshotsUnavailable(false);
        sessions.awaitPriorDeparture(player.getUuid());
        transfers.retryDeparture(player.getUuid());
        assertFalse(session.settings.pending());
        assertEquals("ON", api.loadPlayerSettings(player.getUuid()).value(NIGHT_VISION));
        assertEquals(character().accountId().toString(), fixture.lastPostedSnapshot().get("accountId").getAsString());
        assertNotEquals(retired.id().toString(), fixture.postedSnapshotIds().getLast());
        assertTrue(fixture.lastPostedSnapshot().toString().contains("PAPER_ONLY"));
        assertEquals(fixture.accountId(), session.character.accountId());
        assertEquals(1, fixture.commitCount());
        assertTrue(session.inventory.dirty());
        fixture.selectOriginalCharacter();
        transfers.retryDeparture(player.getUuid());
        assertFalse(session.inventory.dirty());
        assertEquals(1, count("STORAGE", StorageTransportFixture.ORE));
        assertEquals(fixture.accountId().toString(), fixture.lastPostedSnapshot().get("accountId").getAsString());
    }

    @Test
    public void shutdownConfirmsOldInventoryByReceiptWhileAnotherCharacterIsSelected() throws Exception {
        var transfers = transfers();
        openVault();
        click(player.getInventory(), 9);
        fixture.loseNextAcknowledgementAndLookup();
        transfers.endSession(player).get(5, TimeUnit.SECONDS);
        assertEquals(1, fixture.commitCount());
        fixture.switchCharacter();
        assertTrue(transfers.prepareShutdown());
        assertEquals(1, fixture.postCount());
        fixture.selectOriginalCharacter();
        assertEquals(1, count("STORAGE", StorageTransportFixture.ORE));
    }

    @Test
    public void resolvesLostReceiptOnItsSendingAccountAfterSelectionChangesAgain() throws Exception {
        var transfers = transfers();
        var session = sessions.get(player);
        session.settings = api.loadPlayerSettings(player.getUuid());
        session.settings.edit(Map.of(NIGHT_VISION, "ON"));
        fixture.failNextSettingsPost();
        transfers.endSession(player).get(5, TimeUnit.SECONDS);

        fixture.switchCharacter();
        fixture.snapshotsUnavailable(false);
        fixture.loseNextAcknowledgementAndLookup();
        assertThrows(java.io.IOException.class, () -> transfers.retryDeparture(player.getUuid()));
        assertEquals(1, fixture.commitCount());
        fixture.selectOriginalCharacter();
        fixture.updateSettingOutsideSession("NIGHT_VISION", "{\"enabled\":false}");
        int posts = fixture.postCount();
        transfers.retryDeparture(player.getUuid());
        assertFalse(session.settings.pending());
        assertEquals(posts, fixture.postCount());
        assertEquals("OFF", api.loadPlayerSettings(player.getUuid()).value(NIGHT_VISION));
    }

    @Test
    public void oldVaultClosesAfterSameCharacterReloadAndReopensWithCurrentInventory() throws Exception {
        openVault();
        var session = sessions.get(player);
        var originalAccount = session.character.accountId();
        var profiles = new PlayerProfiles(api, definitions, inventory, sessions, null, transfers(),
                new TrashActions(api, sessions, inventory), p -> {}, p -> {});
        var initialSlot = player.getOpenInventory().getItemStack(0);
        fixture.addItem(Kind.STORAGE, 1, StorageTransportFixture.ORE, 2);
        profiles.load(player, session, false);
        awaitSave();
        assertFalse(session.reloading);
        assertEquals(originalAccount, session.character.accountId());
        var old = player.getOpenInventory();
        assertNotNull(old);
        assertEquals(initialSlot, old.getItemStack(0));
        click(old, 48);
        assertNull(player.getOpenInventory());
        openVault();
        assertNotSame(old, player.getOpenInventory());
        var newSlot = player.getOpenInventory().getItemStack(0);
        assertNotEquals(initialSlot, newSlot);
        assertEquals(2, newSlot.amount());
    }

    @Test
    public void sameCharacterReloadInvalidatesPendingMenuEvenWhenSourceWindowStaysOpen() throws Exception {
        var session = sessions.get(player);
        var account = session.character.accountId();
        var source = new ActionMenu(InventoryType.CHEST_6_ROW, Component.text("元の画面"));
        var physical = BedrockInventoryBridge.open(player, source);
        var delayed = BedrockInventoryBridge.watchPageRequest(player);
        assertTrue(delayed.getAsBoolean());

        var profiles = new PlayerProfiles(api, definitions, inventory, sessions, null, transfers(),
                new TrashActions(api, sessions, inventory), p -> {}, p -> {});
        profiles.load(player, session, false);
        awaitSave();

        assertEquals(account, session.character.accountId());
        assertSame(physical, player.getOpenInventory());
        assertFalse("再読込前の要求は同じ画面が開いたままでも無効", delayed.getAsBoolean());
        var fresh = BedrockInventoryBridge.watchPageRequest(player);
        assertTrue(fresh.getAsBoolean());
        assertFalse(delayed.getAsBoolean());
    }

    @Test
    public void reloadWithNoSelectedCharacterKeepsTheOpenDraftForTheNextSelection() throws Exception {
        var session = sessions.get(player);
        session.settings = api.loadPlayerSettings(player.getUuid());
        var menus = new PlayerMenus(api, sessions, null, null);
        menus.settings = new PlayerSettingActions(api, sessions, null, sessions::adminCharacter);
        var profiles = new PlayerProfiles(api, definitions, inventory, sessions, null, transfers(),
                new TrashActions(api, sessions, inventory), p -> {}, p -> {});
        menus.showSettings(player, false);
        ActionMenu.click(new InventoryPreClickEvent(player.getOpenInventory(), player, new Click.Left(22)));
        fixture.clearSelection();
        profiles.load(player, session, false);
        awaitSave();
        assertNull(session.character);
        assertNull(player.getOpenInventory());
        assertTrue(session.settings.pending());
        fixture.switchCharacter();
        profiles.load(player, session, false);
        awaitSave();
        assertNotNull(session.character);
        assertFalse(session.settings.pending());
        assertEquals("ON", api.loadPlayerSettings(player.getUuid()).value(NIGHT_VISION));
    }

    @Test
    public void editsShareOneSaveReservationDuringAnOutage() throws Exception {
        var session = sessions.get(player);
        session.settings = api.loadPlayerSettings(player.getUuid());
        var actions = new PlayerSettingActions(api, sessions, null, sessions::adminCharacter);
        var gate = new CompletableFuture<Void>();
        sessions.finish(session, gate::join);
        fixture.snapshotsUnavailable(true);
        CompletableFuture<Void> saved;
        try {
            saved = actions.save(player, session, Map.of(GUIDE_DISPLAY, "ON"), false);
            for (int i = 0; i < 30; i++)
                assertSame(saved, actions.save(player, session, Map.of(GUIDE_DISPLAY, i % 2 == 0 ? "ON" : "OFF"), false));
        } finally {
            gate.complete(null);
        }
        assertThrows(java.util.concurrent.ExecutionException.class, () -> saved.get(5, TimeUnit.SECONDS));
        fixture.snapshotsUnavailable(false);
        transfers().endSession(player).get(5, TimeUnit.SECONDS);
        assertEquals(1, fixture.commitCount());
        assertEquals("OFF", api.loadPlayerSettings(player.getUuid()).value(GUIDE_DISPLAY));
    }

    @Test
    public void shutdownCollectsTheLastClickOnThePlayerTick() throws Exception {
        var transfers = transfers();
        var session = sessions.get(player);
        session.settings = api.loadPlayerSettings(player.getUuid());
        var menus = new PlayerMenus(api, sessions, null, null);
        menus.settings = new PlayerSettingActions(api, sessions, null, sessions::adminCharacter);
        menus.showSettings(player, false);
        var page = player.getOpenInventory();
        var shutdown = CompletableFuture.supplyAsync(transfers::prepareShutdown);
        // tick の開始前に届いたクリックは停止時の保存対象になる。
        assertThrows(TimeoutException.class, () -> shutdown.get(200, TimeUnit.MILLISECONDS));
        ActionMenu.click(new InventoryPreClickEvent(page, player, new Click.Left(22)));
        for (int i = 0; i < 100 && !shutdown.isDone(); i++) {
            player.scheduler().processTick();
            nextTick();
            Thread.sleep(10);
        }
        assertTrue(shutdown.get(5, TimeUnit.SECONDS));
        ActionMenu.click(new InventoryPreClickEvent(page, player, new Click.Left(23)));
        assertNull(page.getItemStack(23).get(DataComponents.ENCHANTMENT_GLINT_OVERRIDE));
        assertEquals("ON", api.loadPlayerSettings(player.getUuid()).value(NIGHT_VISION));
    }

    @Test
    public void switchingFromStorageToAnotherMenuSavesButFilterRoundTripDoesNot() throws Exception {
        assertStorageVisitSavesOnReplacement(false);
    }

    @Test
    public void switchingBedrockLogicalPageSavesButFilterRoundTripDoesNot() throws Exception {
        assertStorageVisitSavesOnReplacement(true);
    }

    @Test
    public void bedrockStorageTransferRefreshesSameWindowEvenWithOccupiedCursor() throws Exception {
        Player first = player;
        sessions.remove(first).closeLease(api);
        inventory.menus.forget(first);
        first.remove();
        join(".StorageFixture");
        openVault();
        var physical = player.getOpenInventory();
        var logical = BedrockInventoryBridge.page(physical);
        var cursor = ItemStack.of(Material.STICK);
        player.getInventory().setCursorItem(cursor);

        click(player.getInventory(), 9);
        assertSame(physical, player.getOpenInventory());
        assertSame(logical, BedrockInventoryBridge.page(physical));
        assertEquals(cursor, player.getInventory().getCursorItem());
        assertEquals(1, physical.getItemStack(0).amount());

        click(physical, 0);
        assertSame(physical, player.getOpenInventory());
        assertSame(logical, BedrockInventoryBridge.page(physical));
        assertEquals(cursor, player.getInventory().getCursorItem());
        assertEquals(0, fixture.postCount());
        player.getInventory().setCursorItem(ItemStack.AIR);
        closeVault();
        assertEquals(0, count("STORAGE", StorageTransportFixture.ORE));
        assertEquals(3, count("BAG", StorageTransportFixture.ORE));
    }

    @Test
    public void bedrockPhysicalReopenIsStillTheSameStorageVisit() throws Exception {
        Player first = player;
        sessions.remove(first).closeLease(api);
        inventory.menus.forget(first);
        first.remove();
        join(".StorageFixture");
        openVault();
        click(player.getInventory(), 9);
        var previous = player.getOpenInventory();

        player.getInventory().setCursorItem(ItemStack.of(Material.STICK));
        click(previous, 46);
        assertNotSame("カーソルを空にできない時は物理コンテナを開き直す", previous, player.getOpenInventory());
        awaitSave();
        assertEquals(0, fixture.postCount());

        player.getInventory().setCursorItem(ItemStack.AIR);
        click(player.getOpenInventory(), 49);
        click(player.getInventory(), 9);
        closeVault();
        assertEquals(1, fixture.commitCount());
        assertEquals(1, fixture.postCount());
        assertEquals(2, count("STORAGE", StorageTransportFixture.ORE));
    }

    @Test
    public void closingStorageFromTheServerAlsoSaves() throws Exception {
        openVault();
        click(player.getInventory(), 9);
        player.closeInventory();
        awaitSave();
        assertNull(player.getOpenInventory());
        assertEquals(1, fixture.commitCount());
        assertEquals(1, count("STORAGE", StorageTransportFixture.ORE));
    }

    private void assertStorageVisitSavesOnReplacement(boolean bedrock) throws Exception {
        if (bedrock) {
            Player first = player;
            sessions.remove(first).closeLease(api);
            inventory.menus.forget(first);
            first.remove();
            join(".StorageFixture");
        }
        openVault();
        var physical = player.getOpenInventory();
        click(player.getInventory(), 9);
        click(player.getOpenInventory(), 46);
        awaitSave();
        assertEquals("フィルター選択の途中で保存しない", 0, fixture.postCount());
        click(player.getOpenInventory(), 49);
        awaitSave();
        assertEquals("倉庫一覧に戻るだけでは保存しない", 0, fixture.postCount());

        var settings = new ActionMenu(InventoryType.CHEST_6_ROW, Component.text("設定"));
        var shown = BedrockInventoryBridge.open(player, settings);
        if (bedrock) assertSame(physical, shown);
        awaitSave();
        assertSame(settings, BedrockInventoryBridge.page(player.getOpenInventory()));
        assertEquals("倉庫を離れた時点で保存する", 1, fixture.commitCount());
        assertEquals(1, fixture.postCount());
        assertEquals(1, count("STORAGE", StorageTransportFixture.ORE));
        player.closeInventory(true, shown.getWindowId());
        awaitSave();
        assertEquals("他の画面を閉じても倉庫保存を重ねない", 1, fixture.postCount());
    }

    @Test
    public void storageRecoveryDoesNotCloseANewerBedrockPageOrMoveEquipmentTwice() throws Exception {
        Player first = player;
        var firstSession = sessions.remove(first);
        firstSession.closeLease(api);
        inventory.menus.forget(first);
        first.remove();
        join(".StorageFixture");
        openVault();
        assertTrue(BedrockInventoryBridge.isBedrock(player));
        var physical = player.getOpenInventory();
        var original = BedrockInventoryBridge.page(physical);
        var session = sessions.get(player);
        fixture.loseNextAcknowledgementAndLookup();

        click(player.getInventory(), 2);
        inventory.requestSave(player);
        drainRequests();
        assertTrue(session.uncertainInventory);
        assertEquals(1, fixture.postCount());
        assertEquals(1, fixture.probeCount());
        assertEquals(1, fixture.commitCount());

        var settings = new ActionMenu(InventoryType.CHEST_6_ROW, Component.text("設定"));
        assertSame(physical, BedrockInventoryBridge.open(player, settings));
        assertNotSame(original, BedrockInventoryBridge.page(physical));
        // 画面を離れると同じ操作の保存結果を自動照会する。状態の変化は照会を待って確認する。
        awaitSave();
        assertFalse(session.uncertainInventory);
        assertSame(physical, player.getOpenInventory());
        assertSame(settings, BedrockInventoryBridge.page(physical));
        assertEquals(2, fixture.probeCount());

        openVault();
        var recovered = soleEquipment();
        assertEquals("STORAGE", recovered.inventory());
        assertEquals(1, recovered.quantity());
        assertEquals(1, player.getOpenInventory().getItemStack(0).amount());
        assertNull(player.getInventory().getItemStack(2).getTag(PROJECTED_INSTANCE));
        assertEquals(3, count("BAG", StorageTransportFixture.ORE));
        assertEquals(1, fixture.postCount());
        assertEquals(1, fixture.commitCount());

        click(player.getOpenInventory(), 0);
        closeVault();
        var withdrawn = soleEquipment();
        assertEquals("BAG", withdrawn.inventory());
        assertEquals(1, withdrawn.quantity());
        // BAGの2番目は下段の表示枠10。固有IDはアイコンではなく版付き行に保持する。
        assertEquals(Integer.valueOf(2), withdrawn.slot());
        var source = inventory.menus.storageSource(player, 10);
        assertNotNull(source);
        assertEquals(equipment, source.instanceId());
        assertEquals(2, fixture.commitCount());
    }

    @Test
    public void sharedInventoryReadFromBeforeCharacterReloadCannotHydrateTheNewView() throws Exception {
        var session = sessions.get(player);
        assertNull(session.inventory.view());
        var loaded = new java.util.concurrent.atomic.AtomicInteger();
        var failures = new java.util.concurrent.atomic.AtomicInteger();
        inventory.readLocal(player, view -> loaded.incrementAndGet(), error -> failures.incrementAndGet());
        drainRequests();
        session.characterGeneration++;
        nextTick();

        assertNull("a scheduled result must not hydrate the inventory for a new character generation",
                session.inventory.view());
        assertEquals(0, loaded.get());
        assertEquals(0, failures.get());

        inventory.readLocal(player, view -> loaded.incrementAndGet(), error -> failures.incrementAndGet());
        awaitSave();
        assertNotNull(session.inventory.view());
        assertEquals(1, loaded.get());
        assertEquals(0, failures.get());
    }

    private void join() throws Exception {
        join("StorageFixture");
    }

    private void join(String name) throws Exception {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof net.minestom.server.network.packet.server.play.SoundEffectPacket cue
                        && cue.soundEvent().key().asString().startsWith("minecraft:item.armor.equip_"))
                    equipmentSounds.add(cue.soundEvent().key().asString());
                if (packet instanceof SystemChatPacket chat) {
                    String text = PlainTextComponentSerializer.plainText().serialize(chat.message());
                    if (text.contains("右クリック")) npcMessages.add(text);
                }
            }

            @Override public SocketAddress getRemoteAddress() {
                return new InetSocketAddress("127.0.0.1", 0);
            }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        player = new Player(connection, new GameProfile(fixture.playerId(), name));
        player.setRespawnPoint(PLAYER_POSITION);
        player.setInstance(instance, PLAYER_POSITION).get(5, TimeUnit.SECONDS);
        lookAtNpc();
        var session = sessions.begin(player);
        session.character = character();
        session.joining = false;
        session.leaseAccount = session.character.accountId();
        session.leaseId = fixture.join(api);
    }

    private void lookAtNpc() {
        var eye = player.getPosition().add(0, player.getEyeHeight(), 0);
        var direction = eye.withLookAt(NPC_POSITION.add(0, 0.5, 0));
        player.setView(direction.yaw(), direction.pitch());
    }

    private void interact(PlayerHand hand) {
        EventDispatcher.call(new PlayerEntityInteractEvent(player, npc, hand, Vec.ZERO));
    }

    private void openVault() throws Exception {
        interact(PlayerHand.MAIN);
        awaitSave();
        assertNotNull("倉庫画面を開けませんでした", player.getOpenInventory());
    }

    private void click(AbstractInventory target, int slot) {
        var event = new InventoryPreClickEvent(target, player, new Click.Left(slot));
        EventDispatcher.call(event);
        assertTrue("倉庫のクリックは通常の所持品移動にも渡さない", event.isCancelled());
    }

    private void closeVault() throws Exception {
        player.closeInventory(true, player.getOpenInventory().getWindowId());
        awaitSave();
    }

    private void awaitSave() throws Exception {
        drainRequests();
        nextTick();
    }

    private void drainRequests() throws Exception {
        sessions.finish(sessions.get(player), () -> {}).get(5, TimeUnit.SECONDS);
    }

    private static void nextTick() {
        MinecraftServer.getSchedulerManager().processTick();
    }

    private CharacterState character() throws Exception {
        var loaded = api.loadCharacter(player.getUuid(), definitions.snapshot());
        assertEquals(CharacterLoad.Status.READY, loaded.status());
        return loaded.state();
    }

    private long count(String inventoryName, String itemId) throws Exception {
        return character().entries().stream().filter(row -> inventoryName.equals(row.inventory())
                && itemId.equals(row.itemId())).mapToLong(CharacterState.Entry::quantity).sum();
    }

    private CharacterState.Entry soleEquipment() throws Exception {
        List<CharacterState.Entry> rows = character().entries().stream()
                .filter(row -> StorageTransportFixture.BLADE.equals(row.itemId())).toList();
        assertEquals(1, rows.size());
        assertEquals(equipment, rows.getFirst().instanceId());
        return rows.getFirst();
    }
}
