package dev.astralrecord.server.feature.challenge.boss.selenea;

import static dev.astralrecord.server.feature.challenge.boss.selenea.SeleneaCadence.Move.*;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.Instance;

/** One tick-confined encounter; no entity mutation, timers or damage application in this controller. */
public final class SeleneaEncounter {
    private final SeleneaCadence cadence = new SeleneaCadence();
    private final Instance arena;
    private final Vec center;
    private final double radius;
    private final boolean field;
    private final BoundingBox bodyBox;
    private final SeleneaFloor floor;
    private Cast cast;
    private SeleneaCadence.Move follow;
    private Vec inheritedAim;
    private int cursor;
    private int ritualOffset;
    private long next;
    private long nextReturn;
    private long exposureTicks;
    private long lastTick = Long.MIN_VALUE;
    private boolean ultimateStarted;

    public SeleneaEncounter(Instance arena, Vec center, boolean field, BoundingBox bodyBox) {
        this.arena = arena;
        this.center = center;
        this.radius = field ? SeleneaAttackArea.FIELD_RADIUS : SeleneaAttackArea.ARENA_RADIUS;
        this.field = field;
        this.bodyBox = bodyBox;
        this.floor = new SeleneaFloor(arena, center);
    }

    public Step tick(long tick, double hp, double maximum, Vec bodyFloor, List<Participant> roster) {
        if (tick <= lastTick) return Step.EMPTY;
        lastTick = tick;
        var active = roster.stream().filter(p -> p.alive() && arena.getUuid().equals(p.world())
                && Math.abs(p.feet().y() - center.y()) <= (field ? 40 : 3)
                && radialSquared(center,p.feet()) <= (field ? 90*90 : 32*32))
                .filter(p -> !field || p.feet().y() >= center.y() - 16)
                .sorted(Comparator.comparing(Participant::id)).toList();
        if (!(hp > 0) || active.isEmpty() || !arena.isChunkLoaded(center)) return clear(tick);
        cadence.observeHealth(hp,maximum);
        Warning ended = null;
        if (cadence.ultimatePending() && cast != null && cast.move != ULTIMATE) {
            ended = cancelCast();
            follow = null;
            inheritedAim = null;
            exposureTicks = 0;
        }
        if (cast != null) return advance(tick, active);
        if (tick < next) return new Step(null,ended,List.of(),null);
        var in = active.stream().filter(this::inside).toList();
        boolean ultimate = cadence.ultimatePending();
        boolean returnCue = !field && !ultimate && cadence.next() != INTRO && follow != INTERLUDE
                && tick >= nextReturn && active.stream().anyMatch(p -> radialSquared(center,p.feet()) > radius * radius);
        var move = ultimate ? ULTIMATE : returnCue ? RETURN : follow != null ? follow : cadence.next();
        boolean rotation = !ultimate && !returnCue && follow == null && move != INTRO;
        var targets = switch (move) {
            case INTRO, RETURN, INTERLUDE -> active;
            default -> in;
        };
        if (targets.isEmpty()) return new Step(null,ended,List.of(),null);
        cast = prepare(move, tick, targets, active, bodyFloor, returnCue ? null : inheritedAim);
        if (rotation) cadence.rotationResult(move,cast != null);
        if (cast == null) {
            if (move != BLINK) next = tick + 40;
            return new Step(null,ended,List.of(),null);
        }
        if (move == ULTIMATE) ultimateStarted = true;
        if (move == FORK || move == MARKS) cursor++;
        if (move == SEALS) ritualOffset = (ritualOffset + 7) % 12;
        if (returnCue) nextReturn = tick + 240;
        else { follow = null; inheritedAim = null; }
        return new Step(cast.warning,ended,List.of(),null);
    }

    public Step clear(long tick) {
        Warning ended = cancelCast();
        follow = null;
        inheritedAim = null;
        ultimateStarted = false;
        cadence.abortUltimate();
        exposureTicks = 0;
        next = tick;
        return new Step(null,ended,List.of(),null);
    }

