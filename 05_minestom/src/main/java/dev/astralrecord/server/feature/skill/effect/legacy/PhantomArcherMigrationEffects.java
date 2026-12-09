package dev.astralrecord.server.feature.skill.effect.legacy;

import dev.astralrecord.server.feature.skill.scripting.program.WraithStepProgram;
import dev.astralrecord.server.feature.skill.effect.SkillConditions.Type;
import dev.astralrecord.server.feature.skill.effect.SkillEffects.Cast;
import java.util.function.BiConsumer;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.RANGED;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.NONE;
import dev.astralrecord.server.feature.skill.effect.RangedProjectiles;
import dev.astralrecord.server.feature.skill.effect.RangedState;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillMovement;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

public final class PhantomArcherMigrationEffects {
    public static final String ATTUNEMENT = "phantom_archer_spectral_attunement";

    private PhantomArcherMigrationEffects() {}

    public static boolean bow(Cast cast) {
        return switch (cast.weaponTag()) {
            case "BOW", "SHORTBOW", "LONGBOW", "SHORT_BOW", "LONG_BOW" -> true;
            default -> false;
        };
    }

    public static boolean eclipseShot(Cast original) {
        Cast cast = RangedProjectiles.retainWeapon(original);
        int delay = cast.positiveInt("chargeTicks", 16);
        cast.repeat(3, Math.max(1, delay / 3), ignored -> {
            Cast aim = RangedProjectiles.liveAim(cast);
            Vec front = aim.eye().add(aim.forward().mul(0.75));
            SkillVisuals.ring(aim.instance(), front, 0.65, 12, Particle.SOUL_FIRE_FLAME);
        }, () -> {});
        cast.later(delay, () -> {
            Cast aim = RangedProjectiles.liveAim(cast);
            launch(aim, 28, 3, 0.65, aim.positiveInt("maxHits", 6),
                    (target, point) -> eclipseHit(aim, target));
            phantomArrow(WraithStepProgram.ECLIPSE, aim, 28, 3, 0.65, aim.positive("damageRatio", 6));
        });
        return true;
    }

    public static boolean dreadBloom(Cast original) {
        Cast cast = RangedProjectiles.retainWeapon(original);
        var shot = RangedProjectiles.shot(cast, 20, 2, 0.45, Particle.SCULK_SOUL, Particle.SOUL_FIRE_FLAME);
        cast.sound(cast.eye(), "entity.arrow.shoot", 0.8f, 0.7f);
        SkillEffects.projectile(cast, cast.eye(), cast.forward(), shot, 1,
                (direct, point) -> bloom(cast, point), (block, visible) -> bloom(cast, visible));
        return true;
    }

    private static void bloom(Cast cast, Vec point) {
        double radius = cast.positive("impactRadius", 3.5);
        for (var target : cast.targeting().sphere(cast.instance(), point, radius, cast.positiveInt("maxTargets", 6))) {
            markOnHit(cast, target, cast.positive("damageRatio", 2.2), Type.BLINDNESS, 60, 80);
        }
        SkillVisuals.ring(cast.instance(), point, radius, 24, Particle.SCULK_SOUL);
        cast.sound(point, "entity.phantom.flap", 0.9f, 0.65f);
    }

    public static boolean echoVolley(Cast original) {
        Cast cast = RangedProjectiles.retainWeapon(original);
        cast.repeat(cast.positiveInt("shotCount", 5), cast.positiveInt("shotIntervalTicks", 4), index -> {
            Cast aim = RangedProjectiles.liveAim(cast);
            launch(aim, 22, 2.4, 0.45, aim.positiveInt("maxHits", 3),
                    (target, point) -> markOnHit(aim, target, aim.positive("damageRatio", 1.3), null, 0, 0));
        }, () -> {});
        return true;
    }

    public static boolean mistRetreat(Cast original) {
        Cast cast = RangedProjectiles.retainWeapon(original);
        Vec velocity = SkillMovement.backstepVelocity(cast, cast.positive("backstepVelocity", 1.4));
        if (velocity == null) return true;
        var state = RangedState.of(cast);
        state.evasion = RangedState.until(cast, cast.positiveInt("durationTicks", 60), cast.positive("evasionMultiplier", 1.4));
        var wraith = wraith(cast);
        if (wraith != null) {
            var plan = wraith.armPlan().get();
            if (plan != null) state.phantomArrow.set(plan.arm(cast.player().getAliveTicks(), original::present));
        }
        SkillVisuals.line(cast.instance(), cast.feet(), cast.feet().add(velocity), 0.35, Particle.CLOUD);
        cast.sound(cast.feet(), "entity.phantom.flap", 0.7f, 1.3f);
        return true;
    }

