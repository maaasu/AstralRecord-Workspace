package dev.astralrecord.server.feature.challenge.boss.morgras;

import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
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
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.EntityTeleportPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;

/** Decorations never supply proof for the ritual's legitimate refuge-floor warning. */
public final class MorgrasRefugeModels implements AutoCloseable {
    private final Instance world;
    private final MorgrasChunkReceipts receipts;
    private final Predicate<Player> compatible;
    private final List<Marker> warning = new ArrayList<>(), flash = new ArrayList<>();
    private List<Pos> anchors = List.of();
    private long start, finish, flashStart;

    public MorgrasRefugeModels(Instance world, MorgrasChunkReceipts receipts, Predicate<Player> compatible) {
        this.world = world;
        this.receipts = receipts;
        this.compatible = compatible;
    }

    public void begin(Set<MorgrasRefugePlan.Cell> tiles,int y,long start,long finish) {
        clear(warning);
        this.start = start;
        this.finish = finish;
        anchors = MorgrasRefugeFrames.anchors(tiles,y);
        for (var tile : tiles) warning.add(new Marker(MorgrasRefugeFrames.Art.TILE, new Pos(tile.x()+.5,y,tile.z()+.5)));
        for (var pos : anchors) warning.add(new Marker(MorgrasRefugeFrames.Art.LANTERN,pos));
    }

    public void impact(long tick) {
        clear(flash);
        flashStart = tick;
        for (var pos : anchors) flash.add(new Marker(MorgrasRefugeFrames.Art.WARD,pos));
        clear(warning);
        anchors = List.of();
    }

    public void sync(List<Player> present,long tick) {
        if (tick >= flashStart+5) clear(flash);
        if (warning.isEmpty() && flash.isEmpty()) return;
        var java = present.stream().filter(p -> p.isOnline() && !p.isDead() && p.getInstance() == world
                && !BedrockInventoryBridge.isBedrock(p) && compatible.test(p)).toList();
        double p = Math.clamp((tick-start)/(double)Math.max(1,finish-start),0,1);
        double f = Math.clamp((tick-flashStart)/5.0,0,1);
        // Animated models update in five-tick steps, but a new viewer sees the current pose immediately.
        for (var marker : warning) marker.sync(java,p,(tick-start)%5==0);
        for (var marker : flash) marker.sync(java,f,true);
    }

    public boolean active() { return !warning.isEmpty() || !flash.isEmpty(); }

    @Override public void close() { clear(warning); clear(flash); anchors = List.of(); }

    private void clear(List<Marker> markers) {
        for (var marker : markers) marker.close();
        markers.clear();
    }

    private final class Marker {
        public final MorgrasRefugeFrames.Art art;
        public final Pos base;
        public final Set<Player> viewers = new HashSet<>();
        public final Entity display = new Entity(EntityType.ITEM_DISPLAY);
        public MorgrasRefugeFrames.Pose rendered;

        public Marker(MorgrasRefugeFrames.Art art, Pos base) {
            this.art = art;
            this.base = base;
            display.setNoGravity(true);
            display.editEntityMeta(ItemDisplayMeta.class, meta -> {
                meta.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.FIXED);
                meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
                meta.setViewRange(2f);
                meta.setBrightness(15,15);
                meta.setPosRotInterpolationDuration(art == MorgrasRefugeFrames.Art.LANTERN ? 5 : 1);
            });
        }

        public void sync(List<Player> batch,double progress,boolean advance) {
            var eligible = batch.stream().filter(p -> p.getPosition().distanceSquared(base) <= 64*64
                    && world.isChunkLoaded(base)
                    && receipts.revision(p,world,base.blockX()>>4,base.blockZ()>>4)>0).toList();
            var desired = new HashSet<>(eligible);
            viewers.removeIf(p -> {
                if (desired.contains(p)) return false;
                remove(p);
                return true;
            });
            if (eligible.isEmpty()) return;
            var previous = rendered;
            if (advance || previous == null || eligible.stream().anyMatch(p -> !viewers.contains(p)))
                rendered = MorgrasRefugeFrames.sample(art,base,progress);
            boolean updated = previous == null || previous.frame()!=rendered.frame();
            boolean moved = previous == null || !previous.at().equals(rendered.at());
            if (updated) display.editEntityMeta(ItemDisplayMeta.class, meta -> meta.setItemStack(
                    ItemStack.of(Material.PAPER).with(DataComponents.ITEM_MODEL,art.model)
                         .with(DataComponents.CUSTOM_MODEL_DATA,new CustomModelData(List.of((float)rendered.frame()),
                                List.of(),List.of(),List.of()))));
            for (var p : eligible) {
                var at = rendered.at();
                if (viewers.add(p)) p.sendPackets(new SpawnEntityPacket(display.getEntityId(),display.getUuid(),
                        EntityType.ITEM_DISPLAY,at,at.yaw(),0,Vec.ZERO),display.getMetadataPacket());
                else {
                    if (updated) p.sendPacket(display.getMetadataPacket());
                    if (moved) p.sendPacket(new EntityTeleportPacket(display.getEntityId(),at,Vec.ZERO,0,false));
                }
            }
        }
        public void close() { viewers.forEach(this::remove); viewers.clear(); }
        private void remove(Player p) {
            try {
                if (p.isOnline() && p.getInstance() == world) p.sendPacket(new DestroyEntitiesPacket(display.getEntityId()));
            } catch (RuntimeException ignored) { /* A disconnected viewer needs no particle cleanup. */ }
        }
    }
}
