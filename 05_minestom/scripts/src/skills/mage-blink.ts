import { defineSkill } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";

// ブリンクの消費コスト（YAML 契約: ENERGY 20, MANA 20）
const BLINK_ENERGY_COST = 20;
const BLINK_MANA_COST = 20;
// 空中スニーク連続誤爆を防ぐ最小インターバル（10 tick = 0.5秒）
const BLINK_MIN_INTERVAL_TICKS = 10;

/**
 * メイジ Tier 1 パッシブスキル: ブリンク (mage_blink)
 * 空中でしゃがむ（スニーク）と ENG 20・MP 20 を消費し、視線方向の最大 10m 先にある安全な位置へ瞬間移動する。
 */
export default defineSkill({
    id: "mage_blink",
    onTick(ctx) {
        const lastBlinkTick = param.int(ctx.state, "lastBlinkTick", -100);
        const wasSneaking = param.bool(ctx.state, "wasSneaking", false);

        // 地上・詠唱中・GUI入力中・スニークしていない場合は状態だけ更新
        const inAir = ctx.caster.onGround === false;
        if (!ctx.sneaking) {
            return wasSneaking ? { state: { lastBlinkTick, wasSneaking: false } } : {};
        }

        // スニーク押しっぱなしで連続発動（または地上スニークから段差落ちした瞬間の誤爆）を防ぐ
        if (wasSneaking || !inAir || ctx.casting || ctx.inInputSeat) {
            return wasSneaking ? {} : { state: { lastBlinkTick, wasSneaking: true } };
        }
        if (ctx.tick - lastBlinkTick < BLINK_MIN_INTERVAL_TICKS) {
            return { state: { lastBlinkTick, wasSneaking: true } };
        }

        const currentMana = ctx.caster.mana ?? 0;
        const currentEnergy = ctx.caster.energy ?? 0;
        if (currentMana < BLINK_MANA_COST || currentEnergy < BLINK_ENERGY_COST) {
            return { state: { lastBlinkTick, wasSneaking: true } };
        }

        const maxDistance = param.num(ctx.params, "maxDistance", 10.0); // 最大瞬間移動距離 (10m)
        const origin = ctx.caster.position;
        const estDest = vec.forwardFrom(origin, ctx.caster.direction, Math.min(maxDistance, 8.0), true);

        return {
            state: { lastBlinkTick: ctx.tick, wasSneaking: true },
            commands: [
                // リソース消費（MP 20 / ENG 20）
                cmd.resource("MANA", { amount: -BLINK_MANA_COST }),
                cmd.resource("ENERGY", { amount: -BLINK_ENERGY_COST }),
                // 出発点の空間転移リフト 3D モデル＋星紫シェーダーフレア＋ワープ音
                cmd.sound("astralrecord:skill.mage_blink.warp", origin, 1.0, 1.0),
                ...vfx.magicCircle({
                    origin,
                    radius: 1.4,
                    model: "astralrecord:skill_mage_blink_rift",
                    palette: vfx.PALETTE.ASTRAL,
                    durationTicks: 10,
                    heightScale: 1.8,
                    spinDeg: 180,
                    fallbackParticle: "portal",
                }),
                cmd.dust(vec.addY(origin, 1.0), [182, 118, 255], 1.15, 10, vec.of(0.45, 0.7, 0.45)),
                // 視線方向へ最大 maxDistance の安全位置探索付き瞬間移動（SkillMovement.dash 経路）
                cmd.dash(maxDistance),
                // 到達先方向の星光余韻パーティクル
                vfx.shaderFlare(vec.addY(estDest, 1.0), vfx.PALETTE.ASTRAL, 0.7, 1.9, 6, 1),
                cmd.cloudFx(vec.addY(estDest, 1.0), "end_rod", 8, vec.of(0.4, 0.6, 0.4), 0.06),
            ],
        };
    },
});
