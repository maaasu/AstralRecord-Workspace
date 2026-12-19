package dev.astralrecord.server.feature.skill.effect;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.combat.effect.CueAudience;
import dev.astralrecord.server.feature.skill.effect.SkillConditions.Type;
import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.BlockDisplayMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.sound.SoundEvent;

/**
 * モブの状態異常・行動阻害の視覚演出を管理する。
 *
 * <p>旧 Paper 版の ConditionDisplayService / SharedParticleDefinitions と同じ粒子・色・氷 BlockDisplay を
 * モブ向けに再現する。バニラの fireTicks は実ダメージを伴うため、炎上見た目はメタデータ {@code onFire} のみで表現する。</p>
 */
final class MobConditionVisuals {
    /** 継続表示の更新間隔（旧版 ConditionDisplayTask と同じ 10 tick = 0.5 秒）。 */
    static final long INTERVAL_TICKS = 10L;
    private static final double PARTICLE_RADIUS = 48d;
    private static final double SOUND_RADIUS = 24d;
    private static final int FROZEN_INTERPOLATION_TICKS = 10;

    private static final Particle FLAME = Particle.FLAME;
    private static final Particle POISON_DUST = Particle.DUST.withProperties(TextColor.color(100, 235, 70), 1.05f);
    private static final Particle ICE_DUST = Particle.DUST.withProperties(TextColor.color(125, 220, 255), 0.9f);
    private static final Particle SHOCKED_SPARK = Particle.ELECTRIC_SPARK;
    private static final Particle WEAKNESS_DUST = Particle.DUST.withProperties(TextColor.color(110, 70, 130), 0.9f);
    private static final Particle HEALING_INHIBITION_DUST = Particle.DUST.withProperties(TextColor.color(175, 30, 65), 0.95f);
    private static final Particle BLINDNESS_SMOKE = Particle.SMOKE;
    private static final Particle BOUND_DUST = Particle.DUST.withProperties(TextColor.color(130, 110, 90), 0.9f);

    private static final Vec FLAME_OFFSET = new Vec(0.22, 0.32, 0.22);
    private static final Vec POISON_OFFSET = new Vec(0.24, 0.32, 0.24);
    private static final Vec ICE_OFFSET = new Vec(0.20, 0.24, 0.20);
    private static final Vec SHOCKED_OFFSET = new Vec(0.28, 0.42, 0.28);
    private static final Vec WEAKNESS_OFFSET = new Vec(0.20, 0.24, 0.20);
    private static final Vec HEALING_INHIBITION_OFFSET = new Vec(0.22, 0.26, 0.22);
    private static final Vec BLINDNESS_OFFSET = new Vec(0.22, 0.28, 0.22);
    private static final Vec BOUND_OFFSET = new Vec(0.30, 0.12, 0.30);
    private static final Vec STUN_OFFSET = new Vec(0.25, 0.12, 0.25);
    private static final Vec SILENCE_OFFSET = new Vec(0.22, 0.18, 0.22);

    static final class State {
        private boolean fireOn;
        private boolean frozenWanted;
        private boolean disposed;
        private int frozenGeneration;
        private Entity frozenDisplay;
        private float frozenWidth;
        private float frozenHeight;
    }

    record Snapshot(Set<Type> conditions, boolean bound, boolean stunned, boolean silenced) {
        static Snapshot copy(Set<Type> conditions, boolean bound, boolean stunned, boolean silenced) {
            return new Snapshot(conditions.isEmpty() ? Set.of() : EnumSet.copyOf(conditions), bound, stunned, silenced);
        }

        boolean empty() {
            return conditions.isEmpty() && !bound && !stunned && !silenced;
        }
    }

    enum CrowdControl { BOUND, STUNNED, SILENCED }

    private MobConditionVisuals() {}

    /** 付与時の即時同期と単発パルス演出を行う。 */
    static void showApplied(LivingEntity target, State state, Snapshot snapshot, Type applied) {
        if (target instanceof Player) return;
        sync(target, state, snapshot, true);
        pulse(target, applied);
    }

    /** 行動阻害の付与時に単発パルス演出と同期を行う。 */
    static void showCrowdControl(LivingEntity target, State state, Snapshot snapshot, CrowdControl control) {
        if (target instanceof Player) return;
        sync(target, state, snapshot, false);
        var world = target.getInstance();
        if (world == null || target.isDead() || target.isRemoved()) return;
        emitCrowdControl(world, target, control);
    }

