package dev.astralrecord.server.feature.combat;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.combat.effect.CueAudience;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.instance.EntityTracker;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.timer.TaskSchedule;

final class WeaponAttackEffects {
    private static final Key FONT = Key.key("astralrecord", "weapon_attack");
    private static final int FRAME_COUNT = 6;
    private static final int RELEASE_DISTANCE = 24;
    private static final int FLIGHT_DISTANCE = 64;
    private static final Particles SWORD_DUST = dust(0xb9c3cd, 0.85f, 3, new Vec(0.08));
    private static final Particles HAMMER_DUST = dust(0xcd9146, 1.1f, 5, new Vec(0.18, 0.14, 0.18));
    private static final Particles SPEAR_CRIT = new Particles(Particle.CRIT, 2, 0.025, 0.02f);
    private static final Particles LONGBOW_DUST = dust(0xd7be73, 0.85f, 2, new Vec(0.025));
    private static final Particles WAND_DUST = dust(0xffe14b, 0.7f, 2, new Vec(0.018));
    private static final Particles STAFF_DUST = dust(0xaf55f5, 0.75f, 2, new Vec(0.018));
    private static final Particles MAGIC_IMPACT = new Particles(Particle.ENCHANT, 8, 0.12, 0.05f);
    private static final Particles MAGIC_IMPACT_DUST = dust(0xaa46ff, 1.2f, 8, new Vec(0.08));
    private static final Particles SPEAR_TRAIL = new Particles(Particle.ENCHANTED_HIT, 1, 0.015, 0);

    private final Predicate<Player> hasPack;

    WeaponAttackEffects(Predicate<Player> hasPack) {
        this.hasPack = hasPack;
    }

    void release(Instance instance, NormalAttack attack, Pos start, Vec direction, BooleanSupplier active) {
        Release release = switch (attack) {
            case SWORD -> new Release(new Particles(Particle.SWEEP_ATTACK, 1, 0.15, 0), SWORD_DUST,
                    "entity.player.attack.sweep", 1, 1, 0, 1.55f);
            case HAMMER -> new Release(new Particles(Particle.EXPLOSION, 1, 0.08, 0), HAMMER_DUST,
                    "entity.generic.explode", 0.65f, 1.45f, 1, 1.90f);
            case SPEAR -> new Release(new Particles(Particle.ENCHANTED_HIT, 2, 0.15, 0), SPEAR_CRIT,
                    "item.trident.throw", 0.9f, 1.2f, 2, 1.00f);
            case BOW -> bowRelease(12, 1.15f);
            case SHORTBOW -> bowRelease(8, 1.50f);
            case LONGBOW -> bowRelease(18, 0.75f);
            case WAND -> magicRelease(4, 1.15f);
            case STAFF -> magicRelease(5, 1.45f);
        };
        showGlyph(instance, start, RELEASE_DISTANCE, release.column(), release.width(),
                frame -> meleePath(attack, start, direction, frame), active);
        sendParticles(instance, start, RELEASE_DISTANCE, release.primary(), release.secondary());
        playSound(instance, attack, start, release);

        if (attack == NormalAttack.SPEAR) {
            for (int step = 1; step <= 7; step++) {
                Pos position = start.add(direction.mul(0.65 * step));
                instance.scheduler().scheduleTask(() -> {
                    if (active.getAsBoolean()) {
                        sendParticles(instance, position, RELEASE_DISTANCE, SPEAR_TRAIL, SPEAR_CRIT);
                    }
                }, TaskSchedule.tick(step), TaskSchedule.stop());
            }
        }
    }

    void trail(Instance instance, NormalAttack attack, Pos previous, Pos now, int tick, BooleanSupplier active) {
        Particles primary = switch (attack) {
            case BOW -> new Particles(Particle.CRIT, 4, 0.02, 0);
            case SHORTBOW -> new Particles(Particle.CRIT, 2, 0.02, 0);
            case LONGBOW -> new Particles(Particle.CRIT, 7, 0.02, 0);
            case WAND -> new Particles(Particle.ENCHANT, 2, 0.02, 0.01f);
            case STAFF -> new Particles(Particle.ENCHANT, 3, 0.02, 0.01f);
            default -> throw new IllegalArgumentException(attack.name());
        };
        Particles secondary = switch (attack) {
            case LONGBOW -> LONGBOW_DUST;
            case WAND -> WAND_DUST;
            case STAFF -> STAFF_DUST;
            default -> null;
        };
        sendParticles(instance, now, FLIGHT_DISTANCE, primary, secondary);
        if ((tick & 1) == 1) {
            Vec halfStep = now.sub(previous).asVec().mul(0.5);
            Pos midpoint = previous.add(halfStep);
            int column = projectileColumn(attack);
            float width = attack == NormalAttack.STAFF ? 1.25f : 1.0f;
            showGlyph(instance, midpoint, FLIGHT_DISTANCE, column, width,
                    frame -> midpoint.add(halfStep.mul(Math.min(1, frame / 3.0))), active);
        }
    }