    public static boolean spectralSentry(Cast original) {
        Cast cast = RangedProjectiles.retainWeapon(original);
        double placement = cast.positive("placementRange", 16);
        Vec clipped = RangedProjectiles.clipped(cast, placement);
        Vec ground = RangedProjectiles.ground(cast, clipped, 2, 34);
        Vec center = ground == null ? clipped : ground.add(0, 1.4, 0);
        if (center.distanceSquared(cast.eye()) > placement * placement || !SkillTargeting.visible(cast.instance(), cast.eye(), center)) {
            center = clipped;
        }
        Vec origin = center;
        var state = RangedState.of(cast);
        if (state.sentry instanceof Entity previous) previous.remove();
        var display = new Entity(EntityType.ITEM_DISPLAY);
        display.setNoGravity(true);
        ((ItemDisplayMeta) display.getEntityMeta()).setItemStack(ItemStack.of(Material.BOW));
        state.sentry = display;
        if (cast.instance().isChunkLoaded(origin)) display.setInstance(cast.instance(), origin);
        SkillVisuals.line(cast.instance(), cast.eye(), origin, 0.5, Particle.SCULK_SOUL);
        cast.repeat(cast.positiveInt("shotCount", 8), cast.positiveInt("shotIntervalTicks", 12), ignored -> {
            if (state.sentry != display || display.isRemoved()) return;
            SkillVisuals.ring(cast.instance(), origin, 0.42, 12, Particle.SOUL_FIRE_FLAME);
            double radius = cast.positive("targetRadius", 16);
            var targets = cast.targeting().sphere(cast.instance(), origin, radius, 1);
            if (targets.isEmpty()) return;
            Vec offset = SkillTargeting.center(targets.getFirst()).sub(origin);
            if (offset.lengthSquared() <= 1e-8) return;
            Vec direction = offset.normalize();
            var view = origin.asPos().withDirection(direction);
            display.setView(view.yaw(), view.pitch());
            var shot = new SkillEffects.Projectile(radius, cast.positive("projectileSpeed", 2.2),
                    cast.positive("projectileHitRadius", 0.45), Particle.SCULK_SOUL, Particle.SOUL_FIRE_FLAME);
            SkillEffects.projectile(cast, origin, direction, shot, 1, (target, point) -> {
                if (state.sentry == display) markOnHit(cast, target, cast.positive("damageRatio", 1.15), null, 0, 0);
            }, null);
            cast.sound(origin, "entity.arrow.shoot", 0.6f, 1.25f);
        }, () -> {
            display.remove();
            // 最後の射撃の飛翔中は世代を維持する。再設置時に古い射撃を無効化する。
        });
        return true;
    }

    private static void launch(Cast cast, double range, double speed, double padding, int limit, BiConsumer<LivingEntity, Vec> hit) {
        var shot = RangedProjectiles.shot(cast, range, speed, padding, Particle.SCULK_SOUL, Particle.SOUL_FIRE_FLAME);
        SkillEffects.projectile(cast, cast.eye(), cast.forward(), shot, limit, hit, null);
        cast.sound(cast.eye(), "entity.arrow.shoot", 0.8f, 0.7f);
    }

    private static SkillEffects.WraithStepEvents wraith(Cast cast) {
        return cast.conditionEvents() == null ? null : cast.conditionEvents().wraithStep();
    }

    public static void phantomArrow(String action, Cast cast, double range, double speed, double padding, double base) {
        var wraith = wraith(cast);
        if (wraith == null) return;
        var state = RangedState.current(cast.player());
        if (state == null) return;
        var grant = state.phantomArrow.getAndUpdate(previous -> previous != null && previous.permits(action) ? null : previous);
        if (grant == null || !grant.permits(action)) return;
        double damage = grant.damage(action, cast.player().getAliveTicks(), wraith.bound().getAsBoolean(),
                bow(cast) && cast.weaponStillHeld(), base);
        if (damage <= 0) return;
        Vec shifted = cast.eye().add(cast.right().mul(0.35));
        var shot = RangedProjectiles.shot(cast, range, speed, padding, Particle.SOUL_FIRE_FLAME, Particle.ENCHANTED_HIT);
        SkillEffects.projectile(cast, shifted, cast.forward(), shot, 1,
                (target, point) -> cast.hit(target, RANGED, NONE, damage), null);
    }

    private static void markOnHit(Cast cast, LivingEntity target, double ratio, Type condition,
                                  double chance, int ticks) {
        if (!cast.hit(target, RANGED, NONE, ratio)) return;
        if (condition != null) cast.condition(target, condition, cast.nonnegative("conditionChance", chance),
                cast.positiveInt("conditionTicks", ticks), 0, RANGED);
        RangedState.of(cast).mark(cast, target);
        SkillVisuals.point(cast.instance(), SkillTargeting.center(target), Particle.SCULK_SOUL);
    }

    private static void eclipseHit(Cast cast, LivingEntity target) {
        var state = RangedState.of(cast);
        double ratio = cast.positive("damageRatio", 6)
                + state.marks(cast, target) * cast.nonnegative("markDamageRatio", 1.2);
        if (cast.hit(target, RANGED, NONE, ratio)) state.consumeMarks(target);
    }
}
