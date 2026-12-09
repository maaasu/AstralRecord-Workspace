package dev.astralrecord.server.feature.skill.effect.legacy;

import dev.astralrecord.server.feature.skill.SkillDefinition;
import dev.astralrecord.server.feature.skill.scripting.program.SpectralOrreryProgram;
import java.util.Map;
import java.util.function.Predicate;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.particle.Particle;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.TaskSchedule;
import dev.astralrecord.server.feature.skill.effect.MagicCircles;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledConditionStrikeEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledPrismConditionEffect;

/** 状態異常が成立した後の追撃と、三属性の有効命中で成立する追撃。 */
public final class WizardPassiveEffects {
    private static final String ORRERY = SpectralOrreryProgram.ID;
    private static final Tag<Orrery> ORRERY_STATE = Tag.Transient("astralrecord.skill.orrery");
    private final MagicCircles circles;
    private final WizardMeteorEffects meteors;

    public WizardPassiveEffects(MagicCircles circles, WizardMeteorEffects meteors) {
        this.circles = circles;
        this.meteors = meteors;
    }

    public void conditionApplied(SkillEffects.Cast cast, LivingEntity target, SkillConditions.Type type,
                          Predicate<SkillDefinition.Resolved> consume) {
        if (!cast.present() || target.getInstance() != cast.instance()) return;
        Vec position = target.getPosition().asVec();
        var events = cast.conditionEvents();
        if (events == null) return;
        var prism = events.prism().get();
        if (prism != null) CompiledPrismConditionEffect.open(cast, circles, position, prism);
        CompiledConditionStrikeEffect.apply(cast, meteors, target, position, type, consume, events.strikes());
    }

    public void onMagicHit(SkillEffects.Cast cast, LivingEntity target, Map<SkillDamage.Element, Double> elements,
                    Predicate<SkillDefinition.Resolved> consume) {
        var events = cast.conditionEvents();
        if (events == null || events.orrery() == null || !events.orreryPublicationCurrent().getAsBoolean()) return;
        var program = events.orrery();
        var spell = cast.passive(ORRERY);
        Player player = cast.player();
        if (spell == null || target.getInstance() != cast.instance()) return;
        var values = program.resolve(spell.params());
        Vec center = target.getPosition().asVec().add(0, .9, 0);
        if (!inRange(cast, center, values.range())) return;
        var chain = player.getTag(ORRERY_STATE);
        if (chain == null || !chain.owner.present()) {
            chain = new Orrery(cast);
            player.setTag(ORRERY_STATE, chain);
        }
        long now = player.getAliveTicks();
        if (now < chain.ready || chain.pending || chain.releasing) return;
        int incoming = 0;
        for (var entry : elements.entrySet()) {
            if (Double.isFinite(entry.getValue()) && entry.getValue() > 0) incoming |= bit(entry.getKey());
        }
        if (incoming == 0) return;
        if (cast.instance() != chain.world || now > chain.expires || events.orreryPublication() != chain.publication) chain.mask = 0;
        int previous = chain.mask;
        var transition = program.transition(previous, incoming);
        if (transition.added() == 0) return;
        if (previous == 0) {
            chain.world = cast.instance();
            chain.expires = now + values.window();
            chain.publication = events.orreryPublication();
        }
        chain.mask = transition.retained();
        int layers = Integer.bitCount(previous);
        var visual = program.visual();
        for (var element : elements.keySet()) {
            if ((transition.added() & bit(element)) == 0) continue;
            SkillVisuals.ring(cast.instance(), cast.eye().add(0, visual.chargeY(), 0),
                    visual.chargeRadius() + visual.radiusPerLayer() * ++layers, visual.chargePoints(), switch (element) {
                        case FIRE -> Particle.FLAME;
                        case ICE -> Particle.SNOWFLAKE;
                        default -> Particle.ELECTRIC_SPARK;
                    });
        }
        if (!transition.reserve()) return;
        chain.pending = true;
        var reserved = chain;
        long continuity = chain.continuity;
        // Always clear the pending flag, even when the trigger cast expires before settlement.
        cast.instance().scheduler().scheduleTask(
                () -> releaseOrrery(cast, reserved, continuity, center, program, values, spell, consume),
                TaskSchedule.tick(program.delay()), TaskSchedule.stop());
    }

    private static int bit(SkillDamage.Element element) {
        return switch (element) {
            case FIRE -> 1; case ICE -> 2; case LIGHTNING -> 4; default -> 0;
        };
    }

    private static void releaseOrrery(SkillEffects.Cast cast, Orrery state, long continuity, Vec center,
                                      SpectralOrreryProgram program, SpectralOrreryProgram.Values values,
                                      SkillDefinition.Resolved spell, Predicate<SkillDefinition.Resolved> consume) {
        if (cast.player().getTag(ORRERY_STATE) != state || state.continuity != continuity) return;
        state.pending = false;
        if (!cast.conditionEvents().orreryMasterCurrent().getAsBoolean()
                || cast.passive(ORRERY) == null || !inRange(cast, center, values.range())) return;
        var targets = cast.targeting().sphere(cast.instance(), center, values.radius(), values.maxTargets());
        if (targets.isEmpty() || !consume.test(spell)) return;
        state.ready = cast.player().getAliveTicks() + spell.cooldownTicks();
        Map<SkillDamage.Element, Double> hits = Map.of(SkillDamage.Element.FIRE, values.ratio(),
                SkillDamage.Element.ICE, values.ratio(), SkillDamage.Element.LIGHTNING, values.ratio());
        var visual = program.visual();
        SkillVisuals.ring(cast.instance(), center, values.radius(), visual.ringPoints(), Particle.END_ROD);
        SkillVisuals.ring(cast.instance(), center.add(0, visual.upperY(), 0),
                values.radius() * visual.upperScale(), visual.upperRingPoints(), Particle.ELECTRIC_SPARK);
        cast.sound(center, "block.amethyst_block.resonate", visual.volume(), visual.pitch());
        state.releasing = true;
        try {
            for (var target : targets) {
                if (cast.strike(target, SkillDamage.Attack.MAGIC, hits).damaged()) {
                    SkillVisuals.point(cast.instance(), SkillTargeting.center(target), Particle.ENCHANTED_HIT);
                }
            }
        } finally {
            state.releasing = false;
        }
    }

    public static boolean orreryInProgress(Player player) {
        var state = player.getTag(ORRERY_STATE);
        return state != null && (state.pending || state.mask != 0 && player.getAliveTicks() <= state.expires);
    }

    public static void revokeOrreryChain(Player player) {
        var state = player.getTag(ORRERY_STATE);
        if (state == null) return;
        state.mask = 0;
        state.pending = false;
        state.continuity++;
    }

    public static void clear(Player player) {
        player.removeTag(ORRERY_STATE);
    }

    private static boolean inRange(SkillEffects.Cast cast, Vec center, double range) {
        return cast.player().getPosition().distanceSquared(center) <= range * range;
    }

    private static final class Orrery {
        public final SkillEffects.Cast owner;
        public int mask;
        public Object publication;
        public Instance world;
        public long expires;
        public long ready;
        public long continuity;
        public boolean pending;
        public boolean releasing;

        public Orrery(SkillEffects.Cast owner) {
            this.owner = owner;
        }
    }
}