    void impact(Instance instance, NormalAttack attack, Pos position, BooleanSupplier active) {
        int column = projectileColumn(attack);
        float width = switch (attack) {
            case WAND -> 1.45f;
            case STAFF -> 1.80f;
            default -> 1.35f;
        };
        showGlyph(instance, position, FLIGHT_DISTANCE, column + 3, width, frame -> position, active);
        if (attack.kind() == NormalAttack.Kind.MAGIC) {
            sendParticles(instance, position, FLIGHT_DISTANCE, MAGIC_IMPACT, MAGIC_IMPACT_DUST);
        }
    }

    Entity createProjectileDisplay(Instance instance, NormalAttack attack, Pos start, Vec direction) {
        if (!instance.isChunkLoaded(start)) return null;
        Material material = switch (attack) {
            case WAND -> Material.HORN_CORAL_BLOCK;
            case STAFF -> Material.TUBE_CORAL_BLOCK;
            default -> Material.ARROW;
        };
        double size = switch (attack) {
            case BOW -> 0.7;
            case SHORTBOW -> 0.48;
            case LONGBOW -> 1.0;
            case WAND -> 0.28;
            case STAFF -> 0.4;
            default -> throw new IllegalArgumentException(attack.name());
        };
        Entity display = new Entity(EntityType.ITEM_DISPLAY);
        display.editEntityMeta(ItemDisplayMeta.class, meta -> {
            meta.setItemStack(ItemStack.of(material));
            meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
            meta.setScale(new Vec(size));
            meta.setShadowStrength(0);
            meta.setPosRotInterpolationDuration(1);
            meta.setTransformationInterpolationDuration(1);
            if (attack.kind() == NormalAttack.Kind.RANGED) {
                float pitch = (float) (Math.PI / 4);
                float yaw = (float) (-Math.PI / 8);
                float sinePitch = (float) Math.sin(pitch);
                float cosinePitch = (float) Math.cos(pitch);
                float sineYaw = (float) Math.sin(yaw);
                float cosineYaw = (float) Math.cos(yaw);
                meta.setLeftRotation(new float[]{cosineYaw * sinePitch, sineYaw * cosinePitch,
                        -sineYaw * sinePitch, cosineYaw * cosinePitch});
            }
        });
        placeDisplay(instance, display, start.withDirection(direction));
        return display;
    }

    void moveProjectileDisplay(Entity display, NormalAttack attack, Pos position, Vec velocity, int tick) {
        if (display == null || !display.isActive() || display.isRemoved()) return;
        Vec direction = velocity.normalize();
        Pos destination = position.withDirection(direction);
        if (attack.kind() == NormalAttack.Kind.RANGED) destination = destination.add(direction.mul(0.15));
        if (display.getInstance().isChunkLoaded(destination)) display.refreshPosition(destination);
        if (attack.kind() == NormalAttack.Kind.MAGIC) {
            double halfRoll = Math.toRadians((attack == NormalAttack.WAND ? 18 : 12) * tick) / 2;
            display.editEntityMeta(ItemDisplayMeta.class, meta -> {
                meta.setTransformationInterpolationStartDelta(0);
                meta.setLeftRotation(new float[]{0, 0, (float) Math.sin(halfRoll), (float) Math.cos(halfRoll)});
            });
        }
    }

    private void playSound(Instance instance, NormalAttack attack, Pos position, Release release) {
        Sound standard = Sound.sound(Key.key(release.sound()), Sound.Source.PLAYER,
                release.volume(), release.pitch());
        String soundKey = "combat.attack." + attack.name().toLowerCase(Locale.ROOT);
        Sound packed = Sound.sound(Key.key("astralrecord", soundKey), Sound.Source.PLAYER, 0.85f, 1.0f);
        instance.getEntityTracker().nearbyEntities(position, 16, EntityTracker.Target.PLAYERS,
                viewer -> viewer.playSound(hasPack.test(viewer) ? packed : standard, position));
    }

    private void sendParticles(Instance instance, Pos position, int distance, Particles first, Particles second) {
        ParticlePacket primary = first.at(position);
        ParticlePacket secondary = second == null ? null : second.at(position);
        var viewers = CueAudience.viewers(instance, position, distance,
                CueAudience.javaParticleRange(0, primary, secondary), viewer -> !hasPack.test(viewer));
        CueAudience.send(viewers, primary);
        if (secondary != null) CueAudience.send(viewers, secondary);
    }

