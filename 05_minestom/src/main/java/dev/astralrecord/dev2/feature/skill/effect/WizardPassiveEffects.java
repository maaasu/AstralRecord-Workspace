package dev.astralrecord.dev2.feature.skill.effect;

import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.particle.Particle;
import net.minestom.server.tag.Tag;

/** 状態異常が成立した後の追撃と、三属性の有効命中で成立する追撃。 */
final class WizardPassiveEffects {
    private static final String ORRERY = "wizard_spectral_orrery";
    private static final Tag<Orrery> ORRERY_STATE = Tag.Transient("astralrecord.skill.orrery");
    private static final Set<SkillDamage.Element> TRIAD = EnumSet.of(
            SkillDamage.Element.FIRE, SkillDamage.Element.ICE, SkillDamage.Element.LIGHTNING);
    private final MagicCircles circles;
    private final WizardMeteorEffects meteors;

    WizardPassiveEffects(MagicCircles circles, WizardMeteorEffects meteors) {
        this.circles = circles;
        this.meteors = meteors;
    }

    void conditionApplied(SkillEffects.Cast cast, LivingEntity target, SkillConditions.Type type,
                          Predicate<SkillDefinition.Resolved> consume) {
        if (!cast.present() || target.getInstance() != cast.instance()) return;
        Vec position = target.getPosition().asVec();
        var events = cast.conditionEvents();
        if (events == null) return;
        var prism = events.prism().get();
        if (prism != null) CompiledPrismConditionEffect.open(cast, circles, position, prism);
        CompiledConditionStrikeEffect.apply(cast, meteors, target, position, type, consume, events.strikes());
    }

    void onMagicHit(SkillEffects.Cast cast, LivingEntity target, Set<SkillDamage.Element> elements,
                    Predicate<SkillDefinition.Resolved> consume) {
        var pending = cast.passive(ORRERY);
        Player player = cast.player();
        if (pending == null || target.getInstance() != cast.instance()) return;
        Vec center = target.getPosition().asVec().add(0, 0.9, 0);
        double range = value(pending, "range", 24);
        if (!inRange(cast, center, range)) return;
        var chain = player.getTag(ORRERY_STATE);
        if (chain == null || !chain.owner.present()) {
            chain = new Orrery(cast);
            player.setTag(ORRERY_STATE, chain);
        }
        long now = player.getAliveTicks();
        if (now < chain.ready || chain.pending) return;
        if (cast.instance() != chain.world || now > chain.expires) chain.elements.clear();
        boolean added = false;
        for (var element : elements) {
            if (!TRIAD.contains(element)) continue;
            if (chain.elements.isEmpty()) {
                chain.world = cast.instance();
                chain.expires = now + (long) value(pending, "chainWindowTicks", 200);
            }
            if (!chain.elements.add(element)) continue;
            added = true;
            SkillVisuals.ring(cast.instance(), cast.eye().add(0, -0.12, 0), 0.42 + 0.15 * chain.elements.size(),
                    14, switch (element) {
                        case FIRE -> Particle.FLAME;
                        case ICE -> Particle.SNOWFLAKE;
                        default -> Particle.ELECTRIC_SPARK;
                    });
        }
        if (!added || chain.elements.size() < TRIAD.size()) return;
        chain.elements.clear();
        chain.pending = true;
        var state = chain;
        cast.later(1, () -> releaseOrrery(cast, state, center, range, pending, consume));
    }

    private static void releaseOrrery(SkillEffects.Cast cast, Orrery state, Vec center, double range,
                                      SkillDefinition.Resolved spell, Predicate<SkillDefinition.Resolved> consume) {
        state.pending = false;
        if (cast.player().getTag(ORRERY_STATE) != state || cast.passive(ORRERY) == null
                || !inRange(cast, center, range)) return;
        double radius = value(spell, "radius", 2.5);
        int maximum = (int) value(spell, "maxTargets", 3);
        var targets = cast.targeting().sphere(cast.instance(), center, radius, maximum);
        if (targets.isEmpty() || !consume.test(spell)) return;
        state.ready = cast.player().getAliveTicks() + spell.cooldownTicks();
        double ratio = value(spell, "damageRatio", 0.40);
        Map<SkillDamage.Element, Double> hits = Map.of(SkillDamage.Element.FIRE, ratio,
                SkillDamage.Element.ICE, ratio, SkillDamage.Element.LIGHTNING, ratio);
        SkillVisuals.ring(cast.instance(), center, radius, 26, Particle.END_ROD);
        SkillVisuals.ring(cast.instance(), center.add(0, 0.45, 0), radius * 0.7, 18, Particle.ELECTRIC_SPARK);
        cast.sound(center, "block.amethyst_block.resonate", 0.65f, 1.5f);
        for (var target : targets) {
            if (cast.strike(target, SkillDamage.Attack.MAGIC, hits).damaged()) {
                SkillVisuals.point(cast.instance(), SkillTargeting.center(target), Particle.ENCHANTED_HIT);
            }
        }
    }

    static void clear(Player player) {
        player.removeTag(ORRERY_STATE);
    }

    private static boolean inRange(SkillEffects.Cast cast, Vec center, double range) {
        return cast.player().getPosition().distanceSquared(center) <= range * range;
    }

    private static double value(SkillDefinition.Resolved definition, String key, double fallback) {
        var parameter = definition.params().get(key);
        if (parameter == null || !parameter.isJsonPrimitive() || !parameter.getAsJsonPrimitive().isNumber()) return fallback;
        double found = parameter.getAsDouble();
        return Double.isFinite(found) && found > 0 ? found : fallback;
    }


    private static final class Orrery {
        final SkillEffects.Cast owner;
        final EnumSet<SkillDamage.Element> elements = EnumSet.noneOf(SkillDamage.Element.class);
        Instance world;
        long expires;
        long ready;
        boolean pending;

        Orrery(SkillEffects.Cast owner) {
            this.owner = owner;
        }
    }
}
