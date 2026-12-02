package io.github.maaasu.astralRecord.feature.boss.service;

import io.github.maaasu.astralRecord.feature.mob.skill.middleearth.MossZombieMotion;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import io.github.maaasu.astralRecord.shared.effect.ParticleDisplayService;
import io.github.maaasu.astralRecord.shared.effect.SharedParticleDefinitions;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** 墓守の儀式で判定に使う床だけを、当該戦闘の参加者に表示します。 */
final class MorgrasRefugeDisplay implements MossZombieMotion.RefugeSink {
    private enum Art { TILE, LANTERN, WARD }

    private static final int STEP = 5;
    private static final double RANGE_SQUARED = 64.0 * 64.0;
    private final Plugin plugin;
    private final ParticleDisplayService particles;
    private final Predicate<Player> hasModels;
    private final BlockData simpleFloor = Material.SEA_LANTERN.createBlockData();
    private final List<ItemStack> floorItems = frames("tile", 3);
    private final List<ItemStack> lanternItems = frames("lantern", 3);
    private final ItemStack ward = frames("ward", 1).getFirst();
    private final Map<UUID, Flash> flashes = new HashMap<>();
    private long clock;
    private final Map<UUID, Wave> waves = new HashMap<>();

    MorgrasRefugeDisplay(Plugin plugin, ParticleDisplayService particles, Predicate<Player> hasModels) {
        this.plugin = plugin;
        this.particles = particles;
        this.hasModels = hasModels;
    }

    @Override
    public Runnable show(UUID owner, List<Location> safeTiles, long duration, Supplier<List<Player>> participants) {
        clearWave(owner);
        long start = clock;
        Wave wave = new Wave(safeTiles, start, duration, participants);
        waves.put(owner, wave);
        try {
            wave.sync(start);
        } catch (RuntimeException exception) {
            clearWave(owner);
            throw exception;
        }
        return () -> {
            if (waves.remove(owner, wave)) wave.remove();
        };
    }

    @Override
    public boolean canSee(UUID owner, Player player) {
        Wave wave = waves.get(owner);
        if (wave == null || !player.isOnline() || player.isDead() || player.getGameMode() == GameMode.SPECTATOR
                || player.getWorld() != wave.world) return false;
        Delivery delivery = wave.painted.get(player);
        return delivery != null && delivery.ready(clock)
            && wave.floors.stream().allMatch(tile -> sent(player, tile));
    }

    /** 同じチャンクを短時間で再受信しても、前の床の表示時間を流用しません。 */
    void forgetChunk(Player player, Chunk chunk) {
        for (Wave wave : waves.values()) {
            if (wave.world != chunk.getWorld()) continue;
            Delivery delivery = wave.painted.get(player);
            if (delivery == null) continue;
            if (delivery.tiles.removeIf(at -> (at.getBlockX() >> 4) == chunk.getX()
                    && (at.getBlockZ() >> 4) == chunk.getZ())) delivery.completeSince = -1;
        }
    }

    static final class Delivery {
        final Set<Location> tiles = new HashSet<>();
        long completeSince = -1;

        void observed(int total, long now) {
            if (tiles.size() != total) completeSince = -1;
            else if (completeSince < 0) completeSince = now;
        }

        boolean ready(long now) {
            return completeSince >= 0 && now - completeSince >= 40;
        }
    }

    /** 予兆の消去と独立した5tickの護符。次の波の床を隠さないよう、薄い立体輪郭だけが上へ開きます。 */
    @Override
    public void impact(UUID owner) {
        Wave wave = waves.get(owner);
        if (wave == null || wave.packedViewers.isEmpty()) return;
        clearFlash(owner);
        Flash flash = new Flash(wave);
        flashes.put(owner, flash);
        flash.sync(0);
    }

    private final class Flash {
        final long start = clock;
        final Wave wave;
        final Set<Player> viewers;
        final List<Marker> guards = new ArrayList<>();

        Flash(Wave wave) {
            this.wave = wave;
            viewers = new HashSet<>(wave.packedViewers);
            for (Location anchor : wave.anchors) guards.add(new Marker(anchor, Art.WARD));
        }

        void sync(double progress) {
            viewers.retainAll(wave.participants.get());
            viewers.removeIf(player -> !player.isOnline() || player.isDead() || player.getWorld() != wave.world
                || player.getGameMode() == GameMode.SPECTATOR || !hasModels.test(player));
            for (Marker guard : guards) guard.sync(viewers, progress);
        }

        void remove() {
            for (Marker guard : guards) guard.remove();
        }
    }

    void tick(long now) {
        clock = now;
        flashes.values().removeIf(flash -> {
            if (now < flash.start + STEP) {
                try {
                    flash.sync((now - flash.start) / (double) STEP);
                    return false;
                } catch (RuntimeException failure) {
                    Logger.log(LogId.E_6515, failure);
                }
            }
            flash.remove();
            return true;
        });
        var iterator = waves.values().iterator();
        while (iterator.hasNext()) {
            Wave wave = iterator.next();
            try {
                if (now <= wave.end + STEP) {
                    if ((now - wave.start) % STEP == 0) wave.sync(now);
                    continue;
                }
            } catch (RuntimeException exception) {
                Logger.log(LogId.E_6515, exception);
            }
            iterator.remove();
            wave.remove();
        }
    }