    private void showGlyph(
            Instance instance, Pos origin, int distance, int column, float width,
            IntFunction<Pos> path, BooleanSupplier active) {
        Pos start = path.apply(0);
        if (!instance.isChunkLoaded(start)) return;
        Set<Player> viewers = new HashSet<>();
        instance.getEntityTracker().nearbyEntities(origin, distance, EntityTracker.Target.PLAYERS, viewer -> {
            if (hasPack.test(viewer)) viewers.add(viewer);
        });
        if (viewers.isEmpty()) return;

        Entity display = new Entity(EntityType.TEXT_DISPLAY);
        display.updateViewableRule(viewers::contains);
        display.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setText(glyph(column, 0));
            meta.setTranslation(new Vec(0, -width / 2, 0));
            meta.setScale(new Vec(width / 0.4f));
            meta.setBrightness(15, 15);
            meta.setBackgroundColor(0);
            meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
            meta.setPosRotInterpolationDuration(1);
        });
        placeDisplay(instance, display, start);
        for (int frame = 1; frame <= FRAME_COUNT; frame++) {
            int index = frame;
            instance.scheduler().scheduleTask(() -> {
                if (display.isRemoved()) return;
                if (index == FRAME_COUNT || !active.getAsBoolean()) {
                    display.remove();
                    return;
                }
                Pos next = path.apply(index);
                if (display.isActive() && instance.isChunkLoaded(next)) {
                    display.refreshPosition(next);
                    display.editEntityMeta(TextDisplayMeta.class, meta -> meta.setText(glyph(column, index)));
                }
            }, TaskSchedule.tick(frame), TaskSchedule.stop());
        }
    }

    private static void placeDisplay(Instance instance, Entity display, Pos start) {
        display.setNoGravity(true);
        display.setHasPhysics(false);
        display.setAutoViewEntities(false);
        display.setInstance(instance, start).exceptionally(error -> {
            ServerExceptions.report("WeaponAttackEffects#placeDisplay", error);
            display.remove();
            return null;
        });
    }

    private static Component glyph(int column, int frame) {
        if (column < 6) {
            int codePoint = 0xe100 + (frame + 1) * 6 + column;
            Component animated = Component.translatable("astralrecord.weapon_attack.frame",
                    Character.toString(0xe100 + column), Component.text(Character.toString(codePoint))).font(FONT);
            return Component.translatable("astralrecord.weapon_attack.glyph", "★", animated);
        }
        int codePoint = 0xe12a + frame * 6 + column - 6;
        return Component.translatable("astralrecord.weapon_attack.projectile", " ",
                Component.text(Character.toString(codePoint)).font(FONT));
    }

    private static Pos meleePath(NormalAttack attack, Pos start, Vec direction, int frame) {
        return switch (attack) {
            case SWORD -> {
                Vec lateral = new Vec(-direction.z(), 0, direction.x());
                if (lateral.lengthSquared() > 1.0e-6) lateral = lateral.normalize();
                double sweep = Math.min(1, frame / 4.0);
                yield start.add(direction.mul(attack.range * (0.16 + 0.44 * Math.sin(sweep * Math.PI))))
                        .add(lateral.mul(attack.hitRadius * (2 * sweep - 1)));
            }
            case HAMMER -> start.add(direction.mul(attack.range * 0.25 * Math.min(1, frame / 2.0)))
                    .sub(0, 0.75 * Math.min(1, frame / 3.0), 0);
            case SPEAR -> start.add(direction.mul(attack.range * switch (frame) {
                case 0 -> 0;
                case 1 -> 0.20;
                case 2 -> 0.50;
                case 3 -> 0.82;
                default -> 1;
            }));
            default -> start;
        };
    }

    private static int projectileColumn(NormalAttack attack) {
        return switch (attack) {
            case BOW, SHORTBOW, LONGBOW -> 6;
            case WAND -> 7;
            case STAFF -> 8;
            default -> throw new IllegalArgumentException(attack.name());
        };
    }

    private static Release bowRelease(int count, float pitch) {
        return new Release(new Particles(Particle.CRIT, count, 0.18, 0.02f), null,
                "entity.arrow.shoot", 1, pitch, 3, 1.1f);
    }

    private static Release magicRelease(int column, float width) {
        return new Release(new Particles(Particle.ENCHANT, 7, 0.06, 0.04f), null,
                "entity.evoker.cast_spell", 1, 1.45f, column, width);
    }

    private static Particles dust(int color, float scale, int count, Vec spread) {
        return new Particles(Particle.DUST.withProperties(TextColor.color(color), scale), count, spread, 0);
    }

    private record Release(Particles primary, Particles secondary, String sound, float volume,
            float pitch, int column, float width) {}

    private record Particles(Particle particle, int count, Vec spread, float extra) {
        Particles(Particle particle, int count, double spread, float extra) {
            this(particle, count, new Vec(spread), extra);
        }

        ParticlePacket at(Pos position) {
            return new ParticlePacket(particle, position, spread, extra, count);
        }
    }
}
