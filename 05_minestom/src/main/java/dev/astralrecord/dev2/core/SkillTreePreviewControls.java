package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.feature.skilltree.view.SkillTreeDisplays;
import dev.astralrecord.dev2.feature.skilltree.view.SkillTreeUnlockInteraction;
import dev.astralrecord.dev2.feature.status.CharacterSkillStats;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.io.IOException;
import java.util.function.Function;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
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

/** スキルツリーのJava向け入力。保存の有効化は表示とは別に制御する。 */
final class SkillTreePreviewControls {
    private SkillTreePreviewControls() {}

    record NodeInput(int targetId, boolean unlock, int sequence) {}

    static NodeInput nodeInput(ClientPacket packet) {
        return switch (packet) {
            case ClientPunchPacket ignored -> new NodeInput(-1, true, -1);
            case ClientAttackPacket attack -> new NodeInput(attack.targetId(), true, -1);
            case ClientInteractEntityPacket use -> new NodeInput(use.targetId(), false, -1);
            case ClientUseItemPacket use -> new NodeInput(-1, false, use.sequence());
            case ClientPlayerBlockPlacementPacket place -> new NodeInput(-1, false, place.sequence());
            case ClientPlayerActionPacket action -> switch (action.status()) {
                case STARTED_DIGGING -> new NodeInput(-1, true, action.sequence());
                case CHANGED_DIGGING_DIRECTION, CANCELLED_DIGGING, FINISHED_DIGGING ->
                        new NodeInput(-1, false, action.sequence());
                default -> null;
            };
            default -> null;
        };
    }

    static void register(AstralApi api, PlayerSessions sessions, InventoryActions inventories,
                         SkillTreeDisplays view, Function<Player, SkillTreeDisplays.Source> sourceOf,
                         PlayerProfiles profiles, GuideActions guide, Consumer<Player> refreshSkills) {
        var events = MinecraftServer.getGlobalEventHandler();
        var recent = new java.util.concurrent.ConcurrentHashMap<Player, Long>();
        events.addListener(net.minestom.server.event.player.PlayerDisconnectEvent.class,
                event -> recent.remove(event.getPlayer()));
        events.addListener(PlayerPacketEvent.class, event -> {
            if (event.isCancelled()) return;
            var player = event.getPlayer();
            var packet = event.getPacket();
            var input = nodeInput(packet);
            if (input == null || player.getOpenInventory() != null) return;
            var session = sessions.get(player);
            var source = sourceOf.apply(player);
            if (session == null || source == null) return;
            var node = input.targetId() < 0 ? view.targetNode(player, source)
                    : view.tappedNode(player, source, input.targetId());
            if (node.isEmpty()) return;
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
            // Paper の右クリックは再ロック。未移植の操作を習得に結び付けず、下流の戦闘入力にも渡さない。
            if (!input.unlock()) return;
            long tick = player.getAliveTicks();
            var previous = recent.get(player);
            if (previous != null && tick - previous <= 1) return;
            recent.put(player, tick);
            var page = BedrockInventoryBridge.watchPageRequest(player);
            sessions.submit(session, () -> {
                try {
                    if (SkillTreeDisplays.unlockEnabled()) {
                        var old = api.recheckSkillTreeSelection(source.character().accountId());
                        if (old != AstralApi.SkillTreeUnlockResult.REJECTED) {
                            sessions.onTick(player, session, () -> {
                                if (!active(player, sourceOf, source, instance)) return;
                                if (old == AstralApi.SkillTreeUnlockResult.SETTLING)
                                    player.sendMessage(Component.text("習得の保存を確認中です。時間をおいて再度操作してください。"));
                                else {
                                    profiles.load(player, session, false);
                                    view.refresh(player);
                                }
                            });
                            return;
                        }
                    }
                    var offer = api.readSkillTreeOffer(source.character(), source.lease(), node.get().id());
                    if (offer.isEmpty()) return;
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
                                        player.sendMessage(Component.text("プレビューではスキルを習得しません。"));
                                        return;
                                    }
                                    save(api, sessions, inventories, view, sourceOf, profiles, guide,
                                            refreshSkills, player, session, source, instance, choice);
                                });
                    });
                } catch (IOException | RuntimeException unavailable) {
                    // 読み込み中に別画面を開いたりキャラを変えたりした場合は何も表示しない。
                }
            });
        });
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
                var restored = api.recheckSkillTreeSelection(source.character().accountId());
                var result = restored == AstralApi.SkillTreeUnlockResult.REJECTED
                        ? api.commitSkillTreeSelection(source.character(), source.lease(), choice.offer(),
                                choice.classId(), choice.status())
                        : restored == AstralApi.SkillTreeUnlockResult.APPLIED
                            ? AstralApi.SkillTreeUnlockResult.RELOAD_REQUIRED : restored;
                if (result == AstralApi.SkillTreeUnlockResult.APPLIED) {
                    var bonuses = api.readSkillTreeModifiers(source.character(), source.lease());
                    sessions.onTick(player, session, () -> {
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
                    });
                } else {
                    sessions.onTick(player, session, () -> {
                        if (!active(player, sourceOf, source, instance)) return;
                        if (result == AstralApi.SkillTreeUnlockResult.RELOAD_REQUIRED) {
                            profiles.load(player, session, false);
                            view.refresh(player);
                        } else if (result == AstralApi.SkillTreeUnlockResult.SETTLING) {
                            player.sendMessage(Component.text("習得の保存を確認中です。時間をおいて再度操作してください。"));
                        } else player.sendMessage(Component.text("このノードを習得できません。残りポイントや習得条件を確認してください。"));
                    });
                }
            } catch (IOException | RuntimeException unavailable) {
                sessions.onTick(player, session, () -> {
                    if (active(player, sourceOf, source, instance))
                        player.sendMessage(Component.text("習得を確認できませんでした。時間をおいて再確認してください。"));
                });
            }
        });
        if (!submitted) player.sendMessage(Component.text("処理中です。少し待ってからもう一度操作してください。"));
    }

    private static boolean active(Player player, Function<Player, SkillTreeDisplays.Source> sourceOf,
                                  SkillTreeDisplays.Source before, net.minestom.server.instance.Instance instance) {
        var now = sourceOf.apply(player);
        return player.isOnline() && player.getInstance() == instance && now != null
                && now.character().accountId().equals(before.character().accountId())
                && now.characterGeneration() == before.characterGeneration() && now.lease().equals(before.lease());
    }
}
