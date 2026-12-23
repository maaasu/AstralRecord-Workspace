package dev.astralrecord.server.feature.life.fishing.service;

import dev.astralrecord.server.feature.life.fishing.model.FishingMasters.*;
import java.util.*;
import java.util.function.*;
import java.util.random.RandomGenerator;
import net.minestom.server.coordinate.*;
import net.minestom.server.entity.*;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.pathfinding.PPath;

/** 読込済みの水路と実魚Entityを動かすScene。ダメージ計算はG5の確定通知だけを使う。 */
public final class MinestomFishingScene implements FishingService.Scene {
    public interface Combat {
        interface Handle extends AutoCloseable { @Override void close(); default double maxHealth(){return Double.NaN;} }
        default Entity create(Player owner, FishDefinition definition, Pos home) {
            return new Entity(definition.entityType());
        }
        /** hittableを与ダメ確定前に検証し、owner/petの正規撃破だけを同じlaneで通知する。通知前の魚破棄は許す。 */
        Handle register(Player owner, Entity fish, FishDefinition definition, BooleanSupplier hittable,
                        DoubleConsumer health, Runnable defeated);
    }

    private enum SwimmerState { EMERGING, ROAMING, APPROACHING, NIBBLING, SHY_AWAY, FLEEING }

    private static final double HEADING_SPREAD = Math.toRadians(55.0);
    private static final double WALL_PROBE = 0.6;
    private static final double EMERGE_START_SCALE = 0.15;
    private static final double EMERGE_MAX_DEPTH = 2.2;
    private static final double PREFERRED_SPAWN_MIN_SQ = 2.0 * 2.0;
    private static final double PREFERRED_SPAWN_MAX_SQ = 6.5 * 6.5;
    private static final double MIN_SPAWN_DIST_SQ = 1.5 * 1.5;
    private static final double APPROACH_ARRIVAL_SQ = 0.78 * 0.78;
    private static final int MAX_APPROACH_TICKS = 85;
    private static final int SHY_AWAY_TICKS = 34;
    private static final int FLEE_TOTAL_TICKS = 32;
    private static final int FLEE_SHRINK_TICKS = 10;
    private static final int MAX_FEINT_ATTEMPTS = 2;
    private static final int NIBBLE_DURATION_CAP = 18;

    private static final class Swimmer {
        final Entity entity;
        final EntityCreature creature;
        final FishDefinition definition;
        final double phaseOffset;
        final Pos emergeStart;
        final Pos emergeTarget;
        final int emergeDuration;
        FishingWaterPath.Follower follower;
        volatile SwimmerState state = SwimmerState.EMERGING;
        volatile double currentScale = EMERGE_START_SCALE;
        Pos goal;
        Vec nibbleOutward = new Vec(1, 0, 0);
        int emergeDelay;
        int emergeTicks;
        int stateTicks;
        int repathTicks;
        int pathGraceTicks;
        int nibble;
        int flee;
        double fleeStartScale = 1.0;
        double feintDistanceSq;
        float yaw;
        float pitch;

        Swimmer(Entity entity, FishDefinition definition, Pos emergeStart, Pos emergeTarget,
                int emergeDelay, int emergeDuration, double phaseOffset, float yaw) {
            this.entity = entity;
            this.creature = entity instanceof EntityCreature c ? c : null;
            this.definition = definition;
            this.emergeStart = emergeStart;
            this.emergeTarget = emergeTarget;
            this.emergeDelay = emergeDelay;
            this.emergeDuration = emergeDuration;
            this.phaseOffset = phaseOffset;
            this.yaw = yaw;
        }

        double currentSpeed() {
            return switch (state) {
                case APPROACHING -> Math.min(0.45, definition.swimSpeed() * 1.2);
                case SHY_AWAY -> Math.max(definition.swimSpeed(), definition.fleeSpeed() * 0.75);
                case FLEEING -> definition.fleeSpeed();
                default -> definition.swimSpeed();
            };
        }

        boolean navigatorActive() {
            SwimmerState current = state;
            return current == SwimmerState.ROAMING || current == SwimmerState.APPROACHING
                    || current == SwimmerState.SHY_AWAY || current == SwimmerState.FLEEING;
        }
    }

    private final Player player;
    private final FishingService.Launch launch;
    private final LoadedFishingWorld world;
    private final RandomGenerator random;
    private final Combat combat;
    private final Runnable onClose;
    private final FishingEffects effects;
    private final List<Swimmer> swimmers = new ArrayList<>();
    private List<Pos> waterCells = List.of();
    private BiConsumer<FishDefinition, Double> bite;
    private Runnable defeated;
    private Combat.Handle combatHandle;
    private Swimmer selected;
    private Swimmer challenger;
    private Swimmer lastChallenger;
    private FishingSession session;
    private FishingSession.Phase previous;
    private Pos hook, previousTip, landingStart, pathRoot;
    private double escapeVelocityY, escapeHeadingX, escapeHeadingZ;
    private int detourHops;
    private boolean detouring;
    private boolean closed, landingClear, touchedWater, confirmedDefeat;
    private int settle, visualTicks, approachCooldown = 4, biteAttempts;
    private double health, effectiveMaxHealth;

    public MinestomFishingScene(Player player, FishingService.Launch launch, Pos hook, RandomGenerator random,
                                Combat combat, Runnable onClose) {
        this(player, launch, hook, random, combat, onClose, FishingEffects.NONE);
    }

