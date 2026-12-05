package dev.astralrecord.dev2.feature.skill.effect;

import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.particle.Particle;
import net.minestom.server.tag.Tag;

/** 状態異常が成立した後の追撃と、三属性の有効命中で成立する追撃。 */
final class WizardPassiveEffects {
    private static final String PRISM = "wizard_prism_condition";
    private static final String METEOR = "wizard_burn_meteor_strike";
    private static final String LIGHTNING = "wizard_lightning_strike";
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
        var prism = cast.passive(PRISM);
        if (prism != null) recoveryCircle(cast, position.add(0, 0.08, 0), prism);
        if (type == SkillConditions.Type.BURNING) {
            var resolved = cast.passive(METEOR);
            if (resolved != null && inRange(cast, position, 30) && consume.test(resolved)) {
                meteors.burnStrike(cast, position);
            }
        }
        if (type == SkillConditions.Type.SHOCKED && cast.targeting().canHit(cast.instance(), target)) {
            var resolved = cast.passive(LIGHTNING);
            if (resolved != null && inRange(cast, position, value(resolved, "range", 30)) && consume.test(resolved)) {
                lightningStrike(cast, position);
                cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.LIGHTNING,
                        value(resolved, "damageRatio", 1.5));
            }
        }
    }

    private void recoveryCircle(SkillEffects.Cast cast, Vec center, SkillDefinition.Resolved spell) {
        double radius = value(spell, "radius", 1);
        double ratio = value(spell, "manaRecoveryRatio", 0.03);
        int duration = (int) value(spell, "durationTicks", 60);
        Predicate<Player> inside = player -> {
            if (!player.isOnline() || player.isDead() || player.getInstance() != cast.instance()) return false;
            Vec offset = player.getPosition().asVec().sub(center);
            return Math.abs(offset.y()) <= 2 && offset.withY(0).lengthSquared() <= radius * radius;
        };
        var circle = circles.open(cast, null, player -> inside.test(player) && stats(cast, player) != null, null);
        cast.sound(center, "block.enchantment_table.use", 0.45f, 1.3f);
        circle.repeat(duration, 1, age -> {
            if (age % 4 == 0) SkillVisuals.ring(cast.instance(), center, radius, 22, Particle.ENCHANT);
            for (var player : cast.instance().getPlayers().stream().filter(inside)
                    .sorted(Comparator.comparing(candidate -> candidate.getUuid().toString())).toList()) {
                var current = stats(cast, player);
                if (current == null) continue;
                double amount = SkillDamage.value(current, "MAX_MANA", 0) * ratio;
                if (cast.recoverMana(player, amount) > 0) {
                    SkillVisuals.point(cast.instance(), player.getPosition().asVec().add(0, 1, 0), Particle.END_ROD);
                    cast.sound(player.getPosition().asVec(), "block.amethyst_block.chime", 0.5f, 1.55f);
                    return false;
                }
            }
            return true;
        });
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

    private static Map<String, Double> stats(SkillEffects.Cast cast, Player player) {
        return player == cast.player() ? cast.stats() : cast.supportTargetStats().apply(player);
    }

    private static double value(SkillDefinition.Resolved definition, String key, double fallback) {
        var parameter = definition.params().get(key);
        if (parameter == null || !parameter.isJsonPrimitive() || !parameter.getAsJsonPrimitive().isNumber()) return fallback;
        double found = parameter.getAsDouble();
        return Double.isFinite(found) && found > 0 ? found : fallback;
    }

    private static void lightningStrike(SkillEffects.Cast cast, Vec target) {
        var random = ThreadLocalRandom.current();
        Vec above = target.add(0, 6, 0);
        for (int index = 1; index <= 8; index++) {
            double age = index / 8.0;
            Vec below = index == 8 ? target : target.add(random.nextDouble(-0.65, 0.65),
                    (1 - age) * 6, random.nextDouble(-0.65, 0.65));
            SkillVisuals.line(cast.instance(), above, below, 0.23, Particle.ELECTRIC_SPARK);
            above = below;
        }
        SkillVisuals.ring(cast.instance(), target, 0.65, 14, Particle.ELECTRIC_SPARK);
        cast.sound(target, "entity.lightning_bolt.impact", 0.65f, 1.35f);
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
