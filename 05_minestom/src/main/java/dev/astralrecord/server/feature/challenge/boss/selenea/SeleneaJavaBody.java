package dev.astralrecord.server.feature.challenge.boss.selenea;

import dev.astralrecord.server.feature.challenge.boss.BossVisualCarrierMask;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.EntityTeleportPacket;

/** The model replaces only the carrier's view, never its collision or targeting. */
public final class SeleneaJavaBody {
    private final Predicate<Player> ready;
    private final SeleneaBodyModel model=new SeleneaBodyModel();
    private final Set<Player> shown=new HashSet<>();
    private Pos previous;
    private SeleneaBodyModel.Pose oldPose;
    private boolean oldImmune;
    private boolean oldHurt;
    private long hurtUntil;
    private long nextHit;

    public SeleneaJavaBody(Predicate<Player> ready) { this.ready=ready; }

    public void hurt(long tick) {
        if(tick<nextHit) return;
        nextHit=tick+10;
        hurtUntil=tick+6;
    }

    public void sync(LivingEntity source,SeleneaBodyModel.Pose pose,boolean immune,long tick) {
        var current=new HashSet<Player>();
        for(var p:source.getViewers()) {
            if(p.isOnline() && p.getInstance()==source.getInstance() && !BedrockInventoryBridge.isBedrock(p) && ready.test(p))
                current.add(p);
        }
        shown.removeIf(p->{
            if(current.contains(p)) return false;
            remove(p,source);return true;
        });
        if(current.isEmpty()) { previous=null; return; }
        Pos at=source.getPosition().withPitch(0);
        boolean jumped=previous==null || previous.distanceSquared(at)>9;
        boolean hurt=tick<hurtUntil;
        boolean update=jumped || tick%5==0 || pose!=oldPose || immune!=oldImmune || hurt!=oldHurt;
        var actor=update ? model.update(pose,tick,source.getAttributeValue(Attribute.SCALE),immune,hurt,jumped) : model.actor();
        var packets=new ArrayList<SendablePacket>(2);
        if(update) {
            packets.add(actor.getMetadataPacket());
            if(!at.equals(previous)) packets.add(new EntityTeleportPacket(actor.getEntityId(),at,Vec.ZERO,0,false));
            oldPose=pose;oldImmune=immune;oldHurt=hurt;previous=at;
        }
        for(var p:current) {
            if(shown.add(p)) {
                p.sendPackets(model.spawn(at),actor.getMetadataPacket());
                BossVisualCarrierMask.setHidden(p,source,true);
            } else if(!packets.isEmpty()) p.sendPackets(packets);
        }
    }

    public void close(LivingEntity source) {
        for(var p:shown) remove(p,source);
        shown.clear();
        previous=null;
    }

    private void remove(Player p,LivingEntity source) {
        BossVisualCarrierMask.clearMask(p,source);
        if(!p.isOnline() || p.getInstance()!=source.getInstance()) return;
        p.sendPacket(new DestroyEntitiesPacket(model.spawn(source.getPosition()).entityId()));
        if(source.getViewers().contains(p)) BossVisualCarrierMask.setHidden(p,source,false);
    }
}