    public MinestomFishingScene(Player player, FishingService.Launch launch, Pos hook, RandomGenerator random,
                                Combat combat, Runnable onClose, FishingEffects effects) {
        this.effects = FishingEffects.safe(effects);
        this.player = Objects.requireNonNull(player);
        this.launch = Objects.requireNonNull(launch);
        this.world = new LoadedFishingWorld(launch.instance());
        this.hook = hook;
        this.pathRoot = hook;
        this.random = Objects.requireNonNull(random);
        this.combat = Objects.requireNonNull(combat);
        this.onClose = Objects.requireNonNull(onClose);
        this.previousTip = FishingCastController.rodTip(player);
        try {
            spawn();
        } catch (RuntimeException failure) {
            try {
                if (failure instanceof InsufficientWater) effects.noWater(player);
            } finally {
                close();
            }
            throw failure;
        }
    }

    public static final class InsufficientWater extends IllegalStateException {}

    @Override
    public void onReel(boolean landing) {
        player.swingMainHand();
        effects.reel(player, landing);
    }

    private void spawn() {
        Rules rules = launch.context().definition().rules();
        var parents = world.paths(hook, rules.searchRadius());
        List<Pos> allCells = new ArrayList<>(parents.size());
        List<Pos> nearCandidates = new ArrayList<>();
        List<Pos> farCandidates = new ArrayList<>();
        for (var cell : parents.keySet()) {
            Pos center = cell.center();
            allCells.add(center);
            double distSq = center.distanceSquared(hook);
            if (distSq >= PREFERRED_SPAWN_MIN_SQ && distSq <= PREFERRED_SPAWN_MAX_SQ) {
                nearCandidates.add(center);
            } else if (distSq >= MIN_SPAWN_DIST_SQ) {
                farCandidates.add(center);
            }
        }
        this.waterCells = allCells;
        shuffle(nearCandidates);
        shuffle(farCandidates);
        List<Pos> candidates = new ArrayList<>(nearCandidates.size() + farCandidates.size());
        candidates.addAll(nearCandidates);
        candidates.addAll(farCandidates);

        List<Pos> chosen = new ArrayList<>();
        int wanted = random.nextInt(rules.fishCountMin(), rules.fishCountMax() + 1);
        for (Pos swimPos : candidates) {
            if (chosen.stream().anyMatch(at -> at.distanceSquared(swimPos) < 2.2)) continue;
            var definition = launch.context().definition().draw(random.nextDouble(100));
            Entity fish = combat.create(player, definition, swimPos);
            fish.setNoGravity(true);
            fish.setHasPhysics(false);
            if (!world.clear(swimPos, swimPos, fish.getBoundingBox())) {
                fish.remove();
                continue;
            }
            Pos emergeStart = resolveEmergeStart(swimPos, fish.getBoundingBox());
            Vec initialDir = LoadedFishingWorld.vector(hook).sub(LoadedFishingWorld.vector(swimPos));
            float initialYaw = FishingWaterPath.yawFrom(initialDir, (float) random.nextDouble(-180, 180));
            int emergeDelay = chosen.isEmpty() ? 0 : random.nextInt(2, 12);
            int emergeDuration = random.nextInt(22, 34);
            var swimmer = new Swimmer(fish, definition, emergeStart, swimPos, emergeDelay, emergeDuration,
                    random.nextDouble(Math.PI * 2), initialYaw);

            // 小さい状態で水底付近からスポーンさせ、浮上しながら通常サイズへ成長させる。
            setScale(swimmer, EMERGE_START_SCALE);
            if (swimmer.creature != null) {
                var follower = new FishingWaterPath.Follower(swimmer.creature, world, swimmer::currentSpeed,
                        () -> !closed && swimmer != selected && swimmer.navigatorActive(),
                        swimmer.phaseOffset, initialYaw);
                swimmer.follower = follower;
                swimmer.creature.getNavigator().setNodeGenerator(() -> new FishingWaterPath(world));
                swimmer.creature.getNavigator().setNodeFollower(() -> follower);
            }

            swimmers.add(swimmer);
            world.spawn(fish, emergeStart.withView(initialYaw, -18f));
            chosen.add(swimPos);
            if (chosen.size() == wanted) break;
        }
        if (chosen.size() < rules.fishCountMin()) throw new InsufficientWater();
    }

    private Pos resolveEmergeStart(Pos swimPos, net.minestom.server.collision.BoundingBox box) {
        int floorY = world.waterFloorY(swimPos);
        double desiredY = Math.max(floorY + 0.14, swimPos.y() - EMERGE_MAX_DEPTH);
        for (int step = 0; step < 6; step++) {
            double y = Math.min(swimPos.y(), desiredY + step * 0.35);
            Pos candidate = new Pos(swimPos.x(), y, swimPos.z());
            if (world.water(candidate) && world.space(candidate, box)) return candidate;
        }
        return swimPos;
    }

    private <T> void shuffle(List<T> list) {
        for (int n = list.size() - 1; n > 0; n--) {
            Collections.swap(list, n, random.nextInt(n + 1));
        }
    }

    private static void setScale(Swimmer swimmer, double scale) {
        if (swimmer == null) return;
        swimmer.currentScale = scale;
        if (swimmer.entity instanceof LivingEntity living) {
            living.getAttribute(Attribute.SCALE).setBaseValue(scale);
        }
    }

    private static void resetNavigator(Swimmer fish) {
        if (fish == null) return;
        if (fish.creature != null) {
            var nav = fish.creature.getNavigator();
            synchronized (nav) {
                nav.reset();
            }
        }
        fish.goal = null;
        fish.pathGraceTicks = 0;
    }

    private static boolean isPathFinished(Swimmer fish) {
        if (fish.creature == null) return fish.goal == null;
        if (fish.pathGraceTicks > 0) return false;
        var nav = fish.creature.getNavigator();
        PPath.State pathState = nav.getState();
        if (pathState == PPath.State.CALCULATING || pathState == PPath.State.COMPUTED
                || pathState == PPath.State.BEST_EFFORT) {
            return false;
        }
        if (pathState == PPath.State.INVALID || pathState == PPath.State.TERMINATED
                || pathState == PPath.State.TERMINATING) {
            return true;
        }
        return nav.isComplete();
    }

