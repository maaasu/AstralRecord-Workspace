import { defineSkill } from "@astralrecord/api";
import type { ScriptCommand } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";

// 回復エリアの判定間隔（5 tick = 0.25秒ごとに進入プレイヤーを検知）
const ZONE_TICK_INTERVAL = 5;

/**
 * ハンター Tier 1 スキル: ヒールアロー (hunter_heal_arrow)
 * 敵を貫通する癒やしの矢を放ち、命中・着弾地点に 3 秒間持続する半径 2m の回復エリアを展開する。
 * エリアに入った味方プレイヤーを即座に回復（1 エリアにつき各プレイヤー 1 回限り）。
 */
export default defineSkill({
    id: "hunter_heal_arrow",
    onCast(ctx) {
        const radius = param.num(ctx.params, "radius", 2.0); // 回復エリア半径 (m)
        const healAmount = param.num(ctx.params, "healAmount", 45.0); // 即時回復量 (Lv1: 45 〜 Lv10: 225)
        const damageRatio = param.num(ctx.params, "damageRatio", 0.36); // 敵貫通時の間接ダメージ倍率 (36%)
        const speed = param.num(ctx.params, "projectileSpeed", 1.25); // 弾速 (m/tick)
        const hitRadius = param.num(ctx.params, "projectileHitRadius", 0.45); // 当たり判定半径 (m)
        const areaDurationTicks = param.int(ctx.params, "areaDurationTicks", 60); // 回復エリア持続時間 (60 tick = 3秒)

        const origin = ctx.caster.eyePosition;
        return {
            accepted: true,
            commands: [
                cmd.sound("astralrecord:skill.hunter_heal_arrow.shoot", origin, 1.0, 1.0),
                vfx.shaderFlare(origin, vfx.PALETTE.JADE, 0.55, 1.4, 5, 1),
                // 敵を貫通する癒やし矢（最大 4 箇所までエリア展開可能にして過剰生成を防止）
                cmd.projectile({
                    origin,
                    direction: ctx.caster.direction,
                    speed,
                    range: 22.0,
                    hitRadius,
                    piercing: true,
                    maxHits: 4,
                    itemModel: "astralrecord:skill_hunter_heal_arrow_bolt",
                    modelScale: vec.of(0.48, 0.48, 1.5),
                    modelSpinDegPerTick: 14,
                    particleViewers: "all",
                    trailParticle: "happy_villager",
                    hitParticle: "happy_villager",
                    onHitTag: "heal_arrow",
                    state: { radius, healAmount, damageRatio, areaDurationTicks },
                }),
            ],
        };
    },
    onProjectileHit(ctx) {
        if (ctx.tag !== "heal_arrow") return {};

        const radius = param.num(ctx.state, "radius", 2.0);
        const healAmount = param.num(ctx.state, "healAmount", 45.0);
        const damageRatio = param.num(ctx.state, "damageRatio", 0.36);
        const areaDurationTicks = param.int(ctx.state, "areaDurationTicks", 60);

        const pos =
            ctx.reason === "block"
                ? vec.sub(ctx.impactPosition, vec.mul(vec.normalize(ctx.direction), 0.15))
                : ctx.impactPosition;

        // 展開ごとに固有のゾーン ID を発行して「1エリアにつき各プレイヤー1回」のタグ判定に使う
        const zoneKey = `heal_zone_${Math.round(pos.x * 10)}_${Math.round(pos.z * 10)}_${ctx.reason}`;
        const commands: ScriptCommand[] = [
            cmd.sound("astralrecord:skill.hunter_heal_arrow.bloom", pos, 0.95, 1.0),
            // 翡翠の 3D 立体癒やし魔法陣＋水平シェーダーリング
            ...vfx.magicCircle({
                origin: pos,
                radius,
                model: "astralrecord:skill_hunter_heal_arrow_zone",
                palette: vfx.PALETTE.JADE,
                durationTicks: areaDurationTicks,
                heightScale: 1.4,
                spinDeg: 180,
                fallbackParticle: "happy_villager",
            }),
            // 回復エリアの持続ゾーンをスポーン
            cmd.zone({
                zoneId: zoneKey,
                shape: "circle",
                origin: pos,
                radius,
                durationTicks: areaDurationTicks,
                tickIntervalTicks: ZONE_TICK_INTERVAL,
                particle: "happy_villager",
                state: { healAmount, areaDurationTicks, tagKey: `healed_${zoneKey}` },
            }),
        ];

        // 敵へ命中した場合は貫通ダメージを適用
        if (ctx.reason === "entity" && ctx.target) {
            commands.push(
                cmd.damageEntity(ctx.target.id, "RANGED", damageRatio, {
                    element: "NONE",
                    hitParticle: "crit",
                }),
            );
        }

        return { commands };
    },
    onZoneTick(ctx) {
        const healAmount = param.num(ctx.state, "healAmount", 45.0);
        const areaDurationTicks = param.int(ctx.state, "areaDurationTicks", 60);
        const tagKey = param.str(ctx.state, "tagKey", `healed_${ctx.zoneId}`);

        const commands: ScriptCommand[] = [];
        // ゾーン内の未回復プレイヤー（術者自身も含む）を即座に 1 回だけ回復
        for (const ally of ctx.alliesInZone) {
            if ((ally.tags?.[tagKey] ?? 0) > 0) continue;
            commands.push(
                cmd.healEntity(ally.id, { amount: healAmount }),
                cmd.setTag({ target: "entity", targetId: ally.id, key: tagKey, value: 1, durationTicks: areaDurationTicks + 10 }),
                cmd.cloudFx(vec.addY(ally.position, 1.1), "happy_villager", 6, vec.of(0.4, 0.5, 0.4), 0.05),
            );
        }
        return { commands };
    },
});
