package io.github.maaasu.astralRecord.feature.boss.service;

import io.github.maaasu.astralRecord.feature.mob.model.MobInstance;
import io.github.maaasu.astralRecord.feature.mob.model.MobState;
import io.github.maaasu.astralRecord.feature.mob.service.MobService;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgResource;
import io.github.maaasu.astralRecord.shared.effect.ParticleDisplayService;
import io.github.maaasu.astralRecord.shared.effect.SharedParticleDefinitions;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;

/** 墓守の残りHP30%で一度だけ、出現地点を中心に安全側が交互に変わる三波の胞子を放ちます。 */
final class MorgrasSporeRitual {
    private static final int WAVE_TICKS = 60;
    private static final int WAVE_COUNT = 3;
    private final MobService mobs;
    private final ParticleDisplayService particles;
    private final Function<MobInstance, List<Player>> participants;
    private final BiConsumer<MobInstance, Player> hit;
    private final Map<UUID, Ritual> active = new HashMap<>();
    private final Set<UUID> completed = new HashSet<>();

    MorgrasSporeRitual(MobService mobs, ParticleDisplayService particles,
                      Function<MobInstance, List<Player>> participants, BiConsumer<MobInstance, Player> hit) {
        this.mobs = mobs;
        this.particles = particles;
        this.participants = participants;
        this.hit = hit;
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
        Ritual ritual = active.get(id);
        if (ritual == null) {
            ritual = new Ritual(boss, tick);
            active.put(id, ritual);
            boss.scriptedAction(true);
            mobs.stopPathfinding(boss);
            mobs.setDamageImmune(boss, true);
        }

        List<Player> players = participants.apply(boss);
        if (tick >= ritual.impactAt) {
            if (!players.isEmpty()) {
                ritual.center.getWorld().playSound(ritual.center, Sound.BLOCK_ROOTED_DIRT_BREAK, 1.2F, 0.7F);
                particles.spawnForNearbyViewers(ritual.center, ritual.warning, SharedParticleDefinitions.MOB_MOSS_ZOMBIE_IMPACT);
            }
            for (Player player : players) {
                if (active.get(id) != ritual) return;
                if (player.getWorld() == ritual.center.getWorld() && !safe(ritual.wave,
                    player.getX() - ritual.center.getX(), player.getZ() - ritual.center.getZ())) hit.accept(boss, player);
            }
            if (active.get(id) != ritual) return;
            ritual.wave++;
            if (ritual.wave == WAVE_COUNT) {
                finish(id);
                return;
            }
            ritual.prepareWave(tick);
        }

        BossBar bar = ritual.bar;
        List<Player> previousViewers = bar.getPlayers();
        for (Player prior : previousViewers) if (!players.contains(prior)) bar.removePlayer(prior);
        for (Player player : players) if (!previousViewers.contains(player)) bar.addPlayer(player);
        bar.setProgress(Math.clamp((ritual.impactAt - tick) / (double) WAVE_TICKS, 0.0D, 1.0D));
        if (!players.isEmpty()) {
            BossParticleEffect.safeArea(particles, ritual.center, ritual.boundary);
            particles.spawnForNearbyViewers(ritual.center, ritual.warning, SharedParticleDefinitions.BOSS_ATTACK_WARNING);
        }
    }

    private static double boundaryRadius(int wave) {
        return wave == 1 ? 3.0D : 4.75D;
    }

    /** 第1・3波は輪の外、第2波は輪の内。緑の境界線上も安全です。 */
    static boolean safe(int wave, double dx, double dz) {
        double radius = boundaryRadius(wave);
        double distance = dx * dx + dz * dz;
        return wave == 1 ? distance <= radius * radius : distance >= radius * radius;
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
            ritual.bar.removeAll();
        }
    }

    /** 帰還や実体の無効化で進行中の儀式だけを中断します。 */
    void interrupt(UUID id) {
        if (active.containsKey(id)) finish(id);
    }

    /** 個体破棄後に実行済み状態を解放します。 */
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
        int wave;
        long impactAt;
        List<Location> boundary;
        List<Location> warning;

        Ritual(MobInstance boss, long tick) {
            this.boss = boss;
            center = boss.spawnLocation().clone();
            previousImmunity = boss.damageImmune();
            bar = Bukkit.createBossBar("", BarColor.GREEN, BarStyle.SOLID);
            prepareWave(tick);
        }

        void prepareWave(long tick) {
            impactAt = tick + WAVE_TICKS;
            double radius = boundaryRadius(wave);
            boundary = BossMechanicService.circleLocations(center, radius, 16);
            // 危険側にだけ胞子を置き、色だけでなく輪の内外でも安全側を区別します。
            warning = BossMechanicService.circleLocations(center, wave == 1 ? radius + 1.4D : radius - 1.4D, 12);
            PlayerMsgId title = wave == 1 ? PlayerMsgId.P_6753 : PlayerMsgId.P_6752;
            bar.setTitle(PlayerMsgResource.format(title.getId(), wave + 1));
        }
    }
}
