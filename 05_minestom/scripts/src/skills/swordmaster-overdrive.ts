import { defineSkill } from "@astralrecord/api";

// 数値マスターは Java 側の解決済みパラメーターを参照する。攻撃判定は持たない。
const definition = {
    version: 1,
    operation: "selfFinalDamageBuffWithFollowingCues",
    buff: { duration: "durationTicks", outgoing: "outgoingMultiplier", incoming: "incomingMultiplier" },
    interval: 10,
    ring: { height: 0.35, radius: 0.75, points: 24 },
    slash: { height: 0.5, radius: 1, sweep: 90, rise: 0.9, segments: 24, quarterTurns: 1 },
    sound: { height: 0.7, volume: 0.6, pitch: 1.3 },
} as const;
const hooks = { compileOverdrive: () => definition };
export default defineSkill({ id: "swordmaster_overdrive", ...hooks });
