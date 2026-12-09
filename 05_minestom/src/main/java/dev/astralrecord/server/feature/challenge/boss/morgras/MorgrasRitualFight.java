package dev.astralrecord.server.feature.challenge.boss.morgras;

import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.skill.effect.MorgrasSlamDamage;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.collision.ShapeImpl;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.Instance;

/** Opt-in native test route for Morgras's three-wave ritual. */
public final class MorgrasRitualFight {
    private static final double RATIO = .45;
    private final MorgrasRitualClock.Scope scope;
    private final MorgrasRitualClock clock;
    private final CombatMob boss;
    private final Instance world;
    private final Pos home;
    private final MorgrasChunkReceipts receipts;
    private final BooleanSupplier active;
    private final Supplier<List<Player>> members;
    private final Predicate<Player> current;
    private final Predicate<Point> room;
    private final Function<Player,Map<String,Double>> defense;
    private final BossBar bar = BossBar.bossBar(Component.empty(),1,BossBar.Color.GREEN,BossBar.Overlay.PROGRESS);
    private final Set<Player> barViewers = new HashSet<>();
    private MorgrasRefugePlan plan = MorgrasRefugePlan.EMPTY;
    private MorgrasRefugeFloor floor;
    private MorgrasRefugeModels models;
    private MorgrasSlamRetreat.Body obstacle;
    private MorgrasRitualClock.Wave wave;
    private boolean closed;

    public MorgrasRitualFight(CombatMob boss, Instance world, Pos home, UUID run, MorgrasChunkReceipts receipts,
            BooleanSupplier active, Supplier<List<Player>> members, Predicate<Player> current,
            Predicate<Point> room, Function<Player,Map<String,Double>> defense) {
        if (!boss.inChallenge() || !MorgrasSlamFight.BOSS_ID.equals(boss.mobId())) throw new IllegalArgumentException("boss");
        this.boss = boss;
        this.world = world;
        this.home = home;
        this.receipts = receipts;
        this.active = active;
        this.members = members;
        this.current = current;
        this.room = room;
        this.defense = defense;
        scope = new MorgrasRitualClock.Scope(run,world.getUuid(),boss.getEntityId());
        clock = new MorgrasRitualClock(scope);
    }

    public void enableJavaModels(Predicate<Player> ready) { models = new MorgrasRefugeModels(world,receipts,ready); }

    public double limitNativeDamage(double requested) {
        if (!inRun()) return requested;
        return clock.limitedDamage(scope,boss.getHealth(),boss.getAttributeValue(Attribute.MAX_HEALTH),requested);
    }

    public boolean protectedNow() { return inRun() && clock.running(); }

    public boolean tick(long time) {
        if (closed) return false;
        var step = clock.advance(scope,time,inRun(),boss.healthRatio(),1);
        switch (step.event()) {
            case NONE -> { }
            case OPEN -> open(step.opened(), membersNow());
            case IMPACT -> {
                impact(time,membersNow());
                open(step.opened(),membersNow());
            }
            case FINISH -> {
                impact(time,membersNow());
                closeFloor();
                hideBar();
                return true;
            }
            case CANCEL -> {
                close();
                return false;
            }
        }
        if (!clock.running() && (models == null || !models.active())) return false;
        var present = membersNow();
        withModels(a -> a.sync(present,time));
        if (!clock.running()) return false;
        if (floor != null) floor.sync(present,time);
        if (wave != null) bar.progress(Math.clamp((float)(wave.end()-time)/(wave.end()-wave.start()),0,1));
        var included = new HashSet<>(present);
        barViewers.removeIf(player -> {
            if (included.contains(player)) return false;
            player.hideBossBar(bar);
            return true;
        });
        for (var player : present) if (barViewers.add(player)) player.showBossBar(bar);
        return true;
    }

