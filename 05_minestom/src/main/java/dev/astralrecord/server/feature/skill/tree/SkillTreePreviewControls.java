package dev.astralrecord.server.feature.skill.tree;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.economy.currency.GoldCurrency;
import dev.astralrecord.server.feature.skill.tree.view.SkillTreeDisplays;
import dev.astralrecord.server.feature.skill.tree.view.SkillTreeRelockInteraction;
import dev.astralrecord.server.feature.skill.tree.view.SkillTreeUnlockInteraction;
import dev.astralrecord.server.feature.skill.tree.view.SkillTreeViewEvaluation;
import dev.astralrecord.server.feature.skill.tree.view.SkillTreeViewPlan;
import dev.astralrecord.server.feature.player.status.CharacterSkillStats;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.instance.RemoveEntityFromInstanceEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.client.play.ClientPunchPacket;
import net.minestom.server.network.packet.client.play.ClientAttackPacket;
import net.minestom.server.network.packet.client.play.ClientInteractEntityPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerActionPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerBlockPlacementPacket;
import net.minestom.server.network.packet.client.play.ClientUseItemPacket;
import net.minestom.server.network.packet.client.ClientPacket;
import net.minestom.server.network.packet.server.play.AcknowledgeBlockChangePacket;
import net.minestom.server.network.packet.server.play.BlockChangePacket;
import dev.astralrecord.server.core.PlayerProfiles;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.quest.guide.GuideActions;
import dev.astralrecord.server.feature.inventory.InventoryActions;

/** スキルツリーのJava向け入力。保存の有効化は表示とは別に制御する。 */
public final class SkillTreePreviewControls {
    private SkillTreePreviewControls() {}

    public record NodeInput(int targetId, boolean unlock, int sequence) {}

    public static NodeInput nodeInput(ClientPacket packet) {
        return switch (packet) {
            case ClientPunchPacket ignored -> new NodeInput(-1, true, -1);
            case ClientAttackPacket attack -> new NodeInput(attack.targetId(), true, -1);
            case ClientInteractEntityPacket use when use.hand() == PlayerHand.MAIN -> new NodeInput(use.targetId(), false, -1);
            case ClientUseItemPacket use when use.hand() == PlayerHand.MAIN -> new NodeInput(-1, false, use.sequence());
            case ClientPlayerBlockPlacementPacket place when place.hand() == PlayerHand.MAIN -> new NodeInput(-1, false, place.sequence());
            case ClientPlayerActionPacket action -> switch (action.status()) {
                case STARTED_DIGGING -> new NodeInput(-1, true, action.sequence());
                case CHANGED_DIGGING_DIRECTION, CANCELLED_DIGGING, FINISHED_DIGGING ->
                        new NodeInput(-1, false, action.sequence());
                default -> null;
            };
            default -> null;
        };
    }

    public static boolean relockRequest(ClientPacket packet) {
        return switch (packet) {
            case ClientInteractEntityPacket use -> use.hand() == PlayerHand.MAIN;
            case ClientUseItemPacket use -> use.hand() == PlayerHand.MAIN;
            case ClientPlayerBlockPlacementPacket place -> place.hand() == PlayerHand.MAIN;
            default -> false;
        };
    }

    public static String relockReplyKey(SkillTreeViewEvaluation.RelockCheck check) {
        return switch (check) {
            case ALLOWED -> "skilltree_relock_read_only";
            case LOCKED_ALREADY -> "skilltree_relock_locked";
            case CONDITION_NOT_MET -> "skilltree_relock_condition";
            case WOULD_DISCONNECT -> "skilltree_relock_disconnects";
        };
    }

    public static void register(AstralApi api, PlayerSessions sessions, InventoryActions inventories,
                         SkillTreeDisplays view, Function<Player, SkillTreeDisplays.Source> sourceOf,
                         PlayerProfiles profiles, GuideActions guide, Consumer<Player> refreshSkills,
                         BooleanSupplier relockEnabled) {
        register(api, sessions, inventories, view, sourceOf, profiles, guide, refreshSkills, relockEnabled, ignored -> false);
    }

