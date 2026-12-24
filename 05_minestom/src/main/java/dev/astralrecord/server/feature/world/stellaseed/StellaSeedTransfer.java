package dev.astralrecord.server.feature.world.stellaseed;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.kyori.adventure.key.Key;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.attribute.AttributeModifier;
import net.minestom.server.entity.attribute.AttributeOperation;
import net.minestom.server.event.player.PlayerCommandEvent;
import net.minestom.server.event.player.PlayerDeathEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerMoveEvent;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.client.play.ClientAttackPacket;
import net.minestom.server.network.packet.client.play.ClientClickWindowPacket;
import net.minestom.server.network.packet.client.play.ClientClickWindowButtonPacket;
import net.minestom.server.network.packet.client.play.ClientCreativeInventoryActionPacket;
import net.minestom.server.network.packet.client.play.ClientHeldItemChangePacket;
import net.minestom.server.network.packet.client.play.ClientInputPacket;
import net.minestom.server.network.packet.client.play.ClientInteractEntityPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerActionPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerBlockPlacementPacket;
import net.minestom.server.network.packet.client.play.ClientPunchPacket;
import net.minestom.server.network.packet.client.play.ClientUseItemPacket;
import net.minestom.server.network.packet.server.play.AcknowledgeBlockChangePacket;
import net.minestom.server.network.packet.server.play.HeldItemChangePacket;

/** 生成開始から WorldTransfer が着地を確認するまで、一人につき一件だけ操作を保留する。 */
public final class StellaSeedTransfer {
    private static final Map<Player, StellaSeedTransfer> pending = new ConcurrentHashMap<>();
    private static final Key FREEZE_SPEED_KEY = Key.key("astralrecord", "stella_transfer_freeze_speed");
    private static final Key FREEZE_JUMP_KEY = Key.key("astralrecord", "stella_transfer_freeze_jump");
    private static final AttributeModifier FREEZE_SPEED =
            new AttributeModifier(FREEZE_SPEED_KEY, -1.0, AttributeOperation.ADD_MULTIPLIED_TOTAL);
    private static final AttributeModifier FREEZE_JUMP =
            new AttributeModifier(FREEZE_JUMP_KEY, -1.0, AttributeOperation.ADD_MULTIPLIED_TOTAL);
    private static final double PERMITTED_DRIFT_SQ = 1.0;
    private static final double CLAMP_DRIFT_SQ = 0.65 * 0.65;
    private final Player player;
    private final PlayerSessions sessions;
    private final PlayerSessions.Session session;
    private final MessageCatalog messages;
    private final long characterGeneration;
    private final UUID owner;
    private final Instance source;
    private final Pos anchor;
    private final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
    private final Consumer<Boolean> cleanup;
    private volatile Instance destination;

    private StellaSeedTransfer(Player player, PlayerSessions sessions, PlayerSessions.Session session,
                               MessageCatalog messages, UUID owner, Consumer<Boolean> cleanup) {
        this.player = player;
        this.sessions = sessions;
        this.session = session;
        this.messages = messages;
        this.characterGeneration = session.characterGeneration;
        this.owner = owner;
        this.source = player.getInstance();
        this.anchor = player.getPosition();
        this.cleanup = cleanup;
    }

    static StellaSeedTransfer begin(Player player, PlayerSessions sessions, MessageCatalog messages,
                                    UUID owner, Consumer<Boolean> cleanup) {
        PlayerSessions.Session session = sessions.get(player);
        if (session == null || !sessions.worldManagementReady(player) || player.isDead() || !player.isOnline()
                || player.getInstance() == null) return null;
        var reservation = new StellaSeedTransfer(player, sessions, session, messages, owner, cleanup);
        if (pending.putIfAbsent(player, reservation) != null) return null;
        reservation.session.attackInput.take();
        applyFreeze(player);
        return reservation;
    }

    /** 移動速度・ジャンプ力を 0 に固定し、毎 tick の強制テレポート戻しによるカクつきを防ぐ。 */
    private static void applyFreeze(Player player) {
        if (player == null || !player.isOnline()) return;
        var speed = player.getAttribute(Attribute.MOVEMENT_SPEED);
        speed.removeModifier(FREEZE_SPEED_KEY);
        speed.addModifier(FREEZE_SPEED);
        var jump = player.getAttribute(Attribute.JUMP_STRENGTH);
        jump.removeModifier(FREEZE_JUMP_KEY);
        jump.addModifier(FREEZE_JUMP);
    }

    private static void releaseFreeze(Player player) {
        if (player == null) return;
        player.getAttribute(Attribute.MOVEMENT_SPEED).removeModifier(FREEZE_SPEED_KEY);
        player.getAttribute(Attribute.JUMP_STRENGTH).removeModifier(FREEZE_JUMP_KEY);
    }

    public static boolean isLoading(Player player) {
        return player != null && pending.containsKey(player);
    }

    long characterGeneration() {
        return characterGeneration;
    }

    private boolean current() {
        return pending.get(player) == this && player.isOnline() && !player.isDead()
                && sessions.isCurrent(player, session) && session.characterGeneration == characterGeneration
                && sessions.worldManagementReady(player);
    }

    boolean permitted() {
        return current() && player.getInstance() == source && anchor.distanceSquared(player.getPosition()) < PERMITTED_DRIFT_SQ
                && System.nanoTime() - deadline < 0;
    }

