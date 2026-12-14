package dev.astralrecord.server.feature.mob.scripting;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;
import dev.astralrecord.server.feature.skill.scripting.engine.ScriptCommandCodec;
import dev.astralrecord.server.feature.skill.scripting.engine.ScriptDisplayVisuals;
import dev.astralrecord.server.infrastructure.scripting.DynamicContentRuntime;
import dev.astralrecord.server.infrastructure.scripting.ScriptRegistry;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.instance.Instance;
import net.minestom.server.particle.Particle;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

/**
 * TypeScript で記述されたモブ（defineMob）およびボス（defineBoss）の
 * ライフサイクル・状態機械・コマンド実行を駆動するコントローラ。
 * DynamicContentRuntime の世代切替に自動追従するため、再起動なしで挙動を更新できる。
 */
public final class ScriptEntityController implements CombatMob.ManagedMobFight {
    @FunctionalInterface
    public interface MinionSpawner {
        CompletableFuture<? extends Entity> spawn(Instance world, String mobId, Pos position);
    }

    private static final int THINK_INTERVAL_TICKS = 4;
    private static final double PLAYER_SEARCH_RADIUS = 32.0;
    private static final int MAX_COMMANDS = 64;
    private static final int MAX_SPAWNED_MINIONS = 16;

    private final CombatMob mob;
    private final DynamicContentRuntime runtime;
    private final ScriptRegistry.Kind kind;
    private final String scriptId;
    private final MinionSpawner minionSpawner;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicBoolean inFlight = new AtomicBoolean();
    private final AtomicBoolean immuneFlag = new AtomicBoolean();
    private final AtomicInteger pendingMinionSpawns = new AtomicInteger();
    private final AtomicReference<Entity> modelDisplay = new AtomicReference<>();
    private final List<Task> tasks = new CopyOnWriteArrayList<>();
    private final List<Entity> trackedVisuals = new CopyOnWriteArrayList<>();
    private final List<Entity> spawnedMinions = new CopyOnWriteArrayList<>();

    private boolean started;
    private long nextThinkTick;
    private int phase = 1;
    private double lastHealthRatio = 1.0;
    private JsonObject state = new JsonObject();
    private BossBar activeBossBar;
    private final Set<Player> bossBarViewers = new HashSet<>();

    public ScriptEntityController(CombatMob mob, DynamicContentRuntime runtime,
                                  ScriptRegistry.Kind kind, String scriptId) {
        this(mob, runtime, kind, scriptId, null);
    }

    public ScriptEntityController(CombatMob mob, DynamicContentRuntime runtime,
                                  ScriptRegistry.Kind kind, String scriptId, MinionSpawner minionSpawner) {
        this.mob = Objects.requireNonNull(mob);
        this.runtime = Objects.requireNonNull(runtime);
        this.kind = Objects.requireNonNull(kind);
        this.scriptId = Objects.requireNonNull(scriptId);
        this.minionSpawner = minionSpawner;
        this.lastHealthRatio = healthRatio();
    }

    public static ScriptEntityController attachIfScripted(CombatMob mob, DynamicContentRuntime runtime) {
        return attachIfScripted(mob, runtime, null);
    }

    public static ScriptEntityController attachIfScripted(
            CombatMob mob, DynamicContentRuntime runtime, MinionSpawner minionSpawner) {
        if (mob == null || runtime == null) return null;
        String id = mob.mobId();
        if (id == null || id.isBlank()) return null;
        ScriptRegistry.Kind kind = null;
        if (runtime.has(ScriptRegistry.Kind.BOSS, id)) {
            kind = ScriptRegistry.Kind.BOSS;
        } else if (runtime.has(ScriptRegistry.Kind.MOB, id)) {
            kind = ScriptRegistry.Kind.MOB;
        }
        if (kind == null) return null;
        var controller = new ScriptEntityController(mob, runtime, kind, id, minionSpawner);
        if (mob.attachDynamicScript(controller)) {
            return controller;
        }
        return null;
    }

    @Override
    public boolean immune() {
        return immuneFlag.get();
    }

    @Override
    public void onDamaged(double amount, UUID attackerId) {
        if (closed.get() || mob.isDead() || mob.isRemoved()) return;
        mob.scheduler().scheduleNextTick(() -> notifyDamaged(amount, attackerId));
    }

