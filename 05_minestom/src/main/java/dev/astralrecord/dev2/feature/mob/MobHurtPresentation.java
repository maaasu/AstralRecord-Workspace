package dev.astralrecord.dev2.feature.mob;

import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.EntityTracker;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.sound.SoundEvent;

/** モブ固有の被ダメージ音と、Paperの通常モブと同じ被弾粒子。 */
final class MobHurtPresentation {
    private static final int RADIUS = 64;
    // エンティティのIDとバニラの被ダメージ音のIDが異なる種類。
    private static final Map<EntityType, SoundEvent> HURT_SOUND_EXCEPTIONS = Map.of(
            EntityType.CAVE_SPIDER, SoundEvent.ENTITY_SPIDER_HURT,
            EntityType.MOOSHROOM, SoundEvent.ENTITY_COW_HURT,
            EntityType.PUFFERFISH, SoundEvent.ENTITY_PUFFER_FISH_HURT,
            EntityType.TRADER_LLAMA, SoundEvent.ENTITY_LLAMA_HURT);

    private MobHurtPresentation() {}

    static void playSound(CombatMob mob) {
        var sound = hurtSound(mob.getEntityType());
        if (sound == null) return;
        var packet = new SoundEffectPacket(sound, Sound.Source.HOSTILE, mob.getPosition(), 1f, 1f,
                ThreadLocalRandom.current().nextLong());
        // Geyser は既存の被弾通知を統合版の被弾イベントに変換し、統合版側で被ダメージ音が鳴る。
        for (var viewer : mob.getViewers()) {
            if (!BedrockInventoryBridge.isBedrock(viewer)) viewer.sendPacket(packet);
        }
    }

    private static SoundEvent hurtSound(EntityType type) {
        var sound = HURT_SOUND_EXCEPTIONS.get(type);
        return sound != null ? sound : SoundEvent.fromKey("entity." + type.key().value() + ".hurt");
    }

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
