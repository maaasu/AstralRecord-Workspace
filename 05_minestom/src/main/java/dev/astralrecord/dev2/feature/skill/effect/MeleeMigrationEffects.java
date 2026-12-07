package dev.astralrecord.dev2.feature.skill.effect;

import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Attack.MELEE;
import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Element.NONE;

import dev.astralrecord.dev2.feature.scripting.RiposteProgram;
import dev.astralrecord.dev2.feature.scripting.SereneMendProgram;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.particle.Particle;
import net.minestom.server.tag.Tag;

final class MeleeMigrationEffects {
    private static final String SEIJAKU = "swordmaster_seijaku_issen";
    private static final Tag<Reserve> RIPOSTE = Tag.Transient("astralrecord.skill.riposte");
    private static final Tag<Counter> COUNTER = Tag.Transient("astralrecord.skill.seijaku_counter");
    private static final Tag<Crests> CRESTS = Tag.Transient("astralrecord.skill.melee_crests");
    private record Reserve(Instance world, int charges) {}
    private record Counter(SkillEffects.Cast cast, dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved skill, long until) {}
    private record Crests(Instance world, int hits, long expiry, long next, long cooldown, boolean pending) {}

    private MeleeMigrationEffects() {}

    static boolean armCounter(SkillEffects.Cast cast) {
        var player = cast.player();
        var passive = cast.passive(SEIJAKU);
        if (passive == null || !player.isSneaking() || !"SWORD".equals(cast.weaponTag()) || !cast.weaponStillHeld()) return false;
        var old = player.getTag(COUNTER);
        if (old != null && player.getAliveTicks() < old.until()) return true;
        int ticks = (int) Math.max(1, value(passive.params(), "counterTicks", 1));
        var counter = new Counter(cast, passive, player.getAliveTicks() + ticks);
        player.setTag(COUNTER, counter);
        SkillVisuals.ring(cast.instance(), cast.feet().add(0, 0.7, 0), 0.8, 24, Particle.ENCHANT);
        cast.sound(cast.feet(), "block.iron_trapdoor.close", 1f, 0.5f);
        cast.later(ticks, () -> { if (player.getTag(COUNTER) == counter) player.removeTag(COUNTER); });
        return true;
    }

    static boolean counter(Player player, LivingEntity attacker) {
        var state = player.getTag(COUNTER);
        if (state == null || player.getAliveTicks() >= state.until() || !state.cast().weaponStillHeld()) return false;
        var cast = state.cast();
        if (!cast.targeting().canHit(cast.instance(), attacker)) return false;
        player.removeTag(COUNTER);
        var params = state.skill().params();
        int charges = Math.min((int) value(params, "maxRiposteStacks", 5), reserve(cast) + 1);
        player.setTag(RIPOSTE, new Reserve(cast.instance(), charges));
        double ratio = value(params, "counterDamageRatio", 3.9)
                * (1d + charges * value(params, "counterDamageBonusPerStack", 0.1));
        if (cast.hit(attacker, MELEE, NONE, ratio)) {
            cast.recoverEnergy(player, cast.stats().getOrDefault("MAX_ENERGY", 0d) * value(params, "energyRecoveryRatio", 0.1));
        }
        double range = value(params, "counterSweepRange", 5.5);
        Vec direction = attacker.getPosition().asVec().sub(cast.feet()).withY(0);
        if (direction.lengthSquared() < 1.0e-8) direction = cast.forward();
        Vec aim = direction.normalize();
        cast.later(1, () -> {
            slash(cast, cast.eye(), aim, range, Particle.END_ROD, true);
            var targets = cast.targeting().cone(cast.instance(), cast.feet(), cast.eye(), aim, range, 110,
                    (int) value(params, "counterSweepMaxTargets", 5));
            for (var target : targets) if (target != attacker) cast.hit(target, MELEE, NONE, ratio);
        });
        return true;
    }