    public static void register(AstralApi api, PlayerSessions sessions, InventoryActions inventories,
                         SkillTreeDisplays view, Function<Player, SkillTreeDisplays.Source> sourceOf,
                         PlayerProfiles profiles, GuideActions guide, Consumer<Player> refreshSkills,
                         BooleanSupplier relockEnabled, Predicate<Entity> isNpc) {
        var events = MinecraftServer.getGlobalEventHandler();
        var recent = new java.util.concurrent.ConcurrentHashMap<Player, Long>();
        var relockRecent = new java.util.concurrent.ConcurrentHashMap<Player, Long>();
        var relockQueries = java.util.concurrent.ConcurrentHashMap.<Player>newKeySet();
        var relockSuppressed = java.util.concurrent.ConcurrentHashMap.<UUID>newKeySet();
        events.addListener(PlayerDisconnectEvent.class, event -> {
            var player = event.getPlayer();
            recent.remove(player);
            relockRecent.remove(player);
            relockQueries.remove(player);
            relockSuppressed.remove(player.getUuid());
        });
        events.addListener(RemoveEntityFromInstanceEvent.class, event -> {
            if (event.getEntity() instanceof Player player) {
                relockSuppressed.remove(player.getUuid());
            }
        });
        events.addListener(PlayerPacketEvent.class, event -> {
            if (event.isCancelled()) return;
            var player = event.getPlayer();
            var packet = event.getPacket();
            var input = nodeInput(packet);
            if (input == null) {
                if (player.getOpenInventory() == null && view.isSkillTreeWorld(player) && isOffhandUse(packet)) {
                    int targetId = packet instanceof ClientInteractEntityPacket interact ? interact.targetId() : -1;
                    if (!isNpcTarget(player, targetId, isNpc)) {
                        event.setCancelled(true);
                        int seq = switch (packet) {
                            case ClientUseItemPacket use -> use.sequence();
                            case ClientPlayerBlockPlacementPacket place -> place.sequence();
                            default -> -1;
                        };
                        if (seq >= 0) player.sendPacket(new AcknowledgeBlockChangePacket(seq));
                    }
                }
                return;
            }
            if (player.getOpenInventory() != null) return;
            var session = sessions.get(player);
            var source = sourceOf.apply(player);
            if (session == null || source == null) {
                if (view.isSkillTreeWorld(player) && !isNpcTarget(player, input.targetId(), isNpc)) {
                    event.setCancelled(true);
                    restoreDiggingAndAck(player, packet, input);
                }
                return;
            }
            var overviewWarp = input.unlock() && input.targetId() < 0 ? view.overviewWarpTarget(player, source)
                    : Optional.<net.minestom.server.coordinate.Pos>empty();
            var beacon = overviewWarp.isEmpty() && input.unlock() && input.targetId() < 0 ? view.targetBeacon(player, source)
                    : Optional.<net.minestom.server.coordinate.Pos>empty();
            var node = overviewWarp.isPresent() || beacon.isPresent()
                    ? Optional.<SkillTreeViewPlan.Node>empty()
                    : input.targetId() < 0 ? view.targetNode(player, source) : view.tappedNode(player, source, input.targetId());
            if (node.isEmpty() && beacon.isEmpty() && overviewWarp.isEmpty()) {
                if (input.targetId() >= 0 && view.ownsDisplayedTarget(player, source, input.targetId())) {
                    event.setCancelled(true);
                    return;
                }
                // スキルツリーワールドでは、NPC 操作以外の左クリック・右クリックを戦闘やアイテム使用へ流さない。
                if (view.isSkillTreeWorld(player) && !isNpcTarget(player, input.targetId(), isNpc)) {
                    event.setCancelled(true);
                    restoreDiggingAndAck(player, packet, input);
                }
                return;
            }
            event.setCancelled(true);
            var instance = player.getInstance();
            restoreDiggingAndAck(player, packet, input);
            if (overviewWarp.isPresent()) {
                long tick = player.getAliveTicks();
                var previous = recent.get(player);
                if (previous == null || tick - previous > 1) {
                    recent.put(player, tick);
                    view.exitOverviewTo(player, overviewWarp.get());
                    api.messages().sendSystem(player, sessions.language(player), "skilltree_overview_warp");
                }
                return;
            }
            if (beacon.isPresent()) {
                long tick = player.getAliveTicks();
                var previous = recent.get(player);
                if (previous == null || tick - previous > 1) {
                    recent.put(player, tick);
                    ServerExceptions.observe("SkillTreePreviewControls#register", player.teleport(beacon.get()));
                }
                return;
            }
            if (!input.unlock()) {
                if (!relockRequest(packet)) return;
                long tick = player.getAliveTicks();
                var previous = relockRecent.get(player);
                if ((previous != null && tick - previous < 10) || relockQueries.contains(player)) return;
                relockRecent.put(player, tick);
                var page = BedrockInventoryBridge.watchPageRequest(player);
                var target = node.orElseThrow();
                if (!relockEnabled.getAsBoolean()) {
                    GuiSound.DENY.play(player);
                    api.messages().sendSystem(player, sessions.language(player), "skilltree_relock_unavailable");
                    return;
                }
                if (target.presentation() != SkillTreeViewPlan.Presentation.UNLOCKED
                        && target.presentation() != SkillTreeViewPlan.Presentation.INACTIVE) {
                    GuiSound.DENY.play(player);
                    String key = relockReplyKey(target.presentation() == SkillTreeViewPlan.Presentation.INACTIVE_CONDITION
                            ? SkillTreeViewEvaluation.RelockCheck.CONDITION_NOT_MET
                            : SkillTreeViewEvaluation.RelockCheck.LOCKED_ALREADY);
                    api.messages().sendSystem(player, sessions.language(player), key);
                    return;
                }
                if (api.skillTreeWritePending(source.character().accountId())) {
                    GuiSound.DENY.play(player);
                    api.messages().sendSystem(player, sessions.language(player), "skilltree_save_pending");
                    return;
                }
                var localDraft = api.readSkillTreeRelockPreviewLocal(source.character(), source.lease(), target.id());
                if (localDraft.isPresent()) {
                    presentRelockDraft(api, sessions, inventories, view, sourceOf, profiles, refreshSkills,
                            relockEnabled, relockSuppressed, player, session, source, instance, target, localDraft.get());
                    return;
                }
                var localCheck = api.readSkillTreeRelockCheckLocal(source.character(), source.lease(), target.id());
                if (localCheck.isPresent() && localCheck.get() != SkillTreeViewEvaluation.RelockCheck.ALLOWED) {
                    GuiSound.DENY.play(player);
                    api.messages().sendSystem(player, sessions.language(player), relockReplyKey(localCheck.get()));
                    return;
                }
                if (!relockQueries.add(player)) return;
                if (!sessions.submit(session, () -> {
                    try {
                        var quote = api.readSkillTreeRelockPreview(source.character(), source.lease(), target.id());
                        if (quote.isEmpty()) {
                            String reply = api.readSkillTreeRelockCheck(source.character(), source.lease(), target.id())
                                    .map(SkillTreePreviewControls::relockReplyKey)
                                    .orElse("skilltree_relock_unavailable");
                            sessions.onTick(player, session, () -> {
                                if (!page.getAsBoolean() || !active(player, sourceOf, source, instance)) return;
                                GuiSound.DENY.play(player);
                                api.messages().sendSystem(player, sessions.language(player), reply);
                            });
                            return;
                        }
                        var draft = quote.get();
                        sessions.onTick(player, session, () -> {
                            if (!page.getAsBoolean() || !active(player, sourceOf, source, instance)) return;
                            presentRelockDraft(api, sessions, inventories, view, sourceOf, profiles, refreshSkills,
                                    relockEnabled, relockSuppressed, player, session, source, instance, target, draft);
                        });
                    } catch (IOException failure) {
                        ServerExceptions.report("SkillTreePreviewControls#relockPreview", failure);
                        sessions.onTick(player, session, () -> {
                            if (page.getAsBoolean() && active(player, sourceOf, source, instance)) {
                                GuiSound.DENY.play(player);
                                api.messages().sendSystem(player, sessions.language(player), "skilltree_relock_unavailable");
                            }
                        });
                    } finally {
                        relockQueries.remove(player);
                    }
                })) relockQueries.remove(player);
                return;
            }
            long tick = player.getAliveTicks();
            var previous = recent.get(player);
            if (previous != null && tick - previous <= 1) return;
            recent.put(player, tick);
            var page = BedrockInventoryBridge.watchPageRequest(player);
            var targetNode = node.get();
            BooleanSupplier stillHere = () -> active(player, sourceOf, source, instance);
            Runnable offerUnavailable = () -> showIfCurrent(page, stillHere, () -> {
                GuiSound.DENY.play(player);
                api.messages().sendSystem(player, sessions.language(player), unlockDenyKey(targetNode.presentation()));
            });
            if (targetNode.presentation() != SkillTreeViewPlan.Presentation.AVAILABLE) {
                offerUnavailable.run();
                return;
            }
            if (SkillTreeDisplays.unlockEnabled() && api.skillTreeWritePending(source.character().accountId())) {
                GuiSound.DENY.play(player);
                api.messages().sendSystem(player, sessions.language(player), "skilltree_save_pending");
                return;
            }
            var localOffer = api.readSkillTreeOfferLocal(source.character(), source.lease(), targetNode.id());
            if (localOffer.isPresent()) {
                openUnlockOffer(api, sessions, inventories, view, sourceOf, profiles, guide,
                        refreshSkills, player, session, source, instance, localOffer.get());
                return;
            }
            if (!sessions.submit(session, () -> {
                try {
                    if (SkillTreeDisplays.unlockEnabled() && api.skillTreeWritePending(source.character().accountId())) {
                        sessions.onTick(player, session, () -> {
                            if (active(player, sourceOf, source, instance)) {
                                GuiSound.DENY.play(player);
                                api.messages().sendSystem(player, sessions.language(player), "skilltree_save_pending");
                            }
                        });
                        return;
                    }
                    var offer = api.readSkillTreeOffer(source.character(), source.lease(), targetNode.id());
                    if (offer.isEmpty()) {
                        sessions.onTick(player, session, offerUnavailable);
                        return;
                    }
                    sessions.onTick(player, session, () -> {
                        if (!page.getAsBoolean() || !active(player, sourceOf, source, instance)) return;
                        openUnlockOffer(api, sessions, inventories, view, sourceOf, profiles, guide,
                                refreshSkills, player, session, source, instance, offer.get());
                    });
                } catch (IOException | RuntimeException unavailable) {
                    ServerExceptions.report("SkillTreePreviewControls#readSkillTreeOffer", unavailable);
                    sessions.onTick(player, session, offerUnavailable);
                }
            })) showIfCurrent(page, stillHere,
                    () -> api.messages().sendSystem(player, sessions.language(player), "request_pending"));
        });
    }

