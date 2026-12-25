package dev.astralrecord.server.feature.skill.scripting.engine;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.server.feature.skill.effect.ScriptEntityTags;
import dev.astralrecord.server.feature.skill.effect.SkillBuffs;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillDefenseGuards;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillMovement;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;
import dev.astralrecord.server.infrastructure.perf.Perf;
import dev.astralrecord.server.infrastructure.perf.PerfSection;
import dev.astralrecord.server.infrastructure.scripting.DynamicContentRuntime;
import dev.astralrecord.server.infrastructure.scripting.ScriptRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.Instance;
import net.minestom.server.particle.Particle;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

/**
 * TypeScript スキル（defineSkill + onCast / onTimer / onProjectileHit / onZoneTick /
 * パッシブフック onNormalAttack / onDamaged / onDodge / onKill）を
 * Java 側の汎用プリミティブで実行するエンジン。
 */
public final class ScriptSkillExecutor {
    private static final Duration SYNC_TIMEOUT = Duration.ofMillis(450);
    private static final Duration SYNC_TIMER_TIMEOUT = Duration.ofMillis(25);
    private static final int MAX_COMMANDS_PER_INVOCATION = 128;
    private static final double NEARBY_SEARCH_RADIUS = 24.0;
    private static final int MAX_NEARBY_ENEMIES = 16;
    private static final Set<String> PASSIVE_TICK_NO_NEARBY = Set.of(
            "adventurer_meditation", "mage_blink", "swordsman_shield_activate");
    private static final PerfSection PERF_PROJECTILE = Perf.section("skill.script.projectile");
    private static final PerfSection PERF_ZONE = Perf.section("skill.script.zone");
    private static final PerfSection PERF_TIMER = Perf.section("skill.script.timer");
    private static final PerfSection PERF_TELEGRAPH = Perf.section("skill.script.telegraph");
    private static final PerfSection PERF_SUMMON = Perf.section("skill.script.summon");

    public record BeforeDamagedOutcome(
            boolean cancelDamage,
            double damageMultiplier,
            double reflectRatio,
            boolean preventDeath,
            double reviveHealthRatio,
            long cooldownOverrideTicks) {
        public static final BeforeDamagedOutcome PASS = new BeforeDamagedOutcome(false, 1.0d, 0.0d, false, 0.0d, 0L);
    }

    private record ActiveSummon(String key, Task task, Entity visual, AtomicBoolean stopped) {
        void stop() {
            stopped.set(true);
            if (task != null && task.isAlive()) task.cancel();
            if (visual != null && !visual.isRemoved()) visual.remove();
        }
    }

    private record NamedTimer(Task task, AtomicBoolean cancelled) {
        void stop() {
            cancelled.set(true);
            if (task != null && task.isAlive()) task.cancel();
        }
    }

    private final DynamicContentRuntime runtime;
    private final Map<UUID, AtomicLong> playerEpochs = new ConcurrentHashMap<>();
    private final Map<UUID, Set<Task>> playerTasks = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, NamedTimer>> playerNamedTimers = new ConcurrentHashMap<>();
    private final Map<UUID, Set<Entity>> playerVisuals = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, JsonObject>> playerPassiveStates = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, AtomicBoolean>> passiveTickInFlight = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, AtomicLong>> passiveEpochs = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, List<ActiveSummon>>> playerSummons = new ConcurrentHashMap<>();
    private final Set<String> reportedFailedHooks = ConcurrentHashMap.newKeySet();

    public ScriptSkillExecutor(DynamicContentRuntime runtime) {
        this.runtime = Objects.requireNonNull(runtime);
    }

    public boolean supports(String implementationId) {
        return supportsHook(implementationId, "onCast");
    }

    public boolean supportsHook(String implementationId, String hook) {
        return implementationId != null && hook != null
                && runtime.supports(ScriptRegistry.Kind.SKILL, implementationId, hook);
    }

    public void clearPlayer(Player player) {
        if (player == null) return;
        UUID id = player.getUuid();
        AtomicLong epoch = playerEpochs.remove(id);
        if (epoch != null) epoch.incrementAndGet();
        var tasks = playerTasks.remove(id);
        if (tasks != null) {
            for (Task t : tasks) {
                if (t != null && t.isAlive()) t.cancel();
            }
        }
        var named = playerNamedTimers.remove(id);
        if (named != null) {
            for (NamedTimer t : named.values()) {
                if (t != null) t.stop();
            }
        }
        var visuals = playerVisuals.remove(id);
        if (visuals != null) {
            for (Entity e : visuals) {
                if (e != null && !e.isRemoved()) e.remove();
            }
        }
        var summons = playerSummons.remove(id);
        if (summons != null) {
            for (List<ActiveSummon> list : summons.values()) {
                synchronized (list) {
                    for (ActiveSummon s : list) s.stop();
                    list.clear();
                }
            }
        }
        var pEpochs = passiveEpochs.remove(id);
        if (pEpochs != null) {
            for (AtomicLong passiveEpoch : pEpochs.values()) {
                passiveEpoch.incrementAndGet();
            }
        }
        passiveTickInFlight.remove(id);
        playerPassiveStates.remove(id);
    }

    private AtomicLong playerEpoch(UUID playerId) {
        return playerEpochs.computeIfAbsent(playerId, ignored -> new AtomicLong());
    }

    private void reportAsyncFailure(String skillId, String hook, Throwable error) {
        String key = skillId + "#" + hook;
        if (reportedFailedHooks.add(key)) {
            ServerExceptions.reportAsync("ScriptSkillExecutor(" + key + ")", error);
        }
    }

    private void clearAsyncFailure(String skillId, String hook) {
        reportedFailedHooks.remove(skillId + "#" + hook);
    }

    private void scheduleOnWorld(Instance world, String skillId, String hook,
                                 Runnable action, Runnable onScheduleError) {
        try {
            world.scheduler().scheduleNextTick(action);
        } catch (RuntimeException scheduleFailure) {
            reportAsyncFailure(skillId, hook, scheduleFailure);
            if (onScheduleError != null) onScheduleError.run();
        }
    }

    public SkillEffects.Execution execute(String implementationId, SkillEffects.Cast cast) {
        if (!supports(implementationId) || !cast.present()) return SkillEffects.Execution.FAILED;

        JsonObject payload = buildCastPayload(implementationId, cast);
        var resultOpt = runtime.invokeSync(ScriptRegistry.Kind.SKILL, implementationId, "onCast", payload, SYNC_TIMEOUT);
        if (resultOpt.isEmpty()) return SkillEffects.Execution.FAILED;

        JsonObject result = resultOpt.get();
        boolean accepted = ScriptCommandCodec.bool(result, "accepted", true);
        if (!accepted) return SkillEffects.Execution.FAILED;

        long cooldownOverride = Math.max(0L, ScriptCommandCodec.integer(result, "cooldownOverrideTicks", 0));
        JsonArray commands = ScriptCommandCodec.array(result, "commands");
        applyCommands(implementationId, cast, commands);
        return new SkillEffects.Execution(true, cooldownOverride);
    }

    /** パッシブスキル（onNormalAttack / onDamaged / onDodge / onKill）を非同期で実行し、次ティックで結果を適用する。 */
    public void executePassiveHook(String implementationId, String hook, SkillEffects.Cast cast,
                                   LivingEntity other, double damageAmount, boolean perfectDodge,
                                   BooleanSupplier canApply, LongConsumer onCooldownOverride) {
        if (!supportsHook(implementationId, hook) || !cast.present()) return;

        PerfSection perf = Perf.scriptSection("skill", implementationId);
        JsonObject payload = perf.call(() -> {
            JsonObject built = buildCastPayload(implementationId, cast);
            built.addProperty("event", hook);
            if (other != null) {
                built.add("target", ScriptCommandCodec.entitySnapshot(other, cast.player().getPosition().asVec()));
            }
            if (damageAmount > 0d) {
                built.addProperty("damageAmount", damageAmount);
            }
            if ("onDodge".equals(hook)) {
                built.addProperty("perfectDodge", perfectDodge);
            }
            return built;
        });

        AtomicLong epoch = playerEpoch(cast.player().getUuid());
        long expectedEpoch = epoch.get();
        Instance world = cast.instance();
        runtime.invokeAsync(ScriptRegistry.Kind.SKILL, implementationId, hook, payload).whenComplete((resultOpt, error) -> {
            if (error != null) {
                reportAsyncFailure(implementationId, hook, error);
                return;
            }
            clearAsyncFailure(implementationId, hook);
            if (resultOpt == null || resultOpt.isEmpty() || epoch.get() != expectedEpoch) return;
            JsonObject result = resultOpt.get();
            scheduleOnWorld(world, implementationId, hook, () -> {
                if (epoch.get() != expectedEpoch || !cast.present()) return;
                if (canApply != null && !canApply.getAsBoolean()) return;
                perf.run(() -> {
                    if (!ScriptCommandCodec.bool(result, "accepted", true)) return;
                    applyCommands(implementationId, cast, ScriptCommandCodec.array(result, "commands"));
                    long cd = Math.max(0L, ScriptCommandCodec.integer(result, "cooldownOverrideTicks", 0));
                    if (cd > 0L && onCooldownOverride != null) onCooldownOverride.accept(cd);
                });
            }, null);
        });
    }

    /** 被弾直前のパッシブ介入（onBeforeDamaged）を実行し、軽減・無効・反射・致死回避を返す。 */
    public BeforeDamagedOutcome executeBeforeDamaged(String implementationId, SkillEffects.Cast cast,
                                                     LivingEntity attacker, double damageAmount, boolean fatal) {
        if (!supportsHook(implementationId, "onBeforeDamaged") || !cast.present()) return BeforeDamagedOutcome.PASS;
        JsonObject payload = buildCastPayload(implementationId, cast);
        payload.addProperty("event", "onBeforeDamaged");
        payload.addProperty("damageAmount", damageAmount);
        payload.addProperty("fatal", fatal);
        if (attacker != null) {
            payload.add("target", ScriptCommandCodec.entitySnapshot(attacker, cast.player().getPosition().asVec()));
        }
        var resultOpt = runtime.invokeSync(ScriptRegistry.Kind.SKILL, implementationId, "onBeforeDamaged", payload, SYNC_TIMEOUT);
        if (resultOpt.isEmpty()) return BeforeDamagedOutcome.PASS;
        JsonObject result = resultOpt.get();
        if (!ScriptCommandCodec.bool(result, "accepted", true)) return BeforeDamagedOutcome.PASS;
        applyCommands(implementationId, cast, ScriptCommandCodec.array(result, "commands"));
        return new BeforeDamagedOutcome(
                ScriptCommandCodec.bool(result, "cancelDamage", false),
                Math.clamp(ScriptCommandCodec.number(result, "damageMultiplier", 1.0), 0.0, 10.0),
                Math.clamp(ScriptCommandCodec.number(result, "reflectRatio", 0.0), 0.0, 5.0),
                ScriptCommandCodec.bool(result, "preventDeath", false),
                Math.clamp(ScriptCommandCodec.number(result, "reviveHealthRatio", 0.0), 0.0, 1.0),
                Math.max(0L, ScriptCommandCodec.integer(result, "cooldownOverrideTicks", 0)));
    }

    /** 別アクティブスキル発動時のパッシブフック（onSkillCast）を非同期で実行し、次ティックで結果を適用する。 */
    public void executeSkillCastHook(String implementationId, SkillEffects.Cast cast,
                                     String castSkillId, String castImplementationId, String castWeaponTag,
                                     BooleanSupplier canApply, LongConsumer onCooldownOverride) {
        if (!supportsHook(implementationId, "onSkillCast") || !cast.present()) return;
        PerfSection perf = Perf.scriptSection("skill", implementationId);
        JsonObject payload = perf.call(() -> {
            JsonObject built = buildCastPayload(implementationId, cast);
            built.addProperty("event", "onSkillCast");
            built.addProperty("castSkillId", castSkillId == null ? "" : castSkillId);
            built.addProperty("castImplementationId", castImplementationId == null ? "" : castImplementationId);
            built.addProperty("castWeaponTag", castWeaponTag == null ? "" : castWeaponTag);
            return built;
        });
        AtomicLong epoch = playerEpoch(cast.player().getUuid());
        long expectedEpoch = epoch.get();
        Instance world = cast.instance();
        runtime.invokeAsync(ScriptRegistry.Kind.SKILL, implementationId, "onSkillCast", payload).whenComplete((resultOpt, error) -> {
            if (error != null) {
                reportAsyncFailure(implementationId, "onSkillCast", error);
                return;
            }
            clearAsyncFailure(implementationId, "onSkillCast");
            if (resultOpt == null || resultOpt.isEmpty() || epoch.get() != expectedEpoch) return;
            JsonObject result = resultOpt.get();
            scheduleOnWorld(world, implementationId, "onSkillCast", () -> {
                if (epoch.get() != expectedEpoch || !cast.present()) return;
                if (canApply != null && !canApply.getAsBoolean()) return;
                perf.run(() -> {
                    if (!ScriptCommandCodec.bool(result, "accepted", true)) return;
                    applyCommands(implementationId, cast, ScriptCommandCodec.array(result, "commands"));
                    long cd = Math.max(0L, ScriptCommandCodec.integer(result, "cooldownOverrideTicks", 0));
                    if (cd > 0L && onCooldownOverride != null) onCooldownOverride.accept(cd);
                });
            }, null);
        });
    }

    /** ガード／カウンター／致死回避などのトリガーから非同期で onTimer を発火する。 */
    public void invokeTriggeredTimer(String implementationId, SkillEffects.Cast cast, String timerId, JsonObject state) {
        if (!supportsHook(implementationId, "onTimer") || !cast.present() || timerId == null || timerId.isBlank()) return;
        PerfSection perf = Perf.scriptSection("skill", implementationId);
        JsonObject payload = perf.call(() -> {
            JsonObject built = buildCastPayload(implementationId, cast);
            built.addProperty("timerId", timerId);
            built.addProperty("runIndex", 0);
            built.add("state", state != null ? state.deepCopy() : new JsonObject());
            return built;
        });
        AtomicLong epoch = playerEpoch(cast.player().getUuid());
        long expectedEpoch = epoch.get();
        Instance world = cast.instance();
        runtime.invokeAsync(ScriptRegistry.Kind.SKILL, implementationId, "onTimer", payload).whenComplete((resultOpt, error) -> {
            if (error != null) {
                reportAsyncFailure(implementationId, "onTimer", error);
                return;
            }
            clearAsyncFailure(implementationId, "onTimer");
            if (resultOpt == null || resultOpt.isEmpty() || epoch.get() != expectedEpoch) return;
            JsonObject result = resultOpt.get();
            scheduleOnWorld(world, implementationId, "onTimer", () -> {
                if (epoch.get() != expectedEpoch || !cast.present()) return;
                perf.run(() -> applyCommands(implementationId, cast, ScriptCommandCodec.array(result, "commands")));
            }, null);
        });
    }