    boolean arrived(Instance target) {
        return current() && player.getInstance() == target;
    }

    void move(Instance target, Supplier<CompletableFuture<Void>> request, Runnable onArrival) {
        if (!permitted()) {
            finish(false);
            return;
        }
        destination = target;
        try {
            request.get().whenComplete((ignored, failure) -> {
                Throwable cause = failure instanceof CompletionException ce && ce.getCause() != null
                        ? ce.getCause() : failure;
                boolean cancelled = cause instanceof CancellationException;
                if (cause != null && !cancelled) {
                    ServerExceptions.report("StellaSeedTransfer#move:" + player.getUuid(), cause);
                }
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    boolean arrived = failure == null && arrived(target);
                    if (finish(arrived)) {
                        if (arrived) {
                            onArrival.run();
                        } else if (cause != null && !cancelled && player.isOnline()) {
                            messages.sendSystemOrDefault(player, sessions.language(player),
                                    "stellaseed_transfer_failed",
                                    "&c移動に失敗しました。時間をおいてもう一度お試しください。");
                        }
                    }
                });
            });
        } catch (RuntimeException failure) {
            finish(false);
            ServerExceptions.report("StellaSeedTransfer#request:" + player.getUuid(), failure);
        }
    }

    boolean finish(boolean success) {
        if (!pending.remove(player, this)) return false;
        releaseFreeze(player);
        if (!success && player.isOnline()) player.clearTitle();
        cleanup.accept(success);
        return true;
    }

    static void tick() {
        for (var move : pending.values()) {
            Instance instance = move.player.getInstance();
            if (!move.current() || (instance != move.source && instance != move.destination)) {
                move.finish(false);
            } else if (System.nanoTime() - move.deadline >= 0 && move.finish(false)) {
                move.messages.sendSystemOrDefault(move.player, move.sessions.language(move.player),
                        "stellaseed_transfer_timeout",
                        "&c読み込みに時間がかかったため、移動を中止しました。");
            }
        }
    }

    static void cancelOwner(UUID owner) {
        for (var move : List.copyOf(pending.values())) {
            if (move.owner.equals(owner)) move.finish(false);
        }
    }

    static void close() {
        for (var move : List.copyOf(pending.values())) move.finish(false);
    }

    private static void cancel(Player player) {
        var move = pending.get(player);
        if (move != null) move.finish(false);
    }

    /** 攻撃やアクションリングが入力を解釈する前に登録する。視点とチャットは制限しない。 */
    static void registerPacketGate() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerDisconnectEvent.class, e -> cancel(e.getPlayer()));
        events.addListener(PlayerDeathEvent.class, e -> cancel(e.getPlayer()));
        events.addListener(PlayerCommandEvent.class, e -> {
            if (isLoading(e.getPlayer())) e.setCancelled(true);
        });
        events.addListener(PlayerMoveEvent.class, e -> {
            var move = pending.get(e.getPlayer());
            if (move == null || e.isCancelled()) return;
            // 移動速度・ジャンプ力 0 で静止しているため微小揺れでは補正せず、大きくずれた場合だけ引き戻す。
            if (move.player.getInstance() == move.source && move.destination != move.source
                    && move.anchor.distanceSquared(e.getNewPosition()) > CLAMP_DRIFT_SQ) {
                e.setNewPosition(move.anchor.withView(e.getNewPosition()));
            }
        });
        events.addListener(PlayerPacketEvent.class, event -> {
            Player player = event.getPlayer();
            if (event.isCancelled() || !isLoading(player)) return;
            switch (event.getPacket()) {
                case ClientClickWindowPacket ignored -> {
                    event.setCancelled(true);
                    player.getInventory().update(player);
                    if (player.getOpenInventory() != null) player.getOpenInventory().update(player);
                }
                case ClientClickWindowButtonPacket ignored -> event.setCancelled(true);
                case ClientCreativeInventoryActionPacket ignored -> {
                    event.setCancelled(true);
                    player.getInventory().update(player);
                }
                case ClientAttackPacket ignored -> event.setCancelled(true);
                case ClientPunchPacket ignored -> event.setCancelled(true);
                case ClientInteractEntityPacket ignored -> event.setCancelled(true);
                case ClientInputPacket ignored -> event.setCancelled(true);
                case ClientHeldItemChangePacket ignored -> {
                    event.setCancelled(true);
                    player.sendPacket(new HeldItemChangePacket(player.getHeldSlot()));
                }
                case ClientPlayerActionPacket action -> {
                    event.setCancelled(true);
                    player.sendPacket(new AcknowledgeBlockChangePacket(action.sequence()));
                    switch (action.status()) {
                        case DROP_ITEM, DROP_ITEM_STACK, SWAP_ITEM_HAND -> player.getInventory().update(player);
                        default -> {}
                    }
                }
                case ClientUseItemPacket use -> {
                    event.setCancelled(true);
                    player.sendPacket(new AcknowledgeBlockChangePacket(use.sequence()));
                }
                case ClientPlayerBlockPlacementPacket place -> {
                    event.setCancelled(true);
                    player.sendPacket(new AcknowledgeBlockChangePacket(place.sequence()));
                }
                default -> {}
            }
        });
    }
}
