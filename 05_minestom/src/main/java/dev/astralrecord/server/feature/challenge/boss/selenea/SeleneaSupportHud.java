package dev.astralrecord.server.feature.challenge.boss.selenea;

import dev.astralrecord.server.shared.hud.TitleYield;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;

/** Localized, range-scoped support alerts; the explosion decision stays with the encounter. */
public final class SeleneaSupportHud {
    private static final Title.Times DANGER=Title.Times.times(Duration.ZERO,Duration.ofMillis(1100),Duration.ofMillis(200));
    private final Instance room;
    private final MessageCatalog messages;
    private final Function<Player,String> language;
    private final Map<Player,BossBar> bars=new HashMap<>();
    private boolean closed;

    public SeleneaSupportHud(Instance room,MessageCatalog messages,Function<Player,String> language) {
        this.room=room;this.messages=messages;this.language=language;
    }

    public void sync(SeleneaSupportCountdown.Frame frame,Set<SeleneaSupportWaves.Role> living,List<Player> viewers) {
        if(closed) return;
        var current=new HashSet<Player>();
        if(frame.alive()>0) {
            for(var p:viewers) if(p.isOnline() && !p.isDead() && p.getInstance()==room) current.add(p);
        }
        bars.entrySet().removeIf(entry->{
            if(current.contains(entry.getKey())) return false;
            if(entry.getKey().isOnline()) entry.getKey().hideBossBar(entry.getValue());
            return true;
        });
        var color=frame.seconds()<=10?BossBar.Color.RED:BossBar.Color.PURPLE;
        for(Player player:current) {
            String lang=language.apply(player);
            Component name=title(messages,lang,frame,living);
            var bar=bars.get(player);
            if(bar==null) {
                var created=BossBar.bossBar(name,frame.progress(),color,BossBar.Overlay.NOTCHED_6);
                bars.put(player,created);
                player.showBossBar(created);
            } else bar.name(name).progress(frame.progress()).color(color);
            if(!frame.cue()) continue;
            messages.sendSystem(player,lang,"P_7683",Component.text(frame.seconds()));
            if(frame.seconds()==30 || frame.seconds()==10) player.playSound(sound("block.bell.use",1,.6f));
            else player.playSound(sound("block.note_block.pling",.8f,1+(5-frame.seconds())*.2f));
            if(frame.danger().contains(player.getUuid())) {
                TitleYield.before(player,DANGER);
                player.showTitle(Title.title(messages.component(lang,"P_7751"),
                        messages.component(lang,"P_7752",Component.text(frame.seconds())),DANGER));
                player.playSound(sound("block.note_block.bass",1,.5f));
            }
        }
    }

    public void close() {
        if(closed) return;
        closed=true;
        for(var row:bars.entrySet()) if(row.getKey().isOnline()) row.getKey().hideBossBar(row.getValue());
        bars.clear();
    }

    public static Component title(MessageCatalog messages,String lang,SeleneaSupportCountdown.Frame frame,Set<SeleneaSupportWaves.Role> living) {
        var marks=Component.text();
        int column=0;
        for(var role:SeleneaSupportWaves.Role.values()) {
            if(column++>0) marks.append(Component.space());
            marks.append(messages.component(lang,"P_"+((living.contains(role)?7743:7747)+role.ordinal())));
        }
        return messages.component(lang,"P_7682",Component.text(frame.alive()),Component.text(frame.seconds()),marks.build());
    }

    private static Sound sound(String id,float volume,float pitch) {
        return Sound.sound(Key.key("minecraft",id),Sound.Source.HOSTILE,volume,pitch);
    }
}
