package dev.astralrecord.server.feature.challenge.boss.sunbird;

import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SunbirdStrikeEffects;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;

/** 検証用の実行経路。予兆と攻撃は、生成元の挑戦インスタンスと現役参加者に限定する。 */
public final class SunbirdArenaFight {
    private static final int CIRCLE_SAMPLES = 32, BEAM_SAMPLES = 24, STRIKE_TICKS = 8;
    private final CombatMob boss;
    private final Instance world;
    private final Pos home;
    private final BooleanSupplier active;
    private final Supplier<List<Player>> members;
    private final Predicate<Player> current;
    private final Function<Player, Map<String, Double>> defenses;
    private final SunbirdCastQueue.Scope scope;
    private final SunbirdCastQueue casts;
    private final BossBar meteor = BossBar.bossBar(Component.text("バードメテオ", NamedTextColor.RED),
            1, BossBar.Color.RED, BossBar.Overlay.PROGRESS);
    private final HashSet<Player> barViewers = new HashSet<>();
    private volatile boolean immune;
    private SunbirdPackEffects packEffects;
    private boolean priorImmunity, priorGravity, raised, ended;
    private Vec chargePosition;
    private long chargeStartedAt;
    private long strikeUntil;
    private long nextArenaPulse;

    public SunbirdArenaFight(CombatMob boss, Instance world, Pos home, BooleanSupplier active,
            Supplier<List<Player>> members, Predicate<Player> current,
            Function<Player, Map<String, Double>> defenses, RandomGenerator random) {
        this.boss = boss;
        this.world = world;
        this.home = home;
        this.active = active;
        this.members = members;
        this.current = current;
        this.defenses = defenses;
        scope = new SunbirdCastQueue.Scope(world.getUuid(), boss.getEntityId());
        casts = new SunbirdCastQueue(scope, home, 0, random, world::isChunkLoaded);
    }

    public void enablePackEffects(Predicate<Player> javaReady) {
        packEffects = new SunbirdPackEffects(world, javaReady, true);
    }

    public boolean immune() { return immune; }

    /** 既存Geyserパックと同じ姿勢番号。ダメージ処理やタイマーには影響しない。 */
    public int motion(long tick, boolean moving) {
        if (!ended && tick < strikeUntil) return 3;
        if (!ended && (chargePosition != null || casts.pending() != null || casts.pendingTackle() != null)) return 2;
        return moving ? 1 : 0;
    }

