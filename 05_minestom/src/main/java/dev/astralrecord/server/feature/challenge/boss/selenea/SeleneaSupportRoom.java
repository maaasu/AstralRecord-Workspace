package dev.astralrecord.server.feature.challenge.boss.selenea;

import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;

/** An isolated support room: owned terrain, native actors, alerts and guarded transfer. */
public final class SeleneaSupportRoom {
    private final Instance arena;
    private final Vec center;
    private final SeleneaNativeSupport nativeActors;
    private final SeleneaSupportGates gates;
    private final SeleneaGatePlatforms platforms;
    private final SeleneaSupportHud hud;
    private final SeleneaSupportCountdown countdown=new SeleneaSupportCountdown();
    private final MessageCatalog messages;
    private final Function<Player,String> language;
    private final Predicate<Player> current;
    private final java.util.concurrent.ConcurrentLinkedQueue<Arrival> arrivals=new java.util.concurrent.ConcurrentLinkedQueue<>();
    private volatile boolean closed;
    private boolean haveFloor;
    private long nextPlatformAttempt;
    private long last=Long.MIN_VALUE;

    public SeleneaSupportRoom(Instance arena,Vec center,SeleneaNativeSupport nativeActors,
                       MessageCatalog messages,Function<Player,String> language,Predicate<Player> current) {
        this.arena=arena;this.center=center;this.nativeActors=nativeActors;this.messages=messages;
        this.language=language;this.current=current;
        this.gates=new SeleneaSupportGates(arena,center);
        this.platforms=new SeleneaGatePlatforms(arena);
        this.hud=new SeleneaSupportHud(arena,messages,language);
    }

    public Result tick(long tick,List<Player> roster) {
        if(closed || tick<=last) return Result.NONE;
        last=tick;
        for(Arrival arrived;(arrived=arrivals.poll())!=null;) {
            var member=arrived.player;
            var landing=arrived.ticket.destination();
            boolean valid=arrived.noError && eligible(member) && member.getPosition().distanceSquared(landing)<.01;
            gates.finish(arrived.ticket,valid);
            if(valid) member.playSound(Sound.sound(Key.key("minecraft:entity.enderman.teleport"),Sound.Source.HOSTILE,.8f,1.4f),
                    landing.x(),landing.y(),landing.z());
        }
        if(!haveFloor && tick>=nextPlatformAttempt) {
            nextPlatformAttempt=tick+100;
            var outer=java.util.Arrays.stream(SeleneaSupportWaves.Role.values()).map(role->role.anchor(center,63,3)).toList();
            haveFloor=platforms.acquire(outer);
        }
        if(!haveFloor) return Result.NONE;
        var present=roster.stream().filter(this::eligible).distinct().toList();
        var live=nativeActors.tick(tick);
        var state=nativeActors.waves();
        var active=state.living();
        var participants=present.stream().map(p->new SeleneaEncounter.Participant(p.getUuid(),arena.getUuid(),
                p.getPosition().asVec(),p.getEyeHeight(),p.isSneaking(),true)).toList();
        hud.sync(countdown.frame(state,tick,participants),active,present);
        gates.retain(present.stream().map(Player::getUuid).collect(Collectors.toSet()));
        for(var p:present) {
            if(!eligible(p)) continue;
            var action=gates.request(p.getUuid(),arena.getUuid(),p.getPosition().asVec(),live.waves()>0,active,tick);
            if(action.blockedWarning()) messages.sendSystem(p,language.apply(p),"P_7689");
            if(action.transfer()!=null) transfer(p,action.transfer());
        }
        var danger=participants.stream().filter(p->live.blasts().stream().anyMatch(blast->state.inBlast(blast,p.world(),p.feet())))
                .map(SeleneaEncounter.Participant::id).collect(Collectors.toUnmodifiableSet());
        return new Result(live,danger);
    }

    public void close() {
        if(closed) return;
        closed=true;
        hud.close();
        gates.close();
        arrivals.clear();
        nativeActors.close();
        platforms.close();
    }

    private boolean eligible(Player p) {
        return !closed && p.isOnline() && !p.isRemoved() && !p.isDead() && p.getInstance()==arena
                && p.getGameMode()!=GameMode.SPECTATOR && p.getGameMode()!=GameMode.CREATIVE && current.test(p);
    }

    private void transfer(Player p,SeleneaSupportGates.Ticket ticket) {
        Vec d=ticket.destination();
        if(!eligible(p) || !SeleneaSupportGates.safeLanding(arena,d)) { gates.finish(ticket,false); return; }
        Pos landing=new Pos(d.x(),d.y(),d.z(),p.getPosition().yaw(),p.getPosition().pitch());
        p.teleport(landing).whenComplete((ignored,failure)->{
            if(!closed) arrivals.add(new Arrival(p,ticket,failure==null));
        });
    }

    private record Arrival(Player player,SeleneaSupportGates.Ticket ticket,boolean noError) {}
    public record Result(SeleneaNativeSupport.Frame effects,Set<UUID> blastTargets) {
        public static final Result NONE=new Result(SeleneaNativeSupport.Frame.EMPTY,Set.of());
    }
}
