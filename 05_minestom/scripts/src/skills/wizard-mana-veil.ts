import { defineSkill } from "@astralrecord/api";

// Declare only the self buff. The host owns mitigation routing, regen and buff lifecycle.
const declaration = {
    version: 1,
    operation: "replacePositiveCasterBuff",
    parameters: {
        duration: { key: "durationTicks", fallback: 100 },
        incoming: { key: "incomingMultiplier", fallback: 0.8 },
        outgoing: { key: "outgoingMultiplier", fallback: 0.8 },
        recovery: { key: "manaRegenBonus", fallback: 40 },
    },
    modifiers: "incomingPercentHalfUp8OutgoingFinalScalarManaRegenFlat",
    visual: {
        interval: 5, points: 30, rodEvery: 3,
        baseHeight: 0.32, height: 1.5, baseRadius: 0.75, bulge: 0.24, anglePerFrame: 0.35,
        sound: "block.amethyst_block.resonate", volume: 0.65, pitch: 1.5,
    },
} as const;

const hooks = { compileManaVeil: () => declaration };
export default defineSkill({ id: "wizard_mana_veil", ...hooks });
