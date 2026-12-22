package dev.astralrecord.server.feature.player;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.skill.input.HotbarProjection;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerGameModeChangeEvent;
import net.minestom.server.event.player.PlayerMoveEvent;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.event.instance.RemoveEntityFromInstanceEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.client.play.ClientAttackPacket;
import net.minestom.server.network.packet.client.play.ClientHeldItemChangePacket;
import net.minestom.server.network.packet.client.play.ClientInteractEntityPacket;
import net.minestom.server.network.packet.client.play.ClientPickItemFromBlockPacket;
import net.minestom.server.network.packet.client.play.ClientPickItemFromEntityPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerActionPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerBlockPlacementPacket;
import net.minestom.server.network.packet.client.play.ClientPunchPacket;
import net.minestom.server.network.packet.client.play.ClientUseItemPacket;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.AcknowledgeBlockChangePacket;
import net.minestom.server.network.packet.server.play.ChangeGameStatePacket;
import net.minestom.server.network.packet.server.play.HeldItemChangePacket;
import net.minestom.server.network.packet.server.play.PlayerAbilitiesPacket;
import net.minestom.server.network.packet.server.play.SetPlayerInventorySlotPacket;
import net.minestom.server.tag.Tag;
import net.minestom.server.utils.inventory.PlayerInventoryUtils;

/**
 * 死亡待ち中（通常マップ・挑戦共通）に移動を固定し、生存中のパーティメンバーへホットバー選択で視点を切り替える制御。
 *
 * <p>サーバー側は {@link GameMode#SPECTATOR} のまま維持して既存の戦闘・ターゲット・HUD 抑止を再利用し、
 * クライアントへは {@link GameMode#ADVENTURE} と飛行不可を投影することで、
 * 自由移動を防ぎつつホットバーアイコン表示と 1〜9 / スクロール選択（{@link ClientHeldItemChangePacket}）を受け付ける。
 */
public final class DeathSpectate {
    private static final int HOTBAR_SIZE = 9;
    private static final int MAX_PARTY_SLOTS = 5;
    private static final int SELF_SLOT = 0;
    private static final int REFRESH_INTERVAL_TICKS = 5;
    private static final double FOLLOW_DISTANCE_SQUARED = 8.0 * 8.0;
    private static final double BEDROCK_FOLLOW_Y_OFFSET = 1.5;

    private static final Tag<Boolean> CLIENT_SPOOF = Tag.Transient("astralrecord:death_spectate_spoof");
    private static final Tag<State> STATE = Tag.Transient("astralrecord:death_spectate_state");
    private static final Tag<ItemStack[]> HOTBAR = Tag.Transient("astralrecord:death_spectate_hotbar");

    private static final class State {
        final Player player;
        final Instance world;
        final Pos anchorPos;
        final boolean originalInvisible;
        final MessageCatalog messages;
        final String language;
        final Function<Player, List<Player>> candidateSource;
        final Entity seat;
        volatile boolean closed;
        volatile boolean seatMounted;
        int activeSlot = SELF_SLOT;
        UUID targetId;
        boolean pendingCameraSend;
        List<UUID> candidateIds = List.of();
        long nextRefreshTick;

        State(Player player, Instance world, Pos anchorPos, boolean originalInvisible,
              MessageCatalog messages, String language, Function<Player, List<Player>> candidateSource) {
            this.player = player;
            this.world = world;
            this.anchorPos = anchorPos;
            this.originalInvisible = originalInvisible;
            this.messages = messages;
            this.language = language;
            this.candidateSource = candidateSource;
            this.seat = new Entity(EntityType.ITEM_DISPLAY);
            this.seat.setNoGravity(true);
            this.seat.updateViewableRule(viewer -> viewer == player);
        }
    }

    private DeathSpectate() {}

    /** {@link GameMode#SPECTATOR} へ切り替える直前に呼び、クライアントへ Spectator が一瞬見えるのを防ぐ。 */
    public static void prepareClientMode(Player player) {
        if (player != null) player.setTag(CLIENT_SPOOF, Boolean.TRUE);
    }

