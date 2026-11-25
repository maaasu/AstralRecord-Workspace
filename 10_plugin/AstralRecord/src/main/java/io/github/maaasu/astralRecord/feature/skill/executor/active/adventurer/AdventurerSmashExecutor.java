package io.github.maaasu.astralRecord.feature.skill.executor.active.adventurer;

import io.github.maaasu.astralRecord.feature.combat.model.AstEntity;
import io.github.maaasu.astralRecord.feature.combat.model.AttackType;
import io.github.maaasu.astralRecord.feature.combat.model.DamageElement;
import io.github.maaasu.astralRecord.feature.combat.model.DamageResult;
import io.github.maaasu.astralRecord.feature.skill.active.service.ActiveSkillServices;
import io.github.maaasu.astralRecord.feature.skill.active.service.SkillPackDisplay.Phase;
import io.github.maaasu.astralRecord.feature.skill.executor.active.support.PlayerActiveSkillContext;
import io.github.maaasu.astralRecord.feature.skill.executor.active.support.PlayerActiveSkillExecutor;
import io.github.maaasu.astralRecord.feature.skill.model.SkillCastResult;
import io.github.maaasu.astralRecord.feature.skill.model.SkillDefinition;
import io.github.maaasu.astralRecord.feature.skill.model.SkillParamReader;
import io.github.maaasu.astralRecord.feature.skill.model.SkillParameterException;
import io.github.maaasu.astralRecord.shared.effect.SharedParticleDefinitions;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** 発動者の周囲の敵を上空から地面へ叩き落とし、着地点の敵を押し出す冒険者のスマッシュです。 */
public final class AdventurerSmashExecutor extends PlayerActiveSkillExecutor {

    public static final String ID = "adventurer_smash";
    private static final double EMPTY_STRIKE_DISTANCE = 3.0D;
    private static final double GROUND_SEARCH_STEP = 0.5D;
    private static final double STRIKE_RAY_HEIGHT = 0.85D;
    private static final double IMPACT_GROUND_OFFSET = 0.05D;
    private static final int SHOCKWAVE_FRAMES = 3;

    /** 共有発動スキルサービスで初期化します。 */
    public AdventurerSmashExecutor(@NotNull ActiveSkillServices services) {
        super(ID, services);
    }

    /** {@inheritDoc} */
    @Override
    public void validateParams(@NotNull SkillDefinition skill) {
        super.validateParams(skill);
        SkillParamReader params = new SkillParamReader(skill.getId(), skill.getParams());
        requirePositive(params, "primaryRadius");
        requirePositive(params, "impactRadius");
        requirePositive(params, "damageRatio");
        requirePositive(params, "secondaryRatio");
        requirePositive(params, "secondaryKnockback");
        if (params.getInt("impactDelayTicks", 0) < 0 || params.getInt("maxSecondaryTargets", 0) < 1) {
            throw new SkillParameterException("impactDelayTicks", "スマッシュの遅延tickと副対象数は正数が必要です");
        }
    }

