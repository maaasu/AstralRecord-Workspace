package dev.astralrecord.dev2.core;

import static dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource.ENERGY;

import dev.astralrecord.dev2.feature.skill.SkillCasting;
import java.util.Map;
import net.minestom.server.coordinate.Vec;

/** 接続中のキャラクター一人分の短押しドッジとジャストドッジ。 */
final class SkillFootwork {
    private static final int CHARGE_RECOVERY_TICKS = 40;
    record Start(Vec point, long tick) {}

    private long nextCharge;
    private int capacity = 1;
    private int charges = 1;
    private boolean sneaking;
    private Start start;
    private long dodgeUntil;
    private double recovery;

    boolean sneaking() { return sneaking; }
    void sneaking(boolean sneaking) { this.sneaking = sneaking; }
    void start(Vec point, long tick) { start = new Start(point, tick); }

    Start release() {
        var value = start;
        start = null;
        return value;
    }

    void recharge(long now, double additional) {
        int newCapacity = 1 + (int) Math.clamp(additional, 0d, 5d);
        charges = Math.clamp(charges + newCapacity - capacity, 0, newCapacity);
        capacity = newCapacity;
        if (nextCharge == 0 || now < nextCharge) return;
        long elapsedCharges = 1 + (now - nextCharge) / CHARGE_RECOVERY_TICKS;
        charges = (int) Math.min(capacity, charges + elapsedCharges);
        nextCharge = charges == capacity ? 0 : nextCharge + elapsedCharges * CHARGE_RECOVERY_TICKS;
    }

    boolean spend(long now, SkillCasting casting, double energy) {
        if (charges == 0 || !casting.consume(Map.of(ENERGY, energy))) return false;
        charges--;
        if (nextCharge == 0) nextCharge = now + CHARGE_RECOVERY_TICKS;
        return true;
    }

    void dodged(long now, int duration, double recovery) {
        dodgeUntil = now + Math.max(0, duration);
        this.recovery = Math.max(0, recovery);
    }

    boolean evade(long now, SkillCasting casting) {
        if (now >= dodgeUntil) return false;
        if (recovery > 0) {
            casting.recover(ENERGY, recovery);
            recovery = 0d;
        }
        return true;
    }

    void clear() {
        start = null;
        dodgeUntil = 0;
        recovery = 0d;
    }
}
