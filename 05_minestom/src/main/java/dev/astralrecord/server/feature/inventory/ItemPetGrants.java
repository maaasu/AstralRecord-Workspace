package dev.astralrecord.server.feature.inventory;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.inventory.persistence.InventoryItemGrant;
import dev.astralrecord.server.feature.inventory.item.AdminItemCatalog;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.api.AstralApi.PetGrant;
import java.io.IOException;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.minestom.server.entity.Player;
import dev.astralrecord.server.core.PlayerSessions;

/** ペットの個体作成を、対象キャラクターの所持品保存と同じ順序で実行する。 */
public final class ItemPetGrants {
    private static final String PENDING = "P_9603";
    private static final String FAILED = "item_pet_grant_failed";
    private static final String FULL = "P_5241";
    private static final String RETRY = "inventory_retry";

    private final AstralApi api;
    private final PlayerSessions sessions;
    private final InventoryActions inventory;

    public ItemPetGrants(AstralApi api, PlayerSessions sessions, InventoryActions inventory) {
        this.api = api;
        this.sessions = sessions;
        this.inventory = inventory;
    }

    public void grant(Player player, Session session, UUID account, AdminItemCatalog.Entry item, int requested,
               BiConsumer<Integer, String> result) {
        String error;
        synchronized (session) {
            if (session.pendingPetGrant != null || session.externalInventory != null
                    || session.inventory.questRewardPending()) {
                error = PENDING;
            } else if (!inventory.canWriteInventory(player, session, account) || session.inventory.blocked()) {
                error = RETRY;
            } else {
                var operation = new Operation(player, session, account, item, requested, result);
                session.pendingPetGrant = operation;
                if (operation.enqueue()) return;
                session.pendingPetGrant = null;
                error = RETRY;
            }
        }
        result.accept(0, error);
    }

    /** ローカル先行保存、個体作成、BAG 再読込を接続の直列キュー上で進める。 */
    public final class Operation {
        private final Player player;
        private final Session session;
        private final UUID account;
        private final String itemId;
        private final boolean egg;
        private final int requested;
        private final BiConsumer<Integer, String> result;
        private boolean queued;
        private String species;
        private int limit = -1;
        private int granted;
        private String error;
        private PetGrant unconfirmed;
        private boolean announced;

        private Operation(Player player, Session session, UUID account, AdminItemCatalog.Entry item, int requested,
                          BiConsumer<Integer, String> result) {
            this.player = player;
            this.session = session;
            this.account = account;
            this.itemId = item.id();
            this.egg = "pet_egg".equals(item.category());
            this.requested = Math.max(1, requested);
            this.result = result;
        }

        public boolean enqueue() {
            synchronized (session) {
                if (queued || session.pendingPetGrant != this) return true;
                queued = sessions.submit(session, this::run);
                return queued;
            }
        }

        private void run() {
            try {
                if (session.pendingPetGrant == this) inventory.flush(session);
            } catch (IOException unavailable) {
                if (session.pendingPetGrant != this) return;
                if (unconfirmed == null && granted == 0) {
                    ServerExceptions.report("ItemPetGrants.Operation#run", unavailable);
                    finish(RETRY);
                } else {
                    session.uncertainInventory = true;
                    if (!announced) {
                        ServerExceptions.report("ItemPetGrants.Operation#run", unavailable);
                        announced = true;
                        notifyResult(0, PENDING);
                    }
                }
            } finally {
                synchronized (session) {
                    queued = false;
                }
            }
        }

        public void resumeAfterSave() throws IOException {
            if (limit < 0) prepare();
            if (unconfirmed != null && !resolve(true)) {
                if (release() && (!announced || granted > 0)) notifyResult(granted, PENDING);
                return;
            }

            while (granted < limit) {
                if (!canStartAnother()) {
                    stop(RETRY);
                    break;
                }
                unconfirmed = new PetGrant(account, UUID.randomUUID(), species, itemId, egg);
                resolve(false);
            }

            if (granted > 0) inventory.reloadPetGrantBag(player, session, account);
            finish(error);
        }

        private void prepare() throws IOException {
            var current = session.inventory.view();
            if (!inventory.canWriteInventory(player, session, account)
                    || current == null || !account.equals(current.accountId())) {
                stop(RETRY);
                return;
            }
            if (InventoryItemGrant.freeBagSlots(current) == 0) {
                stop(FULL);
                return;
            }
            try {
                species = api.petGrantSpecies(itemId, egg);
            } catch (IOException unavailable) {
                ServerExceptions.report("ItemPetGrants.Operation#prepare", unavailable);
                stop(FAILED);
                return;
            }
            if (species == null) {
                stop(FAILED);
                return;
            }
            var saved = inventory.preparePetGrantBag(player, session, account);
            limit = Math.min(requested, InventoryItemGrant.freeBagSlots(saved));
            if (limit < requested) error = FULL;
        }

        private boolean canStartAnother() {
            if (!inventory.canWriteInventory(player, session, account)) return false;
            try {
                api.inventoryAccount(player.getUuid(), account);
            } catch (IOException unavailable) {
                ServerExceptions.report("ItemPetGrants.Operation#canStartAnother", unavailable);
                return false;
            }
            return inventory.canWriteInventory(player, session, account);
        }

        private boolean resolve(boolean retry) throws IOException {
            try {
                if (!retry || !api.findPetGrant(unconfirmed)) {
                    // 退出中は送信済みの ID だけを、同じキャラクターの保存権限で再送できる。
                    if (retry && !recoverRetryAuthority()) return false;
                    api.createPetGrant(unconfirmed, retry);
                }
                granted++;
            } catch (AstralApi.PetGrantRejected rejected) {
                ServerExceptions.report("ItemPetGrants.Operation#resolve", rejected);
                stop(FAILED);
            }
            unconfirmed = null;
            return true;
        }

        private boolean recoverRetryAuthority() throws IOException {
            try {
                api.inventoryAccount(player.getUuid(), account);
            } catch (AstralApi.SnapshotConflict changed) {
                // 確定済みの個体は旧キャラクターに残る。選択変更後は旧 ID の再送を打ち切る。
                if (account.equals(session.leaseAccount)) session.closeLease(api);
                return false;
            }
            var character = session.character;
            if (character == null || !account.equals(character.accountId())) return false;
            if (!api.hasCharacterRuntime(player.getUuid(), account, session.leaseId)
                    && !session.updateLease(api, character))
                throw new IOException("ペット付与の再送に必要な保存権限を確認できません");
            return true;
        }

        private void stop(String failure) {
            limit = granted;
            error = failure;
        }

        private void finish(String failure) {
            if (release()) notifyResult(granted, failure);
        }

        private boolean release() {
            synchronized (session) {
                if (session.pendingPetGrant != this) return false;
                if (announced && !session.inventory.dirty()) session.uncertainInventory = false;
                session.pendingPetGrant = null;
                return true;
            }
        }

        private void notifyResult(int amount, String failure) {
            sessions.onTick(player, session, () -> {
                var character = session.character;
                if (!session.transferring && character != null && account.equals(character.accountId()))
                    result.accept(amount, failure);
            });
        }
    }
}
