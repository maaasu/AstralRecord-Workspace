package dev.astralrecord.server.feature.skill.effect;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.skill.SkillDefinition;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.tag.Tag;

/**
 * プレイヤーに対する汎用的な防御介入（無敵・ダメージ軽減・反射・味方肩代わり・致死回避・カウンター発火）を管理する。
 */
public final class SkillDefenseGuards {
    /** 反射・肩代わりなどの内部派生ダメージであることを示し、再帰ループを防ぐタグ。 */
    public static final Tag<Boolean> INTERNAL_DAMAGE =
            Tag.<Boolean>Transient("astralrecord.skill.internal_damage").defaultValue(false);

    public record GuardSpec(
            String guardId,
            Instance world,
            long expiresAtTick,
            int remainingCharges,
            double damageMultiplier,
            double reflectRatio,
            UUID redirectToPlayerId,
            double redirectRatio,
            double redirectRange,
            boolean preventDeath,
            double reviveHealthRatio,
            String triggerSkillId,
            String triggerTimerId,
            JsonObject triggerState,
            UUID ownerPlayerId,
            JsonObject castParams,
            Set<String> castSigils,
            List<SkillDefinition.SigilBehavior> castSigilBehaviors) {

        public GuardSpec {
            castSigilBehaviors = castSigilBehaviors == null ? List.of() : List.copyOf(castSigilBehaviors);
        }

        public boolean active(Player victim, long now) {
            return world != null && victim.getInstance() == world && !victim.isDead() && now < expiresAtTick;
        }

        public boolean deathOnly() {
            return preventDeath
                    && Math.abs(damageMultiplier - 1.0d) < 1.0e-6
                    && reflectRatio <= 0d
                    && redirectToPlayerId == null;
        }

        public GuardSpec withDecrementedCharge() {
            return new GuardSpec(
                    guardId, world, expiresAtTick, remainingCharges - 1,
                    damageMultiplier, reflectRatio, redirectToPlayerId, redirectRatio, redirectRange,
                    preventDeath, reviveHealthRatio, triggerSkillId, triggerTimerId, triggerState,
                    ownerPlayerId, castParams, castSigils, castSigilBehaviors);
        }
    }

    public record TriggeredCallback(
            UUID ownerPlayerId,
            String skillId,
            String timerId,
            JsonObject state,
            JsonObject castParams,
            Set<String> castSigils,
            List<SkillDefinition.SigilBehavior> castSigilBehaviors) {
        public TriggeredCallback {
            castSigilBehaviors = castSigilBehaviors == null ? List.of() : List.copyOf(castSigilBehaviors);
        }
    }

    public record Outcome(
            double damageMultiplier,
            double reflectRatio,
            UUID redirectToPlayerId,
            double redirectRatio,
            double redirectRange,
            boolean preventDeath,
            double reviveHealthRatio,
            List<TriggeredCallback> callbacks) {
        public static final Outcome NONE = new Outcome(1.0d, 0.0d, null, 0.0d, 0.0d, false, 0.0d, List.of());
    }

    public record DeathPreventionOutcome(
            boolean preventDeath,
            double reviveHealthRatio,
            List<TriggeredCallback> callbacks) {
        public static final DeathPreventionOutcome NONE = new DeathPreventionOutcome(false, 0.0d, List.of());
    }

    private static final class State {
        volatile Instance invulnWorld;
        volatile long invulnerableUntil;
        final Map<String, GuardSpec> guards = new ConcurrentHashMap<>();
    }

    private static final Tag<State> STATE = Tag.Transient("astralrecord.skill.defense_guards");

    private SkillDefenseGuards() {}

    public static void setInvulnerable(Player target, long durationTicks) {
        if (target == null || target.getInstance() == null || target.isDead() || durationTicks <= 0) return;
        State state = stateFor(target);
        long now = target.getAliveTicks();
        long until = now + Math.min(durationTicks, Long.MAX_VALUE - now);
        synchronized (state) {
            if (state.invulnWorld != target.getInstance() || until > state.invulnerableUntil) {
                state.invulnWorld = target.getInstance();
                state.invulnerableUntil = until;
            }
        }
    }

    public static boolean isInvulnerable(Player target) {
        if (target == null) return false;
        State state = target.getTag(STATE);
        if (state == null) return false;
        return state.invulnWorld != null && state.invulnWorld == target.getInstance()
                && target.getAliveTicks() < state.invulnerableUntil;
    }

    public static void setGuard(Player target, GuardSpec spec) {
        if (target == null || spec == null || spec.guardId() == null || spec.guardId().isBlank()) return;
        if (target.getInstance() == null || target.isDead()) return;
        stateFor(target).guards.put(spec.guardId(), spec);
    }

    public static void removeGuard(Player target, String guardId) {
        if (target == null || guardId == null || guardId.isBlank()) return;
        State state = target.getTag(STATE);
        if (state != null) state.guards.remove(guardId);
    }

