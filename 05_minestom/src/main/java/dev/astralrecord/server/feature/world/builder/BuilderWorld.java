package dev.astralrecord.server.feature.world.builder;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.kyori.adventure.key.Key;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.BlockVec;
import net.minestom.server.coordinate.Point;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.event.instance.InstanceBlockUpdateEvent;
import net.minestom.server.event.player.PlayerBlockPlaceEvent;
import net.minestom.server.instance.Chunk;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.anvil.AnvilLoader;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.block.BlockFace;
import net.minestom.server.instance.block.BlockHandler;
import net.minestom.server.network.packet.server.play.BlockChangePacket;
import net.minestom.server.world.DimensionType;

/** Anvil の常設ワールドで、ビルダーの手作業で確定したブロック変更を保存する。 */
public final class BuilderWorld extends InstanceContainer {
    private static final System.Logger LOG = System.getLogger(BuilderWorld.class.getName());

    private final Predicate<Player> mayBuild;
    private final ThreadLocal<Boolean> recording = new ThreadLocal<>();
    // チャンクごとの集合は、対象チャンクの書き込みロックで保護する。
    private final ConcurrentHashMap<Chunk, Set<BlockVec>> dirty = new ConcurrentHashMap<>();
    private volatile boolean closed;

    public BuilderWorld(AnvilLoader loader, Predicate<Player> mayBuild) {
        super(MinecraftServer.getRegistries(), UUID.randomUUID(), DimensionType.OVERWORLD,
                loader, DimensionType.OVERWORLD.key());
        this.mayBuild = Objects.requireNonNull(mayBuild);
        eventNode().addListener(InstanceBlockUpdateEvent.class, this::record);
        eventNode().addListener(PlayerBlockPlaceEvent.class, event -> {
            Player player = event.getPlayer();
            if (player.getGameMode() == GameMode.CREATIVE && !canBuild(player)) event.setCancelled(true);
        });
    }

    boolean canBuild(Player player) {
        return !closed && player.getGameMode() == GameMode.CREATIVE && mayBuild.test(player);
    }

    public boolean trackCreativeInteraction(Player player, BooleanSupplier interaction) {
        return player.getGameMode() == GameMode.CREATIVE ? record(player, interaction) : interaction.getAsBoolean();
    }

    @Override
    public boolean placeBlock(BlockHandler.Placement placement, boolean doBlockUpdates) {
        if (!(placement instanceof BlockHandler.PlayerPlacement playerPlacement)
                || playerPlacement.getPlayer().getGameMode() != GameMode.CREATIVE) {
            return super.placeBlock(placement, doBlockUpdates);
        }
        Player player = playerPlacement.getPlayer();
        synchronized (this) {
            if (record(player, () -> super.placeBlock(placement, doBlockUpdates))) return true;
            // 設置イベントの後で権限が変わった場合も、クライアントの予測を戻す。
            Point point = placement.getBlockPosition();
            if (getChunkAt(point) != null) player.sendPacket(new BlockChangePacket(point, getBlock(point)));
            return false;
        }
    }

    @Override
    public boolean breakBlock(Player player, Point point, BlockFace face, boolean doBlockUpdates) {
        if (player.getGameMode() == GameMode.CREATIVE) {
            return record(player, () -> super.breakBlock(player, point, face, doBlockUpdates));
        }
        return super.breakBlock(player, point, face, doBlockUpdates);
    }

    // 同期された Minestom のブロック更新と同じモニターで、停止・アンロードと直列化する。
    private synchronized boolean record(Player player, BooleanSupplier edit) {
        if (!canBuild(player)) return false;
        if (Boolean.TRUE.equals(recording.get())) return edit.getAsBoolean();
        recording.set(true);
        try {
            return edit.getAsBoolean();
        } finally {
            recording.remove();
        }
    }

    private void record(InstanceBlockUpdateEvent event) {
        if (!Boolean.TRUE.equals(recording.get())) return;
        // 更新はチャンクの書き込みロック内で通知される。隣接チャンクの更新も含まれる。
        BlockVec position = event.getBlockPosition();
        Chunk chunk = getChunkAt(position);
        if (chunk != null) dirty.computeIfAbsent(chunk, ignored -> new HashSet<>()).add(position);
    }

    @Override
    public CompletableFuture<Void> saveChunkToStorage(Chunk chunk) {
        // GUI からの保存も同じロックを使い、書き出し済みの状態を古いスナップショットで上書きさせない。
        return CompletableFuture.runAsync(() -> save(chunk, true), Thread::startVirtualThread);
    }

    @Override
    public synchronized void unloadChunk(Chunk chunk) {
        chunk.lockWriteLock();
        try {
            if (!chunk.isLoaded() || !savePending(chunk)) return;
            super.unloadChunk(chunk);
        } finally {
            chunk.unlockWriteLock();
        }
    }

    void flush() {
        for (Chunk chunk : dirty.keySet()) savePending(chunk);
    }

    void closeEdits() {
        synchronized (this) {
            closed = true;
        }
        for (Chunk chunk : dirty.keySet()) {
            if (!savePending(chunk)) savePending(chunk);
        }
    }

    private boolean savePending(Chunk chunk) {
        try {
            save(chunk, false);
            return true;
        } catch (RuntimeException failure) {
            String position = getUuid() + " " + chunk.getChunkX() + ", " + chunk.getChunkZ();
            LOG.log(System.Logger.Level.WARNING, "手作業の変更を保存できませんでした " + position, failure);
            return false;
        }
    }

    private void save(Chunk chunk, boolean requested) {
        chunk.lockWriteLock();
        try {
            Set<BlockVec> changed = dirty.get(chunk);
            if (changed == null && !requested) return;
            if (!chunk.isLoaded()) throw new IllegalStateException("チャンクがアンロードされました");
            getChunkLoader().saveChunk(chunk);
            if (changed != null) {
                // AnvilLoader が書き込み例外を記録して戻る場合もあるので、変更箇所を実ファイルから確認する。
                Chunk saved = getChunkLoader().loadChunk(this, chunk.getChunkX(), chunk.getChunkZ());
                if (saved == null) throw new IllegalStateException("チャンクを読み戻せません");
                saved.lockReadLock();
                try {
                    for (BlockVec pos : changed) {
                        Block expected = read(chunk, pos);
                        Block actual = read(saved, pos);
                        if (expected.stateId() != actual.stateId() || !expected.nbtOrEmpty().equals(actual.nbtOrEmpty())
                                || !Objects.equals(handlerKey(expected), handlerKey(actual))) {
                            throw new IllegalStateException("保存したブロックが一致しません " + pos);
                        }
                    }
                } finally {
                    saved.unlockReadLock();
                }
                dirty.remove(chunk);
            }
        } finally {
            chunk.unlockWriteLock();
        }
    }

    private static Key handlerKey(Block block) {
        var handler = block.handler();
        return handler == null ? null : handler.getKey();
    }

    private static Block read(Chunk chunk, BlockVec pos) {
        return chunk.getBlock(pos.blockX() & 15, pos.blockY(), pos.blockZ() & 15);
    }
}
