package io.github.maaasu.astralRecord.feature.world.event;

import io.github.maaasu.astralRecord.core.event.AbstractEventHandler;
import io.github.maaasu.astralRecord.feature.fishing.model.FishingEntityProtection;
import io.github.maaasu.astralRecord.feature.mob.service.MobService;
import io.github.maaasu.astralRecord.feature.world.model.WorldMasterData;
import io.github.maaasu.astralRecord.feature.world.model.WorldType;
import io.github.maaasu.astralRecord.feature.world.service.WorldService;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.TimeSkipEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.util.function.Predicate;

/**
 * AstralRecord 管理ワールドで、バニラ由来の Mob 生成と残存 Mob を抑止します。
 */
public class WorldNaturalSpawnBlockEventHandler extends AbstractEventHandler {

    private final Plugin plugin;
    private final WorldService worldService;
    private final MobService mobService;
    private final Predicate<Entity> isActiveSummon;

    /**
     * ハンドラを初期化します。
     *
     * @param plugin       プラグイン本体
     * @param worldService WorldMasterData サービス
     * @param mobService   AstralRecord Mob サービス
     * @param isActiveSummon メインスレッドで生成中・召喚中の実体を判定する関数
     */
    public WorldNaturalSpawnBlockEventHandler(
            @NotNull Plugin plugin,
            @NotNull WorldService worldService,
            @NotNull MobService mobService,
            @NotNull Predicate<Entity> isActiveSummon
    ) {
        this.plugin = plugin;
        this.worldService = worldService;
        this.mobService = mobService;
        this.isActiveSummon = isActiveSummon;
    }

    @Override
    public void initialize() {
        super.initialize();
        for (World world : Bukkit.getWorlds()) {
            if (isManagedWorld(world)) {
                worldService.applyRpgGameRules(world);
                removeUnmanagedMobs(world);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onCreatureSpawn(CreatureSpawnEvent event) {
        if (!(event.getEntity() instanceof Mob mob)) {
            return;
        }

        World world = event.getLocation().getWorld();
        if (world == null || !isManagedWorld(world)) {
            return;
        }

        if (isManagedMob(mob)) {
            return;
        }

        if (event.getSpawnReason() == CreatureSpawnEvent.SpawnReason.CUSTOM) {
            scheduleCustomSpawnValidation(mob);
            return;
        }

        event.setCancelled(true);
        mob.remove();
    }

    /**
     * 管理ワールド内の Mob が死亡したときに、バニラのドロップを破棄します。
     *
     * <p>AstralRecord 独自の報酬は死亡イベントのドロップ一覧ではなく、Mob の戦闘処理から別経路で付与されるため、
     * この処理では対象にしません。</p>
     *
     * @param event Mob 死亡イベント
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onEntityDeath(EntityDeathEvent event) {
        if (!(event.getEntity() instanceof Mob)) {
            return;
        }

        World world = event.getEntity().getWorld();
        if (!isManagedWorld(world)) {
            return;
        }

        event.getDrops().clear();
    }

    /**
     * ロードされた管理ワールドに標準ルールと共通の昼夜時刻を適用し、バニラ Mob を削除します。
     *
     * @param event ワールドロードイベント
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void onWorldLoad(WorldLoadEvent event) {
        World world = event.getWorld();
        worldService.registerLoadedDaylightCycleWorld(world);
        if (!isManagedWorld(world)) {
            return;
        }

        worldService.applyRpgGameRules(world);
        removeUnmanagedMobs(world);
    }

    /**
     * プラグインが有効にした昼夜進行を、ワールドのアンロードに伴う保存前に止めます。
     *
     * @param event ワールドのアンロードイベント
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWorldUnload(WorldUnloadEvent event) {
        worldService.releaseDaylightWorld(event.getWorld());
    }

    /**
     * 共通時計を外部の時刻変更から保護し、就寝後の起床を維持します。
     *
     * @param event ワールドの時刻スキップイベント
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTimeSkip(TimeSkipEvent event) {
        if (worldService.shouldBlockDaylightTimeSkip(event.getWorld())) {
            if (event.getSkipReason() == TimeSkipEvent.SkipReason.NIGHT_SKIP) {
                event.setSkipAmount(0L);
            } else {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void onChunkLoad(ChunkLoadEvent event) {
        World world = event.getWorld();
        if (!isManagedWorld(world)) {
            return;
        }

        removeUnmanagedMobs(event.getChunk());
    }

    private void scheduleCustomSpawnValidation(@NotNull Mob mob) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (mob.isValid() && !mob.isDead() && !isManagedMob(mob) && isManagedWorld(mob.getWorld())) {
                mob.remove();
            }
        });
    }

    private void removeUnmanagedMobs(@NotNull World world) {
        for (Entity entity : world.getEntities()) {
            removeUnmanagedMob(entity);
        }
    }

    private void removeUnmanagedMobs(@NotNull Chunk chunk) {
        for (Entity entity : chunk.getEntities()) {
            removeUnmanagedMob(entity);
        }
    }

    private void removeUnmanagedMob(@NotNull Entity entity) {
        if (entity instanceof Mob mob && !isManagedMob(mob)) {
            mob.remove();
        }
    }

    /** 釣り魚も生成時から管理対象とし、遅延spawn検査とチャンク掃除の両方から保護します。 */
    private boolean isManagedMob(@NotNull Entity entity) {
        return FishingEntityProtection.isManaged(entity)
            || mobService.entityController().readInstanceId(entity) != null || isActiveSummon.test(entity);
    }

    private boolean isManagedWorld(@NotNull World world) {
        WorldMasterData worldData = worldService.findByBukkitWorld(world);
        return worldData != null && worldData.worldType() != WorldType.TEMP;
    }
}
