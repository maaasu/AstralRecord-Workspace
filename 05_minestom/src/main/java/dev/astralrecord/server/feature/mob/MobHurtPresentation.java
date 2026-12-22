package dev.astralrecord.server.feature.mob;

import dev.astralrecord.server.feature.combat.effect.CueAudience;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityType;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.sound.SoundEvent;

/** モブ固有の被ダメージ音と、Paperの通常モブと同じ被弾粒子。 */
final class MobHurtPresentation {
    private static final int RADIUS = 64;
    // エンティティのIDとバニラの被ダメージ音のIDが異なる種類。
    private static final Map<EntityType, SoundEvent> HURT_SOUND_EXCEPTIONS = Map.of(
            EntityType.ARMOR_STAND, SoundEvent.ENTITY_ARMOR_STAND_HIT,
            EntityType.CAVE_SPIDER, SoundEvent.ENTITY_SPIDER_HURT,
            EntityType.MOOSHROOM, SoundEvent.ENTITY_COW_HURT,
            EntityType.PUFFERFISH, SoundEvent.ENTITY_PUFFER_FISH_HURT,
            EntityType.TRADER_LLAMA, SoundEvent.ENTITY_LLAMA_HURT);

    private MobHurtPresentation() {}

    static void playSound(CombatMob mob) {
        var sound = hurtSound(mob.getEntityType());
        if (sound == null) return;
        var instance = mob.getInstance();
        if (instance == null) return;
        var position = mob.getPosition();
        var packet = new SoundEffectPacket(sound, Sound.Source.HOSTILE, position, 1f, 1f,
                ThreadLocalRandom.current().nextLong());
        // Minestom 既定の entity.generic.hurt は CombatMob の EntityDamageEvent で止めている。
        // Geyser はモブ固有の entity.<type>.hurt を統合版の対応サウンドへ変換するため、両版の閲覧者へ送る。
        double range = CueAudience.javaSoundRange(1f);
        CueAudience.send(CueAudience.viewers(instance, position, range, range, mob::isViewer), packet);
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
        CueAudience.send(CueAudience.viewers(world, center, RADIUS, CueAudience.javaParticleRange(0, particle)), particle);
    }
}