    private static boolean isOffhandUse(ClientPacket packet) {
        return switch (packet) {
            case ClientInteractEntityPacket use -> use.hand() == PlayerHand.OFF;
            case ClientUseItemPacket use -> use.hand() == PlayerHand.OFF;
            case ClientPlayerBlockPlacementPacket place -> place.hand() == PlayerHand.OFF;
            default -> false;
        };
    }

    private static boolean isNpcTarget(Player player, int targetId, Predicate<Entity> isNpc) {
        if (targetId < 0 || isNpc == null) return false;
        Instance instance = player.getInstance();
        if (instance == null) return false;
        Entity entity = instance.getEntityById(targetId);
        return entity != null && isNpc.test(entity);
    }

    private static void restoreDiggingAndAck(Player player, ClientPacket packet, NodeInput input) {
        Instance instance = player.getInstance();
        if (instance != null && packet instanceof ClientPlayerActionPacket digging) {
            var point = digging.blockPosition();
            var chunk = instance.getChunkAt(point);
            if (chunk != null) {
                chunk.lockReadLock();
                try {
                    if (chunk.isLoaded()) player.sendPacket(new BlockChangePacket(point, chunk.getBlock(point)));
                } finally {
                    chunk.unlockReadLock();
                }
            }
        }
        if (input.sequence() >= 0) player.sendPacket(new AcknowledgeBlockChangePacket(input.sequence()));
    }