    /** {@inheritDoc} */
    @Override
    protected @NotNull SkillCastResult castPlayer(@NotNull PlayerActiveSkillContext context) {
        Player player = context.player();
        AstEntity attacker = context.attacker();
        var params = context.params();
        double primaryRadius = params.getDouble("primaryRadius", 6.0D);
        double impactRadius = params.getDouble("impactRadius", 3.0D);
        double damageRatio = params.getDouble("damageRatio", 3.60D);
        double secondaryRatio = params.getDouble("secondaryRatio", 0.576D);
        double secondaryKnockback = params.getDouble("secondaryKnockback", 1.0D);
        int impactDelayTicks = params.getInt("impactDelayTicks", 8);
        int maxSecondaryTargets = params.getInt("maxSecondaryTargets", 8);
        Location eye = context.eyeLocation();
        int radiusCandidateLimit = maxSecondaryTargets == Integer.MAX_VALUE
                ? Integer.MAX_VALUE
                : maxSecondaryTargets + 1;
        List<AstEntity> primaryCandidates = context.services().targeting().inRadius(
                player,
                eye,
                primaryRadius,
                primaryRadius,
                Integer.MAX_VALUE,
                true
        );
        AstEntity selectedPrimary = primaryCandidates.isEmpty() ? null : primaryCandidates.get(0);
        if (primaryCandidates.size() > 1) {
            Set<UUID> viewLineTargetIds = new HashSet<>();
            for (AstEntity target : context.services().targeting().inLine(
                    player,
                    eye,
                    context.direction(),
                    primaryRadius,
                    0.0D,
                    Integer.MAX_VALUE
            )) {
                viewLineTargetIds.add(target.id());
            }
            selectedPrimary = primaryCandidates.stream()
                    .filter(target -> viewLineTargetIds.contains(target.id()))
                    .findFirst()
                    .orElse(selectedPrimary);
        }
        final AstEntity primary = selectedPrimary;
        Location feet = player.getLocation();
        Location impact = primary == null
                ? emptyStrikeImpact(context, feet)
                : primary.location().clone().add(0.0D, IMPACT_GROUND_OFFSET, 0.0D);
        Location strikeEnd = impact == null ? feet : impact;
        var effects = context.services().effects();
        double yaw = Math.toRadians(eye.getYaw());
        Vector right = new Vector(-Math.cos(yaw), 0.0D, -Math.sin(yaw));
        Location strikeStart = strikeEnd.clone().add(right.multiply(1.8D)).add(0.0D, 3.0D, 0.0D);
        effects.line(strikeStart, strikeEnd, 1.25D, SharedParticleDefinitions.ADVENTURER_SMASH_SPARK, 2.6F);
        effects.sound(feet, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.0F, 0.65F);
        if (impact == null) {
            return context.success();
        }

        World castWorld = impact.getWorld();
        context.services().tasks().later(player.getUniqueId(), ID, impactDelayTicks, () -> {
            if (!player.isOnline() || castWorld == null || player.getWorld() != castWorld) {
                return;
            }
            DamageResult primaryResult = primary == null ? null : context.services().combat().hit(
                    attacker,
                    primary,
                    AttackType.MELEE,
                    DamageElement.NONE,
                    damageRatio
            );
            context.services().targeting()
                    .inRadius(player, impact, impactRadius, impactRadius, radiusCandidateLimit, true)
                    .stream()
                    .filter(target -> primary == null || !target.id().equals(primary.id()))
                    .limit(maxSecondaryTargets)
                    .forEach(target -> hitSecondary(context, attacker, target, impact, secondaryRatio, secondaryKnockback));

            playImpact(context, player, impact, impactRadius);
            effects.sound(
                    impact,
                    Sound.ENTITY_PLAYER_ATTACK_STRONG,
                    primaryResult != null && primaryResult.evaded() ? 0.7F : 1.1F,
                    0.7F
            );
        });
        return context.success();
    }

    /** 見ている方角に空振りし、壁や段差があれば発動者に近い地表を使います。 */
    private @Nullable Location emptyStrikeImpact(PlayerActiveSkillContext context, Location feet) {
        Location forwardView = feet.clone();
        forwardView.setPitch(0.0F);
        Vector forward = forwardView.getDirection();
        Location rayStart = feet.clone().add(0.0D, STRIKE_RAY_HEIGHT, 0.0D);
        var targeting = context.services().targeting();
        double distance = EMPTY_STRIKE_DISTANCE;
        while (distance > 0.0D && !isStrikePathLoaded(rayStart, forward, distance)) {
            distance -= GROUND_SEARCH_STEP;
        }
        Location end = targeting.clippedEnd(rayStart, forward, distance);
        Vector down = new Vector(0.0D, -1.0D, 0.0D);
        for (double remaining = rayStart.distance(end); remaining > 0.0D; remaining -= GROUND_SEARCH_STEP) {
            Location probe = rayStart.clone().add(forward.clone().multiply(remaining));
            Location ground = targeting.blockImpact(probe, down, STRIKE_RAY_HEIGHT + 2.0D);
            if (ground != null) {
                return ground.add(0.0D, IMPACT_GROUND_OFFSET, 0.0D);
            }
        }
        Location belowFeet = targeting.blockImpact(rayStart, down, 8.0D);
        return belowFeet == null ? null : belowFeet.add(0.0D, IMPACT_GROUND_OFFSET, 0.0D);
    }

