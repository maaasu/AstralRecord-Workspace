package dev.astralrecord.server.feature.challenge.boss.morgras;

import java.util.Objects;
import java.util.UUID;

/** Once per instance: protection at 30%, then three independently warned waves. */
public final class MorgrasRitualClock {
    public static final double HEALTH_FRACTION = .30;
    public static final int WAVE_TICKS = 60, WAVES = 3;
    public record Scope(UUID run, UUID instance, int bossId) {}
    public enum Event { NONE, OPEN, IMPACT, FINISH, CANCEL }
    public record Wave(int index, long start, long end) {}
    public record Step(Event event, Wave impact, Wave opened) {}
    private static final Step NONE = new Step(Event.NONE, null, null);

    private final Scope owner;
    private Wave current;
    private long lastTick = -1;
    private boolean consumed;

    public MorgrasRitualClock(Scope scope) { owner = Objects.requireNonNull(scope); }

    public double limitedDamage(Scope scope, double hp, double maximum, double damage) {
        if (!owner.equals(scope) || consumed || !valid(hp,maximum) || !(damage > 0)) return damage;
        if (current != null) return 0;
        return Math.clamp(damage, 0, Math.max(0, hp - maximum * HEALTH_FRACTION));
    }

    public Step advance(Scope scope, long tick, boolean eligible, double hp, double maximum) {
        if (!owner.equals(scope) || tick < 0 || tick <= lastTick || tick > Long.MAX_VALUE - WAVE_TICKS - 5 || consumed) return NONE;
        lastTick = tick;
        if (!eligible || !valid(hp, maximum)) {
            if (current == null) return NONE;
            current = null;
            consumed = true;
            return new Step(Event.CANCEL,null,null);
        }
        if (current == null) {
            if (hp > maximum * HEALTH_FRACTION + .000001) return NONE;
            current = wave(0,tick);
            return new Step(Event.OPEN,null,current);
        }
        if (tick < current.end()) return NONE;
        var impact = current;
        if (impact.index() + 1 == WAVES) {
            current = null;
            consumed = true;
            return new Step(Event.FINISH,impact,null);
        }
        current = wave(impact.index()+1,tick);
        return new Step(Event.IMPACT,impact,current);
    }

    private static Wave wave(int index, long at) {
        return new Wave(index,at,at + WAVE_TICKS + Math.floorMod(-at,5));
    }

    public boolean running() { return current != null; }
    private static boolean valid(double hp,double maximum) {
        return Double.isFinite(hp) && Double.isFinite(maximum) && hp > 0 && maximum > 0;
    }
}