    private static String unlockDenyKey(SkillTreeViewPlan.Presentation presentation) {
        return switch (presentation) {
            case UNLOCKED, INACTIVE, INACTIVE_CONDITION -> "skilltree_unlock_already";
            case CONDITION_BLOCKED -> "skilltree_unlock_condition";
            case BLOCKED -> "skilltree_unlock_blocked";
            case AVAILABLE -> "skilltree_offer_unavailable";
        };
    }

    public static void showIfCurrent(BooleanSupplier page, BooleanSupplier active, Runnable feedback) {
        if (page.getAsBoolean() && active.getAsBoolean()) feedback.run();
    }

    private static void openUnlockOffer(AstralApi api, PlayerSessions sessions, InventoryActions inventories,
            SkillTreeDisplays view, Function<Player, SkillTreeDisplays.Source> sourceOf,
            PlayerProfiles profiles, GuideActions guide, Consumer<Player> refreshSkills, Player player,
            PlayerSessions.Session session, SkillTreeDisplays.Source source, Instance instance,
            AstralApi.SkillTreeOffer offer) {
        var definitions = inventories.definitions(session);
        var displayed = CharacterSkillStats.from(source.character(), player.getHeldSlot(), definitions);
        SkillTreeUnlockInteraction.open(player, offer,
                () -> active(player, sourceOf, source, instance),
                id -> {
                    var clazz = definitions.characterClass(id);
                    if (clazz == null || !clazz.has("name")) return Component.text(id);
                    return LegacyComponentSerializer.legacyAmpersand().deserialize(clazz.get("name").getAsString());
                }, id -> displayed.values().getOrDefault(id.toUpperCase(java.util.Locale.ROOT), 0d),
                choice -> {
                    if (!SkillTreeDisplays.unlockEnabled()) {
                        api.messages().sendSystem(player, sessions.language(player), "skilltree_preview_read_only");
                        return;
                    }
                    save(api, sessions, inventories, view, sourceOf, profiles, guide,
                            refreshSkills, player, session, source, instance, choice);
                });
    }

