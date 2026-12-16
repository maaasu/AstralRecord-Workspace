package dev.astralrecord.server.feature.challenge;

import dev.astralrecord.server.feature.mob.DungeonMobProfile;
import dev.astralrecord.server.feature.world.AnvilCompatibility;

import net.minestom.server.MinecraftServer;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.LightingChunk;
import net.minestom.server.instance.anvil.AnvilLoader;
import net.minestom.server.world.DimensionType;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import dev.astralrecord.server.feature.challenge.boss.ObservatoryArena;
import dev.astralrecord.server.feature.challenge.dungeon.DungeonRooms;

/** Anvil は書込み可能なため、各挑戦が専有する一時コピーだけを渡す。 */
public record ChallengeArena(InstanceContainer instance, Path copy, DungeonRooms rooms) {
    private static final ThreadPoolExecutor COPY_RECLAIMER = copyReclaimer();

    private static ThreadPoolExecutor copyReclaimer() {
        var executor = new ThreadPoolExecutor(1, 1, 15, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(16),
                Thread.ofPlatform().daemon().name("astral-challenge-reclaim-", 0).factory(),
                new ThreadPoolExecutor.AbortPolicy());
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    public static ChallengeArena open(Path root, ChallengeCatalog.Definition definition, UUID id) throws IOException {
        return open(root, definition, id, DungeonMobProfile::standard, () -> {});
    }

    public static ChallengeArena open(Path root, ChallengeCatalog.Definition definition, UUID id,
                               BiFunction<String, Integer, DungeonMobProfile> profiles, Runnable checkPreparing)
            throws IOException {
        if (definition.type() == ChallengeType.DUNGEON) {
            DungeonRooms rooms =
                    new DungeonRooms(
                            definition.raw(),
                            id.getMostSignificantBits() ^ id.getLeastSignificantBits(), profiles, checkPreparing);
            checkPreparing.run();
            var instance = MinecraftServer.getInstanceManager().createInstanceContainer();
            // 動的生成チャンクは既定の DynamicChunk だと光源計算を行わないため LightingChunk を使う。
            instance.setChunkSupplier(LightingChunk::new);
            instance.setGenerator(rooms::generate);
            return new ChallengeArena(instance, null, rooms);
        }
        String field = definition.fieldWorld();
        if (definition.type() == ChallengeType.BOSS
                && ("astral_observatory".equals(field)
                        || "horologium_clockwork_field".equals(field))) {
            var instance = MinecraftServer.getInstanceManager().createInstanceContainer();
            instance.setChunkSupplier(LightingChunk::new);
            instance.setGenerator(new ObservatoryArena("horologium_clockwork_field".equals(field)));
            instance.setTime(18000);
            return new ChallengeArena(instance, null, null);
        }
        if (field == null
                || !field.matches("[a-zA-Z0-9_.-]+")
                || field.equals(".")
                || field.equals("..")) throw new IOException("会場のワールド ID が不正です: " + field);
        Path source = root.resolve("boss_field").resolve(field);
        if (!Files.isRegularFile(source.resolve("level.dat"))) source = root.resolve(field);
        if (!Files.isRegularFile(source.resolve("level.dat")))
            throw new IOException("会場地形が見つかりません: " + field);
        Path copy = Files.createTempDirectory("astral-challenge-" + id + "-");
        try {
            Path region = source.resolve("dimensions/minecraft/overworld/region");
            if (!Files.isDirectory(region)) region = source.resolve("region");
            Path target =
                    Files.createDirectories(copy.resolve("dimensions/minecraft/overworld/region"));
            Files.copy(source.resolve("level.dat"), copy.resolve("level.dat"));
            try (var files = Files.list(region)) {
                for (Path file :
                        files.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                                .toList())
                    if (file.getFileName()
                            .toString()
                            .matches(
                                    "(r[.]-?[0-9]+[.]-?[0-9]+[.]mca|c[.]-?[0-9]+[.]-?[0-9]+[.]mcc)"))
                        Files.copy(file, target.resolve(file.getFileName()));
            }
            AnvilCompatibility.prepare(target);
            var loader = new AnvilLoader(copy, DimensionType.OVERWORLD.key());
            return new ChallengeArena(
                    MinecraftServer.getInstanceManager().createInstanceContainer(loader),
                    copy,
                    null);
        } catch (IOException | RuntimeException e) {
            delete(copy);
            throw e;
        }
    }

    public void unregister() {
        var manager = MinecraftServer.getInstanceManager();
        if (manager.getInstances().contains(instance)) manager.unregisterInstance(instance);
    }

    public CompletableFuture<Void> removeCopyAsync() {
        if (copy == null) return CompletableFuture.completedFuture(null);
        // 作業キューに Minestom のインスタンスや Run を渡さない。
        Path privateCopy = copy;
        return CompletableFuture.runAsync(() -> deleteCopy(privateCopy), COPY_RECLAIMER);
    }

    private static void deleteCopy(Path privateCopy) {
        try {
            // 存在未確認（権限不足等）は成功と見なさない。部分削除済みは次回も処理できる。
            if (!Files.notExists(privateCopy, LinkOption.NOFOLLOW_LINKS)) delete(privateCopy);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException("挑戦会場の一時データを削除できません: " + privateCopy, e);
        }
    }

    private static void delete(Path path) throws IOException {
        try (var files = Files.walk(path)) {
            for (Path p : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
        }
    }
}
