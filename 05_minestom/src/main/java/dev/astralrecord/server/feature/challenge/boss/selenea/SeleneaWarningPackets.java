package dev.astralrecord.server.feature.challenge.boss.selenea;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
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
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;

/** Viewer-specific packet actors for clients with the exact matching pack and bridge capability. */
public final class SeleneaWarningPackets {
    private static final long BEDROCK_EFFECT = 0x41535453454c4631L;
    private static final long PAYLOAD = 0xfff_ffff_ffffL;
    public enum Capability { NONE, JAVA, BEDROCK }

    private final Instance arena;
    private final Function<Player,Capability> capability;
    private final SeleneaEncounter.Warning warning;
    private final List<Piece> pieces;
    private final Map<Player,Capability> viewers = new HashMap<>();
    private boolean closed;

    public SeleneaWarningPackets(Instance arena, Function<Player,Capability> capability,
                          SeleneaEncounter.Warning warning, Vec bodyCenter) {
        this.arena=arena;
        this.capability=capability;
        this.warning=warning;
        this.pieces=SeleneaWarningLayout.build(warning,bodyCenter).stream().map(Piece::new).toList();
    }

    public void sync(List<Player> allowed, long tick) {
        if (closed || tick < warning.start()) return;
        if (tick >= warning.ends()) { close(); return; }
        var desired=new HashMap<Player,Capability>();
        for (Player p : allowed) {
            if (!p.isOnline() || p.getInstance()!=arena || p.getPosition().distanceSquared(warning.area().center())>64*64) continue;
            var mode=capability.apply(p);
            if (mode!=null && mode!=Capability.NONE) desired.put(p,mode);
        }
        viewers.entrySet().removeIf(old -> {
            if (desired.get(old.getKey())==old.getValue()) return false;
            remove(old.getKey(),old.getValue());
            return true;
        });
        if (desired.isEmpty()) return;
        var changed=pieces.stream().filter(p -> p.updateFrame(Math.max(0,tick-warning.start()))).toList();
        desired.forEach((p,mode) -> {
            boolean newViewer=viewers.put(p,mode)==null;
            if (!newViewer && (mode==Capability.BEDROCK || changed.isEmpty())) return;
            List<SendablePacket> packets=new ArrayList<>();
            for (Piece piece : newViewer?pieces:changed) {
                if (mode==Capability.BEDROCK) packets.add(piece.bedrockSpawn);
                else {
                    if(newViewer) packets.add(piece.javaSpawn);
                    packets.add(piece.display.getMetadataPacket());
                }
            }
            if(!packets.isEmpty()) p.sendPackets(packets);
        });
    }

    public void close() {
        if(closed) return;
        closed=true;
        viewers.forEach(this::remove);
        viewers.clear();
    }

    private void remove(Player p,Capability mode) {
        if (!p.isOnline() || pieces.isEmpty()) return;
        var ids=pieces.stream().map(piece -> mode==Capability.JAVA?piece.javaSpawn.entityId():piece.bedrockSpawn.entityId()).toList();
        p.sendPacket(new DestroyEntitiesPacket(ids));
    }

    public static UUID bedrockMarker(SeleneaWarningLayout.Marker shape,long salt) {
        long value=(salt & ~PAYLOAD) | shape.style().bedrock | (dimension(shape.width())<<8)
                | (dimension(shape.length())<<20) | (dimension(shape.height())<<32);
        return new UUID(BEDROCK_EFFECT,value);
    }

    private static long dimension(double blocks) { return Math.clamp(Math.round(blocks*32),1,0xfff); }

    private static final class Piece {
        public final SeleneaWarningLayout.Marker shape;
        public final Entity display=new Entity(EntityType.ITEM_DISPLAY);
        public final SpawnEntityPacket javaSpawn;
        public final SpawnEntityPacket bedrockSpawn;
        public int frame=-1;

        public Piece(SeleneaWarningLayout.Marker shape) {
            this.shape=shape;
            Vec pos=shape.center();
            var at=new Pos(pos.x(),pos.y(),pos.z(),(float)shape.yaw(),0);
            display.setNoGravity(true);
            display.editEntityMeta(ItemDisplayMeta.class,meta -> {
                meta.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.FIXED);
                meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
                meta.setViewRange(2f);
                meta.setBrightness(15,15);
                meta.setScale(new Vec(shape.width(),shape.height(),shape.length()));
            });
            int id=new Entity(EntityType.TEXT_DISPLAY).getEntityId();
            javaSpawn=new SpawnEntityPacket(display.getEntityId(),display.getUuid(),EntityType.ITEM_DISPLAY,at,at.yaw(),0,Vec.ZERO);
            bedrockSpawn=new SpawnEntityPacket(id,bedrockMarker(shape,ThreadLocalRandom.current().nextLong()),
                    EntityType.TEXT_DISPLAY,at,at.yaw(),0,Vec.ZERO);
        }

        public boolean updateFrame(long age) {
            int next=shape.style()==SeleneaWarningLayout.Style.BOUNDARY || shape.style()==SeleneaWarningLayout.Style.EDGE
                    ? 0 : (int)(age/3 % 4);
            if(frame==next) return false;
            frame=next;
            display.editEntityMeta(ItemDisplayMeta.class,meta -> meta.setItemStack(
                    ItemStack.of(Material.PAPER).with(DataComponents.ITEM_MODEL,"astralrecord:"+shape.style().model)
                            .with(DataComponents.CUSTOM_MODEL_DATA,new CustomModelData(List.of((float)frame),
                                    List.of(),List.of(),List.of()))));
            return true;
        }
    }
}