    /**
     * 状態遷移もコマンド発行も起きない待機中のパッシブ onTick 呼び出しを Java 側で早期スキップできるか判定する。
     * ペイロード生成・JSON 化・GraalJS ワーカー往復の空回しを防ぐ。
     */
    public boolean canSkipIdlePassiveTick(Player player, String implementationId,
                                          boolean sneaking, boolean casting, boolean inInputSeat) {
        if (player == null || implementationId == null) return false;
        UUID playerId = player.getUuid();
        var inFlightMap = passiveTickInFlight.get(playerId);
        if (inFlightMap != null) {
            AtomicBoolean inFlight = inFlightMap.get(implementationId);
            if (inFlight != null && inFlight.get()) return true;
        }
        var states = playerPassiveStates.get(playerId);
        JsonObject state = states == null ? null : states.get(implementationId);
        return switch (implementationId) {
            case "adventurer_meditation" -> {
                if (sneaking && !casting && !inInputSeat) yield false;
                if (state == null || state.isEmpty()) yield true;
                int startTick = (int) ScriptCommandCodec.integer(state, "startTick", -1);
                boolean active = ScriptCommandCodec.bool(state, "active", false);
                boolean completed = ScriptCommandCodec.bool(state, "completed", false);
                yield startTick < 0 && !active && !completed;
            }
            case "mage_blink" -> !sneaking && (state == null || !ScriptCommandCodec.bool(state, "wasSneaking", false));
            default -> false;
        };
    }

    /** 継続パッシブスキル（onTick）を非同期で実行し、ティックスレッドをブロックせずに次ティックで state とコマンドを適用する。 */
    public void executePassiveTick(String implementationId, SkillEffects.Cast cast, long tick,
                                   boolean sneaking, boolean casting, boolean inInputSeat,
                                   long lastAttackTick, long lastSkillCastTick, long lastDamagedTick,
                                   long lastUnsneakTick) {
        if (!supportsHook(implementationId, "onTick") || !cast.present()) return;
        UUID playerId = cast.player().getUuid();
        AtomicBoolean inFlight = passiveTickInFlight
                .computeIfAbsent(playerId, ignored -> new ConcurrentHashMap<>())
                .computeIfAbsent(implementationId, ignored -> new AtomicBoolean());
        if (!inFlight.compareAndSet(false, true)) return;

        AtomicLong epoch = playerEpoch(playerId);
        long expectedEpoch = epoch.get();
        AtomicLong passiveEpoch = passiveEpochs
                .computeIfAbsent(playerId, ignored -> new ConcurrentHashMap<>())
                .computeIfAbsent(implementationId, ignored -> new AtomicLong());
        PerfSection perf = Perf.scriptSection("skill", implementationId);
        Instance world = cast.instance();
        try {
            var states = playerPassiveStates.computeIfAbsent(playerId, ignored -> new ConcurrentHashMap<>());
            JsonObject existing = states.get(implementationId);
            final JsonObject state;
            final long expectedPassiveEpoch;
            if (existing == null) {
                // 新規有効化・再有効化時は世代を進め、遅延中の古い onDeactivate が新状態を消さないようにする。
                state = new JsonObject();
                states.put(implementationId, state);
                expectedPassiveEpoch = passiveEpoch.incrementAndGet();
            } else {
                state = existing;
                expectedPassiveEpoch = passiveEpoch.get();
            }

            boolean includeNearby = !PASSIVE_TICK_NO_NEARBY.contains(implementationId);
            JsonObject payload = perf.call(() -> {
                JsonObject built = buildCastPayload(implementationId, cast, includeNearby, includeNearby);
                if (!includeNearby) {
                    built.add("nearbyEnemies", new JsonArray());
                    built.add("nearbyAllies", new JsonArray());
                }
                built.addProperty("tick", tick);
                built.addProperty("sneaking", sneaking);
                built.addProperty("casting", casting);
                built.addProperty("inInputSeat", inInputSeat);
                built.addProperty("healingBlocked", SkillConditions.healingBlocked(cast.player()));
                built.addProperty("lastAttackTick", lastAttackTick);
                built.addProperty("lastSkillCastTick", lastSkillCastTick);
                built.addProperty("lastDamagedTick", lastDamagedTick);
                built.addProperty("lastUnsneakTick", lastUnsneakTick);
                built.add("state", state.deepCopy());
                return built;
            });

            runtime.invokeAsync(ScriptRegistry.Kind.SKILL, implementationId, "onTick", payload).whenComplete((resultOpt, error) -> {
                if (error != null) {
                    reportAsyncFailure(implementationId, "onTick", error);
                    inFlight.set(false);
                    return;
                }
                clearAsyncFailure(implementationId, "onTick");
                if (resultOpt == null || resultOpt.isEmpty()
                        || epoch.get() != expectedEpoch
                        || passiveEpoch.get() != expectedPassiveEpoch) {
                    inFlight.set(false);
                    return;
                }
                JsonObject result = resultOpt.get();
                scheduleOnWorld(world, implementationId, "onTick", () -> {
                    try {
                        if (epoch.get() != expectedEpoch
                                || passiveEpoch.get() != expectedPassiveEpoch
                                || !cast.present()) return;
                        perf.run(() -> {
                            if (result.has("state") && result.get("state").isJsonObject()) {
                                states.put(implementationId, result.getAsJsonObject("state").deepCopy());
                            }
                            applyCommands(implementationId, cast, ScriptCommandCodec.array(result, "commands"));
                        });
                    } finally {
                        inFlight.set(false);
                    }
                }, () -> inFlight.set(false));
            });
        } catch (RuntimeException failure) {
            inFlight.set(false);
            throw failure;
        }
    }

    /** パッシブスキルが非アクティブ化（枠解除・プリセット切替等）された際に状態破棄と onDeactivate を非同期で実行する。 */
    public void deactivatePassive(String implementationId, SkillEffects.Cast cast) {
        if (implementationId == null || cast == null) return;
        UUID playerId = cast.player().getUuid();
        var states = playerPassiveStates.get(playerId);
        JsonObject previousState = states == null ? null : states.remove(implementationId);
        AtomicLong passiveEpoch = passiveEpochs
                .computeIfAbsent(playerId, ignored -> new ConcurrentHashMap<>())
                .computeIfAbsent(implementationId, ignored -> new AtomicLong());
        long expectedDeactivateEpoch = passiveEpoch.incrementAndGet();
        if (!supportsHook(implementationId, "onDeactivate") || !cast.present()) return;
        PerfSection perf = Perf.scriptSection("skill", implementationId);
        JsonObject payload = perf.call(() -> {
            JsonObject built = buildCastPayload(implementationId, cast);
            built.add("state", previousState != null ? previousState.deepCopy() : new JsonObject());
            return built;
        });
        AtomicLong epoch = playerEpoch(playerId);
        long expectedEpoch = epoch.get();
        Instance world = cast.instance();
        runtime.invokeAsync(ScriptRegistry.Kind.SKILL, implementationId, "onDeactivate", payload).whenComplete((resultOpt, error) -> {
            if (error != null) {
                reportAsyncFailure(implementationId, "onDeactivate", error);
                return;
            }
            clearAsyncFailure(implementationId, "onDeactivate");
            if (resultOpt == null || resultOpt.isEmpty()
                    || epoch.get() != expectedEpoch
                    || passiveEpoch.get() != expectedDeactivateEpoch) return;
            JsonObject result = resultOpt.get();
            scheduleOnWorld(world, implementationId, "onDeactivate", () -> {
                if (epoch.get() != expectedEpoch
                        || passiveEpoch.get() != expectedDeactivateEpoch
                        || !cast.present()) return;
                perf.run(() -> applyCommands(implementationId, cast, ScriptCommandCodec.array(result, "commands")));
            }, null);
        });
    }

    private JsonObject buildCastPayload(String skillId, SkillEffects.Cast cast) {
        return buildCastPayload(skillId, cast, true, true);
    }

    private JsonObject buildCastPayload(String skillId, SkillEffects.Cast cast,
                                        boolean includeNearbyEnemies, boolean includeNearbyAllies) {
        var payload = new JsonObject();
        payload.addProperty("skillId", skillId);
        JsonObject casterObj = ScriptCommandCodec.entitySnapshot(cast.player(), null);
        casterObj.addProperty("shield", cast.resources().currentShield(cast.player()));
        casterObj.addProperty("mana", cast.resources().currentResource(cast.player(), Resource.MANA));
        casterObj.addProperty("energy", cast.resources().currentResource(cast.player(), Resource.ENERGY));
        casterObj.addProperty("manaRatio", cast.manaRatio());
        payload.add("caster", casterObj);
        payload.addProperty("skillLevel", cast.telemetry() != null ? Math.max(1, cast.telemetry().skillLevel()) : 1);
        payload.add("params", cast.params() != null ? cast.params().deepCopy() : new JsonObject());

        var statsObj = new JsonObject();
        if (cast.stats() != null) {
            cast.stats().forEach((k, v) -> {
                if (v != null && Double.isFinite(v)) statsObj.addProperty(k, v);
            });
        }
        payload.add("stats", statsObj);

        var sigilsArr = new JsonArray();
        if (cast.sigils() != null) {
            cast.sigils().forEach(sigilsArr::add);
        }
        payload.add("sigils", sigilsArr);
        var behaviorsArr = new JsonArray();
        if (cast.sigilBehaviors() != null) {
            for (var behavior : cast.sigilBehaviors()) {
                var obj = new JsonObject();
                obj.addProperty("id", behavior.id());
                obj.add("params", behavior.params().deepCopy());
                behaviorsArr.add(obj);
            }
        }
        payload.add("sigilBehaviors", behaviorsArr);
        payload.addProperty("weaponTag", cast.weaponTag() == null ? "" : cast.weaponTag());
        if (includeNearbyEnemies) {
            payload.add("nearbyEnemies", nearbyEnemies(cast));
        }
        if (includeNearbyAllies) {
            payload.add("nearbyAllies", nearbyAllies(cast));
        }
        return payload;
    }

    private JsonArray nearbyEnemies(SkillEffects.Cast cast) {
        var arr = new JsonArray();
        Vec origin = cast.player().getPosition().asVec();
        for (LivingEntity enemy : cast.targeting().sphere(cast.instance(), origin, NEARBY_SEARCH_RADIUS, MAX_NEARBY_ENEMIES, false)) {
            arr.add(ScriptCommandCodec.entitySnapshot(enemy, origin));
        }
        return arr;
    }

    private JsonArray nearbyAllies(SkillEffects.Cast cast) {
        var arr = new JsonArray();
        Vec origin = cast.player().getPosition().asVec();
        for (Player other : cast.instance().getPlayers()) {
            if (other == cast.player() || other.isDead() || !cast.resources().sameParty(cast.player(), other)) continue;
            if (other.getPosition().distanceSquared(origin) <= NEARBY_SEARCH_RADIUS * NEARBY_SEARCH_RADIUS) {
                arr.add(ScriptCommandCodec.entitySnapshot(other, origin));
            }
        }
        return arr;
    }

    private Set<Task> tasksFor(Player player) {
        return playerTasks.computeIfAbsent(player.getUuid(), ignored -> ConcurrentHashMap.newKeySet());
    }

    private Map<String, NamedTimer> namedTimersFor(Player player) {
        return playerNamedTimers.computeIfAbsent(player.getUuid(), ignored -> new ConcurrentHashMap<>());
    }

    private Set<Entity> visualsFor(Player player) {
        return playerVisuals.computeIfAbsent(player.getUuid(), ignored -> ConcurrentHashMap.newKeySet());
    }

    private void applyCommands(String skillId, SkillEffects.Cast cast, JsonArray commands) {
        if (!cast.present() || commands == null || commands.isEmpty()) return;
        int limit = Math.min(commands.size(), MAX_COMMANDS_PER_INVOCATION);
        for (int i = 0; i < limit; i++) {
            if (!cast.present()) return;
            JsonElement element = commands.get(i);
            if (!(element instanceof JsonObject cmd)) continue;
            String type = ScriptCommandCodec.string(cmd, "type", "");
            switch (type) {
                case "damageArea" -> handleDamageArea(skillId, cast, cmd);
                case "damageEntity" -> handleDamageEntity(skillId, cast, cmd);
                case "heal" -> handleHeal(cast, cmd);
                case "shield" -> handleShield(cast, cmd);
                case "buff" -> handleBuff(cast, cmd);
                case "removeBuff" -> handleRemoveBuff(cast, cmd);
                case "cleanse" -> handleCleanse(cast, cmd);
                case "condition" -> handleCondition(cast, cmd);
                case "crowdControl" -> handleCrowdControl(cast, cmd);
                case "taunt" -> handleTaunt(cast, cmd);
                case "cooldown" -> handleCooldown(cast, cmd);
                case "setTag" -> handleSetTag(cast, cmd);
                case "addStack" -> handleAddStack(cast, cmd);
                case "consumeStack" -> handleConsumeStack(cast, cmd);
                case "clearTag" -> handleClearTag(cast, cmd);
                case "setInvulnerable" -> handleSetInvulnerable(cast, cmd);
                case "setDamageGuard" -> handleSetDamageGuard(skillId, cast, cmd);
                case "removeDamageGuard" -> handleRemoveDamageGuard(cast, cmd);
                case "velocity" -> handleVelocity(cast, cmd);
                case "teleport" -> handleTeleport(cast, cmd);
                case "pull" -> handlePull(cast, cmd);
                case "spawnProjectile" -> handleSpawnProjectile(skillId, cast, cmd);
                case "spawnZone" -> handleSpawnZone(skillId, cast, cmd);
                case "spawnSummon" -> handleSpawnSummon(skillId, cast, cmd);
                case "despawnSummon" -> handleDespawnSummon(skillId, cast, cmd);
                case "particle" -> ScriptCommandCodec.renderParticle(
                        cast.instance(), cmd,
                        cast.player().getPosition().asVec().add(0, 1.0, 0),
                        cast.player().getPosition().direction());
                case "sound" -> handleSound(cast, cmd);
                case "recoverResource" -> handleRecoverResource(cast, cmd);
                case "scheduleTimer" -> handleScheduleTimer(skillId, cast, cmd);
                case "cancelTimer" -> handleCancelTimer(skillId, cast, cmd);
                case "telegraph" -> handleTelegraph(cast, cmd);
                case "spawnDisplay" -> ScriptDisplayVisuals.spawnDisplay(
                        cast.instance(), cmd, cast.player().getPosition().asVec().add(0, 1.0, 0),
                        cast.player().getPosition().yaw(), visualsFor(cast.player()), tasksFor(cast.player()));
                case "playSprite" -> ScriptDisplayVisuals.playSprite(
                        cast.instance(), cmd, cast.player().getPosition().asVec().add(0, 1.0, 0),
                        visualsFor(cast.player()), tasksFor(cast.player()));
                case "announce" -> handleAnnounce(cast, cmd);
                case "title" -> ScriptCommandCodec.sendTitle(uiRecipients(cast, cmd), cmd);
                case "actionBar" -> ScriptCommandCodec.sendActionBar(uiRecipients(cast, cmd), cmd);
                default -> { }
            }
        }
    }

