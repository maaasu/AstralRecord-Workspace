package dev.astralrecord.server.feature.challenge.boss.morgras;

import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.skill.effect.MorgrasSlamDamage;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;

/** Experimental first Morgras move. Never guesses room contents or grants damage outside the owning run. */
public final class MorgrasSlamFight {
    public static final String BOSS_ID = "morgras";
    private final CombatMob boss;
    private final Instance world;
    private final MorgrasSlamBinding binding;
    private MorgrasSlamBinding rootLane;
    private MorgrasSlamBinding briarRing;
    private MorgrasSlamBinding spore;
    private MorgrasSlamBinding mossQuake;
    private int nextMove;
    private static final MorgrasSlamTrack.Move[] MOVES = MorgrasSlamTrack.Move.values();
    private final BooleanSupplier active;
    private final Supplier<List<Player>> members;
    private final Predicate<Player> current;
    private final Predicate<Point> room;
    private final Function<Player, Map<String, Double>> defense;
    private final MorgrasSlamTrack.Scope scope;
    private final MorgrasSlamTrack track;
    private MorgrasSlamPackArt art;

    public MorgrasSlamFight(CombatMob boss, Instance world, UUID run, MorgrasSlamBinding binding,
            BooleanSupplier active, Supplier<List<Player>> members, Predicate<Player> current,
            Predicate<Point> room, Function<Player, Map<String, Double>> defense) {
        if (!boss.inChallenge() || !BOSS_ID.equals(boss.mobId())) throw new IllegalArgumentException("boss");
        this.boss = boss;
        this.world = world;
        this.binding = binding;
        this.active = active;
        this.members = members;
        this.current = current;
        this.room = room;
        this.defense = defense;
        this.scope = new MorgrasSlamTrack.Scope(run, world.getUuid(), boss.getEntityId());
        this.track = new MorgrasSlamTrack(scope, binding.cooldownTicks());
    }

    public void enablePackArt(Predicate<Player> javaReady) { art = new MorgrasSlamPackArt(world, javaReady); }

    public void enableRootLane(MorgrasSlamBinding lane) { this.rootLane = lane; }
    public void enableSpore(MorgrasSlamBinding binding) { this.spore = binding; }

    public void enableRings(MorgrasSlamBinding briar, MorgrasSlamBinding quake) {
        briarRing = briar;
        mossQuake = quake;
    }

    public boolean tryBegin(Player target, long now) {
        if (!canContinue() || !eligible(target)) return false;
        for (int i = 0; i < MOVES.length; i++) {
            int index = (nextMove + i) % MOVES.length;
            if (!tryMove(target, now, MOVES[index])) continue;
            nextMove = (index + 1) % MOVES.length;
            return true;
        }
        return false;
    }

    private boolean tryMove(Player target, long now, MorgrasSlamTrack.Move move) {
        var parameters = switch (move) {
            case SLAM -> binding;
            case ROOT_LANE -> rootLane;
            case SPORE_POOL -> spore;
            case BRIAR_RING -> briarRing;
            case MOSS_QUAKE -> mossQuake;
        };
        if (parameters == null || !track.wantsCandidate(scope, now, move)) return false;
        var from = boss.getPosition();
        var to = target.getPosition();
        if (from.distanceSquared(to) > parameters.activationRange() * parameters.activationRange()) return false;
        if (move != MorgrasSlamTrack.Move.MOSS_QUAKE && !MorgrasSlamDamage.clearLine(world, from, target)) return false;

        MorgrasAttackArea attack;
        boolean prechecked = move == MorgrasSlamTrack.Move.BRIAR_RING || move == MorgrasSlamTrack.Move.MOSS_QUAKE;
        if (move == MorgrasSlamTrack.Move.SLAM) attack = MorgrasSlamGeometry.targeted(from, to, from.direction());
        else if (move == MorgrasSlamTrack.Move.ROOT_LANE) attack = MorgrasRootLaneGeometry.targeted(from, to,
                facing -> MorgrasSlamDamage.laneClearDistance(world, from, facing, MorgrasRootLaneGeometry.LENGTH));
        else if (move == MorgrasSlamTrack.Move.SPORE_POOL) attack = MorgrasSporeGeometry.place(from,
                MorgrasSlamDamage.groundBelow(world, to), from.direction().withY(0));
        else {
            var ring = move == MorgrasSlamTrack.Move.BRIAR_RING ? MorgrasRingGeometry.Kind.BRIAR : MorgrasRingGeometry.Kind.QUAKE;
            boolean[] checked = {false};
            attack = MorgrasRingGeometry.largestEscapable(ring, from.asVec(), from.direction().withY(0), to,
                    boss.healthRatio(), 1, shape -> {
                        checked[0] = true;
                        return safeRetreat(shape);
                    });
            if (attack == null && checked[0]) track.deferUnsafe(scope, now, move);
        }
        if (attack == null || !track.begin(scope, now, move, parameters.cooldownTicks(), attack,
                candidate -> prechecked || safeRetreat(candidate))) return false;
        float yaw = (float)Math.toDegrees(Math.atan2(-attack.direction().x(), attack.direction().z()));
        if (!(attack instanceof MorgrasSporeGeometry)) boss.setView(yaw, 0, yaw);
        withArt(a -> {
            a.begin(attack, false, now);
            a.sync(members.get().stream().filter(this::eligible).toList(), now);
        });
        startSound(attack);
        show(attack, false);
        return true;
    }

