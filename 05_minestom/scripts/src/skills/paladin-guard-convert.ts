import { defineSkill } from "@astralrecord/api";

/** 定数は現行 SkillCasting の契約。REST マスターにはスキル個体の有効レベルを問い合わせる。 */
const rules = Object.freeze({
    schemaVersion: 1,
    guardPerLevel: 10,
    gainPerShare: 10,
    decayDelayTicks: 200,
    decayIntervalTicks: 20,
    decayShare: 0.1,
} as const);

type Gauge = Readonly<{ current: number; maximum: number }>;
type Damage = Readonly<{ raw: number; healthAfterShield: number; maximumHealth: number }>;
type Timing = Readonly<{ tick: number; lastGainTick: number; lastDecayTick: number; decayAmount: number }>;

const nonnegative = (value: number): boolean => Number.isFinite(value) && value >= 0;
const integer = (value: number): boolean => Number.isSafeInteger(value) && value >= 0;

/** バインド個体の最高レベルは既存ホストが選ぶ。0 は解除（状態の破棄はホストが担当）。 */
export function planGuardMaximum(level: number, current: number) {
    if (!integer(level) || !nonnegative(current)) return null;
    const maximum = level * rules.guardPerLevel;
    return { maximum, current: Math.min(current, maximum), clearDecayAmount: level === 0 };
}

/** ホストが無効・キャンセル済みのダメージを除外し、盾適用後・肩代わり前の値を渡す。 */
export function planGuardGain(gauge: Gauge, damage: Damage, tick: number) {
    const { raw, healthAfterShield, maximumHealth } = damage;
    if (!nonnegative(gauge.current) || !nonnegative(gauge.maximum) || gauge.maximum === 0
        || gauge.current > gauge.maximum || !nonnegative(raw) || raw === 0
        || !nonnegative(maximumHealth) || maximumHealth === 0 || !nonnegative(healthAfterShield) || !integer(tick))
        return null;
    const mitigation = Math.max(0, 1 - healthAfterShield / raw);
    const healthShare = healthAfterShield / maximumHealth;
    const gain = (mitigation + healthShare) * rules.gainPerShare;
    if (!Number.isFinite(gain) || gain <= 0) return null;
    const current = Math.min(gauge.maximum, gauge.current + gain);
    // 上限到達時も正の獲得判定は減衰猶予を更新する。
    return { current, delta: current - gauge.current, lastGainTick: tick, lastDecayTick: tick, decayAmount: 0 };
}

/** 実時間ではなくホストの戦闘tickで1段だけ減少する。遅延後も一括減衰しない。 */
export function planGuardDecay(current: number, timing: Timing) {
    const { tick, lastGainTick, lastDecayTick, decayAmount } = timing;
    if (!nonnegative(current) || current === 0 || !nonnegative(decayAmount)
        || !integer(tick) || !integer(lastGainTick) || !integer(lastDecayTick)
        || tick - lastGainTick < rules.decayDelayTicks || tick - lastDecayTick < rules.decayIntervalTicks)
        return null;
    const perInterval = decayAmount === 0 ? current * rules.decayShare : decayAmount;
    const next = Math.max(0, current - perInterval);
    return { current: next, delta: next - current, lastDecayTick: tick, decayAmount: perInterval };
}

// 状態を持たない宣言。戦闘中に動くゲストフックとしては登録しない。
const hooks = { compileGuardConvert: () => rules };
export default defineSkill({ id: "paladin_guard_convert", ...hooks });