    public static void clear(Player target) {
        if (target == null) return;
        State state = target.getTag(STATE);
        if (state != null) {
            state.invulnerableUntil = 0L;
            state.invulnWorld = null;
            state.guards.clear();
        }
        target.removeTag(STATE);
    }

    /**
     * 第1段階: 軽減・反射・肩代わり・通常カウンター用のガード（非 deathOnly）を評価・消費する。
     */
    public static Outcome evaluateMitigation(Player victim, double incomingAmount) {
        if (victim == null || incomingAmount <= 0d) return Outcome.NONE;
        State state = victim.getTag(STATE);
        if (state == null || state.guards.isEmpty()) return Outcome.NONE;

        long now = victim.getAliveTicks();
        double multiplier = 1.0d;
        double reflect = 0.0d;
        UUID redirectTo = null;
        double redirectRatio = 0.0d;
        double redirectRange = 0.0d;
        boolean preventDeath = false;
        double reviveHealthRatio = 0.0d;
        List<TriggeredCallback> callbacks = new ArrayList<>();

        for (var entry : List.copyOf(state.guards.entrySet())) {
            String id = entry.getKey();
            GuardSpec spec = entry.getValue();
            if (!spec.active(victim, now)) {
                state.guards.remove(id, spec);
                continue;
            }
            if (spec.deathOnly()) continue;

            multiplier *= Math.clamp(spec.damageMultiplier(), 0.0d, 10.0d);
            if (spec.reflectRatio() > 0d) {
                reflect += spec.reflectRatio();
            }
            if (spec.redirectToPlayerId() != null && spec.redirectRatio() > redirectRatio) {
                redirectTo = spec.redirectToPlayerId();
                redirectRatio = Math.clamp(spec.redirectRatio(), 0.0d, 1.0d);
                redirectRange = spec.redirectRange();
            }
            if (spec.preventDeath()) {
                preventDeath = true;
                reviveHealthRatio = Math.max(reviveHealthRatio, Math.clamp(spec.reviveHealthRatio(), 0.0d, 1.0d));
            }
            addCallback(callbacks, spec);
            consumeCharge(state, id, spec);
        }
        return new Outcome(multiplier, Math.min(reflect, 5.0d), redirectTo, redirectRatio, redirectRange,
                preventDeath, reviveHealthRatio, callbacks);
    }

    /**
     * 第2段階: 軽減・肩代わり・シールド吸収後に実際に致死ダメージとなる時のみ、deathOnly ガードを評価・消費する。
     */
    public static DeathPreventionOutcome evaluateDeathPrevention(Player victim) {
        if (victim == null) return DeathPreventionOutcome.NONE;
        State state = victim.getTag(STATE);
        if (state == null || state.guards.isEmpty()) return DeathPreventionOutcome.NONE;

        long now = victim.getAliveTicks();
        boolean preventDeath = false;
        double reviveHealthRatio = 0.0d;
        List<TriggeredCallback> callbacks = new ArrayList<>();

        for (var entry : List.copyOf(state.guards.entrySet())) {
            String id = entry.getKey();
            GuardSpec spec = entry.getValue();
            if (!spec.active(victim, now)) {
                state.guards.remove(id, spec);
                continue;
            }
            if (!spec.deathOnly()) continue;

            preventDeath = true;
            reviveHealthRatio = Math.max(reviveHealthRatio, Math.clamp(spec.reviveHealthRatio(), 0.0d, 1.0d));
            addCallback(callbacks, spec);
            consumeCharge(state, id, spec);
            break;
        }
        return preventDeath
                ? new DeathPreventionOutcome(true, reviveHealthRatio, callbacks)
                : DeathPreventionOutcome.NONE;
    }

    private static void addCallback(List<TriggeredCallback> callbacks, GuardSpec spec) {
        if (spec.triggerSkillId() != null && !spec.triggerSkillId().isBlank()
                && spec.triggerTimerId() != null && !spec.triggerTimerId().isBlank()) {
            callbacks.add(new TriggeredCallback(
                    spec.ownerPlayerId(),
                    spec.triggerSkillId(),
                    spec.triggerTimerId(),
                    spec.triggerState() != null ? spec.triggerState().deepCopy() : new JsonObject(),
                    spec.castParams() != null ? spec.castParams().deepCopy() : new JsonObject(),
                    spec.castSigils() != null ? Set.copyOf(spec.castSigils()) : Set.of(),
                    spec.castSigilBehaviors() != null ? List.copyOf(spec.castSigilBehaviors()) : List.of()));
        }
    }

    private static void consumeCharge(State state, String id, GuardSpec spec) {
        if (spec.remainingCharges() > 0) {
            if (spec.remainingCharges() <= 1) {
                state.guards.remove(id, spec);
            } else {
                state.guards.replace(id, spec, spec.withDecrementedCharge());
            }
        }
    }

    private static State stateFor(Player target) {
        State state = target.getTag(STATE);
        if (state == null) {
            state = new State();
            target.setTag(STATE, state);
        }
        return state;
    }
}