    /** Consult before incoming damage is applied; leave base template immunity to the combat layer. */
    public double incomingDamageFactor(double hp, double maximum) {
        if (!(hp > 0)) return 1;
        cadence.observeHealth(hp,maximum);
        if (cadence.hasUnfinishedThreshold()) return 0;
        if (cast != null && cast.move == SEALS) return .35;
        if (cast != null && cast.move == EXPOSURE) return 1.45;
        return 1;
    }

    public boolean pressurePaused() {
        return !cadence.introduced() || cadence.hasUnfinishedThreshold()
                || cast != null && (cast.move == EXPOSURE || cast.move == INTERLUDE)
                || follow == EXPOSURE || follow == INTERLUDE;
    }

    public boolean ultimateActive() { return ultimateStarted; }
    public int phase() { return cadence.phase(); }
    public SeleneaSeals.Progress sealProgress() { return cast==null || cast.seals==null ? null : cast.seals.progress(); }

    private Warning cancelCast() {
        if (cast == null) return null;
        Warning ended = cast.warning;
        if (cast.impact != null) cast.impact.cancel();
        cast = null;
        return ended;
    }

    private Cast prepare(SeleneaCadence.Move move, long tick, List<Participant> targets,
                         List<Participant> active, Vec bodyFloor, Vec previousAim) {
        Vec aim = previousAim == null ? direction(targets.get(Math.floorMod(cursor,targets.size())).feet()) : previousAim;
        SeleneaCadence.Wave wave = move == ULTIMATE ? cadence.startOrRetryUltimate() : null;
        if (wave != null) {
            if (wave.index() == 0) aim = direction(targets.get(Math.floorMod(cursor,targets.size())).feet());
            aim = SeleneaUltimateWarning.direction(aim,wave.index());
        }
        Vec blink = move == BLINK ? SeleneaBlink.plan(arena,center,bodyFloor,aim,bodyBox,feet(active)) : null;
        if (move == BLINK && blink == null) return null;
        var seals = move == SEALS ? SeleneaSealEncounter.prepare(arena,center,radius,field,ritualOffset,tick,
                targets.stream().map(Participant::seal).toList()) : null;
        if (move == SEALS && seals == null) return null;
        var shape = shape(move,wave);
        List<Vec> marks = List.of();
        if (shape == SeleneaAttackArea.Shape.MARKS) {
            var marked = new java.util.ArrayList<Vec>();
            int count = SeleneaSeals.requiredFor(targets.size());
            for (int i=0;i<count;i++) {
                Vec at=targets.get(Math.floorMod(cursor+i,targets.size())).feet();
                Double y=field ? floor.fieldFloor(at) : floor.nearbyFloor(at);
                if (y != null) marked.add(at.withY(y));
            }
            if (marked.isEmpty()) return null;
            marks=List.copyOf(marked);
        }
        var area = new SeleneaAttackArea(shape,arena.getUuid(),center,aim,marks,radius,field);
        var impact = shape == SeleneaAttackArea.Shape.NONE ? null
                : SeleneaImpact.prepare(move,area,arena,tick,wave == null ? 0 : wave.index(),feet(targets));
        if (shape != SeleneaAttackArea.Shape.NONE && impact == null) return null;
        long duration = move == EXPOSURE ? exposureTicks : move.warningTicks(field);
        long deadline = impact == null ? tick + duration : impact.deadline();
        List<Vec> hints = impact != null ? impact.escapeHints() : seals != null ? seals.anchors() : blink != null ? List.of(blink) : List.of();
        return new Cast(move,aim,impact,seals,blink,wave,new Warning(move,tick,deadline,area,hints,wave));
    }

