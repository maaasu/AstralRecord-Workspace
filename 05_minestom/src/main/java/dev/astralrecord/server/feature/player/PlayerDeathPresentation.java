package dev.astralrecord.server.feature.player;

import dev.astralrecord.server.shared.hud.TitleYield;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.TaskSchedule;

/**
 * 通常マップ・ダンジョン（挑戦）共通のプレイヤー死亡 UI アニメーションと演出。
 *
 * <p>倒れた瞬間に横ライン展開＋鮮紅から深紅へ落ち着くコマ送りタイトルを再生し、
 * その後は残り秒数に応じたプログレスバー付きカウントダウンを表示する。
 */
public final class PlayerDeathPresentation {
    private static final Tag<UiState> STATE = Tag.Transient("astralrecord:death_ui_state");
    private static final AtomicLong NEXT_GENERATION = new AtomicLong(1L);

    private static final class UiState {
        final long generation;
        final long totalSeconds;
        volatile long remainingSeconds;
        volatile boolean introPlaying;

        UiState(long generation, long totalSeconds, long remainingSeconds, boolean introPlaying) {
            this.generation = generation;
            this.totalSeconds = totalSeconds;
            this.remainingSeconds = remainingSeconds;
            this.introPlaying = introPlaying;
        }
    }

    private static final int INTRO_FRAMES = 8;
    private static final int INTRO_STEP_TICKS = 2;
    private static final int BAR_SEGMENTS = 10;
    private static final double PARTICLE_RADIUS_SQUARED = 48.0 * 48.0;

    private static final Title.Times INTRO_TIMES =
            Title.Times.times(Duration.ZERO, Duration.ofMillis(350), Duration.ofMillis(100));
    private static final Title.Times COUNTDOWN_TIMES =
            Title.Times.times(Duration.ZERO, Duration.ofMillis(1250), Duration.ofMillis(150));

    private static final int[] INTRO_TITLE_COLORS = {
        0xFFF1F2, 0xFECDD3, 0xFDA4AF, 0xFB7185,
        0xF43F5E, 0xE11D48, 0xDC2626, 0xB91C1C
    };
    private static final int[] INTRO_WING_LENGTHS = {0, 1, 2, 3, 4, 5, 5, 4};

    private static final Sound IMPACT_SOUND = Sound.sound(
            Key.key("minecraft:block.respawn_anchor.deplete"), Sound.Source.PLAYER, 0.80f, 0.72f);
    private static final Sound HURT_SOUND = Sound.sound(
            Key.key("minecraft:entity.player.hurt"), Sound.Source.PLAYER, 0.65f, 0.78f);
    private static final Sound ECHO_SOUND = Sound.sound(
            Key.key("minecraft:block.beacon.deactivate"), Sound.Source.PLAYER, 0.55f, 0.85f);
    private static final Sound REVIVE_SOUND = Sound.sound(
            Key.key("minecraft:block.beacon.activate"), Sound.Source.PLAYER, 0.45f, 1.35f);

    private PlayerDeathPresentation() {}

    /** 倒れた瞬間のイントロ UI アニメーション・サウンド・死亡地点パーティクルを開始する。 */
    public static void begin(Player player, MessageCatalog messages, String language,
                             long remainingSeconds, long totalSeconds, Instance world, Pos origin) {
        if (!player.isOnline()) return;
        long generation = NEXT_GENERATION.getAndIncrement();
        long safeTotal = Math.max(1L, totalSeconds);
        long safeRemaining = Math.max(1L, remainingSeconds);
        var state = new UiState(generation, safeTotal, safeRemaining, true);
        player.setTag(STATE, state);
        String heading = plainHeading(messages, language);

        playParticles(world, origin);
        player.playSound(IMPACT_SOUND, Sound.Emitter.self());
        player.playSound(HURT_SOUND, Sound.Emitter.self());

        sendIntroFrame(player, messages, language, heading, 0, state);
        for (int frame = 1; frame < INTRO_FRAMES; frame++) {
            int currentFrame = frame;
            player.scheduler().scheduleTask(() -> {
                if (!isActive(player, state)) return;
                if (currentFrame == 2) player.playSound(ECHO_SOUND, Sound.Emitter.self());
                sendIntroFrame(player, messages, language, heading, currentFrame, state);
                if (currentFrame == INTRO_FRAMES - 1) state.introPlaying = false;
            }, TaskSchedule.tick(currentFrame * INTRO_STEP_TICKS), TaskSchedule.stop());
        }
    }

    /** 毎秒のカウントダウン UI を更新する（再接続などでイントロを省く場合にも使える）。 */
    public static void updateCountdown(Player player, MessageCatalog messages, String language,
                                       long remainingSeconds, long totalSeconds) {
        if (!player.isOnline() || remainingSeconds <= 0) return;
        long safeTotal = Math.max(1L, totalSeconds);
        var state = player.getTag(STATE);
        if (state != null && state.introPlaying) {
            // イントロ再生中に秒数が進んだ場合は最新値だけ引き継ぎ、コマ送りの上書き・巻き戻りを防ぐ。
            state.remainingSeconds = remainingSeconds;
            return;
        }
        if (state == null) {
            state = new UiState(NEXT_GENERATION.getAndIncrement(), safeTotal, remainingSeconds, false);
            player.setTag(STATE, state);
        } else {
            state.remainingSeconds = remainingSeconds;
        }
        String heading = plainHeading(messages, language);
        boolean urgent = remainingSeconds <= 3;

        TextColor titleColor = urgent
                ? TextColor.color(remainingSeconds % 2 == 1 ? 0xFCA5A5 : 0xF87171)
                : TextColor.color(remainingSeconds % 2 == 0 ? 0xDC2626 : 0xEF4444);
        TextColor wingColor = urgent ? TextColor.color(0xF59E0B) : TextColor.color(0x7F1D1D);
        TextColor accentColor = urgent ? TextColor.color(0xFDE68A) : TextColor.color(0xEF4444);

        Component title = decoratedHeading(heading, 4, titleColor, wingColor, accentColor);
        Component subtitle = countdownSubtitle(messages, language, remainingSeconds, safeTotal, urgent);

        TitleYield.before(player, COUNTDOWN_TIMES);
        player.showTitle(Title.title(title, subtitle, COUNTDOWN_TIMES));

        if (urgent) {
            float pitch = 1.0f + (3 - remainingSeconds) * 0.12f;
            player.playSound(Sound.sound(Key.key("minecraft:block.note_block.hat"),
                    Sound.Source.PLAYER, 0.50f, pitch), Sound.Emitter.self());
        }
    }

