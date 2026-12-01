package io.github.maaasu.astralRecord.feature.player.view;

import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgResource;
import io.github.maaasu.astralRecord.feature.resourcepack.service.GameplaySound;
import io.github.maaasu.astralRecord.shared.effect.ParticleDisplayService;
import io.github.maaasu.astralRecord.shared.effect.SharedParticleDefinition;
import io.github.maaasu.astralRecord.shared.effect.SharedParticleDefinitions;
import net.kyori.adventure.title.Title;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** 経験値報酬で到達したレベルを、種類に応じた音・光・タイトルで伝えます。 */
public final class LevelUpPresentation {

    private final Plugin plugin;
    private final ParticleDisplayService particles;

    /**
     * レベルアップ演出を初期化します。
     *
     * @param plugin 遅延演出を登録するプラグイン
     * @param particles 閲覧者の設定と版に応じて粒子を送るサービス
     */
    public LevelUpPresentation(Plugin plugin, ParticleDisplayService particles) {
        this.plugin = plugin;
        this.particles = particles;
    }

    /**
     * メインスレッドでレベルアップを通知します。同時昇格では到達レベルを一つのタイトルにまとめます。
     *
     * @param player レベルアップしたプレイヤー
     * @param playerLevel 到達プレイヤーレベル。変化がなければ0以下
     * @param reincarnating 転生中かどうか
     * @param classLevel 到達クラスレベル。変化がなければ0以下
     */
    public void play(Player player, int playerLevel, boolean reincarnating, int classLevel) {
        if (!player.isOnline() || (playerLevel <= 0 && classLevel <= 0)) {
            return;
        }

        Location origin = player.getLocation();
        if (playerLevel > 0 && !reincarnating) {
            playNormal(player, origin);
            showTitle(player, PlayerMsgId.P_8180, playerLevel, classLevel, 900);
        } else if (playerLevel > 0) {
            playReincarnation(player, origin);
            showTitle(player, PlayerMsgId.P_8181, playerLevel, classLevel, 650);
        } else {
            playClass(player, origin);
            showTitle(player, PlayerMsgId.P_8182, 0, classLevel, 650);
        }
    }

    /** 主演出と同時昇格の到達レベルを共通のタイトル枠へ送ります。 */
    private void showTitle(Player player, PlayerMsgId heading, int playerLevel, int classLevel, long stayMillis) {
        var subtitle = playerLevel > 0
                ? (classLevel > 0
                        ? PlayerMsgResource.formatPlainComponent(PlayerMsgId.P_8185.getId(), playerLevel, classLevel)
                        : PlayerMsgResource.formatPlainComponent(PlayerMsgId.P_8183.getId(), playerLevel))
                : PlayerMsgResource.formatPlainComponent(PlayerMsgId.P_8184.getId(), classLevel);
        player.showTitle(Title.title(PlayerMsgResource.getComponent(heading.getId()), subtitle,
                Title.Times.times(Duration.ZERO, Duration.ofMillis(stayMillis), Duration.ofMillis(250))));
    }

    /** 重い衝撃の直後に金色の波紋を開き、光柱と薄い残光を順に描きます。 */
    private void playNormal(Player player, Location origin) {
        boolean customSound = GameplaySound.tryPlayLevelUp(player, "level_up.player");
        if (!customSound) {
            player.playSound(origin, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.PLAYERS, 0.55F, 0.65F);
        }
        ring(origin, 0.48, 0.12, 12, SharedParticleDefinitions.LEVEL_UP_AMBER);
        later(player, origin, 3, at -> {
            ring(at, 1.15, 0.13, 24, SharedParticleDefinitions.LEVEL_UP_GOLD);
            List<Location> columns = new ArrayList<>(24);
            for (int spoke = 0; spoke < 4; spoke++) {
                double angle = Math.PI * spoke / 2 + Math.PI / 4;
                for (int step = 0; step < 6; step++) {
                    double radius = 1.03 + step * 0.094;
                    columns.add(at.clone().add(Math.cos(angle) * radius, 0.16 + step * 0.37,
                            Math.sin(angle) * radius));
                }
            }
            particles.spawnForNearbyViewers(at, columns, SharedParticleDefinitions.LEVEL_UP_GOLD);
            if (!customSound) {
                player.playSound(player.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, SoundCategory.PLAYERS, 0.48F, 0.95F);
            }
        });
        later(player, origin, 6, at -> ring(at, 1.95, 0.15, 32, SharedParticleDefinitions.LEVEL_UP_GOLD));
        later(player, origin, 11, at -> ring(at, 2.6, 0.13, 32, SharedParticleDefinitions.LEVEL_UP_AMBER));
        later(player, origin, 17, at -> {
            List<Location> embers = new ArrayList<>(16);
            for (int point = 0; point < 16; point++) {
                double angle = Math.PI * 2 * point / 16;
                double radius = 1.35 + 0.28 * (point % 4);
                embers.add(at.clone().add(Math.cos(angle) * radius, 0.19 + 0.14 * (point % 3),
                        Math.sin(angle) * radius));
            }
            particles.spawnForNearbyViewers(at, embers, SharedParticleDefinitions.LEVEL_UP_AMBER);
        });
    }

