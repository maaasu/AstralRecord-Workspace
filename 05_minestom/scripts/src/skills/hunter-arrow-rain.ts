import { defineSkill } from "@astralrecord/api";
import type { ScriptCommand } from "@astralrecord/api";
import { cmd, param, quat, vec, vfx } from "@astralrecord/kit";

// 雨矢を降らせる波数（6波×3tick = 18tick ≒ 0.9秒かけて濃密に降り注ぐテンポ）
const RAIN_WAVES = 6;
const RAIN_WAVE_INTERVAL_TICKS = 3;
// 雨矢のスポーン高度（着弾地点から 8.5m 上空から急降下させる）
const RAIN_DROP_HEIGHT = 8.5;

/**
 * ハンター Tier 1 スキル: アローレイン (hunter_arrow_rain)
 * 先導矢を放ち、敵またはブロックへ着弾した地点の上空から大量の矢の雨を降らせる広範囲射撃。
 * 射程端での無衝突時は雨を発生させない。
 */
export default defineSkill({
    id: "hunter_arrow_rain",
    onCast(ctx) {
        // YAML の params から性能を読み出す（右端は未指定時のフォールバック）
        const range = param.num(ctx.params, "range", 18.0); // 先導矢の最大射程 (m)
        const radius = param.num(ctx.params, "radius", 3.0); // 矢の雨の着弾半径 (m)
        const arrowCount = param.int(ctx.params, "arrowCount", 45); // 総雨矢本数（Lv1: 45本 〜 Lv5: 81本）
        const openingRatio = param.numAt(ctx.params, "damageRatios", 0, 0.84); // 先導矢のダメージ倍率 (84%)
        const rainRatio = param.numAt(ctx.params, "damageRatios", 1, 0.36); // 雨矢1ヒットのダメージ倍率 (36%)
        const openingSpeed = param.num(ctx.params, "openingSpeed", 1.6); // 先導矢の弾速 (m/tick)
        const openingHitRadius = param.num(ctx.params, "openingHitRadius", 0.45); // 先導矢の当たり判定半径 (m)
        const rainHitRadius = param.num(ctx.params, "rainHitRadius", 0.75); // 雨矢の着弾当たり半径 (m)
        const inheritTicks = param.int(ctx.params, "inheritanceDurationTicks", 600); // 継承バフ持続時間 (30秒)

        const origin = ctx.caster.eyePosition;
        const commands: ScriptCommand[] = [
            cmd.sound("astralrecord:skill.hunter_arrow_rain.shoot", origin, 1.0, 1.0),
            // 発射口に翡翠色のシェーダーフレア（Java 専用）
            vfx.shaderFlare(origin, vfx.PALETTE.JADE, 0.65, 1.65, 6, 1),
            // 先導矢（敵またはブロック着弾時に雨を展開）
            cmd.projectile({
                origin,
                direction: ctx.caster.direction,
                speed: openingSpeed,
                range,
                hitRadius: openingHitRadius,
                piercing: false,
                itemModel: "astralrecord:skill_hunter_arrow_rain_shaft",
                modelScale: vec.of(0.55, 0.55, 1.65),
                modelSpinDegPerTick: 16,
                particleViewers: "all", // Java 版にも風・翡翠の軌跡を併用
                trailParticle: "happy_villager",
                hitParticle: "crit",
                onHitTag: "opening",
                state: { radius, arrowCount, openingRatio, rainRatio, rainHitRadius },
            }),
        ];

        // 継承の心得（上位職パッシブ）を習得している場合は継承バフタグを付与
        if (ctx.sigils.includes("sharpshooter_inheritance_mastery")) {
            commands.push(cmd.setTag({ key: "inheritance_hunter_arrow_rain", value: 1, durationTicks: inheritTicks }));
        }

        return { accepted: true, commands };
    },
    onProjectileHit(ctx) {
        // 射程端 (range) での無衝突時は雨を発生させない
        if (ctx.tag !== "opening" || ctx.reason === "range") return {};

        const radius = param.num(ctx.state, "radius", 3.0);
        const arrowCount = param.int(ctx.state, "arrowCount", 45);
        const openingRatio = param.num(ctx.state, "openingRatio", 0.84);
        const rainRatio = param.num(ctx.state, "rainRatio", 0.36);
        const rainHitRadius = param.num(ctx.state, "rainHitRadius", 0.75);

        // ブロック着弾時はめり込み防止のため 0.18m 手前を雨の中心にする
        const center =
            ctx.reason === "block"
                ? vec.sub(ctx.impactPosition, vec.mul(vec.normalize(ctx.direction), 0.18))
                : ctx.impactPosition;

        const commands: ScriptCommand[] = [
            cmd.sound("astralrecord:skill.hunter_arrow_rain.volley", center, 1.05, 1.0),
            // 着弾範囲を示す翡翠シェーダーリング＋地上パーティクル輪郭
            vfx.shaderRing(vec.addY(center, 0.12), vfx.PALETTE.JADE, 1.0, radius * 2.15, 14),
            cmd.ringFx(vec.addY(center, 0.18), radius, "happy_villager", Math.min(24, Math.round(radius * 5))),
            // 6 波に分けて頭上から雨矢を降らせるタイマーを予約
            cmd.timer("rain_wave", 2, {
                repeatTicks: RAIN_WAVE_INTERVAL_TICKS,
                maxRuns: RAIN_WAVES,
                state: {
                    cx: center.x,
                    cy: center.y,
                    cz: center.z,
                    radius,
                    arrowCount,
                    rainRatio,
                    rainHitRadius,
                },
            }),
        ];

        // 敵へ直接命中した場合は初弾のダメージを適用
        if (ctx.reason === "entity" && ctx.target) {
            commands.push(
                cmd.damageEntity(ctx.target.id, "RANGED", openingRatio, {
                    element: "NONE",
                    hitParticle: "crit",
                    hitSound: "astralrecord:skill.hunter_arrow_rain.impact",
                }),
            );
        }

        return { commands };
    },
    onTimer(ctx) {
        if (ctx.timerId !== "rain_wave") return {};
        const center = vec.of(
            param.num(ctx.state, "cx", ctx.caster.position.x),
            param.num(ctx.state, "cy", ctx.caster.position.y),
            param.num(ctx.state, "cz", ctx.caster.position.z),
        );
        const radius = param.num(ctx.state, "radius", 3.0);
        const arrowCount = Math.max(6, param.int(ctx.state, "arrowCount", 45));
        const rainRatio = param.num(ctx.state, "rainRatio", 0.36);
        const rainHitRadius = param.num(ctx.state, "rainHitRadius", 0.75);

        // 1 波あたりの視覚雨矢本数（負荷を抑えつつ Lv 上昇で密度が増える 6〜10 本）
        const visualArrows = Math.min(10, Math.max(6, Math.round(arrowCount / 8)));
        // 1 波あたりの判定倍率（総本数に応じた密度補正：45本基準で 1.0倍、81本で 1.45倍）
        const densityScale = 1.0 + Math.max(0, (arrowCount - 45) / 80);
        const commands: ScriptCommand[] = [];

        if (ctx.runIndex % 2 === 0) {
            commands.push(cmd.sound("astralrecord:skill.hunter_arrow_rain.volley", center, 0.75, 0.95 + ctx.runIndex * 0.04));
        }

        // 決定論的黄金角散布で上空から 3D 雨矢を急降下させる（Java: 3D 矢モデル補間 / 全版: 落下光点）
        const goldenAngle = 2.39996323;
        for (let i = 0; i < visualArrows; i++) {
            const idx = ctx.runIndex * 13 + i;
            const frac = ((idx * 0.61803399) % 1.0);
            const r = Math.sqrt(frac) * radius;
            const theta = idx * goldenAngle;
            const landing = vec.of(center.x + Math.cos(theta) * r, center.y + 0.15, center.z + Math.sin(theta) * r);
            const skyStart = vec.addY(landing, RAIN_DROP_HEIGHT);

            commands.push({
                type: "spawnDisplay",
                kind: "item",
                itemModel: "astralrecord:skill_hunter_arrow_rain_shaft",
                origin: skyStart,
                pitch: 90, // 真下を向いて急降下
                scale: vec.of(0.42, 0.42, 1.45),
                leftRotation: quat.axisZ((idx * 37) % 360),
                durationTicks: 6,
                viewers: "java",
                keyframes: [
                    {
                        atTick: 1,
                        durationTicks: 3,
                        position: landing,
                        scale: vec.of(0.46, 0.46, 1.55),
                    },
                    {
                        atTick: 4,
                        durationTicks: 2,
                        position: landing,
                        scale: vec.of(0.08, 0.08, 0.35),
                    },
                ],
            });
            if (i % 2 === 0) {
                commands.push(cmd.cloudFx(landing, "crit", 3, vec.of(0.25, 0.15, 0.25), 0.06));
            }
        }

        // 各波の着弾リング演出（2波ごと）
        if (ctx.runIndex === 0 || ctx.runIndex === 3 || ctx.runIndex === RAIN_WAVES - 1) {
            commands.push(vfx.shaderRing(vec.addY(center, 0.12), vfx.PALETTE.JADE, radius * 0.7, radius * 2.1, 7));
        }

        // 雨範囲内の敵へダメージ判定（rainHitRadius 分のゆとりを半径へ加算）
        commands.push(
            cmd.damageArea({
                shape: "radius",
                origin: center,
                radius: radius + rainHitRadius * 0.5,
                height: 4.0,
                maxTargets: 12,
                requireLineOfSight: false, // 頭上から降り注ぐため地面の段差遮蔽を許容
                attack: "RANGED",
                element: "NONE",
                ratio: rainRatio * densityScale,
                hitParticle: "crit",
                hitSound: "astralrecord:skill.hunter_arrow_rain.impact",
            }),
        );

        return { commands };
    },
});