    public Entity fish() { return selected == null ? null : selected.entity; }
    public Pos hook() { return hook; }
    public FishingSession.Phase phase() { return session == null ? FishingSession.Phase.WAITING : session.phase(); }
    public double gauge() { return session == null ? 0 : session.gauge(); }
    public double distance() { return session == null ? 0 : session.distance(); }
    public double health() { return health; }
    public boolean closed() { return closed; }
    public int fishCount() { return (int) swimmers.stream().filter(f -> !f.entity.isRemoved()).count(); }
    @Override public void onBite(BiConsumer<FishDefinition, Double> callback) { bite = Objects.requireNonNull(callback); }
    @Override public void onDefeated(Runnable callback) { defeated = Objects.requireNonNull(callback); }

    @Override
    public FishingService.Observation observe() {
        Pos tip = FishingCastController.rodTip(player);
        double away = selected == null ? 0 : Math.max(0, tip.distance(selected.entity.getPosition()) - previousTip.distance(selected.entity.getPosition()));
        boolean same = player.getInstance() == launch.instance() && (selected == null
                ? swimmers.stream().anyMatch(f -> !f.entity.isRemoved()) : confirmedDefeat || !selected.entity.isRemoved())
                && swimmers.stream().filter(f -> !f.entity.isRemoved()).allMatch(f -> f.entity.getInstance() == launch.instance()
                        && world.space(f.entity.getPosition(), f.entity.getBoundingBox()));
        boolean wet = touchedWater || selected != null && world.touchesWater(selected.entity.getPosition(), selected.entity.getBoundingBox());
        return new FishingService.Observation(same, world.water(hook), away, wet, landingClear);
    }

    @Override
    public void synchronize(FishingSession session) {
        this.session = session;
        if (closed || previous == session.phase()) return;
        previous = session.phase();
        if (previous == FishingSession.Phase.BATTLE && selected != null) {
            resetNavigator(selected);
            setScale(selected, 1.0);
        }
        if (previous == FishingSession.Phase.LANDING) {
            resetNavigator(selected);
            setScale(selected, 1.0);
            landingStart = selected.entity.getPosition();
            landingClear = false;
        }
        if (previous == FishingSession.Phase.RELEASED) {
            resetNavigator(selected);
            setScale(selected, 1.0);
            for (var other : swimmers) {
                if (other != selected && !other.entity.isRemoved()) {
                    resetNavigator(other);
                    other.entity.remove();
                }
            }
            initEscape(selected.entity.getPosition());
            health = effectiveMaxHealth = Math.max(1, selected.definition.maxHealth());
            effects.released(player);
            boolean[] supplied = {false}, installing = {true};
            Combat.Handle handle = combat.register(player, selected.entity, selected.definition, this::hittable,
                    value -> {
                        if (Double.isFinite(value) && value >= 0) {
                            double prior = health;
                            health = value;
                            supplied[0] = true;
                            if (!installing[0] && health > 0 && health < prior) effects.hurt(player, selected.entity.getPosition());
                        }
                    }, () -> {
                        if (!closed && session.phase() == FishingSession.Phase.RELEASED && player.getInstance() == launch.instance()
                                && player.isOnline() && !player.isDead() && !touchedWater
                                && world.space(selected.entity.getPosition(), selected.entity.getBoundingBox())
                                && !world.touchesWater(selected.entity.getPosition(), selected.entity.getBoundingBox())) {
                            confirmedDefeat = true;
                            defeated.run();
                        }
                    });
            installing[0] = false;
            if (closed) handle.close();
            else {
                combatHandle = handle;
                double max = handle.maxHealth();
                if (Double.isFinite(max) && max > 0) effectiveMaxHealth = max;
                if (!supplied[0]) health = effectiveMaxHealth;
                effects.frame(player, session, hook, health, effectiveMaxHealth);
            }
        }
    }

    private boolean hittable() {
        return !closed && session != null && session.phase() == FishingSession.Phase.RELEASED && selected != null
                && !selected.entity.isRemoved() && selected.entity.getInstance() == launch.instance()
                && player.getInstance() == launch.instance() && player.isOnline() && !player.isDead()
                && !touchedWater && world.space(selected.entity.getPosition(), selected.entity.getBoundingBox())
                && !world.touchesWater(selected.entity.getPosition(), selected.entity.getBoundingBox());
    }

    @Override
    public void tick(FishingSession session) {
        if (closed) return;
        synchronize(session);
        if (closed) return;
        Pos tip = FishingCastController.rodTip(player);
        switch (session.phase()) {
            case WAITING -> waiting(tip);
            case BATTLE -> battle(tip, session);
            case LANDING -> landing(tip, session.phaseTicks());
            case HANGING -> {
                flee();
                Pos target = hang(tip).add(0, Math.sin(session.phaseTicks() * .18) * .05, 0);
                float baseYaw = FishingWaterPath.yawFrom(LoadedFishingWorld.vector(player.getPosition()).sub(LoadedFishingWorld.vector(target)), selected.yaw);
                float hangYaw = baseYaw + (float) (Math.sin(session.phaseTicks() * .22) * 18.0);
                moveSmooth(selected, target, hangYaw, (float) (Math.sin(session.phaseTicks() * .30) * 12.0), baseYaw);
            }
            case RELEASED -> released();
            case FINISHED -> { }
        }
        visualTicks++;
        if (visualTicks % 5 == 0 && session.phase() != FishingSession.Phase.RELEASED && session.phase() != FishingSession.Phase.FINISHED) {
            for (var swimmer : swimmers) {
                if (!swimmer.entity.isRemoved() && swimmer.state != SwimmerState.EMERGING && world.water(swimmer.entity.getPosition())) {
                    effects.wake(player, swimmer.entity.getPosition());
                }
            }
        }
        if (visualTicks % 3 == 0 && (session.phase() == FishingSession.Phase.BATTLE || session.phase() == FishingSession.Phase.LANDING || session.phase() == FishingSession.Phase.HANGING)) {
            for (var swimmer : swimmers) {
                if (swimmer != selected && !swimmer.entity.isRemoved() && world.water(swimmer.entity.getPosition())) {
                    effects.wake(player, swimmer.entity.getPosition());
                }
            }
        }
        previousTip = tip;
        if (selected != null) hook = selected.entity.getPosition();
        effects.frame(player, session, hook, health, effectiveMaxHealth);
    }