    /** 転生中には足元で青と水色の小さな波紋を開きます。 */
    private void playReincarnation(Player player, Location origin) {
        if (!GameplaySound.tryPlayLevelUp(player, "level_up.reincarnation")) {
            player.playSound(origin, Sound.BLOCK_AMETHYST_BLOCK_CHIME, SoundCategory.PLAYERS, 0.52F, 1.4F);
        }
        ring(origin, 0.48, 0.18, 12, SharedParticleDefinitions.LEVEL_UP_BLUE);
        later(player, origin, 5, at -> ring(at, 0.84, 0.27, 12, SharedParticleDefinitions.LEVEL_UP_AQUA));
    }

    /** クラス単独の昇格は紫色の小さな光と短い音で伝えます。 */
    private void playClass(Player player, Location origin) {
        boolean customSound = GameplaySound.tryPlayLevelUp(player, "level_up.class");
        if (!customSound) {
            player.playSound(origin, Sound.BLOCK_NOTE_BLOCK_CHIME, SoundCategory.PLAYERS, 0.55F, 1.25F);
        }
        ring(origin, 0.8, 0.2, 16, SharedParticleDefinitions.LEVEL_UP_VIOLET);
        later(player, origin, 4, at -> {
            emitClassSparks(at, 0.25, SharedParticleDefinitions.LEVEL_UP_VIOLET);
            if (!customSound) {
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, SoundCategory.PLAYERS, 0.42F, 1.67F);
            }
        });
        later(player, origin, 8, at -> emitClassSparks(at, 0.68, SharedParticleDefinitions.LEVEL_UP_LAVENDER));
    }

    /** 足元の輪の外側を、左右対称の細い火花が上昇します。 */
    private void emitClassSparks(Location origin, double height, SharedParticleDefinition definition) {
        List<Location> sparks = new ArrayList<>(8);
        for (int step = 0; step < 4; step++) {
            double offset = 0.84 + 0.17 * height + 0.055 * step;
            double rise = height + 0.12 * step;
            sparks.add(origin.clone().add(offset, rise, offset * 0.54));
            sparks.add(origin.clone().add(-offset, rise, -offset * 0.54));
        }
        particles.spawnForNearbyViewers(origin, sparks, definition);
    }

    /** 密度設定に従って均等に間引ける順番で円周を送ります。 */
    private void ring(Location origin, double radius, double height, int count, SharedParticleDefinition definition) {
        List<Location> points = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            double angle = Math.PI * 2 * index / count;
            points.add(origin.clone().add(Math.cos(angle) * radius, height, Math.sin(angle) * radius));
        }
        particles.spawnForNearbyViewers(origin, points, definition);
    }

    /** 切断・ワールド移動や、発生地点から遠く離れた場合は遅延演出を省きます。 */
    private void later(Player player, Location origin, long ticks, Consumer<Location> stage) {
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline() && player.getWorld().equals(origin.getWorld())
                    && player.getLocation().distanceSquared(origin) <= 16 * 16) {
                stage.accept(origin);
            }
        }, ticks);
    }
}
