package io.github.maaasu.astralRecord.feature.status.service;

import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.playersetting.model.ParticleDensity;
import io.github.maaasu.astralRecord.feature.playersetting.service.PlayerSettingService;
import io.github.maaasu.astralRecord.feature.resourcepack.service.ResourcePackService;
import io.github.maaasu.astralRecord.shared.effect.ParticleDisplayService;
import io.github.maaasu.astralRecord.shared.effect.SharedParticleDefinitions;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 焚き火で実際に回復したときの粒子と効果音を管理します。 */
public final class CampfireRecoveryEffects {
    private static final double VIEW_DISTANCE = 12.0D;
    private static final int MAX_NEARBY_CANDIDATES = 32;
    private static final int SPARK_RISE_TICKS = 10;
    private static final int SPARK_LIFETIME_TICKS = 14;
    private static final int SOUND_INTERVAL_TICKS = 80;
    private static final int RECOVERY_GAP_TICKS = 30;
    private static final Component SPARK = Component.text("\uE000").font(Key.key("astralrecord", "campfire_recovery"));

    private final Plugin plugin;
    private final ResourcePackService resourcePacks;
    private final ParticleDisplayService particles;
    private final PlayerSettingService playerSettings;
    private final Set<TextDisplay> sparks = new HashSet<>();
    private final Map<UUID, SoundState> sounds = new HashMap<>();

    /**
     * 焚き火回復専用の演出を準備します。
     *
     * @param plugin 表示の可視性と短時間タスクを管理するプラグイン
     * @param resourcePacks 閲覧者の対応パックを判定するサービス
     * @param particles 閲覧者ごとに粒子を配信するサービス
     * @param playerSettings 閲覧者の粒子密度設定
     */
    public CampfireRecoveryEffects(@NotNull Plugin plugin, @NotNull ResourcePackService resourcePacks,
                                   @NotNull ParticleDisplayService particles, @NotNull PlayerSettingService playerSettings) {
        this.plugin = plugin;
        this.resourcePacks = resourcePacks;
        this.particles = particles;
        this.playerSettings = playerSettings;
    }

    /**
     * 実回復が発生したプレイヤーの近くへ演出を一度送ります。
     * メインスレッド上の回復周期から呼び出してください。
     *
     * @param player 焚き火の効果で回復したプレイヤー
     */
    public void show(@NotNull Player player) {
        Location origin = player.getLocation();
        playSound(player, origin);

        double yaw = Math.toRadians(origin.getYaw());
        Location center = origin.add(-0.45D * Math.sin(yaw), 1.05D, 0.45D * Math.cos(yaw));
        TextDisplay spark = showToViewer(player, center, null);
        int candidates = 0;
        for (Player viewer : player.getWorld().getNearbyPlayers(center, VIEW_DISTANCE)) {
            if (viewer == player) continue;
            if (candidates++ >= MAX_NEARBY_CANDIDATES) break;
            if (viewer.getLocation().distanceSquared(center) > VIEW_DISTANCE * VIEW_DISTANCE
                    || !viewer.canSee(player)) continue;
            spark = showToViewer(viewer, center, spark);
        }
    }

    /**
     * 閲覧者の密度と対応パックに応じて演出を送り、同じ回復の光点を共有します。
     *
     * @param viewer 表示対象の閲覧者
     * @param center 演出の中心
     * @param spark この回復ですでに生成した光点。未生成ならnull
     * @return この回復の光点。未生成ならnull
     */
    private @Nullable TextDisplay showToViewer(Player viewer, Location center, @Nullable TextDisplay spark) {
        double density = particleDensity(viewer);
        if (density <= 0.0D) return spark;
        var hearts = SharedParticleDefinitions.CAMPFIRE_RECOVERY_HEART;
        particles.spawnForViewer(viewer, center, hearts.particle(), hearts.count(), hearts.offsetX(),
                hearts.offsetY(), hearts.offsetZ(), hearts.extra(), density, hearts.data());
        if (resourcePacks.hasJavaCampfireRecovery(viewer)) {
            if (spark == null) spark = spawnSpark(center);
            viewer.showEntity(plugin, spark);
        }
        return spark;
    }

    /**
     * 残っている光点を除去して音の間隔をリセットします。
     * プラグインの停止時にメインスレッドから呼び出してください。
     */
    public void stop() {
        sparks.forEach(TextDisplay::remove);
        sparks.clear();
        sounds.clear();
    }

    /** メインスレッドで設定を取得しに行かず、閲覧者の読込済み密度か既定値を返します。 */
    private double particleDensity(Player viewer) {
        var ast = AstPlayerCache.get(viewer);
        return ast == null ? ParticleDensity.NORMAL.getDensityScale()
                : playerSettings.getCachedParticleDensityScale(ast.getUser().getUuid());
    }

    /** 対応版の閲覧者に表示する光点を生成し、クライアント補間で上昇させます。 */
    private TextDisplay spawnSpark(Location center) {
        TextDisplay spark = center.getWorld().spawn(center, TextDisplay.class, display -> {
            display.setVisibleByDefault(false);
            display.setPersistent(false);
            display.setBillboard(Display.Billboard.CENTER);
            display.setBrightness(new Display.Brightness(15, 15));
            display.setDefaultBackground(false);
            display.setBackgroundColor(Color.fromARGB(0));
            display.text(SPARK);
            display.setTransformation(new Transformation(
                    new Vector3f(), new Quaternionf(), new Vector3f(0.625F), new Quaternionf()));
            display.setTeleportDuration(SPARK_RISE_TICKS);
        });
        sparks.add(spark);
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (sparks.contains(spark) && spark.isValid()) spark.teleport(center.clone().add(0, 0.42D, 0));
        }, 2L);
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (sparks.remove(spark)) spark.remove();
        }, SPARK_LIFETIME_TICKS);
        return spark;
    }

    /** 対応パックの回復者本人へ、回復開始時と継続中の間隔ごとに音を鳴らします。 */
    private void playSound(Player player, Location origin) {
        UUID playerId = player.getUniqueId();
        if (!resourcePacks.hasJavaCampfireRecovery(player)) {
            sounds.remove(playerId);
            return;
        }
        int tick = Bukkit.getCurrentTick();
        SoundState previous = sounds.get(playerId);
        if (previous != null && previous.connection() == player
                && tick - previous.lastRecoveryTick() <= RECOVERY_GAP_TICKS
                && tick - previous.lastSoundTick() < SOUND_INTERVAL_TICKS) {
            sounds.put(playerId, new SoundState(player, tick, previous.lastSoundTick()));
            return;
        }
        sounds.put(playerId, new SoundState(player, tick, tick));
        player.playSound(origin, "astralrecord:campfire.recover", SoundCategory.PLAYERS, 0.15F, 1.0F);
        plugin.getServer().getScheduler().runTaskLater(plugin, () ->
            sounds.computeIfPresent(playerId, (id, state) ->
                    state.connection() == player && state.lastSoundTick() == tick ? null : state),
            SOUND_INTERVAL_TICKS + 1L);
    }

    private record SoundState(Player connection, int lastRecoveryTick, int lastSoundTick) {}
}
