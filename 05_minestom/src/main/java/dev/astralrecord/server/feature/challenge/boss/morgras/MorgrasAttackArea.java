package dev.astralrecord.server.feature.challenge.boss.morgras;

import java.util.List;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;

/** A committed attack shape drives the warning, escape gate, and damage at the same coordinates. */
public sealed interface MorgrasAttackArea permits MorgrasSlamGeometry, MorgrasRootLaneGeometry, MorgrasRingGeometry, MorgrasSporeGeometry {
    Vec origin();
    Vec direction();
    int warningTicks();
    double damageRatio();
    double knockback();
    boolean hits(Point target);
    List<Vec> warning();
}
