package io.github.maaasu.astralRecord.feature.boss.service;

import io.github.maaasu.astralRecord.feature.dungeon.service.DungeonService;
import io.github.maaasu.astralRecord.feature.mob.model.MobInstance;
import io.github.maaasu.astralRecord.feature.mob.model.MobState;
import io.github.maaasu.astralRecord.feature.mob.service.MobService;
import io.github.maaasu.astralRecord.feature.mob.skill.middleearth.MossZombieMotion;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgResource;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/** 墓守の残りHP30%で一度だけ、光る足場へ移動して避ける三波の胞子を放ちます。 */
final class MorgrasSporeRitual {
    private static final int WAVE_TICKS = 60;
    private static final int WAVE_COUNT = 3;
    private final MobService mobs;
    private final DungeonService dungeon;
    private final Function<MobInstance, List<Player>> participants;
    private final ToIntFunction<Player> stepBudget;
    private final BiConsumer<MobInstance, Player> hit;
    private final Map<UUID, Ritual> active = new HashMap<>();
    private final Set<UUID> completed = new HashSet<>();
    private @Nullable MossZombieMotion motion;

    MorgrasSporeRitual(MobService mobs, DungeonService dungeon, Function<MobInstance, List<Player>> participants,
                      ToIntFunction<Player> stepBudget, BiConsumer<MobInstance, Player> hit) {
        this.mobs = mobs;
        this.dungeon = dungeon;
        this.participants = participants;
        this.stepBudget = stepBudget;
        this.hit = hit;
    }

    void setMotion(@Nullable MossZombieMotion motion) {
        this.motion = motion;
    }

    /** 固定ダメージ・吸収・撃破判定を含む共通HP下限。通常戦へ戻った後は0です。 */
    double healthFloor(MobInstance boss) {
        return MossZombiePackDisplay.BOSS_ID.equals(boss.template().id()) && !completed.contains(boss.instanceId())
            ? boss.maxHealth() * 0.30D : 0.0D;
    }

    /** しきい値到達直後の同一tick内の追撃も拒否します。 */
    boolean protectedNow(MobInstance boss) {
        double floor = healthFloor(boss);
        return floor > 0 && boss.currentHealth() > 0 &&
            (boss.currentHealth() <= floor + 0.000001D || active.containsKey(boss.instanceId()));
    }

    /** 5tick周期。帰還を始めた個体・失敗した個体は通常AIへ解放します。 */
    void tick(MobInstance boss, long tick) {
        if (!protectedNow(boss)) return;
        UUID id = boss.instanceId();
        if (boss.state() == MobState.LEASHED) {
            interrupt(id);
            return;
        }

        List<Player> players = participants.apply(boss);
        Ritual ritual = active.get(id);
        if (ritual == null) {
            ritual = new Ritual(boss);
            active.put(id, ritual);
            boss.scriptedAction(true);
            mobs.stopPathfinding(boss);
            mobs.setDamageImmune(boss, true);
            prepareWave(ritual, players, tick);
        }

        // 途中参加者・復帰者は次の予告から参加する。表示中に一度離れた参加者も同様です。
        Set<UUID> present = new HashSet<>();
        for (Player player : players) present.add(player.getUniqueId());
        ritual.exposed.retainAll(present);
        if (tick >= ritual.impactAt) {
            if (motion != null && ritual.hideRefuge != null) motion.impactRefuge(id);
            if (!players.isEmpty()) {
                ritual.center.getWorld().playSound(ritual.center, Sound.BLOCK_ROOTED_DIRT_BREAK, 1.2F, 0.7F);
            }
            // 発動前に床が塞がれた場合、別の島へ差し替えず、この波の被害を免除します。
            if (!ritual.exposed.isEmpty() && ritual.plan.tiles().stream().allMatch(ritual.walkable)) {
                for (Player player : players) {
                    if (active.get(id) != ritual) return;
                    if (ritual.exposed.contains(player.getUniqueId()) && player.getWorld() == ritual.center.getWorld()
                        && !ritual.plan.tiles().contains(cell(player.getLocation()))) hit.accept(boss, player);
                }
            }
            if (active.get(id) != ritual) return;
            ritual.closeRefuge();
            if (++ritual.wave == WAVE_COUNT) {
                finish(id);
                return;
            }
            prepareWave(ritual, participants.apply(boss), tick);
        }

        BossBar bar = ritual.bar;
        List<Player> previousViewers = bar.getPlayers();
        for (Player prior : previousViewers) if (!players.contains(prior)) bar.removePlayer(prior);
        for (Player player : players) if (!previousViewers.contains(player)) bar.addPlayer(player);
        bar.setProgress(Math.clamp((ritual.impactAt - tick) / (double) ritual.warningTicks, 0.0D, 1.0D));
    }

