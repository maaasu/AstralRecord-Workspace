package dev.astralrecord.server.feature.challenge.boss.selenea;

import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.combat.CombatDefense;
import dev.astralrecord.server.feature.skill.effect.SeleneaMagicDamage;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.GameMode;
import net.minestom.server.instance.Instance;

/** Entry point for the opt-in boss room. Its lifetime is owned by the existing challenge mob. */
public final class SeleneaChallengeFight {
    public static final String FLAG="astralrecord.boss.selenea.experimentalMechanics";
    public static final String SUPPORT_FLAG="astralrecord.boss.selenea.experimentalSupport";
    public static final String FIELD="vanaheim_boss_selenea_field";
    private final CombatMob boss;
    private final Instance room;
    private final BooleanSupplier active;
    private final Supplier<List<Player>> members;
    private final Predicate<Player> current;
    private final SeleneaRoomCombat combat;
    private final SeleneaRoomPresentation presentation;
    private final SeleneaFieldJump jumpFloor;
    private final SeleneaFloor arenaFloor;
    private final SeleneaAttackArea centralScope;
    private final boolean originallyNoGravity;
    private final double originalScale;
    private final net.minestom.server.collision.BoundingBox originalBox;
    private final net.minestom.server.collision.BoundingBox ownedBox;
    private volatile Vec anchor;
    private volatile boolean relocating;
    private volatile boolean closed;
    private int motion;
    private Predicate<Player> javaPackReady=p->false;
    private Predicate<Player> bedrockPackReady=p->false;
    private SeleneaJavaBody javaBody;
    private long strikeUntil;
    private java.util.concurrent.CompletableFuture<Boolean> supportReady;
    private SeleneaSupportRoom supportRoom;
    private java.util.function.Consumer<Player> fixedBlast;
    private SeleneaNativeSupport.Frame supportFrame=SeleneaNativeSupport.Frame.EMPTY;

    public static boolean enabled(String bossId,String fieldId) {
        return enabled(Boolean.getBoolean(FLAG),bossId,fieldId);
    }

    public static boolean enabled(boolean explicitFlag,String bossId,String fieldId) {
        return explicitFlag && SeleneaMagicDamage.MOB_ID.equals(bossId) && FIELD.equals(fieldId);
    }

    public SeleneaChallengeFight(CombatMob boss, Instance room, Pos spawn, BooleanSupplier active,
                                Supplier<List<Player>> members, Predicate<Player> current,
                                Function<Player,Map<String,Double>> defense, MessageCatalog dictionary,
                                Function<Player,String> language, int partySize) {
        if (dictionary==null) throw new IllegalArgumentException("Missing Selenea dictionary");
        this.boss=boss;
        this.room=room;
        this.active=active;
        this.members=members;
        this.current=current;
        var requested=spawn.asVec();
        Double y=new SeleneaFloor(room,requested).nearbyFloor(requested);
        if(y==null || !SeleneaMagicDamage.MOB_ID.equals(boss.mobId()) || boss.getInstance()!=room)
            throw new IllegalArgumentException("Selenea arena not ready");
        this.anchor=requested.withY(y);
        this.arenaFloor=new SeleneaFloor(room,anchor);
        this.centralScope=new SeleneaAttackArea(SeleneaAttackArea.Shape.NONE,room.getUuid(),anchor,
                new Vec(1,0,0),List.of(),SeleneaAttackArea.FIELD_RADIUS,true);
        this.originalScale=boss.getAttribute(net.minestom.server.entity.attribute.Attribute.SCALE).getBaseValue();
        this.originalBox=boss.getBoundingBox();
        boss.setCombatPresentationScale(SeleneaBodyModel.COMBAT_SCALE);
        this.ownedBox=boss.getBoundingBox();
        this.combat=new SeleneaRoomCombat(boss,room,anchor,true,current,defense);
        this.combat.enablePressure(boss.getAliveTicks(),Math.max(1,partySize));
        // The live proxy/asset capability will be bound separately after client verification.
        this.presentation=new SeleneaRoomPresentation(room,combat,dictionary,language,this::presentationCapability);
        this.jumpFloor=new SeleneaFieldJump(room);
        this.originallyNoGravity=boss.hasNoGravity();
        boss.setNoGravity(true);
    }

    public void enableJavaPresentation(Predicate<Player> appliedManagedPack) {
        if(closed || javaBody!=null) throw new IllegalStateException("Presentation already assigned");
        this.javaPackReady=java.util.Objects.requireNonNull(appliedManagedPack);
        this.javaBody=new SeleneaJavaBody(this::javaReady);
    }

    public void enableBedrockPresentation(Predicate<Player> ready) {
        if(closed) throw new IllegalStateException("Presentation is closed");
        bedrockPackReady=java.util.Objects.requireNonNull(ready);
    }

    public SeleneaWarningPackets.Capability presentationCapability(Player p) {
        if(dev.astralrecord.server.shared.gui.BedrockInventoryBridge.isBedrock(p))
            return bedrockPackReady.test(p) ? SeleneaWarningPackets.Capability.BEDROCK : SeleneaWarningPackets.Capability.NONE;
        return javaReady(p) ? SeleneaWarningPackets.Capability.JAVA : SeleneaWarningPackets.Capability.NONE;
    }

    private boolean javaReady(Player p) {
        return !dev.astralrecord.server.shared.gui.BedrockInventoryBridge.isBedrock(p) && javaPackReady.test(p);
    }

