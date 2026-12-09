package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.SpectralAttunementProgram;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.particle.Particle;
import java.util.function.BiConsumer;
import dev.astralrecord.server.feature.skill.effect.RangedState;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;
import dev.astralrecord.server.feature.skill.effect.legacy.PhantomArcherMigrationEffects;

public final class CompiledSpectralAttunementEffect {
    private static final Particle VIOLET = Particle.DUST.withProperties(TextColor.color(172, 95, 245), 1.15f);
    private static final Particle CYAN = Particle.DUST.withProperties(TextColor.color(74, 235, 224), .95f);

    private CompiledSpectralAttunementEffect() {}

    public static void hit(SpectralAttunementProgram plan, SkillEffects.Cast cast, RangedState marks,
                    LivingEntity target, boolean effective, BiConsumer<SkillEffects.Cast, Vec> sprite) {
        if (!plan.marks(effective, target != null && !target.isDead() && !target.isRemoved()
                && target.getInstance() == cast.instance() && cast.targeting().canHit(cast.instance(), target),
                PhantomArcherMigrationEffects.bow(cast) && cast.weaponStillHeld(),
                cast.passive(SpectralAttunementProgram.ID) != null)) return;
        marks.mark(cast, target);
        int stacks = marks.marks(cast, target);
        if (stacks == 0) return;
        Vec center = target.getPosition().asVec();
        resonance(center, stacks, (point, particle) -> SkillVisuals.point(cast.instance(), point, particle));
        if (stacks == 3) SkillVisuals.sound(cast.instance(), center, "block.amethyst_block.resonate", .3f, 1.55f);
        // Legacy uses both resonance and the optional IMPACT overlay, even on pack-ready clients.
        sprite.accept(cast, center.add(0, .9, 0));
    }

    public static void resonance(Vec center, int stacks, BiConsumer<Vec, Particle> point) {
        for (int layer = 0; layer < Math.min(stacks, 3); layer++) {
            double height = .15 + layer * .28;
            double radius = .48 + layer * .10;
            for (int i = 0; i < 32; i++) {
                double angle = 2 * Math.PI * i / 32 + layer * .21;
                point.accept(center.add(Math.cos(angle) * radius, height, Math.sin(angle) * radius), VIOLET);
            }
            for (int side : new int[]{-1, 1}) {
                for (int i = 0; i < 6; i++) {
                    double progress = i / 2d;
                    point.accept(center.add(side * (.23 - progress * .08), height + .12 + progress * .08, 0), CYAN);
                }
            }
        }
    }
}
