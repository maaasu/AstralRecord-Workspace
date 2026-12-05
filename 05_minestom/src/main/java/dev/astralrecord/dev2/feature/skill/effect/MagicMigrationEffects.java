package dev.astralrecord.dev2.feature.skill.effect;

import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;

/** 魔法系追加スキルの登録と、そのサーバー内の魔法陣ライフサイクルを所有する。 */
final class MagicMigrationEffects {
    private static final Set<String> ACTIVE = Set.of(
            "mage_blink", "mage_frost_ball", "mage_sparking", "wizard_arcane_overload", "wizard_cinder_lance", "wizard_elemental_ball",
            "wizard_elemental_prism", "wizard_emulate_spark", "wizard_meteor", "wizard_mana_veil", "wizard_rime_nova", "wizard_storm_chain",
            "wizard_triad_convergence", "archmage_starfall", "archmage_astral_spear", "archmage_gravity_nova",
            "archmage_orbital_volley", "archmage_astral_ray", "archmage_aegis_circle", "archmage_renewal_circle",
            "archmage_vigor_circle", "archmage_stasis_circle", "archmage_repulsion_circle", "archmage_meteor_circle",
            "archmage_heal_circle", "archmage_clear_circle", "archmage_bind_circle", "archmage_celestial_circle",
            "archmage_reborn_protect_circle");
    private final MagicCircles circles = new MagicCircles();
    private final MagicPrisms prisms = new MagicPrisms();
    private final ArchmageStrikeEffects strikes = new ArchmageStrikeEffects(circles);
    private final ArchmageFieldEffects fields = new ArchmageFieldEffects(circles);
    private final WizardMeteorEffects meteors = new WizardMeteorEffects(circles);
    private final ArchmageBindEffects binds = new ArchmageBindEffects(circles);
    private final ArchmageCelestialEffects celestial = new ArchmageCelestialEffects(circles);
    private final ArchmageRebornEffects reborn = new ArchmageRebornEffects(circles);
    private final WizardPassiveEffects passives = new WizardPassiveEffects(circles, meteors);
    private final ArchmagePhoenixEffects phoenix = new ArchmagePhoenixEffects(circles, meteors);

    static boolean supports(String implementationId) {
        return implementationId != null && ACTIVE.contains(implementationId);
    }

    SkillEffects.Execution execute(String implementationId, SkillEffects.Cast cast) {
        if (!supports(implementationId) || !cast.present()) return SkillEffects.Execution.FAILED;
        return SkillEffects.Execution.of(switch (implementationId) {
            case "mage_blink" -> MageBlinkEffects.blink(cast);
            case "mage_frost_ball" -> MagicProjectileSpells.frostBall(cast);
            case "mage_sparking" -> MagicSparks.sparking(cast);
            case "wizard_arcane_overload" -> WizardMigrationSpells.arcaneOverload(cast);
            case "wizard_cinder_lance" -> WizardMigrationSpells.cinderLance(cast);
            case "wizard_elemental_ball" -> MagicProjectileSpells.elementalBall(cast);
            case "wizard_elemental_prism" -> prisms.place(cast);
            case "wizard_emulate_spark" -> MagicSparks.emulateSpark(cast);
            case "wizard_meteor" -> meteors.meteor(cast);
            case "wizard_mana_veil" -> WizardVeilEffects.cast(cast);
            case "wizard_rime_nova" -> WizardMigrationSpells.rimeNova(cast);
            case "wizard_storm_chain" -> WizardMigrationSpells.stormChain(cast);
            case "wizard_triad_convergence" -> WizardMigrationSpells.triadConvergence(cast);
            case "archmage_starfall" -> strikes.starfall(cast);
            case "archmage_astral_spear" -> strikes.astralSpear(cast);
            case "archmage_gravity_nova" -> strikes.gravityNova(cast);
            case "archmage_orbital_volley" -> strikes.orbitalVolley(cast);
            case "archmage_astral_ray" -> strikes.astralRay(cast);
            case "archmage_aegis_circle" -> fields.field(cast, ArchmageFieldEffects.Field.AEGIS);
            case "archmage_renewal_circle" -> fields.field(cast, ArchmageFieldEffects.Field.RENEWAL);
            case "archmage_vigor_circle" -> fields.field(cast, ArchmageFieldEffects.Field.VIGOR);
            case "archmage_stasis_circle" -> fields.field(cast, ArchmageFieldEffects.Field.STASIS);
            case "archmage_repulsion_circle" -> fields.field(cast, ArchmageFieldEffects.Field.REPULSION);
            case "archmage_meteor_circle" -> fields.field(cast, ArchmageFieldEffects.Field.METEOR);
            case "archmage_heal_circle" -> fields.healCircle(cast);
            case "archmage_clear_circle" -> fields.clearCircle(cast);
            case "archmage_bind_circle" -> binds.cast(cast);
            case "archmage_celestial_circle" -> celestial.cast(cast);
            case "archmage_reborn_protect_circle" -> reborn.cast(cast);
            default -> false;
        });
    }

    void onConditionApplied(SkillEffects.Cast cast, LivingEntity target, SkillConditions.Type condition,
                            Predicate<SkillDefinition.Resolved> consume) {
        passives.conditionApplied(cast, target, condition, consume);
    }

    void onMagicHit(SkillEffects.Cast cast, LivingEntity target, Set<SkillDamage.Element> elements,
                    Predicate<SkillDefinition.Resolved> consume) {
        passives.onMagicHit(cast, target, elements, consume);
    }

    void onDirectMobHit(SkillEffects.Cast cast, LivingEntity target, boolean normalAttack,
                        Supplier<SkillDefinition.Resolved> maximumMeteor) {
        phoenix.onDirectMobHit(cast, target, normalAttack, maximumMeteor);
    }

    ArchmagePhoenixEffects.Snapshot phoenixSnapshot(Player player) {
        return phoenix.snapshot(player);
    }

    void clear(Player player) {
        phoenix.clear(player);
        MagicArcaneFlow.clear(player);
        WizardPassiveEffects.clear(player);
    }

    SkillEffects.ProjectileInterception prismIntercept(SkillEffects.Cast cast, SkillDamage.Element element,
                                                       Vec origin, Vec direction, double range, double radius) {
        var contact = prisms.contact(cast, element, origin, direction, range, radius);
        return contact == null ? null : new SkillEffects.ProjectileInterception(contact.distance(), contact.onHit());
    }
}
