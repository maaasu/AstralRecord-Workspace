package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.inventory.gui.InventoryMenus;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.AbstractInventory;

final class InventoryActions {
    final InventoryStore store;
    final InventoryMenus menus;
    private final AstralApi api;
    private final PlayerSessions sessions;
    private final MasterData masters;

    InventoryActions(
            Path root,
            AstralApi api,
            MasterData masters,
            PlayerSessions sessions,
            PlayerMenus navigation)
            throws IOException {
        this.api = api;
        this.sessions = sessions;
        this.masters = masters;
        this.store = new InventoryStore(api);
        this.menus =
                new InventoryMenus(
                        root,
                        this::dispatchInventory,
                        (p, slot) -> selectHeldSlot(sessions, p, slot),
                        p -> {
                            var session = sessions.get(p);
                            return session != null && session.guiPackReady;
                        },
                        navigation::navigateMenu);
    }

    private record Interaction(
            Player player,
            Session session,
            CharacterState character,
            AbstractInventory origin,
            InventoryStore.View previousView,
            InventoryMenus.Change change,
            InventoryMenus.HeldSlotAfterSave heldSlotAfterSave,
            Consumer<InventoryMenus.Data> render) {}

    private void dispatchInventory(
            Player player,
            AbstractInventory expected,
            InventoryStore.View shown,
            InventoryMenus.Change change,
            InventoryMenus.HeldSlotAfterSave heldSlotAfterSave,
            Consumer<InventoryMenus.Data> render) {
        Session session = sessions.get(player);
        if (session == null || session.transferring || player.getOpenInventory() != expected)
            return;
        CharacterState character = session.character;
        if (character == null || !character.gameplay()) {
            player.sendMessage(Component.text(api.message(session.language, "inventory_loading")));
            return;
        }
        var request = new Interaction(
                player, session, character, expected, shown, change, heldSlotAfterSave, render);
        if (!sessions.submit(session, () -> resolve(request))) {
            menus.invalidate(player);
            player.sendMessage(Component.text(api.message(session.language, "request_pending")));
        }
    }

    private void resolve(Interaction request) {
        var player = request.player();
        var session = request.session();
        UUID account = request.character().accountId();
        try {
            if (request.change() != null) saveChange(request);
            var snapshot = masters.snapshot();
            var view = store.load(player.getUuid(), account, snapshot);
            var updated = api.loadCharacter(player.getUuid(), snapshot).state();
            if (updated == null || !account.equals(updated.accountId()))
                throw new IOException("キャラクターの選択が変わりました");
            session.uncertainInventory = false;
            sessions.onTick(
                    player,
                    session,
                    () -> {
                        if (projectInventory(player, session, updated, request.heldSlotAfterSave())) {
                            render(request, inventoryData(view, snapshot, session, updated));
                        }
                    });
        } catch (InventoryStore.InvalidMove denied) {
            sessions.onTick(
                    player,
                    session,
                    () -> {
                        if (request.previousView() == null) return;
                        player.sendMessage(Component.text(denied.getMessage()));
                        render(
                                request,
                                inventoryData(
                                        request.previousView(),
                                        masters.snapshot(),
                                        session,
                                        request.character()));
                    });
        } catch (Exception error) {
            if (request.change() != null) session.uncertainInventory = true;
            sessions.onTick(
                    player,
                    session,
                    () -> {
                        menus.invalidate(player);
                        player.sendMessage(
                                Component.text(api.message(session.language, "inventory_retry")));
                    });
            System.err.println("所持品操作の完了を確認できません　" + error.getClass().getSimpleName());
        }
    }

    static boolean selectHeldSlot(PlayerSessions sessions, Player player, byte slot) {
        Session session = sessions.get(player);
        if (session == null || session.joining || session.transferring || !player.isOnline())
            return false;
        CharacterState character = session.character;
        if (character == null || !character.gameplay()) return false;
        if (player.getHeldSlot() != slot) {
            player.setHeldItemSlot(slot);
            character.health().apply(player, false);
        }
        return true;
    }

    static boolean projectInventory(
            Player player,
            Session session,
            CharacterState updated,
            InventoryMenus.HeldSlotAfterSave heldSlotAfterSave) {
        CharacterState current = session.character;
        if (current == null || !updated.accountId().equals(current.accountId())) return false;
        // 保存先の主手を先に選び、その枠の最大HPで現在HPの上限を決める。
        if (heldSlotAfterSave != null && !session.joining && !session.transferring)
            heldSlotAfterSave.apply(player);
        updated.apply(player, false);
        session.character = updated;
        return true;
    }

    private void saveChange(Interaction request) throws IOException {
        var session = request.session();
        var account = request.character().accountId();
        if (!account.equals(session.leaseAccount)) throw new IOException("保存対象が変わりました");
        if (session.uncertainInventory
                || request.previousView() == null
                || !api.hasCharacterRuntime(request.player().getUuid(), account, session.leaseId))
            throw new IOException("所持品の状態または保存権限を確認できません");
        UUID operation = UUID.randomUUID();
        switch (request.change()) {
            case InventoryMenus.Move move ->
                    store.move(
                            request.previousView(),
                            move.from(),
                            move.to(),
                            session.leaseId,
                            operation);
            case InventoryMenus.ApplyPreset preset ->
                    store.applyPreset(
                            request.previousView(), preset.id(), session.leaseId, operation);
        }
    }

    private void render(Interaction request, InventoryMenus.Data data) {
        if (request.player().getOpenInventory() == request.origin()) request.render().accept(data);
        else menus.projectBag(request.player(), data);
    }

    static InventoryMenus.Data inventoryData(
            InventoryStore.View view,
            MasterData.Snapshot masters,
            Session session,
            CharacterState character) {
        return new InventoryMenus.Data(
                view, masters, session.language, character.name() + "#" + character.slotIndex());
    }
}