    @Override
    public void tick(long tick) {
        if (closed.get() || mob.isDead() || mob.isRemoved() || mob.getInstance() == null) return;
        if (!started) {
            started = true;
            nextThinkTick = tick + THINK_INTERVAL_TICKS;
            dispatchHook("onStart", buildContext(tick, null, null, null, null));
            return;
        }
        double currentRatio = healthRatio();
        if (Math.abs(currentRatio - lastHealthRatio) >= 0.01) {
            double previous = lastHealthRatio;
            lastHealthRatio = currentRatio;
            if (runtime.supports(kind, scriptId, "onHealthChanged")) {
                dispatchHook("onHealthChanged", buildContext(tick, null, null, null, previous));
            }
        }
        if (tick >= nextThinkTick && inFlight.compareAndSet(false, true)) {
            nextThinkTick = tick + THINK_INTERVAL_TICKS;
            dispatchHook("onThink", buildContext(tick, null, null, null, null), true);
        }
    }

    public void notifyDamaged(double amount, UUID attackerId) {
        if (closed.get() || mob.isDead() || mob.getInstance() == null) return;
        if (!runtime.supports(kind, scriptId, "onDamaged")) return;
        dispatchHook("onDamaged", buildContext(mob.getAliveTicks(), null, amount, attackerId, null));
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        immuneFlag.set(false);
        for (Task task : tasks) {
            if (task != null && task.isAlive()) task.cancel();
        }
        tasks.clear();
        Entity attached = modelDisplay.getAndSet(null);
        if (attached != null && !attached.isRemoved()) {
            mob.removePassenger(attached);
            attached.remove();
        }
        for (Entity visual : trackedVisuals) {
            if (visual != null && !visual.isRemoved()) visual.remove();
        }
        trackedVisuals.clear();
        spawnedMinions.clear();
        clearBossBar();
        if (mob.getInstance() != null && runtime.supports(kind, scriptId, "onEnd")) {
            runtime.invokeAsync(kind, scriptId, "onEnd", buildContext(mob.getAliveTicks(), null, null, null, null));
        }
    }

    private void dispatchHook(String hook, JsonObject payload) {
        dispatchHook(hook, payload, false);
    }

    private void dispatchHook(String hook, JsonObject payload, boolean releaseInFlight) {
        if (!runtime.supports(kind, scriptId, hook)) {
            if (releaseInFlight) inFlight.set(false);
            return;
        }
        runtime.invokeAsync(kind, scriptId, hook, payload).whenComplete((resultOpt, error) -> {
            if (releaseInFlight) inFlight.set(false);
            if (error != null || resultOpt == null || resultOpt.isEmpty() || closed.get()) return;
            JsonObject result = resultOpt.get();
            Instance world = mob.getInstance();
            if (world == null) return;
            mob.scheduler().scheduleNextTick(() -> {
                if (closed.get() || mob.isDead() || mob.isRemoved() || mob.getInstance() != world) return;
                applyResult(result);
            });
        });
    }

    private void applyResult(JsonObject result) {
        if (result.has("phase") && result.get("phase").isJsonPrimitive()) {
            phase = Math.max(1, ScriptCommandCodec.integer(result, "phase", phase));
        }
        if (result.has("state") && result.get("state").isJsonObject()) {
            state = result.getAsJsonObject("state").deepCopy();
        }
        JsonArray commands = ScriptCommandCodec.array(result, "commands");
        applyCommands(commands);
    }

    private void applyCommands(JsonArray commands) {
        Instance world = mob.getInstance();
        if (world == null || commands == null || commands.isEmpty()) return;
        int limit = Math.min(commands.size(), MAX_COMMANDS);
        for (int i = 0; i < limit; i++) {
            if (closed.get() || mob.isDead() || mob.isRemoved()) return;
            JsonElement el = commands.get(i);
            if (!(el instanceof JsonObject cmd)) continue;
            String type = ScriptCommandCodec.string(cmd, "type", "");
            switch (type) {
                case "moveToward" -> handleMoveToward(world, cmd);
                case "velocity" -> handleVelocity(cmd);
                case "teleport" -> handleTeleport(world, cmd);
                case "damageArea" -> handleDamageArea(world, cmd);
                case "damageEntity" -> handleDamageEntity(world, cmd);
                case "heal" -> handleHeal(cmd);
                case "spawnProjectile" -> handleSpawnProjectile(world, cmd);
                case "telegraph" -> handleTelegraph(world, cmd);
                case "particle" -> handleParticle(world, cmd);
                case "sound" -> handleSound(world, cmd);
                case "announce" -> handleAnnounce(world, cmd);
                case "setPhase" -> phase = Math.max(1, ScriptCommandCodec.integer(cmd, "phase", phase));
                case "scheduleTimer" -> handleScheduleTimer(world, cmd);
                case "spawnDisplay" -> ScriptDisplayVisuals.spawnDisplay(
                        world, cmd, mob.getPosition().asVec().add(0, 1.0, 0),
                        mob.getPosition().yaw(), trackedVisuals, tasks);
                case "playSprite" -> ScriptDisplayVisuals.playSprite(
                        world, cmd, mob.getPosition().asVec().add(0, 1.0, 0),
                        trackedVisuals, tasks);
                case "setEntityModel" -> ScriptDisplayVisuals.applyEntityModel(
                        mob, cmd, modelDisplay, trackedVisuals);
                case "setImmune" -> immuneFlag.set(ScriptCommandCodec.bool(cmd, "immune", false));
                case "bossBar" -> handleBossBar(world, cmd);
                case "spawnMob" -> handleSpawnMob(world, cmd);
                default -> { }
            }
        }
    }