    /** 短い遮蔽レイが未ロードのチャンクを読み込まないようにします。 */
    private boolean isStrikePathLoaded(Location start, Vector direction, double distance) {
        Location end = start.clone().add(direction.clone().multiply(distance));
        World world = start.getWorld();
        for (int x = Math.min(start.getBlockX(), end.getBlockX()) >> 4;
             x <= Math.max(start.getBlockX(), end.getBlockX()) >> 4; x++) {
            for (int z = Math.min(start.getBlockZ(), end.getBlockZ()) >> 4;
                 z <= Math.max(start.getBlockZ(), end.getBlockZ()) >> 4; z++) {
                if (!world.isChunkLoaded(x, z)) {
                    return false;
                }
            }
        }
        return true;
    }

    private void playImpact(PlayerActiveSkillContext context, Player player, Location impact, double impactRadius) {
        var effects = context.services().effects();
        effects.point(
                impact.clone().add(0.0D, 0.5D, 0.0D),
                SharedParticleDefinitions.ADVENTURER_SMASH_CRIT,
                Phase.IMPACT,
                2.5F
        );
        List<Player> viewers = effects.nearbyViewers(impact, player, 32).stream()
                .filter(viewer -> viewer == player || viewer.canSee(player))
                .toList();
        Set<Player> packViewers = effects.pack(
                Phase.AREA,
                impact.clone().add(0.0D, 0.25D, 0.0D),
                (float) (impactRadius * 2.0D),
                viewers
        );
        effects.particleRingForViewers(
                viewers.stream().filter(packViewers::contains).toList(),
                impact,
                impactRadius,
                8,
                SharedParticleDefinitions.ADVENTURER_SMASH_SWEEP
        );
        List<Player> fallbackViewers = viewers.stream()
                .filter(viewer -> !packViewers.contains(viewer))
                .toList();
        if (fallbackViewers.isEmpty()) {
            return;
        }
        context.services().tasks().repeat(
                player.getUniqueId(),
                ID + ":shockwave",
                0L,
                2L,
                SHOCKWAVE_FRAMES,
                frame -> effects.particleRingForViewers(
                        fallbackViewers,
                        impact,
                        impactRadius * (frame + 1.0D) / SHOCKWAVE_FRAMES,
                        8,
                        SharedParticleDefinitions.ADVENTURER_SMASH_SWEEP
                )
        );
    }

    private void hitSecondary(
            @NotNull PlayerActiveSkillContext context,
            @NotNull AstEntity attacker,
            @NotNull AstEntity target,
            @NotNull Location impact,
            double secondaryRatio,
            double secondaryKnockback
    ) {
        DamageResult result = context.services().combat().hit(
                attacker,
                target,
                AttackType.MELEE,
                DamageElement.NONE,
                secondaryRatio
        );
        if (!result.evaded() && (result.finalDamage() > 0.0D || result.shieldDamage() > 0.0D)) {
            context.services().combat().knockback(target, impact, secondaryKnockback, 0.25D);
        }
    }

    private static void requirePositive(@NotNull SkillParamReader params, @NotNull String key) {
        if (!(params.getDouble(key, 0.0D) > 0.0D)) {
            throw new SkillParameterException(key, "スマッシュの params[" + key + "] は正数が必要です");
        }
    }
}
