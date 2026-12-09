package dev.astralrecord.server.feature.challenge.boss.selenea;

import java.util.List;
import java.util.function.Function;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;

/** Owns the current cast's pack and fallback displays and clears them on any interruption. */
public final class SeleneaWarningDelivery {
    private final Instance room;
    private final Function<Player,SeleneaWarningPackets.Capability> readiness;
    private SeleneaEncounter.Warning shown;
    private SeleneaWarningPackets packed;
    private SeleneaFallbackWarning fallback;
    private long last=Long.MIN_VALUE;
    private boolean closed;

    public SeleneaWarningDelivery(Instance room,Function<Player,SeleneaWarningPackets.Capability> readiness) {
        this.room=room;
        this.readiness=readiness;
    }

    public void sync(SeleneaEncounter.Step event,Vec body,List<Player> viewers,long tick) {
        if(closed || tick<=last) return;
        last=tick;
        if(shown!=null && (shown==event.ended() || tick>=shown.ends())) clearCurrent();
        var next=event.started();
        if(next!=null && next.start()==tick && next.ends()>tick && room.getUuid().equals(next.area().instance())) {
            clearCurrent();
            packed=new SeleneaWarningPackets(room,readiness,next,body);
            fallback=new SeleneaFallbackWarning(room,readiness,next);
            shown=next;
        }
        if(packed!=null) {
            packed.sync(viewers,tick);
            fallback.sync(viewers,tick);
        }
    }

    public void close() {
        closed=true;
        clearCurrent();
    }

    private void clearCurrent() {
        if(packed!=null) packed.close();
        packed=null;
        fallback=null;
        shown=null;
    }
}