    private void waiting(Pos tip) {
        double excess = tip.distance(hook) - launch.context().castDistance();
        if (excess > 1e-8) {
            Vec toward = LoadedFishingWorld.vector(tip).sub(LoadedFishingWorld.vector(hook)).normalize().mul(Math.min(.65, excess));
            Pos next = world.move(hook, toward, new net.minestom.server.collision.BoundingBox(.02, .02, .02)).position();
            if (next.distanceSquared(hook) > 1e-16) {
                hook = next;
                settle = 5;
            }
            return;
        }
        if (settle > 0 && --settle > 0) return;

        Rules rules = launch.context().definition().rules();
        if (pathRoot.distanceSquared(hook) > 1.0) {
            pathRoot = hook;
            var parents = world.paths(hook, rules.searchRadius());
            List<Pos> refreshed = new ArrayList<>(parents.size());
            for (var cell : parents.keySet()) refreshed.add(cell.center());
            if (!refreshed.isEmpty()) waterCells = refreshed;
            if (challenger != null && challenger.state == SwimmerState.APPROACHING) {
                navigateTo(challenger, hook, rules.searchRadius());
            } else if (challenger != null && challenger.state == SwimmerState.NIBBLING) {
                startShyAway(challenger, rules);
                releaseChallenger(random.nextInt(6, 12));
            }
        }

        if (challenger != null && (challenger.entity.isRemoved()
                || (challenger.state != SwimmerState.APPROACHING && challenger.state != SwimmerState.NIBBLING))) {
            challenger = null;
        }
        if (challenger == null) {
            if (approachCooldown > 0) {
                approachCooldown--;
            } else {
                pickNextChallenger(rules);
            }
        }

        for (var f : swimmers) {
            if (f.entity.isRemoved()) continue;
            if (f.pathGraceTicks > 0) f.pathGraceTicks--;
            f.stateTicks++;
            switch (f.state) {
                case EMERGING -> tickEmerging(f, rules);
                case ROAMING -> tickRoaming(f, rules);
                case APPROACHING -> tickApproaching(f, rules);
                case NIBBLING -> {
                    if (tickNibbling(f, rules)) return;
                }
                case SHY_AWAY -> tickShyAway(f, rules);
                case FLEEING -> { }
            }
        }
    }

    private void tickEmerging(Swimmer fish, Rules rules) {
        if (fish.emergeDelay > 0) {
            fish.emergeDelay--;
            return;
        }
        fish.emergeTicks++;
        double t = Math.clamp(fish.emergeTicks / (double) fish.emergeDuration, 0.0, 1.0);
        double eased = 1.0 - Math.pow(1.0 - t, 3.0);
        setScale(fish, EMERGE_START_SCALE + (1.0 - EMERGE_START_SCALE) * eased);

        Pos desired = new Pos(
                fish.emergeStart.x() + (fish.emergeTarget.x() - fish.emergeStart.x()) * eased,
                fish.emergeStart.y() + (fish.emergeTarget.y() - fish.emergeStart.y()) * eased,
                fish.emergeStart.z() + (fish.emergeTarget.z() - fish.emergeStart.z()) * eased
        );
        float pitch = (float) (-22.0 * (1.0 - eased));
        float wobble = (float) (Math.sin(visualTicks * 0.35 + fish.phaseOffset) * 5.0);
        if (world.water(desired)) {
            moveSmooth(fish, desired, Pos.fixYaw(fish.yaw + wobble), pitch, fish.yaw);
        }
        if (t >= 1.0) {
            setScale(fish, 1.0);
            if (fish.follower != null) fish.follower.syncYaw(fish.yaw, 0f);
            fish.state = SwimmerState.ROAMING;
            fish.stateTicks = 0;
            assignRandomRoamGoal(fish, rules);
        }
    }

    private void tickRoaming(Swimmer fish, Rules rules) {
        if (fish.creature != null) {
            if (fish.repathTicks > 0) fish.repathTicks--;
            if (fish.goal == null || isPathFinished(fish) || fish.repathTicks <= 0) {
                assignRandomRoamGoal(fish, rules);
            }
        } else {
            if (fish.goal == null || fish.repathTicks-- <= 0 || stepDirect(fish, fish.goal, fish.currentSpeed())) {
                assignRandomRoamGoal(fish, rules);
            }
        }
    }

    private void assignRandomRoamGoal(Swimmer fish, Rules rules) {
        Pos current = fish.entity.getPosition();
        Pos target = pickWaterCell(current, 2.0, 7.5, 1.6, rules.searchRadius());
        if (target == null) target = fish.emergeTarget;
        fish.repathTicks = random.nextInt(40, 85);
        navigateTo(fish, target, rules.searchRadius());
    }