    /** True when ordinary AI/attack must not run in the same tick as this warning or strike. */
    public boolean tick(long now) {
        if (!active.getAsBoolean() || boss.getInstance() != world || boss.isDead() || boss.isRemoved()) {
            close();
            return false;
        }
        var step = track.advance(scope, now, canContinue());
        withArt(a -> {
            switch (step.kind()) {
                case STRIKE -> a.begin(step.geometry(), true, now);
                case CANCELLED -> a.cancel();
                default -> { }
            }
            a.sync(members.get().stream().filter(this::eligible).toList(), now);
        });
        return switch (step.kind()) {
            case DRAW -> {
                show(step.geometry(), false);
                yield true;
            }
            case STRIKE -> {
                show(step.geometry(), true);
                for (var player : members.get()) {
                    if (!canContinue()) break;
                    if (!eligible(player) || !step.geometry().hits(player.getPosition()) || !MorgrasSlamDamage.clearLine(world, step.geometry().origin(), player)) continue;
                    MorgrasSlamDamage.apply(boss, player, world, step.geometry().origin(), step.geometry().direction(), defense.apply(player),
                            step.geometry().damageRatio(), step.geometry().knockback(), step.geometry() instanceof MorgrasSporeGeometry);
                }
                yield true;
            }
            case CANCELLED -> false;
            case NONE -> track.warning();
        };
    }

    public MorgrasAttackPose.Frame pose(long tick) { return track.pose(tick); }
    public int motion(long tick) { return track.motion(tick); }
    public void interrupt() {
        track.interrupt();
        withArt(MorgrasSlamPackArt::cancel);
    }

    public void close() {
        track.close();
        withArt(MorgrasSlamPackArt::cancel);
    }

    private void withArt(java.util.function.Consumer<MorgrasSlamPackArt> action) {
        var renderer = art;
        if (renderer == null) return;
        try {
            action.accept(renderer);
        } catch (RuntimeException problem) {
            art = null;
            try { renderer.cancel(); }
            catch (RuntimeException cleanup) { if (cleanup != problem) problem.addSuppressed(cleanup); }
            System.getLogger(MorgrasSlamFight.class.getName()).log(System.Logger.Level.WARNING,
                    "モルグラスのパック演出を停止し、標準表示を続けます", problem);
        }
    }

    private boolean canContinue() {
        return active.getAsBoolean() && boss.getInstance() == world && !boss.isDead() && !boss.isRemoved()
                && !boss.isInvulnerable() && !SkillConditions.movementBlocked(boss) && room.test(boss.getPosition());
    }

    private boolean eligible(Player p) {
        return p != null && p.isOnline() && !p.isRemoved() && !p.isDead() && p.getInstance() == world
                && p.getGameMode() != GameMode.SPECTATOR && p.getGameMode() != GameMode.CREATIVE
                && current.test(p) && room.test(p.getPosition());
    }

