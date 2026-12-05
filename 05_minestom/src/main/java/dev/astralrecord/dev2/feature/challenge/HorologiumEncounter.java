package dev.astralrecord.dev2.feature.challenge;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.challenge.ChallengeRuns.Run;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.combat.CombatLog;
import dev.astralrecord.dev2.feature.combat.NormalAttack;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.history.PlayerActivityEvents;
import dev.astralrecord.dev2.feature.skill.effect.SkillConditions;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.command.CommandSender;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.event.entity.EntityDamageEvent;
import net.minestom.server.event.entity.EntityDeathEvent;
import net.minestom.server.event.instance.RemoveEntityFromInstanceEvent;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

import static dev.astralrecord.dev2.feature.challenge.HorologiumTimeline.seconds;

/** 一個体の専用戦闘。報酬・勝利の確定は ChallengeRuns が担当する。 */
public final class HorologiumEncounter {
    private static final System.Logger LOG = System.getLogger(HorologiumEncounter.class.getName());
    private final Run run;
    private final CombatMob boss;
    private final Pos center;
    private final boolean gears;
    private final Predicate<Player> current;
    private final Function<Player, CombatDefense> defense;
    private final Runnable abort;
    private final Offense offense;
    private final HorologiumPresentation effects;
    private final Task timer;
    private long actions;
    private long nextAt;
    private int phase = 1;
    private boolean introduced;
    private volatile boolean closed;
    private volatile HorologiumTimeline.Recovery recovery;
    private Wave wave;

    @FunctionalInterface
    public interface Text {
        String format(CommandSender viewer, String key, Object... args);

        default Component component(Player viewer, String key, Object... args) {
            String value = format(viewer, "horologium_" + key, args);
            return LegacyComponentSerializer.legacyAmpersand().deserialize(value.replace('§', '&'));
        }
    }

    enum Stage { LOCK, HAND, REPLAY, ECHO }

    static final class Wave {
        final UUID target;
        final String name;
        final HorologiumGearMarks gear;
        final HorologiumTimeline time;
        final HorologiumTimeline.Hand aim;
        final HorologiumTimeline.Hand impact;
        final boolean rotates;
        final Set<UUID> eligible = new HashSet<>();
        final Set<UUID> hit = new HashSet<>();
        final Set<UUID> notified = new HashSet<>();
        final Map<UUID, Pos> marks = new HashMap<>();
        Stage stage = Stage.LOCK;
        boolean targetOnGear;

        Wave(Player target, Pos center, boolean gears, long tick, int phase) {
            this.target = target.getUuid();
            name = target.getUsername();
            Pos position = target.getPosition();
            gear = gears ? HorologiumGearMarks.nearest(position, center) : null;
            time = HorologiumTimeline.begin(tick, phase, gear == null ? 0 : gear.distance(position, center));
            aim = HorologiumTimeline.Hand.aim(position, center);
            impact = aim.impact(phase);
            rotates = phase >= 2;
        }
    }

    public HorologiumEncounter(Run run, CombatMob boss, JsonObject master, Pos home, Predicate<Player> current,
                               Function<Player, CombatDefense> defense, Text text, Runnable abort) {
        this.run = run;
        this.boss = boss;
        this.current = current;
        this.defense = defense;
        this.abort = abort;
        offense = Offense.from(boss.skillStats(), master, boss.mobLevel());
        gears = "horologium_clockwork_field".equals(run.definition().fieldWorld());
        center = gears ? new Pos(.5, 64, .5) : home;
        effects = new HorologiumPresentation(run.instance(), center, text);
        boss.setScripted(true);
        timer = boss.scheduler().buildTask(this::tick).delay(TaskSchedule.tick(1)).repeat(TaskSchedule.tick(5)).schedule();
        boss.eventNode().addListener(EntityDeathEvent.class, event -> close());
        boss.eventNode().addListener(RemoveEntityFromInstanceEvent.class, event -> close());
    }

    public void incoming(EntityDamageEvent event) {
        try {
            if (closed || run.state() != ChallengeRuns.State.RUNNING
                    || !(event.getDamage().getAttacker() instanceof Player player)
                    || !run.members().contains(player) || !participates(player)) {
                event.setCancelled(true);
                return;
            }
            var window = recovery;
            if (window != null) event.getDamage().setAmount((float) (event.getDamage().getAmount()
                    * window.multiplierAt(boss.getAliveTicks())));
        } catch (RuntimeException failure) {
            event.setCancelled(true);
            fail(failure);
        }
    }

