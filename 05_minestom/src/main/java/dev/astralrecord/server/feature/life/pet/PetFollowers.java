package dev.astralrecord.server.feature.life.pet;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.life.pet.PetData.Master;
import dev.astralrecord.server.feature.life.pet.PetData.Pet;
import dev.astralrecord.server.feature.life.pet.PetData.Species;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.color.DyeColor;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.DamageType;
import net.minestom.server.network.packet.server.play.DamageEventPacket;
import dev.astralrecord.server.feature.combat.CombatDefense;
import net.minestom.server.entity.metadata.animal.tameable.CatMeta;
import net.minestom.server.entity.metadata.animal.tameable.CatVariant;
import net.minestom.server.entity.metadata.animal.tameable.TameableAnimalMeta;
import net.minestom.server.entity.metadata.animal.tameable.WolfMeta;
import net.minestom.server.entity.metadata.MobMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.registry.RegistryKey;
import net.minestom.server.tag.Tag;

/** サーバー tick 上で所有者に追従し、インスタンスの外にペットを残さない。 */
final class PetFollowers {
    private static final Tag<Player> OWNER = Tag.Transient("astralrecord:live_companion_owner");
    private static final double FOLLOW_DISTANCE = 0.7;
    private static final double TELEPORT_DISTANCE = 12.0;
    private static final int[] GROUND_STEPS = {0, 1, -1, -2};
    private static final Set<String> CAT_TYPES = Set.of("all_black", "black", "british_shorthair", "calico",
            "jellie", "persian", "ragdoll", "red", "siamese", "tabby", "white");

    private final Map<Player, Follower> followers = new ConcurrentHashMap<>();
    private final BiConsumer<Player, String> onFollow;
    private final BiConsumer<Player, String> onDefeat;
    private volatile boolean closed;
    private volatile PetBasicCombatPreview combat;

    PetFollowers(BiConsumer<Player, String> onFollow) {
        this(onFollow, (player, name) -> {});
    }

    PetFollowers(BiConsumer<Player, String> onFollow, BiConsumer<Player, String> onDefeat) {
        this.onFollow = onFollow;
        this.onDefeat = onDefeat;
    }

    void update(Player owner, Master master, Pet pet) {
        if (closed) return;
        Instance world = owner.getInstance();
        Species species = pet == null || master == null ? null : master.species().get(pet.species());
        if (species == null || pet.egg() || pet.dead() || world == null || owner.isDead()) {
            remove(owner);
            return;
        }
        Pos desired = behind(owner, world);
        Follower current = followers.get(owner);
        if (current != null && current.pet.id().equals(pet.id()) && current.vitals.dead()
                && current.pet.version() >= pet.version()) return;
        if (current == null || current.world != world || !current.pet.id().equals(pet.id())
                || current.entity.isRemoved()) {
            remove(owner);
            if (world.getChunkAt(desired) != null) spawn(owner, world, desired, master, pet, species);
            return;
        }
        if (!current.ready) return;
        if (SkillConditions.has(current.entity, SkillConditions.Type.FROZEN)) {
            stopFrozen(current.entity);
            return;
        }
        if (!current.pet.equals(pet)) {
            appearance(current.entity, owner, master, pet);
            current.pet = pet;
        }
        current.species = species;
        var preview = combat;
        if (preview != null) {
            long tick = owner.getAliveTicks();
            preview.heal(owner, current.entity, species, pet, current.healing, tick);
            boolean mayRepath = tick >= current.nextCombatPath;
            if (mayRepath) current.nextCombatPath = tick + 12;
            if (preview.run(owner, current.entity, master, species, pet, current.basicCombat, mayRepath)) return;
        }
        move(current, desired);
    }