    private void open(MorgrasRitualClock.Wave next, List<Player> present) {
        closeFloor();
        wave = next;
        var box = boss.getBoundingBox();
        obstacle = new MorgrasSlamRetreat.Body(boss.getPosition().asVec(),box.minX(), box.maxX(),
                box.minY(),box.maxY(),box.minZ(),box.maxZ());
        var begins = new HashMap<UUID,MorgrasRefugePlan.Walker>();
        for (var player : present) {
            var at = player.getPosition();
            if (Math.abs(at.y()-home.blockY()) > 1.3) continue;
            double speed = player.getAttributeValue(Attribute.MOVEMENT_SPEED) / .1;
            int steps = SkillConditions.movementBlocked(player) ? 0
                    : (int)Math.clamp(Math.floor(speed * MorgrasRefugePlan.MAX_STEPS),0,MorgrasRefugePlan.MAX_STEPS);
            begins.put(player.getUuid(),new MorgrasRefugePlan.Walker(new MorgrasRefugePlan.Cell(at.blockX(),at.blockZ()),steps));
        }
        plan = MorgrasRefugePlan.select(begins,this::walkable,plan.tiles(),next.index());
        if (!plan.tiles().isEmpty()) {
            var tiles = plan.tiles().stream().map(t -> new MorgrasRefugeExposure.Tile(t.x(),home.blockY()-1,t.z()))
                    .collect(Collectors.toUnmodifiableSet());
            var admitted = present.stream().filter(p -> plan.eligible().contains(p.getUuid())).toList();
            floor = new MorgrasRefugeFloor(world,receipts,tiles,admitted,next.start());
        }
        withModels(a -> a.begin(plan.tiles(),home.blockY(),next.start(),next.end()));
        String guide = floor == null ? "胞子が薄れた！ この波は安全" : "墓守は無敵！ 光る床に乗ろう";
        bar.name(Component.text("胞子の脈動 " + (next.index()+1) + "/3 ",NamedTextColor.DARK_GREEN)
                .append(Component.text(guide,NamedTextColor.WHITE)));
    }

    private void impact(long tick,List<Player> present) {
        if (floor == null) return;
        floor.sync(present,tick);
        withModels(a -> {
            a.impact(tick);
            a.sync(present,tick);
        });
        for (var player : present) {
            if (!inRun()) break;
            player.playSound(Sound.sound(Key.key("minecraft:block.rooted_dirt.break"),Sound.Source.HOSTILE,1.2f,.7f),
                    home.x(),home.y(),home.z());
            if (!floor.canHit(player,tick,t -> walkable(new MorgrasRefugePlan.Cell(t.x(),t.z())))) continue;
            MorgrasSlamDamage.apply(boss,player,world,home,Vec.ZERO,defense.apply(player),RATIO,0,true);
        }
    }

    private boolean walkable(MorgrasRefugePlan.Cell tile) {
        int x=tile.x(), y=home.blockY(), z=tile.z();
        var feet = new Vec(x+.5,y,z+.5);
        var height = MinecraftServer.getDimensionTypeRegistry().get(world.getDimensionType());
        if (height == null || y <= height.minY() || y+1 >= height.maxY() || !room.test(feet)
                || !world.isChunkLoaded(feet) || !world.getWorldBorder().inBounds(feet)) return false;
        if (!world.getBlock(x,y,z).air() || !world.getBlock(x,y+1,z).air()) return false;
        var blocked = obstacle.blocks(y,1.9);
        if (blocked != null && blocked.penetration(.5,x+.5,z+.5) > 0) return false;
        var block = world.getBlock(x,y-1,z);
        String name = block.key().value();
        if (Set.of("magma_block","honey_block","soul_sand").contains(name)
                || !(block.collisionShape() instanceof ShapeImpl shape) || shape.boundingBoxes().size() != 1) return false;
        var box = shape.boundingBoxes().getFirst();
        return box.width() == 1 && box.depth() == 1 && box.height() == 1;
    }

    private boolean inRun() {
        return !closed && active.getAsBoolean() && boss.getInstance() == world && !boss.isRemoved()
                && !boss.isDead() && room.test(boss.getPosition());
    }

    private List<Player> membersNow() {
        return members.get().stream().filter(p -> p != null && p.isOnline() && !p.isDead() && !p.isRemoved()
                && p.getInstance() == world && p.getGameMode() != GameMode.SPECTATOR && p.getGameMode() != GameMode.CREATIVE
                && current.test(p) && room.test(p.getPosition())).toList();
    }

    private void closeFloor() {
        var old = floor;
        floor = null;
        if (old != null) old.close();
    }

    private void withModels(java.util.function.Consumer<MorgrasRefugeModels> action) {
        var art = models;
        if (art == null) return;
        try {
            action.accept(art);
        } catch (RuntimeException failed) {
            models = null;
            try { art.close(); }
            catch (RuntimeException cleanup) { if (failed != cleanup) failed.addSuppressed(cleanup); }
            System.getLogger(MorgrasRitualFight.class.getName()).log(System.Logger.Level.WARNING,
                    "モルグラスの装飾を停止し、避難床の表示は継続します", failed);
        }
    }

    private void hideBar() {
        for (var player : barViewers) player.hideBossBar(bar);
        barViewers.clear();
    }

    public void close() {
        if (closed) return;
        closed = true;
        try { closeFloor(); }
        finally {
            try { withModels(MorgrasRefugeModels::close); }
            finally { hideBar(); }
        }
    }
}
