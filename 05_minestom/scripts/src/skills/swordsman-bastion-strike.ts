import { defineSkill } from "@astralrecord/api";

type BastionStrike = Readonly<{
    version: 1;
    trigger: "livingSourceShieldBreak";
    operation: "negateAndRefillOnAimedHit";
    target: "nearestOnAim";
    masterRange: "range";
    masterDamageRatio: "damageRatio";
    masterManaThreshold: "levelFiveRequiredManaRatio";
    masterConsumeAllMana: "consumeAllCurrentMana";
    reducedManaFromLevel: number;
    earlierManaRatio: number;
    manaEpsilon: number;
    legacyRange: number;
    legacyDamageRatio: number;
    legacyReducedManaRatio: number;
    trailSpacing: number;
    soundVolume: number;
    soundPitch: number;
}>;

// 射程・倍率・MP条件の正本は REST マスター。legacy は旧マスターの欠落時だけ使う。
const plan = Object.freeze({
    version: 1, trigger: "livingSourceShieldBreak", operation: "negateAndRefillOnAimedHit",
    target: "nearestOnAim", masterRange: "range", masterDamageRatio: "damageRatio",
    masterManaThreshold: "levelFiveRequiredManaRatio", masterConsumeAllMana: "consumeAllCurrentMana",
    reducedManaFromLevel: 5, earlierManaRatio: 1, manaEpsilon: 0.000001,
    legacyRange: 6, legacyDamageRatio: 1.875, legacyReducedManaRatio: 0.8,
    trailSpacing: 0.2, soundVolume: 0.9, soundPitch: 0.85,
} satisfies BastionStrike);

const hooks = { compileBastionStrike: (): BastionStrike => plan };
export default defineSkill({ id: "swordsman_bastion_strike", ...hooks });
