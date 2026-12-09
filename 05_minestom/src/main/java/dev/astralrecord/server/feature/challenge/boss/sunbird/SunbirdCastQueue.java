package dev.astralrecord.server.feature.challenge.boss.sunbird;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.random.RandomGenerator;
import java.util.function.Predicate;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;

/** 一体のボスの予兆・発動を会場インスタンスに閉じ込める。実際の攻撃、移動、無敵、描画は呼び出し元が反映する。 */
public final class SunbirdCastQueue {
    public record Scope(UUID instance, int entity) {
        public Scope { Objects.requireNonNull(instance); }
    }

    public record Target(UUID instance, Point position) {}

    public record Input(
            Scope scope, long tick, Point boss, Point facing, List<Target> targets,
            double health, double maximum, boolean alive, boolean canRunAi, boolean scripted) {
        public Input { targets = List.copyOf(targets); }
    }

    public record Window(long id, SunbirdCadence.Attack attack, Vec anchor, Vec facing, Vec safeCenter, long impactAt) {
        public boolean meteor() { return attack == null; }
        public boolean holdsMovement() { return meteor() || attack == SunbirdCadence.Attack.SOLAR_NOVA; }
        public boolean hits(Point point) {
            return meteor() ? SunbirdImpact.meteorHits(anchor, safeCenter, point)
                    : SunbirdImpact.ordinary(attack).hits(anchor, facing, point);
        }
    }

    public record Tackle(Vec origin, Vec facing, Vec destination, long impactAt) {
        public SunbirdImpact.Strike shape() {
            double x = destination.x() - origin.x(), z = destination.z() - origin.z();
            return new SunbirdImpact.Strike(Math.hypot(x, z), 1.5, 1, .45, 0);
        }
    }

    public sealed interface Event {
        record Warning(Window window) implements Event {}
        record Impact(Window window) implements Event {}
        record Cancel(Window window) implements Event {}
        record MeteorCharge(Vec position, long finishesAt) implements Event {}
        record ReleaseMeteor() implements Event {}
        record Teleport(Vec origin, Vec destination) implements Event {}
        record TackleWarning(Tackle tackle) implements Event {}
        record TackleImpact(Tackle tackle) implements Event {}
        record TackleCancel(Tackle tackle) implements Event {}
    }

    private static final double TARGET_RANGE = 32;
    private final Scope scope;
    private final Vec arena;
    private final long firstPulse;
    private final SunbirdCadence cadence;
    private final RandomGenerator random;
    private final SunbirdTeleport teleport;
    private final Predicate<Vec> loaded;
    private long processed = Long.MIN_VALUE;
    private long nextWindow;
    private long chargeUntil = Long.MIN_VALUE;
    private boolean closed;
    private Window pending;
    private Tackle tackle;

    public SunbirdCastQueue(Scope scope, Point arena, long firstPulse, RandomGenerator random) {
        this(scope, arena, firstPulse, random, ignored -> false);
    }

    public SunbirdCastQueue(Scope scope, Point arena, long firstPulse, RandomGenerator random, Predicate<Vec> loaded) {
        this.scope = Objects.requireNonNull(scope);
        if (!finite(arena)) throw new IllegalArgumentException("会場の中心が不正です");
        this.arena = vector(arena);
        this.firstPulse = firstPulse;
        cadence = new SunbirdCadence(firstPulse);
        this.random = Objects.requireNonNull(random);
        this.loaded = Objects.requireNonNull(loaded);
        teleport = new SunbirdTeleport(this.arena, firstPulse);
    }

    public Window pending() { return pending; }
    public Tackle pendingTackle() { return tackle; }
    public boolean meteorInvulnerable() { return chargeUntil != Long.MIN_VALUE || pending != null && pending.meteor(); }

