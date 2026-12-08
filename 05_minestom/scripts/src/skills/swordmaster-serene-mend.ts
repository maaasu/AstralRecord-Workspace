import { defineSkill } from "@astralrecord/api";

// REST owns the healing and ENG values. The host keeps the single existing Riposte state.
const definition = {
    version: 1,
    operation: "healAndPrepareRiposte",
    recovery: { health: "healHpRatio", bonusHealth: "riposteHealHpRatio", energy: "energyRecovery", gain: "riposteGain" },
    rings: { centerHeight: 0.3, frames: 4, interval: 3, heightStep: 0.35, baseRadius: 1.2, radiusStep: 0.18, points: 28 },
    sound: { volume: 1, reinforcedPitch: 1.5, normalPitch: 0.9 },
} as const;
const hooks = { compileSereneMend: () => definition };
export default defineSkill({ id: "swordmaster_serene_mend", ...hooks });