    private Collection<Player> uiRecipients(SkillEffects.Cast cast, JsonObject cmd) {
        String mode = ScriptCommandCodec.string(cmd, "target", "self").toLowerCase(Locale.ROOT);
        if ("nearby".equals(mode)) {
            double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 24.0), 1.0, 128.0);
            Vec origin = cast.player().getPosition().asVec();
            var list = new ArrayList<Player>();
            for (Player other : cast.instance().getPlayers()) {
                if (other.isOnline() && other.getPosition().distanceSquared(origin) <= radius * radius) {
                    list.add(other);
                }
            }
            return list;
        }
        return List.of(cast.player());
    }

    private void handleAnnounce(SkillEffects.Cast cast, JsonObject cmd) {
        String message = ScriptCommandCodec.string(cmd, "message", "");
        if (message.isBlank()) return;
        double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 24.0), 1.0, 128.0);
        Vec origin = cast.player().getPosition().asVec();
        Component text = Component.text(message, NamedTextColor.GOLD);
        for (Player other : cast.instance().getPlayers()) {
            if (other.isOnline() && other.getPosition().distanceSquared(origin) <= radius * radius) {
                other.sendMessage(text);
            }
        }
    }

    private void handleDamageArea(String skillId, SkillEffects.Cast cast, JsonObject cmd) {
        String shape = ScriptCommandCodec.string(cmd, "shape", "sphere").toLowerCase(Locale.ROOT);
        Vec defaultOrigin = cast.player().getPosition().asVec();
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), defaultOrigin);
        Vec direction = ScriptCommandCodec.normalizeOrDefault(
                ScriptCommandCodec.jsonToVec(cmd.get("direction"), cast.player().getPosition().direction()),
                cast.forward());
        int maxTargets = Math.clamp(ScriptCommandCodec.integer(cmd, "maxTargets", 8), 1, 64);
        Set<String> excludedIds = parseIdSet(ScriptCommandCodec.array(cmd, "excludeTargetIds"));
        int queryLimit = Math.min(64, maxTargets + excludedIds.size());
        boolean requireLos = ScriptCommandCodec.bool(cmd, "requireLineOfSight", true);

        List<LivingEntity> targets = switch (shape) {
            case "radius" -> {
                double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 3.5), 0.25, 48.0);
                double height = Math.clamp(ScriptCommandCodec.number(cmd, "height", radius), 0.25, 48.0);
                yield cast.targeting().radius(cast.instance(), origin, radius, height, queryLimit, requireLos);
            }
            case "ring" -> {
                double outer = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 5.0), 0.5, 48.0);
                double inner = Math.clamp(ScriptCommandCodec.number(cmd, "innerRadius", outer * 0.5), 0.0, outer - 0.1);
                double height = Math.clamp(ScriptCommandCodec.number(cmd, "height", 3.0), 0.25, 48.0);
                yield cast.targeting().ring(cast.instance(), origin, inner, outer, height, queryLimit, requireLos);
            }
            case "box" -> {
                double length = Math.clamp(ScriptCommandCodec.number(cmd, "length",
                        ScriptCommandCodec.number(cmd, "range", 8.0)), 0.5, 64.0);
                double width = Math.clamp(ScriptCommandCodec.number(cmd, "width", 3.0), 0.4, 32.0);
                double height = Math.clamp(ScriptCommandCodec.number(cmd, "height", 3.0), 0.5, 32.0);
                yield cast.targeting().box(cast.instance(), origin, direction, length, width, height, queryLimit, requireLos);
            }
            case "rect" -> {
                double length = Math.clamp(ScriptCommandCodec.number(cmd, "length",
                        ScriptCommandCodec.number(cmd, "range", 8.0)), 0.5, 64.0);
                double width = Math.clamp(ScriptCommandCodec.number(cmd, "width", 3.0), 0.4, 32.0);
                double height = Math.clamp(ScriptCommandCodec.number(cmd, "height", 3.0), 0.5, 32.0);
                yield cast.targeting().rect(cast.instance(), origin, direction, length, width, height, queryLimit, requireLos);
            }
            case "cross" -> {
                double length = Math.clamp(ScriptCommandCodec.number(cmd, "length",
                        ScriptCommandCodec.number(cmd, "range", 10.0)), 0.6, 64.0);
                double width = Math.clamp(ScriptCommandCodec.number(cmd, "width", 2.5), 0.4, 32.0);
                double height = Math.clamp(ScriptCommandCodec.number(cmd, "height", 3.0), 0.5, 32.0);
                yield cast.targeting().cross(cast.instance(), origin, direction, length, width, height, queryLimit, requireLos);
            }
            case "cylinder" -> {
                double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 3.5), 0.25, 48.0);
                double height = Math.clamp(ScriptCommandCodec.number(cmd, "height", Math.max(2.0, radius)), 0.4, 48.0);
                yield cast.targeting().cylinder(cast.instance(), origin, radius, height, queryLimit, requireLos);
            }
            case "cuboid", "box3d" -> {
                double length = Math.clamp(ScriptCommandCodec.number(cmd, "length",
                        ScriptCommandCodec.number(cmd, "range", 8.0)), 0.4, 64.0);
                double width = Math.clamp(ScriptCommandCodec.number(cmd, "width", 2.5), 0.3, 32.0);
                double height = Math.clamp(ScriptCommandCodec.number(cmd, "height", width), 0.3, 32.0);
                yield cast.targeting().cuboid(cast.instance(), origin, direction, width, height, length, queryLimit, requireLos);
            }
            case "beam", "ray" -> {
                double range = Math.clamp(ScriptCommandCodec.number(cmd, "length",
                        ScriptCommandCodec.number(cmd, "range", 12.0)), 0.4, 64.0);
                double padding = Math.clamp(ScriptCommandCodec.number(cmd, "radius",
                        ScriptCommandCodec.number(cmd, "padding", 0.5)), 0.25, 4.0);
                Vec lineOrigin = ScriptCommandCodec.jsonToVec(cmd.get("origin"),
                        cast.player().getPosition().asVec().add(0, cast.player().getEyeHeight(), 0));
                boolean clipBlocks = ScriptCommandCodec.bool(cmd, "clipBlocks", true);
                if (clipBlocks) {
                    var hit = dev.astralrecord.server.feature.skill.effect.SkillTargeting.blockHit(
                            cast.instance(), lineOrigin, direction.mul(range));
                    if (hit != null) range = Math.max(0.4, lineOrigin.distance(hit.position()));
                }
                yield cast.targeting().line(cast.instance(), lineOrigin, direction, range, padding, requireLos)
                        .limit(queryLimit)
                        .map(hit -> hit.entity())
                        .toList();
            }
            case "cone" -> {
                double range = Math.clamp(ScriptCommandCodec.number(cmd, "range", 6.0), 0.5, 48.0);
                double angle = Math.clamp(ScriptCommandCodec.number(cmd, "angle", 60.0), 5.0, 360.0);
                Vec eye = ScriptCommandCodec.jsonToVec(cmd.get("origin"), cast.player().getPosition().asVec().add(0, cast.player().getEyeHeight(), 0));
                yield cast.targeting().cone(cast.instance(), eye, eye, direction, range, angle, queryLimit);
            }
            case "arc" -> {
                double range = Math.clamp(ScriptCommandCodec.number(cmd, "range", 4.5), 0.5, 48.0);
                double start = ScriptCommandCodec.number(cmd, "startAngle", -45.0);
                double end = ScriptCommandCodec.number(cmd, "endAngle", 45.0);
                Vec right = ScriptCommandCodec.rightVector(direction);
                yield cast.targeting().arc(cast.instance(), origin, direction, right, range, start, end, queryLimit);
            }
            case "line" -> {
                double range = Math.clamp(ScriptCommandCodec.number(cmd, "range", 12.0), 0.5, 64.0);
                double padding = Math.clamp(ScriptCommandCodec.number(cmd, "padding", 0.6), 0.1, 4.0);
                Vec lineOrigin = ScriptCommandCodec.jsonToVec(cmd.get("origin"),
                        cast.player().getPosition().asVec().add(0, cast.player().getEyeHeight(), 0));
                yield cast.targeting().line(cast.instance(), lineOrigin, direction, range, padding, requireLos)
                        .limit(queryLimit)
                        .map(hit -> hit.entity())
                        .toList();
            }
            default -> {
                double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 3.5), 0.25, 48.0);
                yield cast.targeting().sphere(cast.instance(), origin, radius, queryLimit, requireLos);
            }
        };

        SkillDamage.Attack attack = ScriptCommandCodec.parseAttack(ScriptCommandCodec.string(cmd, "attack", "MAGIC"));
        SkillDamage.Element element = ScriptCommandCodec.parseElement(ScriptCommandCodec.string(cmd, "element", "NONE"));
        double ratio = Math.clamp(ScriptCommandCodec.number(cmd, "ratio", 1.0), 0.0, 100.0);
        double defPen = Math.clamp(ScriptCommandCodec.number(cmd, "defensePenetration", 0.0), 0.0, 1.0);
        double bonusCrit = Math.clamp(ScriptCommandCodec.number(cmd, "bonusCritRate", 0.0), -100.0, 200.0);
        double bonusSuperCrit = Math.clamp(ScriptCommandCodec.number(cmd, "bonusSuperCritRate", 0.0), 0.0, 100.0);
        double shieldMult = Math.clamp(ScriptCommandCodec.number(cmd, "shieldDamageMultiplier", 1.0), 0.05, 10.0);
        double shieldAbsorbRatio = Math.clamp(ScriptCommandCodec.number(cmd, "shieldAbsorbRatio", 0.0), 0.0, 2.0);
        double maxHpRatio = Math.clamp(ScriptCommandCodec.number(cmd, "maxHealthDamageRatio", 0.0), 0.0, 1.0);
        boolean guaranteedCrit = ScriptCommandCodec.bool(cmd, "guaranteedCrit", false);
        double lifesteal = Math.clamp(ScriptCommandCodec.number(cmd, "lifestealRatio", 0.0), 0.0, 1.0);
        double knockback = Math.clamp(ScriptCommandCodec.number(cmd, "knockback", 0.0), -5.0, 5.0);
        String hitParticle = ScriptCommandCodec.string(cmd, "hitParticle", "");
        String hitSound = ScriptCommandCodec.string(cmd, "hitSound", "");
        String hitDisplayModel = ScriptCommandCodec.string(cmd, "hitDisplayModel", "");
        JsonElement hitDisplayScale = cmd.get("hitDisplayScale");
        int hitDisplayTicks = Math.clamp(ScriptCommandCodec.integer(cmd, "hitDisplayDurationTicks", 10), 1, 100);
        JsonObject recoverOnHit = cmd.has("recoverOnHit") && cmd.get("recoverOnHit").isJsonObject()
                ? cmd.getAsJsonObject("recoverOnHit") : null;

        double totalLifesteal = 0d;
        double totalShieldAbsorb = 0d;
        int processed = 0;
        List<String> damagedTargetIds = new ArrayList<>();
        for (LivingEntity target : targets) {
            if (!excludedIds.isEmpty() && excludedIds.contains(target.getUuid().toString())) continue;
            if (processed >= maxTargets) break;
            processed++;
            var hit = cast.strike(target, attack, element, ratio, defPen, bonusCrit, shieldMult, maxHpRatio, guaranteedCrit, bonusSuperCrit);
            if (!hit.damaged()) continue;
            damagedTargetIds.add(target.getUuid().toString());
            if (lifesteal > 0d) {
                totalLifesteal += (hit.applied() + hit.shieldDamage()) * lifesteal;
            }
            if (shieldAbsorbRatio > 0d && hit.shieldDamage() > 0f) {
                totalShieldAbsorb += hit.shieldDamage() * shieldAbsorbRatio;
            }
            if (recoverOnHit != null) {
                handleRecoverResource(cast, recoverOnHit);
            }
            if (Math.abs(knockback) > 1.0e-4) {
                Vec pushDir = ScriptCommandCodec.normalizeOrDefault(
                        target.getPosition().asVec().sub(origin).withY(0), direction.withY(0));
                SkillMovement.applyMobVelocity(cast, target, pushDir.mul(knockback).withY(0.25));
            }
            if (!hitParticle.isBlank()) {
                Vec center = target.getPosition().asVec().add(0, target.getEyeHeight() * 0.5, 0);
                SkillVisuals.cloud(cast.instance(), center, ScriptCommandCodec.resolveParticle(hitParticle),
                        new Vec(0.3, 0.3, 0.3), 0.05f, 8);
            }
            if (!hitDisplayModel.isBlank()) {
                spawnHitDisplay(cast, target, hitDisplayModel, hitDisplayScale, hitDisplayTicks);
            }
            if (!hitSound.isBlank()) {
                ScriptCommandCodec.safeSound(cast.instance(), target.getPosition().asVec(), hitSound, 0.8f, 1.0f);
            }
        }
        if (totalLifesteal > 0d) {
            applyDirectHeal(cast, cast.player(), totalLifesteal);
        }
        if (totalShieldAbsorb > 0d) {
            cast.resources().recoverShield(cast.player(), totalShieldAbsorb);
        }
        if (!damagedTargetIds.isEmpty() && cmd.has("onHitTimer") && cmd.get("onHitTimer").isJsonObject()) {
            JsonObject timerSpec = cmd.getAsJsonObject("onHitTimer").deepCopy();
            JsonObject timerState = ScriptCommandCodec.object(timerSpec, "state").deepCopy();
            var idsArr = new JsonArray();
            damagedTargetIds.forEach(idsArr::add);
            timerState.add("hitTargetIds", idsArr);
            timerSpec.add("state", timerState);
            handleScheduleTimer(skillId, cast, timerSpec);
        }
    }

    private void handleDamageEntity(String skillId, SkillEffects.Cast cast, JsonObject cmd) {
        LivingEntity target = findLivingEntity(cast.instance(), ScriptCommandCodec.string(cmd, "targetId", ""));
        if (target == null || !cast.targeting().canHit(cast.instance(), target)) return;
        if (ScriptCommandCodec.bool(cmd, "requireLineOfSight", false)) {
            Vec losOrigin = ScriptCommandCodec.jsonToVec(cmd.get("losOrigin"),
                    cast.player().getPosition().asVec().add(0, cast.player().getEyeHeight(), 0));
            if (!dev.astralrecord.server.feature.skill.effect.SkillTargeting.visible(
                    cast.instance(), losOrigin, dev.astralrecord.server.feature.skill.effect.SkillTargeting.center(target))) {
                return;
            }
        }
        SkillDamage.Attack attack = ScriptCommandCodec.parseAttack(ScriptCommandCodec.string(cmd, "attack", "MAGIC"));
        SkillDamage.Element element = ScriptCommandCodec.parseElement(ScriptCommandCodec.string(cmd, "element", "NONE"));
        double ratio = Math.clamp(ScriptCommandCodec.number(cmd, "ratio", 1.0), 0.0, 100.0);
        double defPen = Math.clamp(ScriptCommandCodec.number(cmd, "defensePenetration", 0.0), 0.0, 1.0);
        double bonusCrit = Math.clamp(ScriptCommandCodec.number(cmd, "bonusCritRate", 0.0), -100.0, 200.0);
        double bonusSuperCrit = Math.clamp(ScriptCommandCodec.number(cmd, "bonusSuperCritRate", 0.0), 0.0, 100.0);
        double shieldMult = Math.clamp(ScriptCommandCodec.number(cmd, "shieldDamageMultiplier", 1.0), 0.05, 10.0);
        double shieldAbsorbRatio = Math.clamp(ScriptCommandCodec.number(cmd, "shieldAbsorbRatio", 0.0), 0.0, 2.0);
        double maxHpRatio = Math.clamp(ScriptCommandCodec.number(cmd, "maxHealthDamageRatio", 0.0), 0.0, 1.0);
        boolean guaranteedCrit = ScriptCommandCodec.bool(cmd, "guaranteedCrit", false);
        double lifesteal = Math.clamp(ScriptCommandCodec.number(cmd, "lifestealRatio", 0.0), 0.0, 1.0);
        var hit = cast.strike(target, attack, element, ratio, defPen, bonusCrit, shieldMult, maxHpRatio, guaranteedCrit, bonusSuperCrit);
        if (!hit.damaged()) return;
        if (lifesteal > 0d) {
            applyDirectHeal(cast, cast.player(), (hit.applied() + hit.shieldDamage()) * lifesteal);
        }
        if (shieldAbsorbRatio > 0d && hit.shieldDamage() > 0f) {
            cast.resources().recoverShield(cast.player(), hit.shieldDamage() * shieldAbsorbRatio);
        }
        if (cmd.has("recoverOnHit") && cmd.get("recoverOnHit").isJsonObject()) {
            handleRecoverResource(cast, cmd.getAsJsonObject("recoverOnHit"));
        }
        double knockback = Math.clamp(ScriptCommandCodec.number(cmd, "knockback", 0.0), -5.0, 5.0);
        if (Math.abs(knockback) > 1.0e-4) {
            Vec pushDir = ScriptCommandCodec.normalizeOrDefault(
                    target.getPosition().asVec().sub(cast.player().getPosition().asVec()).withY(0), cast.forward());
            SkillMovement.applyMobVelocity(cast, target, pushDir.mul(knockback).withY(0.25));
        }
        String hitParticle = ScriptCommandCodec.string(cmd, "hitParticle", "");
        if (!hitParticle.isBlank()) {
            Vec center = target.getPosition().asVec().add(0, target.getEyeHeight() * 0.5, 0);
            SkillVisuals.cloud(cast.instance(), center, ScriptCommandCodec.resolveParticle(hitParticle),
                    new Vec(0.3, 0.3, 0.3), 0.05f, 8);
        }
        String hitDisplayModel = ScriptCommandCodec.string(cmd, "hitDisplayModel", "");
        if (!hitDisplayModel.isBlank()) {
            int hitDisplayTicks = Math.clamp(ScriptCommandCodec.integer(cmd, "hitDisplayDurationTicks", 10), 1, 100);
            spawnHitDisplay(cast, target, hitDisplayModel, cmd.get("hitDisplayScale"), hitDisplayTicks);
        }
        String hitSound = ScriptCommandCodec.string(cmd, "hitSound", "");
        if (!hitSound.isBlank()) {
            ScriptCommandCodec.safeSound(cast.instance(), target.getPosition().asVec(), hitSound, 0.8f, 1.0f);
        }
        if (cmd.has("onHitTimer") && cmd.get("onHitTimer").isJsonObject()) {
            JsonObject timerSpec = cmd.getAsJsonObject("onHitTimer").deepCopy();
            JsonObject timerState = ScriptCommandCodec.object(timerSpec, "state").deepCopy();
            var idsArr = new JsonArray();
            idsArr.add(target.getUuid().toString());
            timerState.add("hitTargetIds", idsArr);
            timerSpec.add("state", timerState);
            handleScheduleTimer(skillId, cast, timerSpec);
        }
    }

    private void spawnHitDisplay(SkillEffects.Cast cast, LivingEntity target, String itemModel,
                                 JsonElement scaleEl, int durationTicks) {
        int dur = Math.max(4, durationTicks);
        int mid = Math.max(2, dur / 2);
        Vec peakScale = ScriptDisplayVisuals.parseScale(scaleEl, new Vec(1.4, 1.4, 1.4));
        var displayCmd = new JsonObject();
        displayCmd.addProperty("kind", "item");
        displayCmd.addProperty("itemModel", itemModel);
        displayCmd.addProperty("viewers", "java");
        displayCmd.add("origin", ScriptCommandCodec.vecToJson(target.getPosition().asVec().add(0, target.getEyeHeight() * 0.5, 0)));
        displayCmd.add("scale", ScriptCommandCodec.vecToJson(peakScale.mul(0.38)));
        displayCmd.addProperty("billboard", "fixed");
        displayCmd.addProperty("durationTicks", dur);
        var kf1 = new JsonObject();
        kf1.addProperty("atTick", 1);
        kf1.addProperty("durationTicks", mid);
        kf1.add("scale", ScriptCommandCodec.vecToJson(peakScale));
        kf1.add("leftRotation", quatJson(0.228f, 0.613f, 0.251f, 0.714f));
        var kf2 = new JsonObject();
        kf2.addProperty("atTick", 1 + mid);
        kf2.addProperty("durationTicks", Math.max(1, dur - 1 - mid));
        kf2.addProperty("scale", 0.12);
        kf2.add("leftRotation", quatJson(0.495f, 0.793f, 0.184f, 0.304f));
        var kfs = new JsonArray();
        kfs.add(kf1);
        kfs.add(kf2);
        displayCmd.add("keyframes", kfs);
        ScriptDisplayVisuals.spawnDisplay(cast.instance(), displayCmd, target.getPosition().asVec(),
                cast.player().getPosition().yaw(), visualsFor(cast.player()), tasksFor(cast.player()));
    }

    private static JsonArray quatJson(float x, float y, float z, float w) {
        var arr = new JsonArray();
        arr.add(x);
        arr.add(y);
        arr.add(z);
        arr.add(w);
        return arr;
    }

    private static Set<String> parseIdSet(JsonArray arr) {
        if (arr == null || arr.isEmpty()) return Set.of();
        Set<String> ids = new HashSet<>(arr.size());
        for (JsonElement el : arr) {
            if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isString()) {
                ids.add(el.getAsString());
            }
        }
        return ids;
    }

    private void handleHeal(SkillEffects.Cast cast, JsonObject cmd) {
        double flat = Math.max(0.0, ScriptCommandCodec.number(cmd, "amount", 0.0));
        double percent = Math.clamp(ScriptCommandCodec.number(cmd, "percentMaxHealth", 0.0), 0.0, 1.0);
        for (Player recipient : partyRecipients(cast, cmd)) {
            double maxHp = recipient.getAttributeValue(Attribute.MAX_HEALTH);
            applyDirectHeal(cast, recipient, flat + maxHp * percent);
        }
    }

    private void applyDirectHeal(SkillEffects.Cast cast, Player recipient, double rawAmount) {
        if (rawAmount <= 0 || SkillConditions.healingBlocked(recipient)) return;
        double maxHp = recipient.getAttributeValue(Attribute.MAX_HEALTH);
        double healAmount = rawAmount * cast.hpRecoveryMultiplier();
        float before = recipient.getHealth();
        float after = (float) Math.min(maxHp, before + healAmount);
        if (after > before) {
            recipient.setHealth(after);
            cast.resources().healed(cast.player(), recipient, after - before);
        }
    }

    private void handleShield(SkillEffects.Cast cast, JsonObject cmd) {
        double flat = Math.max(0.0, ScriptCommandCodec.number(cmd, "amount", 0.0));
        double percent = Math.clamp(ScriptCommandCodec.number(cmd, "percentMaxHealth", 0.0), 0.0, 1.0);
        int durationTicks = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 0), 0, 20 * 600);
        for (Player recipient : partyRecipients(cast, cmd)) {
            double total = flat + recipient.getAttributeValue(Attribute.MAX_HEALTH) * percent;
            if (total <= 0) continue;
            if (durationTicks > 0) {
                cast.resources().grantTemporaryShield(recipient, total, durationTicks);
            } else {
                cast.recoverShield(recipient, total);
            }
        }
    }

    private List<Player> partyRecipients(SkillEffects.Cast cast, JsonObject cmd) {
        String targetMode = ScriptCommandCodec.string(cmd, "target", "self").toLowerCase(Locale.ROOT);
        List<Player> recipients = new ArrayList<>();
        if ("entity".equals(targetMode)) {
            LivingEntity found = findLivingEntity(cast.instance(), ScriptCommandCodec.string(cmd, "targetId", ""));
            if (found instanceof Player other && !other.isDead()
                    && (other == cast.player() || cast.resources().sameParty(cast.player(), other))) {
                recipients.add(other);
            }
        } else if ("partyradius".equals(targetMode)) {
            double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 8.0), 0.5, 48.0);
            Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), cast.player().getPosition().asVec());
            for (Player other : cast.instance().getPlayers()) {
                if (other.isDead() || !cast.resources().sameParty(cast.player(), other)) continue;
                if (other.getPosition().distanceSquared(origin) <= radius * radius) recipients.add(other);
            }
        } else {
            recipients.add(cast.player());
        }
        return recipients;
    }

    private void handleBuff(SkillEffects.Cast cast, JsonObject cmd) {
        String targetMode = ScriptCommandCodec.string(cmd, "target", "self").toLowerCase(Locale.ROOT);
        String buffId = ScriptCommandCodec.string(cmd, "buffId", "ts_buff");
        long duration = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 60), 1, 20 * 600);
        boolean negative = ScriptCommandCodec.bool(cmd, "negative", false);
        List<SkillBuffs.Modifier> modifiers = ScriptCommandCodec.parseModifiers(ScriptCommandCodec.array(cmd, "modifiers"));
        if (modifiers.isEmpty()) return;

        switch (targetMode) {
            case "entity" -> {
                LivingEntity target = findLivingEntity(cast.instance(), ScriptCommandCodec.string(cmd, "targetId", ""));
                if (target != null) cast.buff(target, buffId, duration, modifiers, negative);
            }
            case "partyradius" -> {
                for (Player ally : partyRecipients(cast, cmd)) {
                    cast.buff(ally, buffId, duration, modifiers, negative);
                }
            }
            case "enemiesradius" -> {
                Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), cast.player().getPosition().asVec());
                double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 6.0), 0.5, 48.0);
                for (LivingEntity enemy : cast.targeting().sphere(cast.instance(), origin, radius, 32, false)) {
                    cast.buff(enemy, buffId, duration, modifiers, true);
                }
            }
            default -> cast.buff(cast.player(), buffId, duration, modifiers, negative);
        }
    }

    private void handleRemoveBuff(SkillEffects.Cast cast, JsonObject cmd) {
        String buffId = ScriptCommandCodec.string(cmd, "buffId", "");
        if (buffId.isBlank()) return;
        String targetMode = ScriptCommandCodec.string(cmd, "target", "self").toLowerCase(Locale.ROOT);
        LivingEntity target = "entity".equals(targetMode)
                ? findLivingEntity(cast.instance(), ScriptCommandCodec.string(cmd, "targetId", ""))
                : cast.player();
        if (target != null) {
            SkillBuffs.remove(target, buffId);
        }
    }

    private void handleCleanse(SkillEffects.Cast cast, JsonObject cmd) {
        for (Player recipient : partyRecipients(cast, cmd)) {
            cast.clearNegativeEffects(recipient);
        }
    }

    private void handleCondition(SkillEffects.Cast cast, JsonObject cmd) {
        SkillConditions.Type type = ScriptCommandCodec.parseCondition(ScriptCommandCodec.string(cmd, "condition", ""));
        if (type == null) return;
        long duration = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 60), 1, 20 * 300);
        double power = Math.clamp(ScriptCommandCodec.number(cmd, "power", 1.0), 0.0, 10.0);
        double chance = Math.clamp(ScriptCommandCodec.number(cmd, "chance", 100.0), 0.0, 100.0);
        SkillDamage.Attack attack = ScriptCommandCodec.parseAttack(ScriptCommandCodec.string(cmd, "attack", "MAGIC"));
        String targetId = ScriptCommandCodec.string(cmd, "targetId", "");
        if (!targetId.isBlank()) {
            LivingEntity target = findLivingEntity(cast.instance(), targetId);
            if (target != null) cast.condition(target, type, chance, duration, power, attack);
            return;
        }
        double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 4.0), 0.5, 48.0);
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), cast.player().getPosition().asVec());
        for (LivingEntity enemy : cast.targeting().sphere(cast.instance(), origin, radius, 32, false)) {
            cast.condition(enemy, type, chance, duration, power, attack);
        }
    }

    private void handleCrowdControl(SkillEffects.Cast cast, JsonObject cmd) {
        String kind = ScriptCommandCodec.string(cmd, "kind", "");
        if (kind.isBlank()) return;
        long duration = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 40), 1, 20 * 60);
        double chance = Math.clamp(ScriptCommandCodec.number(cmd, "chance", 100.0), 0.0, 100.0);
        String targetId = ScriptCommandCodec.string(cmd, "targetId", "");
        if (!targetId.isBlank()) {
            LivingEntity target = findLivingEntity(cast.instance(), targetId);
            if (target != null && cast.targeting().canHit(cast.instance(), target)) {
                ScriptCommandCodec.applyCrowdControl(target, kind, duration, chance);
            }
            return;
        }
        double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 4.0), 0.5, 48.0);
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), cast.player().getPosition().asVec());
        for (LivingEntity enemy : cast.targeting().sphere(cast.instance(), origin, radius, 32, false)) {
            ScriptCommandCodec.applyCrowdControl(enemy, kind, duration, chance);
        }
    }

    private List<LivingEntity> tagTargets(SkillEffects.Cast cast, JsonObject cmd) {
        String targetMode = ScriptCommandCodec.string(cmd, "target", "self").toLowerCase(Locale.ROOT);
        return switch (targetMode) {
            case "entity" -> {
                LivingEntity target = findLivingEntity(cast.instance(), ScriptCommandCodec.string(cmd, "targetId", ""));
                yield target == null ? List.of() : List.of(target);
            }
            case "enemiesradius" -> {
                Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), cast.player().getPosition().asVec());
                double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 6.0), 0.5, 48.0);
                yield cast.targeting().sphere(cast.instance(), origin, radius, 32, false);
            }
            case "partyradius" -> new ArrayList<>(partyRecipients(cast, cmd));
            default -> List.of(cast.player());
        };
    }

    private void handleSetTag(SkillEffects.Cast cast, JsonObject cmd) {
        String key = ScriptCommandCodec.string(cmd, "key", "");
        if (key.isBlank()) return;
        double value = ScriptCommandCodec.number(cmd, "value", 1.0);
        long duration = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 0), 0, 20 * 3600);
        for (LivingEntity target : tagTargets(cast, cmd)) {
            ScriptEntityTags.set(target, key, value, duration);
        }
    }

    private void handleAddStack(SkillEffects.Cast cast, JsonObject cmd) {
        String key = ScriptCommandCodec.string(cmd, "key", "");
        if (key.isBlank()) return;
        double delta = ScriptCommandCodec.number(cmd, "delta", 1.0);
        double max = ScriptCommandCodec.number(cmd, "max", 0.0);
        long duration = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 0), 0, 20 * 3600);
        for (LivingEntity target : tagTargets(cast, cmd)) {
            ScriptEntityTags.add(target, key, delta, max, duration);
        }
    }

    private void handleConsumeStack(SkillEffects.Cast cast, JsonObject cmd) {
        String key = ScriptCommandCodec.string(cmd, "key", "");
        if (key.isBlank()) return;
        double amount = ScriptCommandCodec.number(cmd, "amount", 0.0);
        for (LivingEntity target : tagTargets(cast, cmd)) {
            ScriptEntityTags.consume(target, key, amount);
        }
    }

    private void handleClearTag(SkillEffects.Cast cast, JsonObject cmd) {
        String key = ScriptCommandCodec.string(cmd, "key", "");
        if (key.isBlank()) return;
        for (LivingEntity target : tagTargets(cast, cmd)) {
            ScriptEntityTags.clear(target, key);
        }
    }

    private void handleSetInvulnerable(SkillEffects.Cast cast, JsonObject cmd) {
        long duration = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 20), 1, 20 * 60);
        for (Player recipient : partyRecipients(cast, cmd)) {
            SkillDefenseGuards.setInvulnerable(recipient, duration);
        }
    }

    private void handleSetDamageGuard(String skillId, SkillEffects.Cast cast, JsonObject cmd) {
        String guardId = ScriptCommandCodec.string(cmd, "guardId", skillId + "_guard");
        long duration = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 60), 1, 20 * 600);
        int charges = Math.clamp(ScriptCommandCodec.integer(cmd, "charges", 0), 0, 100);
        double damageMultiplier = Math.clamp(ScriptCommandCodec.number(cmd, "damageMultiplier", 1.0), 0.0, 10.0);
        double reflectRatio = Math.clamp(ScriptCommandCodec.number(cmd, "reflectRatio", 0.0), 0.0, 5.0);
        boolean redirectToCaster = ScriptCommandCodec.bool(cmd, "redirectToCaster", false);
        double redirectRatio = redirectToCaster
                ? Math.clamp(ScriptCommandCodec.number(cmd, "redirectRatio", 1.0), 0.0, 1.0)
                : 0.0;
        double redirectRange = Math.clamp(ScriptCommandCodec.number(cmd, "redirectRange", 16.0), 1.0, 64.0);
        boolean preventDeath = ScriptCommandCodec.bool(cmd, "preventDeath", false);
        double reviveHealthRatio = Math.clamp(ScriptCommandCodec.number(cmd, "reviveHealthRatio", 0.25), 0.0, 1.0);
        String triggerTimerId = ScriptCommandCodec.string(cmd, "onTriggerTimerId", "");
        JsonObject triggerState = ScriptCommandCodec.object(cmd, "state").deepCopy();
        UUID ownerId = cast.player().getUuid();

        boolean redirectOnly = redirectToCaster
                && Math.abs(damageMultiplier - 1.0d) < 1.0e-6
                && reflectRatio <= 0d
                && !preventDeath;
        JsonObject savedParams = cast.params() != null ? cast.params().deepCopy() : new JsonObject();
        Set<String> savedSigils = cast.sigils() != null ? Set.copyOf(cast.sigils()) : Set.of();
        var savedBehaviors = cast.sigilBehaviors() != null
                ? List.copyOf(cast.sigilBehaviors()) : List.<dev.astralrecord.server.feature.skill.SkillDefinition.SigilBehavior>of();

        for (Player recipient : partyRecipients(cast, cmd)) {
            if (redirectOnly && recipient == cast.player()) continue;
            long now = recipient.getAliveTicks();
            long expires = now + Math.min(duration, Long.MAX_VALUE - now);
            UUID redirectTarget = (redirectToCaster && recipient != cast.player()) ? ownerId : null;
            var spec = new SkillDefenseGuards.GuardSpec(
                    guardId, cast.instance(), expires, charges,
                    damageMultiplier, reflectRatio, redirectTarget, redirectRatio, redirectRange,
                    preventDeath, reviveHealthRatio,
                    triggerTimerId.isBlank() ? null : skillId,
                    triggerTimerId.isBlank() ? null : triggerTimerId,
                    triggerState, ownerId, savedParams, savedSigils, savedBehaviors);
            SkillDefenseGuards.setGuard(recipient, spec);
        }
    }

    private void handleRemoveDamageGuard(SkillEffects.Cast cast, JsonObject cmd) {
        String guardId = ScriptCommandCodec.string(cmd, "guardId", "");
        if (guardId.isBlank()) return;
        for (Player recipient : partyRecipients(cast, cmd)) {
            SkillDefenseGuards.removeGuard(recipient, guardId);
        }
    }

    private void handleTaunt(SkillEffects.Cast cast, JsonObject cmd) {
        long duration = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 100), 1, 20 * 60);
        String targetId = ScriptCommandCodec.string(cmd, "targetId", "");
        if (!targetId.isBlank()) {
            LivingEntity target = findLivingEntity(cast.instance(), targetId);
            if (target != null) cast.resources().taunt(cast.player(), target, duration);
            return;
        }
        double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 8.0), 0.5, 48.0);
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), cast.player().getPosition().asVec());
        for (LivingEntity enemy : cast.targeting().sphere(cast.instance(), origin, radius, 32, false)) {
            cast.resources().taunt(cast.player(), enemy, duration);
        }
    }

    private void handleCooldown(SkillEffects.Cast cast, JsonObject cmd) {
        String action = ScriptCommandCodec.string(cmd, "action", "clear").toLowerCase(Locale.ROOT);
        String targetSkill = ScriptCommandCodec.string(cmd, "skillId", "");
        long ticks = Math.clamp(ScriptCommandCodec.integer(cmd, "ticks", 0), 0, 20 * 600);
        switch (action) {
            case "clearall" -> cast.clearAllCooldowns();
            case "reduce" -> {
                if (!targetSkill.isBlank() && ticks > 0) cast.reduceCooldown(targetSkill, ticks);
            }
            case "set" -> {
                if (!targetSkill.isBlank() && ticks > 0) cast.setCooldown(targetSkill, ticks);
            }
            default -> {
                if (!targetSkill.isBlank()) cast.clearCooldown(targetSkill);
            }
        }
    }

    private void handleVelocity(SkillEffects.Cast cast, JsonObject cmd) {
        if (SkillConditions.movementBlocked(cast.player())) return;
        Vec velocity;
        if (cmd.has("x") || cmd.has("y") || cmd.has("z")) {
            velocity = new Vec(
                    Math.clamp(ScriptCommandCodec.number(cmd, "x", 0.0), -4.0, 4.0),
                    Math.clamp(ScriptCommandCodec.number(cmd, "y", 0.0), -4.0, 4.0),
                    Math.clamp(ScriptCommandCodec.number(cmd, "z", 0.0), -4.0, 4.0));
        } else {
            double forward = Math.clamp(ScriptCommandCodec.number(cmd, "forward", 0.0), -4.0, 4.0);
            double up = Math.clamp(ScriptCommandCodec.number(cmd, "up", 0.0), -4.0, 4.0);
            Vec dir = cast.player().getPosition().withPitch(0).direction();
            velocity = dir.mul(forward).withY(up);
        }
        cast.player().setVelocity(velocity.mul(20.0));
    }

    private void handleTeleport(SkillEffects.Cast cast, JsonObject cmd) {
        if (SkillConditions.movementBlocked(cast.player())) return;
        String targetId = ScriptCommandCodec.string(cmd, "targetId", "");
        if (!targetId.isBlank()) {
            LivingEntity target = findLivingEntity(cast.instance(), targetId);
            if (target != null) {
                double behind = Math.clamp(ScriptCommandCodec.number(cmd, "behindDistance", 1.6), 0.5, 16.0);
                Vec targetPos = target.getPosition().asVec();
                Vec targetDir = ScriptCommandCodec.normalizeOrDefault(target.getPosition().direction().withY(0), cast.forward());
                Vec dest = targetPos.sub(targetDir.mul(behind));
                if (isSafeTeleportDestination(cast.instance(), dest)) {
                    Pos lookingAt = new Pos(dest.x(), dest.y(), dest.z()).withLookAt(targetPos.add(0, target.getEyeHeight(), 0));
                    ServerExceptions.observe("ScriptSkillExecutor#handleTeleport", cast.player().teleport(lookingAt));
                }
            }
            return;
        }
        if (cmd.has("forwardDistance")) {
            double dist = Math.clamp(ScriptCommandCodec.number(cmd, "forwardDistance", 4.0), -24.0, 24.0);
            if (dist >= 0) SkillMovement.dash(cast, dist);
            else SkillMovement.backstep(cast, -dist);
            return;
        }
        Vec targetPos = ScriptCommandCodec.jsonToVec(cmd.get("position"), null);
        if (targetPos != null && isSafeTeleportDestination(cast.instance(), targetPos)) {
            Pos current = cast.player().getPosition();
            ServerExceptions.observe("ScriptSkillExecutor#handleTeleport",
                    cast.player().teleport(new Pos(targetPos.x(), targetPos.y(), targetPos.z(), current.yaw(), current.pitch())));
        }
    }

    private static boolean isSafeTeleportDestination(Instance world, Vec pos) {
        return world != null && pos != null && world.isChunkLoaded(pos)
                && !isSolidBlock(world, pos) && !isSolidBlock(world, pos.add(0, 1.0, 0));
    }

    private void handlePull(SkillEffects.Cast cast, JsonObject cmd) {
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), cast.player().getPosition().asVec());
        double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 6.0), 0.5, 32.0);
        double strength = Math.clamp(ScriptCommandCodec.number(cmd, "strength", 0.8), -4.0, 4.0);
        double upward = Math.clamp(ScriptCommandCodec.number(cmd, "upward", 0.25), -2.0, 3.0);
        int maxTargets = Math.clamp(ScriptCommandCodec.integer(cmd, "maxTargets", 16), 1, 64);
        for (LivingEntity target : cast.targeting().sphere(cast.instance(), origin, radius, maxTargets, false)) {
            Vec delta = origin.sub(target.getPosition().asVec()).withY(0);
            Vec dir = ScriptCommandCodec.normalizeOrDefault(delta, cast.forward());
            SkillMovement.applyMobVelocity(cast, target, dir.mul(strength).withY(upward));
        }
    }

    private void handleSpawnProjectile(String skillId, SkillEffects.Cast cast, JsonObject cmd) {
        Vec eyeDefault = cast.player().getPosition().asVec().add(0, cast.player().getEyeHeight(), 0);
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), eyeDefault);
        Vec initialDir = ScriptCommandCodec.normalizeOrDefault(
                ScriptCommandCodec.jsonToVec(cmd.get("direction"), cast.player().getPosition().direction()),
                cast.forward());
        double speed = Math.clamp(ScriptCommandCodec.number(cmd, "speed", 1.5), 0.2, 6.0);
        double range = Math.clamp(ScriptCommandCodec.number(cmd, "range", 18.0), 1.0, 64.0);
        double hitRadius = Math.clamp(ScriptCommandCodec.number(cmd, "hitRadius", 0.45), 0.1, 3.0);
        boolean piercing = ScriptCommandCodec.bool(cmd, "piercing", false);
        int maxHits = Math.clamp(ScriptCommandCodec.integer(cmd, "maxHits", piercing ? 8 : 1), 1, 32);
        boolean hitEnemies = ScriptCommandCodec.bool(cmd, "hitEnemies", true);
        boolean hitAllies = ScriptCommandCodec.bool(cmd, "hitAllies", false);
        boolean hitSelf = ScriptCommandCodec.bool(cmd, "hitSelf", false);
        double homingStrength = Math.clamp(ScriptCommandCodec.number(cmd, "homingStrength", 0.0), 0.0, 1.0);
        double homingRange = Math.clamp(ScriptCommandCodec.number(cmd, "homingRange", 12.0), 1.0, 48.0);
        double gravity = Math.clamp(ScriptCommandCodec.number(cmd, "gravity", 0.0), -0.5, 0.5);
        int maxBounces = Math.clamp(ScriptCommandCodec.integer(cmd, "bounces", 0), 0, 8);
        String itemModel = ScriptCommandCodec.string(cmd, "itemModel", "");
        String material = ScriptCommandCodec.string(cmd, "material", "minecraft:paper");
        double modelSpin = Math.clamp(ScriptCommandCodec.number(cmd, "modelSpinDegPerTick", 0.0), -180.0, 180.0);
        var particleViewers = ScriptCommandCodec.parseViewerFilter(
                ScriptCommandCodec.string(cmd, "particleViewers", itemModel.isBlank() ? "all" : "bedrock"));
        Particle trail = ScriptCommandCodec.resolveParticle(ScriptCommandCodec.string(cmd, "trailParticle", "flame"));
        Particle hitFx = ScriptCommandCodec.resolveParticle(ScriptCommandCodec.string(cmd, "hitParticle", "crit"));
        String onHitTag = ScriptCommandCodec.string(cmd, "onHitTag", "default");
        JsonObject initialState = ScriptCommandCodec.object(cmd, "state").deepCopy();

        Set<Entity> visuals = visualsFor(cast.player());
        Set<Task> tracked = tasksFor(cast.player());
        float initialYaw = (float) Math.toDegrees(Math.atan2(-initialDir.x(), initialDir.z()));
        float initialPitch = (float) Math.toDegrees(-Math.asin(Math.clamp(initialDir.y(), -1.0, 1.0)));
        Entity modelEntity = itemModel.isBlank() ? null
                : ScriptDisplayVisuals.spawnModelFollower(cast.instance(), origin, initialYaw, initialPitch,
                        material, itemModel, cmd.get("modelScale"), "java", visuals);

        Set<UUID> hitIds = new HashSet<>();
        Vec[] cursor = { origin };
        Vec[] dirRef = { initialDir };
        double[] traveled = { 0.0 };
        int[] bouncesLeft = { maxBounces };
        int[] stepCount = { 0 };
        // 貫通弾等で複数ヒットが続いても state 更新が欠落しないよう弾単位で直列実行する。
        Object hitChainLock = new Object();
        CompletableFuture<?>[] hitChain = { CompletableFuture.completedFuture(null) };

        Task[] taskRef = new Task[1];
        Runnable cleanup = () -> {
            if (modelEntity != null && !modelEntity.isRemoved()) modelEntity.remove();
            if (modelEntity != null) visuals.remove(modelEntity);
            if (taskRef[0] != null) tracked.remove(taskRef[0]);
        };

        taskRef[0] = cast.instance().scheduler().scheduleTask(PERF_PROJECTILE.wrapSupplier(() -> {
            if (!cast.present()) {
                cleanup.run();
                return TaskSchedule.stop();
            }
            double step = Math.min(speed, range - traveled[0]);
            if (step <= 1.0e-4) {
                notifyProjectileHit(skillId, cast, onHitTag, "range", cursor[0], dirRef[0], null, false, initialState,
                        hitChainLock, hitChain);
                cleanup.run();
                return TaskSchedule.stop();
            }

            // 誘導 & 重力更新
            Vec dir = dirRef[0];
            if (homingStrength > 1.0e-4) {
                LivingEntity homingTarget = null;
                if (hitAllies && !hitEnemies) {
                    double bestDistSq = homingRange * homingRange;
                    for (Player ally : cast.instance().getPlayers()) {
                        if (ally.isDead() || (!hitSelf && ally == cast.player())
                                || !cast.resources().sameParty(cast.player(), ally)) continue;
                        if (hitIds.contains(ally.getUuid())) continue;
                        double dSq = ally.getPosition().asVec().distanceSquared(cursor[0]);
                        if (dSq <= bestDistSq) {
                            bestDistSq = dSq;
                            homingTarget = ally;
                        }
                    }
                } else {
                    var candidates = cast.targeting().sphere(cast.instance(), cursor[0], homingRange, 4, false);
                    for (LivingEntity candidate : candidates) {
                        if (!hitIds.contains(candidate.getUuid())) {
                            homingTarget = candidate;
                            break;
                        }
                    }
                }
                if (homingTarget != null) {
                    Vec toTarget = homingTarget.getPosition().asVec().add(0, homingTarget.getEyeHeight() * 0.5, 0).sub(cursor[0]);
                    if (toTarget.lengthSquared() > 1.0e-4) {
                        dir = ScriptCommandCodec.normalizeOrDefault(
                                dir.mul(1.0 - homingStrength).add(toTarget.normalize().mul(homingStrength)), dir);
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
                    cast.instance(), start, dir.mul(step));
            double clearStep = blockHit == null ? step : Math.min(step, blockHit.clearDistance());

            if (hitEnemies) {
                var hits = cast.targeting().line(cast.instance(), start, dir, clearStep, hitRadius, blockHit != null).toList();
                for (var hit : hits) {
                    LivingEntity victim = hit.entity();
                    if (!hitIds.add(victim.getUuid())) continue;
                    Vec impactPos = start.add(dir.mul(hit.distance()));
                    SkillVisuals.line(cast.instance(), start, impactPos, 0.45, trail, particleViewers);
                    SkillVisuals.cloud(cast.instance(), impactPos, hitFx, new Vec(0.25, 0.25, 0.25), 0.05f, 8, particleViewers);
                    notifyProjectileHit(skillId, cast, onHitTag, "entity", impactPos, dir, victim, false, initialState,
                            hitChainLock, hitChain);
                    if (!piercing || hitIds.size() >= maxHits) {
                        cleanup.run();
                        return TaskSchedule.stop();
                    }
                }
            }

            if (hitAllies) {
                double hitPad = hitRadius + 0.45;
                double hitPadSq = hitPad * hitPad;
                for (Player ally : cast.instance().getPlayers()) {
                    if (ally.isDead() || (!hitSelf && ally == cast.player())
                            || !cast.resources().sameParty(cast.player(), ally)) continue;
                    if (hitIds.contains(ally.getUuid())) continue;
                    Vec center = ally.getPosition().asVec().add(0, ally.getEyeHeight() * 0.5, 0);
                    Vec rel = center.sub(start);
                    double proj = Math.clamp(rel.dot(dir), 0.0, clearStep);
                    Vec closest = start.add(dir.mul(proj));
                    if (closest.distanceSquared(center) <= hitPadSq) {
                        hitIds.add(ally.getUuid());
                        SkillVisuals.line(cast.instance(), start, closest, 0.45, trail, particleViewers);
                        SkillVisuals.cloud(cast.instance(), closest, hitFx, new Vec(0.25, 0.25, 0.25), 0.05f, 8, particleViewers);
                        notifyProjectileHit(skillId, cast, onHitTag, "entity", closest, dir, ally, true, initialState,
                                hitChainLock, hitChain);
                        if (!piercing || hitIds.size() >= maxHits) {
                            cleanup.run();
                            return TaskSchedule.stop();
                        }
                    }
                }
            }

            if (!cast.instance().isChunkLoaded(next) || blockHit != null || isSolidBlock(cast.instance(), next)) {
                Vec impact = blockHit != null ? blockHit.position() : next;
                SkillVisuals.line(cast.instance(), start, impact, 0.45, trail, particleViewers);
                if (bouncesLeft[0] > 0 && cast.instance().isChunkLoaded(next)) {
                    bouncesLeft[0]--;
                    dirRef[0] = reflectDirection(cast.instance(), start, impact, dir);
                    SkillVisuals.point(cast.instance(), start, hitFx, particleViewers);
                    traveled[0] += Math.max(0.25, clearStep * 0.5);
                    return TaskSchedule.tick(1);
                }
                SkillVisuals.cloud(cast.instance(), impact, hitFx, new Vec(0.25, 0.25, 0.25), 0.05f, 8, particleViewers);
                notifyProjectileHit(skillId, cast, onHitTag, "block", impact, dir, null, false, initialState,
                        hitChainLock, hitChain);
                cleanup.run();
                return TaskSchedule.stop();
            }

            SkillVisuals.line(cast.instance(), start, next, 0.45, trail, particleViewers);

            cursor[0] = next;
            traveled[0] += step;
            stepCount[0]++;
            if (modelEntity != null && !modelEntity.isRemoved() && modelEntity.getInstance() == cast.instance()) {
                float yaw = (float) Math.toDegrees(Math.atan2(-dir.x(), dir.z()));
                float pitch = (float) Math.toDegrees(-Math.asin(Math.clamp(dir.y(), -1.0, 1.0)));
                modelEntity.teleport(new Pos(next.x(), next.y(), next.z(), yaw, pitch));
                if (Math.abs(modelSpin) > 1.0e-3) {
                    ScriptDisplayVisuals.applyLeftRotationZ(modelEntity, stepCount[0] * modelSpin);
                }
            }
            if (traveled[0] >= range - 1.0e-4) {
                notifyProjectileHit(skillId, cast, onHitTag, "range", next, dir, null, false, initialState,
                        hitChainLock, hitChain);
                cleanup.run();
                return TaskSchedule.stop();
            }
            return TaskSchedule.tick(1);
        }), TaskSchedule.nextTick());
        tracked.add(taskRef[0]);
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

    private void handleSpawnZone(String skillId, SkillEffects.Cast cast, JsonObject cmd) {
        String zoneId = ScriptCommandCodec.string(cmd, "zoneId", "zone");
        String shape = ScriptCommandCodec.string(cmd, "shape", "circle").toLowerCase(Locale.ROOT);
        Vec initialOrigin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), cast.player().getPosition().asVec());
        Vec direction = ScriptCommandCodec.normalizeOrDefault(
                ScriptCommandCodec.jsonToVec(cmd.get("direction"), cast.player().getPosition().direction()),
                cast.forward());
        double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 4.0), 0.5, 32.0);
        double innerRadius = Math.clamp(ScriptCommandCodec.number(cmd, "innerRadius", 0.0), 0.0, radius - 0.1);
        double length = Math.clamp(ScriptCommandCodec.number(cmd, "length", 8.0), 0.5, 48.0);
        double width = Math.clamp(ScriptCommandCodec.number(cmd, "width", 2.5), 0.4, 24.0);
        int durationTicks = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 80), 2, 20 * 120);
        int tickInterval = Math.clamp(ScriptCommandCodec.integer(cmd, "tickIntervalTicks", 10), 1, 20 * 10);
        boolean followCaster = ScriptCommandCodec.bool(cmd, "followCaster", false);
        Particle particle = ScriptCommandCodec.resolveParticle(cmd, "particle", "enchant");
        String itemModel = ScriptCommandCodec.string(cmd, "itemModel", "");
        String material = ScriptCommandCodec.string(cmd, "material", "minecraft:paper");
        JsonObject zoneState = ScriptCommandCodec.object(cmd, "state").deepCopy();

        Set<Entity> visuals = visualsFor(cast.player());
        Set<Task> tracked = tasksFor(cast.player());
        Entity modelEntity = itemModel.isBlank() ? null
                : ScriptDisplayVisuals.spawnModelFollower(cast.instance(), initialOrigin, material, itemModel, cmd.get("modelScale"), visuals);

        int maxTicks = Math.max(1, durationTicks / tickInterval);
        int[] tickIndex = { 0 };
        Task[] taskRef = new Task[1];
        AtomicBoolean cancelled = new AtomicBoolean();
        AtomicBoolean inFlight = new AtomicBoolean();
        AtomicLong epoch = playerEpoch(cast.player().getUuid());
        long expectedEpoch = epoch.get();
        Instance world = cast.instance();
        PerfSection perf = Perf.scriptSection("skill", skillId);
        Runnable releaseVisuals = () -> {
            if (modelEntity != null && !modelEntity.isRemoved()) modelEntity.remove();
            if (modelEntity != null) visuals.remove(modelEntity);
            if (taskRef[0] != null) tracked.remove(taskRef[0]);
        };

        taskRef[0] = world.scheduler().scheduleTask(PERF_ZONE.wrapSupplier(() -> {
            if (cancelled.get() || !cast.present()) {
                cancelled.set(true);
                releaseVisuals.run();
                return TaskSchedule.stop();
            }
            if (tickIndex[0] >= maxTicks) {
                // 自然満了では投入済みの最終ティック結果が落ちないよう cancelled を立てずに見た目とタスクのみ回収する。
                releaseVisuals.run();
                return TaskSchedule.stop();
            }
            Vec origin = followCaster ? cast.player().getPosition().asVec() : initialOrigin;
            if (modelEntity != null && !modelEntity.isRemoved() && modelEntity.getInstance() == world) {
                modelEntity.teleport(new Pos(origin.x(), origin.y(), origin.z()));
            }
            String telegraphShape = "line".equals(shape) ? "box" : shape;
            ScriptCommandCodec.renderTelegraph(world, telegraphShape, origin, direction,
                    radius, innerRadius, length, width, 60.0, particle);

            if (supportsHook(skillId, "onZoneTick") && inFlight.compareAndSet(false, true)) {
                int currentTick = tickIndex[0];
                try {
                    List<LivingEntity> enemies = switch (shape) {
                        case "ring" -> cast.targeting().ring(world, origin, innerRadius, radius, 3.0, 32, false);
                        case "line" -> cast.targeting().box(world, origin, direction, length, width, 3.0, 32, false);
                        default -> cast.targeting().radius(world, origin, radius, 3.0, 32, false);
                    };
                    var enemiesArr = new JsonArray();
                    for (LivingEntity e : enemies) enemiesArr.add(ScriptCommandCodec.entitySnapshot(e, origin));

                    var alliesArr = new JsonArray();
                    for (Player other : world.getPlayers()) {
                        if (other.isDead() || !cast.resources().sameParty(cast.player(), other)) continue;
                        if (inZoneShape(shape, origin, direction, other.getPosition().asVec(), radius, innerRadius, length, width)) {
                            alliesArr.add(ScriptCommandCodec.entitySnapshot(other, origin));
                        }
                    }

                    var payload = buildCastPayload(skillId, cast);
                    payload.addProperty("zoneId", zoneId);
                    payload.addProperty("tickIndex", currentTick);
                    payload.add("origin", ScriptCommandCodec.vecToJson(origin));
                    payload.addProperty("radius", radius);
                    payload.add("state", zoneState.deepCopy());
                    payload.add("enemiesInZone", enemiesArr);
                    payload.add("alliesInZone", alliesArr);
                    runtime.invokeAsync(ScriptRegistry.Kind.SKILL, skillId, "onZoneTick", payload).whenComplete((resultOpt, error) -> {
                        if (error != null) {
                            reportAsyncFailure(skillId, "onZoneTick", error);
                            inFlight.set(false);
                            return;
                        }
                        clearAsyncFailure(skillId, "onZoneTick");
                        if (resultOpt == null || resultOpt.isEmpty() || cancelled.get() || epoch.get() != expectedEpoch) {
                            inFlight.set(false);
                            return;
                        }
                        JsonObject res = resultOpt.get();
                        scheduleOnWorld(world, skillId, "onZoneTick", () -> {
                            try {
                                if (cancelled.get() || epoch.get() != expectedEpoch || !cast.present()) return;
                                perf.run(() -> {
                                    if (res.has("state") && res.get("state").isJsonObject()) {
                                        zoneState.entrySet().clear();
                                        res.getAsJsonObject("state").entrySet().forEach(e -> zoneState.add(e.getKey(), e.getValue().deepCopy()));
                                    }
                                    applyCommands(skillId, cast, ScriptCommandCodec.array(res, "commands"));
                                });
                            } finally {
                                inFlight.set(false);
                            }
                        }, () -> inFlight.set(false));
                    });
                } catch (RuntimeException failure) {
                    inFlight.set(false);
                    throw failure;
                }
            }
            tickIndex[0]++;
            return TaskSchedule.tick(tickInterval);
        }), TaskSchedule.nextTick());
        tracked.add(taskRef[0]);
    }

    private void notifyProjectileHit(
            String skillId, SkillEffects.Cast cast, String tag, String reason,
            Vec impactPos, Vec direction, LivingEntity target, boolean hitAlly, JsonObject state,
            Object hitChainLock, CompletableFuture<?>[] hitChain) {
        if (!runtime.supports(ScriptRegistry.Kind.SKILL, skillId, "onProjectileHit")) return;
        PerfSection perf = Perf.scriptSection("skill", skillId);
        Instance world = cast.instance();
        AtomicLong epoch = playerEpoch(cast.player().getUuid());
        long expectedEpoch = epoch.get();
        // 着弾時の対象・周辺敵スナップショットはヒット発生ティックで確定させ、state だけ直列チェーンで引き継ぐ。
        JsonObject basePayload = perf.call(() -> {
            var built = buildCastPayload(skillId, cast, false, true);
            var impactEnemies = new JsonArray();
            for (LivingEntity enemy : cast.targeting().sphere(world, impactPos, 16.0, 32, true)) {
                impactEnemies.add(ScriptCommandCodec.entitySnapshot(enemy, impactPos));
            }
            built.add("nearbyEnemies", impactEnemies);
            built.addProperty("tag", tag);
            built.addProperty("reason", reason);
            built.addProperty("hitAlly", hitAlly);
            built.add("impactPosition", ScriptCommandCodec.vecToJson(impactPos));
            built.add("direction", ScriptCommandCodec.vecToJson(direction));
            if (target != null) {
                built.add("target", ScriptCommandCodec.entitySnapshot(target, impactPos));
            }
            return built;
        });

        synchronized (hitChainLock) {
            hitChain[0] = hitChain[0].thenCompose(ignored -> {
                if (epoch.get() != expectedEpoch) {
                    return CompletableFuture.completedFuture(null);
                }
                CompletableFuture<Void> step = new CompletableFuture<>();
                Runnable dispatch = () -> {
                    if (epoch.get() != expectedEpoch || !cast.present()) {
                        step.complete(null);
                        return;
                    }
                    try {
                        JsonObject payload = basePayload.deepCopy();
                        payload.add("state", state.deepCopy());
                        runtime.invokeAsync(ScriptRegistry.Kind.SKILL, skillId, "onProjectileHit", payload)
                                .whenComplete((resultOpt, error) -> {
                                    if (error != null) {
                                        reportAsyncFailure(skillId, "onProjectileHit", error);
                                        step.complete(null);
                                        return;
                                    }
                                    clearAsyncFailure(skillId, "onProjectileHit");
                                    if (resultOpt == null || resultOpt.isEmpty() || epoch.get() != expectedEpoch) {
                                        step.complete(null);
                                        return;
                                    }
                                    JsonObject res = resultOpt.get();
                                    scheduleOnWorld(world, skillId, "onProjectileHit", () -> {
                                        try {
                                            if (epoch.get() != expectedEpoch || !cast.present()) return;
                                            perf.run(() -> {
                                                if (res.has("state") && res.get("state").isJsonObject()) {
                                                    state.entrySet().clear();
                                                    res.getAsJsonObject("state").entrySet().forEach(
                                                            e -> state.add(e.getKey(), e.getValue().deepCopy()));
                                                }
                                                applyCommands(skillId, cast, ScriptCommandCodec.array(res, "commands"));
                                            });
                                        } finally {
                                            step.complete(null);
                                        }
                                    }, () -> step.complete(null));
                                });
                    } catch (RuntimeException failure) {
                        reportAsyncFailure(skillId, "onProjectileHit", failure);
                        step.complete(null);
                    }
                };
                if (Perf.onTickThread()) {
                    dispatch.run();
                } else {
                    scheduleOnWorld(world, skillId, "onProjectileHit", dispatch, () -> step.complete(null));
                }
                return step;
            });
        }
    }

    private void handleSpawnSummon(String skillId, SkillEffects.Cast cast, JsonObject cmd) {
        String summonId = ScriptCommandCodec.string(cmd, "summonId", "summon");
        Vec initialOrigin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), cast.player().getPosition().asVec().add(0, 1.0, 0));
        int durationTicks = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 160), 5, 20 * 300);
        int tickInterval = Math.clamp(ScriptCommandCodec.integer(cmd, "tickIntervalTicks", 10), 1, 20 * 10);
        int maxCount = Math.clamp(ScriptCommandCodec.integer(cmd, "maxCount", 3), 1, 16);
        boolean followCaster = ScriptCommandCodec.bool(cmd, "followCaster", false);
        double orbitRadius = Math.clamp(ScriptCommandCodec.number(cmd, "orbitRadius", 0.0), 0.0, 12.0);
        double orbitSpeedDeg = Math.clamp(ScriptCommandCodec.number(cmd, "orbitSpeedDeg", 18.0), -180.0, 180.0);
        double heightOffset = Math.clamp(ScriptCommandCodec.number(cmd, "heightOffset", 1.2), -2.0, 8.0);
        String itemModel = ScriptCommandCodec.string(cmd, "itemModel", "");
        String material = ScriptCommandCodec.string(cmd, "material", "minecraft:paper");
        boolean hasParticle = cmd.has("particle") || cmd.has("rgb");
        Particle ambient = hasParticle ? ScriptCommandCodec.resolveParticle(cmd, "particle", "enchant") : null;
        JsonObject summonState = ScriptCommandCodec.object(cmd, "state").deepCopy();

        Set<Entity> visuals = visualsFor(cast.player());
        Set<Task> tracked = tasksFor(cast.player());
        String key = skillId + ":" + summonId;
        var summonMap = playerSummons.computeIfAbsent(cast.player().getUuid(), ignored -> new ConcurrentHashMap<>());
        List<ActiveSummon> bucket = summonMap.computeIfAbsent(key, ignored -> new ArrayList<>());
        synchronized (bucket) {
            while (bucket.size() >= maxCount) {
                ActiveSummon oldest = bucket.remove(0);
                oldest.stop();
                if (oldest.visual() != null) visuals.remove(oldest.visual());
                if (oldest.task() != null) tracked.remove(oldest.task());
            }
        }

        Entity modelEntity = itemModel.isBlank() ? null
                : ScriptDisplayVisuals.spawnModelFollower(cast.instance(), initialOrigin, material, itemModel, cmd.get("modelScale"), visuals);

        int maxTicks = Math.max(1, durationTicks / tickInterval);
        int[] tickIndex = { 0 };
        double[] angleDeg = { 0.0 };
        ActiveSummon[] handleRef = new ActiveSummon[1];
        AtomicBoolean cancelled = new AtomicBoolean();
        AtomicBoolean inFlight = new AtomicBoolean();
        AtomicLong epoch = playerEpoch(cast.player().getUuid());
        long expectedEpoch = epoch.get();
        Instance world = cast.instance();
        PerfSection perf = Perf.scriptSection("skill", skillId);
        Runnable releaseVisuals = () -> {
            if (modelEntity != null && !modelEntity.isRemoved()) modelEntity.remove();
            if (modelEntity != null) visuals.remove(modelEntity);
            if (handleRef[0] != null) {
                if (handleRef[0].task() != null && handleRef[0].task().isAlive()) handleRef[0].task().cancel();
                tracked.remove(handleRef[0].task());
                synchronized (bucket) {
                    bucket.remove(handleRef[0]);
                    if (bucket.isEmpty()) {
                        summonMap.remove(key, bucket);
                    }
                }
            }
        };
        Runnable cancelAndCleanup = () -> {
            cancelled.set(true);
            releaseVisuals.run();
        };

        Task task = world.scheduler().scheduleTask(PERF_SUMMON.wrapSupplier(() -> {
            if (cancelled.get() || !cast.present()) {
                cancelAndCleanup.run();
                return TaskSchedule.stop();
            }
            if (tickIndex[0] >= maxTicks) {
                // 自然満了では投入済みの最終ティック結果が落ちないよう cancelled を立てずに見た目とタスクのみ回収する。
                releaseVisuals.run();
                return TaskSchedule.stop();
            }
            Vec origin;
            if (followCaster) {
                Vec base = cast.player().getPosition().asVec().add(0, heightOffset, 0);
                if (orbitRadius > 0.05) {
                    double rad = Math.toRadians(angleDeg[0]);
                    origin = base.add(Math.cos(rad) * orbitRadius, 0.0, Math.sin(rad) * orbitRadius);
                    angleDeg[0] = (angleDeg[0] + orbitSpeedDeg) % 360.0;
                } else {
                    origin = base;
                }
            } else {
                origin = initialOrigin;
            }
            if (modelEntity != null && !modelEntity.isRemoved() && modelEntity.getInstance() == world) {
                modelEntity.teleport(new Pos(origin.x(), origin.y(), origin.z()));
            }
            if (ambient != null) {
                SkillVisuals.cloud(world, origin, ambient, new Vec(0.25, 0.25, 0.25), 0.02f, 4);
            }
            if (supportsHook(skillId, "onSummonTick") && inFlight.compareAndSet(false, true)) {
                int currentTick = tickIndex[0];
                try {
                    var enemiesArr = new JsonArray();
                    for (LivingEntity e : cast.targeting().sphere(world, origin, NEARBY_SEARCH_RADIUS, MAX_NEARBY_ENEMIES, false)) {
                        enemiesArr.add(ScriptCommandCodec.entitySnapshot(e, origin));
                    }
                    var alliesArr = new JsonArray();
                    for (Player other : world.getPlayers()) {
                        if (other.isDead() || !cast.resources().sameParty(cast.player(), other)) continue;
                        if (other.getPosition().distanceSquared(origin) <= NEARBY_SEARCH_RADIUS * NEARBY_SEARCH_RADIUS) {
                            alliesArr.add(ScriptCommandCodec.entitySnapshot(other, origin));
                        }
                    }
                    // 召喚体中心の周辺探索で上書きするため、詠唱者中心の重複探索を省く。
                    var payload = buildCastPayload(skillId, cast, false, false);
                    payload.addProperty("summonId", summonId);
                    payload.addProperty("tickIndex", currentTick);
                    payload.add("origin", ScriptCommandCodec.vecToJson(origin));
                    payload.add("state", summonState.deepCopy());
                    payload.add("nearbyEnemies", enemiesArr);
                    payload.add("nearbyAllies", alliesArr);
                    runtime.invokeAsync(ScriptRegistry.Kind.SKILL, skillId, "onSummonTick", payload).whenComplete((resultOpt, error) -> {
                        if (error != null) {
                            reportAsyncFailure(skillId, "onSummonTick", error);
                            inFlight.set(false);
                            return;
                        }
                        clearAsyncFailure(skillId, "onSummonTick");
                        if (resultOpt == null || resultOpt.isEmpty() || cancelled.get() || epoch.get() != expectedEpoch) {
                            inFlight.set(false);
                            return;
                        }
                        JsonObject res = resultOpt.get();
                        scheduleOnWorld(world, skillId, "onSummonTick", () -> {
                            try {
                                if (cancelled.get() || epoch.get() != expectedEpoch || !cast.present()) return;
                                perf.run(() -> {
                                    if (res.has("state") && res.get("state").isJsonObject()) {
                                        summonState.entrySet().clear();
                                        res.getAsJsonObject("state").entrySet().forEach(e -> summonState.add(e.getKey(), e.getValue().deepCopy()));
                                    }
                                    applyCommands(skillId, cast, ScriptCommandCodec.array(res, "commands"));
                                    if (ScriptCommandCodec.bool(res, "despawn", false)) {
                                        cancelAndCleanup.run();
                                    }
                                });
                            } finally {
                                inFlight.set(false);
                            }
                        }, () -> inFlight.set(false));
                    });
                } catch (RuntimeException failure) {
                    inFlight.set(false);
                    throw failure;
                }
            }
            tickIndex[0]++;
            return TaskSchedule.tick(tickInterval);
        }), TaskSchedule.nextTick());

        handleRef[0] = new ActiveSummon(key, task, modelEntity, cancelled);
        tracked.add(task);
        synchronized (bucket) {
            bucket.add(handleRef[0]);
        }
    }

    private void handleDespawnSummon(String skillId, SkillEffects.Cast cast, JsonObject cmd) {
        var summonMap = playerSummons.get(cast.player().getUuid());
        if (summonMap == null) return;
        String summonId = ScriptCommandCodec.string(cmd, "summonId", "");
        Set<Entity> visuals = visualsFor(cast.player());
        Set<Task> tracked = tasksFor(cast.player());
        if (!summonId.isBlank()) {
            List<ActiveSummon> bucket = summonMap.remove(skillId + ":" + summonId);
            if (bucket != null) {
                synchronized (bucket) {
                    for (ActiveSummon s : bucket) {
                        s.stop();
                        if (s.visual() != null) visuals.remove(s.visual());
                        if (s.task() != null) tracked.remove(s.task());
                    }
                    bucket.clear();
                }
            }
            return;
        }
        String prefix = skillId + ":";
        for (var entry : List.copyOf(summonMap.entrySet())) {
            if (!entry.getKey().startsWith(prefix)) continue;
            List<ActiveSummon> bucket = summonMap.remove(entry.getKey());
            if (bucket != null) {
                synchronized (bucket) {
                    for (ActiveSummon s : bucket) {
                        s.stop();
                        if (s.visual() != null) visuals.remove(s.visual());
                        if (s.task() != null) tracked.remove(s.task());
                    }
                    bucket.clear();
                }
            }
        }
    }

    private static boolean inZoneShape(
            String shape, Vec origin, Vec direction, Vec target,
            double radius, double innerRadius, double length, double width) {
        Vec delta = target.sub(origin);
        if (Math.abs(delta.y()) > 3.0) return false;
        return switch (shape) {
            case "ring" -> {
                double hSq = delta.x() * delta.x() + delta.z() * delta.z();
                yield hSq >= innerRadius * innerRadius && hSq <= radius * radius;
            }
            case "line" -> {
                Vec flatDir = ScriptCommandCodec.normalizeOrDefault(direction.withY(0), new Vec(0, 0, 1));
                Vec right = ScriptCommandCodec.rightVector(flatDir);
                Vec flatDelta = delta.withY(0);
                double along = flatDelta.dot(flatDir);
                yield along >= -0.25 && along <= length && Math.abs(flatDelta.dot(right)) <= width * 0.5;
            }
            default -> delta.x() * delta.x() + delta.z() * delta.z() <= radius * radius;
        };
    }

    private void handleSound(SkillEffects.Cast cast, JsonObject cmd) {
        String sound = ScriptCommandCodec.string(cmd, "sound", "");
        if (sound.isBlank()) return;
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), cast.player().getPosition().asVec());
        float volume = (float) Math.clamp(ScriptCommandCodec.number(cmd, "volume", 1.0), 0.0, 4.0);
        float pitch = (float) Math.clamp(ScriptCommandCodec.number(cmd, "pitch", 1.0), 0.2, 2.5);
        ScriptCommandCodec.safeSound(cast.instance(), origin, sound, volume, pitch);
    }

    private void handleRecoverResource(SkillEffects.Cast cast, JsonObject cmd) {
        String resource = ScriptCommandCodec.string(cmd, "resource", "MANA").toUpperCase(Locale.ROOT);
        double amount = ScriptCommandCodec.number(cmd, "amount", 0.0);
        double ratio = Math.clamp(ScriptCommandCodec.number(cmd, "ratio", 0.0), -1.0, 1.0);
        int durationTicks = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 0), 0, 20 * 300);
        boolean respectHealingBlocked = ScriptCommandCodec.bool(cmd, "respectHealingBlocked", false);
        boolean blocked = respectHealingBlocked && SkillConditions.healingBlocked(cast.player());

        switch (resource) {
            case "ENERGY" -> {
                double total = amount + cast.resources().currentResourceMaximum(cast.player(), Resource.ENERGY) * ratio;
                if (total > 0 && !blocked) cast.recoverEnergy(cast.player(), total);
                else if (total < 0) cast.resources().consume(cast.player(), Map.of(Resource.ENERGY, -total));
            }
            case "SHIELD" -> {
                double total = amount + cast.player().getAttributeValue(Attribute.MAX_HEALTH) * ratio;
                if (total > 0 && !blocked) {
                    if (durationTicks > 0) cast.resources().grantTemporaryShield(cast.player(), total, durationTicks);
                    else cast.recoverShield(cast.player(), total);
                } else if (total < 0) {
                    cast.resources().consumeShield(cast.player(), -total);
                }
            }
            default -> {
                double total = amount + cast.resources().currentResourceMaximum(cast.player(), Resource.MANA) * ratio;
                if (total > 0 && !blocked) cast.recoverMana(cast.player(), total);
                else if (total < 0) cast.resources().consume(cast.player(), Map.of(Resource.MANA, -total));
            }
        }
    }

    private void handleScheduleTimer(String skillId, SkillEffects.Cast cast, JsonObject cmd) {
        if (!runtime.supports(ScriptRegistry.Kind.SKILL, skillId, "onTimer")) return;
        String timerId = ScriptCommandCodec.string(cmd, "timerId", "default");
        int delayTicks = Math.clamp(ScriptCommandCodec.integer(cmd, "delayTicks", 10), 1, 20 * 120);
        int repeatTicks = Math.clamp(ScriptCommandCodec.integer(cmd, "repeatTicks", 0), 0, 20 * 60);
        int maxRuns = Math.clamp(ScriptCommandCodec.integer(cmd, "maxRuns", repeatTicks > 0 ? 10 : 1), 1, 200);
        boolean sync = ScriptCommandCodec.bool(cmd, "sync", false);
        boolean includeNearby = ScriptCommandCodec.bool(cmd, "includeNearby", true);
        JsonObject timerState = ScriptCommandCodec.object(cmd, "state").deepCopy();

        Set<Task> tracked = tasksFor(cast.player());
        Map<String, NamedTimer> named = namedTimersFor(cast.player());
        String key = skillId + ":" + timerId;
        NamedTimer previous = named.remove(key);
        if (previous != null) {
            previous.stop();
            tracked.remove(previous.task());
        }

        int[] runIndex = { 0 };
        NamedTimer[] handleRef = new NamedTimer[1];
        AtomicBoolean cancelled = new AtomicBoolean();
        AtomicBoolean inFlight = new AtomicBoolean();
        AtomicLong epoch = playerEpoch(cast.player().getUuid());
        long expectedEpoch = epoch.get();
        Instance world = cast.instance();
        PerfSection perf = Perf.scriptSection("skill", skillId);
        Runnable releaseHandle = () -> {
            if (handleRef[0] != null) {
                tracked.remove(handleRef[0].task());
                named.remove(key, handleRef[0]);
            }
        };
        Task task = world.scheduler().scheduleTask(PERF_TIMER.wrapSupplier(() -> {
            if (cancelled.get() || !cast.present() || runIndex[0] >= maxRuns) {
                releaseHandle.run();
                return TaskSchedule.stop();
            }
            if (!sync && !inFlight.compareAndSet(false, true)) {
                return repeatTicks > 0 ? TaskSchedule.tick(repeatTicks) : TaskSchedule.tick(1);
            }
            int currentRun = runIndex[0];
            runIndex[0]++;
            boolean lastRun = repeatTicks <= 0 || runIndex[0] >= maxRuns;
            if (sync) {
                boolean timedOutOrEmpty;
                try {
                    JsonObject payload = perf.call(() -> buildTimerPayload(
                            skillId, cast, timerId, currentRun, timerState, includeNearby));
                    var resultOpt = runtime.invokeSync(
                            ScriptRegistry.Kind.SKILL, skillId, "onTimer", payload, SYNC_TIMER_TIMEOUT);
                    timedOutOrEmpty = resultOpt.isEmpty();
                    if (!timedOutOrEmpty) {
                        clearAsyncFailure(skillId, "onTimer");
                        if (cancelled.get() || epoch.get() != expectedEpoch || !cast.present()) {
                            releaseHandle.run();
                            return TaskSchedule.stop();
                        }
                        // 単発・最終回はコマンド適用直前まで named に残し、同名再登録を消さない。
                        if (lastRun) releaseHandle.run();
                        JsonObject res = resultOpt.get();
                        perf.run(() -> applyTimerResult(skillId, cast, timerState, res));
                    }
                } catch (RuntimeException failure) {
                    releaseHandle.run();
                    throw failure;
                }
                if (lastRun || cancelled.get() || epoch.get() != expectedEpoch || !cast.present()
                        || (handleRef[0] != null && named.get(key) != handleRef[0])) {
                    releaseHandle.run();
                    return TaskSchedule.stop();
                }
                // タイムアウト・失敗時は単一 GraalJS ワーカーのキュー蓄積を抑えるため待機を少し広げる。
                return TaskSchedule.tick(timedOutOrEmpty ? Math.max(repeatTicks, 4) : repeatTicks);
            }
            try {
                JsonObject payload = perf.call(() -> buildTimerPayload(
                        skillId, cast, timerId, currentRun, timerState, includeNearby));
                runtime.invokeAsync(ScriptRegistry.Kind.SKILL, skillId, "onTimer", payload).whenComplete((resultOpt, error) -> {
                    if (error != null) {
                        reportAsyncFailure(skillId, "onTimer", error);
                        if (lastRun) releaseHandle.run();
                        inFlight.set(false);
                        return;
                    }
                    clearAsyncFailure(skillId, "onTimer");
                    if (resultOpt == null || resultOpt.isEmpty() || cancelled.get() || epoch.get() != expectedEpoch) {
                        if (lastRun) releaseHandle.run();
                        inFlight.set(false);
                        return;
                    }
                    JsonObject res = resultOpt.get();
                    scheduleOnWorld(world, skillId, "onTimer", () -> {
                        try {
                            if (cancelled.get() || epoch.get() != expectedEpoch || !cast.present()) return;
                            // 単発・最終回はコマンド適用直前まで named に残し、発火直前の cancelTimer / 同名上書きを効かせる。
                            if (lastRun) releaseHandle.run();
                            perf.run(() -> applyTimerResult(skillId, cast, timerState, res));
                        } finally {
                            if (lastRun) releaseHandle.run();
                            inFlight.set(false);
                        }
                    }, () -> {
                        if (lastRun) releaseHandle.run();
                        inFlight.set(false);
                    });
                });
            } catch (RuntimeException failure) {
                if (lastRun) releaseHandle.run();
                inFlight.set(false);
                throw failure;
            }
            if (lastRun || cancelled.get() || (handleRef[0] != null && named.get(key) != handleRef[0])) {
                if (!lastRun) releaseHandle.run();
                return TaskSchedule.stop();
            }
            return TaskSchedule.tick(repeatTicks);
        }), TaskSchedule.tick(delayTicks));
        handleRef[0] = new NamedTimer(task, cancelled);
        tracked.add(task);
        named.put(key, handleRef[0]);
    }

    private JsonObject buildTimerPayload(String skillId, SkillEffects.Cast cast, String timerId,
                                         int runIndex, JsonObject timerState, boolean includeNearby) {
        var built = buildCastPayload(skillId, cast, includeNearby, includeNearby);
        if (!includeNearby) {
            built.add("nearbyEnemies", new JsonArray());
            built.add("nearbyAllies", new JsonArray());
        }
        built.addProperty("timerId", timerId);
        built.addProperty("runIndex", runIndex);
        built.add("state", timerState.deepCopy());
        return built;
    }

    private void applyTimerResult(String skillId, SkillEffects.Cast cast, JsonObject timerState, JsonObject res) {
        if (res.has("state") && res.get("state").isJsonObject()) {
            timerState.entrySet().clear();
            res.getAsJsonObject("state").entrySet().forEach(e -> timerState.add(e.getKey(), e.getValue().deepCopy()));
        }
        applyCommands(skillId, cast, ScriptCommandCodec.array(res, "commands"));
    }

    private void handleCancelTimer(String skillId, SkillEffects.Cast cast, JsonObject cmd) {
        String timerId = ScriptCommandCodec.string(cmd, "timerId", "");
        if (timerId.isBlank()) return;
        Map<String, NamedTimer> named = playerNamedTimers.get(cast.player().getUuid());
        if (named == null) return;
        Set<Task> tracked = playerTasks.get(cast.player().getUuid());
        NamedTimer t = named.remove(skillId + ":" + timerId);
        if (t != null) {
            t.stop();
            if (tracked != null) tracked.remove(t.task());
        }
    }

    private void handleTelegraph(SkillEffects.Cast cast, JsonObject cmd) {
        String shape = ScriptCommandCodec.string(cmd, "shape", "circle").toLowerCase(Locale.ROOT);
        boolean beamLike = "beam".equals(shape) || "ray".equals(shape);
        Vec defaultOrigin = beamLike
                ? cast.player().getPosition().asVec().add(0, cast.player().getEyeHeight(), 0)
                : cast.player().getPosition().asVec();
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), defaultOrigin);
        Vec direction = ScriptCommandCodec.normalizeOrDefault(
                ScriptCommandCodec.jsonToVec(cmd.get("direction"), cast.player().getPosition().direction()),
                cast.forward());
        double radius = beamLike
                ? Math.clamp(ScriptCommandCodec.number(cmd, "radius",
                        ScriptCommandCodec.number(cmd, "padding", 0.5)), 0.25, 4.0)
                : Math.clamp(ScriptCommandCodec.number(cmd, "radius", 3.5), 0.25, 32.0);
        double innerRadius = Math.clamp(ScriptCommandCodec.number(cmd, "innerRadius", 0.0), 0.0, Math.max(0.0, radius - 0.1));
        double length = beamLike
                ? Math.clamp(ScriptCommandCodec.number(cmd, "length",
                        ScriptCommandCodec.number(cmd, "range", 12.0)), 0.4, 64.0)
                : Math.clamp(ScriptCommandCodec.number(cmd, "length", 8.0), 0.4, 48.0);
        double width = Math.clamp(ScriptCommandCodec.number(cmd, "width", beamLike ? radius * 2.0 : 2.5), 0.3, 24.0);
        double height = Math.clamp(ScriptCommandCodec.number(cmd, "height", 0.0), 0.0, 32.0);
        double angle = Math.clamp(ScriptCommandCodec.number(cmd, "angle", 60.0), 5.0, 360.0);
        double startAngle = ScriptCommandCodec.number(cmd, "startAngle", -angle * 0.5);
        double endAngle = ScriptCommandCodec.number(cmd, "endAngle", angle * 0.5);
        boolean clipBlocks = ScriptCommandCodec.bool(cmd, "clipBlocks", beamLike);
        if (clipBlocks && beamLike) {
            var hit = dev.astralrecord.server.feature.skill.effect.SkillTargeting.blockHit(
                    cast.instance(), origin, direction.mul(length));
            if (hit != null) length = Math.max(0.4, origin.distance(hit.position()));
        }
        double effectiveLength = length;
        int durationTicks = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 20), 2, 200);
        Particle particle = ScriptCommandCodec.resolveParticle(cmd, "particle", "flame");
        java.util.function.Predicate<Player> viewers = viewer ->
                dev.astralrecord.server.feature.player.setting.PlayerSettings.enabled(
                        viewer, dev.astralrecord.server.feature.player.setting.PlayerSettingKey.ATTACK_TELEGRAPH_DISPLAY);

        Set<Task> tracked = tasksFor(cast.player());
        int interval = 4;
        int[] remaining = { Math.max(1, durationTicks / interval) };
        Task[] taskRef = new Task[1];
        taskRef[0] = cast.instance().scheduler().scheduleTask(PERF_TELEGRAPH.wrapSupplier(() -> {
            if (!cast.present() || remaining[0]-- <= 0) {
                if (taskRef[0] != null) tracked.remove(taskRef[0]);
                return TaskSchedule.stop();
            }
            ScriptCommandCodec.renderTelegraph(cast.instance(), shape, origin, direction,
                    radius, innerRadius, effectiveLength, width, height, angle, startAngle, endAngle, particle, viewers);
            return TaskSchedule.tick(interval);
        }), TaskSchedule.nextTick());
        tracked.add(taskRef[0]);
    }

    private static LivingEntity findLivingEntity(Instance instance, String uuidText) {
        if (instance == null || uuidText == null || uuidText.isBlank()) return null;
        try {
            Entity entity = instance.getEntityByUuid(UUID.fromString(uuidText));
            return entity instanceof LivingEntity living ? living : null;
        } catch (IllegalArgumentException ignored) {
            // 不正な UUID 文字列は無視する。
        }
        return null;
    }

    private static boolean isSolidBlock(Instance instance, Vec point) {
        return instance.getBlock(point.blockX(), point.blockY(), point.blockZ()).solid();
    }
}