    /** 炎上メタデータ・氷 BlockDisplay を現在状態へ同期し、必要なら継続粒子を送る。 */
    static void sync(LivingEntity target, State state, Snapshot snapshot, boolean emitParticles) {
        if (target instanceof Player) return;
        var world = target.getInstance();
        if (world == null || !target.isActive() || target.isDead() || target.isRemoved()) {
            clear(target, state, true);
            return;
        }
        if (snapshot.empty()) {
            // slow 単独など継続中の TargetState を破棄せずに見た目だけ戻す。
            resetActiveVisuals(target, state);
            return;
        }
        boolean burning = snapshot.conditions().contains(Type.BURNING);
        boolean frozen = snapshot.conditions().contains(Type.FROZEN);
        synchronized (state) {
            if (state.disposed) return;
            setFireVisual(target, state, burning);
        }
        if (frozen) refreshFrozenDisplay(target, world, state);
        else clearFrozenDisplay(state);

        if (!emitParticles) return;
        var center = bodyCenter(target);
        boolean iceEmitted = false;
        for (Type type : snapshot.conditions()) {
            if (type == Type.CHILLED || type == Type.FROZEN) {
                if (iceEmitted) continue;
                iceEmitted = true;
            }
            var packet = conditionParticle(type, center);
            if (packet != null) sendParticle(world, center, packet);
        }
        if (snapshot.bound()) emitCrowdControl(world, target, CrowdControl.BOUND);
        if (snapshot.stunned()) emitCrowdControl(world, target, CrowdControl.STUNNED);
        if (snapshot.silenced()) emitCrowdControl(world, target, CrowdControl.SILENCED);
    }

    /** 付与時の単発パルス演出。毒は旧版と同様に効果音を添える。 */
    private static void pulse(LivingEntity target, Type type) {
        var world = target.getInstance();
        if (world == null || !target.isActive() || target.isDead() || target.isRemoved()) return;
        var center = bodyCenter(target).add(0, 0.1, 0);
        var packet = conditionParticle(type, center);
        if (packet != null) sendParticle(world, center, packet);
        if (type == Type.POISON) {
            var soundPos = target.getPosition();
            var sound = new SoundEffectPacket(SoundEvent.ENTITY_WITCH_DRINK, Sound.Source.HOSTILE,
                    soundPos, 0.45f, 1.35f, ThreadLocalRandom.current().nextLong());
            CueAudience.send(CueAudience.viewers(world, soundPos, SOUND_RADIUS, CueAudience.javaSoundRange(0.45f)), sound);
        }
    }

    /** 状態を破棄せず、炎上見た目と氷 Display だけを戻す（slow 単独時の再付与を妨げない）。 */
    private static void resetActiveVisuals(LivingEntity target, State state) {
        Entity display;
        synchronized (state) {
            if (state.disposed) return;
            state.frozenWanted = false;
            state.frozenGeneration++;
            display = state.frozenDisplay;
            state.frozenDisplay = null;
            setFireVisual(target, state, false);
        }
        removeDisplay(display);
    }

    /**
     * 全演出を解除し、完了待ちの氷 Display も破棄する。
     *
     * @param resetFire 別の新しい TargetState に置き換わっていない場合のみ {@code onFire} をオフにする
     */
    static void clear(LivingEntity target, State state, boolean resetFire) {
        if (target instanceof Player) return;
        Entity display;
        synchronized (state) {
            state.disposed = true;
            state.frozenWanted = false;
            state.frozenGeneration++;
            display = state.frozenDisplay;
            state.frozenDisplay = null;
            if (resetFire) setFireVisual(target, state, false);
            else state.fireOn = false;
        }
        removeDisplay(display);
    }

    private static void setFireVisual(LivingEntity target, State state, boolean on) {
        if (state.fireOn == on) return;
        state.fireOn = on;
        target.getEntityMeta().setOnFire(on);
    }

