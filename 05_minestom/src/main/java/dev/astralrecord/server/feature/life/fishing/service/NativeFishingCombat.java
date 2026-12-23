package dev.astralrecord.server.feature.life.fishing.service;

import dev.astralrecord.server.feature.life.fishing.model.FishingMasters.FishDefinition;
import dev.astralrecord.server.feature.mob.CombatMob;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleConsumer;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;

/** 現行の通常攻撃・スキルが識別する CombatMob を、釣り専用の生存期間で使う。 */
public final class NativeFishingCombat implements MinestomFishingScene.Combat {
    private final Function<Entity, Player> petOwner;

    public NativeFishingCombat(Function<Entity, Player> petOwner) {
        this.petOwner = Objects.requireNonNull(petOwner);
    }

    @Override public Entity create(Player owner, FishDefinition fish, Pos home) {
        return CombatMob.fishing(fish.entityType(), Component.text(fish.name()), fish.maxHealth(), home, owner, petOwner);
    }

    @Override public Handle register(Player owner, Entity fish, FishDefinition definition, BooleanSupplier hittable,
                                     DoubleConsumer health, Runnable defeated) {
        if (!(fish instanceof CombatMob mob)) throw new IllegalArgumentException("釣りの戦闘個体ではありません");
        Runnable unregister = mob.registerFishingCombat(owner, hittable, health, defeated);
        // 解放後は通常Mobと同様に頭上へ名前・HPゲージ・数値を表示する。
        mob.setHealthInBossBar(false);
        mob.setOverheadHidden(false);
        return new Handle() {
            @Override public void close() {
                try { unregister.run(); }
                finally {
                    mob.setOverheadHidden(true);
                    mob.setHealthInBossBar(true);
                }
            }
            @Override public double maxHealth() { return mob.maximumHealth(); }
        };
    }
}
