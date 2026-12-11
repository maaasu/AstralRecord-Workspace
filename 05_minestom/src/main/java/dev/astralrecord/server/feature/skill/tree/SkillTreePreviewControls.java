package dev.astralrecord.server.feature.skill.tree;

import dev.astralrecord.server.feature.skill.tree.view.SkillTreeDisplays;
import dev.astralrecord.server.feature.skill.tree.view.SkillTreeRelockInteraction;
import dev.astralrecord.server.feature.skill.tree.view.SkillTreeUnlockInteraction;
import dev.astralrecord.server.feature.skill.tree.view.SkillTreeViewEvaluation;
import dev.astralrecord.server.feature.player.status.CharacterSkillStats;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.player.PlayerPacketEvent;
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
                         BooleanSupplier relockDialog) {
        var events = MinecraftServer.getGlobalEventHandler();
        var recent = new java.util.concurrent.ConcurrentHashMap<Player, Long>();
        var relockRecent = new java.util.concurrent.ConcurrentHashMap<Player, Long>();
        var relockQueries = java.util.concurrent.ConcurrentHashMap.<Player>newKeySet();
        events.addListener(net.minestom.server.event.player.PlayerDisconnectEvent.class, event -> {
            recent.remove(event.getPlayer());
            relockRecent.remove(event.getPlayer());
            relockQueries.remove(event.getPlayer());
        });
        events.addListener(PlayerPacketEvent.class, event -> {
            if (event.isCancelled()) return;
            var player = event.getPlayer();
            var packet = event.getPacket();
            var input = nodeInput(packet);
            if (input == null || player.getOpenInventory() != null) return;
            var session = sessions.get(player);
            var source = sourceOf.apply(player);
            if (session == null || source == null) return;
            var overviewWarp = input.unlock() && input.targetId() < 0 ? view.overviewWarpTarget(player, source)
                    : java.util.Optional.<net.minestom.server.coordinate.Pos>empty();
            var beacon = overviewWarp.isEmpty() && input.unlock() && input.targetId() < 0 ? view.targetBeacon(player,source)
                    : java.util.Optional.<net.minestom.server.coordinate.Pos>empty();
            var node = overviewWarp.isPresent() || beacon.isPresent()
                    ? java.util.Optional.<dev.astralrecord.server.feature.skill.tree.view.SkillTreeViewPlan.Node>empty()
                    : input.targetId() < 0 ? view.targetNode(player,source) : view.tappedNode(player,source,input.targetId());
            if (node.isEmpty() && beacon.isEmpty() && overviewWarp.isEmpty()) {
                if (input.targetId() >= 0 && view.ownsDisplayedTarget(player,source,input.targetId()))
                    event.setCancelled(true);
                return;
            }
            event.setCancelled(true);
            var instance = player.getInstance();
            if (packet instanceof ClientPlayerActionPacket digging) {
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
                    recent.put(player,tick);
                    player.teleport(beacon.get());
                }
                return;
            }
            if (!input.unlock()) {
                if (!relockRequest(packet)) return;
                long tick = player.getAliveTicks();
                var previous = relockRecent.get(player);
                if ((previous != null && tick - previous < 10) || !relockQueries.add(player)) return;
                relockRecent.put(player,tick);
                var page = BedrockInventoryBridge.watchPageRequest(player);
                if (!sessions.submit(session, () -> {
                    try {
                        var target = node.orElseThrow();
                        var quote = relockDialog.getAsBoolean()
                                ? api.readSkillTreeRelockPreview(source.character(), source.lease(), target.id())
                                : Optional.<SkillTreeViewEvaluation.RelockDraft>empty();
                        String reply = quote.isPresent() ? "skilltree_relock_read_only"
                                : api.readSkillTreeRelockCheck(source.character(), source.lease(), target.id())
                                        .map(SkillTreePreviewControls::relockReplyKey)
                                        .orElse("skilltree_relock_unavailable");
                        sessions.onTick(player, session, () -> {
                            if (!page.getAsBoolean() || !active(player, sourceOf, source, instance)) return;
                            if (quote.isPresent() && relockDialog.getAsBoolean()) {
                                SkillTreeRelockInteraction.open(player, quote.orElseThrow(), Component.text(target.name()),
                                        () -> relockDialog.getAsBoolean() && active(player, sourceOf, source, instance),
                                        confirmed -> api.messages().sendSystem(player, sessions.language(player),
                                                "skilltree_relock_preview_unchanged"));
                            } else api.messages().sendSystem(player, sessions.language(player), reply);
                        });
                    } catch (IOException failure) {
                        sessions.onTick(player,session,() -> {
                            if (page.getAsBoolean() && active(player,sourceOf,source,instance))
                                api.messages().sendSystem(player, sessions.language(player), "skilltree_relock_unavailable");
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
            BooleanSupplier stillHere = () -> active(player, sourceOf, source, instance);
            Runnable offerUnavailable = () -> showIfCurrent(page, stillHere,
                    () -> api.messages().sendSystem(player, sessions.language(player), "skilltree_offer_unavailable"));
            if (!sessions.submit(session, () -> {
                try {
                    if (SkillTreeDisplays.unlockEnabled() && api.skillTreeWritePending(source.character().accountId())) {
                        sessions.onTick(player, session, () -> {
                            if (active(player, sourceOf, source, instance))
                                api.messages().sendSystem(player, sessions.language(player), "skilltree_save_pending");
                        });
                        return;
                    }
                    var offer = api.readSkillTreeOffer(source.character(), source.lease(), node.get().id());
                    if (offer.isEmpty()) {
                        sessions.onTick(player, session, offerUnavailable);
                        return;
                    }
                    sessions.onTick(player, session, () -> {
                        if (!page.getAsBoolean() || !active(player, sourceOf, source, instance)) return;
                        var definitions = inventories.definitions(session);
                        var displayed = CharacterSkillStats.from(source.character(), player.getHeldSlot(), definitions);
                        SkillTreeUnlockInteraction.open(player, offer.get(),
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
                    });
                } catch (IOException | RuntimeException unavailable) {
                    sessions.onTick(player, session, offerUnavailable);
                }
            })) showIfCurrent(page, stillHere,
                    () -> api.messages().sendSystem(player, sessions.language(player), "request_pending"));
        });
    }

    public static void showIfCurrent(BooleanSupplier page, BooleanSupplier active, Runnable feedback) {
        if (page.getAsBoolean() && active.getAsBoolean()) feedback.run();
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
                            () -> api.readSkillTreeModifiers(source.character(), source.lease()),
                            bonuses -> sessions.onTick(player, session, () -> {
                                if (!active(player, sourceOf, source, instance)) return;
                                GuiSound.SKILL_LEARN.play(player);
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
                                    var updated = inventory.project(session.character.withTreeBonuses(bonuses.get()));
                                    if (InventoryActions.projectInventory(player, session, updated, null)) {
                                        inventories.menus.projectBag(player, InventoryActions.inventoryData(inventory,
                                                inventories.definitions(session), session, updated));
                                        refreshSkills.accept(player);
                                        view.refresh(player);
                                    }
                                } catch (IOException | RuntimeException failure) {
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
                            api.messages().sendSystem(player, sessions.language(player), "skilltree_save_pending");
                        } else api.messages().sendSystem(player, sessions.language(player), "skilltree_save_rejected");
                    });
                }
            } catch (IOException | RuntimeException unavailable) {
                sessions.onTick(player, session, () -> {
                    if (active(player, sourceOf, source, instance))
                        api.messages().sendSystem(player, sessions.language(player), "skilltree_save_unavailable");
                });
            }
        });
        if (!submitted) api.messages().sendSystem(player, sessions.language(player), "request_pending");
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

    private static boolean active(Player player, Function<Player, SkillTreeDisplays.Source> sourceOf,
                                  SkillTreeDisplays.Source before, net.minestom.server.instance.Instance instance) {
        var now = sourceOf.apply(player);
        return player.isOnline() && player.getInstance() == instance && now != null
                && now.character().accountId().equals(before.character().accountId())
                && now.characterGeneration() == before.characterGeneration() && now.lease().equals(before.lease());
    }
}