    private static void refreshFrozenDisplay(LivingEntity target, Instance world, State state) {
        Pos position = target.getPosition().withView(0f, 0f);
        float width = (float) Math.max(0.9d, target.getBoundingBox().width() + 0.35d);
        float height = (float) Math.max(1.0d, target.getBoundingBox().height() + 0.25d);
        Entity existing;
        boolean resize = false;
        int generation;
        synchronized (state) {
            if (state.disposed) return;
            state.frozenWanted = true;
            existing = state.frozenDisplay;
            if (existing != null && !existing.isRemoved()
                    && (existing.getInstance() == null || existing.getInstance() == world)) {
                resize = Math.abs(state.frozenWidth - width) > 1e-3f
                        || Math.abs(state.frozenHeight - height) > 1e-3f;
                if (resize) {
                    state.frozenWidth = width;
                    state.frozenHeight = height;
                }
                generation = -1;
            } else {
                state.frozenDisplay = null;
                generation = ++state.frozenGeneration;
            }
        }
        if (generation == -1) {
            if (resize) updateFrozenTransform(existing, width, height);
            if (existing.getInstance() == world && existing.getPosition().distanceSquared(position) > 1e-4) {
                existing.teleport(position);
            }
            return;
        }
        removeDisplay(existing);

        var display = new Entity(EntityType.BLOCK_DISPLAY);
        display.setNoGravity(true);
        display.setHasPhysics(false);
        display.editEntityMeta(BlockDisplayMeta.class, meta -> {
            meta.setBlockState(Block.ICE);
            meta.setPosRotInterpolationDuration(FROZEN_INTERPOLATION_TICKS);
            meta.setViewRange(1f);
            meta.setTranslation(new Vec(-width / 2f, 0f, -width / 2f));
            meta.setScale(new Vec(width, height, width));
        });
        synchronized (state) {
            if (state.disposed || !state.frozenWanted || state.frozenGeneration != generation) return;
            state.frozenDisplay = display;
            state.frozenWidth = width;
            state.frozenHeight = height;
        }
        if (display.isRemoved()) return;
        var registration = display.setInstance(world, position);
        if (registration == null) {
            synchronized (state) {
                if (state.frozenDisplay == display) state.frozenDisplay = null;
            }
            removeDisplay(display);
            return;
        }
        registration.whenComplete((ignored, error) -> {
            if (error != null) ServerExceptions.report("MobConditionVisuals#refreshFrozenDisplay", error);
            boolean keep;
            synchronized (state) {
                keep = error == null && !state.disposed && state.frozenWanted
                        && state.frozenGeneration == generation && state.frozenDisplay == display
                        && target.getInstance() == world && !target.isDead() && !target.isRemoved();
                if (!keep && state.frozenDisplay == display) state.frozenDisplay = null;
            }
            if (!keep) removeDisplay(display);
        });
    }

    private static void updateFrozenTransform(Entity display, float width, float height) {
        display.editEntityMeta(BlockDisplayMeta.class, meta -> {
            meta.setTranslation(new Vec(-width / 2f, 0f, -width / 2f));
            meta.setScale(new Vec(width, height, width));
        });
    }

    private static void clearFrozenDisplay(State state) {
        Entity display;
        synchronized (state) {
            state.frozenWanted = false;
            state.frozenGeneration++;
            display = state.frozenDisplay;
            state.frozenDisplay = null;
        }
        removeDisplay(display);
    }

    private static void removeDisplay(Entity display) {
        if (display != null && !display.isRemoved()) display.remove();
    }

    private static Pos bodyCenter(LivingEntity target) {
        double height = Math.max(0.8d, target.getBoundingBox().height() * 0.5d);
        return target.getPosition().add(0, height, 0);
    }

    private static ParticlePacket conditionParticle(Type type, Pos center) {
        return switch (type) {
            case BURNING -> new ParticlePacket(FLAME, center, FLAME_OFFSET, 0.01f, 4);
            case POISON -> new ParticlePacket(POISON_DUST, center, POISON_OFFSET, 0f, 8);
            case CHILLED, FROZEN -> new ParticlePacket(ICE_DUST, center, ICE_OFFSET, 0f, 4);
            case SHOCKED -> new ParticlePacket(SHOCKED_SPARK, center, SHOCKED_OFFSET, 0.035f, 10);
            case WEAKNESS -> new ParticlePacket(WEAKNESS_DUST, center, WEAKNESS_OFFSET, 0f, 4);
            case HEALING_INHIBITION -> new ParticlePacket(HEALING_INHIBITION_DUST, center, HEALING_INHIBITION_OFFSET, 0f, 4);
            case BLINDNESS -> new ParticlePacket(BLINDNESS_SMOKE, center, BLINDNESS_OFFSET, 0.01f, 4);
        };
    }

    private static void emitCrowdControl(Instance world, LivingEntity target, CrowdControl control) {
        double height = Math.max(0.8d, target.getBoundingBox().height());
        Pos origin;
        ParticlePacket packet;
        switch (control) {
            case BOUND -> {
                origin = target.getPosition().add(0, 0.2, 0);
                packet = new ParticlePacket(BOUND_DUST, origin, BOUND_OFFSET, 0f, 5);
            }
            case STUNNED -> {
                origin = target.getPosition().add(0, height + 0.25, 0);
                packet = new ParticlePacket(Particle.CRIT, origin, STUN_OFFSET, 0.02f, 4);
            }
            case SILENCED -> {
                origin = target.getPosition().add(0, height + 0.15, 0);
                packet = new ParticlePacket(Particle.WITCH, origin, SILENCE_OFFSET, 0.01f, 4);
            }
            default -> { return; }
        }
        sendParticle(world, origin, packet);
    }

    private static void sendParticle(Instance world, Pos origin, ParticlePacket packet) {
        CueAudience.send(CueAudience.viewers(world, origin, PARTICLE_RADIUS, CueAudience.javaParticleRange(0, packet)), packet);
    }
}