    private void pickNextChallenger(Rules rules) {
        List<Swimmer> ready = new ArrayList<>();
        List<Swimmer> others = new ArrayList<>();
        for (var f : swimmers) {
            if (f.entity.isRemoved() || f.state != SwimmerState.ROAMING) continue;
            ready.add(f);
            if (f != lastChallenger) others.add(f);
        }
        List<Swimmer> pool = others.isEmpty() ? ready : others;
        if (pool.isEmpty()) return;

        Swimmer chosen = pool.get(random.nextInt(pool.size()));
        challenger = chosen;
        chosen.state = SwimmerState.APPROACHING;
        chosen.stateTicks = 0;
        chosen.nibble = 0;
        // 連続フェイントしすぎない範囲で、針の直前で怯えて逃げるフェイントを混ぜる。
        boolean earlyFeint = biteAttempts < MAX_FEINT_ATTEMPTS && random.nextDouble() < 0.28;
        chosen.feintDistanceSq = earlyFeint ? squared(random.nextDouble(0.95, 1.35)) : 0.0;
        navigateTo(chosen, hook, rules.searchRadius());
    }

    private void tickApproaching(Swimmer fish, Rules rules) {
        Pos current = fish.entity.getPosition();
        double distSq = current.distanceSquared(hook);
        if (fish.feintDistanceSq > 0.0 && distSq <= fish.feintDistanceSq) {
            // 食いつきそうになって怯えて逃げるアニメーション。
            biteAttempts++;
            startShyAway(fish, rules);
            releaseChallenger(random.nextInt(6, 14));
            return;
        }
        if (distSq <= APPROACH_ARRIVAL_SQ) {
            enterNibbling(fish);
            return;
        }
        if (fish.stateTicks > MAX_APPROACH_TICKS) {
            fish.state = SwimmerState.ROAMING;
            fish.stateTicks = 0;
            assignRandomRoamGoal(fish, rules);
            releaseChallenger(random.nextInt(4, 10));
            return;
        }
        if (fish.creature != null) {
            if (isPathFinished(fish)) {
                // パス完了時にまだ針まで少し距離があれば最後の数十cmを滑らかに詰める。
                if (!stepDirect(fish, hook, fish.currentSpeed())) {
                    navigateTo(fish, hook, rules.searchRadius());
                } else {
                    enterNibbling(fish);
                }
            }
        } else if (stepDirect(fish, hook, fish.currentSpeed())) {
            enterNibbling(fish);
        }
    }

    private void enterNibbling(Swimmer fish) {
        resetNavigator(fish);
        if (fish.follower != null) fish.yaw = fish.follower.bodyYaw();
        fish.state = SwimmerState.NIBBLING;
        fish.stateTicks = 0;
        fish.nibble = 0;
        Vec outward = LoadedFishingWorld.vector(fish.entity.getPosition()).sub(LoadedFishingWorld.vector(hook));
        if (outward.lengthSquared() < 1e-6) outward = new Vec(Math.cos(fish.phaseOffset), 0, Math.sin(fish.phaseOffset));
        fish.nibbleOutward = outward.normalize();
    }

    private boolean tickNibbling(Swimmer fish, Rules rules) {
        fish.nibble++;
        nibbleAnimation(fish, rules);
        int cycle = Math.max(4, Math.min(rules.nibbleCycleTicks(), 8));
        if (fish.nibble % cycle == cycle / 2) effects.nibble(player, hook);

        int nibbleLimit = Math.max(cycle, Math.min(rules.nibbleTicks(), NIBBLE_DURATION_CAP));
        if (fish.nibble < nibbleLimit) return false;

        double effectiveChance = Math.min(100.0, fish.definition.biteChancePercent() + biteAttempts * 30.0);
        if (biteAttempts >= MAX_FEINT_ATTEMPTS || random.nextDouble(100.0) < effectiveChance) {
            selected = fish;
            challenger = null;
            setScale(fish, 1.0);
            resetNavigator(fish);
            health = Math.max(1, fish.definition.maxHealth());
            for (var other : swimmers) {
                if (other != fish && !other.entity.isRemoved()) {
                    startFleeing(other, rules);
                }
            }
            bite.accept(fish.definition, player.getPosition().add(0, player.getEyeHeight(), 0).distance(fish.entity.getPosition()));
            return true;
        }

        // つついた後にフェイントで逃げ、すぐ別の魚が来そうになる。
        biteAttempts++;
        startShyAway(fish, rules);
        releaseChallenger(random.nextInt(6, 14));
        return false;
    }

    private void nibbleAnimation(Swimmer fish, Rules rules) {
        int cycle = Math.max(4, Math.min(rules.nibbleCycleTicks(), 8));
        double phase = (fish.nibble % cycle) / (double) cycle;
        double offset = Math.max(0.12, rules.nibbleDistance()) * (0.35 + 0.65 * (1.0 + Math.cos(2.0 * Math.PI * phase)) * 0.5);
        Pos next = hook.add(fish.nibbleOutward.mul(offset));
        if (!world.water(next)) return;
        Vec toHook = LoadedFishingWorld.vector(hook).sub(LoadedFishingWorld.vector(next));
        float targetYaw = FishingWaterPath.yawFrom(toHook, fish.yaw);
        float smoothYaw = FishingWaterPath.turnAngle(fish.yaw, targetYaw, 16f);
        float wobble = (float) (Math.sin(visualTicks * 0.55 + fish.phaseOffset) * 6.0);
        moveSmooth(fish, next, Pos.fixYaw(smoothYaw + wobble), FishingWaterPath.pitchFrom(toHook), smoothYaw);
    }

