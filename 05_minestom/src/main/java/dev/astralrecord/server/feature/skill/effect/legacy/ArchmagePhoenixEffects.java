package dev.astralrecord.server.feature.skill.effect.legacy;

import dev.astralrecord.server.feature.skill.SkillDefinition;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.block.Block;
import net.minestom.server.particle.Particle;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;
import dev.astralrecord.server.feature.skill.effect.MagicCircles;
import dev.astralrecord.server.feature.skill.effect.MagicDisplays;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 不死鳥の召喚、陣内の味方による標的指定、攻撃、卵からの復帰を管理する。 */
public final class ArchmagePhoenixEffects {
    private static final String ID = "archmage_phoenix_resonance";
    private static final int FIRST_ATTACK = 160;
    private static final int ATTACK_DURATION = 30;
    private static final int HATCH_TICKS = 600;
    private static final double ATTACK_COST = 20;
    private static final double MAX_FLIGHT = 0.65;
    private static final double MAX_ACCELERATION = 0.065;
    private static final double[] EGG_WIDTH = {0.48, 0.83, 1.10, 1.32, 1.40, 1.38, 1.23, 1.04, 0.75, 0.45};

    public record Snapshot(boolean active, double current, double maximum) {}

    private final MagicCircles circles;
    private final WizardMeteorEffects meteors;
    private final ConcurrentHashMap<UUID, Phoenix> states = new ConcurrentHashMap<>();

    public ArchmagePhoenixEffects(MagicCircles circles, WizardMeteorEffects meteors) {
        this.circles = circles;
        this.meteors = meteors;
    }

    public void onDirectMobHit(SkillEffects.Cast cast, LivingEntity target, boolean normalAttack,
                        Supplier<SkillDefinition.Resolved> maximumMeteor) {
        if (!cast.present() || target.getInstance() != cast.instance()) return;
        Player attacker = cast.player();
        var own = states.get(attacker.getUuid());
        if (own != null && own.processingHit) return;
        var binding = cast.passive(ID);
        if (binding != null) {
            if (own != null && !own.valid()) own.finish();
            own = states.get(attacker.getUuid());
            if (own == null && cast.targeting().canHit(cast.instance(), target)) {
                var created = new Phoenix(cast, binding, maximumMeteor);
                if (states.putIfAbsent(attacker.getUuid(), created) == null) {
                    created.start();
                    own = created;
                } else {
                    own = states.get(attacker.getUuid());
                }
            }
            if (own != null && own.valid()) {
                own.recentTarget = target;
                if (normalAttack) own.normalTarget = target;
                own.lastContact = own.age;
            }
        }
        for (var phoenix : states.values()) {
            if (phoenix.body != null && phoenix.valid() && circles.affects(phoenix.cast, attacker)) {
                phoenix.circleTargets.computeIfAbsent(attacker, ignored -> new ConcurrentHashMap<>())
                        .put(target.getUuid(), target);
                phoenix.lastContact = phoenix.age;
            }
        }
    }

    public Snapshot snapshot(Player player) {
        var state = states.get(player.getUuid());
        return state != null && state.valid() ? new Snapshot(true, state.body == null ? 0 : state.energy, state.maximum)
                : new Snapshot(false, 0, 0);
    }

    public void clear(Player player) {
        var state = states.get(player.getUuid());
        if (state != null && state.cast.player() == player) state.finish();
    }

    private final class Phoenix {
        public final SkillEffects.Cast cast;
        public final Supplier<SkillDefinition.Resolved> maximumMeteor;
        public final double maximum;
        public final double rangeSquared;
        public final int delay;
        public final double burningChance;
        public final Map<Player, Map<UUID, LivingEntity>> circleTargets = new ConcurrentHashMap<>();
        public volatile ArchmagePhoenixBody body;
        public MagicDisplays egg;
        public Vec eggPosition;
        public Pos location;
        public Vec motion = Vec.ZERO;
        public Vec previousOwner;
        public LivingEntity recentTarget;
        public LivingEntity normalTarget;
        public LivingEntity attackTarget;
        public double energy;
        public long age;
        public long lastContact;
        public long attackAt = FIRST_ATTACK;
        public long attackEnd;
        public long hatchAt;
        public int additional;
        public int stuck;
        public long recoveryAt = -1000;
        public boolean returning;
        public boolean processingHit;
        public final AtomicBoolean closed = new AtomicBoolean();
        public Task task;

