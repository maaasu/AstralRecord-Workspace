package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.inventory.gui.InventoryMenus;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore.Slot;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStoreFixtures;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.event.player.PlayerChangeHeldSlotEvent;
import net.minestom.server.listener.PlayerHeldListener;
import net.minestom.server.network.packet.client.play.ClientHeldItemChangePacket;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public final class HeldSlotHealthTest {
    private final PlayerSessions sessions = new PlayerSessions();
    private Player player;
    private PlayerSessions.Session session;
    private InventoryMenus.Data originalMenuData;
    private InventoryMenus.HeldSlotAfterSave pendingSelection;
    private Consumer<InventoryMenus.Data> renderPending;

    @Before
    public void readyCharacter() {
        MinecraftServer.init();
        GameEvents.heldSlots(sessions);
        player = new Player(new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        }, new GameProfile(UUID.randomUUID(), "fixture")) {
            @Override public void setView(float yaw, float pitch) {}
        };
        session = sessions.begin(player);
        session.joining = false;
        session.character = character(new CharacterHealth(145d, Map.of(1, 160d, 2, 175d)));
        session.character.health().apply(player, true);
    }

    @After
    public void closeSession() {
        if (player != null) sessions.remove(player);
        sessions.shutdown(ignored -> CompletableFuture.completedFuture(null));
    }

    @Test
    public void appliesTheConfirmedSelectionWithoutHealing() {
        player.setHealth(100f);
        select(1);
        assertEquals(1, player.getHeldSlot());
        assertHealth(145d, 100f);
        tick();
        assertHealth(160d, 100f);

        player.setHealth(160f);
        select(0);
        tick();
        assertHealth(145d, 145f);
    }

    @Test
    public void followsTheSlotSetByLaterEventListeners() {
        MinecraftServer.getGlobalEventHandler().addListener(
                PlayerChangeHeldSlotEvent.class, event -> event.setNewSlot((byte) 2));
        select(0);
        assertEquals(2, player.getHeldSlot());
        tick();
        assertHealth(175d, 145f);
    }

    @Test
    public void skipsACancelledEventEvenIfItsSlotIsSetLater() {
        MinecraftServer.getGlobalEventHandler().addListener(
                PlayerChangeHeldSlotEvent.class, event -> event.setCancelled(true));
        select(1);
        assertEquals(0, player.getHeldSlot());
        player.setHeldItemSlot((byte) 1);
        tick();
        assertHealth(145d, 145f);
    }

    @Test
    public void skipsTheSameSlotAndASelectionThatHasBeenReplaced() {
        player.setHeldItemSlot((byte) 1);
        select(1);
        tick();
        assertHealth(145d, 145f);

        select(2);
        player.setHeldItemSlot((byte) 1);
        tick();
        assertHealth(145d, 145f);
    }

    @Test
    public void ignoresAnEventWhileTransferringOrAfterTheSessionChanges() {
        select(1);
        session.transferring = true;
        tick();
        assertHealth(145d, 145f);

        session.transferring = false;
        select(2);
        sessions.remove(player);
        var replacement = sessions.begin(player);
        replacement.joining = false;
        replacement.character = character(new CharacterHealth(200d, Map.of()));
        replacement.character.health().apply(player, true);
        tick();
        assertHealth(200d, 200f);
    }

    @Test
    public void doesNotOverwriteANewerCharacterProjection() {
        select(2);
        CharacterState updated = character(new CharacterHealth(200d, Map.of(2, 210d)));
        updated.apply(player, false);
        session.character = updated;
        tick();
        assertHealth(210d, 145f);
    }

    @Test
    public void restoresTheSavedSlotBeforeProjectingHealthAfterAConflict() {
        player.setHeldItemSlot((byte) 1);
        session.character.health().apply(player, true);
        player.setHealth(150f);
        player.setHeldItemSlot((byte) 0);

        PlayerProfiles.projectCharacter(player, session.character, false, true);
        assertEquals(2, player.getHeldSlot());
        assertHealth(175d, 150f);
        tick();
        assertHealth(175d, 150f);
    }

    @Test
    public void ignoresClientSlotChangesDuringCharacterReload() {
        session.reloading = true;
        select(1);
        assertEquals(0, player.getHeldSlot());
        tick();
        assertHealth(145d, 145f);
    }

    @Test
    public void switchesGameModeWhenTheSelectedAccountChangesMode() {
        player.setGameMode(GameMode.ADVENTURE);
        var admin = character(new CharacterHealth(20d, Map.of()), 2);
        PlayerProfiles.projectCharacter(player, admin, false, false);
        assertEquals(GameMode.SURVIVAL, player.getGameMode());

        PlayerProfiles.projectCharacter(player, session.character, false, false);
        assertEquals(GameMode.ADVENTURE, player.getGameMode());
    }

    @Test
    public void equipmentMenuSelectsAnExistingWeaponAndAnEmptySlot() throws IOException {
        var menus = equipmentMenu();
        player.setHealth(130f);

        menus.clickNative(player, 1);
        assertEquals(1, player.getHeldSlot());
        assertHealth(160d, 130f);

        session.transferring = true;
        menus.clickNative(player, 3);
        assertEquals(1, player.getHeldSlot());
        assertHealth(160d, 130f);

        session.transferring = false;
        menus.clickNative(player, 3);
        assertEquals(3, player.getHeldSlot());
        assertHealth(145d, 130f);
    }

    @Test
    public void projectsTheSavedWeaponOnTheDestinationSlotWithoutClampingToTheOldSlot()
            throws IOException {
        var menus = equipmentMenu();
        var window = player.getOpenInventory();
        menus.clickNative(player, 1);
        player.setHealth(150f);
        menus.clickNative(player, 9);
        assertEquals(1, player.getHeldSlot());
        assertHealth(160d, 150f);

        CharacterState updated = character(new CharacterHealth(145d, Map.of(0, 175d)));
        InventoryActions.projectInventory(player, session, updated, pendingSelection);
        var nextView = InventoryStoreFixtures.mainHandMenus(player.getUuid(), updated.accountId(), true);
        renderPending.accept(new InventoryMenus.Data(nextView, originalMenuData.masters(), "ja", "fixture"));

        assertSame(window, player.getOpenInventory());
        assertEquals(0, player.getHeldSlot());
        assertHealth(175d, 150f);
    }

    @Test
    public void leavesTheHeldSlotAloneAfterRejectionOrWhenThePlayerClosesTheEquipmentMenu()
            throws IOException {
        var menus = equipmentMenu();
        menus.clickNative(player, 1);
        player.setHealth(150f);
        menus.clickNative(player, 9);
        renderPending.accept(originalMenuData);
        assertEquals(1, player.getHeldSlot());
        assertHealth(160d, 150f);

        menus.clickNative(player, 9);
        player.closeInventory();
        CharacterState updated = character(new CharacterHealth(145d, Map.of(0, 175d)));
        InventoryActions.projectInventory(player, session, updated, pendingSelection);
        assertEquals(1, player.getHeldSlot());
        assertHealth(145d, 145f);
    }

    private InventoryMenus equipmentMenu() throws IOException {
        var masters = new MasterData(path -> JsonParser.parseString(switch (path) {
            case "master-data/health" -> """
                    {"lastSeedRunId":"00000000-0000-0000-0000-000000000005",
                     "lastSeedRunStatus":"SUCCEEDED","lastSucceededAt":"2026-12-05T00:00:00Z"}
                    """;
            case "master-data/runtime-filebase" -> "{\"schemaVersion\":1,\"files\":[]}";
            case "Class/details?offset=0&limit=100",
                 "Class/details?offset=0&limit=1&generation=fixture",
                 "Skill/details?offset=0&limit=100&generation=fixture" ->
                    "{\"generation\":\"fixture\",\"total\":0,\"items\":[]}";
            case "Item/details?offset=0&limit=100&generation=fixture" -> """
                    {"generation":"fixture","total":1,"items":[{"master":{
                        "schemaVersion":1,"id":"blade","name":"試験用の剣","category":"equipment",
                        "icon":"IRON_SWORD","maxStack":1,"equipment":{"slot":"WEAPON"}
                    }}]}
                    """;
            default -> throw new IOException("想定外のマスター取得 " + path);
        })).refresh();
        var view = InventoryStoreFixtures.mainHandMenus(player.getUuid(), session.character.accountId(), false);
        originalMenuData = new InventoryMenus.Data(view, masters, "ja", "fixture");
        var menus = new InventoryMenus(Path.of("."),
                (who, screen, shown, change, selection, render) -> {
                    if (change == null) {
                        render.accept(originalMenuData);
                    } else {
                        assertEquals(new InventoryMenus.Move(new Slot("BAG", 1), new Slot("HOTBAR", 1)), change);
                        pendingSelection = selection;
                        renderPending = render;
                    }
                },
                (who, slot) -> InventoryActions.selectHeldSlot(sessions, who, slot),
                who -> false,
                (who, role) -> {});
        menus.openEquipment(player);
        return menus;
    }

    private CharacterState character(CharacterHealth health) {
        return character(health, 0);
    }

    private CharacterState character(CharacterHealth health, int mode) {
        return new CharacterState(player.getUuid(), UUID.fromString("00000000-0000-0000-0000-000000000001"),
                "fixture", 0, mode, 1, 0, "adventurer", "fixture", 1, 0, 0, 2, 0f, 0f, false,
                Map.of(), List.of(), Map.of(), List.of(), List.of(), health);
    }

    private void select(int slot) {
        PlayerHeldListener.heldListener(new ClientHeldItemChangePacket((short) slot), player);
    }

    private static void tick() {
        MinecraftServer.getSchedulerManager().processTick();
    }

    private void assertHealth(double maximum, float current) {
        assertEquals(maximum, player.getAttributeValue(Attribute.MAX_HEALTH), 0d);
        assertEquals(current, player.getHealth(), 0f);
    }
}