    /** ボス自身のtickから呼ぶ。通常攻撃を止めるべき時間だけ true を返す。 */
    public boolean tick(long tick) {
        if (ended) return false;
        if (boss.getInstance() != world || boss.isDead() || boss.isRemoved() || !active.getAsBoolean()) {
            close();
            return false;
        }
        boolean teleported = false;
        boolean pulse = tick % SunbirdCadence.PULSE_TICKS == 0;
        if (!pulse && packEffects != null && tick % 2 == 0) {
            withFx(fx -> fx.tick(members.get().stream().filter(this::eligible).toList(), tick));
        }
        if (pulse) {
            if (chargePosition != null) SkillConditions.releaseBinding(boss);
            var players = members.get().stream().filter(this::eligible).toList();
            withFx(fx -> fx.tick(players, tick));
            var targets = players.stream().map(p -> new SunbirdCastQueue.Target(world.getUuid(), p.getPosition())).toList();
            var pos = boss.getPosition();
            var input = new SunbirdCastQueue.Input(scope, tick, pos, pos.direction(), targets,
                    boss.currentHealth(), boss.maximumHealth(), true, !SkillConditions.movementBlocked(boss), false);
            for (var event : casts.pulse(input)) {
                switch (event) {
                    case SunbirdCastQueue.Event.MeteorCharge charge -> {
                        SkillConditions.releaseBinding(boss);
                        priorImmunity = boss.isInvulnerable();
                        priorGravity = boss.hasNoGravity();
                        immune = true;
                        raised = true;
                        chargePosition = charge.position();
                        chargeStartedAt = tick;
                        boss.setInvulnerable(true);
                        boss.setNoGravity(true);
                    }
                    case SunbirdCastQueue.Event.Warning warning -> {
                        if (warning.window().meteor()) land();
                    }
                    case SunbirdCastQueue.Event.Impact impact -> {
                        strikeUntil = tick + STRIKE_TICKS;
                        withFx(fx -> fx.impact(players, List.of(SunbirdTelegraph.impact(impact.window())), tick));
                        for (var player : players) {
                            if (eligible(player)) SunbirdStrikeEffects.strike(scope, boss, player, impact.window(),
                                    defenses.apply(player), true);
                        }
                    }
                    case SunbirdCastQueue.Event.ReleaseMeteor ignored -> releaseMeteor();
                    case SunbirdCastQueue.Event.Teleport movement -> {
                        setPosition(movement.destination());
                        if (boss.getPosition().samePoint(movement.destination())) {
                            teleported = true;
                            withFx(fx -> fx.impact(players, List.of(
                                    SunbirdTelegraph.teleport(movement.origin()),
                                    SunbirdTelegraph.teleport(movement.destination())), tick));
                            if (!players.isEmpty()) send(players, teleportParticles(movement.origin(), movement.destination()));
                        }
                    }
                    case SunbirdCastQueue.Event.TackleImpact impact -> {
                        strikeUntil = tick + STRIKE_TICKS;
                        var tackle = impact.tackle();
                        withFx(fx -> fx.impact(players, SunbirdTelegraph.tackle(tackle, true), tick));
                        for (var player : players) {
                            if (eligible(player)) SunbirdStrikeEffects.returnTackle(scope, boss, player, tackle,
                                    defenses.apply(player), true);
                        }
                        setPosition(tackle.destination());
                        teleported |= boss.getPosition().samePoint(tackle.destination());
                    }
                    case SunbirdCastQueue.Event.TackleWarning ignored -> { /* 予約に合わせて下で予兆を送る。 */ }
                    case SunbirdCastQueue.Event.TackleCancel ignored -> { /* 短命粒子に永続Entityはない。 */ }
                    case SunbirdCastQueue.Event.Cancel ignored -> { /* 短命粒子に永続Entityはない。 */ }
                }
            }
            if (input.canRunAi() && tick >= nextArenaPulse) {
                nextArenaPulse = tick + 20;
                pulseBoundary(players);
            }
            var pending = casts.pending();
            var tackle = casts.pendingTackle();
            var tackleShown = packViewers(fx -> fx.tackle(players, tackle, tick));
            var warningShown = packViewers(fx -> fx.warning(players, pending, tick));
            var tackleFallback = players.stream().filter(p -> !tackleShown.contains(p)).toList();
            if (tackle != null && !tackleFallback.isEmpty()) {
                var particles = new ArrayList<SendablePacket>(BEAM_SAMPLES * 2 + 2);
                var shape = tackle.shape();
                beam(particles, tackle.origin(), tackle.facing(), shape.extent(), shape.halfWidth());
                send(tackleFallback, particles);
            }
            if (pending != null) {
                var warningFallback = players.stream().filter(p -> !warningShown.contains(p)).toList();
                if (!warningFallback.isEmpty()) warning(warningFallback, pending);
                if (pending.meteor()) updateMeteorBar(players, pending.impactAt() - tick);
            } else if (chargePosition != null) {
                if ((tick - chargeStartedAt) % 20 == 0)
                    withFx(fx -> fx.impact(players, List.of(SunbirdTelegraph.charge(chargePosition)), tick));
                if (!players.isEmpty()) send(players, chargeParticles(chargePosition, tick));
            }
        }
        if (chargePosition != null) {
            setPosition(chargePosition);
            return true;
        }
        var pending = casts.pending();
        return teleported || casts.pendingTackle() != null || pending != null && pending.holdsMovement();
    }

    public void close() {
        if (ended) return;
        ended = true;
        casts.close();
        disableFx(null);
        releaseMeteor();
    }

    private void land() {
        if (!raised) return;
        chargePosition = null;
        raised = false;
        boss.setNoGravity(priorGravity);
        setPosition(home);
    }

    private void releaseMeteor() {
        if (raised) land();
        if (immune) {
            boss.setInvulnerable(priorImmunity);
            immune = false;
        }
        for (var player : barViewers) player.hideBossBar(meteor);
        barViewers.clear();
    }

    private void setPosition(Point position) {
        if (boss.getInstance() != world || !world.isChunkLoaded(position) || boss.isRemoved() || boss.isDead()) return;
        var current = boss.getPosition();
        boss.setVelocity(Vec.ZERO);
        if (!current.samePoint(position))
            boss.refreshPosition(new Pos(position.x(), position.y(), position.z(), current.yaw(), current.pitch()));
    }

    private void withFx(Consumer<SunbirdPackEffects> action) {
        if (packEffects == null) return;
        try {
            action.accept(packEffects);
        } catch (RuntimeException unavailable) {
            disableFx(unavailable);
        }
    }

    private Set<Player> packViewers(Function<SunbirdPackEffects, Set<Player>> action) {
        if (packEffects == null) return Set.of();
        try {
            return action.apply(packEffects);
        } catch (RuntimeException unavailable) {
            disableFx(unavailable);
            return Set.of();
        }
    }

    private void disableFx(RuntimeException cause) {
        var display = packEffects;
        packEffects = null;
        if (display == null) return;
        try {
            display.close();
        } catch (RuntimeException failure) {
            if (cause == null) cause = failure;
            else if (failure != cause) cause.addSuppressed(failure);
        }
        if (cause != null) System.getLogger(SunbirdArenaFight.class.getName()).log(
                System.Logger.Level.WARNING, "サンバードのパック演出を終了し、標準表示を継続します", cause);
    }

    private boolean eligible(Player player) {
        return player.isOnline() && !player.isDead() && player.getGameMode() != GameMode.SPECTATOR
                && player.getInstance() == world && current.test(player);
    }

