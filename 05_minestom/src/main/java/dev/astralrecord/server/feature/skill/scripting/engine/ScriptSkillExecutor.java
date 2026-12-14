package dev.astralrecord.server.feature.skill.scripting.engine;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.skill.effect.SkillBuffs;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillMovement;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;
import dev.astralrecord.server.infrastructure.scripting.DynamicContentRuntime;
import dev.astralrecord.server.infrastructure.scripting.ScriptRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.Instance;
import net.minestom.server.particle.Particle;
import net.minestom.server.timer.TaskSchedule;

/**
 * TypeScript スキル（defineSkill + onCast / onTimer / onProjectileHit）を
 * Java 側の汎用プリミティブで実行するエンジン。
 */
public final class ScriptSkillExecutor {
    private static final Duration SYNC_TIMEOUT = Duration.ofMillis(120);
    private static final int MAX_COMMANDS_PER_INVOCATION = 128;
    private static final double NEARBY_SEARCH_RADIUS = 24.0;
    private static final int MAX_NEARBY_ENEMIES = 16;

    private final DynamicContentRuntime runtime;

    public ScriptSkillExecutor(DynamicContentRuntime runtime) {
        this.runtime = Objects.requireNonNull(runtime);
    }

    public boolean supports(String implementationId) {
        return implementationId != null && runtime.supports(ScriptRegistry.Kind.SKILL, implementationId, "onCast");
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

    private JsonObject buildCastPayload(String skillId, SkillEffects.Cast cast) {
        var payload = new JsonObject();
        payload.addProperty("skillId", skillId);
        payload.add("caster", ScriptCommandCodec.entitySnapshot(cast.player(), null));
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
        payload.addProperty("weaponTag", cast.weaponTag() == null ? "" : cast.weaponTag());
        payload.add("nearbyEnemies", nearbyEnemies(cast));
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

    private void applyCommands(String skillId, SkillEffects.Cast cast, JsonArray commands) {
        if (!cast.present() || commands == null || commands.isEmpty()) return;
        int limit = Math.min(commands.size(), MAX_COMMANDS_PER_INVOCATION);
        for (int i = 0; i < limit; i++) {
            if (!cast.present()) return;
            JsonElement element = commands.get(i);
            if (!(element instanceof JsonObject cmd)) continue;
            String type = ScriptCommandCodec.string(cmd, "type", "");
            switch (type) {
                case "damageArea" -> handleDamageArea(cast, cmd);
                case "damageEntity" -> handleDamageEntity(cast, cmd);
                case "heal" -> handleHeal(cast, cmd);
                case "buff" -> handleBuff(cast, cmd);
                case "condition" -> handleCondition(cast, cmd);
                case "velocity" -> handleVelocity(cast, cmd);
                case "teleport" -> handleTeleport(cast, cmd);
                case "spawnProjectile" -> handleSpawnProjectile(skillId, cast, cmd);
                case "particle" -> handleParticle(cast, cmd);
                case "sound" -> handleSound(cast, cmd);
                case "recoverResource" -> handleRecoverResource(cast, cmd);
                case "scheduleTimer" -> handleScheduleTimer(skillId, cast, cmd);
                case "telegraph" -> handleTelegraph(cast, cmd);
                case "spawnDisplay" -> ScriptDisplayVisuals.spawnDisplay(
                        cast.instance(), cmd, cast.player().getPosition().asVec().add(0, 1.0, 0),
                        cast.player().getPosition().yaw(), null, null);
                case "playSprite" -> ScriptDisplayVisuals.playSprite(
                        cast.instance(), cmd, cast.player().getPosition().asVec().add(0, 1.0, 0),
                        null, null);
                default -> { }
            }
        }
    }

    private void handleDamageArea(SkillEffects.Cast cast, JsonObject cmd) {
        String shape = ScriptCommandCodec.string(cmd, "shape", "sphere").toLowerCase(Locale.ROOT);
        Vec defaultOrigin = cast.player().getPosition().asVec();
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), defaultOrigin);
        Vec direction = ScriptCommandCodec.normalizeOrDefault(
                ScriptCommandCodec.jsonToVec(cmd.get("direction"), cast.player().getPosition().direction()),
                cast.forward());
        int maxTargets = Math.clamp(ScriptCommandCodec.integer(cmd, "maxTargets", 8), 1, 64);
        boolean requireLos = ScriptCommandCodec.bool(cmd, "requireLineOfSight", true);

        List<LivingEntity> targets = switch (shape) {
            case "radius" -> {
                double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 3.5), 0.25, 48.0);
                double height = Math.clamp(ScriptCommandCodec.number(cmd, "height", radius), 0.25, 48.0);
                yield cast.targeting().radius(cast.instance(), origin, radius, height, maxTargets, requireLos);
            }
            case "cone" -> {
                double range = Math.clamp(ScriptCommandCodec.number(cmd, "range", 6.0), 0.5, 48.0);
                double angle = Math.clamp(ScriptCommandCodec.number(cmd, "angle", 60.0), 5.0, 360.0);
                Vec eye = ScriptCommandCodec.jsonToVec(cmd.get("origin"), cast.player().getPosition().asVec().add(0, cast.player().getEyeHeight(), 0));
                yield cast.targeting().cone(cast.instance(), defaultOrigin, eye, direction, range, angle, maxTargets);
            }
            case "arc" -> {
                double range = Math.clamp(ScriptCommandCodec.number(cmd, "range", 4.5), 0.5, 48.0);
                double start = ScriptCommandCodec.number(cmd, "startAngle", -45.0);
                double end = ScriptCommandCodec.number(cmd, "endAngle", 45.0);
                Vec right = ScriptCommandCodec.rightVector(direction);
                yield cast.targeting().arc(cast.instance(), origin, direction, right, range, start, end, maxTargets);
            }
            case "line" -> {
                double range = Math.clamp(ScriptCommandCodec.number(cmd, "range", 12.0), 0.5, 64.0);
                double padding = Math.clamp(ScriptCommandCodec.number(cmd, "padding", 0.6), 0.1, 4.0);
                yield cast.targeting().line(cast.instance(), origin, direction, range, padding, requireLos)
                        .limit(maxTargets)
                        .map(hit -> hit.entity())
                        .toList();
            }
            default -> {
                double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 3.5), 0.25, 48.0);
                yield cast.targeting().sphere(cast.instance(), origin, radius, maxTargets, requireLos);
            }
        };

        SkillDamage.Attack attack = ScriptCommandCodec.parseAttack(ScriptCommandCodec.string(cmd, "attack", "MAGIC"));
        SkillDamage.Element element = ScriptCommandCodec.parseElement(ScriptCommandCodec.string(cmd, "element", "NONE"));
        double ratio = Math.clamp(ScriptCommandCodec.number(cmd, "ratio", 1.0), 0.0, 100.0);
        double knockback = Math.clamp(ScriptCommandCodec.number(cmd, "knockback", 0.0), -5.0, 5.0);
        String hitParticle = ScriptCommandCodec.string(cmd, "hitParticle", "");
        String hitSound = ScriptCommandCodec.string(cmd, "hitSound", "");

        for (LivingEntity target : targets) {
            var hit = cast.strike(target, attack, element, ratio);
            if (!hit.damaged()) continue;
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
            if (!hitSound.isBlank()) {
                cast.sound(target.getPosition().asVec(), hitSound, 0.8f, 1.0f);
            }
        }
    }

    private void handleDamageEntity(SkillEffects.Cast cast, JsonObject cmd) {
        LivingEntity target = findLivingEntity(cast.instance(), ScriptCommandCodec.string(cmd, "targetId", ""));
        if (target == null || !cast.targeting().canHit(cast.instance(), target)) return;
        SkillDamage.Attack attack = ScriptCommandCodec.parseAttack(ScriptCommandCodec.string(cmd, "attack", "MAGIC"));
        SkillDamage.Element element = ScriptCommandCodec.parseElement(ScriptCommandCodec.string(cmd, "element", "NONE"));
        double ratio = Math.clamp(ScriptCommandCodec.number(cmd, "ratio", 1.0), 0.0, 100.0);
        var hit = cast.strike(target, attack, element, ratio);
        double knockback = Math.clamp(ScriptCommandCodec.number(cmd, "knockback", 0.0), -5.0, 5.0);
        if (hit.damaged() && Math.abs(knockback) > 1.0e-4) {
            Vec pushDir = ScriptCommandCodec.normalizeOrDefault(
                    target.getPosition().asVec().sub(cast.player().getPosition().asVec()).withY(0), cast.forward());
            SkillMovement.applyMobVelocity(cast, target, pushDir.mul(knockback).withY(0.25));
        }
    }

    private void handleHeal(SkillEffects.Cast cast, JsonObject cmd) {
        String targetMode = ScriptCommandCodec.string(cmd, "target", "self").toLowerCase(Locale.ROOT);
        double flat = Math.max(0.0, ScriptCommandCodec.number(cmd, "amount", 0.0));
        double percent = Math.clamp(ScriptCommandCodec.number(cmd, "percentMaxHealth", 0.0), 0.0, 1.0);
        List<Player> recipients = new ArrayList<>();
        if ("partyradius".equals(targetMode)) {
            double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 8.0), 0.5, 48.0);
            Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), cast.player().getPosition().asVec());
            for (Player other : cast.instance().getPlayers()) {
                if (other.isDead() || !cast.resources().sameParty(cast.player(), other)) continue;
                if (other.getPosition().distanceSquared(origin) <= radius * radius) recipients.add(other);
            }
        } else {
            recipients.add(cast.player());
        }
        double recoveryScale = cast.hpRecoveryMultiplier();
        for (Player recipient : recipients) {
            if (Boolean.TRUE.equals(recipient.getTag(SkillEffects.HEALING_BLOCKED))) continue;
            double maxHp = recipient.getAttributeValue(Attribute.MAX_HEALTH);
            double healAmount = (flat + maxHp * percent) * recoveryScale;
            if (healAmount <= 0) continue;
            float before = recipient.getHealth();
            float after = (float) Math.min(maxHp, before + healAmount);
            if (after > before) {
                recipient.setHealth(after);
                cast.resources().healed(cast.player(), recipient, after - before);
            }
        }
    }

    private void handleBuff(SkillEffects.Cast cast, JsonObject cmd) {
        String targetMode = ScriptCommandCodec.string(cmd, "target", "self").toLowerCase(Locale.ROOT);
        LivingEntity target = "entity".equals(targetMode)
                ? findLivingEntity(cast.instance(), ScriptCommandCodec.string(cmd, "targetId", ""))
                : cast.player();
        if (target == null) return;
        String buffId = ScriptCommandCodec.string(cmd, "buffId", "ts_buff");
        long duration = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 60), 1, 20 * 600);
        boolean negative = ScriptCommandCodec.bool(cmd, "negative", false);
        List<SkillBuffs.Modifier> modifiers = ScriptCommandCodec.parseModifiers(ScriptCommandCodec.array(cmd, "modifiers"));
        if (!modifiers.isEmpty()) {
            cast.buff(target, buffId, duration, modifiers, negative);
        }
    }

    private void handleCondition(SkillEffects.Cast cast, JsonObject cmd) {
        LivingEntity target = findLivingEntity(cast.instance(), ScriptCommandCodec.string(cmd, "targetId", ""));
        if (target == null) return;
        SkillConditions.Type type = ScriptCommandCodec.parseCondition(ScriptCommandCodec.string(cmd, "condition", ""));
        if (type == null) return;
        long duration = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 60), 1, 20 * 300);
        double power = Math.clamp(ScriptCommandCodec.number(cmd, "power", 1.0), 0.0, 10.0);
        cast.condition(target, type, 100.0, duration, power);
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
        if (cmd.has("forwardDistance")) {
            double dist = Math.clamp(ScriptCommandCodec.number(cmd, "forwardDistance", 4.0), -24.0, 24.0);
            if (dist >= 0) SkillMovement.dash(cast, dist);
            else SkillMovement.backstep(cast, -dist);
            return;
        }
        Vec targetPos = ScriptCommandCodec.jsonToVec(cmd.get("position"), null);
        if (targetPos != null && cast.instance().isChunkLoaded(targetPos)) {
            Pos current = cast.player().getPosition();
            cast.player().teleport(new Pos(targetPos.x(), targetPos.y(), targetPos.z(), current.yaw(), current.pitch()));
        }
    }

    private void handleSpawnProjectile(String skillId, SkillEffects.Cast cast, JsonObject cmd) {
        Vec eyeDefault = cast.player().getPosition().asVec().add(0, cast.player().getEyeHeight(), 0);
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), eyeDefault);
        Vec direction = ScriptCommandCodec.normalizeOrDefault(
                ScriptCommandCodec.jsonToVec(cmd.get("direction"), cast.player().getPosition().direction()),
                cast.forward());
        double speed = Math.clamp(ScriptCommandCodec.number(cmd, "speed", 1.5), 0.2, 6.0);
        double range = Math.clamp(ScriptCommandCodec.number(cmd, "range", 18.0), 1.0, 64.0);
        double hitRadius = Math.clamp(ScriptCommandCodec.number(cmd, "hitRadius", 0.45), 0.1, 3.0);
        boolean piercing = ScriptCommandCodec.bool(cmd, "piercing", false);
        int maxHits = Math.clamp(ScriptCommandCodec.integer(cmd, "maxHits", piercing ? 8 : 1), 1, 32);
        Particle trail = ScriptCommandCodec.resolveParticle(ScriptCommandCodec.string(cmd, "trailParticle", "flame"));
        Particle hitFx = ScriptCommandCodec.resolveParticle(ScriptCommandCodec.string(cmd, "hitParticle", "crit"));
        String onHitTag = ScriptCommandCodec.string(cmd, "onHitTag", "default");
        JsonObject initialState = ScriptCommandCodec.object(cmd, "state").deepCopy();

        int totalSteps = Math.max(1, (int) Math.ceil(range / speed));
        Set<UUID> hitIds = new HashSet<>();
        Vec[] cursor = { origin };
        double[] traveled = { 0.0 };

        cast.instance().scheduler().scheduleTask(() -> {
            if (!cast.present()) return TaskSchedule.stop();
            double step = Math.min(speed, range - traveled[0]);
            if (step <= 1.0e-4) {
                notifyProjectileHit(skillId, cast, onHitTag, "range", cursor[0], direction, null, initialState);
                return TaskSchedule.stop();
            }
            Vec start = cursor[0];
            Vec next = start.add(direction.mul(step));
            SkillVisuals.line(cast.instance(), start, next, 0.45, trail);

            // Check block collision
            if (!cast.instance().isChunkLoaded(next) || isSolidBlock(cast.instance(), next)) {
                SkillVisuals.cloud(cast.instance(), next, hitFx, new Vec(0.25, 0.25, 0.25), 0.05f, 8);
                notifyProjectileHit(skillId, cast, onHitTag, "block", next, direction, null, initialState);
                return TaskSchedule.stop();
            }

            // Check entity hits along step
            var hits = cast.targeting().line(cast.instance(), start, direction, step, hitRadius, false).toList();
            for (var hit : hits) {
                LivingEntity victim = hit.entity();
                if (!hitIds.add(victim.getUuid())) continue;
                Vec impactPos = start.add(direction.mul(hit.distance()));
                SkillVisuals.cloud(cast.instance(), impactPos, hitFx, new Vec(0.25, 0.25, 0.25), 0.05f, 8);
                notifyProjectileHit(skillId, cast, onHitTag, "entity", impactPos, direction, victim, initialState);
                if (!piercing || hitIds.size() >= maxHits) {
                    return TaskSchedule.stop();
                }
            }

            cursor[0] = next;
            traveled[0] += step;
            if (traveled[0] >= range - 1.0e-4 || totalSteps <= 0) {
                notifyProjectileHit(skillId, cast, onHitTag, "range", next, direction, null, initialState);
                return TaskSchedule.stop();
            }
            return TaskSchedule.tick(1);
        }, TaskSchedule.nextTick());
    }

    private void notifyProjectileHit(String skillId, SkillEffects.Cast cast, String tag, String reason,
                                     Vec impactPos, Vec direction, LivingEntity target, JsonObject state) {
        if (!cast.present() || !runtime.supports(ScriptRegistry.Kind.SKILL, skillId, "onProjectileHit")) return;
        var payload = new JsonObject();
        payload.addProperty("skillId", skillId);
        payload.addProperty("tag", tag);
        payload.addProperty("reason", reason);
        payload.add("impactPosition", ScriptCommandCodec.vecToJson(impactPos));
        payload.add("direction", ScriptCommandCodec.vecToJson(direction));
        if (target != null) payload.add("target", ScriptCommandCodec.entitySnapshot(target, impactPos));
        payload.add("caster", ScriptCommandCodec.entitySnapshot(cast.player(), null));
        payload.add("params", cast.params() != null ? cast.params().deepCopy() : new JsonObject());
        var statsObj = new JsonObject();
        if (cast.stats() != null) cast.stats().forEach((k, v) -> {
            if (v != null && Double.isFinite(v)) statsObj.addProperty(k, v);
        });
        payload.add("stats", statsObj);
        payload.add("state", state.deepCopy());

        runtime.invokeAsync(ScriptRegistry.Kind.SKILL, skillId, "onProjectileHit", payload)
                .thenAccept(resultOpt -> resultOpt.ifPresent(result -> {
                    JsonArray commands = ScriptCommandCodec.array(result, "commands");
                    if (!commands.isEmpty()) {
                        cast.instance().scheduler().scheduleNextTick(() -> applyCommands(skillId, cast, commands));
                    }
                }));
    }

    private void handleParticle(SkillEffects.Cast cast, JsonObject cmd) {
        String pattern = ScriptCommandCodec.string(cmd, "pattern", "point").toLowerCase(Locale.ROOT);
        Particle particle = ScriptCommandCodec.resolveParticle(ScriptCommandCodec.string(cmd, "particle", "crit"));
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), cast.player().getPosition().asVec());
        switch (pattern) {
            case "cloud" -> {
                Vec spread = ScriptCommandCodec.jsonToVec(cmd.get("spread"), new Vec(0.3, 0.3, 0.3));
                float speed = (float) Math.clamp(ScriptCommandCodec.number(cmd, "speed", 0.05), 0.0, 5.0);
                int count = Math.clamp(ScriptCommandCodec.integer(cmd, "count", 10), 1, 100);
                SkillVisuals.cloud(cast.instance(), origin, particle, spread, speed, count);
            }
            case "ring" -> {
                double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 2.5), 0.2, 32.0);
                int points = Math.clamp(ScriptCommandCodec.integer(cmd, "points", 20), 4, 96);
                SkillVisuals.ring(cast.instance(), origin, radius, points, particle);
            }
            case "line" -> {
                Vec end = ScriptCommandCodec.jsonToVec(cmd.get("end"), origin.add(cast.forward().mul(6.0)));
                double spacing = Math.clamp(ScriptCommandCodec.number(cmd, "spacing", 0.4), 0.1, 4.0);
                SkillVisuals.line(cast.instance(), origin, end, spacing, particle);
            }
            case "arc" -> {
                Vec dir = ScriptCommandCodec.normalizeOrDefault(
                        ScriptCommandCodec.jsonToVec(cmd.get("direction"), cast.player().getPosition().direction()),
                        cast.forward());
                Vec right = ScriptCommandCodec.rightVector(dir);
                double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 3.0), 0.2, 32.0);
                double start = ScriptCommandCodec.number(cmd, "startAngle", -45.0);
                double end = ScriptCommandCodec.number(cmd, "endAngle", 45.0);
                int points = Math.clamp(ScriptCommandCodec.integer(cmd, "points", 16), 3, 64);
                SkillVisuals.arc(cast.instance(), origin, dir, right, radius, start, end, points, particle);
            }
            default -> SkillVisuals.point(cast.instance(), origin, particle);
        }
    }

    private void handleSound(SkillEffects.Cast cast, JsonObject cmd) {
        String sound = ScriptCommandCodec.string(cmd, "sound", "");
        if (sound.isBlank()) return;
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), cast.player().getPosition().asVec());
        float volume = (float) Math.clamp(ScriptCommandCodec.number(cmd, "volume", 1.0), 0.0, 4.0);
        float pitch = (float) Math.clamp(ScriptCommandCodec.number(cmd, "pitch", 1.0), 0.2, 2.5);
        cast.sound(origin, sound, volume, pitch);
    }

    private void handleRecoverResource(SkillEffects.Cast cast, JsonObject cmd) {
        String resource = ScriptCommandCodec.string(cmd, "resource", "MANA").toUpperCase(Locale.ROOT);
        double amount = Math.max(0.0, ScriptCommandCodec.number(cmd, "amount", 0.0));
        double ratio = Math.clamp(ScriptCommandCodec.number(cmd, "ratio", 0.0), 0.0, 1.0);
        switch (resource) {
            case "MANA" -> {
                if (amount > 0) cast.recoverMana(cast.player(), amount);
            }
            case "ENERGY" -> {
                if (amount > 0) cast.recoverEnergy(cast.player(), amount);
                else if (ratio > 0 && cast.recoverEnergyRatio() != null) cast.recoverEnergyRatio().accept(ratio);
            }
            case "SHIELD" -> {
                long duration = ScriptCommandCodec.integer(cmd, "durationTicks", 0);
                if (duration > 0 && amount > 0) {
                    cast.resources().grantTemporaryShield(cast.player(), amount, duration);
                } else if (amount > 0) {
                    cast.recoverShield(cast.player(), amount);
                }
            }
            default -> { }
        }
    }

    private void handleScheduleTimer(String skillId, SkillEffects.Cast cast, JsonObject cmd) {
        if (!runtime.supports(ScriptRegistry.Kind.SKILL, skillId, "onTimer")) return;
        String timerId = ScriptCommandCodec.string(cmd, "timerId", "default");
        int delayTicks = Math.clamp(ScriptCommandCodec.integer(cmd, "delayTicks", 1), 1, 20 * 120);
        int repeatTicks = Math.clamp(ScriptCommandCodec.integer(cmd, "repeatTicks", 0), 0, 20 * 60);
        int maxRuns = Math.clamp(ScriptCommandCodec.integer(cmd, "maxRuns", 1), 1, 100);
        JsonObject[] stateHolder = { ScriptCommandCodec.object(cmd, "state").deepCopy() };
        int[] runCount = { 0 };

        Runnable[] runner = new Runnable[1];
        runner[0] = () -> {
            if (!cast.present() || runCount[0] >= maxRuns) return;
            int index = runCount[0]++;
            var payload = new JsonObject();
            payload.addProperty("skillId", skillId);
            payload.addProperty("timerId", timerId);
            payload.addProperty("runIndex", index);
            payload.add("caster", ScriptCommandCodec.entitySnapshot(cast.player(), null));
            payload.add("params", cast.params() != null ? cast.params().deepCopy() : new JsonObject());
            var statsObj = new JsonObject();
            if (cast.stats() != null) cast.stats().forEach((k, v) -> {
                if (v != null && Double.isFinite(v)) statsObj.addProperty(k, v);
            });
            payload.add("stats", statsObj);
            payload.add("state", stateHolder[0].deepCopy());
            payload.add("nearbyEnemies", nearbyEnemies(cast));

            runtime.invokeAsync(ScriptRegistry.Kind.SKILL, skillId, "onTimer", payload)
                    .thenAccept(resultOpt -> resultOpt.ifPresent(result -> {
                        if (result.has("state") && result.get("state").isJsonObject()) {
                            stateHolder[0] = result.getAsJsonObject("state").deepCopy();
                        }
                        JsonArray commands = ScriptCommandCodec.array(result, "commands");
                        if (!commands.isEmpty()) {
                            cast.instance().scheduler().scheduleNextTick(() -> applyCommands(skillId, cast, commands));
                        }
                    }));

            if (repeatTicks > 0 && runCount[0] < maxRuns && cast.present()) {
                cast.later(repeatTicks, runner[0]);
            }
        };
        cast.later(delayTicks, runner[0]);
    }

    private void handleTelegraph(SkillEffects.Cast cast, JsonObject cmd) {
        String shape = ScriptCommandCodec.string(cmd, "shape", "circle").toLowerCase(Locale.ROOT);
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), cast.player().getPosition().asVec());
        Vec direction = ScriptCommandCodec.normalizeOrDefault(
                ScriptCommandCodec.jsonToVec(cmd.get("direction"), cast.player().getPosition().direction()),
                cast.forward());
        double radius = Math.clamp(ScriptCommandCodec.number(cmd, "radius", 3.0), 0.3, 32.0);
        double length = Math.clamp(ScriptCommandCodec.number(cmd, "length", 8.0), 0.5, 48.0);
        double angle = Math.clamp(ScriptCommandCodec.number(cmd, "angle", 60.0), 5.0, 360.0);
        int durationTicks = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 20), 2, 200);
        Particle particle = ScriptCommandCodec.resolveParticle(ScriptCommandCodec.string(cmd, "particle", "flame"));

        int interval = 4;
        int frames = Math.max(1, durationTicks / interval);
        cast.repeat(frames, interval, frame -> {
            switch (shape) {
                case "line" -> SkillVisuals.line(cast.instance(), origin.add(0, 0.15, 0),
                        origin.add(direction.withY(0).normalize().mul(length)).add(0, 0.15, 0), 0.5, particle);
                case "cone" -> {
                    Vec flatDir = ScriptCommandCodec.normalizeOrDefault(direction.withY(0), cast.forward());
                    Vec right = ScriptCommandCodec.rightVector(flatDir);
                    SkillVisuals.arc(cast.instance(), origin.add(0, 0.15, 0), flatDir, right,
                            radius, -angle / 2.0, angle / 2.0, 18, particle);
                }
                default -> SkillVisuals.ring(cast.instance(), origin.add(0, 0.15, 0), radius, 24, particle);
            }
        });
    }

    private static LivingEntity findLivingEntity(Instance instance, String uuidText) {
        if (uuidText == null || uuidText.isBlank()) return null;
        UUID id;
        try {
            id = UUID.fromString(uuidText);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
        Entity entity = instance.getEntityByUuid(id);
        return entity instanceof LivingEntity living ? living : null;
    }

    private static boolean isSolidBlock(Instance instance, Vec point) {
        var shape = instance.getBlock(point).collisionShape();
        return !shape.relativeStart().samePoint(shape.relativeEnd());
    }
}