    private Step advance(long tick, List<Participant> active) {
        var current = cast;
        SeleneaSeals.Result sealResult = current.seals == null ? null
                : current.seals.tick(tick,active.stream().map(Participant::seal).toList());
        if (sealResult != SeleneaSeals.Result.EXPOSURE && tick < current.warning.ends) return Step.EMPTY;
        var hits = current.impact == null ? List.<SeleneaImpact.Hit>of()
                : current.impact.resolve(tick,active.stream().map(Participant::impact).toList());
        Vec blink = current.blink == null ? null : SeleneaBlink.destination(arena,center,current.blink,bodyBox,feet(active));
        cast = null;
        // A boundary-return cast may temporarily interpose while a prior follow-up is queued.
        if (current.move != RETURN || follow == null) {
            if (current.move == ULTIMATE) {
                if (cadence.finishWave(current.wave)) {
                    ultimateStarted = false;
                    follow = INTERLUDE;
                }
                inheritedAim = current.aim;
            } else if (current.move == SEALS) {
                follow = sealResult == SeleneaSeals.Result.EXPOSURE ? EXPOSURE : ECLIPSE;
                exposureTicks = current.seals.exposureTicks();
                inheritedAim = current.aim;
            } else {
                if (current.move == INTRO) cadence.finishIntro();
                var after = cadence.followUp(current.move);
                follow = after == null ? null : after.move();
                inheritedAim = after == null ? null : rotate(current.aim,after.rotationDegrees());
            }
        }
        next = tick;
        return new Step(null,current.warning,hits,blink);
    }

    private boolean inside(Participant p) {
        if (radialSquared(center,p.feet()) > radius * radius) return false;
        if (!field) return Math.abs(p.feet().y()-center.y()) <= 3;
        Double y = floor.fieldFloor(p.feet());
        return y != null && Math.abs(y-center.y()) <= .6;
    }

    private Vec direction(Vec from) {
        var aim = from.sub(center).withY(0);
        return aim.lengthSquared() < .001 ? new Vec(1,0,0) : aim.normalize();
    }

    private static Vec rotate(Vec aim, int angle) {
        return angle == 90 ? new Vec(aim.z(),0,-aim.x()) : aim;
    }

    private static List<Vec> feet(List<Participant> players) { return players.stream().map(Participant::feet).toList(); }

    private static double radialSquared(Vec a, Vec b) {
        double x=a.x()-b.x(), z=a.z()-b.z();
        return x*x+z*z;
    }

    private static SeleneaAttackArea.Shape shape(SeleneaCadence.Move move, SeleneaCadence.Wave wave) {
        return switch (move) {
            case FORK, ECHO -> SeleneaAttackArea.Shape.FORK;
            case MARKS, REPRINT -> SeleneaAttackArea.Shape.MARKS;
            case PASSAGE, TURN_PAGE, ECLIPSE -> SeleneaAttackArea.Shape.PASSAGE;
            case INNER -> SeleneaAttackArea.Shape.INNER;
            case OUTER -> SeleneaAttackArea.Shape.OUTER;
            case ULTIMATE -> SeleneaCadence.waveShape(wave.index());
            case RETURN -> SeleneaAttackArea.Shape.RETURN;
            default -> SeleneaAttackArea.Shape.NONE;
        };
    }

    public record Participant(UUID id, UUID world, Vec feet, double eyeHeight, boolean sneaking, boolean alive) {
        public SeleneaImpact.Participant impact() { return new SeleneaImpact.Participant(id,world,feet,feet.add(0,eyeHeight,0),alive); }
        public SeleneaSealEncounter.Participant seal() { return new SeleneaSealEncounter.Participant(id,world,feet,eyeHeight,sneaking,alive); }
    }
    public record Warning(SeleneaCadence.Move move, long start, long ends, SeleneaAttackArea area,
                   List<Vec> hints, SeleneaCadence.Wave wave) {}
    public record Step(Warning started, Warning ended, List<SeleneaImpact.Hit> hits, Vec blinkDestination) {
        public static final Step EMPTY = new Step(null,null,List.of(),null);
    }
    private record Cast(SeleneaCadence.Move move, Vec aim, SeleneaImpact impact, SeleneaSealEncounter seals,
                        Vec blink, SeleneaCadence.Wave wave, Warning warning) {}
}