    private void startShyAway(Swimmer fish, Rules rules) {
        fish.state = SwimmerState.SHY_AWAY;
        fish.stateTicks = 0;
        fish.nibble = 0;
        if (fish.follower != null) fish.follower.syncYaw(fish.yaw, fish.pitch);
        Pos away = pickWaterCell(fish.entity.getPosition(), 3.0, Math.max(5.5, rules.searchRadius()), 3.0, rules.searchRadius());
        if (away == null) away = fish.emergeTarget;
        navigateTo(fish, away, rules.searchRadius());
    }

    private void tickShyAway(Swimmer fish, Rules rules) {
        boolean done = fish.stateTicks >= SHY_AWAY_TICKS;
        if (fish.creature != null) {
            if (isPathFinished(fish)) done = true;
        } else if (fish.goal == null || stepDirect(fish, fish.goal, fish.currentSpeed())) {
            done = true;
        }
        if (done) {
            fish.state = SwimmerState.ROAMING;
            fish.stateTicks = 0;
            assignRandomRoamGoal(fish, rules);
        }
    }

    private void releaseChallenger(int cooldown) {
        lastChallenger = challenger;
        challenger = null;
        approachCooldown = cooldown;
    }

    private void startFleeing(Swimmer fish, Rules rules) {
        fish.state = SwimmerState.FLEEING;
        fish.stateTicks = 0;
        fish.flee = FLEE_TOTAL_TICKS;
        fish.fleeStartScale = fish.currentScale;
        if (fish.follower != null) fish.follower.syncYaw(fish.yaw, fish.pitch);
        Pos away = pickWaterCell(fish.entity.getPosition(), 4.5, rules.searchRadius() + 2.0, 4.5, rules.searchRadius() + 2.0);
        if (away != null) navigateTo(fish, away, rules.searchRadius() + 2.0);
    }

    private void navigateTo(Swimmer fish, Pos target, double searchRadius) {
        fish.goal = target;
        if (fish.creature != null) {
            fish.pathGraceTicks = 2;
            double dist = fish.entity.getPosition().distance(target);
            double maxDistance = Math.clamp(dist + 8.0, 8.0, Math.max(12.0, searchRadius * 1.8));
            fish.creature.getNavigator().setPathTo(target, 0.35, maxDistance, 8.0, null);
        }
    }

    private Pos pickWaterCell(Pos from, double minFromDist, double maxFromDist, double minHookDist, double maxHookDist) {
        if (waterCells.isEmpty()) return null;
        double minFromSq = minFromDist * minFromDist, maxFromSq = maxFromDist * maxFromDist;
        double minHookSq = minHookDist * minHookDist, maxHookSq = maxHookDist * maxHookDist;
        Pos fallback = null;
        int samples = Math.min(24, waterCells.size());
        for (int i = 0; i < samples; i++) {
            Pos candidate = waterCells.get(random.nextInt(waterCells.size()));
            double fromSq = candidate.distanceSquared(from);
            double hookSq = candidate.distanceSquared(hook);
            if (fromSq >= minFromSq && fromSq <= maxFromSq && hookSq >= minHookSq && hookSq <= maxHookSq) {
                return candidate;
            }
            if (fallback == null && fromSq >= 1.0) fallback = candidate;
        }
        return fallback != null ? fallback : waterCells.get(random.nextInt(waterCells.size()));
    }

    private boolean stepDirect(Swimmer fish, Pos target, double speed) {
        Pos current = fish.entity.getPosition();
        Vec delta = LoadedFishingWorld.vector(target).sub(LoadedFishingWorld.vector(current));
        double dist = delta.length();
        if (dist <= 1e-4) return true;
        Vec step = dist > speed ? delta.mul(speed / dist) : delta;
        Pos next = current.add(step);
        float targetYaw = FishingWaterPath.yawFrom(delta, fish.yaw);
        float smoothYaw = FishingWaterPath.turnAngle(fish.yaw, targetYaw, 14f);
        float wobble = (float) (Math.sin(visualTicks * 0.35 + fish.phaseOffset) * 5.0);
        if (!world.water(next) || !moveSmooth(fish, next, Pos.fixYaw(smoothYaw + wobble), FishingWaterPath.pitchFrom(delta), smoothYaw)) {
            return false;
        }
        return next.distanceSquared(target) <= Math.max(0.12, speed * speed);
    }

    private boolean moveSmooth(Swimmer fish, Pos targetPos, float visualYaw, float pitch, float baseYaw) {
        if (fish == null || !world.moveEntityPosition(fish.entity, targetPos)) return false;
        fish.yaw = Pos.fixYaw(baseYaw);
        fish.pitch = pitch;
        fish.entity.setView(Pos.fixYaw(visualYaw), pitch, Pos.fixYaw(visualYaw));
        return true;
    }

    private void flee() {
        for (var f : swimmers) {
            if (f == selected || f.entity.isRemoved()) continue;
            if (f.creature == null && f.goal != null) {
                stepDirect(f, f.goal, f.definition.fleeSpeed());
            }
            if (f.flee <= FLEE_SHRINK_TICKS && f.flee > 0) {
                double ratio = f.flee / (double) FLEE_SHRINK_TICKS;
                setScale(f, EMERGE_START_SCALE + (f.fleeStartScale - EMERGE_START_SCALE) * ratio);
            }
            if (--f.flee <= 0) {
                resetNavigator(f);
                f.entity.remove();
            }
        }
    }

