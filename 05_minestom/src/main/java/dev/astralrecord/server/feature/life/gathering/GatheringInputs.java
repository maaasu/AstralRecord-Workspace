package dev.astralrecord.server.feature.life.gathering;

import dev.astralrecord.server.feature.life.gathering.GatheringPlacements.Site;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.collision.CollisionUtils;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.EventListener;
import net.minestom.server.event.GlobalEventHandler;
import net.minestom.server.event.player.PlayerBlockBreakEvent;
import net.minestom.server.event.player.PlayerBlockInteractEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import net.minestom.server.network.packet.client.play.ClientPlayerActionPacket;
import net.minestom.server.network.packet.client.play.ClientPunchPacket;
import net.minestom.server.network.packet.server.play.AcknowledgeBlockChangePacket;
import net.minestom.server.network.packet.server.play.BlockChangePacket;

final class GatheringInputs implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(GatheringInputs.class.getName());
    private static final double REACH = 6.0;
    private static final double RADIUS = 0.9;
    private static final BoundingBox POINT = new BoundingBox(0, 0, 0);

    private final Gatherings gatherings;
    private final BiConsumer<Player, Runnable> authorizePlacement;
    private final Map<UUID, Long> lastRemoval = new ConcurrentHashMap<>();
    private final EventListener<PlayerBlockInteractEvent> place =
            EventListener.of(PlayerBlockInteractEvent.class, this::place);
    private final EventListener<PlayerBlockBreakEvent> breakBlock =
            EventListener.of(PlayerBlockBreakEvent.class, this::breakBlock);
    private final EventListener<PlayerPacketEvent> packet =
            EventListener.of(PlayerPacketEvent.class, this::packet);
    private final EventListener<PlayerDisconnectEvent> disconnect =
            EventListener.of(PlayerDisconnectEvent.class, this::disconnect);
    private GlobalEventHandler events;

    GatheringInputs(Gatherings gatherings, BiConsumer<Player, Runnable> authorizePlacement) {
        this.gatherings = gatherings;
        this.authorizePlacement = authorizePlacement;
    }

    void register(GlobalEventHandler events) {
        this.events = events;
        events.addListener(place).addListener(breakBlock).addListener(packet).addListener(disconnect);
    }

    private void disconnect(PlayerDisconnectEvent event) {
        lastRemoval.remove(event.getPlayer().getUuid());
        gatherings.previewStop(event.getPlayer());
    }

    private void place(PlayerBlockInteractEvent event) {
        Player player = event.getPlayer();
        var input = new Input(player, event.getInstance(), event.getHand());
        String id = input.item().getTag(Gatherings.SPAWNER_ITEM);
        if (id == null || event.isCancelled()) return;
        event.setCancelled(true);
        event.setBlockingItemUse(true);
        if (!gatherings.canManageTools(player) || player.getGameMode() == GameMode.SPECTATOR) {
            gatherings.tell(player, "P_5719");
            return;
        }
        Instance instance = input.instance();
        Point clicked = event.getBlockPosition();
        Block clickedBlock = event.getBlock();
        var normal = event.getBlockFace().toDirection();
        var pos = clicked.add(normal.normalX(), normal.normalY(), normal.normalZ());
        Site site = gatherings.site(instance, pos);
        Block previous = loadedBlock(instance, pos);
        if (previous != null) player.sendPacket(new BlockChangePacket(pos, previous));
        if (site == null || previous == null || !previous.replaceable() || previous.liquid()
                || gatherings.placementAt(site) != null) {
            gatherings.tell(player, "P_5711", gatherings.spawnerName(id));
            return;
        }
        authorizePlacement.accept(player, () -> {
            if (!input.current() || !gatherings.canManageTools(player) || !input.samePose()
                    || !clickedBlock.equals(loadedBlock(instance, clicked))
                    || !previous.equals(loadedBlock(instance, pos))) return;
            try {
                String result = gatherings.place(id, site) ? "P_5709" : "P_5711";
                gatherings.tell(player, result, gatherings.spawnerName(id));
            } catch (IOException failure) {
                saveFailed(player, failure);
            }
        });
    }

    private void breakBlock(PlayerBlockBreakEvent event) {
        if (event.isCancelled()) return;
        Player player = event.getPlayer();
        Instance instance = event.getInstance();
        Point position = event.getBlockPosition();
        Site site = gatherings.placementAt(gatherings.site(instance, position));
        if (site == null) return;
        event.setCancelled(true);
        if (!gatherings.canManageTools(player)) {
            gatherings.tell(player, "P_5719");
            return;
        }
        var input = new Input(player, instance, PlayerHand.MAIN);
        Block previous = event.getBlock();
        remove(input, site, () -> input.samePose() && previous.equals(loadedBlock(instance, position)));
    }

    private void packet(PlayerPacketEvent event) {
        if (event.isCancelled()) return;
        Player player = event.getPlayer();
        Instance instance = player.getInstance();
        if (instance == null || player.getGameMode() == GameMode.SPECTATOR) return;
        boolean placement = gatherings.canRemoveBySight(player);
        ClientPlayerActionPacket block = event.getPacket() instanceof ClientPlayerActionPacket action ? action : null;
        if (block == null && !(event.getPacket() instanceof ClientPunchPacket)) return;
        if (block != null && switch (block.status()) {
            case STARTED_DIGGING, FINISHED_DIGGING, CANCELLED_DIGGING, CHANGED_DIGGING_DIRECTION -> false;
            default -> true;
        }) return;
        if (!placement) {
            boolean claimed = block == null || block.status() == ClientPlayerActionPacket.Status.STARTED_DIGGING
                    ? gatherings.previewStart(player) : gatherings.previewMining(player);
            if (!claimed) return;
            event.setCancelled(true);
            if (block != null) {
                if (player.getPosition().distanceSquared(block.blockPosition()) <= 64d) {
                    Block original = loadedBlock(instance, block.blockPosition());
                    if (original != null) player.sendPacket(new BlockChangePacket(block.blockPosition(), original));
                }
                player.sendPacket(new AcknowledgeBlockChangePacket(block.sequence()));
            }
            return;
        }
        Site site = target(player, instance);
        long tick = player.getAliveTicks();
        Long previous = lastRemoval.get(player.getUuid());
        boolean duplicate = previous != null && tick - previous <= 1;
        if (site == null && !duplicate) return;
        event.setCancelled(true);
        if (block != null) {
            Block original = loadedBlock(instance, block.blockPosition());
            if (original != null) player.sendPacket(new BlockChangePacket(block.blockPosition(), original));
            player.sendPacket(new AcknowledgeBlockChangePacket(block.sequence()));
        }
        if (!duplicate && site != null
                && (block == null || block.status() == ClientPlayerActionPacket.Status.STARTED_DIGGING))
            remove(new Input(player, instance, PlayerHand.MAIN), site,
                    () -> gatherings.canRemoveBySight(player) && target(player, instance) == site);
    }

    private static Block loadedBlock(Instance instance, Point position) {
        var dimension = instance.getCachedDimensionType();
        if (position.blockY() < dimension.minY() || position.blockY() >= dimension.maxY()) return null;
        var chunk = instance.getChunkAt(position);
        if (chunk == null) return null;
        chunk.lockReadLock();
        try {
            return chunk.isLoaded() ? chunk.getBlock(position) : null;
        } finally {
            chunk.unlockReadLock();
        }
    }

    private Site target(Player player, Instance instance) {
        var sites = gatherings.sites(instance);
        if (sites.isEmpty()) return null;
        Pos eye = player.getPosition().add(0, player.getEyeHeight(), 0);
        var chunk = instance.getChunkAt(eye);
        if (chunk == null || !chunk.isLoaded()) return null;
        var direction = eye.direction();
        var trace = CollisionUtils.handlePhysics(instance, chunk, POINT, eye, direction.mul(REACH), null, true);
        double nearest = trace.hasCollision() ? eye.distance(trace.newPosition()) : REACH;
        Site selected = null;
        for (Site site : sites) {
            var offset = site.center().add(0, 0.75, 0).sub(eye);
            double along = direction.dot(offset);
            double discriminant = along * along - offset.lengthSquared() + RADIUS * RADIUS;
            if (discriminant < 0) continue;
            double chord = Math.sqrt(discriminant);
            double entry = Math.max(0, along - chord);
            if (along + chord >= 0 && entry <= nearest) {
                nearest = entry;
                selected = site;
            }
        }
        return selected;
    }

    private void remove(Input input, Site site, BooleanSupplier stillTargeted) {
        Player player = input.player();
        authorizePlacement.accept(player, () -> {
            if (!input.current() || !gatherings.canManageTools(player) || !stillTargeted.getAsBoolean()) return;
            try {
                if (gatherings.remove(site)) {
                    lastRemoval.put(player.getUuid(), player.getAliveTicks());
                    gatherings.tell(player, "P_5710");
                }
            } catch (IOException failure) {
                saveFailed(player, failure);
            }
        });
    }

    private record Input(Player player, Instance instance, PlayerHand hand, int slot, ItemStack item, Pos pose) {
        Input(Player player, Instance instance, PlayerHand hand) {
            this(player, instance, hand, player.getHeldSlot(), player.getItemInHand(hand), player.getPosition());
        }

        boolean current() {
            return player.isOnline() && player.getInstance() == instance && player.getGameMode() != GameMode.SPECTATOR
                    && (hand != PlayerHand.MAIN || player.getHeldSlot() == slot)
                    && item.equals(player.getItemInHand(hand));
        }

        boolean samePose() {
            return pose.equals(player.getPosition());
        }
    }

    private void saveFailed(Player player, IOException failure) {
        gatherings.tell(player, "gathering_save_failed");
        LOG.log(System.Logger.Level.WARNING, "採集スポナー配置を保存できませんでした", failure);
    }

    @Override
    public void close() {
        events.removeListener(place).removeListener(breakBlock).removeListener(packet).removeListener(disconnect);
        lastRemoval.clear();
    }
}
