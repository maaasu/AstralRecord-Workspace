package dev.astralrecord.server.feature.challenge.boss.selenea;

import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.List;
import java.util.function.Function;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;

/** One isolated room owns combat, warning assets, and the localized warning bar together. */
public final class SeleneaRoomPresentation {
    private final SeleneaRoomCombat combat;
    private final SeleneaWarningDelivery visuals;
    private final SeleneaWarningHud hud;
    private boolean closed;

    public SeleneaRoomPresentation(Instance room,SeleneaRoomCombat combat,MessageCatalog dictionary,
                            Function<Player,String> language,Function<Player,SeleneaWarningPackets.Capability> ready) {
        this.combat=combat;
        this.visuals=new SeleneaWarningDelivery(room,ready);
        this.hud=new SeleneaWarningHud(room,dictionary,language);
    }

    public SeleneaEncounter.Step tick(long tick,Vec bodyFloor,List<Player> enrolled,List<Player> allowedViewers) {
        if(closed) return SeleneaEncounter.Step.EMPTY;
        var step=combat.tick(tick,bodyFloor,enrolled);
        if(combat.closed()) {
            close(tick);
            return step;
        }
        var seal=combat.sealProgress();
        var progress=seal==null ? SeleneaWarningHud.SealProgress.EMPTY
                : new SeleneaWarningHud.SealProgress(seal.completed(),seal.required(),seal.percent());
        visuals.sync(step,bodyFloor,allowedViewers,tick);
        hud.sync(step,combat.phase(),progress,allowedViewers,tick);
        return step;
    }

    public void close(long tick) {
        if(closed) return;
        closed=true;
        combat.close(tick);
        visuals.close();
        hud.close();
    }
}