    public void hurt(long tick) { if(javaBody!=null) javaBody.hurt(tick); }

    public void enableSupport(Function<String,com.google.gson.JsonObject> masters,
                              Function<Player,CombatDefense> defense, MessageCatalog dictionary,
                              Function<Player,String> language,java.util.function.Consumer<Player> fixedBlast) {
        if(closed || supportReady!=null) throw new IllegalStateException("Support is not attachable");
        this.fixedBlast=java.util.Objects.requireNonNull(fixedBlast);
        this.supportRoom=new SeleneaSupportRoom(room,anchor,
                new SeleneaNativeSupport(room,anchor,boss,masters,current,defense),dictionary,language,current);
        this.supportReady=SeleneaSupportPreload.prepare(room,anchor,
                ()->!closed && active.getAsBoolean() && boss.getInstance()==room && !boss.isRemoved());
    }

    public boolean tick(long tick) {
        if(closed || !active.getAsBoolean() || boss.isDead() || boss.isRemoved() || boss.getInstance()!=room) {
            close();
            return false;
        }
        var online=members.get().stream().filter(p->p.isOnline() && !p.isDead() && !p.isRemoved()
                && p.getInstance()==room && p.getGameMode()!=GameMode.SPECTATOR
                && p.getGameMode()!=GameMode.CREATIVE && current.test(p)).toList();
        jumpFloor.tick(online);
        if(supportRoom!=null && Boolean.TRUE.equals(supportReady.getNow(false))) {
            var support=supportRoom.tick(tick,online);
            supportFrame=support.effects();
            for(var player:online) {
                if(closed || !active.getAsBoolean() || boss.isRemoved()) break;
                if(support.blastTargets().contains(player.getUuid()) && player.getInstance()==room && current.test(player))
                    fixedBlast.accept(player);
            }
            if(closed || !active.getAsBoolean() || boss.isRemoved()) {
                close();
                return false;
            }
            online=online.stream().filter(p->!p.isDead() && p.getGameMode()!=GameMode.SPECTATOR).toList();
        }
        if(!relocating && boss.getPosition().distanceSquared(anchor.add(0,SeleneaBlink.HOVER,0))>.01) {
            relocate(anchor.add(0,SeleneaBlink.HOVER,0),false);
        }
        var event=presentation.tick(tick,anchor,online,online);
        if(event.ended()!=null) {
            motion=0;
            if(event.ended().area().shape()!=SeleneaAttackArea.Shape.NONE || event.blinkDestination()!=null) strikeUntil=tick+5;
        }
        if(event.started()!=null) {
            motion=switch(event.started().move()) {
                case RECOVERY,EXPOSURE,INTERLUDE -> 4;
                default -> 2;
            };
        }
        if(event.blinkDestination()!=null && !relocating) relocate(event.blinkDestination(),true);
        if(javaBody!=null) {
            var pose=tick<strikeUntil ? SeleneaBodyModel.Pose.ATTACK : motion==2 ? SeleneaBodyModel.Pose.CAST
                    : motion==4 ? SeleneaBodyModel.Pose.RECOVERY : SeleneaBodyModel.Pose.IDLE;
            javaBody.sync(boss,pose,incomingDamageFactor()==0,tick);
        }
        return true;
    }

    public boolean canReceiveAttackFrom(Player player) {
        return closed || (active.getAsBoolean() && player.getInstance()==room && current.test(player)
                && centralScope.inside(room.getUuid(),player.getPosition(),arenaFloor::fieldFloor));
    }

    public double incomingDamageFactor() {
        return combat.incomingDamageFactor()*Math.max(0,1-supportFrame.alive()*.25);
    }
    public double defenseFactor() { return supportFrame.traits().defenseFactor(); }
    public double outgoingFactor() { return supportFrame.traits().outgoingFactor(); }
    public int motion() { return motion; }

    public void close() {
        if(closed) return;
        closed=true;
        jumpFloor.close();
        if(javaBody!=null) javaBody.close(boss);
        if(supportRoom!=null) supportRoom.close();
        supportFrame=SeleneaNativeSupport.Frame.EMPTY;
        presentation.close(boss.getAliveTicks());
        if(!boss.isRemoved()) {
            if(boss.hasNoGravity()) boss.setNoGravity(originallyNoGravity);
            var scale=boss.getAttribute(net.minestom.server.entity.attribute.Attribute.SCALE);
            if (Double.compare(scale.getBaseValue(),SeleneaBodyModel.COMBAT_SCALE)==0) {
                scale.setBaseValue(originalScale);
                if (boss.getBoundingBox()==ownedBox) boss.setBoundingBox(originalBox);
            }
        }
    }

    private void relocate(Vec destination,boolean changeAnchor) {
        if(!room.isChunkLoaded(destination) || closed || !active.getAsBoolean() || boss.getInstance()!=room) return;
        relocating=true;
        Pos next=new Pos(destination.x(),destination.y(),destination.z(),boss.getPosition().yaw(),0);
        boss.setVelocity(Vec.ZERO);
        boss.teleport(next).whenComplete((ignore,failure)->{
            if(failure==null && changeAnchor && !closed && !boss.isRemoved() && boss.getInstance()==room
                    && boss.getPosition().distanceSquared(next)<=.01) anchor=destination.sub(0,SeleneaBlink.HOVER,0);
            relocating=false;
        });
    }
}
