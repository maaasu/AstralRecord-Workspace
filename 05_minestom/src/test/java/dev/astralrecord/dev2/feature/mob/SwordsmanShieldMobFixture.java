package dev.astralrecord.dev2.feature.mob;

import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.combat.NormalAttack;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.text.Component;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.Instance;

/** シールドを持つ通常Mobを、スポナーの乱数に依存せず試験へ配置する。 */
public final class SwordsmanShieldMobFixture {
    private SwordsmanShieldMobFixture() {}

    public static CombatMob spawn(Instance world, Pos pos, double shield) throws Exception {
        var definition = new MobMaster.Definition("shield_fixture", 1, EntityType.ZOMBIE,
                Component.text("Shield fixture"), 50d, CombatDefense.NONE,
                new MobMaster.Behavior(8, 10, 12, true, 100),
                new MobMaster.Offense(NormalAttack.Kind.MELEE, 1, 100, 0, 1.5, 2, 20),
                Map.of("MAX_SHIELD", shield));
        var mob = new CombatMob(definition, pos, ignored -> true, ignored -> CombatDefense.NONE);
        mob.setTag(SkillEffects.HOSTILE, true);
        mob.setInstance(world, pos).get(5, TimeUnit.SECONDS);
        return mob;
    }
}
