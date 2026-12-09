package dev.astralrecord.server.feature.skill.effect;

import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.Instance;

/** 魔法陣の視線終点と地面を、読み込み済みのチャンク内で求める。 */
public final class MagicTerrain {
    private MagicTerrain() {}

    public static Vec clipped(SkillEffects.Cast cast, double range) {
        Vec offset = cast.forward().mul(range);
        var block = SkillTargeting.blockHit(cast.instance(), cast.eye(), offset);
        return block == null ? cast.eye().add(offset) : block.position();
    }

    public static Vec archmageGround(SkillEffects.Cast cast, double range) {
        Vec ground = ground(cast.instance(), clipped(cast, range), 3, 32);
        if (ground == null || ground.distanceSquared(cast.eye()) > range * range) return null;
        return ground.add(0, 0.06, 0);
    }

    public static Vec ground(Instance instance, Vec probe, int up, int down) {
        if (!instance.isChunkLoaded(probe)) return null;
        int highest = probe.blockY() + up;
        int lowest = probe.blockY() - down;
        for (int y = highest; y >= lowest; y--) {
            Vec feet = probe.withY(y);
            if (blocks(instance, feet.add(0, -1, 0)) && !blocks(instance, feet)) {
                return feet.add(0, 0.05, 0);
            }
        }
        return null;
    }

    public static boolean blocks(Instance instance, Vec point) {
        if (!instance.isChunkLoaded(point)) return true;
        var shape = instance.getBlock(point).collisionShape();
        return !shape.relativeStart().samePoint(shape.relativeEnd());
    }
}
