package dev.astralrecord.server.feature.life.fishing;

import dev.astralrecord.server.feature.life.fishing.service.FishingCastController;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.network.packet.client.ClientPacket;
import net.minestom.server.network.packet.client.play.ClientAttackPacket;
import net.minestom.server.network.packet.client.play.ClientInteractEntityPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerActionPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerBlockPlacementPacket;
import net.minestom.server.network.packet.client.play.ClientPunchPacket;
import net.minestom.server.network.packet.client.play.ClientUseItemPacket;
import net.minestom.server.network.packet.server.play.AcknowledgeBlockChangePacket;
import dev.astralrecord.server.feature.combat.AttackActions;

/** 通常攻撃の手前で、釣りが所有する入力だけを処理する。独立イベントを後掛けしない。 */
public final class FishingPacketGate {
    public interface Casts {
        boolean reserves(Player player);
        boolean ownsRightClick(Player player);
        boolean right(Player player);
        boolean left(Player player);
        void cancel(Player player);
    }

    private static final class Gesture {
        public long left = Long.MIN_VALUE, right = Long.MIN_VALUE;
        public final LinkedHashSet<Integer> rightSequences = new LinkedHashSet<>();

        public void right(long tick, int sequence) {
            right = tick;
            rememberRightSequence(sequence);
        }
        public void rememberRightSequence(int sequence) {
            if (sequence < 0) return;
            rightSequences.add(sequence);
            while (rightSequences.size() > 16) rightSequences.removeFirst();
        }
    }

    private final Casts casts;
    private final Predicate<Player> hasPriorityInteraction;
    private final Map<Player, Gesture> gestures = new ConcurrentHashMap<>();
    private volatile boolean closed;

    public FishingPacketGate(FishingCastController casts, Predicate<Player> hasPriorityInteraction) {
        this(new Casts() {
            public boolean reserves(Player player) { return casts.reservesInput(player); }
            public boolean ownsRightClick(Player player) { return casts.ownsRightClick(player); }
            public boolean right(Player player) { return casts.rightClick(player); }
            public boolean left(Player player) { return casts.leftClick(player); }
            public void cancel(Player player) { casts.cancel(player); }
        }, hasPriorityInteraction);
    }

    public FishingPacketGate(Casts casts, Predicate<Player> hasPriorityInteraction) {
        this.casts = Objects.requireNonNull(casts);
        this.hasPriorityInteraction = Objects.requireNonNull(hasPriorityInteraction);
    }

    public boolean intercept(PlayerPacketEvent event) {
        if (event.isCancelled()) return true;
        var player = event.getPlayer();
        var packet = event.getPacket();
        try {
            if (!claim(player, packet, player.getAliveTicks())) return false;
        } catch (RuntimeException failure) {
            event.setCancelled(true);
            throw failure;
        }
        event.setCancelled(true);
        if (packet instanceof ClientPlayerActionPacket action && player.getInstance() != null)
            AttackActions.restoreBlock(player, player.getInstance(), action);
        else if (packet instanceof ClientUseItemPacket use)
            player.sendPacket(new AcknowledgeBlockChangePacket(use.sequence()));
        else if (packet instanceof ClientPlayerBlockPlacementPacket place)
            player.sendPacket(new AcknowledgeBlockChangePacket(place.sequence()));
        return true;
    }

    public boolean claim(Player player, ClientPacket packet, long tick) {
        if (closed) return false;
        return switch (packet) {
            case ClientPunchPacket ignored -> left(player, tick, true);
            case ClientAttackPacket ignored -> left(player, tick, true);
            case ClientPlayerActionPacket action -> switch (action.status()) {
                case STARTED_DIGGING -> left(player, tick, true);
                case CHANGED_DIGGING_DIRECTION, FINISHED_DIGGING, CANCELLED_DIGGING -> left(player, tick, false);
                default -> false;
            };
            case ClientUseItemPacket use when use.hand() == PlayerHand.MAIN -> right(player,tick,use.sequence(),false);
            case ClientPlayerBlockPlacementPacket place when place.hand() == PlayerHand.MAIN ->
                    right(player,tick,place.sequence(),false);
            case ClientInteractEntityPacket interaction when interaction.hand() == PlayerHand.MAIN ->
                    right(player,tick,-1,true);
            default -> false;
        };
    }

    private boolean left(Player player,long tick,boolean trigger) {
        var gesture = gestures.get(player);
        if (gesture != null && gesture.left == tick) return true;
        if (!casts.reserves(player)) return false;
        if (!trigger) return true;
        if (gesture == null) gesture = gestures.computeIfAbsent(player, ignored -> new Gesture());
        gesture.left = tick;
        casts.left(player);
        return true;
    }

    private boolean right(Player player,long tick,int sequence,boolean entity) {
        var gesture = gestures.get(player);
        if (gesture != null && (gesture.right == tick
                || sequence >= 0 && gesture.rightSequences.contains(sequence))) {
            gesture.rememberRightSequence(sequence);
            return true;
        }
        if (entity) {
            if (!casts.reserves(player)) return false;
        } else if (!casts.ownsRightClick(player) && hasPriorityInteraction.test(player)) return false;
        try {
            if (!casts.right(player)) return false;
        } catch (RuntimeException failure) {
            gestures.computeIfAbsent(player, ignored -> new Gesture()).right(tick,sequence);
            throw failure;
        }
        if (gesture == null) gesture = gestures.computeIfAbsent(player, ignored -> new Gesture());
        gesture.right(tick,sequence);
        return true;
    }

    public void reset(Player player) {
        gestures.remove(player);
        if (!closed) casts.cancel(player);
    }

    public void close() {
        closed = true;
        gestures.clear();
    }
}
