package dev.astralrecord.server.feature.skill;

import static dev.astralrecord.server.feature.skill.SkillDefinition.Resource.ENERGY;

import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.coordinate.Vec;
import dev.astralrecord.server.feature.player.DodgeChargeHud;

/** 接続中のキャラクター一人分の短押しドッジとジャストドッジ。 */
public final class SkillFootwork {
    private static final int CHARGE_RECOVERY_TICKS = 40;
    public static final int SNEAK_DODGE_WINDOW_TICKS = 5;
    public record Start(Vec point, long tick) {}

    private long nextCharge;
    private int capacity = 1;
    private int charges = 1;
    private boolean initialized;
    private boolean sneaking;
    private Start start;
    private long dodgeUntil;
    private double recovery;
    private boolean recoveryPending;

    public boolean needsSneakCheck(boolean pressed) { return pressed != sneaking || start != null; }

    /** キーが押されたままでも、移動や操作が止められた時点でこの入力を無効にする。 */
    public boolean observeSneak(boolean pressed, boolean blocked) {
        boolean changed = pressed != sneaking;
        sneaking = pressed;
        if (!blocked) return changed;
        start = null;
        return false;
    }
    public void start(Vec point, long tick) { start = new Start(point, tick); }

    public Start release() {
        var value = start;
        start = null;
        return value;
    }

    public Component dodgeWindowHud(long now) {
        if (start == null || now < start.tick()) return Component.empty();
        long elapsed = now - start.tick();
        if (elapsed >= SNEAK_DODGE_WINDOW_TICKS) return Component.empty();
        int filled = 10 - (int) (10 * elapsed / SNEAK_DODGE_WINDOW_TICKS);
        return Component.text("DODGE ", NamedTextColor.GOLD)
                .append(Component.text("▰".repeat(filled), NamedTextColor.GREEN))
                .append(Component.text("▰".repeat(10 - filled), NamedTextColor.DARK_GRAY));
    }

    public void recharge(long now, double additional) {
        int newCapacity = capacity(additional);
        if (!initialized) {
            initialized = true;
            capacity = newCapacity;
            charges = capacity;
            return;
        }
        recover(now);
        capacity = newCapacity;
        charges = Math.min(charges, capacity);
        if (charges == capacity) nextCharge = 0;
        else if (nextCharge == 0) nextCharge = now + CHARGE_RECOVERY_TICKS;
    }

    private void recover(long now) {
        if (nextCharge == 0 || now < nextCharge) return;
        long elapsedCharges = 1 + (now - nextCharge) / CHARGE_RECOVERY_TICKS;
        charges = (int) Math.min(capacity, charges + elapsedCharges);
        nextCharge = charges == capacity ? 0 : nextCharge + elapsedCharges * CHARGE_RECOVERY_TICKS;
    }

    private static int capacity(double additional) {
        return 1 + (int) Math.clamp(additional, 0d, 5d);
    }

    public void refillAfterDeath(double additional) {
        refillCharges(additional);
        clear();
    }

    public void refillCharges(double additional) {
        initialized = true;
        capacity = capacity(additional);
        charges = capacity;
        nextCharge = 0;
    }

    public boolean spend(long now, SkillCasting casting, double energy) {
        recover(now);
        if (charges == 0 || !casting.consume(Map.of(ENERGY, energy))) return false;
        initialized = true;
        charges--;
        if (nextCharge == 0) nextCharge = now + CHARGE_RECOVERY_TICKS;
        return true;
    }

    public DodgeChargeHud.State chargeView(long now) {
        long remaining = nextCharge == 0 ? 0 : Math.max(0L, nextCharge - now);
        int stage = nextCharge == 0 ? 0 : Math.clamp(1 + (int) ((1 - remaining / (double) CHARGE_RECOVERY_TICKS) * 5), 1, 5);
        return new DodgeChargeHud.State(charges, capacity, stage);
    }

    public void dodged(long now, int duration, double recovery) {
        dodgeUntil = now + Math.max(0, duration);
        this.recovery = Math.max(0, recovery);
        recoveryPending = true;
    }

    public enum Evade {
        NONE, FIRST, REPEAT
    }

    public Evade evade(long now, SkillCasting casting) {
        if (now >= dodgeUntil) return Evade.NONE;
        if (recoveryPending) {
            if (recovery > 0) casting.recover(ENERGY, recovery);
            recovery = 0d;
            recoveryPending = false;
            return Evade.FIRST;
        }
        return Evade.REPEAT;
    }

    public void clear() {
        start = null;
        dodgeUntil = 0;
        recovery = 0d;
        recoveryPending = false;
    }
}
