package io.github.maaasu.astralRecord.feature.item.service;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.inventory.service.InventorySaveCoordinator;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService;
import io.github.maaasu.astralRecord.feature.inventory.state.InventoryPersistence;
import io.github.maaasu.astralRecord.feature.item.repository.NexusScriptureRepository;
import io.github.maaasu.astralRecord.feature.item.model.NexusScripture;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** 起源と登録の編集を、既存の所持品保存境界で確定します。 */
public final class NexusScriptureService {
    private final AstralRecord plugin;
    private final InventoryService inventory;
    private final InventorySaveCoordinator saves;
    private final ItemService items;
    private final NexusScriptureRepository repository = new NexusScriptureRepository();

    public NexusScriptureService(AstralRecord plugin, InventoryService inventory,
                                 InventorySaveCoordinator saves, ItemService items) {
        this.plugin = plugin;
        this.inventory = inventory;
        this.saves = saves;
        this.items = items;
    }

    public enum Action {
        REGISTER, UNREGISTER, FUSE
    }

    public CompletableFuture<String> execute(AstPlayer owner, UUID scripture, Action action, UUID book) {
        UUID accountId = owner.getAccount().getUuid();
        InventoryService.NexusReturnSlot returnSlot = null;
        if (action == Action.UNREGISTER) {
            var model = items.findLoadedById(NexusScripture.ITEM_ID);
            if (model == null) return CompletableFuture.completedFuture("NOT_ELIGIBLE");
            returnSlot = inventory.reserveNexusReturnSlot(owner, model);
            if (returnSlot == null) return CompletableFuture.completedFuture("INVENTORY_FULL");
        }
        Operation operation = new Operation(accountId, scripture, action, book, returnSlot);
        saves.executeExclusiveAfterSave(accountId, operation.id, baseline -> {
            operation.baseline = baseline;
            return apply(operation);
        }).whenComplete((value, failure) -> {
            if (failure == null) {
                operation.completion.complete(value);
            } else if (operation.baseline == null) {
                operation.completion.completeExceptionally(failure);
            } else {
                retry(operation, failure);
            }
        });
        return operation.completion.whenComplete((result, failure) -> {
            if (operation.returnSlot != null) {
                inventory.releasePreparedInstanceReservation(operation.returnSlot.reservation());
            }
        });
    }

    private void retry(Operation operation, Throwable failure) {
        Logger.log(LogId.E_5202, failure, operation.scripture);
        if (!plugin.isEnabled()) {
            operation.completion.completeExceptionally(failure);
            return;
        }
        plugin.getServer().getScheduler().runTaskLater(plugin, () ->
            saves.executeExclusiveAfterSaveRecovery(operation.accountId, operation.id, ignored -> apply(operation))
                .whenComplete((value, retryFailure) -> {
                    if (retryFailure == null) operation.completion.complete(value);
                    else retry(operation, retryFailure);
                }), 100L);
    }

    private String apply(Operation operation) {
        if (operation.receipt == null) {
            operation.receipt = repository.mutate(
                operation.id, operation.accountId, operation.scripture, operation.action.name(), operation.book,
                operation.returnSlot == null ? null : operation.returnSlot.inventoryId(),
                operation.returnSlot == null ? null : operation.returnSlot.slotIndex());
        }
        if (!operation.applied && "SUCCESS".equals(operation.receipt.getCode())) {
            if (operation.action == Action.UNREGISTER && operation.receipt.getInventory().getEntries().stream()
                .anyMatch(entry -> operation.book.equals(entry.getInstanceId()))
                && items.preloadEquipmentInstances(List.of(operation.book.toString())) != ItemService.EquipmentPreloadResult.COMPLETE) {
                throw new IllegalStateException("Nexus book could not be reloaded");
            }
            inventory.reconcileOrbOperationEntries(operation.accountId, operation.receipt.getAffectedEntries(),
                operation.baseline, operation.receipt.getInventory());
            var current = operation.receipt.getEquipment();
            if (current == null) items.evictEquipmentInstanceFromCache(operation.scripture.toString());
            else items.applyCommittedNexusScripture(current);
            if (operation.action == Action.FUSE) items.evictEquipmentInstanceFromCache(operation.book.toString());
            operation.applied = true;
        }
        return operation.receipt.getCode();
    }

    private static final class Operation {
        final UUID id = UUID.randomUUID();
        final UUID accountId;
        final UUID scripture;
        final Action action;
        final UUID book;
        final InventoryService.NexusReturnSlot returnSlot;
        final CompletableFuture<String> completion = new CompletableFuture<>();
        InventoryPersistence.PersistedInventoryBaseline baseline;
        NexusScriptureRepository.Result receipt;
        boolean applied;

        Operation(UUID accountId, UUID scripture, Action action, UUID book, InventoryService.NexusReturnSlot returnSlot) {
            this.accountId = accountId;
            this.scripture = scripture;
            this.action = action;
            this.book = book;
            this.returnSlot = returnSlot;
        }
    }
}