    void clear(UUID id) {
        clearWave(id);
        clearFlash(id);
    }

    private void clearFlash(UUID id) {
        Flash removed = flashes.remove(id);
        if (removed != null) removed.remove();
    }

    private void clearWave(UUID id) {
        Wave removed = waves.remove(id);
        if (removed != null) removed.remove();
    }

    void clearAll() {
        for (UUID id : List.copyOf(waves.keySet())) clearWave(id);
        for (UUID id : List.copyOf(flashes.keySet())) clearFlash(id);
    }

    /** 連続した床ごとに、実際に安全な面の上に灯籠をひとつ置きます。 */
    static List<Location> anchors(Collection<Location> tiles) {
        Set<Location> remaining = new LinkedHashSet<>(tiles);
        List<Location> result = new ArrayList<>();
        while (!remaining.isEmpty()) {
            Location seed = remaining.iterator().next();
            remaining.remove(seed);
            List<Location> island = new ArrayList<>();
            var queue = new ArrayDeque<Location>();
            queue.add(seed);
            double x = 0, z = 0;
            while (!queue.isEmpty()) {
                Location at = queue.removeFirst();
                island.add(at);
                x += at.getX();
                z += at.getZ();
                for (var side : List.of(BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST)) {
                    Location next = at.clone().add(side.getModX(), 0, side.getModZ());
                    if (remaining.remove(next)) queue.add(next);
                }
            }
            Location mean = new Location(seed.getWorld(), x / island.size(), seed.getY(), z / island.size());
            Location nearest = seed;
            for (Location tile : island) {
                if (tile.getBlockX() == mean.getBlockX() && tile.getBlockZ() == mean.getBlockZ()) {
                    nearest = mean;
                    break;
                }
                if (tile.distanceSquared(mean) < nearest.distanceSquared(mean)) nearest = tile;
            }
            result.add(nearest);
        }
        return result;
    }

    private final class Wave {
        final long start, end;
        final World world;
        final Supplier<List<Player>> participants;
        final List<Location> floors, points, anchors;
        Set<Player> packedViewers = Set.of();
        final List<Marker> markers = new ArrayList<>();
        final Map<Player, Delivery> painted = new HashMap<>();

        Wave(List<Location> safeTiles, long start, long duration, Supplier<List<Player>> participants) {
            this.start = start;
            this.end = start + duration;
            this.participants = participants;
            this.world = safeTiles.getFirst().getWorld();
            List<Location> tiles = safeTiles.stream()
                .map(at -> new Location(world, at.getBlockX() + .5, at.getY(), at.getBlockZ() + .5)).distinct().toList();
            this.floors = tiles.stream().map(at -> at.clone().add(0, -.01, 0)).toList();
            this.points = tiles.stream().map(at -> at.clone().add(0, .12, 0)).toList();
            this.anchors = anchors(tiles);
            tiles.forEach(at -> markers.add(new Marker(at, Art.TILE)));
            anchors.forEach(at -> markers.add(new Marker(at, Art.LANTERN)));
        }

        void sync(long now) {
            Set<Player> packed = new HashSet<>(), simple = new HashSet<>();
            for (Player viewer : participants.get()) {
                if (!viewer.isOnline() || viewer.isDead() || viewer.getGameMode() == GameMode.SPECTATOR
                    || viewer.getWorld() != world) continue;
                Location eye = viewer.getLocation();
                if (floors.stream().noneMatch(tile -> eye.distanceSquared(tile) <= RANGE_SQUARED)) continue;
                (hasModels.test(viewer) ? packed : simple).add(viewer);
            }
            double progress = Math.clamp((now - start) / (double) (end - start), 0, 1);
            try {
                for (Marker marker : markers) marker.sync(packed, progress);
            } catch (RuntimeException failure) {
                Logger.log(LogId.E_6515, failure);
                for (Marker marker : markers) marker.remove();
                simple.addAll(packed);
                packed.clear();
            }
            packedViewers = packed;
            Set<Player> all = new HashSet<>(simple);
            all.addAll(packed);
            for (Player previous : List.copyOf(painted.keySet())) {
                if (!all.contains(previous)) restoreSafely(previous);
            }
            for (Player player : all) {
                Delivery delivery = painted.computeIfAbsent(player, ignored -> new Delivery());
                try {
                    paint(player, delivery, now);
                } catch (RuntimeException failure) {
                    delivery.completeSince = -1;
                    Logger.log(LogId.E_6515, failure);
                }
            }
            if (!simple.isEmpty()) {
                particles.spawnBudgetedForViewers(world, points, SharedParticleDefinitions.BOSS_SAFE_AREA, simple,
                    player -> true, ParticleDisplayService.EffectPoints.LINE, player -> 16);
            }
        }

