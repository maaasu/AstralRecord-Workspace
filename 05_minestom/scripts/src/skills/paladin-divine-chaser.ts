import { defineSkill } from "@astralrecord/api";

const recipe = {
    version: 1,
    operation: "holyHitHomingChaser",
    trigger: { delayTicks: 1, resource: "BOUND_MANA", attackPower: "PALADIN_DEFENSE_STRENGTH" },
    parameters: { ratio: "damageRatio", sphereRadius: "sphereRadius", points: "spherePoints",
        speed: "projectileSpeed", padding: "projectileHitRadius" },
    flight: { aboveEye: 2, minimumRange: 0.1, trailSpacing: 0.3 },
} as const;
const hooks = { compileDivineChaser: () => recipe };
export default defineSkill({ id: "paladin_divine_chaser", ...hooks });