    record Offense(double power, double accuracy) {
        static Offense from(Map<String, Double> parsed, JsonObject master, int level) {
            // MobMaster が通常攻撃間隔を補完した個体では skillStats が空。選択済みレベルの定義を使う。
            JsonObject profile = master;
            if (master.get("levels") instanceof com.google.gson.JsonArray levels) {
                for (var entry : levels) {
                    if (entry instanceof JsonObject row && row.has("level") && row.get("level").getAsInt() == level) {
                        profile = row;
                        break;
                    }
                }
            }
            var stats = new HashMap<>(parsed);
            var source = profile.has("baseStats") ? profile : master;
            if (stats.isEmpty() && source.get("baseStats") instanceof com.google.gson.JsonArray rows) {
                for (var entry : rows) {
                    var row = entry.getAsJsonObject();
                    if (row.has("status") && row.has("value"))
                        stats.put(row.get("status").getAsString().toUpperCase(java.util.Locale.ROOT), row.get("value").getAsDouble());
                }
            }
            String style = style(profile, style(master, "MELEE"));
            double normal = stats.getOrDefault("ATTACK", 0d) + stats.getOrDefault(style + "_ATTACK", 0d);
            return new Offense(stats.getOrDefault("MAGIC_ATTACK", normal), stats.getOrDefault("ACCURACY", 95d));
        }

        private static String style(JsonObject row, String fallback) {
            if (row.get("ai") instanceof JsonObject ai && ai.get("combat") instanceof JsonObject combat && combat.has("style"))
                return combat.get("style").getAsString().toUpperCase(java.util.Locale.ROOT);
            return fallback;
        }
    }

    private boolean participates(Player player) {
        return current.test(player) && !player.isDead() && player.getInstance() == run.instance()
                && player.getGameMode() != GameMode.CREATIVE && player.getGameMode() != GameMode.SPECTATOR
                && HorologiumTimeline.inside(player.getPosition(), center);
    }

    private void tick() {
        try {
            if (!running()) { close(); return; }
            long tick = boss.getAliveTicks();
            List<Player> active = run.members().stream().filter(this::participates).toList();
            boss.setScripted(!active.isEmpty());
            if (active.isEmpty()) {
                wave = null;
                effects.clear();
                nextAt = Math.max(nextAt, tick + 40);
                return;
            }
            if (!introduced) {
                announce(active, "intro");
                if (!gears) announce(active, "no_gears");
                introduced = true;
                nextAt = tick + 80;
            }
            if (wave != null) advance(active, tick);
            else {
                effects.recovery(active, recovery, tick);
                if (tick >= nextAt && !SkillConditions.movementBlocked(boss)) begin(active, tick);
            }
            effects.warn(active);
        } catch (RuntimeException failure) {
            fail(failure);
        }
    }

    private void begin(List<Player> active, long tick) {
        int next = HorologiumTimeline.nextPhase(phase, boss.currentHealth(), boss.maximumHealth());
        if (next > phase) {
            phase = next;
            if (phase == 2) announce(active, "rotate_phase");
            else announce(active, "rewind_phase", phase);
        }
        var target = active.get((int) Math.floorMod(actions++, (long) active.size()));
        var w = new Wave(target, center, gears, tick, phase);
        wave = w;
        for (Player player : active) w.eligible.add(player.getUuid());
        long lock = seconds(w.time.lock() - tick), strike = seconds(w.time.strike() - tick);
        if (w.rotates) announce(active, "rotate_target", w.name, w.aim.bearing(), w.impact.bearing(), lock, strike);
        else announce(active, "target", w.name, w.aim.bearing(), lock, strike);
        if (w.time.replay() >= 0) announce(active, "rewind_warning", w.aim.bearing(),
                seconds(w.time.replay() - tick), seconds(w.time.echo() - tick));
        if (w.gear != null) {
            for (Player p : active) effects.gearTarget(p, w);
            effects.showGear(w.gear);
        }
        effects.wave(active, w, tick, true);
        effects.sound(active, SoundEvent.BLOCK_NOTE_BLOCK_BELL, 1.6f, .8f);
    }