    private void updateMeteorBar(List<Player> players, long remaining) {
        meteor.progress(Math.clamp((float) remaining / SunbirdCadence.METEOR_WARNING_TICKS, 0f, 1f));
        var visible = new HashSet<>(players);
        for (var player : players) if (barViewers.add(player)) player.showBossBar(meteor);
        barViewers.removeIf(player -> {
            if (visible.contains(player)) return false;
            player.hideBossBar(meteor);
            return true;
        });
    }

    private void pulseBoundary(List<Player> players) {
        if (players.isEmpty()) return;
        var center = new Vec(home.x(), home.y(), home.z());
        var points = new ArrayList<SendablePacket>(CIRCLE_SAMPLES);
        circle(points, center, SunbirdImpact.ARENA_BURN.extent(), Particle.FLAME);
        send(players, points);
        if (chargePosition != null) return;
        for (var player : players) {
            if (eligible(player) && SunbirdImpact.outsideArena(center, player.getPosition()))
                SunbirdStrikeEffects.arenaBurn(scope, boss, player, center, defenses.apply(player), true);
        }
    }

    private void warning(List<Player> players, SunbirdCastQueue.Window window) {
        var points = new ArrayList<SendablePacket>(CIRCLE_SAMPLES * 2);
        if (window.meteor()) {
            circle(points, window.anchor(), SunbirdImpact.METEOR.extent(), Particle.FLAME);
            circle(points, window.safeCenter(), SunbirdImpact.meteorSafeRadius(), Particle.HAPPY_VILLAGER);
        } else {
            var strike = SunbirdImpact.ordinary(window.attack());
            if (strike.halfWidth() == 0) circle(points, window.anchor(), strike.extent(), Particle.FLAME);
            else beam(points, window.anchor(), window.facing(), strike.extent(), strike.halfWidth());
        }
        send(players, points);
    }

    public static List<SendablePacket> teleportParticles(Vec origin, Vec destination) {
        var packets = new ArrayList<SendablePacket>(42);
        for (var center : List.of(origin, destination)) {
            for (int i = 0; i < 20; i++) {
                double angle = Math.TAU * i / 20;
                var at = center.add(Math.cos(angle) * 1.8, .15, Math.sin(angle) * 1.8);
                packets.add(new ParticlePacket(Particle.FLAME, at, Vec.ZERO, 0, 1));
            }
            packets.add(new ParticlePacket(Particle.FLASH, center.add(0, 1, 0), Vec.ZERO, 0, 1));
        }
        return packets;
    }

    /** Old charging silhouette: rotating floor ring and two inward flame spirals. */
    public static List<SendablePacket> chargeParticles(Vec center, long tick) {
        final int ringPoints = 56, spiralPoints = 48;
        double phase = tick * .18;
        var packets = new ArrayList<SendablePacket>(ringPoints + 2 * spiralPoints);
        for (int index = 0; index < ringPoints; index++) {
            double angle = phase + Math.TAU * index / ringPoints;
            var at = center.add(Math.cos(angle) * SunbirdTelegraph.CHARGE_RADIUS, -1.8,
                    Math.sin(angle) * SunbirdTelegraph.CHARGE_RADIUS);
            packets.add(new ParticlePacket(Particle.SMALL_FLAME, at, Vec.ZERO, 0, 1));
        }
        for (int strand = 0; strand < 2; strand++) {
            for (int index = 0; index < spiralPoints; index++) {
                double fraction = (index + .5) / spiralPoints;
                double angle = phase * (strand == 0 ? 1 : -1) + strand * Math.PI + fraction * 3 * Math.PI;
                double radius = SunbirdTelegraph.CHARGE_RADIUS * (1 - fraction * .88);
                var at = center.add(Math.cos(angle) * radius, -1.8 + fraction * SunbirdTelegraph.CHARGE_HEIGHT,
                        Math.sin(angle) * radius);
                packets.add(new ParticlePacket(Particle.FLAME, at, Vec.ZERO, 0, 1));
            }
        }
        return packets;
    }

    private static void circle(List<SendablePacket> packets, Vec center, double radius, Particle style) {
        for (int i = 0; i < CIRCLE_SAMPLES; i++) {
            double angle = i * Math.TAU / CIRCLE_SAMPLES;
            var offset = center.add(Math.cos(angle) * radius, .15, Math.sin(angle) * radius);
            packets.add(new ParticlePacket(style, offset, Vec.ZERO, 0, 1));
        }
    }

    private static void beam(List<SendablePacket> packets, Vec origin, Vec forward, double length, double halfWidth) {
        var side = new Vec(forward.z(), 0, -forward.x()).mul(halfWidth);
        for (int i = 0; i <= BEAM_SAMPLES; i++) {
            var center = origin.add(forward.mul(length * i / BEAM_SAMPLES)).add(0, .15, 0);
            packets.add(new ParticlePacket(Particle.FLAME, center.add(side), Vec.ZERO, 0, 1));
            packets.add(new ParticlePacket(Particle.FLAME, center.sub(side), Vec.ZERO, 0, 1));
        }
    }

    private void send(List<Player> players, List<SendablePacket> packets) {
        for (var player : players) if (eligible(player)) player.sendPackets(packets);
    }
}
