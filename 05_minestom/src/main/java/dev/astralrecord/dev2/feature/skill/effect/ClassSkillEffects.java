package dev.astralrecord.dev2.feature.skill.effect;

import static java.util.Map.entry;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.particle.Particle;

final class ClassSkillEffects {
    private static final Map<String, Function<SkillEffects.Cast, SkillEffects.Execution>> HANDLERS = Map.ofEntries(
            entry("wizard_self_heal", effect(MagicSkillEffects::selfHeal)),
            entry("mage_heal_aura", effect(MagicSkillEffects::healAura)),
            entry("mage_fireball", effect(MagicSkillEffects::fireball)),
            entry("mage_frost_blizzard", effect(FrostBlizzard::cast)),
            entry("wizard_prismatic_dart", effect(MagicSkillEffects::prismaticDart)),
            entry("wizard_arcane_lance", effect(MagicSkillEffects::arcaneLance)),
            entry("wizard_mana_siphon", effect(MagicSkillEffects::manaSiphon)),
            entry("hunter_fade_shot", effect(ClassSkillEffects::fadeShot)),
            entry("sharpshooter_ricochet_arrow", effect(ClassSkillEffects::ricochetArrow)),
            entry("sharpshooter_piercing_line", effect(ClassSkillEffects::piercingLine)),
            entry("swordmaster_heartseeker", effect(SwordSkillEffects::heartseeker)),
            entry("swordmaster_mirage_retreat", effect(SwordSkillEffects::mirageRetreat)),
            entry("swordmaster_crescent_duet", effect(SwordSkillEffects::crescentDuet)),
            entry("swordmaster_star_cleave", effect(SwordSkillEffects::starCleave)),
            entry("swordmaster_blade_tempest", effect(SwordSkillEffects::bladeTempest)),
            entry("swordmaster_vortex_edge", effect(SwordSkillEffects::vortexEdge)),
            entry("swordmaster_gale_reaper", SwordSkillEffects::galeReaper),
            entry("paladin_shield_impact", effect(SwordSkillEffects::shieldImpact)));

    private ClassSkillEffects() {}

    static boolean supports(String id) {
        return HANDLERS.containsKey(id);
    }

    static SkillEffects.Execution execute(String id, SkillEffects.Cast cast) {
        var handler = HANDLERS.get(id);
        return handler == null ? SkillEffects.Execution.FAILED : handler.apply(cast);
    }

    private static Function<SkillEffects.Cast, SkillEffects.Execution> effect(Predicate<SkillEffects.Cast> action) {
        return cast -> SkillEffects.Execution.of(action.test(cast));
    }

    private static boolean fadeShot(SkillEffects.Cast cast) {
        double range = cast.positive("range", 9);
        double ratio = cast.positive("damageRatio", 0.384);
        double spread = Math.min(60, cast.positive("spreadAngle", 30));
        double speed = cast.positive("projectileSpeed", 1.8);
        double padding = cast.positive("projectileHitRadius", 0.30);
        int configured = cast.positiveInt("pelletCount", 9);
        int pellets = configured >= 3 && configured <= 9 && (configured & 1) == 1 ? configured : 9;
        var shot = new SkillEffects.Projectile(range, speed, padding, Particle.CRIT, Particle.ENCHANTED_HIT);
        for (int index = 0; index < pellets; index++) {
            double angle = Math.toRadians(-spread / 2 + spread * index / (pellets - 1));
            Vec aim = cast.forward().mul(Math.cos(angle)).add(cast.right().mul(Math.sin(angle))).normalize();
            SkillEffects.projectile(cast, cast.eye(), aim, shot, 1,
                    (target, impact) -> cast.hit(target, SkillDamage.Attack.RANGED, SkillDamage.Element.NONE, ratio), null);
        }
        Vec step = SkillMovement.backstepVelocity(cast, cast.positive("backstepVelocity", 1.35));
        if (step != null) {
            Vec start = cast.eye().add(0, -1.47, 0);
            SkillVisuals.line(cast.instance(), start, start.add(step), 0.35, Particle.CLOUD);
        }
        cast.sound(cast.eye(), "entity.arrow.shoot", 1, 0.85f);
        return true;
    }