    private void handleMoveToward(Instance world, JsonObject cmd) {
        Vec destination = ScriptCommandCodec.jsonToVec(cmd.get("position"), null);
        if (destination == null && cmd.has("targetId")) {
            Player target = findPlayer(world, ScriptCommandCodec.string(cmd, "targetId", ""));
            if (target != null) destination = target.getPosition().asVec();
        }
        if (destination == null) {
            Player nearest = nearestPlayer(world);
            if (nearest != null) destination = nearest.getPosition().asVec();
        }
        if (destination == null) return;
        Vec selfPos = mob.getPosition().asVec();
        Vec delta = destination.sub(selfPos).withY(0);
        if (delta.lengthSquared() <= 0.04) return;
        double speed = Math.clamp(ScriptCommandCodec.number(cmd, "speed", 0.32), 0.05, 2.5);
        Vec step = delta.normalize().mul(speed);
        mob.setVelocity(step.mul(20.0));
        mob.lookAt(destination.add(0, 1.0, 0));
    }

    private void handleVelocity(JsonObject cmd) {
        Vec velocity;
        if (cmd.has("x") || cmd.has("y") || cmd.has("z")) {
            velocity = new Vec(
                    Math.clamp(ScriptCommandCodec.number(cmd, "x", 0.0), -4.0, 4.0),
                    Math.clamp(ScriptCommandCodec.number(cmd, "y", 0.0), -4.0, 4.0),
                    Math.clamp(ScriptCommandCodec.number(cmd, "z", 0.0), -4.0, 4.0));
        } else {
            double forward = Math.clamp(ScriptCommandCodec.number(cmd, "forward", 0.0), -4.0, 4.0);
            double up = Math.clamp(ScriptCommandCodec.number(cmd, "up", 0.0), -4.0, 4.0);
            velocity = mob.getPosition().withPitch(0).direction().mul(forward).withY(up);
        }
        mob.setVelocity(velocity.mul(20.0));
    }

    private void handleTeleport(Instance world, JsonObject cmd) {
        Vec targetPos = ScriptCommandCodec.jsonToVec(cmd.get("position"), null);
        if (targetPos != null && world.isChunkLoaded(targetPos)) {
            Pos cur = mob.getPosition();
            mob.teleport(new Pos(targetPos.x(), targetPos.y(), targetPos.z(), cur.yaw(), cur.pitch()));
        }
    }

