package dev.astralrecord.dev2.feature.mob;

import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.EntityTracker;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;

/** Paperの通常モブの被弾粒子。ネイティブの被弾通知や討伐演出とは別に送る。 */
final class MobHurtPresentation {
    private static final int RADIUS = 64;

    private MobHurtPresentation() {}

    static void play(CombatMob mob) {
        var world = mob.getInstance();
        if (world == null) return;
        double height = Math.max(.6, mob.getBoundingBox().height() * .5);
        var center = mob.getPosition().add(0, height, 0);
        var particle = new ParticlePacket(Particle.DAMAGE_INDICATOR, center, new Vec(.18, .25, .18), 0f, 6);
        world.getEntityTracker().nearbyEntities(center, RADIUS + 1, EntityTracker.Target.PLAYERS, viewer -> {
            if (viewer.isOnline() && viewer.getInstance() == world
                    && viewer.getPosition().distanceSquared(center) <= RADIUS * RADIUS) viewer.sendPacket(particle);
        });
    }
}
