package dev.astralrecord.server.feature.inventory;

import static dev.astralrecord.server.feature.player.setting.PlayerSettingKey.AUTO_SAVE_MESSAGE;
import static dev.astralrecord.server.feature.player.setting.PlayerSettingKey.DROP_LOG_DISPLAY;

import static dev.astralrecord.server.feature.player.setting.PlayerSettingKey.RANDOM_STATUS_RANGE_DISPLAY;

import dev.astralrecord.server.feature.player.setting.PlayerSettings;
import dev.astralrecord.server.shared.item.ItemAppearance;
import dev.astralrecord.server.shared.item.ItemTooltip;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import net.minestom.server.component.DataComponents;
import java.math.BigDecimal;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.challenge.ChallengeLoot.Reward;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenus;
import dev.astralrecord.server.feature.inventory.persistence.InventoryItemGrant;
import dev.astralrecord.server.feature.inventory.persistence.InventoryQuestRewards;
import dev.astralrecord.server.feature.inventory.persistence.InventoryRewardGrant;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.inventory.persistence.NexusScriptureGrant;
import dev.astralrecord.server.feature.inventory.item.AdminItemCatalog;
import dev.astralrecord.server.feature.inventory.item.EquipmentDurability;
import dev.astralrecord.server.feature.economy.loginbonus.LoginBonusRewards;
import dev.astralrecord.server.feature.economy.mail.MailMenus;
import dev.astralrecord.server.feature.economy.mail.MailService;
import dev.astralrecord.server.feature.quest.service.QuestCatalog;
import dev.astralrecord.server.feature.quest.service.QuestRewardProgress;
import dev.astralrecord.server.feature.player.playerclass.AdministrativeProgress;
import dev.astralrecord.server.feature.quest.service.QuestService.RewardUnavailable;
import dev.astralrecord.server.feature.skill.SkillLoadout;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.AbstractInventory;
import net.minestom.server.timer.TaskSchedule;
import net.minestom.server.sound.SoundEvent;
import dev.astralrecord.server.core.PlayerMenus;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.challenge.DropReservations;
import dev.astralrecord.server.feature.skill.effect.SkillBuffs;
import dev.astralrecord.server.feature.player.setting.PlayerSettingActions;

public final class InventoryActions {
    public static final int LOW_BAG_SPACE_THRESHOLD = 3;

    public final InventoryStore store;
    public final InventoryMenus menus;
    public final ExternalInventoryActions external;
    private final AstralApi api;
    private final PlayerSessions sessions;
    private final MasterData masters;
    private final ArrayDeque<Runnable> dropNotices = new ArrayDeque<>();
    private int savePhase;
    private ConfirmedLevelUp levelUp = (player, level, rebirth, classLevel) -> {};
    private BiConsumer<Player, String> equipmentBroken = (player, itemId) -> {};

    public InventoryActions(
            Path root,
            AstralApi api,
            MasterData masters,
            PlayerSessions sessions,
            PlayerMenus navigation)
            throws IOException {
        this.api = api;
        this.sessions = sessions;
        this.masters = masters;
        this.store = new InventoryStore(api, (owner, account) -> base -> {
            var player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(owner);
            var session = player == null ? null : sessions.get(player);
            var character = session == null ? null : session.character;
            return character != null && account.equals(character.accountId())
                    ? SkillBuffs.slots(player, "INVENTORY_SLOTS", base, Integer.MAX_VALUE) : base;
        });
        this.external = new ExternalInventoryActions(api, sessions, this);
        this.menus =
                new InventoryMenus(
                        root,
                        this::dispatchInventory,
                        (p, slot) -> selectHeldSlot(sessions, p, slot),
                        p -> {
                            var session = sessions.get(p);
                            return session != null && session.guiPackReady;
                        },
                        navigation::navigateMenu, navigation::mainOpened, navigation::equippedPet);
    }

    @FunctionalInterface
    public interface ConfirmedLevelUp {
        void apply(Player player, int level, boolean rebirth, int classLevel);
    }

    public void onLevelUp(ConfirmedLevelUp handler) {
        levelUp = java.util.Objects.requireNonNull(handler);
    }