    /** 死亡 UI アニメーションを停止し、必要に応じてタイトル消去と復帰音を再生する。 */
    public static void clear(Player player, boolean clearTitle, boolean revived) {
        player.removeTag(STATE);
        if (!player.isOnline()) return;
        if (clearTitle && !TitleYield.holding(player)) player.clearTitle();
        if (revived) player.playSound(REVIVE_SOUND, Sound.Emitter.self());
    }

    private static boolean isActive(Player player, UiState state) {
        return player.isOnline() && player.getTag(STATE) == state;
    }

    private static void sendIntroFrame(Player player, MessageCatalog messages, String language,
                                       String heading, int frame, UiState state) {
        TextColor titleColor = TextColor.color(INTRO_TITLE_COLORS[frame]);
        int wingLength = INTRO_WING_LENGTHS[frame];
        Component title;
        if (frame == 0) {
            title = Component.text("▌ ", TextColor.color(0xFF4D4D))
                    .append(Component.text(heading, titleColor, TextDecoration.BOLD))
                    .append(Component.text(" ▐", TextColor.color(0xFF4D4D)));
        } else {
            TextColor wingColor = frame <= 3 ? TextColor.color(0xF43F5E) : TextColor.color(0x7F1D1D);
            TextColor accentColor = frame <= 3 ? TextColor.color(0xFFE4E6) : TextColor.color(0xEF4444);
            title = decoratedHeading(heading, wingLength, titleColor, wingColor, accentColor);
        }

        long currentRemaining = state.remainingSeconds;
        Component subtitle;
        if (frame < 4) {
            String line = "─".repeat(2 + frame * 3);
            subtitle = Component.text(line, TextColor.color(frame <= 1 ? 0xFB7185 : 0x991B1B));
        } else {
            subtitle = countdownSubtitle(messages, language, currentRemaining, state.totalSeconds, currentRemaining <= 3);
        }

        Title.Times times = frame == INTRO_FRAMES - 1 ? COUNTDOWN_TIMES : INTRO_TIMES;
        TitleYield.before(player, times);
        player.showTitle(Title.title(title, subtitle, times));
    }

    private static Component decoratedHeading(String heading, int wingLength,
                                              TextColor titleColor, TextColor wingColor, TextColor accentColor) {
        String wing = "─".repeat(Math.max(0, wingLength));
        return Component.text(wing + " ", wingColor)
                .append(Component.text("◆ ", accentColor))
                .append(Component.text(heading, titleColor, TextDecoration.BOLD))
                .append(Component.text(" ◆", accentColor))
                .append(Component.text(" " + wing, wingColor));
    }

    private static Component countdownSubtitle(MessageCatalog messages, String language,
                                               long remainingSeconds, long totalSeconds, boolean urgent) {
        int filled = (int) Math.clamp(Math.ceil((double) remainingSeconds * BAR_SEGMENTS / totalSeconds), 0, BAR_SEGMENTS);
        int empty = BAR_SEGMENTS - filled;
        TextColor filledColor = urgent ? TextColor.color(0xFBBF24) : TextColor.color(0xEF4444);
        Component bar = Component.text("[", NamedTextColor.DARK_GRAY)
                .append(Component.text("■".repeat(filled), filledColor))
                .append(Component.text("□".repeat(empty), TextColor.color(0x3F3F46)))
                .append(Component.text("] ", NamedTextColor.DARK_GRAY));
        return bar.append(messages.component(language, "P_5081", Component.text(remainingSeconds)));
    }

    private static String plainHeading(MessageCatalog messages, String language) {
        String raw = messages.textOrDefault(language, "P_5080", "死亡しました");
        String stripped = raw.replaceAll("(?i)[&§]x(?:[&§][0-9a-f]){6}|[&§][0-9a-fk-or]", "").strip();
        return stripped.isEmpty() ? "死亡しました" : stripped;
    }

    private static void playParticles(Instance world, Pos origin) {
        if (world == null || origin == null || !world.isChunkLoaded(origin) || world.getPlayers().isEmpty()) return;
        Pos center = origin.add(0, 0.9, 0);
        var dust = new ParticlePacket(
                Particle.DUST.withProperties(TextColor.color(0xDC2626), 1.25f),
                center, new Vec(0.45, 0.55, 0.45), 0.02f, 18);
        var soul = new ParticlePacket(
                Particle.SOUL,
                center, new Vec(0.32, 0.40, 0.32), 0.04f, 8);
        for (Player viewer : world.getPlayers()) {
            if (viewer.getInstance() == world && viewer.getPosition().distanceSquared(center) <= PARTICLE_RADIUS_SQUARED) {
                viewer.sendPacket(dust);
                viewer.sendPacket(soul);
            }
        }
    }
}