    private void advance(List<Player> active, long tick) {
        var w = wave;
        var present = new HashSet<UUID>();
        for (Player p : active) {
            present.add(p.getUuid());
            if (!w.eligible.contains(p.getUuid()) && w.notified.add(p.getUuid())) send(p, "wave_protection");
        }
        w.eligible.retainAll(present);
        w.marks.keySet().retainAll(w.eligible);
        Stage before = w.stage;
        switch (w.stage) {
            case LOCK -> {
                if (tick >= w.time.lock()) {
                    w.stage = Stage.HAND;
                    for (Player p : active) {
                        if (!w.eligible.contains(p.getUuid())) continue;
                        w.marks.put(p.getUuid(), p.getPosition());
                        if (w.gear != null && p.getUuid().equals(w.target)) {
                            w.targetOnGear = w.gear.containsPaintedFloor(p.getPosition(), center);
                            send(p, w.targetOnGear ? "gear_marked" : "gear_missed");
                        }
                    }
                    effects.hideGear();
                    long remaining = seconds(w.time.strike() - tick);
                    if (w.rotates) announce(active, "rotate_locked", w.impact.bearing(), remaining);
                    else announce(active, "locked", remaining);
                    effects.sound(active, SoundEvent.BLOCK_PISTON_EXTEND, 1.2f, .65f);
                }
            }
            case HAND, REPLAY -> {
                boolean replay = w.stage == Stage.REPLAY;
                if (tick >= (replay ? w.time.replay() : w.time.strike())) {
                    var hand = replay ? w.aim : w.impact;
                    for (Player p : active) {
                        if (w.eligible.contains(p.getUuid()) && hand.hits(p.getPosition(), center) && w.hit.add(p.getUuid()))
                            hit(p, replay ? .30 : .50);
                        if (!running()) return;
                    }
                    w.stage = !replay && w.time.replay() >= 0 ? Stage.REPLAY : Stage.ECHO;
                    if (w.stage == Stage.REPLAY) announce(active, "replay_warning", w.aim.bearing(), seconds(w.time.replay() - tick));
                    else announce(active, replay ? "replayed" : "struck", seconds(w.time.echo() - tick));
                    if (replay) effects.sound(active, SoundEvent.BLOCK_PISTON_CONTRACT, 1.2f, .55f);
                    else effects.sound(active, SoundEvent.BLOCK_ANVIL_LAND, 1f, 1.3f);
                }
            }
            case ECHO -> {
                if (tick >= w.time.echo()) {
                    for (Player p : active) {
                        Pos mark = w.marks.get(p.getUuid());
                        if (mark != null && HorologiumTimeline.echoHits(p.getPosition(), mark)) hit(p, w.time.echoRatio());
                        if (!running()) return;
                    }
                    Pos mark = w.marks.get(w.target);
                    boolean success = mark != null && w.targetOnGear && active.stream().anyMatch(p ->
                            p.getUuid().equals(w.target) && participates(p) && HorologiumTimeline.horizontalSquared(p.getPosition(), mark) > 3.5 * 3.5);
                    effects.sound(active, SoundEvent.BLOCK_AMETHYST_BLOCK_CHIME, 1.2f, 1.2f);
                    wave = null;
                    recovery = HorologiumTimeline.Recovery.after(tick, success);
                    nextAt = recovery.end();
                    effects.recovery(active.stream().filter(this::participates).toList(), recovery, tick);
                    announce(active, success ? "gear_success" : "recovery");
                    return;
                }
            }
        }
        effects.wave(active, w, tick, before != w.stage || (tick - w.time.start()) % 10 == 0);
    }

    private void hit(Player player, double ratio) {
        var kind = NormalAttack.Kind.MAGIC;
        var armor = defense.apply(player);
        double power = offense.power() * ratio;
        double amount = power * armor.damageMultiplier(power, kind, 0, 0);
        if (amount <= 0 || !Double.isFinite(amount)) return;
        double effective = armor.effective(kind, 0, 0);
        var log = CombatLog.attack(kind, List.of("NONE"), power, effective, effective,
                offense.accuracy() + 1000, armor.evasion());
        var damage = Damage.fromEntity(boss, (float) Math.min(Float.MAX_VALUE, amount));
        damage.setTag(CombatLog.ATTACK, log);
        double before = player.getHealth();
        boolean hit = player.damage(damage);
        double after = player.getHealth(), lost = Math.max(0, before - Math.max(0, after));
        if (hit && lost > 0) PlayerActivityEvents.mobHit(player, boss.mobId(), boss.historyName(), lost, player.isDead());
        double absorbed = damage.getTag(CombatLog.ABSORBED);
        if (hit || absorbed > 0) log.hit(player, false, lost, absorbed, false, before, after, CombatLog.maximum(player));
    }

    private void announce(List<Player> active, String key, Object... args) {
        for (Player player : active) send(player, key, args);
    }

    private void send(Player player, String key, Object... args) {
        effects.message(player, key, args);
    }

    private boolean running() {
        return !closed && run.state() == ChallengeRuns.State.RUNNING && !boss.isDead() && !boss.isRemoved()
                && boss.getInstance() == run.instance();
    }

    private void fail(RuntimeException failure) {
        LOG.log(System.Logger.Level.ERROR, "ホロロギウムの戦闘を中断します " + run.id(), failure);
        try { close(); } finally { abort.run(); }
    }

    private void close() {
        if (closed) return;
        closed = true;
        timer.cancel();
        wave = null;
        recovery = null;
        boss.setScripted(false);
        effects.clear();
    }
}
