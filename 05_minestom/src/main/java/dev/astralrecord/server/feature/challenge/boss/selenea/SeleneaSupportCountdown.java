package dev.astralrecord.server.feature.challenge.boss.selenea;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Uses the same immutable blast centers for individual warnings and the eventual outcome. */
public final class SeleneaSupportCountdown {
    private final Set<Long> announced=new HashSet<>();
    private int wave;

    public Frame frame(SeleneaSupportWaves state,long tick,List<SeleneaEncounter.Participant> roster) {
        if(state.completed()!=wave) { wave=state.completed(); announced.clear(); }
        if(state.living().isEmpty() || tick>=state.deadline()) return Frame.NONE;
        long remaining=state.deadline()-tick;
        long seconds=(remaining+19)/20;
        boolean cue=(seconds==30 || seconds==10 || seconds>=1 && seconds<=5) && announced.add(seconds);
        List<UUID> danger=List.of();
        if(cue && seconds<=10) {
            var centers=state.activeBlasts();
            danger=roster.stream().filter(p->p.alive() && centers.stream()
                    .anyMatch(blast->state.inBlast(blast,p.world(),p.feet())))
                    .map(SeleneaEncounter.Participant::id).distinct().toList();
        }
        return new Frame(state.living().size(),seconds,(float)Math.clamp(remaining/3600.0,0,1),cue,danger);
    }

    public record Frame(int alive,long seconds,float progress,boolean cue,List<UUID> danger) {
        public static final Frame NONE=new Frame(0,0,0,false,List.of());
    }
}