    private void battle(Pos tip, FishingSession session) {
        flee();
        if (session.phaseTicks() % 12 == 0) effects.flop(player, hook, false);
        Pos current = selected.entity.getPosition();
        double surface = world.surface(current);
        if (!Double.isFinite(surface)) return;
        double vertical = Math.clamp(surface - current.y(), -.1, .1);
        if (Math.abs(vertical) > 1e-4) {
            Pos risen = current.add(0, vertical, 0);
            float wobble = (float) (Math.sin(session.phaseTicks() * .55) * 14.0);
            if (moveSmooth(selected, risen, selected.yaw + wobble, FishingWaterPath.pitchFrom(new Vec(0, vertical, 0)), selected.yaw)) {
                current = selected.entity.getPosition();
            }
        }
        if (current.y() < surface - .25) return;
        Vec radial = new Vec(current.x() - tip.x(), 0, current.z() - tip.z());
        if (radial.lengthSquared() < 1e-6) {
            Vec eyeDir = player.getPosition().direction();
            radial = new Vec(eyeDir.x(), 0, eyeDir.z());
        }
        if (radial.lengthSquared() < 1e-6) radial = new Vec(0, 0, 1);
        radial = radial.normalize();
        Vec lateral = radial.cross(new Vec(0, 1, 0)).normalize();
        double height = current.y() - tip.y();
        double horizontal = Math.sqrt(Math.max(0, session.distance() * session.distance() - height * height));
        Pos desired = new Pos(
                tip.x() + radial.x() * horizontal + lateral.x() * Math.sin(session.phaseTicks() * .25) * .18,
                current.y(),
                tip.z() + radial.z() * horizontal + lateral.z() * Math.sin(session.phaseTicks() * .25) * .18);
        if (!moveOnSurface(current, desired, surface, session.phaseTicks())) {
            Pos side = current.add(lateral.mul(Math.sin(session.phaseTicks() * .35) * .13));
            moveOnSurface(current, side, surface, session.phaseTicks());
        }
    }

    private boolean moveOnSurface(Pos current, Pos desired, double surface, int ticks) {
        Vec delta = LoadedFishingWorld.vector(desired).sub(LoadedFishingWorld.vector(current));
        if (delta.lengthSquared() < 1e-6) return false;
        Vec motion = delta.length() > .24 ? delta.normalize().mul(.24) : delta;
        Pos next = current.add(motion);
        if (!world.water(new Pos(next.x(), surface - .1, next.z()))) return false;
        float targetYaw = FishingWaterPath.yawFrom(motion, selected.yaw);
        float smoothYaw = FishingWaterPath.turnAngle(selected.yaw, targetYaw, 18f);
        float wobble = (float) (Math.sin(ticks * .55) * 16.0);
        return moveSmooth(selected, next, smoothYaw + wobble, FishingWaterPath.pitchFrom(motion), smoothYaw);
    }

    private Pos hang(Pos tip) {
        Vec direction = player.getPosition().direction();
        Vec forward = new Vec(direction.x(), 0, direction.z());
        if (forward.lengthSquared() < 1e-8) forward = new Vec(0, 0, 1);
        return tip.add(forward.normalize().mul(1.2)).add(0, -1.15, 0);
    }

    private void landing(Pos tip, int ticks) {
        flee();
        double progress = Math.min(1, ticks / (double) launch.context().definition().rules().landingTicks());
        Pos end = hang(tip);
        Vec travel = LoadedFishingWorld.vector(end).sub(LoadedFishingWorld.vector(landingStart));
        Pos current = selected.entity.getPosition();
        Pos rawNext = landingStart.add(travel.mul(progress)).add(0, Math.sin(Math.PI * progress) * 1.3, 0);
        Vec motion = LoadedFishingWorld.vector(rawNext).sub(LoadedFishingWorld.vector(current));
        float baseYaw = FishingWaterPath.yawFrom(motion, selected.yaw);
        float wobble = (float) (Math.sin(ticks * .5) * 14.0);
        landingClear = moveSmooth(selected, rawNext, baseYaw + wobble, FishingWaterPath.pitchFrom(motion), baseYaw) && progress >= 1;
    }

    private void initEscape(Pos start) {
        escapeVelocityY = 0;
        detourHops = 0;
        detouring = false;
        chooseEscapeHeading(start, selected.definition.landFleeSpeed());
    }

    private void chooseEscapeHeading(Pos position, double speed) {
        double dx = pathRoot.x() - position.x(), dz = pathRoot.z() - position.z();
        double heading = Math.hypot(dx, dz) > 1e-5
                ? Math.atan2(dz, dx) + random.nextDouble(-HEADING_SPREAD, HEADING_SPREAD)
                : random.nextDouble(Math.PI * 2.0);
        setEscapeHeading(Math.cos(heading), Math.sin(heading), speed);
    }

    private void setEscapeHeading(double dx, double dz, double speed) {
        double length = Math.hypot(dx, dz);
        if (length <= 1e-5) return;
        escapeHeadingX = dx / length * speed;
        escapeHeadingZ = dz / length * speed;
    }

    private void avoidEscapeWall(Pos position, double hitX, double hitZ) {
        double speed = Math.hypot(escapeHeadingX, escapeHeadingZ);
        double nx = hitX != 0 ? -Math.signum(escapeHeadingX) : 0, nz = hitZ != 0 ? -Math.signum(escapeHeadingZ) : 0;
        double length = Math.hypot(nx, nz);
        if (length <= 1e-5) return;
        nx /= length;
        nz /= length;
        double side = random.nextBoolean() ? 1 : -1;
        double tx = -nz * side, tz = nx * side;
        double[][] candidates = {{nx * .35 + tx, nz * .35 + tz}, {nx * .35 - tx, nz * .35 - tz}, {nx, nz}};
        double bestScore = -1, bestX = nx, bestZ = nz;
        Vec toWater = new Vec(pathRoot.x() - position.x(), 0, pathRoot.z() - position.z());
        if (toWater.lengthSquared() > 1e-8) toWater = toWater.normalize();
        var box = selected.entity.getBoundingBox();
        for (double[] candidate : candidates) {
            double scale = WALL_PROBE / Math.hypot(candidate[0], candidate[1]);
            var moved = world.move(position, new Vec(candidate[0] * scale, 0, candidate[1] * scale), box);
            Vec delta = LoadedFishingWorld.vector(moved.position()).sub(LoadedFishingWorld.vector(position));
            double score = delta.x() * delta.x() + delta.z() * delta.z() + .01 * (delta.x() * toWater.x() + delta.z() * toWater.z());
            if (score > bestScore + 1e-5) {
                bestScore = score;
                bestX = candidate[0];
                bestZ = candidate[1];
            }
        }
        setEscapeHeading(bestX, bestZ, speed);
        detourHops = 2;
        detouring = true;
    }