    @FunctionalInterface
    public interface LocalMutation {
        InventoryStore.View apply(InventoryStore.View current) throws IOException;
    }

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
            message(player, session, "inventory_loading");
            return;
        }
        if (change == null) {
            readLocal(player,
                    view -> render.accept(inventoryData(view, definitions(session), session, session.character)),
                    error -> message(player, session, "inventory_retry"));
            return;
        }
        try {
            UUID operation = UUID.randomUUID();
            var applied = applyLocal(player, session, shown, current -> switch (change) {
                case InventoryMenus.Move move -> InventoryStore.moveLocal(current, move.from(), move.to(), operation);
                case InventoryMenus.ApplyPreset preset -> InventoryStore.applyPresetLocal(current, preset.id(), operation);
            }, heldSlotAfterSave, render);
            if (applied != shown && change instanceof InventoryMenus.Move move) {
                var cue = equipmentMoveCue(move, heldSlotAfterSave != null && player.getHeldSlot() == heldSlotAfterSave.targetSlot());
                if (cue != null) cue.play(player);
            }
        } catch (InventoryStore.InvalidMove denied) {
            GuiSound.DENY.play(player);
            var reason = denied.denial();
            message(player, session, reason.key(), reason.arguments().stream().map(Component::text)
                    .toArray(Component[]::new));
            redraw(player, expected, session, render);
        } catch (IOException unavailable) {
            ServerExceptions.report("InventoryActions#dispatchInventory", unavailable);
            if (!session.inventory.blocked()) message(player, session, "inventory_retry");
            redraw(player, expected, session, render);
        }
    }

    public static GuiSound equipmentMoveCue(InventoryMenus.Move move, boolean mainHandSelected) {
        if (soundEquipmentSlot(move.to()) || mainHandSelected) return GuiSound.EQUIP;
        return soundEquipmentSlot(move.from()) ? GuiSound.UNEQUIP : null;
    }

    private static boolean soundEquipmentSlot(InventoryStore.Slot slot) {
        return slot.gear() || ("HOTBAR".equals(slot.type()) && slot.index() >= 1 && slot.index() <= 10);
    }

    private void redraw(Player player, AbstractInventory expected, Session session,
                        Consumer<InventoryMenus.Data> render) {
        var current = session.inventory.view();
        var character = session.character;
        if (current != null && character != null && player.getOpenInventory() == expected)
            render.accept(inventoryData(current, definitions(session), session, character));
    }

    public void readLocal(Player player, Consumer<InventoryStore.View> success, Consumer<Exception> failure) {
        Session session = sessions.get(player);
        var character = session == null ? null : session.character;
        if (character == null || !character.gameplay() || session.joining || session.reloading || session.transferring) {
            failure.accept(new IOException("所持品を表示できません"));
            return;
        }
        long generation = session.characterGeneration;
        var account = character.accountId();
        var cached = session.inventory.view();
        if (cached != null && character.accountId().equals(cached.accountId())) {
            success.accept(cached);
            return;
        }
        boolean queued = sessions.submit(session, () -> {
            if (!currentInventoryRead(player, session, account, generation)) return;
            try {
                var definitions = masters.snapshot();
                var loaded = store.load(player.getUuid(), character.accountId(), definitions);
                sessions.onTick(player, session, () -> {
                    InventoryStore.View view;
                    try {
                        synchronized (session) {
                            if (!currentInventoryRead(player, session, account, generation)) return;
                            if (session.inventory.view() == null) {
                                boolean writable = api.hasCharacterRuntime(player.getUuid(), character.accountId(),
                                        session.leaseId);
                                session.inventoryDefinitions = definitions;
                                session.inventory.initialize(loaded, writable);
                                view = session.inventory.view();
                                var projected = view.project(session.character);
                                projectInventory(player, session, projected, null);
                                menus.projectBag(player, inventoryData(view, definitions, session, projected));
                            } else view = session.inventory.view();
                        }
                    } catch (IOException | RuntimeException invalid) {
                        ServerExceptions.report("InventoryActions#readLocal", invalid);
                        failure.accept(invalid);
                        return;
                    }
                    success.accept(view);
                });
            } catch (IOException | RuntimeException unavailable) {
                ServerExceptions.report("InventoryActions#readLocal", unavailable);
                sessions.onTick(player, session, () -> {
                    if (currentInventoryRead(player, session, account, generation)) failure.accept(unavailable);
                });
            }
        });
        if (!queued) failure.accept(new IOException("所持品の読み込みを開始できません"));
    }

    private boolean currentInventoryRead(Player player, Session session, UUID account, long generation) {
        var selected = session.character;
        return sessions.isCurrent(player, session) && player.isOnline() && session.characterGeneration == generation
                && !session.joining && !session.reloading && !session.transferring
                && selected != null && selected.gameplay() && account.equals(selected.accountId());
    }

    public InventoryStore.View mutateLocal(Player player, InventoryStore.View expected, LocalMutation action)
            throws IOException {
        Session session = sessions.get(player);
        if (session == null) throw new IOException("所持品を変更できません");
        return applyLocal(player, session, expected, action, null, data -> menus.projectBag(player, data));
    }

    /** 報酬取得は所持品が永続化された時点で受取台帳と画面に反映する。 */
    public void acceptReward(Player player, Session session, UUID account, BooleanSupplier eligible,
                      LocalMutation plan, Runnable applied, Runnable rejected) {
        var completion = new AtomicBoolean();
        Runnable deny = () -> {
            if (completion.compareAndSet(false, true)) sessions.onTick(player, session, rejected);
        };
        UUID operation = UUID.randomUUID();
        boolean submitted = sessions.submit(session, () -> {
            long recovery = session.inventory.recoveryRevision();
            boolean reserved = false;
            try {
                if (!eligible.getAsBoolean() || !canWriteInventory(player, session, account)) {
                    deny.run();
                    return;
                }
                flush(session);
                synchronized (session) {
                    if (!canWriteInventory(player, session, account) || session.pendingPetGrant != null
                            || !session.inventory.reserveQuestReward()) {
                        deny.run();
                        return;
                    }
                    reserved = true;
                }
                if (session.inventory.dirty()) flushLocal(session);
                var baseline = session.inventory.questRewardBaseline();
                var working = plan.apply(baseline);
                if (!eligible.getAsBoolean() || !canWriteInventory(player, session, account)) {
                    deny.run();
                    return;
                }
                session.inventory.saveChallengeLoot(store, definitions(session), working, session.leaseId, operation,
                        confirmed -> {
                            showQuestReward(player, session, confirmed, null, () -> {});
                            if (completion.compareAndSet(false, true)) sessions.onTick(player, session, applied);
                        }, deny);
                session.uncertainInventory = false;
            } catch (IOException | RuntimeException failure) {
                ServerExceptions.report("InventoryActions#acceptReward", failure);
                if (session.inventory.rewardPending(operation)) session.uncertainInventory = true;
                else deny.run();
            } finally {
                if (reserved) session.inventory.releaseQuestReward();
                if (session.inventory.recoveryRevision() != recovery) showRecoveredInventory(session);
            }
        });
        if (!submitted) deny.run();
    }

    private InventoryStore.View applyLocal(Player player, Session session, InventoryStore.View expected,
                                           LocalMutation action, InventoryMenus.HeldSlotAfterSave selected,
                                           Consumer<InventoryMenus.Data> render) throws IOException {
        synchronized (session) {
            var character = session.character;
            if (character == null || !character.gameplay() || session.joining || session.transferring
                    || session.reloading || !sessions.isCurrent(player, session)
                    || !player.isOnline() || session.inventory.blocked() || session.inventoryOperationPending()
                    || !api.hasCharacterRuntime(player.getUuid(), character.accountId(), session.leaseId))
                throw new IOException("所持品を変更できません");
            var current = session.inventory.view();
            if (current == null || current != expected || !character.accountId().equals(current.accountId()))
                throw new IOException("所持品の表示が更新されました");
            var changed = action.apply(current);
            var projected = changed == current ? character : changed.project(character);
            session.inventory.replace(current, changed);
            if (selected != null || !character.hotbar().equals(projected.hotbar())
                    || !character.equipment().equals(projected.equipment())
                    || !character.health().equals(projected.health()))
                projectInventory(player, session, projected, selected);
            else session.character = projected;
            render.accept(inventoryData(changed, definitions(session), session, projected));
            return changed;
        }
    }

    public static boolean selectHeldSlot(PlayerSessions sessions, Player player, byte slot) {
        Session session = sessions.get(player);
        if (session == null || session.joining || session.reloading || session.transferring || !player.isOnline())
            return false;
        CharacterState character = session.character;
        if (character == null || !character.gameplay()) return false;
        if (player.getHeldSlot() != slot) {
            player.setHeldItemSlot(slot);
            character.health().apply(player, false);
        }
        return true;
    }

    public static boolean projectInventory(
            Player player,
            Session session,
            CharacterState updated,
            InventoryMenus.HeldSlotAfterSave heldSlotAfterSave) {
        CharacterState current = session.character;
        if (current == null || !updated.accountId().equals(current.accountId())) return false;
        // 移動先の主手を先に選び、その枠の最大HPで現在HPの上限を決める。
        if (heldSlotAfterSave != null && !session.joining && !session.transferring)
            heldSlotAfterSave.apply(player);
        updated.apply(player, false);
        session.character = updated;
        return true;
    }

    public void saveAdministrativeExperience(Player player, Session session, UUID lease, UUID operation,
                                      AdministrativeProgress.Plan plan, java.util.function.BooleanSupplier current,
                                      Runnable applied) throws IOException {
        if (!session.inventory.reserveQuestReward()) throw new RewardUnavailable("reward_pending");
        try {
            var snapshot = plan.snapshot();
            var progress = new QuestRewardProgress(snapshot, plan.level(), plan.experience(),
                    snapshot.get("classLevel").getAsInt(), snapshot.get("classExperience").getAsLong(),
                    plan.wasRebirth() && !plan.rebirthCompleted(), plan.expPoints(), plan.rebirthCompleted());
            var masters = definitions(session);
            var baseline = session.inventory.questRewardBaseline();
            int beforeFree = InventoryItemGrant.freeBagSlots(baseline);
            var working = InventoryQuestRewards.planAdministrativeExperience(baseline, progress, operation)
                    .withProgress(progress, masters.characterClass(snapshot.get("classId").getAsString()));
            if (!current.getAsBoolean()) throw new RewardUnavailable("read_only");
            session.inventory.saveProgressReward(store, masters, working, lease, operation, snapshot, confirmed -> {
                session.uncertainInventory = false;
                showQuestReward(player, session, confirmed, progress, () -> {
                    notifyLowBagSpace(player, session, beforeFree, InventoryItemGrant.freeBagSlots(confirmed));
                    applied.run();
                });
            });
        } catch (IOException failure) {
            if (session.inventory.rewardPending(operation)) session.uncertainInventory = true;
            throw failure;
        } finally {
            session.inventory.releaseQuestReward();
        }
    }

    public void saveQuestReward(Player player, UUID operation, JsonObject questState, QuestCatalog.Quest quest,
                         long experience, Runnable refreshTracking) throws IOException {
        Session session = sessions.get(player);
        var account = UUID.fromString(questState.get("accountId").getAsString());
        if (session == null) throw new RewardUnavailable("read_only");
        if (session.inventory.needsInventoryRefresh() && canWriteInventory(player, session, account)) saveOne(session);
        synchronized (session) {
            if (!canWriteInventory(player, session, account)) throw new RewardUnavailable("read_only");
            if (session.pendingPetGrant != null) throw new RewardUnavailable("reward_pending");
            if (!session.inventory.reserveQuestReward())
                throw new RewardUnavailable(session.inventory.questRewardPending() ? "reward_confirming" : "reward_pending");
        }
        try {
            flush(session);
            if (!canWriteInventory(player, session, account)) throw new RewardUnavailable("read_only");
            var baseline = session.inventory.questRewardBaseline();
            int beforeFree = InventoryItemGrant.freeBagSlots(baseline);
            QuestRewardProgress progress = null;
            JsonObject clazz = null;
            if (experience > 0) {
                var savedAccount = api.inventoryAccount(player.getUuid(), account);
                clazz = definitions(session).characterClass(savedAccount.get("classId").getAsString());
                progress = QuestRewardProgress.plan(account, savedAccount, clazz, experience);
            }
            var reward = InventoryQuestRewards.plan(baseline, quest, progress, operation);
            if (progress != null) reward = reward.withProgress(progress, clazz);
            QuestRewardProgress calculated = progress;
            long recovery = session.inventory.recoveryRevision();
            try {
                session.inventory.saveQuestReward(store, definitions(session), reward, session.leaseId, operation,
                        questState, progress == null ? null : progress.snapshot(), confirmed ->
                                showQuestReward(player, session, confirmed, calculated, () -> {
                                    notifyLowBagSpace(player, session, beforeFree, InventoryItemGrant.freeBagSlots(confirmed));
                                    refreshTracking.run();
                                }));
                session.uncertainInventory = false;
            } finally {
                if (session.inventory.recoveryRevision() != recovery) showRecoveredInventory(session);
            }
        } catch (IOException failure) {
            if (session.inventory.questRewardPending()) {
                session.uncertainInventory = true;
                throw new RewardUnavailable("reward_confirming");
            }
            throw failure;
        } finally {
            session.inventory.releaseQuestReward();
        }
    }

    /** 接続の直列キュー上で、冒険記録とキャラクター進行を一つの保存に渡す。 */
    public void saveAdventureReward(Player player, Session session, UUID account, UUID operation, JsonObject adventure,
                             String category, long experience, DropReservations.Reservation reservation, long gold,
                             Consumer<List<Reward>> presented) throws IOException {
        if (!canWriteInventory(player, session, account)) throw new RewardUnavailable("read_only");
        // 応答不明の保存があれば、同じ操作IDと内容を先に確定させる。
        flush(session);
        if (!canWriteInventory(player, session, account)) throw new RewardUnavailable("read_only");
        var receipt = api.findInventorySnapshot(account, operation);
        if (receipt != null) {
            AstralApi.confirmAdventureSnapshot(receipt, adventure, null);
            return;
        }
        synchronized (session) {
            if (!canWriteInventory(player, session, account)) throw new RewardUnavailable("read_only");
            if (session.pendingPetGrant != null || !session.inventory.reserveQuestReward())
                throw new RewardUnavailable("reward_pending");
        }
        long recovery = session.inventory.recoveryRevision();
        try {
            flush(session);
            var baseline = session.inventory.questRewardBaseline();
            int beforeFree = InventoryItemGrant.freeBagSlots(baseline);
            var progress = adventureProgress(player, session, account, experience);
            var loot = InventoryQuestRewards.planDefeat(baseline, progress, operation, gold, reservation.drops());
            var working = loot.view();
            if (progress != null) {
                var clazz = definitions(session).characterClass(progress.snapshot().get("classId").getAsString());
                working = working.withProgress(progress, clazz);
            }
            if (!canWriteInventory(player, session, account)) throw new RewardUnavailable("read_only");
            session.inventory.saveAdventureReward(store, definitions(session), working, session.leaseId, operation,
                    adventure, progress == null ? null : progress.snapshot(), confirmed -> {
                        reservation.release().run();
                        showQuestReward(player, session, confirmed, progress, () -> {
                            if (loot.bagFull() && !reservation.bagFull()) notifyDiscardedDrop(player, session);
                            else if (!loot.bagFull() && !reservation.bagFull())
                                notifyLowBagSpace(player, session, beforeFree, InventoryItemGrant.freeBagSlots(confirmed));
                            announceDrops(player, definitions(session), category, loot.received());
                            presented.accept(loot.received());
                        });
                    }, reservation.release());
            session.uncertainInventory = false;
        } catch (IOException failure) {
            if (session.inventory.questRewardPending()) session.uncertainInventory = true;
            throw failure;
        } finally {
            session.inventory.releaseQuestReward();
            if (session.inventory.recoveryRevision() != recovery) showRecoveredInventory(session);
        }
    }

    /** 接続の直列キュー上で、採集のアイテム・ゴールド・経験値・ツール耐久消費を一つの保存に渡す。 */
    public void saveGatheringReward(Player player, Session session, UUID account, UUID operation,
                                    long experience, DropReservations.Reservation reservation, long gold,
                                    UUID capturedTool, boolean wearTool, Consumer<List<Reward>> presented) throws IOException {
        if (!canWriteInventory(player, session, account)) throw new RewardUnavailable("read_only");
        flush(session);
        if (!canWriteInventory(player, session, account)) throw new RewardUnavailable("read_only");
        var receipt = api.findInventorySnapshot(account, operation);
        if (receipt != null) {
            reservation.release().run();
            return;
        }
        synchronized (session) {
            if (!canWriteInventory(player, session, account)) throw new RewardUnavailable("read_only");
            if (session.pendingPetGrant != null || !session.inventory.reserveQuestReward())
                throw new RewardUnavailable("reward_pending");
        }
        long recovery = session.inventory.recoveryRevision();
        try {
            flush(session);
            var baseline = session.inventory.questRewardBaseline();
            int beforeFree = InventoryItemGrant.freeBagSlots(baseline);
            var progress = adventureProgress(player, session, account, experience);
            var loot = InventoryQuestRewards.planGatheringDrops(
                    baseline, progress, operation, gold, reservation.drops(), capturedTool, wearTool);
            var working = loot.view();
            var brokenTool = wearTool
                    ? EquipmentDurability.detectBreak(baseline, working, capturedTool, definitions(session)::item)
                    : null;
            if (progress != null) {
                var clazz = definitions(session).characterClass(progress.snapshot().get("classId").getAsString());
                working = working.withProgress(progress, clazz);
            }
            if (progress == null && working.equals(baseline)) {
                reservation.release().run();
                sessions.onTick(player, session, () -> presented.accept(List.of()));
                return;
            }
            if (!canWriteInventory(player, session, account)) throw new RewardUnavailable("read_only");
            Consumer<InventoryStore.View> onConfirmed = confirmed -> {
                reservation.release().run();
                showQuestReward(player, session, confirmed, progress, () -> {
                    if (brokenTool != null) {
                        EquipmentDurability.notifyWearEvents(
                                player, session.language, api.messages(), List.of(brokenTool), equipmentBroken);
                    }
                    if (loot.bagFull() && !reservation.bagFull()) notifyDiscardedDrop(player, session);
                    else if (!loot.bagFull() && !reservation.bagFull())
                        notifyLowBagSpace(player, session, beforeFree, InventoryItemGrant.freeBagSlots(confirmed));
                    announceDrops(player, definitions(session), "GATHERING", loot.received());
                    presented.accept(loot.received());
                });
            };
            if (progress != null) {
                session.inventory.saveProgressReward(store, definitions(session), working, session.leaseId, operation,
                        progress.snapshot(), onConfirmed, reservation.release());
            } else {
                session.inventory.saveChallengeLoot(store, definitions(session), working, session.leaseId, operation,
                        onConfirmed, reservation.release());
            }
            session.uncertainInventory = false;
        } catch (IOException failure) {
            if (session.inventory.questRewardPending()) session.uncertainInventory = true;
            throw failure;
        } finally {
            session.inventory.releaseQuestReward();
            if (session.inventory.recoveryRevision() != recovery) showRecoveredInventory(session);
        }
    }

    public void saveMorgrasScripture(Player player, Session session, UUID account, UUID operation) throws IOException {
        saveScripture(player, session, account, operation, NexusScriptureGrant.Origin.MORGRAS,
                () -> message(player, session, "challenge_morgras_scripture_received"));
    }

    public void saveScripture(Player player, Session session, UUID account, UUID operation, NexusScriptureGrant.Origin origin,
                       Runnable received) throws IOException {
        saveScripture(player, session, account, operation, origin.id(), received);
    }

    public void saveScripture(Player player, Session session, UUID account, UUID operation, String origin,
                       Runnable received) throws IOException {
        if (!canWriteInventory(player, session, account)) throw new RewardUnavailable("read_only");
        flush(session);
        if (!canWriteInventory(player, session, account)) throw new RewardUnavailable("read_only");
        var receipt = api.findInventorySnapshot(account, operation);
        if (receipt != null) {
            NexusScriptureGrant.confirmReceipt(receipt, account, operation);
            return;
        }
        synchronized (session) {
            if (!canWriteInventory(player, session, account)) throw new RewardUnavailable("read_only");
            if (session.pendingPetGrant != null || !session.inventory.reserveQuestReward())
                throw new RewardUnavailable("reward_pending");
        }
        long recovery = session.inventory.recoveryRevision();
        try {
            flush(session);
            var baseline = session.inventory.questRewardBaseline();
            int beforeFree = InventoryItemGrant.freeBagSlots(baseline);
            var working = NexusScriptureGrant.plan(baseline, operation, origin);
            if (!canWriteInventory(player, session, account)) throw new RewardUnavailable("read_only");
            session.inventory.saveChallengeLoot(store, definitions(session), working, session.leaseId, operation,
                    confirmed -> showQuestReward(player, session, confirmed, null, () -> {
                        if (sessions.isCurrent(player, session) && session.character != null
                                && account.equals(session.character.accountId())) {
                            notifyLowBagSpace(player, session, beforeFree, InventoryItemGrant.freeBagSlots(confirmed));
                            received.run();
                        }
                    }), () -> {});
            session.uncertainInventory = false;
        } catch (IOException failure) {
            if (session.inventory.rewardPending(operation) || session.inventory.questRewardPending())
                session.uncertainInventory = true;
            throw failure;
        } finally {
            session.inventory.releaseQuestReward();
            if (session.inventory.recoveryRevision() != recovery) showRecoveredInventory(session);
        }
    }

    public void saveMailClaim(Player player, Session session, MailMenus.Context context, UUID operation,
                       MailService.Entry mail, Consumer<Boolean> applied, Runnable rejected) throws IOException {
        UUID account = context.accountId();
        if (!context.current().getAsBoolean() || !canWriteInventory(player, session, account))
            throw new RewardUnavailable("read_only");
        var rewards = mail.claimRewards().orElseThrow(() -> new RewardUnavailable("claim_unsupported"));
        var masters = definitions(session);
        var grants = mail.receiveOnRead()
                ? rewards.stream().filter(reward -> reward.amount() > 0).toList()
                : List.<MailService.ClaimReward>of();
        var existingEquipment = new HashSet<UUID>();
        var existingIndividuals = new HashSet<UUID>();
        for (var reward : grants) {
            var item = masters.item(reward.itemId());
            if (reward.instanceId() != null) {
                boolean equipment = "equipment".equalsIgnoreCase(reward.category());
                if (reward.amount() != 1 || !equipment && !petReward(reward.category())
                        || item == null || !(item.get("category") instanceof JsonPrimitive kind) || !kind.isString()
                        || !reward.category().equalsIgnoreCase(kind.getAsString())
                        || !existingIndividuals.add(reward.instanceId()))
                    throw new RewardUnavailable("claim_unsupported");
                if (equipment) existingEquipment.add(reward.instanceId());
                continue;
            }
            if (petReward(reward.category())) throw new RewardUnavailable("claim_unsupported");
            // 標準通貨はマスター外にも存在し、受取時は InventoryRewardGrant が正規IDに解決する。
            if (item == null && "currency".equalsIgnoreCase(reward.category())
                    && AdminItemCatalog.isBuiltInCurrency(reward.itemId())) continue;
            if (item == null || !(item.get("category") instanceof JsonPrimitive category) || !category.isString()
                    || category.getAsString().isBlank() || petReward(category.getAsString()))
                throw new RewardUnavailable("claim_unsupported");
        }
        if (session.inventory.needsInventoryRefresh()) saveOne(session);
        synchronized (session) {
            if (!context.current().getAsBoolean() || !canWriteInventory(player, session, account))
                throw new RewardUnavailable("read_only");
            if (session.pendingPetGrant != null || !session.inventory.reserveQuestReward())
                throw new RewardUnavailable("reward_pending");
        }
        long recovery = session.inventory.recoveryRevision();
        try {
            flush(session);
            var working = session.inventory.questRewardBaseline();
            int beforeFree = InventoryItemGrant.freeBagSlots(working);
            if (!account.equals(working.accountId())) throw new RewardUnavailable("read_only");
            for (var reward : grants) {
                var placement = reward.instanceId() != null
                        ? store.stageExistingMailIndividual(working, reward.itemId(), reward.instanceId(),
                                reward.category().toLowerCase(java.util.Locale.ROOT))
                        : InventoryRewardGrant.addWithinUnlockedBag(working, reward.itemId(), reward.amount());
                if (placement.amount() < reward.amount()) throw new RewardUnavailable("reward_no_space");
                working = placement.view();
            }
            if (!context.current().getAsBoolean() || !canWriteInventory(player, session, account))
                throw new RewardUnavailable("read_only");
            var section = new JsonObject();
            section.addProperty("accountId", account.toString());
            section.addProperty("clientRevision", UUID.randomUUID().toString());
            section.addProperty("mailId", mail.id());
            section.addProperty("currencyAlreadyClaimed", mail.currencyClaimed());
            session.inventory.saveMailClaim(store, masters, working, session.leaseId, operation, section, existingEquipment, confirmed -> {
                if (!grants.isEmpty()) showQuestReward(player, session, confirmed, null,
                        () -> notifyLowBagSpace(player, session, beforeFree, InventoryItemGrant.freeBagSlots(confirmed)));
                applied.accept(!grants.isEmpty());
            }, rejected);
            session.uncertainInventory = false;
        } catch (IOException failure) {
            if (session.inventory.rewardPending(operation)) session.uncertainInventory = true;
            throw failure;
        } finally {
            session.inventory.releaseQuestReward();
            if (session.inventory.recoveryRevision() != recovery) showRecoveredInventory(session);
        }
    }

    public void saveLoginBonus(Player player, Session session, UUID account, UUID operation,
                        LocalDate date, Clock clock, BooleanSupplier current, java.util.function.IntConsumer applied,
                        Runnable rejected) throws IOException {
        if (!current.getAsBoolean() || !canWriteInventory(player, session, account))
            throw new RewardUnavailable("read_only");
        if (session.inventory.needsInventoryRefresh()) saveOne(session);
        synchronized (session) {
            if (!current.getAsBoolean() || !canWriteInventory(player, session, account))
                throw new RewardUnavailable("read_only");
            if (session.pendingPetGrant != null || !session.inventory.reserveQuestReward())
                throw new RewardUnavailable("reward_pending");
        }
        long recovery = session.inventory.recoveryRevision();
        try {
            flush(session);
            var baseline = session.inventory.questRewardBaseline();
            int beforeFree = InventoryItemGrant.freeBagSlots(baseline);
            if (!account.equals(baseline.accountId()) || !current.getAsBoolean()
                    || !canWriteInventory(player, session, account))
                throw new RewardUnavailable("read_only");
            if (!date.equals(LoginBonusRewards.today(clock))) throw new RewardUnavailable("login_date_changed");
            var prepared = LoginBonusRewards.prepareWithDestination(baseline, date, session.character.level());
            if (prepared == null) throw new RewardUnavailable("reward_no_space");
            if (!date.equals(LoginBonusRewards.today(clock))) throw new RewardUnavailable("login_date_changed");
            if (!current.getAsBoolean() || !canWriteInventory(player, session, account))
                throw new RewardUnavailable("read_only");
            // 日付は account 内で一意。同じ送信の再確認は operation (snapshotId) で行う。
            session.inventory.saveLoginBonus(store, definitions(session), prepared.view(), session.leaseId, operation,
                    date, date.toEpochDay(), confirmed -> {
                        showQuestReward(player, session, confirmed, null,
                                () -> notifyLowBagSpace(player, session, beforeFree, InventoryItemGrant.freeBagSlots(confirmed)));
                        applied.accept(prepared.storedFreya());
                    }, rejected);
            session.uncertainInventory = false;
        } catch (IOException failure) {
            if (session.inventory.rewardPending(operation)) session.uncertainInventory = true;
            throw failure;
        } finally {
            session.inventory.releaseQuestReward();
            if (session.inventory.recoveryRevision() != recovery) showRecoveredInventory(session);
        }
    }

    private static boolean petReward(String category) {
        return "pet".equalsIgnoreCase(category) || "pet_egg".equalsIgnoreCase(category);
    }

    private record DropStyle(boolean javaPack, boolean bedrock, boolean ranges) {
        static DropStyle of(Player viewer, Session session) {
            boolean bedrock = BedrockInventoryBridge.isBedrock(viewer);
            return new DropStyle(!bedrock && session.guiPackReady, bedrock,
                    PlayerSettings.enabled(viewer, RANDOM_STATUS_RANGE_DISPLAY));
        }
    }

    /** 報酬確定後の tick で本人へ即時に通知し、他の閲覧者の分だけを順に配る。 */
    public void announceDrops(Player recipient, MasterData.Snapshot masters, String category, List<Reward> drops) {
        Session owner = sessions.get(recipient);
        for (var drop : drops) {
            boolean rare = drop.rare(category);
            if (rare) {
                recipient.playSound(Sound.sound(SoundEvent.BLOCK_RESPAWN_ANCHOR_CHARGE, Sound.Source.PLAYER, 1.4f, .55f));
                recipient.playSound(Sound.sound(SoundEvent.UI_TOAST_CHALLENGE_COMPLETE, Sound.Source.PLAYER, 1.2f, .75f));
                recipient.scheduler().scheduleTask(() -> recipient.playSound(Sound.sound(SoundEvent.BLOCK_AMETHYST_BLOCK_RESONATE, Sound.Source.PLAYER, 1f, 1.35f)), TaskSchedule.tick(2), TaskSchedule.stop());
            }
            var master = masters.item(drop.itemId());
            String label = master != null && master.has("name") ? master.get("name").getAsString() : drop.itemId();
            var names = new HashMap<DropStyle, Component>();
            Function<DropStyle, Component> render = style -> {
                var item = ItemAppearance.displayStack(master, drop.itemId(), label,
                        drop.amount(), false, style.javaPack(), style.bedrock(), null, masters::item, masters::characterClass);
                if (style.ranges()) item = ItemTooltip.showRandomRanges(item);
                return item.get(DataComponents.CUSTOM_NAME, Component.text(drop.itemId()))
                        .hoverEvent(item.asHoverEvent());
            };
            var quantity = Component.text(drop.amount());
            var rate = rare ? Component.text(BigDecimal.valueOf(drop.rate()).stripTrailingZeros().toPlainString()) : null;
            if (owner != null && PlayerSettings.enabled(recipient, DROP_LOG_DISPLAY)) {
                var name = names.computeIfAbsent(DropStyle.of(recipient, owner), render);
                if (rare) message(recipient, owner, "P_5728", name, quantity, rate);
                else message(recipient, owner, "P_5732", name, quantity);
            }
            if (!rare) continue;
            var username = Component.text(recipient.getUsername());
            boolean idle = dropNotices.isEmpty();
            sessions.forEach((viewer, session) -> {
                if (viewer == recipient || !PlayerSettings.enabled(viewer, DROP_LOG_DISPLAY)) return;
                dropNotices.addLast(() -> {
                    if (!viewer.isOnline() || !sessions.isCurrent(viewer, session) || session.transferring
                            || !PlayerSettings.enabled(viewer, DROP_LOG_DISPLAY)) return;
                    var name = names.computeIfAbsent(DropStyle.of(viewer, session), render);
                    message(viewer, session, "P_5733", username, name, quantity, rate);
                    viewer.playSound(Sound.sound(SoundEvent.BLOCK_GRAVEL_PLACE, Sound.Source.PLAYER, .8f, .75f));
                });
            });
            if (idle && !dropNotices.isEmpty()) MinecraftServer.getSchedulerManager().scheduleNextTick(this::sendDropNotices);
        }
    }

    private void sendDropNotices() {
        // 通常は8人ずつ。連続ドロップでも待ち行列が伸び続けないよう、滞留時は残りの1秒分を目安に増やす。
        int count = Math.max(8, Math.ceilDiv(dropNotices.size(), 20));
        while (count-- > 0 && !dropNotices.isEmpty()) {
            try {
                dropNotices.getFirst().run();
            } catch (RuntimeException failure) {
                ServerExceptions.report("InventoryActions#sendDropNotices", failure);
            } finally {
                dropNotices.removeFirst();
            }
        }
        if (!dropNotices.isEmpty()) MinecraftServer.getSchedulerManager().scheduleNextTick(this::sendDropNotices);
    }

    /** 空き枠が減少して残り {@link #LOW_BAG_SPACE_THRESHOLD} 枠以下になった（3 枠以下で新枠を埋めた場合も含む）かを判定する。 */
    public static boolean crossedLowBagSpace(int beforeFree, int afterFree) {
        return afterFree >= 0 && afterFree < beforeFree && afterFree <= LOW_BAG_SPACE_THRESHOLD;
    }

    public void notifyLowBagSpace(Player player, Session session, int beforeFree, int afterFree) {
        if (!crossedLowBagSpace(beforeFree, afterFree)) return;
        if (player == null || !player.isOnline() || session == null || !sessions.isCurrent(player, session)
                || session.joining || session.transferring || session.reloading) return;
        message(player, session, "P_5244", Component.text(afterFree));
        GuiSound.DENY.play(player);
    }

    public void notifyLowBagSpace(Player player, Session session, InventoryStore.View before, InventoryStore.View after) {
        if (before == null || after == null || before == after) return;
        if (session == null || session.character == null || !after.accountId().equals(session.character.accountId())) return;
        notifyLowBagSpace(player, session, InventoryItemGrant.freeBagSlots(before), InventoryItemGrant.freeBagSlots(after));
    }

    public void notifyDiscardedDrop(Player player, Session session) {
        message(player, session, "mob_drops_discarded");
        GuiSound.DENY.play(player);
    }

    private QuestRewardProgress adventureProgress(Player player, Session session, UUID account, long experience)
            throws IOException {
        if (experience == 0) return null;
        var saved = api.inventoryAccount(player.getUuid(), account);
        var clazz = definitions(session).characterClass(saved.get("classId").getAsString());
        return QuestRewardProgress.plan(account, saved, clazz, experience);
    }

    public boolean canWriteInventory(Player player, Session session, UUID account) {
        var character = session.character;
        return sessions.isCurrent(player, session) && player.isOnline() && !session.joining
                && !session.transferring && !session.reloading && !session.economyBusy && session.externalInventory == null
                && character != null && character.gameplay()
                && account.equals(character.accountId())
                && api.hasCharacterRuntime(player.getUuid(), account, session.leaseId);
    }

    private void showQuestReward(Player player, Session session, InventoryStore.View confirmed,
                                 QuestRewardProgress progress, Runnable refreshTracking) {
        sessions.onTick(player, session, () -> {
            synchronized (session) {
                var character = session.character;
                var current = session.inventory.view();
                if (character == null || current == null || session.transferring
                        || !character.accountId().equals(confirmed.accountId())) return;
                try {
                    var updated = current.project(character, progress);
                    if (projectInventory(player, session, updated, null)) {
                        if (progress != null && !session.joining && !session.reloading) {
                            int level = updated.level() > character.level() ? updated.level() : 0;
                            int classLevel = updated.classLevel() > character.classLevel() ? updated.classLevel() : 0;
                            if (level > 0 || classLevel > 0)
                                levelUp.apply(player, level, character.rebirth(), classLevel);
                        }
                        menus.projectBag(player, inventoryData(current, definitions(session), session, updated));
                    }
                } catch (IOException | RuntimeException invalid) {
                    ServerExceptions.report("InventoryActions#showQuestReward", invalid);
                    menus.invalidate(player);
                    message(player, session, "inventory_retry");
                }
            }
            refreshTracking.run();
        });
    }

    @FunctionalInterface
    public interface SkillMutation {
        AstralApi.SkillWrite apply(InventoryStore.View current) throws IOException;
    }

    public CompletableFuture<SkillLoadout> stageSkill(Player player, Session session, UUID account, UUID lease,
            UUID operation, SkillMutation mutation) throws IOException {
        synchronized (session) {
            requireSkillActor(player, session, account, lease);
        }
        if (session.inventory.dirty() && !session.inventory.skillPending() && !session.inventory.questRewardPending())
            saveOne(session);
        synchronized (session) {
            requireSkillActor(player, session, account, lease);
            var before = session.inventory.view();
            if (before == null || !account.equals(before.accountId()) || session.inventory.blocked()
                    || session.inventory.dirty())
                throw new IOException("習得操作が可能な所持品の状態を確認できません");
            return session.inventory.stageSkill(before, mutation.apply(before), operation);
        }
    }

    private void requireSkillActor(Player player, Session session, UUID account, UUID lease) throws IOException {
        if (session.inventoryOperationPending() || !canWriteInventory(player, session, account)
                || !java.util.Objects.equals(session.leaseId, lease)) {
            throw new IOException("習得操作が可能な所持品の状態を確認できません");
        }
    }

    public void saveStagedSkill(Session session) throws IOException {
        saveOne(session);
    }

    public void flush(Session session) throws IOException {
        session.flushSettings(api);
        flushCharacter(session);
    }

    public void flushCharacter(Session session) throws IOException {
        if (session.economyBusy) throw new IOException("決済の確定結果を確認中です");
        external.reconcile(session);
        flushLocal(session);
        var petGrant = session.pendingPetGrant;
        if (petGrant != null) {
            petGrant.resumeAfterSave();
            flushLocal(session);
        }
    }

    public void flushLocal(Session session) throws IOException {
        while (session.inventory.dirty()) saveOne(session);
    }

    public InventoryStore.View preparePetGrantBag(Player player, Session session, UUID account) throws IOException {
        synchronized (session) {
            var current = session.inventory.view();
            if (!canWriteInventory(player, session, account) || current == null || !account.equals(current.accountId()))
                throw new IOException("ペットの付与先を確認できません");
            var prepared = InventoryItemGrant.ensureBag(current);
            if (prepared != current) session.inventory.replace(current, prepared);
        }
        flushLocal(session);
        return session.inventory.view();
    }

    public void reloadPetGrantBag(Player player, Session session, UUID account) throws IOException {
        InventoryStore.View loaded;
        try {
            loaded = store.load(player.getUuid(), account, definitions(session));
        } catch (AstralApi.SnapshotConflict changed) {
            // 選択外になったキャラクターには、次に選択されたときに確定済みの BAG を読み込む。
            if (session.reloading || session.transferring || !sessions.isCurrent(player, session)) return;
            throw changed;
        }
        synchronized (session) {
            var character = session.character;
            if (character == null || !account.equals(character.accountId())) return;
            if (session.inventory.dirty()) throw new IOException("先行する所持品保存を確認できません");
            try {
                boolean writable = api.hasCharacterRuntime(player.getUuid(), account, session.leaseId);
                session.inventory.initialize(loaded, writable);
            } catch (IllegalArgumentException invalid) {
                throw new IOException("ペット付与後の所持品を取り込めません", invalid);
            }
            session.uncertainInventory = false;
        }
        if (!session.transferring) showRecoveredInventory(session);
    }

    public void saveOne(Session session) throws IOException {
        long recovery = session.inventory.recoveryRevision();
        boolean rewardPending = session.inventory.questRewardPending();
        boolean skillPending = session.inventory.skillPending();
        try {
            var character = session.character;
            if (session.inventory.dirty() && character != null
                    && !api.hasCharacterRuntime(character.playerId(), character.accountId(), session.leaseId))
                session.updateLease(api, character);
            session.inventory.saveOne(store, session.leaseId, definitions(session));
            session.uncertainInventory = false;
        } catch (IOException failure) {
            session.uncertainInventory = rewardPending ? session.inventory.dirty()
                    : !skillPending || session.inventory.skillPending() || session.inventory.blocked();
            throw failure;
        } catch (RuntimeException invalid) {
            session.uncertainInventory = true;
            throw new IOException("所持品の保存結果を確認できません", invalid);
        } finally {
            if (session.inventory.recoveryRevision() != recovery) showRecoveredInventory(session);
        }
    }

    public void showRecoveredInventory(Session session) {
        sessions.forEach((player, connected) -> {
            if (connected == session) refreshPersistedInventory(player, session);
        });
    }

    /** 保存が確定した所持品を、引き続き同じキャラクターを選択している画面に反映する。 */
    public void refreshPersistedInventory(Player player, Session session) {
        var saved = session.inventory.view();
        sessions.onTick(player, session, () -> {
            synchronized (session) {
                var character = session.character;
                if (saved == null || saved != session.inventory.view() || character == null
                        || !saved.accountId().equals(character.accountId())) return;
                try {
                    var updated = saved.project(character);
                    if (projectInventory(player, session, updated, null))
                        menus.projectBag(player, inventoryData(saved, definitions(session), session, updated));
                } catch (IOException | RuntimeException invalid) {
                    ServerExceptions.report("InventoryActions#refreshPersistedInventory", invalid);
                    menus.invalidate(player);
                    message(player, session, "inventory_retry");
                }
            }
        });
    }

    public void requestSave(Player player) {
        requestSave(player, false);
    }

    private void requestSave(Player player, boolean periodic) {
        Session session = sessions.get(player);
        if (session == null) return;
        synchronized (session) {
            if (session.joining || session.transferring || session.economyBusy) return;
            if (session.externalInventory != null) {
                if (!session.reloading) external.retry(session);
                return;
            }
            if (session.pendingPetGrant != null) {
                if (!session.reloading) session.pendingPetGrant.enqueue();
                return;
            }
            if (!session.inventory.queueSave()) return;
            if (sessions.submit(session, () -> {
                try {
                    boolean notify = periodic && PlayerSettings.enabled(player, AUTO_SAVE_MESSAGE);
                    long start = System.nanoTime();
                    if (notify) sessions.onTick(player, session, () -> message(player, session, "P_5280"));
                    saveOne(session);
                    if (notify) {
                        long elapsed = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                        sessions.onTick(player, session, () -> message(player, session, "P_5281", Component.text(elapsed)));
                    }
                } catch (IOException unavailable) {
                    if (session.inventory.noteSaveFailure()) {
                        String key = session.inventory.blocked() && !session.inventory.skillPending()
                                ? "inventory_save_conflict" : "inventory_save_pending";
                        sessions.onTick(player, session, () -> message(player, session, key));
                        ServerExceptions.report("InventoryActions#requestSave", unavailable);
                    }
                } finally {
                    session.inventory.clearSaveQueue();
                }
            })) return;
            session.inventory.clearSaveQueue();
        }
    }

    private void maintainSettings(Player player, Session session) {
        if (session.transferring || session.joining || session.reloading) return;
        if (session.settings != null) {
            if (session.settingsSaveDue()) sessions.scheduleSettingsSave(session, api, () -> {});
            return;
        }
        if (!session.settingsMaintenance.compareAndSet(false, true)) return;
        boolean queued = sessions.submit(session, () -> {
            try {
                if (session.settings == null) {
                    PlayerSettingActions.loadSettings(player, session, api, sessions);
                    sessions.onTick(player, session, () -> {
                        if (session.character != null) PlayerSettingActions.projectSettings(player, session.settings);
                    });
                }
            } catch (IOException unavailable) {
                // 次の周期または退出時に同じ保存要求を照合する。
                ServerExceptions.report("InventoryActions#maintainSettings", unavailable);
            } finally {
                session.settingsMaintenance.set(false);
            }
        });
        if (!queued) session.settingsMaintenance.set(false);
    }

    public void onEquipmentBroken(BiConsumer<Player, String> listener) {
        this.equipmentBroken = listener == null ? (player, itemId) -> {} : listener;
    }

    /** 攻撃命中時に主手武器・装備中アクセサリの耐久値を確率消費し、表示とステータスを即時更新する。 */
    public void wearOnAttackHit(Player player) {
        applyCombatWear(player, (view, heldSlot, itemMaster) ->
                EquipmentDurability.consumeOnAttackHit(view, heldSlot, itemMaster, ThreadLocalRandom.current()::nextDouble));
    }

    /** 被弾時に装備中の防具4部位・アクセサリの耐久値を確率消費し、表示とステータスを即時更新する。 */
    public void wearOnDamageTaken(Player player) {
        applyCombatWear(player, (view, heldSlot, itemMaster) ->
                EquipmentDurability.consumeOnDamageTaken(view, itemMaster, ThreadLocalRandom.current()::nextDouble));
    }

    @FunctionalInterface
    private interface CombatWear {
        EquipmentDurability.WearResult apply(InventoryStore.View view, int heldSlot,
                                             Function<String, JsonObject> itemMaster) throws IOException;
    }

    private void applyCombatWear(Player player, CombatWear wearFn) {
        Session session = sessions.gameplay(player);
        if (session == null) return;
        sessions.onTick(player, session, () -> {
            EquipmentDurability.WearResult result;
            String language;
            synchronized (session) {
                var character = session.character;
                if (character == null || !character.gameplay() || session.joining || session.transferring
                        || session.reloading || !sessions.isCurrent(player, session) || !player.isOnline()
                        || session.inventory.blocked() || session.inventoryOperationPending()
                        || !api.hasCharacterRuntime(player.getUuid(), character.accountId(), session.leaseId))
                    return;
                var current = session.inventory.view();
                if (current == null || !character.accountId().equals(current.accountId())) return;
                var defs = definitions(session);
                try {
                    result = wearFn.apply(current, player.getHeldSlot(), defs::item);
                    if (!result.changed()) return;
                    var projected = result.view().project(character);
                    session.inventory.replace(current, result.view());
                    projectInventory(player, session, projected, null);
                    menus.projectBag(player, inventoryData(result.view(), defs, session, projected));
                    language = session.language;
                } catch (IOException | RuntimeException failure) {
                    ServerExceptions.report("InventoryActions#applyCombatWear", failure);
                    return;
                }
            }
            EquipmentDurability.notifyWearEvents(player, language, api.messages(), result.events(), equipmentBroken);
        });
    }

    /** 装備中の破損防具・アクセサリを定期通知するタスクを開始する。 */
    public net.minestom.server.timer.Task scheduleDurabilityReminders() {
        var interval = TaskSchedule.seconds(EquipmentDurability.REMINDER_INTERVAL_SECONDS);
        return MinecraftServer.getSchedulerManager().scheduleTask(() -> sessions.forEach((player, session) -> {
            if (!player.isOnline() || !sessions.isCurrent(player, session)) return;
            var active = sessions.gameplay(player);
            if (active != session) return;
            sessions.onTick(player, session, () -> {
                try {
                    List<String> brokenNames;
                    String language;
                    synchronized (session) {
                        var character = session.character;
                        if (character == null || !character.gameplay() || session.joining || session.transferring
                                || session.reloading || !sessions.isCurrent(player, session) || !player.isOnline())
                            return;
                        var current = session.inventory.view();
                        if (current == null || !character.accountId().equals(current.accountId())) return;
                        brokenNames = EquipmentDurability.brokenArmorAndAccessoryNames(current, definitions(session)::item);
                        language = session.language;
                    }
                    if (!brokenNames.isEmpty()) {
                        EquipmentDurability.notifyBrokenReminder(player, language, api.messages(), brokenNames);
                    }
                } catch (RuntimeException failure) {
                    ServerExceptions.report("InventoryActions#scheduleDurabilityReminders", failure);
                }
            });
        }), interval, interval);
    }

    public void scheduleSaves() {
        // 初回も5秒以内に確認するため、接続を5群に分けて毎秒1群を処理する。
        var interval = TaskSchedule.seconds(1);
        MinecraftServer.getSchedulerManager().scheduleTask(() -> {
            int phase = savePhase;
            savePhase = (phase + 1) % 5;
            sessions.forEach((player, session) -> {
                if (Math.floorMod(session.connectionIdentity().hashCode(), 5) != phase
                        || !player.isOnline() || !sessions.isCurrent(player, session)) return;
                maintainSettings(player, session);
                requestSave(player, true);
            });
        }, interval, interval);
    }

    private void message(Player player, Session session, String key, Component... arguments) {
        api.messages().sendSystem(player, session.language, key, arguments);
    }

    public MasterData.Snapshot definitions(Session session) {
        var loaded = session.inventoryDefinitions;
        return loaded != null ? loaded : masters.snapshot();
    }

    public static InventoryMenus.Data inventoryData(
            InventoryStore.View view,
            MasterData.Snapshot masters,
            Session session,
            CharacterState character) {
        return new InventoryMenus.Data(
                view, masters, session.language, character.name() + "#" + character.slotIndex());
    }
}