    /** 同じ会場とボスの生存中の5tick刻みだけを扱う。投影やAPIから処理を呼び返さない。 */
    public List<Event> pulse(Input input) {
        if (closed || !scope.equals(input.scope()) || input.tick() < firstPulse || input.tick() <= processed
                || (input.tick() - firstPulse) % SunbirdCadence.PULSE_TICKS != 0) return List.of();
        processed = input.tick();
        if (!input.alive() || input.health() <= 0 || !Double.isFinite(input.health())
                || input.maximum() <= 0 || !Double.isFinite(input.maximum()) || !finite(input.boss())) return close();
        var events = new ArrayList<Event>(3);
        var primary = nearest(input);
        if (pending != null) {
            var old = pending;
            if (!old.meteor() && (primary == null || !input.canRunAi())) {
                pending = null;
                events.add(new Event.Cancel(old));
            } else if (input.tick() >= old.impactAt()) {
                pending = null;
                events.add(new Event.Impact(old));
                if (old.meteor()) events.add(new Event.ReleaseMeteor());
            }
        }
        boolean returned = false;
        if (tackle != null) {
            var old = tackle;
            if (!input.canRunAi()) {
                tackle = null;
                events.add(new Event.TackleCancel(old));
            } else if (input.tick() >= old.impactAt()) {
                tackle = null;
                events.add(new Event.TackleImpact(old));
                returned = true;
            }
        }
        if (chargeUntil != Long.MIN_VALUE && input.tick() >= chargeUntil) {
            chargeUntil = Long.MIN_VALUE;
            // 警告が始まる瞬間に一度だけ、安全円全体が会場内に収まる中心を選ぶ。
            double angle = random.nextDouble() * Math.TAU;
            double radius = Math.sqrt(random.nextDouble()) * SunbirdImpact.maximumMeteorSafeCenterOffset();
            var safe = arena.add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
            pending = new Window(++nextWindow, null, arena, Vec.ZERO, safe,
                    input.tick() + SunbirdCadence.METEOR_WARNING_TICKS);
            events.add(new Event.Warning(pending));
        }
        boolean meteorDue = cadence.meteorDue(input.health(), input.maximum());
        boolean scripted = input.scripted() || chargeUntil != Long.MIN_VALUE || pending != null && pending.holdsMovement()
                || tackle != null || returned;
        if (!scripted && !meteorDue && input.canRunAi() && SunbirdImpact.outsideArena(arena, input.boss())) {
            var inside = nearestForTackle(input);
            if (inside != null) {
                var target = tackleDestination(inside);
                if (loaded.test(target)) {
                    var origin = vector(input.boss());
                    tackle = new Tackle(origin, horizontalDirection(target.sub(origin), input.facing()), target,
                            input.tick() + 10);
                    events.add(new Event.TackleWarning(tackle));
                    cadence.deferOrdinary(input.tick() + 30);
                    scripted = true;
                }
            }
        }
        var destination = teleport.poll(input.tick(), input.canRunAi(), scripted || meteorDue, primary != null, loaded);
        if (destination != null) {
            events.add(new Event.Teleport(vector(input.boss()), destination));
            cadence.deferOrdinary(input.tick() + 20);
        }
        var action = cadence.pulse(input.tick(), input.health(), input.maximum(), input.canRunAi(),
                scripted, ignored -> primary != null && pending == null);
        if (action instanceof SunbirdCadence.Intent.Ordinary ordinary) {
            var attack = ordinary.attack();
            var origin = vector(input.boss());
            var anchor = attack.anchorToTarget() ? primary : origin;
            var facing = horizontalDirection(primary.sub(origin), input.facing());
            pending = new Window(++nextWindow, attack, anchor, facing, null, input.tick() + attack.warningTicks());
            events.add(new Event.Warning(pending));
        } else if (action instanceof SunbirdCadence.Intent.MeteorCharge) {
            if (pending != null) events.add(new Event.Cancel(pending));
            if (tackle != null) events.add(new Event.TackleCancel(tackle));
            pending = null;
            tackle = null;
            chargeUntil = input.tick() + SunbirdCadence.METEOR_CHARGE_TICKS;
            events.add(new Event.MeteorCharge(arena.add(0, 5, 0), chargeUntil));
        }
        return List.copyOf(events);
    }

    public List<Event> close() {
        if (closed) return List.of();
        closed = true;
        var events = new ArrayList<Event>(2);
        if (pending != null) events.add(new Event.Cancel(pending));
        if (tackle != null) events.add(new Event.TackleCancel(tackle));
        if (meteorInvulnerable()) events.add(new Event.ReleaseMeteor());
        pending = null;
        tackle = null;
        chargeUntil = Long.MIN_VALUE;
        return List.copyOf(events);
    }

    private Vec nearest(Input input) {
        Vec best = null;
        double threshold = TARGET_RANGE * TARGET_RANGE;
        for (var target : input.targets()) {
            if (!scope.instance().equals(target.instance()) || !finite(target.position())) continue;
            double dx = input.boss().x() - target.position().x(), dz = input.boss().z() - target.position().z();
            double distance = dx * dx + dz * dz;
            if (distance <= threshold && (best == null || distance < threshold)) {
                threshold = distance;
                best = vector(target.position());
            }
        }
        return best;
    }

    private Vec nearestForTackle(Input input) {
        Vec best = null;
        double shortest = Double.POSITIVE_INFINITY;
        for (var target : input.targets()) {
            if (!scope.instance().equals(target.instance()) || !finite(target.position())
                    || SunbirdImpact.outsideArena(arena, target.position())) continue;
            double distance = Math.hypot(input.boss().x() - target.position().x(), input.boss().z() - target.position().z());
            if (distance < shortest) {
                shortest = distance;
                best = vector(target.position());
            }
        }
        return best;
    }

    private Vec tackleDestination(Vec target) {
        var offset = new Vec(target.x() - arena.x(), 0, target.z() - arena.z());
        if (offset.lengthSquared() > 81) offset = offset.normalize().mul(9);
        return new Vec(arena.x() + offset.x(), target.y() + 1, arena.z() + offset.z());
    }

    private static Vec horizontalDirection(Point vector, Point fallback) {
        var forward = new Vec(vector.x(), 0, vector.z());
        if (forward.lengthSquared() > .001d) return forward.normalize();
        if (finite(fallback)) {
            forward = new Vec(fallback.x(), 0, fallback.z());
            if (forward.lengthSquared() > .001d) return forward.normalize();
        }
        return new Vec(0, 0, 1);
    }

    private static boolean finite(Point p) {
        return p != null && Double.isFinite(p.x()) && Double.isFinite(p.y()) && Double.isFinite(p.z());
    }

    private static Vec vector(Point point) { return new Vec(point.x(), point.y(), point.z()); }
}
