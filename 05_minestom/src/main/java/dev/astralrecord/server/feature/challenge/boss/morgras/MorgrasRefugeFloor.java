package dev.astralrecord.server.feature.challenge.boss.morgras;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.BlockChangePacket;

public final class MorgrasRefugeFloor implements AutoCloseable {
    private record View(MorgrasRefugeExposure.Viewer id, Map<MorgrasRefugeExposure.Tile, Long> painted) {}
    private final Instance world;
    private final MorgrasChunkReceipts receipts;
    private final Map<Player,View> views = new IdentityHashMap<>();
    private final Set<MorgrasRefugeExposure.Tile> tiles;
    private final MorgrasRefugeExposure exposure;
    private final long start;
    private boolean closed;

    public MorgrasRefugeFloor(Instance world, MorgrasChunkReceipts receipts, Set<MorgrasRefugeExposure.Tile> tiles,
                       List<Player> admitted, long start) {
        this.world = world;
        this.receipts = receipts;
        this.tiles = Set.copyOf(tiles);
        this.start = start;
        for (var player : admitted) if (present(player))
            views.putIfAbsent(player, new View(new MorgrasRefugeExposure.Viewer(
                    player.getUuid(), UUID.randomUUID()), new HashMap<>()));
        exposure = new MorgrasRefugeExposure(this.tiles,
                views.values().stream().map(View::id).collect(java.util.stream.Collectors.toUnmodifiableSet()));
    }

    public void sync(List<Player> players, long tick) {
        if (closed || tick < start) return;
        var now = java.util.Collections.newSetFromMap(new IdentityHashMap<Player, Boolean>());
        now.addAll(players);
        views.entrySet().removeIf(e -> {
            if (now.contains(e.getKey()) && present(e.getKey())) return false;
            restore(e.getKey(), e.getValue());
            return true;
        });
        exposure.retainPresent(views.values().stream().map(View::id).collect(java.util.stream.Collectors.toUnmodifiableSet()));
        views.forEach((player, view) -> draw(player, view, tick));
    }

    public boolean canHit(Player p, long tick, Predicate<MorgrasRefugeExposure.Tile> escapeTileStillWalkable) {
        var view = views.get(p);
        if (closed || view == null || !present(p)) return false;
        var point = p.getPosition();
        var feet = new MorgrasRefugeExposure.Tile(point.blockX(), point.blockY(), point.blockZ());
        return exposure.canBeHit(view.id(), feet, tick, escapeTileStillWalkable, tile -> current(p, view, tile));
    }

    private void draw(Player player, View view, long tick) {
        var invalid = view.painted().keySet().stream().filter(tile -> !current(player, view, tile)).toList();
        for (var tile : invalid) {
            exposure.forgetChunk(view.id(), tile.x() >> 4, tile.z() >> 4, tick);
            view.painted().keySet().removeIf(painted -> painted.chunk(tile.x() >> 4, tile.z() >> 4));
        }
        var stages = new HashMap<MorgrasRefugeExposure.Tile,Long>();
        var packets = new ArrayList<SendablePacket>();
        boolean refresh = (tick - start) % 20 == 0;
        for (var tile : tiles) {
            var at = at(tile);
            long revision = receipts.revision(player, world, tile.x() >> 4, tile.z() >> 4);
            if (revision == 0 || !world.isChunkLoaded(at) || !refresh && view.painted().containsKey(tile)) continue;
            packets.add(new BlockChangePacket(at, Block.SEA_LANTERN));
            stages.put(tile, revision);
        }
        try {
            if (!packets.isEmpty()) player.sendPackets(packets);
            var confirmed = new HashSet<MorgrasRefugeExposure.Tile>();
            for (var e : stages.entrySet()) {
                var tile = e.getKey();
                if (receipts.revision(player, world, tile.x() >> 4, tile.z() >> 4) == e.getValue()) {
                    view.painted().put(tile, e.getValue());
                    confirmed.add(tile);
                } else {
                    exposure.forgetChunk(view.id(), tile.x() >> 4, tile.z() >> 4, tick);
                    view.painted().keySet().removeIf(painted -> painted.chunk(tile.x() >> 4, tile.z() >> 4));
                    confirmed.removeIf(painted -> painted.chunk(tile.x() >> 4, tile.z() >> 4));
                }
            }
            exposure.floorSent(view.id(), confirmed, tick);
        } catch (RuntimeException failed) {
            // We cannot assume partial sends; restart the warning window for every known tile.
            for (var tile : view.painted().keySet()) exposure.forgetChunk(view.id(), tile.x() >> 4, tile.z() >> 4, tick);
            view.painted().clear();
        }
    }

    private boolean current(Player player, View view, MorgrasRefugeExposure.Tile tile) {
        long revision = receipts.revision(player, world, tile.x() >> 4, tile.z() >> 4);
        return revision > 0 && world.isChunkLoaded(at(tile)) && revision == view.painted().getOrDefault(tile,0L);
    }

    private boolean present(Player player) {
        return player.isOnline() && !player.isRemoved() && !player.isDead() && player.getInstance() == world;
    }

    private static Point at(MorgrasRefugeExposure.Tile tile) { return new Vec(tile.x(),tile.y(),tile.z()); }

    private void restore(Player player, View view) {
        if (!player.isOnline() || player.isRemoved() || player.getInstance() != world) return;
        var changes = new ArrayList<SendablePacket>();
        for (var tile : view.painted().keySet()) {
            if (current(player, view, tile)) changes.add(new BlockChangePacket(at(tile), world.getBlock(at(tile))));
        }
        try {
            if (!changes.isEmpty()) player.sendPackets(changes);
        } catch (RuntimeException ignored) { /* A disconnected or transferring viewer cannot be damaged. */ }
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        views.forEach(this::restore);
        views.clear();
        exposure.retainPresent(Set.of());
    }
}
