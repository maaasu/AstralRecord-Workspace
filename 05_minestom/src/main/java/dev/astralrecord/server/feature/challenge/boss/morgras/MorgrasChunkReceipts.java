package dev.astralrecord.server.feature.challenge.boss.morgras;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerChunkLoadEvent;
import net.minestom.server.event.player.PlayerChunkUnloadEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerRespawnEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.instance.Instance;

/** Tracks exact connection/instance revisions after Minestom has queued each chunk packet. */
public final class MorgrasChunkReceipts implements AutoCloseable {
    private final EventNode<Event> node = EventNode.all("morgras-ritual-chunk-receipts");
    private final Map<Player, Delivery> sent = new IdentityHashMap<>();
    private boolean started, closed;
    private long revisions;

    private record Delivery(Instance world, Map<Long, Long> chunks) {}

    public synchronized void start() {
        if (started || closed) return;
        started = true;
        node.addListener(PlayerChunkLoadEvent.class, e -> sent(e.getPlayer(), e.getChunkX(), e.getChunkZ()));
        node.addListener(PlayerChunkUnloadEvent.class, e -> forget(e.getPlayer(), e.getChunkX(), e.getChunkZ()));
        node.addListener(PlayerDisconnectEvent.class, e -> forget(e.getPlayer()));
        node.addListener(PlayerRespawnEvent.class, e -> forget(e.getPlayer()));
        node.addListener(PlayerSpawnEvent.class, e -> differentInstance(e.getPlayer()));
        MinecraftServer.getGlobalEventHandler().addChild(node);
    }

    public synchronized void sent(Player player, int x, int z) {
        Instance world = player.getInstance();
        if (!started || closed || world == null || player.isRemoved()) return;
        var target = sent.compute(player, (key, prior) -> prior != null && prior.world() == world
                ? prior : new Delivery(world, new HashMap<>()));
        target.chunks().put(key(x, z), ++revisions);
    }

    public synchronized void forget(Player player, int x, int z) {
        var delivery = sent.get(player);
        if (delivery != null && delivery.world() == player.getInstance()) delivery.chunks().remove(key(x,z));
    }

    public synchronized void forget(Player player) { sent.remove(player); }

    private synchronized void differentInstance(Player player) {
        var delivery = sent.get(player);
        if (delivery != null && delivery.world() != player.getInstance()) sent.remove(player);
    }

    public synchronized long revision(Player player, Instance expected, int x, int z) {
        if (closed || !started || player.getInstance() != expected || player.isRemoved() || !player.isOnline()) return 0;
        var delivery = sent.get(player);
        return delivery == null || delivery.world() != expected ? 0 : delivery.chunks().getOrDefault(key(x,z), 0L);
    }

    private static long key(int x, int z) { return ((long)x << 32) | Integer.toUnsignedLong(z); }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        if (started) MinecraftServer.getGlobalEventHandler().removeChild(node);
        sent.clear();
    }
}