        void paint(Player player, Delivery delivery, long now) {
            if (delivery.tiles.removeIf(tile -> !sent(player, tile))) delivery.completeSince = -1;
            Map<Location, BlockData> changes = new HashMap<>();
            // 波の判定は全面が支持された立方体の床だけを選ぶ。パック・粒子密度に依存せず床自体を示す。
            for (Location tile : floors) {
                if (sent(player, tile) && (!delivery.tiles.contains(tile) || delivery.completeSince < 0 || (now - start) % 20 == 0)) {
                    changes.put(tile, simpleFloor);
                }
            }
            if (!changes.isEmpty()) {
                player.sendMultiBlockChange(changes);
                delivery.tiles.addAll(changes.keySet());
            }
            delivery.observed(floors.size(), now);
        }

        void restoreSafely(Player player) {
            try {
                restore(player);
            } catch (RuntimeException failure) {
                Logger.log(LogId.E_6515, failure);
            }
        }

        void restore(Player player) {
            Set<Location> tiles = painted.remove(player).tiles;
            if (!player.isOnline() || player.getWorld() != world) return;
            Map<Location, BlockData> changes = new HashMap<>();
            for (Location tile : tiles) {
                if (!sent(player, tile)) continue;
                // 並行する別の儀式でも同じ参加者に同じ床を送っていれば、その表示を保つ。
                boolean shared = waves.values().stream().anyMatch(wave -> wave != this && wave.world == world
                    && wave.painted.containsKey(player) && wave.painted.get(player).tiles.contains(tile));
                if (!shared) changes.put(tile, tile.getBlock().getBlockData());
            }
            if (changes.isEmpty()) return;
            player.sendMultiBlockChange(changes);
            for (Location tile : changes.keySet()) {
                if (tile.getBlock().getState() instanceof TileState state) player.sendBlockUpdate(tile, state);
            }
        }

        void remove() {
            for (Marker marker : markers) marker.remove();
            for (Player viewer : List.copyOf(painted.keySet())) restoreSafely(viewer);
        }
    }

    private static boolean sent(Player viewer, Location tile) {
        int x = tile.getBlockX() >> 4, z = tile.getBlockZ() >> 4;
        return tile.getWorld().isChunkLoaded(x, z) && viewer.isChunkSent(Chunk.getChunkKey(x, z));
    }

    private final class Marker {
        final Location tile;
        final Art art;
        final Set<Player> visible = new HashSet<>();
        ItemDisplay entity;
        ItemStack item;

        Marker(Location tile, Art art) {
            this.tile = tile;
            this.art = art;
        }

        void sync(Set<Player> viewers, double progress) {
            if (entity != null && !entity.isValid()) remove();
            if (viewers.isEmpty() || !tile.getWorld().isChunkLoaded(tile.getBlockX() >> 4, tile.getBlockZ() >> 4)) {
                remove();
                return;
            }
            int phase = progress < .45 ? 0 : progress < .78 ? 1 : 2;
            ItemStack next = switch (art) {
                case TILE -> floorItems.get(phase);
                case LANTERN -> lanternItems.get(phase);
                case WARD -> ward;
            };
            double height = switch (art) {
                case TILE -> .035;
                case LANTERN -> 3.15 - 1.15 * progress;
                case WARD -> .08 + .55 * progress;
            };
            Location at = tile.clone().add(0, height, 0);
            if (art == Art.LANTERN) at.setYaw((float) (150 * progress));
            if (entity == null) {
                entity = tile.getWorld().spawn(at, ItemDisplay.class, model -> {
                    model.setVisibleByDefault(false);
                    model.setPersistent(false);
                    model.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
                    model.setItemStack(next);
                    model.setViewRange(2);
                    model.setBrightness(new Display.Brightness(15, 15));
                    model.setTeleportDuration(art == Art.LANTERN ? STEP : 1);
                });
                item = next;
            } else {
                if (art != Art.TILE) entity.teleport(at);
                if (next != item) entity.setItemStack(next);
                item = next;
            }
            visible.removeIf(player -> {
                if (viewers.contains(player)) return false;
                if (player.isOnline()) player.hideEntity(plugin, entity);
                return true;
            });
            for (Player player : viewers) {
                if (visible.add(player)) player.showEntity(plugin, entity);
            }
        }

        void remove() {
            if (entity != null) {
                try {
                    entity.remove();
                } catch (RuntimeException failure) {
                    Logger.log(LogId.E_6515, failure);
                    for (Player viewer : visible) {
                        try {
                            if (viewer.isOnline()) viewer.hideEntity(plugin, entity);
                        } catch (RuntimeException viewerFailure) {
                            Logger.log(LogId.E_6515, viewerFailure);
                        }
                    }
                }
            }
            entity = null;
            visible.clear();
        }
    }

    private static List<ItemStack> frames(String shape, int count) {
        List<ItemStack> result = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            ItemStack item = ItemStack.of(Material.PAPER);
            var meta = item.getItemMeta();
            meta.setItemModel(new NamespacedKey("astralrecord", "morgras_refuge_" + shape));
            var data = meta.getCustomModelDataComponent();
            data.setFloats(List.of((float) i));
            meta.setCustomModelDataComponent(data);
            item.setItemMeta(meta);
            result.add(item);
        }
        return result;
    }
}
