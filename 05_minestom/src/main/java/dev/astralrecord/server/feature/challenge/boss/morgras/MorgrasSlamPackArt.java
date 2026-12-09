package dev.astralrecord.server.feature.challenge.boss.morgras;

import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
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
import net.minestom.server.item.component.CustomModelData;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;

/** Per-viewer presentation. No actual entities are registered or allowed to influence collision. */
public final class MorgrasSlamPackArt {
    private static final long IMPACT_TICKS = 16;
    private final Instance world;
    private final Predicate<Player> javaReady;
    private Effect current;

    public MorgrasSlamPackArt(Instance world, Predicate<Player> javaReady) {
        this.world = world;
        this.javaReady = javaReady;
    }

    public void begin(MorgrasAttackArea fan, boolean impact, long tick) {
        cancel();
        current = new Effect(impact ? MorgrasSlamArt.impact(fan) : MorgrasSlamArt.warning(fan), impact, tick);
    }

    public void sync(List<Player> players, long tick) {
        if (current == null) return;
        if (current.impact && tick - current.born >= IMPACT_TICKS) {
            cancel();
            return;
        }
        current.sync(players, tick);
    }

    public void cancel() {
        var effect = current;
        current = null;
        if (effect != null) effect.close();
    }

    private static boolean bedrock(Player p) { return BedrockInventoryBridge.isBedrock(p); }

    private record Piece(MorgrasSlamArt.Shape shape, Entity java, Entity bedrock, SpawnEntityPacket marker) {}

    private final class Effect {
        private final List<MorgrasSlamArt.Shape> shapes;
        private final boolean impact;
        private final long born;
        private List<Piece> pieces = List.of();
        private List<Integer> javaIds = List.of(), bedrockIds = List.of();
        private final Set<Player> viewers = new HashSet<>();
        private int previousFrame = -1;

        public Effect(List<MorgrasSlamArt.Shape> shapes, boolean impact, long born) {
            this.shapes = List.copyOf(shapes);
            this.impact = impact;
            this.born = born;
        }

        public void sync(List<Player> players, long now) {
            var audience = players.stream().filter(p -> p.isOnline() && p.getInstance() == world
                    && (bedrock(p) || javaReady.test(p))).toList();
            if (!audience.isEmpty() && pieces.isEmpty()) {
                pieces = shapes.stream().map(Effect::piece).toList();
                javaIds = pieces.stream().map(p -> p.java().getEntityId()).toList();
                bedrockIds = pieces.stream().map(p -> p.bedrock().getEntityId()).toList();
            }
            if (pieces.isEmpty()) return;
            int frame = MorgrasSlamArt.frameAt(shapes.getFirst().style(), now - born);
            boolean changed = frame != previousFrame;
            if (changed) {
                previousFrame = frame;
                for (var p : pieces) p.java().editEntityMeta(ItemDisplayMeta.class, meta -> meta.setItemStack(
                        ItemStack.of(Material.PAPER).with(DataComponents.ITEM_MODEL, p.shape().style().itemModel)
                                .with(DataComponents.CUSTOM_MODEL_DATA,
                                    new CustomModelData(List.of((float)frame),List.of(),List.of(),List.of()))));
            }
            var currentAudience = new HashSet<>(audience);
            viewers.removeIf(p -> {
                if (currentAudience.contains(p)) return false;
                remove(p);
                return true;
            });
            for (var p : audience) {
                boolean newcomer = viewers.add(p);
                boolean bedrock = bedrock(p);
                if (!newcomer && (bedrock || !changed)) continue;
                var updates = new ArrayList<SendablePacket>();
                for (var piece : pieces) {
                    if (bedrock) updates.add(piece.marker());
                    else {
                        var at = piece.shape().at();
                        if (newcomer) updates.add(new SpawnEntityPacket(piece.java().getEntityId(), piece.java().getUuid(),
                                EntityType.ITEM_DISPLAY, at, at.yaw(), 0, Vec.ZERO));
                        updates.add(piece.java().getMetadataPacket());
                    }
                }
                p.sendPackets(updates);
            }
        }

        private static Piece piece(MorgrasSlamArt.Shape shape) {
            var display = new Entity(EntityType.ITEM_DISPLAY);
            display.setNoGravity(true);
            display.editEntityMeta(ItemDisplayMeta.class, meta -> {
                meta.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.FIXED);
                meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
                meta.setViewRange(2f);
                meta.setBrightness(15, 15);
                meta.setScale(new Vec(shape.width(), shape.height(), shape.length()));
            });
            var carrier = new Entity(EntityType.TEXT_DISPLAY);
            var at = shape.at();
            var spawn = new SpawnEntityPacket(carrier.getEntityId(),
                    shape.marker(ThreadLocalRandom.current().nextLong()), EntityType.TEXT_DISPLAY, at, at.yaw(), 0, Vec.ZERO);
            return new Piece(shape, display, carrier, spawn);
        }

        public void close() { viewers.forEach(this::remove); viewers.clear(); }
        private void remove(Player player) {
            if (player.isOnline() && player.getInstance() == world)
                player.sendPacket(new DestroyEntitiesPacket(bedrock(player) ? bedrockIds : javaIds));
        }
    }
}