    private boolean safeRetreat(MorgrasAttackArea fan) {
        var b = boss.getBoundingBox();
        var body = new MorgrasSlamRetreat.Body(boss.getPosition().asVec(), b.minX(), b.maxX(),
                b.minY(), b.maxY(), b.minZ(), b.maxZ());
        var subjects = members.get().stream().filter(this::eligible)
                .filter(p -> fan.hits(p.getPosition()) && MorgrasSlamDamage.clearLine(world, fan.origin(), p))
                .map(p -> new MorgrasSlamRetreat.Subject(p.getPosition().asVec(), p.getBoundingBox().width(),
                        p.getBoundingBox().height(), p.getAttributeValue(Attribute.MOVEMENT_SPEED),
                        p.getAttributeValue(Attribute.STEP_HEIGHT) >= .5, SkillConditions.movementBlocked(p))).toList();
        return !MorgrasSlamRetreat.anyInDangerCanNotRetreat(world, room, fan, body, subjects);
    }

    private void show(MorgrasAttackArea fan, boolean strike) {
        try {
            var viewers = members.get().stream().filter(this::eligible).toList();
            if (viewers.isEmpty()) return;
            var packets = fan.warning().stream().map(p -> new ParticlePacket(
                    strike ? Particle.POOF : Particle.HAPPY_VILLAGER, p, Vec.ZERO, 0, 1)).toList();
            for (var p : viewers) {
                p.sendPackets(packets);
                if (strike) impactSound(p, fan);
            }
        } catch (RuntimeException failed) {
            // Packet errors must not stop a pending attack from resolving or closing.
            System.getLogger(MorgrasSlamFight.class.getName()).log(System.Logger.Level.WARNING,
                    "モルグラスの標準演出を送信できませんでした", failed);
        }
    }

    private void startSound(MorgrasAttackArea area) {
        try {
            for (var p : members.get()) {
                if (!eligible(p)) continue;
                switch (area) {
                    case MorgrasRootLaneGeometry ignored ->
                            play(p, area.origin(), "minecraft:block.rooted_dirt.break", 1.1f, .65f);
                    case MorgrasRingGeometry ring -> {
                        if (ring.kind() == MorgrasRingGeometry.Kind.BRIAR)
                            play(p, area.origin(), "minecraft:block.azalea_leaves.break", 1.2f, .6f);
                        else play(p, area.origin(), "minecraft:entity.zombie_villager.converted", 1f, .55f);
                    }
                    case MorgrasSporeGeometry spore -> {
                        play(p, boss.getPosition(), "minecraft:entity.zombie.ambient", 1f, .8f);
                        play(p, spore.origin(), "minecraft:block.fungus.place", .9f, .65f);
                    }
                    case MorgrasSlamGeometry ignored ->
                            play(p, area.origin(), "minecraft:entity.zombie.ambient", 1f, .6f);
                }
            }
        } catch (RuntimeException failed) {
            System.getLogger(MorgrasSlamFight.class.getName()).log(System.Logger.Level.WARNING,
                    "モルグラスの予兆音を送信できませんでした", failed);
        }
    }

    private static void impactSound(Player p, MorgrasAttackArea area) {
        switch (area) {
            case MorgrasRootLaneGeometry ignored ->
                    play(p, area.origin(), "minecraft:entity.zombie.attack_wooden_door", .9f, .7f);
            case MorgrasRingGeometry ring -> {
                if (ring.kind() == MorgrasRingGeometry.Kind.BRIAR)
                    play(p, area.origin(), "minecraft:block.moss.break", 1.1f, .6f);
                else {
                    play(p, area.origin(), "minecraft:entity.generic.explode", .7f, .6f);
                    play(p, area.origin(), "minecraft:block.moss.break", 1.4f, .5f);
                }
            }
            case MorgrasSporeGeometry spore ->
                    play(p, spore.origin(), "minecraft:block.slime_block.break", .9f, .9f);
            case MorgrasSlamGeometry ignored -> {
                play(p, area.origin(), "minecraft:entity.zombie.attack_wooden_door", .9f, .7f);
                play(p, area.origin(), "minecraft:block.moss.break", 1.2f, .6f);
            }
        }
    }

    private static void play(Player player, Point at, String key, float volume, float pitch) {
        player.playSound(Sound.sound(Key.key(key), Sound.Source.HOSTILE, volume, pitch), at.x(), at.y(), at.z());
    }
}
