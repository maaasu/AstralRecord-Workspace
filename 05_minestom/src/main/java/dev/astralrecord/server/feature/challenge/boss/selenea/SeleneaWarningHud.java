package dev.astralrecord.server.feature.challenge.boss.selenea;

import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;

/** The existing Paper text and cues, scoped to current viewers of one cast. */
public final class SeleneaWarningHud {
    private final Instance room;
    private final MessageCatalog messages;
    private final Function<Player,String> language;
    private final Map<Player,BossBar> bars=new HashMap<>();
    private SeleneaEncounter.Warning shown;
    private boolean closed;
    private long last=Long.MIN_VALUE;

    public SeleneaWarningHud(Instance room,MessageCatalog messages,Function<Player,String> language) {
        this.room=room; this.messages=messages; this.language=language;
    }

    public void sync(SeleneaEncounter.Step step,int phase,SealProgress seals,List<Player> allowed,long tick) {
        if(closed || tick<=last) return;
        last=tick;
        if(shown!=null && (shown==step.ended() || tick>=shown.ends())) clear();
        var next=step.started();
        if(next!=null && next.start()==tick && next.ends()>tick && room.getUuid().equals(next.area().instance())) {
            clear();
            shown=next;
        }
        if(shown==null) return;
        var enabled=new HashSet<Player>();
        for(var p:allowed) if(p.isOnline() && p.getInstance()==room) enabled.add(p);
        bars.entrySet().removeIf(entry->{
            if(enabled.contains(entry.getKey())) return false;
            if(entry.getKey().isOnline()) entry.getKey().hideBossBar(entry.getValue());
            return true;
        });
        for(var p:enabled) {
            Component name=title(messages,language.apply(p),shown,phase,seals);
            float progress=progress(shown,tick);
            var current=bars.get(p);
            if(current==null) {
                var bar=BossBar.bossBar(name,progress,color(shown.move()),BossBar.Overlay.NOTCHED_10);
                if(shown.move()==SeleneaCadence.Move.ULTIMATE || shown.move()==SeleneaCadence.Move.ECLIPSE)
                    bar.addFlag(BossBar.Flag.DARKEN_SCREEN);
                bars.put(p,bar);
                p.showBossBar(bar);
                if(tick==shown.start()) {
                    var origin=shown.area().center();
                    for(Sound cue:cues(shown)) p.playSound(cue,origin.x(),origin.y(),origin.z());
                }
            } else current.name(name).progress(progress);
        }
    }

    public void close() { closed=true; clear(); }

    private void clear() {
        for(var entry:bars.entrySet()) if(entry.getKey().isOnline()) entry.getKey().hideBossBar(entry.getValue());
        bars.clear();
        shown=null;
    }

    public static float progress(SeleneaEncounter.Warning w,long tick) {
        return (float)Math.clamp((w.ends()-tick)/(double)Math.max(1,w.ends()-w.start()),0,1);
    }

    public static Component title(MessageCatalog dict,String lang,SeleneaEncounter.Warning w,int phase,SealProgress seals) {
        return switch(w.move()) {
            case INTRO -> dict.component(lang,"P_7650");
            case FORK -> dict.component(lang,"P_7651");
            case ECHO -> dict.component(lang,"P_7661");
            case MARKS -> dict.component(lang,"P_7652");
            case REPRINT -> dict.component(lang,"P_7740");
            case BLINK -> dict.component(lang,"P_7735");
            case INNER -> dict.component(lang,"P_7653");
            case OUTER -> dict.component(lang,"P_7654");
            case PASSAGE -> dict.component(lang,"P_7655");
            case TURN_PAGE -> dict.component(lang,"P_7662");
            case SEALS -> dict.component(lang,"P_7656",Component.text(seals.complete),Component.text(seals.required),Component.text(seals.percent));
            case EXPOSURE -> dict.component(lang,"P_7657",Component.text((w.ends()-w.start())/20));
            case ECLIPSE -> dict.component(lang,"P_7658");
            case RECOVERY -> dict.component(lang,"P_7663");
            case RETURN -> dict.component(lang,"P_7664");
            case INTERLUDE -> dict.component(lang,phase>=3?"P_7738":"P_7736");
            case ULTIMATE -> w.wave()==null ? dict.component(lang,"P_7690")
                    : dict.component(lang,"P_7731",Component.text(w.wave().index()+1),
                        Component.text(w.wave().targetPhase()>=3?6:4),dict.component(lang,switch(w.area().shape()) {
                            case INNER -> "P_7733";
                            case OUTER -> "P_7734";
                            default -> "P_7732";
                        }));
        };
    }

    public static BossBar.Color color(SeleneaCadence.Move move) {
        return switch(move) {
            case ULTIMATE,ECLIPSE -> BossBar.Color.RED;
            case EXPOSURE,RECOVERY,INTERLUDE -> BossBar.Color.GREEN;
            case SEALS -> BossBar.Color.BLUE;
            case INTRO,BLINK -> BossBar.Color.WHITE;
            case RETURN -> BossBar.Color.YELLOW;
            default -> BossBar.Color.PURPLE;
        };
    }

    public static List<Sound> cues(SeleneaEncounter.Warning w) {
        return switch(w.move()) {
            case INTRO -> List.of(cue("item.book.page_turn",1,.8f),cue("block.enchantment_table.use",.8f,.8f));
            case INTERLUDE -> List.of(cue("item.book.page_turn",1,1),cue("block.enchantment_table.use",.8f,1.2f));
            case FORK -> List.of(cue("entity.evoker.prepare_attack",.8f,1.2f));
            case ECHO -> List.of(cue("entity.evoker.prepare_attack",.8f,1.5f));
            case MARKS -> List.of(cue("block.respawn_anchor.charge",.8f,.8f));
            case REPRINT -> List.of(cue("block.respawn_anchor.charge",.8f,1.1f));
            case BLINK -> List.of(cue("entity.illusioner.prepare_mirror",.8f,1.4f));
            case INNER -> List.of(cue("block.bell.use",1,.6f));
            case OUTER -> List.of(cue("block.bell.use",1,1.4f));
            case PASSAGE -> List.of(cue("block.beacon.activate",.8f,.8f));
            case TURN_PAGE -> List.of(cue("block.beacon.activate",.8f,1.1f));
            case ECLIPSE -> List.of(cue("block.bell.resonate",1,.5f));
            case SEALS -> List.of(cue("block.conduit.activate",.9f,1));
            case EXPOSURE -> List.of(cue("block.beacon.deactivate",.9f,1.4f),cue("block.glass.break",.6f,.8f));
            case ULTIMATE -> List.of(w.wave()==null || w.wave().index()==0 ? cue("block.end_portal.spawn",.5f,.7f)
                    : switch(w.area().shape()) {
                        case INNER -> cue("block.bell.use",1,.6f);
                        case OUTER -> cue("block.bell.use",1,1.4f);
                        default -> cue("block.beacon.activate",1,1);
                    });
            case RETURN -> List.of(cue("block.note_block.bass",.9f,.6f));
            case RECOVERY -> List.of();
        };
    }

    private static Sound cue(String id,float volume,float pitch) {
        return Sound.sound(Key.key("minecraft",id),Sound.Source.HOSTILE,volume,pitch);
    }

    public record SealProgress(int complete,int required,int percent) {
        public static final SealProgress EMPTY=new SealProgress(0,0,0);
    }
}
