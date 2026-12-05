package dev.astralrecord.dev2.feature.challenge;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.BlockDisplayMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.sound.SoundEvent;

import static dev.astralrecord.dev2.feature.challenge.HorologiumEncounter.Stage;
import static dev.astralrecord.dev2.feature.challenge.HorologiumEncounter.Wave;
import static dev.astralrecord.dev2.feature.challenge.HorologiumTimeline.seconds;

/** 演出の例外は種類ごと・個体ごとに隔離する。 */
final class HorologiumPresentation {
    private enum Effect { BAR, PARTICLES, SOUND, DISPLAY, CHAT }
    private static final System.Logger LOG = System.getLogger(HorologiumPresentation.class.getName());
    private final Instance instance;
    private final Pos center;
    private final HorologiumEncounter.Text text;
    private final Set<Effect> unavailable = EnumSet.noneOf(Effect.class);
    private final Set<UUID> warned = new HashSet<>();
    private final Map<Player, BossBar> bars = new HashMap<>();
    private volatile Entity display;

    HorologiumPresentation(Instance instance, Pos center, HorologiumEncounter.Text text) {
        this.instance = instance;
        this.center = center;
        this.text = text;
    }

    void warn(List<Player> active) {
        if (unavailable.isEmpty()) return;
        for (Player p : active) if (warned.add(p.getUuid())) {
            try { p.sendMessage(text.component(p, "effect_warning")); }
            catch (RuntimeException ignored) { /* 代替通知でも戦闘を止めない。 */ }
        }
    }

    void message(Player p, String key, Object... args) {
        safely(Effect.CHAT, () -> p.sendMessage(text.component(p, key, args)));
    }

    void gearTarget(Player p, Wave w) {
        safely(Effect.CHAT, () -> p.sendMessage(text.component(p, "gear_target",
                gearName(p, w.gear), w.gear.inner() ? 8 : 16, w.gear.bearing(), w.name)));
    }

    private String gearName(Player viewer, HorologiumGearMarks gear) {
        return text.format(viewer, gear.inner() ? "horologium_inner" : "horologium_outer");
    }

    void sound(List<Player> active, SoundEvent event, float volume, float pitch) {
        safely(Effect.SOUND, () -> {
            var sound = Sound.sound(event, Sound.Source.BLOCK, volume, pitch);
            for (Player p : active) p.playSound(sound, center.x(), center.y(), center.z());
        });
    }

    void wave(List<Player> active, Wave w, long tick, boolean draw) {
        var t = w.time;
        long from = switch (w.stage) {
            case LOCK -> t.start();
            case HAND -> t.lock();
            case REPLAY -> t.strike();
            case ECHO -> t.replay() >= 0 ? t.replay() : t.strike();
        };
        long end = switch (w.stage) {
            case LOCK -> t.lock();
            case HAND -> t.strike();
            case REPLAY -> t.replay();
            case ECHO -> t.echo();
        };
        long remaining = seconds(end - tick);
        updateBars(active, false, progress(from, end, tick), p -> {
            String gear = w.gear == null ? "" : "gear_";
            return switch (w.stage) {
                case LOCK -> {
                    String key = (w.rotates ? "rotate_" : "") + gear + "lock_bar";
                    yield w.gear == null ? text.component(p, key, w.name, remaining)
                            : text.component(p, key, w.name, gearName(p, w.gear), w.gear.bearing(), remaining);
                }
                case HAND -> text.component(p, w.rotates ? "rotate_" + gear + "bar" : gear + "hand_bar",
                        w.impact.bearing(), remaining);
                case REPLAY -> text.component(p, gear + "replay_bar", w.aim.bearing(), remaining);
                case ECHO -> text.component(p, "echo_bar", remaining);
            };
        });
        if (draw) safely(Effect.PARTICLES, () -> draw(active, w, tick));
    }

    void recovery(List<Player> active, HorologiumTimeline.Recovery window, long tick) {
        if (window == null || tick >= window.end()) {
            clearBars();
            return;
        }
        updateBars(active, true, progress(window.start(), window.end(), tick), p ->
                text.component(p, window.multiplier() > 1.25 ? "gear_recovery_bar" : "recovery_bar", seconds(window.end() - tick)));
    }

    private static float progress(long from, long end, long tick) {
        return (float) Math.clamp((end - tick) / (double) (end - from), 0, 1);
    }