    private static void presentRelockDraft(AstralApi api, PlayerSessions sessions, InventoryActions inventories,
            SkillTreeDisplays view, Function<Player, SkillTreeDisplays.Source> sourceOf,
            PlayerProfiles profiles, Consumer<Player> refreshSkills, BooleanSupplier relockEnabled,
            java.util.Set<java.util.UUID> relockSuppressed, Player player,
            PlayerSessions.Session session, SkillTreeDisplays.Source source, Instance instance,
            SkillTreeViewPlan.Node target, SkillTreeViewEvaluation.RelockDraft draft) {
        var baseline = session.inventory.view();
        if (baseline == null || GoldCurrency.balance(baseline) < draft.goldCost()) {
            GuiSound.DENY.play(player);
            api.messages().sendSystem(player, sessions.language(player),
                    "skilltree_relock_insufficient_gold", Component.text(draft.goldCost()));
            return;
        }
        if (relockSuppressed.contains(player.getUuid())) {
            commitRelock(api, sessions, inventories, view, sourceOf, profiles, refreshSkills,
                    player, session, source, instance, target);
            return;
        }
        Component nodeLabel = LegacyComponentSerializer.legacyAmpersand()
                .deserialize(target.name().replace('§', '&'));
        SkillTreeRelockInteraction.open(player, draft, nodeLabel,
                () -> relockEnabled.getAsBoolean() && active(player, sourceOf, source, instance),
                confirmed -> {
                    if (confirmed.suppressForVisit()) {
                        relockSuppressed.add(player.getUuid());
                    }
                    commitRelock(api, sessions, inventories, view, sourceOf, profiles, refreshSkills,
                            player, session, source, instance, target);
                });
    }

    private static void commitRelock(AstralApi api, PlayerSessions sessions, InventoryActions inventories,
            SkillTreeDisplays view, Function<Player, SkillTreeDisplays.Source> sourceOf,
            PlayerProfiles profiles, Consumer<Player> refreshSkills, Player player,
            PlayerSessions.Session session, SkillTreeDisplays.Source source, Instance instance,
            SkillTreeViewPlan.Node target) {
        boolean submitted;
        synchronized (session) {
            if (!active(player, sourceOf, source, instance)
                    || !inventories.canWriteInventory(player, session, source.character().accountId())) return;
            session.economyBusy = true;
            submitted = sessions.submit(session, () -> executeRelock(api, sessions, inventories, view,
                    sourceOf, profiles, refreshSkills, player, session, source, instance, target, true));
            if (!submitted) session.economyBusy = false;
        }
        if (submitted) GuiSound.SKILL_RELOCK.play(player);
        else {
            GuiSound.DENY.play(player);
            api.messages().sendSystem(player, sessions.language(player), "request_pending");
        }
    }