        public Phoenix(SkillEffects.Cast cast, SkillDefinition.Resolved binding, Supplier<SkillDefinition.Resolved> maximumMeteor) {
            this.cast = cast;
            this.maximumMeteor = Objects.requireNonNull(maximumMeteor);
            maximum = value(binding, "phoenixMax", 500);
            double range = value(binding, "targetRange", 50);
            rangeSquared = range * range;
            delay = (int) value(binding, "despawnDelayTicks", 600);
            burningChance = value(binding, "burningChance", 0);
        }

        public boolean valid() {
            return !closed.get() && cast.present() && cast.passive(ID) != null;
        }

        public void start() {
            try {
                if (!spawn(anchor())) {
                    finish();
                    return;
                }
                task = cast.instance().scheduler().scheduleTask(new Supplier<>() {
                    @Override public TaskSchedule get() {
                        try {
                            if (valid() && advance(++age)) return TaskSchedule.nextTick();
                            finish();
                            return TaskSchedule.stop();
                        } catch (RuntimeException | Error failure) {
                            finish();
                            throw failure;
                        }
                    }
                }, TaskSchedule.nextTick());
            } catch (RuntimeException | Error failure) {
                finish();
                throw failure;
            }
        }

        private boolean spawn(Pos at) {
            if (!cast.instance().isChunkLoaded(at)) return false;
            location = at;
            motion = Vec.ZERO;
            previousOwner = cast.player().getPosition().asVec();
            stuck = 0;
            returning = false;
            body = new ArchmagePhoenixBody(cast.instance(), at);
            energy = maximum;
            attackAt = age + FIRST_ATTACK;
            cast.sound(at.asVec(), "block.beacon.activate", 0.65f, 1.3f);
            return true;
        }

        private boolean advance(long now) {
            if (egg != null) {
                if (now >= hatchAt) return hatch();
                if (now % 4 == 0) SkillVisuals.ring(cast.instance(), eggPosition.add(0, 0.7, 0), 0.78, 18, Particle.FLAME);
                return true;
            }
            if (inRange(recentTarget) || now % 20 == 0 && candidate() != null) lastContact = now;
            if (body == null || now - lastContact >= delay) return false;
            if (attackTarget != null && now >= attackEnd) finishAttack(now);
            if (body == null) return true;
            if (attackTarget == null && now >= attackAt) {
                var target = candidate();
                Map<String, Double> stats = cast.supportTargetStats().apply(cast.player());
                additional = (int) Math.clamp(SkillDamage.value(stats == null ? cast.stats() : stats,
                        "PHOENIX_EXTRA_ATTACK_COUNT", 0), 0, Integer.MAX_VALUE);
                if (target == null || !beginAttack(target, now)) attackAt = now + 20;
            }
            if (attackTarget == null) follow(now);
            if ((now & 1) == 0) {
                body.update(location, now);
                Vec spot = location.asVec();
                SkillVisuals.point(cast.instance(), spot.add(0, 0.2, 0), Particle.FLAME);
                if (attackTarget != null) SkillVisuals.ring(cast.instance(), spot, 0.65, 10, Particle.FLAME);
            }
            return true;
        }

        private boolean inRange(LivingEntity target) {
            return target != null && cast.targeting().canHit(cast.instance(), target)
                    && target.getPosition().distanceSquared(cast.player().getPosition()) <= rangeSquared;
        }