    private void updateBars(List<Player> active, boolean recovery, float progress,
                            java.util.function.Function<Player, Component> title) {
        for (Player p : List.copyOf(bars.keySet())) if (!active.contains(p)) hide(p);
        safely(Effect.BAR, () -> {
            var color = recovery ? BossBar.Color.GREEN : BossBar.Color.YELLOW;
            var overlay = recovery ? BossBar.Overlay.PROGRESS : BossBar.Overlay.NOTCHED_10;
            for (Player p : active) {
                Component name = title.apply(p);
                var bar = bars.get(p);
                if (bar == null) {
                    bar = BossBar.bossBar(name, progress, color, overlay);
                    bars.put(p, bar);
                    p.showBossBar(bar);
                } else {
                    bar.color(color).overlay(overlay).name(name).progress(progress);
                }
            }
        });
        if (unavailable.contains(Effect.BAR)) clearBars();
    }

    private void draw(List<Player> active, Wave w, long tick) {
        if (w.gear != null && w.stage == Stage.LOCK)
            for (Pos p : w.gear.outline(center)) particle(active, Particle.HAPPY_VILLAGER, p);
        if (w.stage != Stage.ECHO) {
            var hand = w.stage == Stage.REPLAY ? w.aim : w.impact;
            for (int i = 0; i < 15; i++) {
                double d = .8 + i * 1.6;
                var mid = center.add(hand.x() * d, .18, hand.z() * d);
                particle(active, Particle.ANGRY_VILLAGER, mid.add(-hand.z() * 2.4, 0, hand.x() * 2.4));
                particle(active, Particle.ANGRY_VILLAGER, mid.add(hand.z() * 2.4, 0, -hand.x() * 2.4));
                if (i % 4 == 0) particle(active, Particle.ANGRY_VILLAGER, mid);
            }
            if (w.rotates) {
                double fraction = w.stage == Stage.REPLAY
                        ? progress(w.time.strike(), w.time.replay(), tick)
                        : 1 - progress(w.time.lock(), w.time.strike(), tick);
                double angle = fraction * Math.PI / 2;
                double dx = w.aim.x() * Math.cos(angle) - w.aim.z() * Math.sin(angle);
                double dz = w.aim.x() * Math.sin(angle) + w.aim.z() * Math.cos(angle);
                var amber = Particle.DUST.withProperties(TextColor.color(245, 170, 65), 1.15f);
                for (int i = 0; i < 14; i++) {
                    double d = 1 + i * 1.7;
                    particle(active, amber, center.add(dx * d, .28, dz * d));
                }
            }
        }
        for (Pos mark : w.marks.values()) for (int i = 0; i < 6; i++) {
            double angle = i * Math.PI / 3;
            particle(active, Particle.ANGRY_VILLAGER, mark.add(3 * Math.cos(angle), .12, 3 * Math.sin(angle)));
        }
    }

    private void particle(List<Player> active, Particle particle, Pos at) {
        var packet = new ParticlePacket(particle, at, Vec.ZERO, 0, 4);
        for (Player p : active) p.sendPacket(packet);
    }

    void showGear(HorologiumGearMarks gear) {
        safely(Effect.DISPLAY, () -> {
            var entity = new Entity(EntityType.BLOCK_DISPLAY);
            display = entity;
            entity.setNoGravity(true);
            var meta = (BlockDisplayMeta) entity.getEntityMeta();
            meta.setBlockState(Block.SEA_LANTERN);
            meta.setBrightness(15, 15);
            meta.setScale(new Vec(.7));
            meta.setTranslation(new Vec(-.35, 0, -.35));
            entity.setInstance(instance, center.add(gear.x(), .28, gear.z())).whenComplete((ignored, failure) -> {
                if (failure != null) instance.scheduler().scheduleNextTick(() -> failed(Effect.DISPLAY, failure));
                else if (display != entity && !entity.isRemoved()) entity.remove();
            });
        });
    }

    void hideGear() {
        if (display == null) return;
        try {
            if (display.getInstance() != null && !display.isRemoved()) display.remove();
            display = null;
        } catch (RuntimeException failure) { failed(Effect.DISPLAY, failure); }
    }

    void clear() {
        hideGear();
        clearBars();
    }

    private void clearBars() {
        for (Player p : List.copyOf(bars.keySet())) hide(p);
    }

    private void hide(Player p) {
        try {
            // バーは一人ずつ所有する。閲覧者と Minestom 自身のバー登録をまとめて解放する。
            MinecraftServer.getBossBarManager().destroyBossBar(bars.get(p));
            bars.remove(p);
        } catch (RuntimeException failure) { failed(Effect.BAR, failure); }
    }

    private void safely(Effect effect, Runnable action) {
        if (unavailable.contains(effect)) return;
        try { action.run(); }
        catch (RuntimeException failure) { failed(effect, failure); }
    }

    private void failed(Effect effect, Throwable failure) {
        if (unavailable.add(effect)) LOG.log(System.Logger.Level.WARNING, "時計盤の演出を停止します " + effect, failure);
    }
}
