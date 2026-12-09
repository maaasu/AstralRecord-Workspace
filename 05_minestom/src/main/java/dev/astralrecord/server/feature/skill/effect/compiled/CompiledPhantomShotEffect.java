package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.PhantomShotProgram;
import dev.astralrecord.server.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.server.feature.skill.effect.SkillEffects.Cast;
import java.util.concurrent.TimeUnit;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.RangedProjectiles;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 承認済みの値を一発動に固定し、後続弾だけ発射時の照準を取り直す。 */
public final class CompiledPhantomShotEffect {
    private CompiledPhantomShotEffect() {}

    public static boolean start(Cast cast, PhantomShotProgram.Plan plan) {
        if (plan == null || !cast.present()) return false;
        var chain = new HitChain(TimeUnit.MILLISECONDS.toNanos(plan.windowTicks() * 50L));
        fire(RangedProjectiles.liveAim(cast), plan, chain);
        for (int i = 1; i < plan.count(); i++)
            cast.later(i * plan.intervalTicks(), () -> fire(RangedProjectiles.liveAim(cast), plan, chain));
        return true;
    }

    private static void fire(Cast cast, PhantomShotProgram.Plan plan, HitChain chain) {
        if (!cast.present()) return;
        var shot = new SkillEffects.Projectile(plan.range(), plan.speed(), plan.padding(),
                Particle.ENCHANT, Particle.ENCHANTED_HIT);
        SkillVisuals.ring(cast.instance(), cast.eye().add(cast.forward().mul(.5)), .65, 14, Particle.ENCHANTED_HIT);
        cast.sound(cast.eye(), "entity.arrow.shoot", 1.1f, .75f);
        cast.sound(cast.eye(), "entity.phantom.flap", .8f, 1.5f);
        SkillEffects.projectile(cast, cast.eye(), cast.forward(), shot, 1, (target, point) -> {
            var hit = cast.strike(target, SkillDamage.Attack.RANGED, SkillDamage.Element.NONE, plan.damage());
            impact(cast, point, point.sub(0, 1, 0));
            if (!chain.observe(hit, System.nanoTime()) || plan.recoveryRatio() <= 0 || !cast.present()) return;
            var player = cast.player();
            var resources = cast.resources();
            cast.recoverMana(player, resources.currentResourceMaximum(player, Resource.MANA) * plan.recoveryRatio());
            cast.recoverEnergy(player, resources.currentResourceMaximum(player, Resource.ENERGY) * plan.recoveryRatio());
            SkillVisuals.point(cast.instance(), player.getPosition().asVec().add(0, 1, 0), Particle.ENCHANT);
        }, (block, visible) -> impact(cast, visible, block));
    }

    private static void impact(Cast cast, Vec point, Vec materialPoint) {
        var instance = cast.instance();
        Block material = instance.isChunkLoaded(materialPoint) ? instance.getBlock(materialPoint) : Block.AIR;
        if (material.compare(Block.AIR) || material.compare(Block.CAVE_AIR) || material.compare(Block.VOID_AIR))
            material = Block.DEEPSLATE_TILES;
        SkillVisuals.point(instance, point, Particle.BLOCK.withBlock(material));
        SkillVisuals.ring(instance, point, 1, 18, Particle.ENCHANTED_HIT);
        cast.sound(point, "block.amethyst_block_chime", .9f, .6f);
    }

    /** 旧版と同じ実時間の猶予。時計補正を避けるため単調時計を使う。 */
    public static final class HitChain {
        private final long windowNanos;
        private boolean hasPrevious;
        private long previous;

        public HitChain(long windowNanos) { this.windowNanos = windowNanos; }

        public boolean observe(SkillDamage.Hit hit, long now) {
            if (hit.evaded() || !(hit.applied() > 0 || hit.shieldDamage() > 0)) return false;
            long elapsed = now - previous;
            boolean successive = hasPrevious && elapsed >= 0 && elapsed <= windowNanos;
            hasPrevious = true;
            previous = now;
            return successive;
        }
    }
}