    private void prepareWave(Ritual ritual, List<Player> players, long tick) {
        // 初撃が5tick更新の間でも、床表示の満了と最初の着弾を同じ更新にそろえる。
        ritual.warningTicks = WAVE_TICKS + Math.floorMod(-tick, 5L);
        ritual.impactAt = tick + ritual.warningTicks;
        Map<UUID, MorgrasRefugePlan.Walker> starts = new HashMap<>();
        for (Player player : players) {
            Location feet = player.getLocation();
            if (feet.getWorld() != ritual.center.getWorld() || Math.abs(feet.getY() - ritual.center.getBlockY()) > 1.3D)
                continue;
            starts.put(player.getUniqueId(), new MorgrasRefugePlan.Walker(cell(feet), stepBudget.applyAsInt(player)));
        }

        MorgrasRefugePlan plan = MorgrasRefugePlan.EMPTY;
        if (motion != null && !starts.isEmpty()) {
            Predicate<Location> room = dungeon.activeMobRoomArea(ritual.boss.instanceId());
            Entity entity = mobs.entityController().getEntity(ritual.boss);
            if (entity != null && entity.getWorld() == ritual.center.getWorld()) {
                BoundingBox bossBody = entity.getBoundingBox();
                ritual.walkable = tile -> walkable(ritual.center, tile, room, bossBody);
                plan = MorgrasRefugePlan.select(starts, ritual.walkable, ritual.plan.tiles(), ritual.wave);
            }
        }
        ritual.plan = plan;
        ritual.exposed.clear();
        if (!plan.tiles().isEmpty()) {
            List<Location> safe = plan.tiles().stream().map(tile -> tileCenter(ritual.center, tile)).toList();
            ritual.hideRefuge = motion.showRefuge(ritual.boss.instanceId(), safe, ritual.warningTicks,
                () -> participants.apply(ritual.boss));
            if (ritual.hideRefuge != null) ritual.exposed.addAll(plan.eligible());
        }
        PlayerMsgId title = ritual.exposed.isEmpty() ? PlayerMsgId.P_6753 : PlayerMsgId.P_6752;
        ritual.bar.setTitle(PlayerMsgResource.format(title.getId(), ritual.wave + 1));
    }

    private static MorgrasRefugePlan.Cell cell(Location feet) {
        return new MorgrasRefugePlan.Cell(feet.getBlockX(), feet.getBlockZ());
    }

    private static Location tileCenter(Location center, MorgrasRefugePlan.Cell tile) {
        return new Location(center.getWorld(), tile.x() + 0.5D, center.getBlockY(), tile.z() + 0.5D);
    }

    /** 高さの揃う実ブロックの床と2ブロックの頭上空間を確認。未ロードのチャンクは探索しません。 */
    private static boolean walkable(Location center, MorgrasRefugePlan.Cell tile,
                                    Predicate<Location> room, BoundingBox bossBody) {
        Location feet = tileCenter(center, tile);
        World world = feet.getWorld();
        int x = tile.x(), y = feet.getBlockY(), z = tile.z();
        if (!room.test(feet) || !world.isChunkLoaded(x >> 4, z >> 4)
            || y <= world.getMinHeight() || y + 1 >= world.getMaxHeight()
            || !world.getBlockAt(x, y, z).getType().isAir() || !world.getBlockAt(x, y + 1, z).getType().isAir())
            return false;
        BoundingBox standing = new BoundingBox(x, y, z, x + 1.0D, y + 1.9D, z + 1.0D);
        if (bossBody.overlaps(standing)) return false;
        Block floor = world.getBlockAt(x, y - 1, z);
        Material material = floor.getType();
        if (material == Material.MAGMA_BLOCK || material == Material.HONEY_BLOCK ||
            material == Material.SOUL_SAND || !material.isSolid()) return false;
        var boxes = floor.getCollisionShape().getBoundingBoxes();
        if (boxes.size() != 1) return false;
        BoundingBox box = boxes.iterator().next();
        return box.getWidthX() == 1.0D && box.getHeight() == 1.0D && box.getWidthZ() == 1.0D;
    }

    /** 終了した個体はこの戦闘で再発動しません。 */
    void finish(UUID id) {
        completed.add(id);
        Ritual ritual = active.remove(id);
        if (ritual == null) return;
        try {
            ritual.boss.scriptedAction(false);
            mobs.setDamageImmune(ritual.boss, ritual.previousImmunity);
        } finally {
            try {
                ritual.closeRefuge();
            } finally {
                ritual.bar.removeAll();
            }
        }
    }

    void interrupt(UUID id) {
        if (active.containsKey(id)) finish(id);
    }

    void clear(UUID id) {
        interrupt(id);
        completed.remove(id);
    }

    void clearAll() {
        for (UUID id : List.copyOf(active.keySet())) clear(id);
        completed.clear();
    }

    private static final class Ritual {
        final MobInstance boss;
        final Location center;
        final boolean previousImmunity;
        final BossBar bar;
        final Set<UUID> exposed = new HashSet<>();
        int wave;
        long impactAt;
        long warningTicks;
        MorgrasRefugePlan plan = MorgrasRefugePlan.EMPTY;
        Predicate<MorgrasRefugePlan.Cell> walkable;
        Runnable hideRefuge;

        Ritual(MobInstance boss) {
            this.boss = boss;
            center = boss.spawnLocation();
            previousImmunity = boss.damageImmune();
            bar = Bukkit.createBossBar("", BarColor.GREEN, BarStyle.SOLID);
        }

        void closeRefuge() {
            if (hideRefuge != null) {
                Runnable hide = hideRefuge;
                hideRefuge = null;
                hide.run();
            }
        }
    }
}