    private static void executeRelock(AstralApi api, PlayerSessions sessions, InventoryActions inventories,
            SkillTreeDisplays view, Function<Player, SkillTreeDisplays.Source> sourceOf,
            PlayerProfiles profiles, Consumer<Player> refreshSkills, Player player,
            PlayerSessions.Session session, SkillTreeDisplays.Source source, Instance instance,
            SkillTreeViewPlan.Node target, boolean optimisticSoundPlayed) {
        boolean writeAttempted = false;
        boolean handoffToTick = false;
        try {
            if (!sameCharacter(player, sourceOf, source)) return;
            inventories.flushLocal(session);
            var expected = session.inventory.view();
            if (expected == null) return;
            var baseline = session.inventory.settlementBaseline(expected);
            writeAttempted = true;
            var result = api.commitSkillTreeRelock(source.character(), source.lease(), target.id(), baseline);
            boolean adoptedInventory = true;
            if (result.inventory() != null && (result.status() == AstralApi.SkillTreeRelockStatus.APPLIED
                    || result.status() == AstralApi.SkillTreeRelockStatus.RELOAD_REQUIRED)) {
                try {
                    session.inventory.adoptSettled(baseline, result.inventory());
                } catch (IOException | RuntimeException failure) {
                    ServerExceptions.report("SkillTreePreviewControls#executeRelock", failure);
                    adoptedInventory = false;
                }
            }
            final boolean inventorySynced = adoptedInventory;
            switch (result.status()) {
                case APPLIED -> {
                    handoffToTick = true;
                    afterConfirmedUnlock(
                            () -> readModifiersFast(api, source),
                            bonuses -> MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                                synchronized (session) { session.economyBusy = false; }
                                if (!sameCharacter(player, sourceOf, source)) return;
                                boolean inTree = active(player, sourceOf, source, instance);
                                if (inTree) {
                                    if (!optimisticSoundPlayed) GuiSound.SKILL_RELOCK.play(player);
                                    api.messages().sendSystem(player, sessions.language(player),
                                            "skilltree_relock_success",
                                            LegacyComponentSerializer.legacyAmpersand().deserialize(target.name().replace('§', '&')),
                                            Component.text(result.goldCost()));
                                }
                                var inventory = session.inventory.view();
                                if (!inventorySynced || bonuses.isEmpty() || inventory == null) {
                                    profiles.load(player, session, false);
                                    if (inTree) view.refresh(player);
                                    return;
                                }
                                try {
                                    var syncedInventory = session.inventory.updateTreeBonuses(bonuses.get());
                                    if (syncedInventory == null) {
                                        profiles.load(player, session, false);
                                        if (inTree) view.refresh(player);
                                        return;
                                    }
                                    var updated = syncedInventory.project(session.character.withTreeBonuses(bonuses.get()));
                                    if (InventoryActions.projectInventory(player, session, updated, null)) {
                                        inventories.menus.projectBag(player, InventoryActions.inventoryData(syncedInventory,
                                                inventories.definitions(session), session, updated));
                                        refreshSkills.accept(player);
                                        if (inTree) view.refresh(player);
                                    }
                                } catch (IOException | RuntimeException failure) {
                                    ServerExceptions.report("SkillTreePreviewControls#executeRelock", failure);
                                    profiles.load(player, session, false);
                                    if (inTree) view.refresh(player);
                                }
                            }));
                }
                case INSUFFICIENT_GOLD -> {
                    handoffToTick = true;
                    MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                        synchronized (session) { session.economyBusy = false; }
                        if (!active(player, sourceOf, source, instance)) return;
                        GuiSound.DENY.play(player);
                        api.messages().sendSystem(player, sessions.language(player),
                                "skilltree_relock_insufficient_gold", Component.text(result.goldCost()));
                    });
                }
                case SETTLING -> {
                    handoffToTick = true;
                    MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                        synchronized (session) { session.economyBusy = false; }
                        if (!active(player, sourceOf, source, instance)) return;
                        GuiSound.DENY.play(player);
                        api.messages().sendSystem(player, sessions.language(player), "skilltree_save_pending");
                    });
                }
                case RELOAD_REQUIRED -> {
                    handoffToTick = true;
                    MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                        synchronized (session) { session.economyBusy = false; }
                        if (!sameCharacter(player, sourceOf, source)) return;
                        boolean inTree = active(player, sourceOf, source, instance);
                        if (inTree) {
                            if (!optimisticSoundPlayed) GuiSound.SKILL_RELOCK.play(player);
                            api.messages().sendSystem(player, sessions.language(player),
                                    "skilltree_relock_success",
                                    LegacyComponentSerializer.legacyAmpersand().deserialize(target.name().replace('§', '&')),
                                    Component.text(result.goldCost()));
                        }
                        profiles.load(player, session, false);
                        if (inTree) view.refresh(player);
                    });
                }
                case REJECTED -> {
                    handoffToTick = true;
                    MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                        synchronized (session) { session.economyBusy = false; }
                        if (!active(player, sourceOf, source, instance)) return;
                        GuiSound.DENY.play(player);
                        api.messages().sendSystem(player, sessions.language(player), "skilltree_relock_rejected");
                    });
                }
            }
        } catch (IOException | RuntimeException unavailable) {
            ServerExceptions.report("SkillTreePreviewControls#executeRelock", unavailable);
            boolean uncertain = writeAttempted;
            handoffToTick = true;
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                synchronized (session) { session.economyBusy = false; }
                if (!sameCharacter(player, sourceOf, source)) return;
                boolean inTree = active(player, sourceOf, source, instance);
                if (uncertain) {
                    session.uncertainInventory = true;
                    profiles.load(player, session, false);
                    if (inTree) view.refresh(player);
                }
                if (inTree) {
                    GuiSound.DENY.play(player);
                    api.messages().sendSystem(player, sessions.language(player), "skilltree_relock_unavailable");
                }
            });
        } finally {
            if (!handoffToTick) {
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    synchronized (session) { session.economyBusy = false; }
                });
            }
        }
    }

    private static void save(AstralApi api, PlayerSessions sessions, InventoryActions inventories,
            SkillTreeDisplays view, Function<Player, SkillTreeDisplays.Source> sourceOf,
            PlayerProfiles profiles, GuideActions guide, Consumer<Player> refreshSkills, Player player,
            PlayerSessions.Session session, SkillTreeDisplays.Source source, net.minestom.server.instance.Instance instance,
            SkillTreeUnlockInteraction.Chosen choice) {
        if (!active(player, sourceOf, source, instance)
                || !inventories.canWriteInventory(player, session, source.character().accountId())) return;
        boolean submitted = sessions.submit(session, () -> {
            if (!active(player, sourceOf, source, instance)
                    || !inventories.canWriteInventory(player, session, source.character().accountId())) return;
            try {
                var result = api.commitSkillTreeSelection(source.character(), source.lease(), choice.offer(),
                        choice.classId(), choice.status());
                if (result == AstralApi.SkillTreeUnlockResult.APPLIED) {
                    afterConfirmedUnlock(
                            () -> readModifiersFast(api, source),
                            bonuses -> sessions.onTick(player, session, () -> {
                                if (!active(player, sourceOf, source, instance)) return;
                                var selected = choice.offer().options();
                                guide.record(player, "SKILLTREE_NODE_UNLOCKED", selected.nodeId());
                                if (selected.cost() > 0) guide.record(player,
                                        selected.classPoint() ? "SKILLTREE_CP_NODE_UNLOCKED" : "SKILLTREE_PP_NODE_UNLOCKED", selected.nodeId());
                                if (selected.grantsSkill()) guide.record(player, "SKILLTREE_SKILL_NODE_UNLOCKED", selected.nodeId());
                                var inventory = session.inventory.view();
                                if (bonuses.isEmpty() || inventory == null) {
                                    profiles.load(player, session, false);
                                    return;
                                }
                                try {
                                    var syncedInventory = session.inventory.updateTreeBonuses(bonuses.get());
                                    if (syncedInventory == null) {
                                        profiles.load(player, session, false);
                                        return;
                                    }
                                    var updated = syncedInventory.project(session.character.withTreeBonuses(bonuses.get()));
                                    if (InventoryActions.projectInventory(player, session, updated, null)) {
                                        inventories.menus.projectBag(player, InventoryActions.inventoryData(syncedInventory,
                                                inventories.definitions(session), session, updated));
                                        refreshSkills.accept(player);
                                        view.refresh(player);
                                    }
                                } catch (IOException | RuntimeException failure) {
                                    ServerExceptions.report("SkillTreePreviewControls#save", failure);
                                    profiles.load(player, session, false);
                                }
                            }));
                } else {
                    sessions.onTick(player, session, () -> {
                        if (!active(player, sourceOf, source, instance)) return;
                        if (result == AstralApi.SkillTreeUnlockResult.RELOAD_REQUIRED) {
                            profiles.load(player, session, false);
                            view.refresh(player);
                        } else if (result == AstralApi.SkillTreeUnlockResult.SETTLING) {
                            GuiSound.DENY.play(player);
                            api.messages().sendSystem(player, sessions.language(player), "skilltree_save_pending");
                        } else {
                            GuiSound.DENY.play(player);
                            api.messages().sendSystem(player, sessions.language(player), "skilltree_save_rejected");
                        }
                    });
                }
            } catch (IOException | RuntimeException unavailable) {
                ServerExceptions.report("SkillTreePreviewControls#save", unavailable);
                sessions.onTick(player, session, () -> {
                    if (active(player, sourceOf, source, instance)) {
                        GuiSound.DENY.play(player);
                        api.messages().sendSystem(player, sessions.language(player), "skilltree_save_unavailable");
                    }
                });
            }
        });
        if (submitted) {
            GuiSound.SKILL_LEARN.play(player);
        } else {
            GuiSound.DENY.play(player);
            api.messages().sendSystem(player, sessions.language(player), "request_pending");
        }
    }

    private static Optional<Map<String, SkillTreeViewEvaluation.Modifier>> readModifiersFast(
            AstralApi api, SkillTreeDisplays.Source source) throws IOException {
        var local = api.readSkillTreeModifiersLocal(source.character(), source.lease());
        if (local.isPresent()) return local;
        return api.readSkillTreeModifiers(source.character(), source.lease());
    }

    @FunctionalInterface
    public interface ModifierReader {
        Optional<Map<String, SkillTreeViewEvaluation.Modifier>> read() throws IOException;
    }

    public static void afterConfirmedUnlock(ModifierReader reader,
            Consumer<Optional<Map<String, SkillTreeViewEvaluation.Modifier>>> finish) {
        Optional<Map<String, SkillTreeViewEvaluation.Modifier>> bonuses;
        try {
            bonuses = reader.read();
        } catch (IOException | RuntimeException readFailure) {
            // 習得は確定済み。表示用の読み取り失敗では捨てず、既存の再読み込み経路へ進む。
            String message = readFailure.getMessage();
            String safeReason = message != null && message.matches("APIがHTTP [0-9]{3}を返しました")
                    ? message : readFailure.getClass().getSimpleName();
            System.err.println("スキルツリー習得後の能力補正を取得できませんでした。再読み込みします。 " + safeReason);
            bonuses = Optional.empty();
        }
        finish.accept(bonuses);
    }

    private static boolean sameCharacter(Player player, Function<Player, SkillTreeDisplays.Source> sourceOf,
                                         SkillTreeDisplays.Source before) {
        var now = sourceOf.apply(player);
        return player.isOnline() && now != null
                && now.character().accountId().equals(before.character().accountId())
                && now.characterGeneration() == before.characterGeneration() && now.lease().equals(before.lease());
    }

    private static boolean active(Player player, Function<Player, SkillTreeDisplays.Source> sourceOf,
                                  SkillTreeDisplays.Source before, net.minestom.server.instance.Instance instance) {
        return player.getInstance() == instance && sameCharacter(player, sourceOf, before);
    }
}