    private static boolean piercingLine(SkillEffects.Cast cast) {
        double range = cast.positive("range", 23);
        double ratio = cast.positive("damageRatio", 1.5);
        double decay = Math.min(1, cast.positive("pierceDecay", 0.8));
        double speed = cast.positive("projectileSpeed", 2);
        double padding = cast.positive("projectileHitRadius", 0.55);
        int maxHits = Math.clamp(cast.positiveInt("maxHits", 3), 2, 6);
        var shot = new SkillEffects.Projectile(range, speed, padding, Particle.END_ROD, Particle.ENCHANTED_HIT);
        cast.sound(cast.eye(), "entity.arrow.shoot", 1, 0.8f);
        int[] hits = {0};
        SkillEffects.projectile(cast, cast.eye(), cast.forward(), shot, maxHits, (target, impact) -> {
            int index = hits[0]++;
            cast.hit(target, SkillDamage.Attack.RANGED, SkillDamage.Element.NONE, ratio * Math.pow(decay, index));
            piercingImpact(cast, impact, index);
        }, (impact, visible) -> piercingImpact(cast, impact, hits[0]));
        return true;
    }

    private static void piercingImpact(SkillEffects.Cast cast, Vec impact, int index) {
        SkillVisuals.ring(cast.instance(), impact, 0.55, 12, Particle.END_ROD);
        cast.sound(impact, "entity.arrow.hit", 0.8f, 1 + index * 0.13f);
    }

    private static boolean ricochetArrow(SkillEffects.Cast cast) {
        double range = cast.positive("range", 19);
        double speed = cast.positive("projectileSpeed", 1.8);
        double padding = cast.positive("projectileHitRadius", 0.6);
        double ratio = cast.positive("damageRatio", 1.2);
        double radius = cast.positive("bounceRadius", 5);
        double decay = Math.min(1, cast.positive("bounceDecay", 0.7));
        int bounces = Math.min(4, cast.positiveInt("bounceCount", 2));
        cast.sound(cast.eye(), "entity.arrow.shoot", 0.9f, 1.2f);
        SkillEffects.projectile(cast, range, speed, padding, Particle.ELECTRIC_SPARK, Particle.ENCHANTED_HIT,
                (target, impact) -> {
                    var visited = new HashSet<UUID>();
                    visited.add(target.getUuid());
                    cast.hit(target, SkillDamage.Attack.RANGED, SkillDamage.Element.NONE, ratio);
                    bounce(cast, impact, visited, ratio * decay, radius, decay, bounces, 1);
                }, null);
        return true;
    }

    private static void bounce(SkillEffects.Cast cast, Vec from, Set<UUID> visited, double ratio,
                               double radius, double decay, int remaining, int index) {
        if (remaining <= 0) return;
        cast.later(3, () -> cast.targeting().sphere(cast.instance(), from, radius, 10).stream()
                .filter(candidate -> !visited.contains(candidate.getUuid()))
                .filter(candidate -> {
                    Vec destination = candidate.getPosition().asVec().add(0, 1, 0);
                    return from.distanceSquared(destination) > 1.0e-8
                            && SkillTargeting.visible(cast.instance(), from, destination);
                })
                .findFirst().ifPresent(target -> {
                    visited.add(target.getUuid());
                    Vec destination = target.getPosition().asVec().add(0, 1, 0);
                    SkillVisuals.line(cast.instance(), from, destination, 0.25, Particle.ELECTRIC_SPARK);
                    SkillVisuals.point(cast.instance(), destination, Particle.ENCHANTED_HIT);
                    cast.sound(destination, "entity.arrow.hit", 0.7f, 1 + 0.15f * index);
                    cast.hit(target, SkillDamage.Attack.RANGED, SkillDamage.Element.NONE, ratio);
                    bounce(cast, destination, visited, ratio * decay, radius, decay, remaining - 1, index + 1);
                }));
    }
}
