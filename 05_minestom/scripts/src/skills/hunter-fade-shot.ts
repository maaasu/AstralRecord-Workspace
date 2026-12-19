import { defineSkill } from "@astralrecord/api";
import type { ScriptCommand } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";

/**
 * ハンター Tier 1 スキル: フェイドショット (hunter_fade_shot)
 * 前方 30° の扇状へ 9 本の非貫通散弾を一斉射撃し、発射と同時に後方へ飛び退く回避攻撃。
 * 至近距離では同一対象への複数ヒットで高い瞬間火力を発揮する。
 */
export default defineSkill({
    id: "hunter_fade_shot",
    onCast(ctx) {
        const range = param.num(ctx.params, "range", 9.0); // 散弾の射程 (m)
        const damageRatio = param.num(ctx.params, "damageRatio", 0.384); // 1 本あたりの間接倍率 (38.4%)
        const pelletCount = Math.max(1, param.int(ctx.params, "pelletCount", 9)); // 同時発射本数 (9本)
        const spreadAngle = param.num(ctx.params, "spreadAngle", 30.0); // 全体の扇形広がり角度 (30°)
        const speed = param.num(ctx.params, "projectileSpeed", 1.8); // 弾速 (m/tick)
        const hitRadius = param.num(ctx.params, "projectileHitRadius", 0.3); // 当たり判定半径 (m)
        const backstepVelocity = param.num(ctx.params, "backstepVelocity", 1.35); // 後退飛び退き速度

        const origin = ctx.caster.eyePosition;
        const forward = ctx.caster.direction;
        const fanDirs = vec.fanDirections(forward, pelletCount, spreadAngle);

        const commands: ScriptCommand[] = [
            cmd.sound("astralrecord:skill.hunter_fade_shot.burst", origin, 1.0, 1.0),
            // 発射反動の翡翠シェーダーリング＋扇状の風弧パーティクル
            vfx.shaderRing(vec.addY(ctx.caster.position, 0.25), vfx.PALETTE.JADE, 0.9, 2.8, 7),
            cmd.arcFx(vec.addY(ctx.caster.position, 1.1), forward, 2.4, -spreadAngle * 0.6, spreadAngle * 0.6, "cloud", 10),
            // 後方へ素早く飛び退く（forward 負値 + 軽い上向きホップ）
            cmd.velocity({ forward: -backstepVelocity, up: 0.38 }),
        ];

        for (let i = 0; i < fanDirs.length; i++) {
            // 端と中央でわずかに上下の立体感をつけて重厚な散弾にする
            const pitchJitter = ((i % 3) - 1) * 0.025;
            const dir = vec.normalize(vec.addY(fanDirs[i], pitchJitter));
            commands.push(
                cmd.projectile({
                    origin,
                    direction: dir,
                    speed,
                    range,
                    hitRadius,
                    piercing: false,
                    itemModel: "astralrecord:skill_hunter_fade_shot_pellet",
                    modelScale: vec.of(0.36, 0.36, 1.25),
                    modelSpinDegPerTick: 22,
                    // 9 本同時発射なので、軌跡パーティクルは 3 本に 1 本へ絞って負荷と視認性を両立
                    particleViewers: i % 3 === 1 ? "all" : "bedrock",
                    trailParticle: "crit",
                    hitParticle: "crit",
                    onHitTag: "fade_pellet",
                    state: { damageRatio },
                }),
            );
        }

        return { accepted: true, commands };
    },
    onProjectileHit(ctx) {
        if (ctx.tag !== "fade_pellet" || ctx.reason !== "entity" || !ctx.target) return {};
        const damageRatio = param.num(ctx.state, "damageRatio", 0.384);
        return {
            commands: [
                cmd.damageEntity(ctx.target.id, "RANGED", damageRatio, {
                    element: "NONE",
                    hitParticle: "crit",
                    hitSound: "astralrecord:skill.adventurer_quick_shot.hit",
                }),
            ],
        };
    },
});