        private LivingEntity candidate() {
            if (inRange(normalTarget)) return normalTarget;
            circleTargets.entrySet().removeIf(entry -> {
                entry.getValue().values().removeIf(target -> !inRange(target));
                return entry.getValue().isEmpty() || !circles.affects(cast, entry.getKey());
            });
            return circleTargets.values().stream().flatMap(targets -> targets.values().stream())
                    .min(Comparator.comparingDouble(target ->
                            location.distanceSquared(target.getPosition()))).orElse(null);
        }

        private boolean beginAttack(LivingEntity target, long now) {
            if (energy < ATTACK_COST || !inRange(target)) return false;
            var random = ThreadLocalRandom.current();
            double angle = random.nextDouble(Math.PI * 2);
            double radius = Math.sqrt(random.nextDouble()) * 3;
            Vec center = target.getPosition().asVec();
            Pos at = center.add(Math.cos(angle) * radius, 2.2, Math.sin(angle) * radius).asPos().withLookAt(center);
            if (!cast.instance().isChunkLoaded(at)
                    || !cast.resources().consume(cast.player(), Map.of(SkillDefinition.Resource.MANA, ATTACK_COST))) {
                return false;
            }
            body.update(at, now);
            location = at;
            motion = Vec.ZERO;
            returning = false;
            attackTarget = target;
            attackEnd = now + ATTACK_DURATION;
            cast.sound(location.asVec(), "item.firecharge.use", 0.5f, 1.15f);
            return true;
        }

        private void finishAttack(long now) {
            var target = attackTarget;
            attackTarget = null;
            energy = Math.max(0, energy - ATTACK_COST);
            if (inRange(target)) {
                processingHit = true;
                try {
                    var stats = cast.supportTargetStats().apply(cast.player());
                    var hitRatios = Map.of(SkillDamage.Element.FIRE, 0.30);
                    var result = SkillDamage.hit(cast.targeting(), cast.player(), target,
                            stats == null ? cast.stats() : stats, SkillDamage.Attack.MAGIC,
                            hitRatios, cast.resources().targetStats(target));
                    if (result.damaged() || result.evaded()) {
                        var telemetryMeta = new SkillEffects.TelemetryMeta(0L, ID, ID,
                                0, List.of(), 0L, SkillDefinition.Resource.MANA.name(), ATTACK_COST);
                        cast.resources().skillTelemetryHit(cast.player(), target, telemetryMeta,
                                SkillDamage.Attack.MAGIC, hitRatios, result);
                    }
                    cast.reportHit(target, result);
                    if (result.damaged()) {
                        Vec impact = SkillTargeting.center(target);
                        SkillVisuals.ring(cast.instance(), impact, 0.7, 16, Particle.FLAME);
                        cast.sound(impact, "block.fire.extinguish", 0.45f, 1.6f);
                        if (burningChance > 0) {
                            cast.condition(target, SkillConditions.Type.BURNING, burningChance, 60, 1);
                        }
                    }
                } finally {
                    processingHit = false;
                }
            }
            if (energy <= 0) {
                becomeEgg(now);
                return;
            }
            var next = additional > 0 ? candidate() : null;
            if (next != null && beginAttack(next, now)) {
                additional--;
            } else {
                additional = 0;
                returning = true;
                attackAt = now + FIRST_ATTACK;
            }
        }

        private void becomeEgg(long now) {
            Vec at = location.asVec();
            var floor = SkillTargeting.blockHit(cast.instance(), at, new Vec(0, -6, 0));
            eggPosition = floor == null ? at.add(0, -1.2, 0) : floor.position().add(0, 0.08, 0);
            body.close();
            body = null;
            egg = new MagicDisplays(cast.instance());
            for (int index = 0; index < EGG_WIDTH.length; index++) {
                Block block = index % 3 == 0 ? Block.SHROOMLIGHT
                        : index % 2 == 0 ? Block.ORANGE_STAINED_GLASS : Block.MAGMA_BLOCK;
                egg.add(eggPosition.add(0, 0.15 + index * 0.19, 0), block,
                        new Vec(EGG_WIDTH[index], 0.18, EGG_WIDTH[index]), 0, 0);
            }
            hatchAt = now + HATCH_TICKS;
            cast.sound(eggPosition, "block.respawn_anchor.set_spawn", 0.6f, 1.25f);
        }

