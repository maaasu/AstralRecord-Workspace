package dev.astralrecord.server.feature.challenge.boss.sunbird;

import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;

/** Private per-arena packet models: no physical entities and no global viewer tracking. */
public final class SunbirdPackEffects {
    private static final long BEDROCK_SKILL_MARKER = 0x41535453554e4631L;
    private final Instance world;
    private final Predicate<Player> ready;
    private final boolean bedrockEffects;
    private Display warning;
    private Display tackle;
    private final List<Display> bursts = new ArrayList<>();

    public SunbirdPackEffects(Instance world, Predicate<Player> ready, boolean bedrockEffects) {
        this.world = world;
        this.ready = ready;
        this.bedrockEffects = bedrockEffects;
    }

    public Set<Player> warning(List<Player> players, SunbirdCastQueue.Window window, long tick) {
        warning = refresh(warning, window == null ? List.of() : SunbirdTelegraph.warning(window), players, tick);
        return warning == null ? Set.of() : warning.javaViewers();
    }

    public Set<Player> tackle(List<Player> players, SunbirdCastQueue.Tackle pending, long tick) {
        tackle = refresh(tackle, pending == null ? List.of() : SunbirdTelegraph.tackle(pending, false), players, tick);
        return tackle == null ? Set.of() : tackle.javaViewers();
    }

    public void impact(List<Player> players, List<SunbirdTelegraph.Shape> shapes, long tick) {
        if (shapes.isEmpty() || players.stream().noneMatch(this::eligible)) return;
        var burst = new Display(shapes, tick, true);
        burst.sync(players, tick);
        if (!burst.viewers.isEmpty()) bursts.add(burst);
    }

    public void tick(List<Player> players, long tick) {
        bursts.removeIf(burst -> {
            if (tick - burst.born >= 10) {
                burst.close();
                return true;
            }
            burst.sync(players, tick);
            return false;
        });
    }

    public void close() {
        if (warning != null) warning.close();
        if (tackle != null) tackle.close();
        bursts.forEach(Display::close);
        bursts.clear();
        warning = tackle = null;
    }

    private Display refresh(Display display, List<SunbirdTelegraph.Shape> shapes, List<Player> players, long tick) {
        if (display != null && !display.shapes.equals(shapes)) {
            display.close();
            display = null;
        }
        if (display == null && !shapes.isEmpty() && players.stream().anyMatch(this::eligible))
            display = new Display(shapes, tick, false);
        if (display != null) display.sync(players, tick);
        return display;
    }

    private boolean eligible(Player p) {
        return p.isOnline() && p.getInstance() == world
                && (BedrockInventoryBridge.isBedrock(p) ? bedrockEffects : ready.test(p));
    }

    public static UUID bedrockUuid(SunbirdTelegraph.Shape shape) {
        long random = ThreadLocalRandom.current().nextLong() & ~0xfffffffffffL;
        return new UUID(BEDROCK_SKILL_MARKER, random | shape.bedrockPayload());
    }

    private record Part(SunbirdTelegraph.Shape shape, Entity entity, Entity marker, UUID markerUuid) {}

    private final class Display {
        private final List<SunbirdTelegraph.Shape> shapes;
        private final List<Part> parts;
        private final List<Integer> ids;
        private final List<Integer> bedrockIds;
        private final Set<Player> viewers = new HashSet<>();
        private final long born;
        private final boolean burst;

        public Display(List<SunbirdTelegraph.Shape> shapes, long tick, boolean burst) {
            this.shapes = List.copyOf(shapes);
            born = tick;
            this.burst = burst;
            parts = shapes.stream().map(shape -> {
                var display = new Entity(EntityType.ITEM_DISPLAY);
                display.setNoGravity(true);
                display.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.FIXED);
                    meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
                    meta.setViewRange(2f);
                    meta.setBrightness(15, 15);
                    meta.setItemStack(ItemStack.of(Material.PAPER).with(DataComponents.ITEM_MODEL, shape.style().javaModel));
                });
                var marker = bedrockEffects ? new Entity(EntityType.TEXT_DISPLAY) : null;
                return new Part(shape, display, marker, marker == null ? null : bedrockUuid(shape));
            }).toList();
            ids = parts.stream().map(p -> p.entity().getEntityId()).toList();
            bedrockIds = bedrockEffects ? parts.stream().map(p -> p.marker().getEntityId()).toList() : List.of();
            pose(0, 0);
        }

        public void sync(List<Player> players, long tick) {
            long age = tick - born;
            boolean update = burst && age > 0 && age <= 8 && age % 2 == 0;
            if (update) pose(age, 2);
            var included = new HashSet<Player>();
            for (var p : players) {
                if (!eligible(p) || shapes.stream().anyMatch(s -> p.getPosition().distanceSquared(s.at()) > 64 * 64)) continue;
                included.add(p);
                boolean bedrock = BedrockInventoryBridge.isBedrock(p);
                if (viewers.add(p)) {
                    for (var part : parts) {
                        if (bedrock) {
                            var at = part.shape().at();
                            p.sendPacket(new SpawnEntityPacket(part.marker().getEntityId(), part.markerUuid(),
                                    EntityType.TEXT_DISPLAY, at, at.yaw(), 0, Vec.ZERO));
                            continue;
                        }
                        var e = part.entity();
                        var at = part.shape().at();
                        p.sendPackets(new SpawnEntityPacket(e.getEntityId(), e.getUuid(), EntityType.ITEM_DISPLAY,
                                at, at.yaw(), 0, Vec.ZERO), e.getMetadataPacket());
                    }
                } else if (update && !bedrock) {
                    for (var part : parts) p.sendPacket(part.entity().getMetadataPacket());
                }
            }
            viewers.removeIf(p -> {
                if (included.contains(p)) return false;
                destroy(p);
                return true;
            });
        }

        private void pose(long age, int interpolation) {
            float t = Math.clamp(age / 8f, 0, 1);
            for (var part : parts) {
                var shape = part.shape();
                boolean ring = burst && shape.style() == SunbirdTelegraph.Style.IMPACT;
                boolean line = burst && shape.style() == SunbirdTelegraph.Style.IMPACT_LINE;
                float sides = ring ? .55f + 1.10f * (1 - (1 - t) * (1 - t)) : 1;
                float height = ring ? .75f + .60f * (float)Math.sin(Math.PI * t) - .30f * t : 1;
                part.entity().editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(interpolation);
                    meta.setScale(new Vec(shape.width() * sides, shape.height() * height, shape.length() * sides));
                    meta.setTranslation(new Vec(0, 0, line ? -.69f * shape.length() * t : 0));
                });
            }
        }

        public Set<Player> javaViewers() {
            // Geyser may decline the custom entity if the Bedrock pack is missing. Keep particles for Bedrock as Paper did.
            return viewers.stream().filter(p -> !BedrockInventoryBridge.isBedrock(p))
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
        }

        public void close() { viewers.forEach(this::destroy); viewers.clear(); }

        private void destroy(Player p) {
            if (p.isOnline() && p.getInstance() == world) p.sendPacket(new DestroyEntitiesPacket(BedrockInventoryBridge.isBedrock(p) ? bedrockIds : ids));
        }
    }
}
