package dev.astralrecord.server.feature.challenge.boss.selenea;

import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.skill.effect.SeleneaMagicDamage;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;

/** Isolated native combat adapter. Registration and presentation belong to the challenge layer. */
public final class SeleneaRoomCombat {
    private final CombatMob mob;
    private final Instance arena;
    private final Predicate<Player> current;
    private final Function<Player,Map<String,Double>> defense;
    private final SeleneaEncounter encounter;
    private boolean closed;
    private final Vec center;
    private final boolean field;
    private SeleneaPressure pressure;
    private int partySize;
    private SeleneaPressure.Frame pressureFrame=SeleneaPressure.Frame.EMPTY;

    public SeleneaRoomCombat(CombatMob mob, Instance arena, Vec center, boolean field,
                       Predicate<Player> current, Function<Player,Map<String,Double>> defense) {
        if (!SeleneaMagicDamage.MOB_ID.equals(mob.mobId()) || mob.getInstance() != arena) {
            throw new IllegalArgumentException("Wrong boss or arena");
        }
        this.mob = mob;
        this.arena = arena;
        this.current = current;
        this.center = center;
        this.field = field;
        this.defense = defense;
        this.encounter = new SeleneaEncounter(arena,center,field,mob.getBoundingBox());
    }

    public void enablePressure(long tick,int partySize) {
        if(closed || pressure!=null || partySize<1) throw new IllegalStateException("Pressure lifecycle");
        this.pressure=new SeleneaPressure(arena,center,field,tick);
        this.partySize=partySize;
    }

    public SeleneaPressure.Frame pressureFrame() { return pressureFrame; }
    public int phase() { return encounter.phase(); }
    public SeleneaSeals.Progress sealProgress() { return encounter.sealProgress(); }
    public boolean closed() { return closed; }

    public SeleneaEncounter.Step tick(long tick, Vec bodyFloor, List<Player> enrolled) {
        if (closed) return SeleneaEncounter.Step.EMPTY;
        if (mob.isDead() || mob.isRemoved() || mob.getInstance() != arena) return close(tick);
        var members = new LinkedHashMap<UUID,Player>();
        for (Player player : enrolled) {
            if (eligible(player)) members.putIfAbsent(player.getUuid(),player);
        }
        var snapshot = members.values().stream().map(p -> new SeleneaEncounter.Participant(p.getUuid(),
                arena.getUuid(),p.getPosition().asVec(),p.getEyeHeight(),p.isSneaking(),true)).toList();
        var step = encounter.tick(tick,mob.currentHealth(),mob.maximumHealth(),bodyFloor,snapshot);
        apply(step.hits(),members);
        if (pressure != null && !closed && !mob.isDead() && !mob.isRemoved() && mob.getInstance()==arena) {
            var hitbox=new java.util.ArrayList<SeleneaPressure.Hittable>();
            for (var info : snapshot) {
                var p=members.get(info.id());
                if(!eligible(p)) continue;
                var box=p.getBoundingBox();
                hitbox.add(new SeleneaPressure.Hittable(info,info.feet().add(box.relativeStart()),info.feet().add(box.relativeEnd())));
            }
            UUID focused=mob.getTarget() == null ? null : mob.getTarget().getUuid();
            pressureFrame=pressure.tick(tick,encounter.pressurePaused(),mob.getPosition().asVec(),partySize,focused,hitbox);
            apply(pressureFrame.hits(),members);
        }
        // The caller may render the warning and commit a revalidated teleport; no queued teleport here.
        return step;
    }

    private void apply(List<SeleneaImpact.Hit> hits,Map<UUID,Player> members) {
        for (var hit : hits) {
            if (closed || mob.isDead() || mob.isRemoved() || mob.getInstance() != arena) break;
            Player player = members.get(hit.player());
            if (player == null || !eligible(player)) continue;
            SeleneaMagicDamage.hit(mob,player,arena,defense.apply(player),hit.ratio());
        }
    }

    public double incomingDamageFactor() {
        return closed ? 1 : encounter.incomingDamageFactor(mob.currentHealth(),mob.maximumHealth());
    }

    public SeleneaEncounter.Step close(long tick) {
        if (closed) return SeleneaEncounter.Step.EMPTY;
        closed = true;
        pressure=null;
        pressureFrame=SeleneaPressure.Frame.EMPTY;
        return encounter.clear(tick);
    }

    private boolean eligible(Player p) {
        return p.getInstance() == arena && p.isOnline() && !p.isRemoved() && !p.isDead()
                && p.getGameMode() != GameMode.SPECTATOR && p.getGameMode() != GameMode.CREATIVE && current.test(p);
    }
}