    private void handleDamageArea(Instance world, JsonObject cmd) {
        String shape = ScriptCommandCodec.string(cmd, "shape", "sphere").toLowerCase(Locale.ROOT);
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), mob.getPosition().asVec());
        Vec direction = ScriptCommandCodec.normalizeOrDefault(
                ScriptCommandCodec.jsonToVec(cmd.get("direction"), mob.getPosition().direction()),
                new Vec(0, 0, 1));
        double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 3.5), 0.3, 48.0);
        double height = Math.clamp(ScriptCommandCodec.number(cmd, "height", radius), 0.3, 48.0);
        double range = Math.clamp(ScriptCommandCodec.number(cmd, "range", Math.max(radius, 6.0)), 0.5, 64.0);
        double angle = Math.clamp(ScriptCommandCodec.number(cmd, "angle", 60.0), 5.0, 360.0);
        double startAngle = ScriptCommandCodec.number(cmd, "startAngle", -angle / 2.0);
        double endAngle = ScriptCommandCodec.number(cmd, "endAngle", angle / 2.0);
        double padding = Math.clamp(ScriptCommandCodec.number(cmd, "padding", 1.0), 0.2, 6.0);
        int maxTargets = Math.clamp(ScriptCommandCodec.integer(cmd, "maxTargets", 32), 1, 64);

        double ratio = Math.clamp(ScriptCommandCodec.number(cmd, "ratio", 1.0), 0.0, 50.0);
        double knockback = Math.clamp(ScriptCommandCodec.number(cmd, "knockback", 0.0), -4.0, 4.0);
        float rawDamage = (float) Math.max(1.0, mob.attackPower() * ratio);
        String hitParticle = ScriptCommandCodec.string(cmd, "hitParticle", "");
        String hitSound = ScriptCommandCodec.string(cmd, "hitSound", "");

        int hitCount = 0;
        for (Player player : eligiblePlayers(world)) {
            if (hitCount >= maxTargets) break;
            if (!matchesAreaShape(shape, origin, direction, player.getPosition().asVec(),
                    radius, height, range, angle, startAngle, endAngle, padding)) {
                continue;
            }
            if (player.damage(Damage.fromEntity(mob, rawDamage))) {
                hitCount++;
                if (Math.abs(knockback) > 1.0e-4) {
                    Vec push = ScriptCommandCodec.normalizeOrDefault(
                            player.getPosition().asVec().sub(origin).withY(0), direction.withY(0));
                    player.setVelocity(push.mul(knockback).withY(0.25).mul(20.0));
                }
                if (!hitParticle.isBlank()) {
                    SkillVisuals.cloud(world, player.getPosition().asVec().add(0, 1.0, 0),
                            ScriptCommandCodec.resolveParticle(hitParticle), new Vec(0.3, 0.3, 0.3), 0.05f, 8);
                }
                if (!hitSound.isBlank()) {
                    SkillVisuals.sound(world, player.getPosition().asVec(), hitSound, 0.8f, 1.0f);
                }
            }
        }
    }

    private static boolean matchesAreaShape(
            String shape, Vec origin, Vec direction, Vec target,
            double radius, double height, double range, double angle,
            double startAngle, double endAngle, double padding) {
        Vec delta = target.sub(origin);
        return switch (shape) {
            case "radius" -> Math.abs(delta.y()) <= height
                    && (delta.x() * delta.x() + delta.z() * delta.z()) <= radius * radius;
            case "cone" -> {
                Vec flatDelta = delta.withY(0);
                double distSq = flatDelta.lengthSquared();
                if (distSq > range * range || Math.abs(delta.y()) > height) yield false;
                if (distSq < 1.0e-4) yield true;
                Vec flatDir = ScriptCommandCodec.normalizeOrDefault(direction.withY(0), new Vec(0, 0, 1));
                double cos = flatDelta.normalize().dot(flatDir);
                yield cos >= Math.cos(Math.toRadians(angle / 2.0));
            }
            case "arc" -> {
                Vec flatDelta = delta.withY(0);
                double distSq = flatDelta.lengthSquared();
                if (distSq > range * range || Math.abs(delta.y()) > height) yield false;
                if (distSq < 1.0e-4) yield true;
                Vec flatDir = ScriptCommandCodec.normalizeOrDefault(direction.withY(0), new Vec(0, 0, 1));
                Vec right = ScriptCommandCodec.rightVector(flatDir);
                double deg = Math.toDegrees(Math.atan2(flatDelta.dot(right), flatDelta.dot(flatDir)));
                double lo = Math.min(startAngle, endAngle);
                double hi = Math.max(startAngle, endAngle);
                yield deg >= lo && deg <= hi;
            }
            case "line" -> {
                Vec flatDir = ScriptCommandCodec.normalizeOrDefault(direction.withY(0), new Vec(0, 0, 1));
                Vec flatDelta = delta.withY(0);
                double along = flatDelta.dot(flatDir);
                if (along < 0 || along > range || Math.abs(delta.y()) > Math.max(2.5, padding * 2.0)) yield false;
                Vec proj = flatDir.mul(along);
                yield flatDelta.sub(proj).lengthSquared() <= padding * padding;
            }
            default -> delta.lengthSquared() <= radius * radius;
        };
    }

    private void handleDamageEntity(Instance world, JsonObject cmd) {
        Player target = findPlayer(world, ScriptCommandCodec.string(cmd, "targetId", ""));
        if (target == null || !target.isOnline() || target.isDead()) return;
        double ratio = Math.clamp(ScriptCommandCodec.number(cmd, "ratio", 1.0), 0.0, 50.0);
        double knockback = Math.clamp(ScriptCommandCodec.number(cmd, "knockback", 0.0), -4.0, 4.0);
        float rawDamage = (float) Math.max(1.0, mob.attackPower() * ratio);
        if (target.damage(Damage.fromEntity(mob, rawDamage)) && Math.abs(knockback) > 1.0e-4) {
            Vec push = ScriptCommandCodec.normalizeOrDefault(
                    target.getPosition().asVec().sub(mob.getPosition().asVec()).withY(0),
                    mob.getPosition().direction().withY(0));
            target.setVelocity(push.mul(knockback).withY(0.25).mul(20.0));
        }
    }

    private void handleHeal(JsonObject cmd) {
        double flat = Math.max(0.0, ScriptCommandCodec.number(cmd, "amount", 0.0));
        double percent = Math.clamp(ScriptCommandCodec.number(cmd, "percentMaxHealth", 0.0), 0.0, 1.0);
        double total = flat + mob.maximumHealth() * percent;
        if (total > 0.0) {
            mob.restoreCombatHealth(total);
        }
    }

    private void handleSpawnProjectile(Instance world, JsonObject cmd) {
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"),
                mob.getPosition().asVec().add(0, mob.getEyeHeight(), 0));
        Vec direction = ScriptCommandCodec.normalizeOrDefault(
                ScriptCommandCodec.jsonToVec(cmd.get("direction"), mob.getPosition().direction()),
                new Vec(0, 0, 1));
        double speed = Math.clamp(ScriptCommandCodec.number(cmd, "speed", 1.1), 0.2, 5.0);
        double range = Math.clamp(ScriptCommandCodec.number(cmd, "range", 18.0), 1.0, 64.0);
        double hitRadius = Math.clamp(ScriptCommandCodec.number(cmd, "hitRadius", 0.75), 0.2, 3.0);
        double ratio = Math.clamp(ScriptCommandCodec.number(cmd, "ratio", 1.0), 0.0, 50.0);
        float rawDamage = (float) Math.max(1.0, mob.attackPower() * ratio);
        Particle trail = ScriptCommandCodec.resolveParticle(ScriptCommandCodec.string(cmd, "trailParticle", "flame"));
        Particle hitFx = ScriptCommandCodec.resolveParticle(ScriptCommandCodec.string(cmd, "hitParticle", "explosion"));

        Vec[] cursor = { origin };
        double[] traveled = { 0.0 };
        Task[] taskRef = new Task[1];
        taskRef[0] = world.scheduler().scheduleTask(() -> {
            if (closed.get() || mob.isDead() || mob.getInstance() != world) {
                if (taskRef[0] != null) tasks.remove(taskRef[0]);
                return TaskSchedule.stop();
            }
            double step = Math.min(speed, range - traveled[0]);
            if (step <= 1.0e-4) {
                if (taskRef[0] != null) tasks.remove(taskRef[0]);
                return TaskSchedule.stop();
            }
            Vec next = cursor[0].add(direction.mul(step));
            SkillVisuals.line(world, cursor[0], next, 0.45, trail);
            for (Player player : eligiblePlayers(world)) {
                Vec center = player.getPosition().asVec().add(0, 0.9, 0);
                if (center.distanceSquared(next) <= hitRadius * hitRadius) {
                    player.damage(Damage.fromEntity(mob, rawDamage));
                    SkillVisuals.cloud(world, center, hitFx, new Vec(0.3, 0.3, 0.3), 0.05f, 8);
                    if (taskRef[0] != null) tasks.remove(taskRef[0]);
                    return TaskSchedule.stop();
                }
            }
            cursor[0] = next;
            traveled[0] += step;
            if (traveled[0] >= range - 1.0e-4) {
                if (taskRef[0] != null) tasks.remove(taskRef[0]);
                return TaskSchedule.stop();
            }
            return TaskSchedule.tick(1);
        }, TaskSchedule.nextTick());
        tasks.add(taskRef[0]);
    }

    private void handleTelegraph(Instance world, JsonObject cmd) {
        String shape = ScriptCommandCodec.string(cmd, "shape", "circle").toLowerCase(Locale.ROOT);
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), mob.getPosition().asVec());
        Vec direction = ScriptCommandCodec.normalizeOrDefault(
                ScriptCommandCodec.jsonToVec(cmd.get("direction"), mob.getPosition().direction()),
                new Vec(0, 0, 1));
        double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 3.5), 0.3, 32.0);
        double length = Math.clamp(ScriptCommandCodec.number(cmd, "length", 8.0), 0.5, 48.0);
        double angle = Math.clamp(ScriptCommandCodec.number(cmd, "angle", 60.0), 5.0, 360.0);
        int durationTicks = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 20), 2, 200);
        Particle particle = ScriptCommandCodec.resolveParticle(ScriptCommandCodec.string(cmd, "particle", "flame"));

        int interval = 4;
        int[] remaining = { Math.max(1, durationTicks / interval) };
        Task[] taskRef = new Task[1];
        taskRef[0] = world.scheduler().scheduleTask(() -> {
            if (closed.get() || mob.isDead() || mob.getInstance() != world || remaining[0]-- <= 0) {
                if (taskRef[0] != null) tasks.remove(taskRef[0]);
                return TaskSchedule.stop();
            }
            switch (shape) {
                case "line" -> SkillVisuals.line(world, origin.add(0, 0.15, 0),
                        origin.add(ScriptCommandCodec.normalizeOrDefault(direction.withY(0), new Vec(0, 0, 1)).mul(length)).add(0, 0.15, 0),
                        0.5, particle);
                case "cone" -> {
                    Vec flatDir = ScriptCommandCodec.normalizeOrDefault(direction.withY(0), new Vec(0, 0, 1));
                    SkillVisuals.arc(world, origin.add(0, 0.15, 0), flatDir, ScriptCommandCodec.rightVector(flatDir),
                            radius, -angle / 2.0, angle / 2.0, 18, particle);
                }
                default -> SkillVisuals.ring(world, origin.add(0, 0.15, 0), radius, 24, particle);
            }
            return TaskSchedule.tick(interval);
        }, TaskSchedule.nextTick());
        tasks.add(taskRef[0]);
    }

    private void handleParticle(Instance world, JsonObject cmd) {
        String pattern = ScriptCommandCodec.string(cmd, "pattern", "point").toLowerCase(Locale.ROOT);
        Particle particle = ScriptCommandCodec.resolveParticle(ScriptCommandCodec.string(cmd, "particle", "crit"));
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), mob.getPosition().asVec());
        switch (pattern) {
            case "cloud" -> SkillVisuals.cloud(world, origin, particle,
                    ScriptCommandCodec.jsonToVec(cmd.get("spread"), new Vec(0.3, 0.3, 0.3)),
                    (float) Math.clamp(ScriptCommandCodec.number(cmd, "speed", 0.05), 0.0, 5.0),
                    Math.clamp(ScriptCommandCodec.integer(cmd, "count", 10), 1, 100));
            case "ring" -> SkillVisuals.ring(world, origin,
                    Math.clamp(ScriptCommandCodec.number(cmd, "radius", 3.0), 0.2, 32.0),
                    Math.clamp(ScriptCommandCodec.integer(cmd, "points", 20), 4, 96), particle);
            case "line" -> SkillVisuals.line(world, origin,
                    ScriptCommandCodec.jsonToVec(cmd.get("end"), origin.add(mob.getPosition().direction().mul(6.0))),
                    Math.clamp(ScriptCommandCodec.number(cmd, "spacing", 0.4), 0.1, 4.0), particle);
            case "arc" -> {
                Vec dir = ScriptCommandCodec.normalizeOrDefault(
                        ScriptCommandCodec.jsonToVec(cmd.get("direction"), mob.getPosition().direction()),
                        new Vec(0, 0, 1));
                SkillVisuals.arc(world, origin, dir, ScriptCommandCodec.rightVector(dir),
                        Math.clamp(ScriptCommandCodec.number(cmd, "radius", 3.0), 0.2, 32.0),
                        ScriptCommandCodec.number(cmd, "startAngle", -45.0),
                        ScriptCommandCodec.number(cmd, "endAngle", 45.0),
                        Math.clamp(ScriptCommandCodec.integer(cmd, "points", 16), 3, 64), particle);
            }
            default -> SkillVisuals.point(world, origin, particle);
        }
    }

    private void handleSound(Instance world, JsonObject cmd) {
        String sound = ScriptCommandCodec.string(cmd, "sound", "");
        if (sound.isBlank()) return;
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), mob.getPosition().asVec());
        SkillVisuals.sound(world, origin, sound,
                (float) Math.clamp(ScriptCommandCodec.number(cmd, "volume", 1.0), 0.0, 4.0),
                (float) Math.clamp(ScriptCommandCodec.number(cmd, "pitch", 1.0), 0.2, 2.5));
    }

    private void handleAnnounce(Instance world, JsonObject cmd) {
        String message = ScriptCommandCodec.string(cmd, "message", "");
        if (message.isBlank()) return;
        double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 32.0), 1.0, 128.0);
        Vec origin = mob.getPosition().asVec();
        Component text = Component.text(message, NamedTextColor.GOLD);
        for (Player player : world.getPlayers()) {
            if (player.getPosition().distanceSquared(origin) <= radius * radius) {
                player.sendMessage(text);
            }
        }
    }

    private void handleBossBar(Instance world, JsonObject cmd) {
        String action = ScriptCommandCodec.string(cmd, "action", "show").toLowerCase(Locale.ROOT);
        if ("clear".equals(action)) {
            clearBossBar();
            return;
        }
        String title = ScriptCommandCodec.string(cmd, "title", scriptId);
        float progress = (float) Math.clamp(ScriptCommandCodec.number(cmd, "progress", healthRatio()), 0.0, 1.0);
        BossBar.Color color = parseBossBarColor(ScriptCommandCodec.string(cmd, "color", "purple"));
        double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 48.0), 4.0, 128.0);

        if (activeBossBar == null) {
            activeBossBar = BossBar.bossBar(Component.text(title), progress, color, BossBar.Overlay.PROGRESS);
        } else {
            activeBossBar.name(Component.text(title));
            activeBossBar.progress(progress);
            activeBossBar.color(color);
        }

        Vec origin = mob.getPosition().asVec();
        Set<Player> nextViewers = new HashSet<>();
        for (Player player : world.getPlayers()) {
            if (player.isOnline() && player.getPosition().distanceSquared(origin) <= radius * radius) {
                nextViewers.add(player);
                if (bossBarViewers.add(player)) {
                    player.showBossBar(activeBossBar);
                }
            }
        }
        bossBarViewers.removeIf(viewer -> {
            if (!nextViewers.contains(viewer)) {
                if (viewer.isOnline()) viewer.hideBossBar(activeBossBar);
                return true;
            }
            return false;
        });
    }

    private void clearBossBar() {
        if (activeBossBar == null) return;
        for (Player viewer : bossBarViewers) {
            if (viewer.isOnline()) viewer.hideBossBar(activeBossBar);
        }
        bossBarViewers.clear();
        if (MinecraftServer.getBossBarManager() != null) {
            MinecraftServer.getBossBarManager().destroyBossBar(activeBossBar);
        }
        activeBossBar = null;
    }

    private static BossBar.Color parseBossBarColor(String raw) {
        return switch (raw.strip().toLowerCase(Locale.ROOT)) {
            case "pink" -> BossBar.Color.PINK;
            case "blue" -> BossBar.Color.BLUE;
            case "red" -> BossBar.Color.RED;
            case "green" -> BossBar.Color.GREEN;
            case "yellow" -> BossBar.Color.YELLOW;
            case "white" -> BossBar.Color.WHITE;
            default -> BossBar.Color.PURPLE;
        };
    }

    private void handleSpawnMob(Instance world, JsonObject cmd) {
        if (minionSpawner == null || closed.get()) return;
        String targetMobId = ScriptCommandCodec.string(cmd, "mobId", "");
        if (targetMobId.isBlank()) return;
        int maxCount = Math.clamp(ScriptCommandCodec.integer(cmd, "maxCount", 4), 1, MAX_SPAWNED_MINIONS);
        spawnedMinions.removeIf(entity -> entity == null || entity.isRemoved()
                || (entity instanceof CombatMob cm && cm.isDead()));
        if (spawnedMinions.size() + pendingMinionSpawns.get() >= maxCount) return;
        pendingMinionSpawns.incrementAndGet();
        Vec pos = ScriptCommandCodec.jsonToVec(cmd.get("position"), mob.getPosition().asVec());
        minionSpawner.spawn(world, targetMobId, new Pos(pos.x(), pos.y(), pos.z()))
                .whenComplete((entity, error) -> {
                    try {
                        if (entity == null || error != null) return;
                        if (closed.get() || mob.isDead() || mob.isRemoved()) {
                            world.scheduler().scheduleNextTick(() -> {
                                if (!entity.isRemoved()) entity.remove();
                            });
                            return;
                        }
                        spawnedMinions.add(entity);
                    } finally {
                        pendingMinionSpawns.decrementAndGet();
                    }
                });
    }

    private void handleScheduleTimer(Instance world, JsonObject cmd) {
        if (!runtime.supports(kind, scriptId, "onTimer")) return;
        String timerId = ScriptCommandCodec.string(cmd, "timerId", "default");
        int delayTicks = Math.clamp(ScriptCommandCodec.integer(cmd, "delayTicks", 20), 1, 20 * 120);
        if (cmd.has("state") && cmd.get("state").isJsonObject()) {
            state = cmd.getAsJsonObject("state").deepCopy();
        }
        Task[] taskRef = new Task[1];
        taskRef[0] = world.scheduler().scheduleTask(() -> {
            if (taskRef[0] != null) tasks.remove(taskRef[0]);
            if (closed.get() || mob.isDead() || mob.getInstance() != world) return;
            dispatchHook("onTimer", buildContext(mob.getAliveTicks(), timerId, null, null, null));
        }, TaskSchedule.tick(delayTicks), TaskSchedule.stop());
        tasks.add(taskRef[0]);
    }

    private JsonObject buildContext(long tick, String timerId, Double damageAmount,
                                    UUID attackerId, Double previousHealthRatio) {
        Instance world = mob.getInstance();
        Vec origin = mob.getPosition().asVec();
        var ctx = new JsonObject();
        ctx.addProperty("mobId", scriptId);
        ctx.addProperty("entityId", mob.getUuid().toString());
        ctx.addProperty("tick", tick);
        ctx.addProperty("phase", phase);
        ctx.add("self", ScriptCommandCodec.entitySnapshot(mob, null));

        var playersArr = new JsonArray();
        Player nearest = null;
        if (world != null) {
            List<Player> players = eligiblePlayers(world);
            for (Player player : players) {
                if (nearest == null) nearest = player;
                playersArr.add(ScriptCommandCodec.entitySnapshot(player, origin));
            }
        }
        if (nearest != null) {
            ctx.add("target", ScriptCommandCodec.entitySnapshot(nearest, origin));
        }
        ctx.add("nearbyPlayers", playersArr);

        var statsObj = new JsonObject();
        mob.skillStats().forEach((k, v) -> {
            if (v != null && Double.isFinite(v)) statsObj.addProperty(k, v);
        });
        statsObj.addProperty("ATTACK", mob.attackPower());
        ctx.add("stats", statsObj);
        ctx.add("params", mob.scriptParams());

        ctx.add("state", state.deepCopy());
        if (timerId != null) ctx.addProperty("timerId", timerId);
        if (damageAmount != null) ctx.addProperty("damageAmount", damageAmount);
        if (attackerId != null) ctx.addProperty("attackerId", attackerId.toString());
        if (kind == ScriptRegistry.Kind.BOSS) {
            ctx.addProperty("healthRatio", healthRatio());
            if (previousHealthRatio != null) ctx.addProperty("previousHealthRatio", previousHealthRatio);
        }
        return ctx;
    }

    private List<Player> eligiblePlayers(Instance world) {
        Vec origin = mob.getPosition().asVec();
        return world.getPlayers().stream()
                .filter(p -> p.isOnline() && !p.isDead() && p.getGameMode() != GameMode.SPECTATOR && p.getGameMode() != GameMode.CREATIVE)
                .filter(p -> p.getPosition().distanceSquared(origin) <= PLAYER_SEARCH_RADIUS * PLAYER_SEARCH_RADIUS)
                .sorted(Comparator.comparingDouble(p -> p.getPosition().distanceSquared(origin)))
                .toList();
    }

    private Player nearestPlayer(Instance world) {
        var list = eligiblePlayers(world);
        return list.isEmpty() ? null : list.getFirst();
    }

    private static Player findPlayer(Instance world, String uuidText) {
        if (uuidText == null || uuidText.isBlank()) return null;
        try {
            UUID id = UUID.fromString(uuidText);
            return world.getPlayers().stream().filter(p -> p.getUuid().equals(id)).findFirst().orElse(null);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private double healthRatio() {
        double max = mob.maximumHealth();
        return max > 0 ? Math.clamp(mob.currentHealth() / max, 0.0, 1.0) : 0.0;
    }
}