    /** 死亡待ちの視点固定中か返す。 */
    public static boolean active(Player player) {
        return player != null && player.hasTag(STATE);
    }

    /** クライアントへ {@link GameMode#ADVENTURE} として投影すべきか返す。 */
    public static boolean clientAdventureSpoofed(Player player) {
        return player != null && (Boolean.TRUE.equals(player.getTag(CLIENT_SPOOF)) || player.hasTag(STATE));
    }

    /** パケット・移動・更新・終了イベントの監視を登録する。生のパケット処理より先に登録する。 */
    public static void registerPacketGate() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerPacketEvent.class, event -> {
            var player = event.getPlayer();
            var state = player.getTag(STATE);
            if (state == null || state.closed) return;
            switch (event.getPacket()) {
                case ClientHeldItemChangePacket slot -> {
                    event.setCancelled(true);
                    handleSlotSelect(player, state, slot.slot());
                }
                case ClientPlayerActionPacket action -> {
                    event.setCancelled(true);
                    switch (action.status()) {
                        case DROP_ITEM, DROP_ITEM_STACK -> {
                            // クライアント側で先に消えたアイテム表示を戻す。
                            player.getInventory().update(player);
                        }
                        default -> {}
                    }
                }
                case ClientUseItemPacket use -> {
                    event.setCancelled(true);
                    player.sendPacket(new AcknowledgeBlockChangePacket(use.sequence()));
                    player.getInventory().update(player);
                }
                case ClientPlayerBlockPlacementPacket place -> {
                    event.setCancelled(true);
                    player.sendPacket(new AcknowledgeBlockChangePacket(place.sequence()));
                    player.getInventory().update(player);
                }
                case ClientInteractEntityPacket ignored -> event.setCancelled(true);
                case ClientPunchPacket ignored -> event.setCancelled(true);
                case ClientAttackPacket ignored -> event.setCancelled(true);
                case ClientPickItemFromBlockPacket ignored -> event.setCancelled(true);
                case ClientPickItemFromEntityPacket ignored -> event.setCancelled(true);
                default -> {}
            }
        });
        events.addListener(PlayerMoveEvent.class, event -> {
            var player = event.getPlayer();
            var state = player.getTag(STATE);
            if (state == null || state.closed) return;
            Pos expected = state.seat.getInstance() == state.world ? state.seat.getPosition() : state.anchorPos;
            Pos requested = event.getNewPosition();
            if (requested.distanceSquared(expected) > 1.0e-4) {
                event.setNewPosition(expected.withView(requested.yaw(), requested.pitch()));
            }
        });
        events.addListener(PlayerTickEvent.class, event -> tick(event.getPlayer()));
        events.addListener(PlayerGameModeChangeEvent.class, event -> {
            var player = event.getPlayer();
            if (event.getNewGameMode() != GameMode.SPECTATOR && player.hasTag(STATE)) {
                end(player, true);
            }
        });
        events.addListener(RemoveEntityFromInstanceEvent.class, event -> {
            if (event.getEntity() instanceof Player player) {
                var state = player.getTag(STATE);
                if (state != null && event.getInstance() == state.world) end(player, false);
            }
        });
        events.addListener(PlayerDisconnectEvent.class, event -> end(event.getPlayer(), false));
    }

    /** 死亡地点での移動固定とホットバー視点切替を開始する。既に開始済みなら何もしない。 */
    public static void begin(Player player, Instance world, Pos anchorPos,
                             MessageCatalog messages, String language,
                             Function<Player, List<Player>> candidateSource) {
        if (player == null || world == null || anchorPos == null || !player.isOnline()) return;
        if (player.getInstance() != world) return;
        var existing = player.getTag(STATE);
        if (existing != null && !existing.closed && existing.world == world) return;
        if (existing != null) end(player, false);

        boolean originalInvisible = player.isInvisible();
        var state = new State(player, world, anchorPos, originalInvisible,
                messages, language == null ? "ja" : language,
                candidateSource == null ? ignored -> List.of() : candidateSource);
        player.setTag(CLIENT_SPOOF, Boolean.TRUE);
        player.setTag(STATE, state);

        // 既に SPECTATOR へ切り替わっていても確実にクライアントを ADVENTURE + 飛行不可へ揃える。
        player.sendPacket(new ChangeGameStatePacket(
                ChangeGameStatePacket.Reason.CHANGE_GAMEMODE, GameMode.ADVENTURE.ordinal()));
        player.sendPacket(new PlayerAbilitiesPacket((byte) 0, player.getFlyingSpeed(), 0.1f));
        player.setFlying(false);
        player.setAllowFlying(false);
        player.setInvisible(true);

        mountSeat(state, anchorPos);
        List<Player> candidates = refreshCandidates(state, true);
        player.sendPacket(new HeldItemChangePacket((byte) SELF_SLOT));
        if (!candidates.isEmpty() && messages != null) {
            // 観戦中も CombatDisplay がアクションバーで固定 HUD を描くため、チャットへ案内する。
            player.sendMessage(messages.component(state.language, "death_spectate_hint"));
        }
    }

    /** 視点固定・カメラ・ホットバー投影を解除し、座席を取り外す。 */
    public static void end(Player player) {
        end(player, true);
    }

    /** 視点固定を解除する。{@code restoreClient} が false の場合はクライアントへの復元送信を省略する。 */
    public static void end(Player player, boolean restoreClient) {
        if (player == null) return;
        var state = player.getTag(STATE);
        if (state == null) {
            player.removeTag(CLIENT_SPOOF);
            player.removeTag(HOTBAR);
            return;
        }
        state.closed = true;
        player.removeTag(STATE);
        player.removeTag(HOTBAR);
        player.removeTag(CLIENT_SPOOF);

        if (restoreClient && player.isOnline()) {
            try {
                player.stopSpectating();
            } catch (RuntimeException failed) {
                ServerExceptions.report("DeathSpectate#stopSpectating", failed);
            }
        }
        try {
            if (state.seat.getPassengers().contains(player)) {
                state.seat.removePassenger(player);
            }
        } catch (RuntimeException failed) {
            ServerExceptions.report("DeathSpectate#removePassenger", failed);
        }
        try {
            if (state.seat.getInstance() != null && !state.seat.isRemoved()) {
                state.seat.remove();
            }
        } catch (RuntimeException failed) {
            ServerExceptions.report("DeathSpectate#removeSeat", failed);
        }

        if (restoreClient && player.isOnline()) {
            player.setInvisible(state.originalInvisible);
            player.getInventory().update(player);
            player.sendPacket(new HeldItemChangePacket(player.getHeldSlot()));
        }
    }

    /** {@link dev.astralrecord.server.feature.player.hud.HudPlayer} 向けの送信パケット加工。 */
    public static ServerPacket project(Player player, ServerPacket packet) {
        if (packet == null || player == null) return packet;
        if (clientAdventureSpoofed(player)) {
            if (packet instanceof ChangeGameStatePacket state
                    && state.reason() == ChangeGameStatePacket.Reason.CHANGE_GAMEMODE
                    && Math.round(state.value()) == GameMode.SPECTATOR.ordinal()) {
                return new ChangeGameStatePacket(ChangeGameStatePacket.Reason.CHANGE_GAMEMODE, GameMode.ADVENTURE.ordinal());
            }
            if (packet instanceof PlayerAbilitiesPacket abilities) {
                byte flags = (byte) (abilities.flags()
                        & ~(PlayerAbilitiesPacket.FLAG_ALLOW_FLYING | PlayerAbilitiesPacket.FLAG_FLYING));
                if (flags != abilities.flags()) {
                    return new PlayerAbilitiesPacket(flags, abilities.flyingSpeed(), abilities.walkingSpeed());
                }
            }
        }
        ItemStack[] hotbar = player.getTag(HOTBAR);
        return hotbar == null ? packet : HotbarProjection.projectItems(packet, hotbar);
    }

    private static void mountSeat(State state, Pos pos) {
        Player player = state.player;
        if (!state.world.isChunkLoaded(pos)) {
            ServerExceptions.report("DeathSpectate#mountSeat",
                    new IllegalStateException("死亡視点の固定先チャンクが未読込です: " + pos));
            return;
        }
        state.seat.setInstance(state.world, pos).whenComplete((ignored, failure) -> {
            if (failure != null) {
                ServerExceptions.report("DeathSpectate#mountSeat", failure);
                return;
            }
            if (state.closed || !player.isOnline() || player.getTag(STATE) != state
                    || player.getInstance() != state.world) {
                if (!state.seat.isRemoved()) state.seat.remove();
                return;
            }
            try {
                state.seat.addPassenger(player);
                state.seatMounted = true;
            } catch (RuntimeException failed) {
                ServerExceptions.report("DeathSpectate#addPassenger", failed);
            }
        });
    }

    private static void tick(Player player) {
        var state = player.getTag(STATE);
        if (state == null || state.closed) return;
        if (!player.isOnline() || player.getInstance() != state.world || player.getGameMode() != GameMode.SPECTATOR) {
            end(player, player.isOnline());
            return;
        }
        long now = player.getAliveTicks();
        if (state.targetId != null) {
            Player target = findCandidate(state, state.targetId);
            if (target == null) {
                switchToSelf(player, state, "death_spectate_target_lost");
            } else {
                Pos followPos = followPosition(player, target);
                if (state.seat.getInstance() == state.world
                        && state.seat.getPosition().distanceSquared(followPos) > FOLLOW_DISTANCE_SQUARED) {
                    ServerExceptions.observe("DeathSpectate#followSeat", state.seat.teleport(followPos));
                }
                if (state.pendingCameraSend && target.getViewers().contains(player)) {
                    state.pendingCameraSend = false;
                    player.spectate(target);
                }
            }
        }
        if (now >= state.nextRefreshTick) {
            state.nextRefreshTick = now + REFRESH_INTERVAL_TICKS;
            refreshCandidates(state, false);
        }
    }

    private static void handleSlotSelect(Player player, State state, int slot) {
        if (slot == SELF_SLOT) {
            if (state.activeSlot != SELF_SLOT || state.targetId != null) {
                switchToSelf(player, state, "death_spectate_viewing_self");
                GuiSound.SELECT.play(player);
            }
            return;
        }
        int candidateIndex = slot - 1;
        if (candidateIndex < 0 || candidateIndex >= state.candidateIds.size()) {
            player.sendPacket(new HeldItemChangePacket((byte) state.activeSlot));
            return;
        }
        UUID desiredId = state.candidateIds.get(candidateIndex);
        Player target = findCandidate(state, desiredId);
        if (target == null) {
            refreshCandidates(state, true);
            player.sendPacket(new HeldItemChangePacket((byte) state.activeSlot));
            return;
        }
        if (desiredId.equals(state.targetId) && state.activeSlot == slot) return;

        state.activeSlot = slot;
        state.targetId = desiredId;
        Pos followPos = followPosition(player, target);
        if (state.seat.getInstance() == state.world
                && state.seat.getPosition().distanceSquared(followPos) > FOLLOW_DISTANCE_SQUARED) {
            ServerExceptions.observe("DeathSpectate#switchSeat", state.seat.teleport(followPos));
        }
        if (target.getViewers().contains(player)) {
            state.pendingCameraSend = false;
            player.spectate(target);
        } else {
            // 遠方のパーティメンバーをクライアントが読み込んでからカメラを切り替える。
            state.pendingCameraSend = true;
        }
        GuiSound.SELECT.play(player);
        if (state.messages != null) {
            player.sendMessage(state.messages.component(state.language, "death_spectate_viewing_member",
                    Component.text(target.getUsername())));
        }
    }

    private static void switchToSelf(Player player, State state, String messageKey) {
        state.activeSlot = SELF_SLOT;
        state.targetId = null;
        state.pendingCameraSend = false;
        player.stopSpectating();
        if (state.seat.getInstance() == state.world
                && state.seat.getPosition().distanceSquared(state.anchorPos) > 1.0e-4) {
            ServerExceptions.observe("DeathSpectate#returnSeat", state.seat.teleport(state.anchorPos));
        }
        player.sendPacket(new HeldItemChangePacket((byte) SELF_SLOT));
        if (state.messages != null && messageKey != null) {
            player.sendMessage(state.messages.component(state.language, messageKey));
        }
    }

    private static List<Player> refreshCandidates(State state, boolean forceSend) {
        Player player = state.player;
        List<Player> candidates = validCandidates(player, state.world, state.candidateSource);
        List<UUID> ids = candidates.stream().map(Player::getUuid).toList();
        if (!forceSend && ids.equals(state.candidateIds)) return candidates;

        state.candidateIds = ids;
        if (state.targetId != null) {
            int newIndex = ids.indexOf(state.targetId);
            if (newIndex >= 0) {
                state.activeSlot = newIndex + 1;
                player.sendPacket(new HeldItemChangePacket((byte) state.activeSlot));
            } else {
                switchToSelf(player, state, "death_spectate_target_lost");
            }
        }

        ItemStack[] items = new ItemStack[HOTBAR_SIZE];
        Component selfName = state.messages == null
                ? Component.text("死亡地点")
                : state.messages.component(state.language, "death_spectate_self");
        items[SELF_SLOT] = ItemStack.builder(Material.COMPASS)
                .customName(selfName.decoration(TextDecoration.ITALIC, false))
                .build();
        for (int i = 0; i < candidates.size(); i++) {
            Player member = candidates.get(i);
            Component name = state.messages == null
                    ? Component.text(member.getUsername())
                    : state.messages.component(state.language, "death_spectate_member",
                            Component.text(member.getUsername()));
            ItemStack head = InventoryMenusPaperArt.head(member,
                    ItemStack.builder(Material.PLAYER_HEAD)
                            .customName(name.decoration(TextDecoration.ITALIC, false))
                            .build());
            items[i + 1] = head;
        }
        for (int slot = candidates.size() + 1; slot < HOTBAR_SIZE; slot++) {
            items[slot] = ItemStack.AIR;
        }

        ItemStack[] previous = player.getTag(HOTBAR);
        player.setTag(HOTBAR, items);
        for (int slot = 0; slot < HOTBAR_SIZE; slot++) {
            if (!forceSend && previous != null && Objects.equals(previous[slot], items[slot])) continue;
            int wireSlot = PlayerInventoryUtils.convertMinestomSlotToPlayerInventorySlot(slot);
            player.sendPacket(new SetPlayerInventorySlotPacket(wireSlot, items[slot]));
        }
        return candidates;
    }

    private static List<Player> validCandidates(Player viewer, Instance world,
                                                Function<Player, List<Player>> candidateSource) {
        List<Player> raw;
        try {
            raw = candidateSource.apply(viewer);
        } catch (RuntimeException failed) {
            ServerExceptions.report("DeathSpectate#candidates", failed);
            return List.of();
        }
        if (raw == null || raw.isEmpty()) return List.of();
        var result = new ArrayList<Player>(MAX_PARTY_SLOTS);
        for (Player candidate : raw) {
            if (isSpectatable(viewer, world, candidate)) {
                result.add(candidate);
                if (result.size() >= MAX_PARTY_SLOTS) break;
            }
        }
        return result;
    }

    private static Player findCandidate(State state, UUID targetId) {
        if (targetId == null) return null;
        Player target = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(targetId);
        if (!isSpectatable(state.player, state.world, target)) return null;
        return state.candidateIds.contains(targetId) ? target : null;
    }

    private static boolean isSpectatable(Player viewer, Instance world, Player candidate) {
        return candidate != null
                && candidate != viewer
                && candidate.isOnline()
                && !candidate.isRemoved()
                && !candidate.isDead()
                && candidate.getInstance() == world
                && candidate.getGameMode() != GameMode.SPECTATOR;
    }

    private static Pos followPosition(Player viewer, Player target) {
        Pos pos = target.getPosition();
        return BedrockInventoryBridge.isBedrock(viewer) ? pos.add(0, BEDROCK_FOLLOW_Y_OFFSET, 0) : pos;
    }
}