    static void directMeleeHit(SkillEffects.Cast cast, LivingEntity target) {
        var passive = cast.passive("melee_dual_crest");
        if (passive == null || !cast.present() || !cast.targeting().canHit(cast.instance(), target)) return;
        var params = passive.params();
        var player = cast.player();
        long now = player.getAliveTicks();
        var existing = player.getTag(CRESTS);
        if (existing != null && existing.world() != cast.instance()) existing = null;
        if (existing != null && (existing.pending() || now < existing.cooldown() || now < existing.next())) return;
        double range = value(params, "targetRange", 7);
        if (player.getPosition().distanceSquared(target.getPosition()) > range * range) return;
        int hits = existing == null || now >= existing.expiry() ? 1 : existing.hits() + 1;
        long expires = now + (long) value(params, "crestDurationTicks", 120);
        long next = now + (long) value(params, "hitIntervalTicks", 10);
        boolean complete = hits >= (int) value(params, "hitThreshold", 3);
        var state = new Crests(cast.instance(), hits, expires, next, 0, complete);
        player.setTag(CRESTS, state);
        if (!complete) {
            SkillVisuals.ring(cast.instance(), player.getPosition().asVec().add(0, 0.35, 0), 0.65, 12, Particle.END_ROD);
            return;
        }
        cast.later(1, () -> {
            if (player.getTag(CRESTS) != state) return;
            var active = cast.passive("melee_dual_crest");
            if (active == null || !cast.targeting().canHit(cast.instance(), target)
                    || player.getPosition().distanceSquared(target.getPosition()) > range * range || !cast.consume(active)) {
                player.setTag(CRESTS, new Crests(cast.instance(), Math.max(0, hits - 1), expires, next, 0, false));
                return;
            }
            player.setTag(CRESTS, new Crests(cast.instance(), 0, 0, next,
                    player.getAliveTicks() + active.cooldownTicks(), false));
            SkillVisuals.line(cast.instance(), cast.eye(), SkillTargeting.center(target), 0.3, Particle.END_ROD);
            cast.hit(target, MELEE, NONE, value(params, "damageRatio", 0.35));
        });
    }

    static void clear(Player player) {
        player.removeTag(COUNTER);
        player.removeTag(RIPOSTE);
        player.removeTag(CRESTS);
    }

    private static double value(com.google.gson.JsonObject params, String key, double fallback) {
        var entry = params.get(key);
        return entry != null && entry.isJsonPrimitive() && entry.getAsJsonPrimitive().isNumber() ? entry.getAsDouble() : fallback;
    }

    static SkillEffects.Execution executeSereneMend(SkillEffects.Cast cast, SereneMendProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        return CompiledSereneMendEffect.execute(cast, program, reserve(cast) > 0, () -> {
            if (!cast.present() || cast.passive(SEIJAKU) == null || reserve(cast) > 0) return false;
            cast.player().setTag(RIPOSTE, new Reserve(cast.instance(), 1));
            return true;
        });
    }

    static SkillEffects.Execution executeRiposte(SkillEffects.Cast cast, RiposteProgram program) {
        return CompiledRiposteEffect.execute(cast, program, () -> {
            int charges = reserve(cast);
            if (charges == 1) cast.player().removeTag(RIPOSTE);
            if (charges > 1) cast.player().setTag(RIPOSTE, new Reserve(cast.instance(), charges - 1));
            return charges > 0;
        }, (range, particle, rising) -> slash(cast, cast.eye(), cast.forward(), range, particle, rising));
    }

    private static int reserve(SkillEffects.Cast cast) {
        var value = cast.player().getTag(RIPOSTE);
        var passive = cast.passive(SEIJAKU);
        if (value == null || value.world() != cast.instance() || passive == null) {
            cast.player().removeTag(RIPOSTE);
            return 0;
        }
        var cap = passive.params().get("maxRiposteStacks");
        return Math.min(value.charges(), cap == null ? 5 : cap.getAsInt());
    }

    private static void slash(SkillEffects.Cast cast, Vec center, Vec direction, double radius, Particle particle, boolean rising) {
        Vec horizontal = direction.withY(0);
        horizontal = horizontal.lengthSquared() < 1.0e-8 ? new Vec(0, 0, 1) : horizontal.normalize();
        for (int i = 0; i <= 24; i++) {
            double step = i / 24d;
            Vec arm = horizontal.rotateAroundY(Math.toRadians(-45 + 90 * step)).mul(radius);
            double y = (step - 0.5) * (rising ? 0.9 : -0.9);
            SkillVisuals.point(cast.instance(), center.add(arm).add(0, y, 0), particle);
        }
    }
}
