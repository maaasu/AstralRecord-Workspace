package dev.astralrecord.dev2.feature.pet;

import dev.astralrecord.dev2.feature.pet.PetData.Master;
import dev.astralrecord.dev2.feature.pet.PetData.Pet;
import dev.astralrecord.dev2.feature.pet.PetData.Species;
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
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.metadata.animal.tameable.CatMeta;
import net.minestom.server.entity.metadata.animal.tameable.CatVariant;
import net.minestom.server.entity.metadata.animal.tameable.TameableAnimalMeta;
import net.minestom.server.entity.metadata.animal.tameable.WolfMeta;
import net.minestom.server.entity.metadata.MobMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.registry.RegistryKey;

/** サーバー tick 上で所有者に追従し、インスタンスの外にペットを残さない。 */
final class PetFollowers {
    private static final double FOLLOW_DISTANCE = 0.7;
    private static final double TELEPORT_DISTANCE = 12.0;
    private static final int[] GROUND_STEPS = {0, 1, -1, -2};
    private static final Set<String> CAT_TYPES = Set.of("all_black", "black", "british_shorthair", "calico",
            "jellie", "persian", "ragdoll", "red", "siamese", "tabby", "white");

    private final Map<Player, Follower> followers = new ConcurrentHashMap<>();
    private final BiConsumer<Player, String> onFollow;
    private volatile boolean closed;

    PetFollowers(BiConsumer<Player, String> onFollow) {
        this.onFollow = onFollow;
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
        if (current == null || current.world != world || !current.pet.id().equals(pet.id())
                || current.entity.isRemoved()) {
            remove(owner);
            if (world.getChunkAt(desired) != null) spawn(owner, world, desired, master, pet, species);
            return;
        }
        if (!current.ready) return;
        if (!current.pet.equals(pet)) {
            appearance(current.entity, owner, master, pet);
            current.pet = pet;
        }
        move(current, desired);
    }

    private void spawn(Player owner, Instance world, Pos desired, Master master, Pet pet, Species species) {
        var entity = new LivingEntity(species.entityType());
        entity.setHasPhysics(false);
        entity.setNoGravity(true);
        entity.setInvulnerable(true);
        if (entity.getEntityMeta() instanceof MobMeta mob) mob.setNoAi(true);
        appearance(entity, owner, master, pet);
        var next = new Follower(world, entity, pet);
        followers.put(owner, next);
        try {
            entity.setInstance(world, desired).whenComplete((ignored, failure) -> MinecraftServer.getSchedulerManager()
                    .scheduleNextTick(() -> {
                        if (closed || failure != null || followers.get(owner) != next || !owner.isOnline()
                                || owner.getInstance() != world) {
                            followers.remove(owner, next);
                            entity.remove();
                            return;
                        }
                        next.ready = true;
                        onFollow.accept(owner, pet.species());
                    }));
        } catch (RuntimeException unavailable) {
            followers.remove(owner, next);
            entity.remove();
        }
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

    void remove(Player player) {
        Follower previous = followers.remove(player);
        if (previous != null && previous.entity.getInstance() != null) previous.entity.remove();
    }

    void close() {
        closed = true;
        for (Player player : Set.copyOf(followers.keySet())) remove(player);
    }

    private static final class Follower {
        final Instance world;
        final LivingEntity entity;
        Pet pet;
        boolean ready;

        Follower(Instance world, LivingEntity entity, Pet pet) {
            this.world = world;
            this.entity = entity;
            this.pet = pet;
        }
    }
}
