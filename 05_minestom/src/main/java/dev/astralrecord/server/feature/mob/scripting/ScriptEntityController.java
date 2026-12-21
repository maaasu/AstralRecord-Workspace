package dev.astralrecord.server.feature.mob.scripting;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.combat.NormalAttack;
import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.skill.effect.ScriptEntityTags;
import dev.astralrecord.server.feature.skill.effect.SkillBuffs;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;
import dev.astralrecord.server.feature.skill.scripting.engine.ScriptCommandCodec;
import dev.astralrecord.server.feature.skill.scripting.engine.ScriptDisplayVisuals;
import dev.astralrecord.server.infrastructure.perf.Perf;
import dev.astralrecord.server.infrastructure.perf.PerfSection;
import dev.astralrecord.server.infrastructure.scripting.DynamicContentRuntime;
import dev.astralrecord.server.infrastructure.scripting.ScriptRegistry;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.BlockVec;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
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
    private static final int MAX_COMMANDS = 128;
    private static final int MAX_SPAWNED_MINIONS = 16;
    private static final int MAX_ARENA_BLOCKS = 256;
    private static final PerfSection PERF_PROJECTILE = Perf.section("mob.script.projectile");
    private static final PerfSection PERF_ZONE = Perf.section("mob.script.zone");
    private static final PerfSection PERF_ARENA_BLOCK = Perf.section("mob.script.arena_block");
    private static final PerfSection PERF_TIMER = Perf.section("mob.script.timer");

    private final CombatMob mob;
    private final DynamicContentRuntime runtime;
    private final ScriptRegistry.Kind kind;
    private final String scriptId;
    /** ティック側（文脈の組み立て・コマンド適用）とワーカー側（JS 実行）を同名の区間で計測する。 */
    private final PerfSection perfSection;
    private final MinionSpawner minionSpawner;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicBoolean inFlight = new AtomicBoolean();
    private final AtomicBoolean immuneFlag = new AtomicBoolean();
    private final AtomicInteger pendingMinionSpawns = new AtomicInteger();
    private final AtomicReference<Entity> modelDisplay = new AtomicReference<>();
    private final AtomicReference<AnimatedEntityModels.Handle> animatedModel = new AtomicReference<>();
    private final List<Task> tasks = new CopyOnWriteArrayList<>();
    private final Map<String, Task> namedTimers = new ConcurrentHashMap<>();
    private final List<Entity> trackedVisuals = new CopyOnWriteArrayList<>();
    private final List<Entity> spawnedMinions = new CopyOnWriteArrayList<>();
    private final Set<String> reportedFailedHooks = ConcurrentHashMap.newKeySet();
    private record BlockBackup(Block original, long generation) {}

    private final Map<BlockVec, BlockBackup> arenaBlockBackups = new ConcurrentHashMap<>();
    private final AtomicLong arenaBlockGen = new AtomicLong();
    private final Object hookChainLock = new Object();
    private CompletableFuture<Void> hookChain = CompletableFuture.completedFuture(null);
    private volatile Instance arenaWorld;

    private boolean started;
    private ScriptLeap leap;
    private long nextThinkTick;
    private long nextBossBarPruneTick;
    private double bossBarRadius = 48.0;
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
        this.perfSection = Perf.scriptSection(kind.name().toLowerCase(java.util.Locale.ROOT), scriptId);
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
        AnimatedEntityModels.Handle anim = animatedModel.get();
        if (anim != null) {
            anim.triggerHurt(mob.getAliveTicks());
        }
        mob.scheduler().scheduleNextTick(() -> notifyDamaged(amount, attackerId));
    }

    @Override
    public void tick(long tick) {
        long perfStarted = perfSection.start();
        try {
            tickScript(tick);
        } finally {
            perfSection.stop(perfStarted);
        }
    }

    private void tickScript(long tick) {
        if (closed.get() || mob.isDead() || mob.isRemoved() || mob.getInstance() == null) return;
        if (leap != null) tickLeap(tick);
        // 行動不能時は予告中の攻撃だけを取り消し、進行や演出のタイマーは残す（無敵フェーズ中は維持）。
        if (!immuneFlag.get() && attackBlocked()) {
            for (String attackTimer : mob.scriptTelegraphTimers()) {
                cancelTimer(attackTimer);
            }
        }
        if (!started) {
            started = true;
            arenaWorld = mob.getInstance();
            nextThinkTick = tick + THINK_INTERVAL_TICKS;
            nextBossBarPruneTick = tick + 20;
            dispatchHook("onStart", () -> buildContext(tick, null, null, null, null, null));
            return;
        }
        if (activeBossBar != null && tick >= nextBossBarPruneTick) {
            nextBossBarPruneTick = tick + 20;
            pruneBossBarViewers(mob.getInstance());
        }
        double currentRatio = healthRatio();
        if (Math.abs(currentRatio - lastHealthRatio) >= 0.01) {
            double previous = lastHealthRatio;
            lastHealthRatio = currentRatio;
            if (runtime.supports(kind, scriptId, "onHealthChanged")) {
                dispatchHook("onHealthChanged", () -> buildContext(tick, null, null, null, previous, null));
            }
        }
        if (tick >= nextThinkTick && !attackBlocked() && inFlight.compareAndSet(false, true)) {
            nextThinkTick = tick + THINK_INTERVAL_TICKS;
            dispatchHook("onThink", () -> buildContext(tick, null, null, null, null, null), true);
        }
    }

    /** Mob は移動阻害全般、Boss は STUN 中のみ行動・攻撃予告を停止し、onThink とキャンセル条件を一致させる。 */
    private boolean attackBlocked() {
        return kind == ScriptRegistry.Kind.BOSS
                ? SkillConditions.stunned(mob)
                : SkillConditions.movementBlocked(mob);
    }

    public void notifyDamaged(double amount, UUID attackerId) {
        if (closed.get() || mob.isDead() || mob.getInstance() == null) return;
        if (!runtime.supports(kind, scriptId, "onDamaged")) return;
        dispatchHook("onDamaged", () -> buildContext(mob.getAliveTicks(), null, amount, attackerId, null, null));
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        immuneFlag.set(false);
        for (Task task : tasks) {
            if (task != null && task.isAlive()) task.cancel();
        }
        tasks.clear();
        for (Task t : namedTimers.values()) {
            if (t != null && t.isAlive()) t.cancel();
        }
        namedTimers.clear();
        AnimatedEntityModels.Handle anim = animatedModel.getAndSet(null);
        if (anim != null) anim.close();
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
        restoreAllArenaBlocks();
        clearBossBar();
        Instance world = mob.getInstance() != null ? mob.getInstance() : arenaWorld;
        if (world != null && runtime.supports(kind, scriptId, "onEnd")) {
            JsonObject endCtx = buildContext(mob.getAliveTicks(), null, null, null, null, null);
            runtime.invokeAsync(kind, scriptId, "onEnd", endCtx).whenComplete((resultOpt, err) -> {
                if (err != null) {
                    ServerExceptions.report("ScriptEntityController#close(" + scriptId + "/onEnd)", err);
                    return;
                }
                if (resultOpt == null || resultOpt.isEmpty()) return;
                JsonArray cmds = ScriptCommandCodec.array(resultOpt.get(), "commands");
                if (cmds.isEmpty()) return;
                world.scheduler().scheduleNextTick(() -> applyTerminalCommands(world, cmds));
            });
        }
    }

    private void applyTerminalCommands(Instance world, JsonArray commands) {
        int limit = Math.min(commands.size(), 32);
        for (int i = 0; i < limit; i++) {
            JsonElement el = commands.get(i);
            if (!(el instanceof JsonObject cmd)) continue;
            String type = ScriptCommandCodec.string(cmd, "type", "");
            switch (type) {
                case "announce" -> handleAnnounce(world, cmd);
                case "title" -> ScriptCommandCodec.sendTitle(nearbyPlayersForUi(world, cmd), cmd);
                case "actionBar" -> ScriptCommandCodec.sendActionBar(nearbyPlayersForUi(world, cmd), cmd);
                case "sound" -> handleSound(world, cmd);
                case "particle" -> ScriptCommandCodec.renderParticle(
                        world, cmd, mob.getPosition().asVec().add(0, 1.0, 0), mob.getPosition().direction());
                case "spawnDisplay" -> ScriptDisplayVisuals.spawnDisplay(
                        world, cmd, mob.getPosition().asVec().add(0, 1.0, 0),
                        mob.getPosition().yaw(), null, null);
                case "playSprite" -> ScriptDisplayVisuals.playSprite(
                        world, cmd, mob.getPosition().asVec().add(0, 1.0, 0), null, null);
                default -> { }
            }
        }
    }

    private void restoreAllArenaBlocks() {
        Instance world = arenaWorld != null ? arenaWorld : mob.getInstance();
        if (world == null || arenaBlockBackups.isEmpty()) {
            arenaBlockBackups.clear();
            return;
        }
        var snapshot = List.copyOf(arenaBlockBackups.entrySet());
        arenaBlockBackups.clear();
        for (var entry : snapshot) {
            BlockVec pos = entry.getKey();
            if (world.isChunkLoaded(pos)) {
                world.setBlock(pos, entry.getValue().original());
            }
        }
    }

    private void dispatchHook(String hook, Supplier<JsonObject> payloadSupplier) {
        dispatchHook(hook, payloadSupplier, false, null);
    }

    private void dispatchHook(String hook, Supplier<JsonObject> payloadSupplier, boolean releaseInFlight) {
        dispatchHook(hook, payloadSupplier, releaseInFlight, null);
    }

    /** コントローラ単位で全フックを直列実行し、非同期完了順の逆転による state ロストアップデートを防ぐ。 */
    private boolean dispatchHook(String hook, Supplier<JsonObject> payloadSupplier,
                                 boolean releaseInFlight, JsonObject isolatedStateTarget) {
        if (!runtime.supports(kind, scriptId, hook)) {
            if (releaseInFlight) inFlight.set(false);
            return false;
        }
        synchronized (hookChainLock) {
            hookChain = hookChain.thenCompose(ignored -> {
                if (closed.get() || mob.isDead() || mob.isRemoved() || mob.getInstance() == null) {
                    if (releaseInFlight) inFlight.set(false);
                    return CompletableFuture.completedFuture(null);
                }
                CompletableFuture<Void> step = new CompletableFuture<>();
                mob.scheduler().scheduleNextTick(() -> {
                    if (closed.get() || mob.isDead() || mob.isRemoved() || mob.getInstance() == null) {
                        if (releaseInFlight) inFlight.set(false);
                        step.complete(null);
                        return;
                    }
                    try {
                        JsonObject payload = perfSection.call(payloadSupplier);
                        if (payload == null) { // 直列実行を待つ間に取り消されたタイマー
                            if (releaseInFlight) inFlight.set(false);
                            step.complete(null);
                            return;
                        }
                        runtime.invokeAsync(kind, scriptId, hook, payload).whenComplete((resultOpt, error) -> {
                            if (error != null) {
                                if (reportedFailedHooks.add(hook)) {
                                    ServerExceptions.reportAsync("ScriptEntityController#dispatchHook(" + scriptId + "/" + hook + ")", error);
                                }
                                if (releaseInFlight) inFlight.set(false);
                                step.complete(null);
                                return;
                            }
                            reportedFailedHooks.remove(hook);
                            if (resultOpt == null || resultOpt.isEmpty() || closed.get()) {
                                if (releaseInFlight) inFlight.set(false);
                                step.complete(null);
                                return;
                            }
                            JsonObject result = resultOpt.get();
                            Instance world = mob.getInstance();
                            if (world == null) {
                                if (releaseInFlight) inFlight.set(false);
                                step.complete(null);
                                return;
                            }
                            mob.scheduler().scheduleNextTick(() -> {
                                try {
                                    if (!closed.get() && !mob.isDead() && !mob.isRemoved() && mob.getInstance() == world) {
                                        perfSection.run(() -> applyResult(result, isolatedStateTarget));
                                    }
                                } finally {
                                    if (releaseInFlight) inFlight.set(false);
                                    step.complete(null);
                                }
                            });
                        });
                    } catch (RuntimeException failed) {
                        if (reportedFailedHooks.add(hook)) {
                            ServerExceptions.report("ScriptEntityController#dispatchHook(" + scriptId + "/" + hook + ")", failed);
                        }
                        if (releaseInFlight) inFlight.set(false);
                        step.complete(null);
                    }
                });
                return step;
            });
        }
        return true;
    }

    private void applyResult(JsonObject result, JsonObject isolatedStateTarget) {
        if (result.has("phase") && result.get("phase").isJsonPrimitive()) {
            phase = Math.max(1, ScriptCommandCodec.integer(result, "phase", phase));
        }
        if (result.has("state") && result.get("state").isJsonObject()) {
            JsonObject nextState = result.getAsJsonObject("state");
            if (isolatedStateTarget != null) {
                isolatedStateTarget.entrySet().clear();
                nextState.entrySet().forEach(e -> isolatedStateTarget.add(e.getKey(), e.getValue().deepCopy()));
            } else {
                state = nextState.deepCopy();
            }
        }
        JsonArray commands = ScriptCommandCodec.array(result, "commands");
        applyCommands(commands);
    }

    private void applyCommands(JsonArray commands) {
        Instance world = mob.getInstance();
        if (world == null || commands == null || commands.isEmpty()) return;
        arenaWorld = world;
        int limit = Math.min(commands.size(), MAX_COMMANDS);
        for (int i = 0; i < limit; i++) {
            if (closed.get() || mob.isDead() || mob.isRemoved()) return;
            JsonElement el = commands.get(i);
            if (!(el instanceof JsonObject cmd)) continue;
            String type = ScriptCommandCodec.string(cmd, "type", "");
            switch (type) {
                case "moveToward" -> handleMoveToward(world, cmd);
                case "lookAt" -> handleLookAt(world, cmd);
                case "planLeap", "leap" -> handleLeap(world, cmd, type.equals("planLeap"));
                case "velocity" -> handleVelocity(cmd);
                case "teleport" -> handleTeleport(world, cmd);
                case "pull" -> handlePull(world, cmd);
                case "damageArea" -> handleDamageArea(world, cmd);
                case "damageEntity" -> handleDamageEntity(world, cmd);
                case "heal" -> handleHeal(cmd);
                case "buff" -> handleBuff(world, cmd);
                case "condition" -> handleCondition(world, cmd);
                case "spawnProjectile" -> handleSpawnProjectile(world, cmd);
                case "spawnZone" -> handleSpawnZone(world, cmd);
                case "telegraph" -> handleTelegraph(world, cmd);
                case "particle" -> ScriptCommandCodec.renderParticle(
                        world, cmd, mob.getPosition().asVec().add(0, 1.0, 0), mob.getPosition().direction());
                case "sound" -> handleSound(world, cmd);
                case "announce" -> handleAnnounce(world, cmd);
                case "title" -> ScriptCommandCodec.sendTitle(nearbyPlayersForUi(world, cmd), cmd);
                case "actionBar" -> ScriptCommandCodec.sendActionBar(nearbyPlayersForUi(world, cmd), cmd);
                case "setPhase" -> phase = Math.max(1, ScriptCommandCodec.integer(cmd, "phase", phase));
                case "scheduleTimer" -> handleScheduleTimer(world, cmd);
                case "cancelTimer" -> cancelTimer(ScriptCommandCodec.string(cmd, "timerId", ""));
                case "spawnDisplay" -> ScriptDisplayVisuals.spawnDisplay(
                        world, cmd, mob.getPosition().asVec().add(0, 1.0, 0),
                        mob.getPosition().yaw(), trackedVisuals, tasks);
                case "playSprite" -> ScriptDisplayVisuals.playSprite(
                        world, cmd, mob.getPosition().asVec().add(0, 1.0, 0),
                        trackedVisuals, tasks);
                case "setEntityModel" -> {
                    if (ScriptCommandCodec.bool(cmd, "animated", false)
                            || "animated".equalsIgnoreCase(ScriptCommandCodec.string(cmd, "mode", ""))) {
                        AnimatedEntityModels.attachOrUpdate(mob, cmd, animatedModel, trackedVisuals);
                    } else if (ScriptCommandCodec.bool(cmd, "clear", false)) {
                        AnimatedEntityModels.Handle prev = animatedModel.getAndSet(null);
                        if (prev != null) prev.close();
                        ScriptDisplayVisuals.applyEntityModel(mob, cmd, modelDisplay, trackedVisuals);
                    } else {
                        ScriptDisplayVisuals.applyEntityModel(mob, cmd, modelDisplay, trackedVisuals);
                    }
                }
                case "setEntityPose" -> {
                    AnimatedEntityModels.Handle anim = animatedModel.get();
                    if (anim != null) {
                        String pose = ScriptCommandCodec.string(cmd, "pose", "");
                        int dur = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 20), 0, 20 * 60);
                        anim.setPose(pose, dur, mob.getAliveTicks());
                    }
                }
                case "setImmune" -> immuneFlag.set(ScriptCommandCodec.bool(cmd, "immune", false));
                case "bossBar" -> handleBossBar(world, cmd);
                case "spawnMob" -> handleSpawnMob(world, cmd);
                case "setArenaBlock" -> handleSetArenaBlock(world, cmd);
                case "crowdControl" -> handleCrowdControl(world, cmd);
                case "setTag" -> handleTagCommand(world, cmd, "set");
                case "addStack" -> handleTagCommand(world, cmd, "add");
                case "consumeStack" -> handleTagCommand(world, cmd, "consume");
                case "clearTag" -> handleTagCommand(world, cmd, "clear");
                default -> { }
            }
        }
    }

    private void handleCrowdControl(Instance world, JsonObject cmd) {
        String kind = ScriptCommandCodec.string(cmd, "kind", "");
        if (kind.isBlank()) return;
        long duration = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 40), 1, 20 * 30);
        double chance = Math.clamp(ScriptCommandCodec.number(cmd, "chance", 100.0), 0.0, 100.0);
        String targetId = ScriptCommandCodec.string(cmd, "targetId", "");
        if (!targetId.isBlank()) {
            Player target = findPlayer(world, targetId);
            if (target != null) ScriptCommandCodec.applyCrowdControl(target, kind, duration, chance);
            return;
        }
        double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 5.0), 0.5, 48.0);
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), mob.getPosition().asVec());
        for (Player player : eligiblePlayers(world)) {
            if (player.getPosition().distanceSquared(origin) <= radius * radius) {
                ScriptCommandCodec.applyCrowdControl(player, kind, duration, chance);
            }
        }
    }

    private void handleTagCommand(Instance world, JsonObject cmd, String op) {
        String key = ScriptCommandCodec.string(cmd, "key", "");
        if (key.isBlank()) return;
        String targetMode = ScriptCommandCodec.string(cmd, "target", "self").toLowerCase(Locale.ROOT);
        List<LivingEntity> targets = switch (targetMode) {
            case "entity" -> {
                Player target = findPlayer(world, ScriptCommandCodec.string(cmd, "targetId", ""));
                yield target == null ? List.of() : List.of(target);
            }
            case "enemiesradius" -> {
                Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), mob.getPosition().asVec());
                double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 8.0), 0.5, 48.0);
                List<LivingEntity> list = new ArrayList<>();
                for (Player p : eligiblePlayers(world)) {
                    if (p.getPosition().distanceSquared(origin) <= radius * radius) list.add(p);
                }
                yield list;
            }
            default -> List.of(mob);
        };
        for (LivingEntity target : targets) {
            switch (op) {
                case "set" -> ScriptEntityTags.set(target, key,
                        ScriptCommandCodec.number(cmd, "value", 1.0),
                        Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 0), 0, 20 * 3600));
                case "add" -> ScriptEntityTags.add(target, key,
                        ScriptCommandCodec.number(cmd, "delta", 1.0),
                        ScriptCommandCodec.number(cmd, "max", 0.0),
                        Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 0), 0, 20 * 3600));
                case "consume" -> ScriptEntityTags.consume(target, key,
                        ScriptCommandCodec.number(cmd, "amount", 0.0));
                case "clear" -> ScriptEntityTags.clear(target, key);
                default -> { }
            }
        }
    }

    private Collection<Player> nearbyPlayersForUi(Instance world, JsonObject cmd) {
        double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 40.0), 1.0, 128.0);
        Vec origin = mob.getPosition().asVec();
        var list = new ArrayList<Player>();
        for (Player player : world.getPlayers()) {
            if (player.isOnline() && player.getPosition().distanceSquared(origin) <= radius * radius) {
                list.add(player);
            }
        }
        return list;
    }

    private void handleMoveToward(Instance world, JsonObject cmd) {
        if (SkillConditions.movementBlocked(mob)) return;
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
        Vec step = delta.normalize().mul(speed * 20.0);
        mob.setVelocity(new Vec(step.x(), mob.getVelocity().y(), step.z()));
        mob.lookAt(destination.add(0, 1.0, 0));
    }

    private void handleLookAt(Instance world, JsonObject cmd) {
        Vec targetPos = ScriptCommandCodec.jsonToVec(cmd.get("position"), null);
        if (targetPos == null && cmd.has("targetId")) {
            Player target = findPlayer(world, ScriptCommandCodec.string(cmd, "targetId", ""));
            if (target != null) targetPos = target.getPosition().asVec().add(0, target.getEyeHeight(), 0);
        }
        if (targetPos == null) {
            Player nearest = nearestPlayer(world);
            if (nearest != null) targetPos = nearest.getPosition().asVec().add(0, nearest.getEyeHeight(), 0);
        }
        if (targetPos != null) mob.lookAt(targetPos);
    }

    private void handleLeap(Instance world, JsonObject cmd, boolean plan) {
        Vec position = ScriptCommandCodec.jsonToVec(cmd.get("position"), null);
        String timerId = ScriptCommandCodec.string(cmd, "timerId", "");
        int airTicks = ScriptCommandCodec.integer(cmd, "airTicks", 0);
        if (position == null || timerId.isBlank() || airTicks < 2 || airTicks > 40) return;
        if (plan) {
            Vec landing = leap != null || SkillConditions.movementBlocked(mob)
                    ? null : ScriptLeap.plan(mob, position, airTicks);
            if (landing != null) mob.setVelocity(new Vec(0, mob.getVelocity().y(), 0));
            notifyLeap(timerId, landing);
        } else if (leap == null) {
            int delay = Math.clamp(ScriptCommandCodec.integer(cmd, "delayTicks", 0), 0, 20 * 120);
            String launchTimerId = ScriptCommandCodec.string(cmd, "launchTimerId", "");
            leap = new ScriptLeap(world, position, mob.getAliveTicks() + delay, airTicks, timerId, launchTimerId);
        }
    }

    private void tickLeap(long tick) {
        ScriptLeap active = leap;
        long elapsed = tick - active.launchTick();
        if (active.world() == mob.getInstance() && !SkillConditions.movementBlocked(mob)) {
            if (elapsed < 0) return;
            if (elapsed == 0) {
                if (active.launch(mob)) {
                    if (!active.launchTimerId().isBlank()) notifyLeap(active.launchTimerId(), active.landing());
                    return;
                }
            } else if (elapsed < active.airTicks() && !mob.isOnGround()) {
                return;
            } else if (elapsed == active.airTicks() && active.landed(mob)) {
                mob.setVelocity(new Vec(0, mob.getVelocity().y(), 0));
                notifyLeap(active.timerId(), active.landing());
            }
        }
        mob.cancelScriptTelegraph(active.timerId());
        leap = null;
    }

    private void notifyLeap(String timerId, Vec landing) {
        // 通常のタイマー専用 state と異なり、計画結果を受けたときに個体の行動状態を更新する。
        dispatchHook("onTimer", () -> {
            JsonObject ctx = buildContext(mob.getAliveTicks(), timerId, null, null, null, null);
            JsonObject snapshot = ctx.getAsJsonObject("state");
            if (landing == null) snapshot.remove("landing");
            else snapshot.add("landing", ScriptCommandCodec.vecToJson(landing));
            return ctx;
        });
    }

    private void handleVelocity(JsonObject cmd) {
        if (SkillConditions.movementBlocked(mob)) return;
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
        if (SkillConditions.movementBlocked(mob)) return;
        String targetId = ScriptCommandCodec.string(cmd, "targetId", "");
        if (!targetId.isBlank()) {
            Player target = findPlayer(world, targetId);
            if (target != null) {
                double behind = Math.clamp(ScriptCommandCodec.number(cmd, "behindDistance", 1.8), 0.5, 16.0);
                Vec tPos = target.getPosition().asVec();
                Vec tDir = ScriptCommandCodec.normalizeOrDefault(target.getPosition().direction().withY(0), new Vec(0, 0, 1));
                Vec dest = tPos.sub(tDir.mul(behind));
                if (isSafeTeleport(world, dest)) {
                    mob.teleport(new Pos(dest.x(), dest.y(), dest.z()).withLookAt(tPos.add(0, target.getEyeHeight(), 0)));
                }
            }
            return;
        }
        if (cmd.has("forwardDistance")) {
            double dist = Math.clamp(ScriptCommandCodec.number(cmd, "forwardDistance", 4.0), -24.0, 24.0);
            Vec dir = ScriptCommandCodec.normalizeOrDefault(mob.getPosition().direction().withY(0), new Vec(0, 0, 1));
            Vec dest = mob.getPosition().asVec().add(dir.mul(dist));
            if (isSafeTeleport(world, dest)) {
                Pos cur = mob.getPosition();
                mob.teleport(new Pos(dest.x(), dest.y(), dest.z(), cur.yaw(), cur.pitch()));
            }
            return;
        }
        Vec targetPos = ScriptCommandCodec.jsonToVec(cmd.get("position"), null);
        if (targetPos != null && isSafeTeleport(world, targetPos)) {
            Pos cur = mob.getPosition();
            mob.teleport(new Pos(targetPos.x(), targetPos.y(), targetPos.z(), cur.yaw(), cur.pitch()));
        }
    }

    private static boolean isSafeTeleport(Instance world, Vec pos) {
        return world != null && pos != null && world.isChunkLoaded(pos)
                && !isSolidBlock(world, pos) && !isSolidBlock(world, pos.add(0, 1.0, 0));
    }

    private void handlePull(Instance world, JsonObject cmd) {
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), mob.getPosition().asVec());
        double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 8.0), 0.5, 48.0);
        double strength = Math.clamp(ScriptCommandCodec.number(cmd, "strength", 0.8), -4.0, 4.0);
        double upward = Math.clamp(ScriptCommandCodec.number(cmd, "upward", 0.25), -2.0, 3.0);
        int maxTargets = Math.clamp(ScriptCommandCodec.integer(cmd, "maxTargets", 16), 1, 64);
        int count = 0;
        for (Player player : eligiblePlayers(world)) {
            if (count >= maxTargets) break;
            if (player.getPosition().distanceSquared(origin) > radius * radius) continue;
            Vec dir = ScriptCommandCodec.normalizeOrDefault(
                    origin.sub(player.getPosition().asVec()).withY(0), mob.getPosition().direction().withY(0));
            player.setVelocity(dir.mul(strength).withY(upward).mul(20.0));
            count++;
        }
    }

    private void handleDamageArea(Instance world, JsonObject cmd) {
        String shape = ScriptCommandCodec.string(cmd, "shape", "sphere").toLowerCase(Locale.ROOT);
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), mob.getPosition().asVec());
        Vec direction = ScriptCommandCodec.normalizeOrDefault(
                ScriptCommandCodec.jsonToVec(cmd.get("direction"), mob.getPosition().direction()),
                new Vec(0, 0, 1));
        boolean beamLike = "beam".equals(shape) || "ray".equals(shape);
        double padding = Math.clamp(ScriptCommandCodec.number(cmd, "padding", beamLike ? 0.5 : 1.0), 0.2, 6.0);
        double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", beamLike ? padding : 3.5), 0.25, 48.0);
        double innerRadius = Math.clamp(ScriptCommandCodec.number(cmd, "innerRadius", 0.0), 0.0, Math.max(0.0, radius - 0.1));
        double height = Math.clamp(ScriptCommandCodec.number(cmd, "height", radius), 0.3, 48.0);
        double range = Math.clamp(ScriptCommandCodec.number(cmd, "range", Math.max(radius, 6.0)), 0.4, 64.0);
        double length = Math.clamp(ScriptCommandCodec.number(cmd, "length", range), 0.4, 64.0);
        double width = Math.clamp(ScriptCommandCodec.number(cmd, "width", beamLike ? radius * 2.0 : 3.0), 0.3, 32.0);
        double angle = Math.clamp(ScriptCommandCodec.number(cmd, "angle", 60.0), 5.0, 360.0);
        double startAngle = ScriptCommandCodec.number(cmd, "startAngle", -angle / 2.0);
        double endAngle = ScriptCommandCodec.number(cmd, "endAngle", angle / 2.0);
        boolean clipBlocks = ScriptCommandCodec.bool(cmd, "clipBlocks", beamLike);
        if (clipBlocks && beamLike) {
            var hit = dev.astralrecord.server.feature.skill.effect.SkillTargeting.blockHit(
                    world, origin, direction.mul(length));
            if (hit != null) length = Math.max(0.4, origin.distance(hit.position()));
        }
        int maxTargets = Math.clamp(ScriptCommandCodec.integer(cmd, "maxTargets", 32), 1, 64);

        double ratio = Math.clamp(ScriptCommandCodec.number(cmd, "ratio", 1.0), 0.0, 50.0);
        if (ratio <= 0.0) return;
        NormalAttack.Kind attackKind = parseNormalAttackKind(ScriptCommandCodec.string(cmd, "attack", "MAGIC"));
        double knockback = Math.clamp(ScriptCommandCodec.number(cmd, "knockback", 0.0), -4.0, 4.0);
        String hitParticle = ScriptCommandCodec.string(cmd, "hitParticle", "");
        String hitSound = ScriptCommandCodec.string(cmd, "hitSound", "");

        int hitCount = 0;
        for (Player player : eligiblePlayers(world)) {
            if (hitCount >= maxTargets) break;
            if (!matchesAreaShape(shape, origin, direction, player.getPosition().asVec(),
                    radius, innerRadius, height, range, length, width, angle, startAngle, endAngle, padding)) {
                continue;
            }
            if (mob.dealScriptAttack(player, attackKind, ratio)) {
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
                    ScriptCommandCodec.safeSound(world, player.getPosition().asVec(), hitSound, 0.8f, 1.0f);
                }
            }
        }
    }

    private static boolean matchesAreaShape(
            String shape, Vec origin, Vec direction, Vec target,
            double radius, double innerRadius, double height, double range,
            double length, double width, double angle,
            double startAngle, double endAngle, double padding) {
        Vec delta = target.sub(origin);
        return switch (shape) {
            case "radius" -> Math.abs(delta.y()) <= height
                    && (delta.x() * delta.x() + delta.z() * delta.z()) <= radius * radius;
            case "ring" -> {
                double hSq = delta.x() * delta.x() + delta.z() * delta.z();
                yield Math.abs(delta.y()) <= height && hSq >= innerRadius * innerRadius && hSq <= radius * radius;
            }
            case "box" -> {
                Vec flatDir = ScriptCommandCodec.normalizeOrDefault(direction.withY(0), new Vec(0, 0, 1));
                Vec right = ScriptCommandCodec.rightVector(flatDir);
                Vec flatDelta = delta.withY(0);
                double along = flatDelta.dot(flatDir);
                double lateral = Math.abs(flatDelta.dot(right));
                yield along >= -0.25 && along <= length && lateral <= width * 0.5 && Math.abs(delta.y()) <= height;
            }
            case "rect" -> {
                Vec flatDir = ScriptCommandCodec.normalizeOrDefault(direction.withY(0), new Vec(0, 0, 1));
                Vec right = ScriptCommandCodec.rightVector(flatDir);
                Vec flatDelta = delta.withY(0);
                double along = Math.abs(flatDelta.dot(flatDir));
                double lateral = Math.abs(flatDelta.dot(right));
                yield along <= length * 0.5 && lateral <= width * 0.5 && Math.abs(delta.y()) <= height;
            }
            case "cross" -> {
                Vec flatDir = ScriptCommandCodec.normalizeOrDefault(direction.withY(0), new Vec(0, 0, 1));
                Vec right = ScriptCommandCodec.rightVector(flatDir);
                Vec flatDelta = delta.withY(0);
                double along = Math.abs(flatDelta.dot(flatDir));
                double lateral = Math.abs(flatDelta.dot(right));
                yield Math.abs(delta.y()) <= height
                        && ((along <= length * 0.5 && lateral <= width * 0.5)
                                || (lateral <= length * 0.5 && along <= width * 0.5));
            }
            case "cylinder" -> {
                double hSq = delta.x() * delta.x() + delta.z() * delta.z();
                yield hSq <= radius * radius && target.y() + 1.8 >= origin.y() && target.y() <= origin.y() + height;
            }
            case "beam", "ray" -> {
                Vec body = target.add(0, 0.9, 0);
                Vec end = origin.add(direction.mul(length));
                double beamRadius = radius > 0.0 ? radius : Math.max(0.25, padding);
                yield ScriptCommandCodec.distanceSqPointToSegment(origin, end, body) <= beamRadius * beamRadius;
            }
            case "cuboid", "box3d" -> {
                Vec body = target.add(0, 0.9, 0);
                Vec delta3 = body.sub(origin);
                Vec ref = Math.abs(direction.y()) > 0.95 ? new Vec(0, 0, 1) : new Vec(0, 1, 0);
                Vec right = ScriptCommandCodec.normalizeOrDefault(direction.cross(ref), new Vec(1, 0, 0));
                Vec up = right.cross(direction).normalize();
                double along = delta3.dot(direction);
                double lateral = Math.abs(delta3.dot(right));
                double vertical = Math.abs(delta3.dot(up));
                yield along >= 0 && along <= length && lateral <= width * 0.5 && vertical <= height * 0.5;
            }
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
            default -> {
                Vec bodyDelta = target.add(0, 0.9, 0).sub(origin);
                yield Math.min(delta.lengthSquared(), bodyDelta.lengthSquared()) <= radius * radius;
            }
        };
    }

    private void handleDamageEntity(Instance world, JsonObject cmd) {
        Player target = findPlayer(world, ScriptCommandCodec.string(cmd, "targetId", ""));
        if (target == null || !target.isOnline() || target.isDead()
                || target.getGameMode() == GameMode.SPECTATOR || target.getGameMode() == GameMode.CREATIVE) return;
        double ratio = Math.clamp(ScriptCommandCodec.number(cmd, "ratio", 1.0), 0.0, 50.0);
        if (ratio <= 0.0) return;
        NormalAttack.Kind attackKind = parseNormalAttackKind(ScriptCommandCodec.string(cmd, "attack", "MAGIC"));
        double knockback = Math.clamp(ScriptCommandCodec.number(cmd, "knockback", 0.0), -4.0, 4.0);
        if (mob.dealScriptAttack(target, attackKind, ratio)) {
            if (Math.abs(knockback) > 1.0e-4) {
                Vec push = ScriptCommandCodec.normalizeOrDefault(
                        target.getPosition().asVec().sub(mob.getPosition().asVec()).withY(0),
                        mob.getPosition().direction().withY(0));
                target.setVelocity(push.mul(knockback).withY(0.25).mul(20.0));
            }
            String hitParticle = ScriptCommandCodec.string(cmd, "hitParticle", "");
            if (!hitParticle.isBlank()) {
                SkillVisuals.cloud(world, target.getPosition().asVec().add(0, 1.0, 0),
                        ScriptCommandCodec.resolveParticle(hitParticle), new Vec(0.3, 0.3, 0.3), 0.05f, 8);
            }
            String hitSound = ScriptCommandCodec.string(cmd, "hitSound", "");
            if (!hitSound.isBlank()) {
                ScriptCommandCodec.safeSound(world, target.getPosition().asVec(), hitSound, 0.8f, 1.0f);
            }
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

    private void handleBuff(Instance world, JsonObject cmd) {
        String targetMode = ScriptCommandCodec.string(cmd, "target", "self").toLowerCase(Locale.ROOT);
        String buffId = ScriptCommandCodec.string(cmd, "buffId", "ts_mob_buff");
        long duration = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 60), 1, 20 * 600);
        boolean negative = ScriptCommandCodec.bool(cmd, "negative", false);
        List<SkillBuffs.Modifier> modifiers = ScriptCommandCodec.parseModifiers(ScriptCommandCodec.array(cmd, "modifiers"));
        if (modifiers.isEmpty()) return;

        switch (targetMode) {
            case "entity" -> {
                Player target = findPlayer(world, ScriptCommandCodec.string(cmd, "targetId", ""));
                if (target != null) SkillBuffs.apply(target, buffId, duration, modifiers, negative);
            }
            case "enemiesradius" -> {
                Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), mob.getPosition().asVec());
                double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 6.0), 0.5, 48.0);
                for (Player player : eligiblePlayers(world)) {
                    if (player.getPosition().distanceSquared(origin) <= radius * radius) {
                        SkillBuffs.apply(player, buffId, duration, modifiers, true);
                    }
                }
            }
            default -> SkillBuffs.apply(mob, buffId, duration, modifiers, negative);
        }
    }

    private void handleCondition(Instance world, JsonObject cmd) {
        SkillConditions.Type type = ScriptCommandCodec.parseCondition(ScriptCommandCodec.string(cmd, "condition", ""));
        if (type == null) return;
        long duration = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 60), 1, 20 * 300);
        double chance = Math.clamp(ScriptCommandCodec.number(cmd, "chance", 100.0), 0.0, 100.0);
        double power = Math.clamp(ScriptCommandCodec.number(cmd, "power", 1.0), 0.0, 10.0);
        String targetId = ScriptCommandCodec.string(cmd, "targetId", "");
        if (!targetId.isBlank()) {
            Player target = findPlayer(world, targetId);
            if (target != null) applyMobCondition(world, target, type, chance, duration, power);
            return;
        }
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), mob.getPosition().asVec());
        double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 5.0), 0.5, 48.0);
        for (Player player : eligiblePlayers(world)) {
            if (player.getPosition().distanceSquared(origin) <= radius * radius) {
                applyMobCondition(world, player, type, chance, duration, power);
            }
        }
    }

    private void applyMobCondition(Instance world, Player target, SkillConditions.Type type,
                                   double chance, long duration, double power) {
        SkillConditions.applyMobMagic(mob, target, type, chance, duration, mob.scriptConditionTargetStats(target));
    }

    private static NormalAttack.Kind parseNormalAttackKind(String raw) {
        if (raw == null) return NormalAttack.Kind.MAGIC;
        return switch (raw.toUpperCase(Locale.ROOT)) {
            case "MELEE" -> NormalAttack.Kind.MELEE;
            case "RANGED" -> NormalAttack.Kind.RANGED;
            default -> NormalAttack.Kind.MAGIC;
        };
    }

    private void handleSpawnProjectile(Instance world, JsonObject cmd) {
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"),
                mob.getPosition().asVec().add(0, mob.getEyeHeight(), 0));
        Vec initialDir = ScriptCommandCodec.normalizeOrDefault(
                ScriptCommandCodec.jsonToVec(cmd.get("direction"), mob.getPosition().direction()),
                new Vec(0, 0, 1));
        double speed = Math.clamp(ScriptCommandCodec.number(cmd, "speed", 1.1), 0.2, 5.0);
        double range = Math.clamp(ScriptCommandCodec.number(cmd, "range", 18.0), 1.0, 64.0);
        double hitRadius = Math.clamp(ScriptCommandCodec.number(cmd, "hitRadius", 0.75), 0.2, 3.0);
        boolean piercing = ScriptCommandCodec.bool(cmd, "piercing", false);
        int maxHits = Math.clamp(ScriptCommandCodec.integer(cmd, "maxHits", piercing ? 8 : 1), 1, 32);
        double homingStrength = Math.clamp(ScriptCommandCodec.number(cmd, "homingStrength", 0.0), 0.0, 1.0);
        double homingRange = Math.clamp(ScriptCommandCodec.number(cmd, "homingRange", 16.0), 1.0, 48.0);
        double gravity = Math.clamp(ScriptCommandCodec.number(cmd, "gravity", 0.0), -0.5, 0.5);
        int maxBounces = Math.clamp(ScriptCommandCodec.integer(cmd, "bounces", 0), 0, 8);
        double ratio = Math.clamp(ScriptCommandCodec.number(cmd, "ratio", 1.0), 0.0, 50.0);
        NormalAttack.Kind attackKind = parseNormalAttackKind(ScriptCommandCodec.string(cmd, "attack", "RANGED"));
        String itemModel = ScriptCommandCodec.string(cmd, "itemModel", "");
        String material = ScriptCommandCodec.string(cmd, "material", "minecraft:paper");
        Particle trail = ScriptCommandCodec.resolveParticle(ScriptCommandCodec.string(cmd, "trailParticle", "flame"));
        Particle hitFx = ScriptCommandCodec.resolveParticle(ScriptCommandCodec.string(cmd, "hitParticle", "explosion"));
        String onHitTag = ScriptCommandCodec.string(cmd, "onHitTag", "");

        Entity modelEntity = itemModel.isBlank() ? null
                : ScriptDisplayVisuals.spawnModelFollower(world, origin, material, itemModel, cmd.get("modelScale"), trackedVisuals);

        Set<UUID> hitPlayers = new HashSet<>();
        Vec[] cursor = { origin };
        Vec[] dirRef = { initialDir };
        double[] traveled = { 0.0 };
        int[] bouncesLeft = { maxBounces };
        Task[] taskRef = new Task[1];

        Runnable cleanup = () -> {
            if (modelEntity != null && !modelEntity.isRemoved()) modelEntity.remove();
            if (modelEntity != null) trackedVisuals.remove(modelEntity);
            if (taskRef[0] != null) tasks.remove(taskRef[0]);
        };

        taskRef[0] = world.scheduler().scheduleTask(PERF_PROJECTILE.wrapSupplier(() -> {
            if (closed.get() || mob.isDead() || mob.getInstance() != world) {
                cleanup.run();
                return TaskSchedule.stop();
            }
            double step = Math.min(speed, range - traveled[0]);
            if (step <= 1.0e-4) {
                notifyProjectileHit(onHitTag, "range", cursor[0], dirRef[0], null);
                cleanup.run();
                return TaskSchedule.stop();
            }

            Vec dir = dirRef[0];
            if (homingStrength > 1.0e-4) {
                for (Player candidate : eligiblePlayers(world)) {
                    if (hitPlayers.contains(candidate.getUuid())) continue;
                    Vec toTarget = candidate.getPosition().asVec().add(0, 0.9, 0).sub(cursor[0]);
                    if (toTarget.lengthSquared() <= homingRange * homingRange && toTarget.lengthSquared() > 1.0e-4) {
                        dir = ScriptCommandCodec.normalizeOrDefault(
                                dir.mul(1.0 - homingStrength).add(toTarget.normalize().mul(homingStrength)), dir);
                        break;
                    }
                }
            }
            if (Math.abs(gravity) > 1.0e-5) {
                dir = ScriptCommandCodec.normalizeOrDefault(dir.sub(0, gravity, 0), dir);
            }
            dirRef[0] = dir;

            Vec start = cursor[0];
            Vec next = start.add(dir.mul(step));
            var blockHit = dev.astralrecord.server.feature.skill.effect.SkillTargeting.blockHit(
                    world, start, dir.mul(step));
            Vec segEnd = blockHit != null ? blockHit.position() : next;

            for (Player player : eligiblePlayers(world)) {
                if (hitPlayers.contains(player.getUuid())) continue;
                Vec center = player.getPosition().asVec().add(0, 0.9, 0);
                if (ScriptCommandCodec.distanceSqPointToSegment(start, segEnd, center) <= hitRadius * hitRadius) {
                    hitPlayers.add(player.getUuid());
                    if (ratio > 0.0) {
                        mob.dealScriptAttack(player, attackKind, ratio);
                    }
                    SkillVisuals.line(world, start, center, 0.45, trail);
                    SkillVisuals.cloud(world, center, hitFx, new Vec(0.3, 0.3, 0.3), 0.05f, 8);
                    notifyProjectileHit(onHitTag, "entity", center, dir, player);
                    if (!piercing || hitPlayers.size() >= maxHits) {
                        cleanup.run();
                        return TaskSchedule.stop();
                    }
                }
            }

            if (!world.isChunkLoaded(next) || blockHit != null || isSolidBlock(world, next)) {
                SkillVisuals.line(world, start, segEnd, 0.45, trail);
                if (bouncesLeft[0] > 0 && world.isChunkLoaded(next)) {
                    bouncesLeft[0]--;
                    dirRef[0] = reflectDirection(world, start, segEnd, dir);
                    SkillVisuals.point(world, start, hitFx);
                    traveled[0] += Math.max(0.25, step * 0.5);
                    return TaskSchedule.tick(1);
                }
                SkillVisuals.cloud(world, segEnd, hitFx, new Vec(0.3, 0.3, 0.3), 0.05f, 8);
                notifyProjectileHit(onHitTag, "block", segEnd, dir, null);
                cleanup.run();
                return TaskSchedule.stop();
            }

            SkillVisuals.line(world, start, next, 0.45, trail);

            cursor[0] = next;
            traveled[0] += step;
            if (modelEntity != null && !modelEntity.isRemoved() && modelEntity.getInstance() == world) {
                float yaw = (float) Math.toDegrees(Math.atan2(-dir.x(), dir.z()));
                float pitch = (float) Math.toDegrees(-Math.asin(Math.clamp(dir.y(), -1.0, 1.0)));
                modelEntity.teleport(new Pos(next.x(), next.y(), next.z(), yaw, pitch));
            }
            if (traveled[0] >= range - 1.0e-4) {
                notifyProjectileHit(onHitTag, "range", next, dir, null);
                cleanup.run();
                return TaskSchedule.stop();
            }
            return TaskSchedule.tick(1);
        }), TaskSchedule.nextTick());
        tasks.add(taskRef[0]);
    }

    private void notifyProjectileHit(String tag, String reason, Vec impactPos, Vec direction, Player victim) {
        if (tag == null || tag.isBlank() || !runtime.supports(kind, scriptId, "onProjectileHit")) return;
        dispatchHook("onProjectileHit", () -> {
            JsonObject ctx = buildContext(mob.getAliveTicks(), null, null, null, null, null);
            ctx.addProperty("projectileTag", tag);
            ctx.addProperty("projectileReason", reason);
            ctx.add("impactPosition", ScriptCommandCodec.vecToJson(impactPos));
            ctx.add("impactDirection", ScriptCommandCodec.vecToJson(direction));
            if (victim != null) {
                ctx.add("hitTarget", ScriptCommandCodec.entitySnapshot(victim, impactPos));
            }
            return ctx;
        });
    }

    private void handleSpawnZone(Instance world, JsonObject cmd) {
        String zoneId = ScriptCommandCodec.string(cmd, "zoneId", "zone");
        String shape = ScriptCommandCodec.string(cmd, "shape", "circle").toLowerCase(Locale.ROOT);
        Vec initialOrigin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), mob.getPosition().asVec());
        Vec direction = ScriptCommandCodec.normalizeOrDefault(
                ScriptCommandCodec.jsonToVec(cmd.get("direction"), mob.getPosition().direction()),
                new Vec(0, 0, 1));
        double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 4.0), 0.5, 32.0);
        double innerRadius = Math.clamp(ScriptCommandCodec.number(cmd, "innerRadius", 0.0), 0.0, radius - 0.1);
        double length = Math.clamp(ScriptCommandCodec.number(cmd, "length", 8.0), 0.5, 48.0);
        double width = Math.clamp(ScriptCommandCodec.number(cmd, "width", 2.5), 0.4, 24.0);
        int durationTicks = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 80), 2, 20 * 120);
        int tickInterval = Math.clamp(ScriptCommandCodec.integer(cmd, "tickIntervalTicks", 10), 1, 20 * 10);
        boolean followCaster = ScriptCommandCodec.bool(cmd, "followCaster", false);
        Particle particle = ScriptCommandCodec.resolveParticle(cmd, "particle", "flame");
        String itemModel = ScriptCommandCodec.string(cmd, "itemModel", "");
        String material = ScriptCommandCodec.string(cmd, "material", "minecraft:paper");

        Entity modelEntity = itemModel.isBlank() ? null
                : ScriptDisplayVisuals.spawnModelFollower(world, initialOrigin, material, itemModel, cmd.get("modelScale"), trackedVisuals);

        int maxTicks = Math.max(1, durationTicks / tickInterval);
        int[] tickIndex = { 0 };
        Task[] taskRef = new Task[1];
        Runnable cleanup = () -> {
            if (modelEntity != null && !modelEntity.isRemoved()) modelEntity.remove();
            if (modelEntity != null) trackedVisuals.remove(modelEntity);
            if (taskRef[0] != null) tasks.remove(taskRef[0]);
        };

        taskRef[0] = world.scheduler().scheduleTask(PERF_ZONE.wrapSupplier(() -> {
            if (closed.get() || mob.isDead() || mob.getInstance() != world || tickIndex[0] >= maxTicks) {
                cleanup.run();
                return TaskSchedule.stop();
            }
            Vec origin = followCaster ? mob.getPosition().asVec() : initialOrigin;
            if (modelEntity != null && !modelEntity.isRemoved() && modelEntity.getInstance() == world) {
                modelEntity.teleport(new Pos(origin.x(), origin.y(), origin.z()));
            }
            String telegraphShape = "line".equals(shape) ? "box" : shape;
            ScriptCommandCodec.renderTelegraph(world, telegraphShape, origin, direction,
                    radius, innerRadius, length, width, 60.0, particle);

            if (runtime.supports(kind, scriptId, "onZoneTick")) {
                int currentIdx = tickIndex[0];
                Vec snapOrigin = origin;
                dispatchHook("onZoneTick", () -> {
                    var inZone = new JsonArray();
                    for (Player player : eligiblePlayers(world)) {
                        String matchShape = "line".equals(shape) ? "box" : "ring".equals(shape) ? "ring" : "radius";
                        if (matchesAreaShape(matchShape, snapOrigin, direction, player.getPosition().asVec(),
                                radius, innerRadius, 3.0, length, length, width, 60.0, -30.0, 30.0, 1.0)) {
                            inZone.add(ScriptCommandCodec.entitySnapshot(player, snapOrigin));
                        }
                    }
                    JsonObject ctx = buildContext(mob.getAliveTicks(), null, null, null, null, null);
                    ctx.addProperty("zoneId", zoneId);
                    ctx.add("zoneOrigin", ScriptCommandCodec.vecToJson(snapOrigin));
                    ctx.addProperty("zoneTickIndex", currentIdx);
                    ctx.add("playersInZone", inZone);
                    return ctx;
                });
            }
            tickIndex[0]++;
            return TaskSchedule.tick(tickInterval);
        }), TaskSchedule.nextTick());
        tasks.add(taskRef[0]);
    }

    private void handleTelegraph(Instance world, JsonObject cmd) {
        String shape = ScriptCommandCodec.string(cmd, "shape", "circle").toLowerCase(Locale.ROOT);
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), mob.getPosition().asVec());
        Vec direction = ScriptCommandCodec.normalizeOrDefault(
                ScriptCommandCodec.jsonToVec(cmd.get("direction"), mob.getPosition().direction()),
                new Vec(0, 0, 1));
        boolean beamLike = "beam".equals(shape) || "ray".equals(shape);
        double defaultRadius = beamLike ? 0.5 : 3.5;
        double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", defaultRadius), 0.25, 48.0);
        double innerRadius = Math.clamp(ScriptCommandCodec.number(cmd, "innerRadius", 0.0), 0.0, Math.max(0.0, radius - 0.1));
        double length = Math.clamp(ScriptCommandCodec.number(cmd, "length", 8.0), 0.4, 64.0);
        double width = Math.clamp(ScriptCommandCodec.number(cmd, "width", beamLike ? radius * 2.0 : 2.5), 0.3, 32.0);
        double height = Math.clamp(ScriptCommandCodec.number(cmd, "height", 0.0), 0.0, 48.0);
        double angle = Math.clamp(ScriptCommandCodec.number(cmd, "angle", 60.0), 5.0, 360.0);
        double startAngle = ScriptCommandCodec.number(cmd, "startAngle", -angle * 0.5);
        double endAngle = ScriptCommandCodec.number(cmd, "endAngle", angle * 0.5);
        boolean clipBlocks = ScriptCommandCodec.bool(cmd, "clipBlocks", beamLike);
        int durationTicks = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 20), 2, 200);
        Particle particle = ScriptCommandCodec.resolveParticle(cmd, "particle", "flame");
        // Mob・Boss 共通で全 2D/3D 形状を MobTelegraph（設定フィルタ・シェーダー警告付き）で描画する。
        mob.showScriptTelegraph(shape, origin, direction, radius, innerRadius, width, height, length,
                angle, startAngle, endAngle, clipBlocks, durationTicks, particle,
                ScriptCommandCodec.string(cmd, "timerId", ""));
    }

    private void handleSound(Instance world, JsonObject cmd) {
        String sound = ScriptCommandCodec.string(cmd, "sound", "");
        if (sound.isBlank()) return;
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), mob.getPosition().asVec());
        ScriptCommandCodec.safeSound(world, origin, sound,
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
        this.bossBarRadius = radius;

        if (activeBossBar == null) {
            activeBossBar = BossBar.bossBar(Component.text(title), progress, color, BossBar.Overlay.PROGRESS);
        } else {
            activeBossBar.name(Component.text(title));
            activeBossBar.progress(progress);
            activeBossBar.color(color);
        }
        pruneBossBarViewers(world);
    }

    private void pruneBossBarViewers(Instance world) {
        if (activeBossBar == null || world == null) return;
        Vec origin = mob.getPosition().asVec();
        double rSq = bossBarRadius * bossBarRadius;
        Set<Player> nextViewers = new HashSet<>();
        for (Player player : world.getPlayers()) {
            if (player.isOnline() && player.getPosition().distanceSquared(origin) <= rSq) {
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
                        if (error != null) {
                            ServerExceptions.report("ScriptEntityController#handleSpawnMob(" + targetMobId + ")", error);
                            return;
                        }
                        if (entity == null) return;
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

    private void handleSetArenaBlock(Instance world, JsonObject cmd) {
        JsonArray positions = ScriptCommandCodec.array(cmd, "positions");
        if (positions.isEmpty()) return;
        Block block = ScriptDisplayVisuals.resolveBlock(ScriptCommandCodec.string(cmd, "block", "minecraft:obsidian"));
        int durationTicks = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 0), 0, 20 * 300);

        long gen = arenaBlockGen.incrementAndGet();
        List<BlockVec> applied = new ArrayList<>();
        int count = Math.min(positions.size(), 64);
        for (int i = 0; i < count; i++) {
            if (arenaBlockBackups.size() >= MAX_ARENA_BLOCKS) break;
            Vec p = ScriptCommandCodec.jsonToVec(positions.get(i), null);
            if (p == null) continue;
            BlockVec bv = new BlockVec(p.blockX(), p.blockY(), p.blockZ());
            if (!world.isChunkLoaded(bv)) continue;
            arenaBlockBackups.compute(bv, (k, existing) ->
                    new BlockBackup(existing != null ? existing.original() : world.getBlock(bv), gen));
            world.setBlock(bv, block);
            applied.add(bv);
        }
        if (durationTicks > 0 && !applied.isEmpty()) {
            Task[] taskRef = new Task[1];
            taskRef[0] = world.scheduler().scheduleTask(PERF_ARENA_BLOCK.wrap(() -> {
                if (taskRef[0] != null) tasks.remove(taskRef[0]);
                for (BlockVec bv : applied) {
                    BlockBackup backup = arenaBlockBackups.get(bv);
                    if (backup != null && backup.generation() == gen && arenaBlockBackups.remove(bv, backup)) {
                        if (world.isChunkLoaded(bv)) {
                            world.setBlock(bv, backup.original());
                        }
                    }
                }
            }), TaskSchedule.tick(durationTicks), TaskSchedule.stop());
            tasks.add(taskRef[0]);
        }
    }

    private void handleScheduleTimer(Instance world, JsonObject cmd) {
        if (!runtime.supports(kind, scriptId, "onTimer")) return;
        String timerId = ScriptCommandCodec.string(cmd, "timerId", "default");
        int delayTicks = Math.clamp(ScriptCommandCodec.integer(cmd, "delayTicks", 20), 1, 20 * 120);
        int repeatTicks = Math.clamp(ScriptCommandCodec.integer(cmd, "repeatTicks", 0), 0, 20 * 60);
        int maxRuns = Math.clamp(ScriptCommandCodec.integer(cmd, "maxRuns", repeatTicks > 0 ? 10 : 1), 1, 60);
        JsonObject timerState = cmd.has("state") && cmd.get("state").isJsonObject()
                ? cmd.getAsJsonObject("state").deepCopy() : null;
        Task prev = namedTimers.remove(timerId);
        if (prev != null && prev.isAlive()) {
            prev.cancel();
            tasks.remove(prev);
        }
        int[] runs = { 0 };
        Task[] taskRef = new Task[1];
        taskRef[0] = world.scheduler().scheduleTask(PERF_TIMER.wrapSupplier(() -> {
            if (closed.get() || mob.isDead() || mob.getInstance() != world || runs[0] >= maxRuns) {
                tasks.remove(taskRef[0]);
                namedTimers.remove(timerId, taskRef[0]);
                return TaskSchedule.stop();
            }
            boolean last = ++runs[0] >= maxRuns || repeatTicks <= 0;
            // 満了後も先行フックでの取消・同名再予約を受け付け、最終回の実行直前にだけ登録を外す。
            boolean queued = dispatchHook("onTimer", () -> {
                boolean current = last ? namedTimers.remove(timerId, taskRef[0]) : namedTimers.get(timerId) == taskRef[0];
                if (!current || mob.getInstance() != world) return null;
                return buildContext(mob.getAliveTicks(), timerId, null, null, null, timerState);
            }, false, timerState);
            if (last || !queued || !taskRef[0].isAlive() || namedTimers.get(timerId) != taskRef[0]) {
                tasks.remove(taskRef[0]);
                if (!queued) namedTimers.remove(timerId, taskRef[0]);
                return TaskSchedule.stop();
            }
            return TaskSchedule.tick(repeatTicks);
        }), TaskSchedule.tick(delayTicks));
        tasks.add(taskRef[0]);
        namedTimers.put(timerId, taskRef[0]);
    }

    private void cancelTimer(String timerId) {
        if (timerId.isBlank()) return;
        mob.cancelScriptTelegraph(timerId);
        if (leap != null && timerId.equals(leap.timerId())) leap = null;
        Task t = namedTimers.remove(timerId);
        if (t != null) {
            if (t.isAlive()) t.cancel();
            tasks.remove(t);
        }
    }

    private JsonObject buildContext(long tick, String timerId, Double damageAmount,
                                    UUID attackerId, Double previousHealthRatio, JsonObject stateOverride) {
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

        ctx.add("state", (stateOverride != null ? stateOverride : state).deepCopy());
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

    private static boolean isSolidBlock(Instance instance, Vec point) {
        return instance.getBlock(point.blockX(), point.blockY(), point.blockZ()).solid();
    }

    private static Vec reflectDirection(Instance world, Vec start, Vec next, Vec dir) {
        boolean flipX = isSolidBlock(world, new Vec(next.x(), start.y(), start.z()));
        boolean flipY = isSolidBlock(world, new Vec(start.x(), next.y(), start.z()));
        boolean flipZ = isSolidBlock(world, new Vec(start.x(), start.y(), next.z()));
        if (!flipX && !flipY && !flipZ) flipY = true;
        return ScriptCommandCodec.normalizeOrDefault(
                new Vec(flipX ? -dir.x() : dir.x(), flipY ? -dir.y() : dir.y(), flipZ ? -dir.z() : dir.z()),
                dir.neg());
    }

    private double healthRatio() {
        double max = mob.maximumHealth();
        return max > 0 ? Math.clamp(mob.currentHealth() / max, 0.0, 1.0) : 0.0;
    }
}