    private boolean clearHeadingToWater(Pos current) {
        Vec travel = new Vec(pathRoot.x() - current.x(), 0, pathRoot.z() - current.z());
        double distance = travel.length();
        if (distance <= 1e-5) return true;
        double checked = Math.min(distance, 16.0);
        int steps = Math.max(1, (int) Math.ceil(checked / .25));
        travel = travel.mul(checked / distance);
        var box = selected.entity.getBoundingBox();
        for (int i = 1; i <= steps; i++) {
            if (!world.space(current.add(travel.mul(i / (double) steps)), box)) return false;
        }
        return true;
    }

    private Pos recoverFromSolid(Pos current) {
        var box = selected.entity.getBoundingBox();
        double[][] offsets = {{.35, 0, 0}, {-.35, 0, 0}, {0, .5, 0}, {0, 0, .35}, {0, 0, -.35}, {0, 1, 0}};
        for (double[] offset : offsets) {
            Pos candidate = current.add(offset[0], offset[1], offset[2]);
            if (world.space(candidate, box)) return candidate;
        }
        return null;
    }

    private void released() {
        Pos current = selected.entity.getPosition();
        var box = selected.entity.getBoundingBox();
        if (world.touchesWater(current, box)) {
            touchedWater = true;
            return;
        }
        if (!world.space(current, box)) {
            Pos recovered = recoverFromSolid(current);
            if (recovered == null) return;
            escapeVelocityY = 0;
            world.placeEntity(selected.entity, recovered.withView(selected.yaw, 0f));
            if (world.touchesWater(recovered, box)) touchedWater = true;
            return;
        }
        boolean onGround = world.blockedBelow(current, box);
        boolean bounced = onGround && escapeVelocityY <= 0;
        if (bounced) {
            escapeVelocityY = Math.min(1.0, selected.definition.hopSpeed() * random.nextDouble(.75, 1.25));
            double speed = Math.min(1.0, selected.definition.landFleeSpeed() * random.nextDouble(.75, 1.25));
            if (detouring && (detourHops > 0 || !clearHeadingToWater(current))) {
                detourHops = Math.max(0, detourHops - 1);
                setEscapeHeading(escapeHeadingX, escapeHeadingZ, speed);
            } else {
                detouring = false;
                chooseEscapeHeading(current, speed);
            }
        }
        escapeVelocityY = Math.max(-.75, escapeVelocityY - .08);
        Vec movement = new Vec(escapeHeadingX, escapeVelocityY, escapeHeadingZ);
        int steps = Math.max(1, (int) Math.ceil(movement.length() / .04));
        double sx = escapeHeadingX / steps, sy = escapeVelocityY / steps, sz = escapeHeadingZ / steps;
        Pos cursor = current;
        boolean hitX = false, hitZ = false;
        for (int n = 0; n < steps; n++) {
            if (sy != 0) {
                var yStep = world.move(cursor, new Vec(0, sy, 0), box);
                cursor = yStep.position();
                if (world.touchesWater(cursor, box)) {
                    touchedWater = true;
                    break;
                }
                // 下降着地または上昇中の天井衝突だけ垂直速度を止める（跳躍直後の接地判定で潰さない）。
                if (yStep.blocked()) {
                    escapeVelocityY = 0;
                    sy = 0;
                }
            }
            var xStep = world.move(cursor, new Vec(sx, 0, 0), box);
            if (xStep.blocked() && Math.abs(sx) > 1e-6) hitX = true;
            cursor = xStep.position();
            if (world.touchesWater(cursor, box)) {
                touchedWater = true;
                break;
            }
            var zStep = world.move(cursor, new Vec(0, 0, sz), box);
            if (zStep.blocked() && Math.abs(sz) > 1e-6) hitZ = true;
            cursor = zStep.position();
            if (world.touchesWater(cursor, box)) {
                touchedWater = true;
                break;
            }
        }
        if (hitX || hitZ) avoidEscapeWall(cursor, hitX ? escapeHeadingX : 0, hitZ ? escapeHeadingZ : 0);
        Vec displacement = LoadedFishingWorld.vector(cursor).sub(LoadedFishingWorld.vector(current));
        float targetYaw = displacement.lengthSquared() > 1e-8 ? FishingWaterPath.yawFrom(displacement, selected.yaw) : selected.yaw;
        float pitch = displacement.lengthSquared() > 1e-8 ? FishingWaterPath.pitchFrom(displacement) : 0f;
        Pos finalPos = cursor.withView(targetYaw, pitch);
        if (world.placeEntity(selected.entity, finalPos)) {
            selected.yaw = targetYaw;
            selected.entity.setView(targetYaw, pitch, targetYaw);
        }
        if (bounced && !touchedWater) effects.flop(player, finalPos, true);
    }

    private static double squared(double value) {
        return value * value;
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        try {
            if (combatHandle != null) combatHandle.close();
        } finally {
            try {
                for (var fish : swimmers) {
                    resetNavigator(fish);
                    fish.entity.remove();
                }
                swimmers.clear();
            } finally {
                try {
                    if (session != null) effects.closed(player, session.result());
                } finally {
                    onClose.run();
                }
            }
        }
    }
}
