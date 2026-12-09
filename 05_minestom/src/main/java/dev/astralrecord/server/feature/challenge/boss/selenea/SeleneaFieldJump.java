package dev.astralrecord.server.feature.challenge.boss.selenea;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import net.minestom.server.entity.EntityPose;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.potion.Potion;
import net.minestom.server.potion.PotionEffect;
import net.minestom.server.potion.TimedPotion;

/** Temporary field-owned jump effect, with per-connection ownership and remaining-duration restoration. */
public final class SeleneaFieldJump {
    private static final int AMPLIFIER=20, DURATION=80, REFRESH_AT=40;
    private static final PotionEffect EFFECT=PotionEffect.JUMP_BOOST;
    private final Instance room;
    private final Map<Player,Lease> leases=new HashMap<>();

    public SeleneaFieldJump(Instance room) { this.room=room; }

    public void tick(List<Player> roster) {
        var online=new HashSet<>(roster);
        for(var p:List.copyOf(leases.keySet())) if(!online.contains(p)) clear(p,!p.isDead());
        for(var player:online) update(player);
    }

    public void close() {
        for(var p:List.copyOf(leases.keySet())) clear(p,!p.isDead());
    }

    private void update(Player p) {
        if(!p.isOnline() || p.isRemoved() || p.isDead() || p.getInstance()!=room
                || p.getGameMode()==GameMode.SPECTATOR || p.isFlying()
                || p.getPose()==EntityPose.FALL_FLYING || p.getVehicle()!=null) {
            clear(p,!p.isDead());
            return;
        }
        var feet=p.getPosition().asVec();
        if(!room.isChunkLoaded(feet) || room.getBlock(feet).liquid()) {
            clear(p,true);
            return;
        }
        TimedPotion current=p.getEffect(EFFECT);
        var lease=leases.get(p);
        if(lease!=null && current!=lease.own) {
            leases.remove(p);
            if(current==null && remaining(p,lease.own)==0) restore(p,lease.hidden);
            lease=null;
            current=p.getEffect(EFFECT);
        }
        if(p.isOnGround()) {
            var below=feet.sub(0,.05,0);
            var block=room.getBlock(below);
            double y=below.blockY()+block.collisionShape().relativeEnd().y();
            if(!block.key().equals(Block.EMERALD_BLOCK.key()) || Math.abs(feet.y()-y)>.1) {
                clear(p,true);
                return;
            }
            if(lease==null) {
                if(current==null || current.potion().amplifier()<AMPLIFIER) apply(p,current);
                return;
            }
        }
        if(lease!=null && remaining(p,lease.own)<=REFRESH_AT) apply(p,lease.hidden);
    }

    private void apply(Player p,TimedPotion hidden) {
        var effect=new Potion(EFFECT,AMPLIFIER,DURATION,0);
        p.addEffect(effect);
        var replacement=p.getEffect(EFFECT);
        if(replacement!=null && replacement.potion()==effect) leases.put(p,new Lease(replacement,hidden));
    }

    private void clear(Player p,boolean restore) {
        var lease=leases.remove(p);
        if(lease==null || !p.isOnline() || p.isRemoved()) return;
        if(p.getEffect(EFFECT)==lease.own) {
            p.removeEffect(EFFECT);
            if(restore) restore(p,lease.hidden);
        }
    }

    private static void restore(Player p,TimedPotion saved) {
        if(saved==null || p.hasEffect(EFFECT)) return;
        int ticks=remaining(p,saved);
        if(ticks!=0) p.addEffect(new Potion(EFFECT,saved.potion().amplifier(),ticks,saved.potion().flags()));
    }

    private static int remaining(Player p,TimedPotion potion) {
        int total=potion.potion().duration();
        if(total<0) return total;
        return (int)Math.clamp(total-(p.getAliveTicks()-potion.startingTicks()),0,total);
    }

    private record Lease(TimedPotion own,TimedPotion hidden) {}
}