    private void spawn(Player owner, Instance world, Pos desired, Master master, Pet pet, Species species) {
        LivingEntity entity = combat == null ? new LivingEntity(species.entityType()) : new EntityCreature(species.entityType());
        entity.setTag(OWNER, owner);
        entity.setHasPhysics(false);
        entity.setNoGravity(true);
        entity.setInvulnerable(true);
        if (entity.getEntityMeta() instanceof MobMeta mob) mob.setNoAi(true);
        appearance(entity, owner, master, pet);
        var next = new Follower(world, entity, pet, species);
        var preview = combat;
        if (preview != null) {
            preview.restore(pet, species, next.basicCombat, next.strikes, next.healing);
            world.setTag(CombatMob.PREVIEW_PET_WORLD, true);
            entity.setTag(CombatMob.PREVIEW_PET_TARGET, new CombatMob.PreviewPetTarget() {
                @Override public Player owner() {
                    return ownerOf(entity) == owner && preview.ownerCombatStats(owner) != null ? owner : null;
                }

                @Override public CombatDefense defense() {
                    var ownerStats = preview.ownerCombatStats(owner);
                    var record = next.pet;
                    var kind = next.species;
                    return ownerStats == null ? CombatDefense.NONE : PetIncomingVitals.defense(
                            ownerStats.applyAsDouble("DEFENSE"), ownerStats.applyAsDouble("EVASION"),
                            kind.defense().coefficient(record.currentDefense()),
                            kind.evasion().coefficient(record.currentEvasion()));
                }

                @Override public void hit(CombatMob source, double damage) {
                    if (owner() != owner) return;
                    entity.scheduler().scheduleNextTick(() ->
                            applyIncoming(owner, source, next, preview, damage));
                }

                @Override public void emberHit(CombatMob source, double damage, long frozenTicks, double frozenChance,
                                               long burningTicks, double burningChance) {
                    if (owner() != owner) return;
                    entity.scheduler().scheduleNextTick(() -> {
                        if (!applyIncoming(owner, source, next, preview, damage)) return;
                        var periodic = (java.util.function.DoubleConsumer) amount ->
                                applyAcceptedDamage(owner, source, next, preview, amount);
                        if (SkillConditions.applyPreviewPetMagic(source, entity, SkillConditions.Type.FROZEN,
                                frozenChance, frozenTicks, periodic)) stopFrozen(entity);
                        SkillConditions.applyPreviewPetMagic(source, entity, SkillConditions.Type.BURNING,
                                burningChance, burningTicks, periodic);
                    });
                }
            });
        }
        followers.put(owner, next);
        try {
            entity.setInstance(world, desired).whenComplete((ignored, failure) -> {
                if (failure != null && !closed) ServerExceptions.report("PetFollowers#spawn", failure);
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    if (closed || failure != null || followers.get(owner) != next || !owner.isOnline()
                            || owner.getInstance() != world) {
                        followers.remove(owner, next);
                        entity.remove();
                        return;
                    }
                    next.ready = true;
                    onFollow.accept(owner, pet.species());
                });
            });
        } catch (RuntimeException unavailable) {
            if (!closed) ServerExceptions.report("PetFollowers#spawn", unavailable);
            followers.remove(owner, next);
            entity.remove();
        }
    }

    private boolean applyIncoming(Player owner, CombatMob source, Follower follower,
                                  PetBasicCombatPreview preview, double damage) {
        if (source.getInstance() != follower.world || !source.isActive()
                || source.isDead() || !source.canBeAttackedBy(owner)) return false;
        return applyAcceptedDamage(owner, source, follower, preview, damage);
    }

    private boolean applyAcceptedDamage(Player owner, CombatMob source, Follower follower,
                                        PetBasicCombatPreview preview, double damage) {
        if (ownerOf(follower.entity) != owner || !CombatMob.canReceiveFieldSpell(owner)
                || combat != preview || preview.ownerCombatStats(owner) == null) return false;
        var pet = follower.pet;
        var coefficient = follower.species.vitality().coefficient(pet.currentVitality());
        double maximum = PetIncomingVitals.maxHealth(owner.getAttributeValue(Attribute.MAX_HEALTH), coefficient);
        var hit = follower.vitals.damage(damage, maximum);
        if (hit.damage() <= 0) return false;
        int cause = source.isRemoved() || source.getInstance() != follower.world ? 0 : source.getEntityId();
        follower.entity.sendPacketToViewers(new DamageEventPacket(follower.entity.getEntityId(), DamageType.GENERIC,
                cause, cause, null));
        if (hit.defeated()) {
            follower.entity.removeTag(CombatMob.PREVIEW_PET_TARGET);
            follower.entity.removeTag(OWNER);
            follower.entity.remove();
            onDefeat.accept(owner, pet.name().isBlank() ? follower.species.name() : pet.name());
        }
        return !hit.defeated();
    }

    private static void stopFrozen(LivingEntity entity) {
        if (entity instanceof net.minestom.server.entity.EntityCreature moving) moving.getNavigator().reset();
        if (entity.getVelocity().lengthSquared() > 1e-8) entity.setVelocity(net.minestom.server.coordinate.Vec.ZERO);
    }

    private static void appearance(LivingEntity entity, Player owner, Master master, Pet pet) {
        entity.set(DataComponents.CUSTOM_NAME, Component.text(pet.title(master) + "　Lv." + pet.level()));
        entity.setCustomNameVisible(true);
        entity.getAttribute(Attribute.SCALE).setBaseValue(Math.clamp(master.size(pet), 0.0625, 16));
        if (entity.getEntityMeta() instanceof TameableAnimalMeta tameable) {
            tameable.setTamed(true);
            tameable.setOwner(owner.getUuid());
            DyeColor color = color(pet.collarColor());
            if (tameable instanceof WolfMeta && color != null) entity.set(DataComponents.WOLF_COLLAR, color);
            if (tameable instanceof CatMeta) {
                if (color != null) entity.set(DataComponents.CAT_COLLAR, color);
                String kind = pet.catType().toLowerCase(Locale.ROOT);
                if (CAT_TYPES.contains(kind)) entity.set(DataComponents.CAT_VARIANT, RegistryKey.<CatVariant>of("minecraft:" + kind));
            }
        }
    }

    private static DyeColor color(String value) {
        String name = value.toUpperCase(Locale.ROOT);
        for (DyeColor color : DyeColor.values()) if (color.name().equals(name)) return color;
        return null;
    }

    private static Pos behind(Player owner, Instance world) {
        Pos pos = owner.getPosition();
        double angle = Math.toRadians(pos.yaw());
        Pos offset = pos.add(1.65 * Math.sin(angle), 0, -1.65 * Math.cos(angle));
        if (world.getChunkAt(offset) == null) return pos;
        for (int step : GROUND_STEPS) {
            int y = offset.blockY() + step;
            if (y <= world.getCachedDimensionType().minY() || y + 1 >= world.getCachedDimensionType().maxY()) continue;
            if (world.getBlock(offset.blockX(), y - 1, offset.blockZ()).solid()
                    && !world.getBlock(offset.blockX(), y, offset.blockZ()).solid()
                    && !world.getBlock(offset.blockX(), y + 1, offset.blockZ()).solid()) {
                return new Pos(offset.x(), y, offset.z(), pos.yaw(), 0);
            }
        }
        return pos.withPitch(0);
    }

    private static void move(Follower pet, Pos desired) {
        Pos current = pet.entity.getPosition();
        double distance = current.distance(desired);
        if (distance <= FOLLOW_DISTANCE) return;
        Pos next = desired;
        if (distance < TELEPORT_DISTANCE) {
            double step = Math.min(1, 0.6 / distance);
            double x = desired.x() - current.x(), y = desired.y() - current.y(), z = desired.z() - current.z();
            Pos candidate = current.add(x * step, y * step, z * step);
            next = candidate.withDirection(desired.sub(current));
        }
        if (pet.world.getChunkAt(next) != null) pet.entity.refreshPosition(next, true);
    }

    void enableCombat(PetBasicCombatPreview preview) { combat = preview; }

    void prefer(Player owner, CombatMob enemy) {
        var current = followers.get(owner);
        if (combat != null && current != null && ownerOf(current.entity) == owner) current.basicCombat.prefer(enemy);
    }

    void signal(Player owner, CombatMob target, PetStrikeTriggers.Trigger trigger) {
        var preview = combat;
        var follower = followers.get(owner);
        if (preview == null || follower == null || ownerOf(follower.entity) != owner
                || follower.pet.learnedSkills().isEmpty()) return;
        owner.scheduler().scheduleNextTick(() -> {
            if (followers.get(owner) != follower || ownerOf(follower.entity) != owner
                    || SkillConditions.has(follower.entity, SkillConditions.Type.FROZEN)) return;
            preview.strikes(owner, follower.entity, follower.species, follower.pet, target, follower.strikes, trigger);
        });
    }

    Player ownerOf(Entity entity) {
        if (entity == null || entity.isRemoved() || !entity.isActive()) return null;
        var owner = entity.getTag(OWNER);
        var current = owner == null ? null : followers.get(owner);
        return current != null && current.ready && !current.vitals.dead() && current.entity == entity && owner.isOnline() && owner.isActive() && !owner.isDead()
                && owner.getInstance() == current.world && entity.getInstance() == current.world ? owner : null;
    }

    void remove(Player player) {
        Follower previous = followers.remove(player);
        if (previous != null) {
            previous.entity.removeTag(OWNER);
            previous.entity.removeTag(CombatMob.PREVIEW_PET_TARGET);
            if (previous.entity.getInstance() != null) previous.entity.remove();
        }
    }

    void close() {
        closed = true;
        for (Player player : Set.copyOf(followers.keySet())) remove(player);
    }

    private static final class Follower {
        final Instance world;
        final LivingEntity entity;
        volatile Pet pet;
        volatile Species species;
        final PetStrikeTriggers.State strikes = new PetStrikeTriggers.State();
        final PetPeriodicHealing.State healing = new PetPeriodicHealing.State();
        volatile boolean ready;
        final PetBasicAttackState basicCombat = new PetBasicAttackState();
        final PetIncomingVitals vitals;
        long nextCombatPath;

        Follower(Instance world, LivingEntity entity, Pet pet, Species species) {
            this.world = world;
            this.entity = entity;
            this.pet = pet;
            this.species = species;
            this.vitals = new PetIncomingVitals(pet.health(), pet.dead());
        }
    }
}