        private boolean hatch() {
            Vec impact = eggPosition;
            egg.close();
            egg = null;
            eggPosition = null;
            if (!spawn(impact.add(0, 1.5, 0).asPos())) return false;
            lastContact = age;
            cast.sound(impact, "entity.firework_rocket.twinkle", 0.65f, 0.9f);
            var maximum = maximumMeteor.get();
            if (maximum != null) meteors.phoenixHatch(cast, impact, maximum);
            return true;
        }

        private Pos anchor() {
            Pos owner = cast.player().getPosition().withPitch(0);
            Vec desired = owner.asVec().sub(owner.direction().mul(1.9)).add(0, 2.4, 0);
            Vec eye = owner.asVec().add(0, cast.player().getEyeHeight(), 0);
            Vec delta = desired.sub(eye);
            var wall = SkillTargeting.blockHit(cast.instance(), eye, delta);
            if (wall != null) desired = eye.add(delta.normalize().mul(Math.max(0, eye.distance(wall.position()) - 0.6)));
            return desired.asPos(owner.yaw(), 0);
        }

        private void follow(long now) {
            Pos anchor = anchor();
            Vec owner = cast.player().getPosition().asVec();
            Vec velocity = limit(owner.sub(previousOwner), MAX_FLIGHT);
            previousOwner = owner;
            Vec displacement = anchor.asVec().sub(location);
            if (returning && displacement.lengthSquared() <= 16) returning = false;
            boolean disconnected = displacement.lengthSquared() > 24 * 24;
            if (!returning && (disconnected || stuck >= 40) && now - recoveryAt >= (disconnected ? 20 : 100)
                    && cast.instance().isChunkLoaded(anchor)) {
                location = anchor;
                motion = Vec.ZERO;
                stuck = 0;
                recoveryAt = now;
                return;
            }
            Vec desired = limit(displacement.mul(0.18).add(velocity.mul(0.8))
                    .add(0, Math.sin(now * 0.12) * 0.12 * 0.18, 0), MAX_FLIGHT);
            motion = limit(motion.add(limit(desired.sub(motion).mul(0.32), MAX_ACCELERATION)), MAX_FLIGHT);
            Vec start = location.asVec();
            var wall = SkillTargeting.blockHit(cast.instance(), start, motion);
            Vec step = wall == null ? motion : motion.normalize().mul(Math.max(0, wall.clearDistance() - 0.05));
            if (!cast.instance().isChunkLoaded(start.add(step))) step = Vec.ZERO;
            double before = displacement.lengthSquared();
            double after = displacement.sub(step).lengthSquared();
            stuck = before > 1 && motion.lengthSquared() > 0.01 && before - after < 0.02 ? stuck + 1 : 0;
            float desiredYaw = horizontalSpeed(motion) > 0.0064
                    ? (float) Math.toDegrees(Math.atan2(-motion.x(), motion.z())) : anchor.yaw();
            float turn = (float) Math.IEEEremainder(desiredYaw - location.yaw(), 360);
            location = start.add(step).asPos(location.yaw() + Math.clamp(turn, -8, 8), 0);
        }

        public void finish() {
            if (!closed.compareAndSet(false, true)) return;
            states.remove(cast.player().getUuid(), this);
            if (task != null) task.cancel();
            if (body != null) body.close();
            if (egg != null) egg.close();
            circleTargets.clear();
        }
    }

    private static double value(SkillDefinition.Resolved binding, String key, double fallback) {
        var raw = binding.params().get(key);
        if (raw == null || !raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isNumber()) return fallback;
        double value = raw.getAsDouble();
        return Double.isFinite(value) && value >= 0 ? value : fallback;
    }

    private static Vec limit(Vec value, double maximum) {
        double length = value.length();
        return length > maximum ? value.mul(maximum / length) : value;
    }

    private static double horizontalSpeed(Vec value) {
        return value.x() * value.x() + value.z() * value.z();
    }
}
