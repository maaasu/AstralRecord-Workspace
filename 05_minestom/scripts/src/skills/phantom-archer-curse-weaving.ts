import { defineSkill } from "@astralrecord/api";

const actions = ["phantom_archer_soul_pierce", "phantom_archer_eclipse_shot"] as const;
const maxSharedMarks = 3;
const hooks = {
    compileCurseWeaving: () => ({
        version: 1,
        phase: "beforeMarkedArrowDamage",
        parameter: { key: "markBonusRatio", fallback: 0.25 },
        order: "addToPerMarkBeforeConditionMultiplier",
        actions,
        maxSharedMarks,
        // Row index: action; then slots 0..3 for unbound and 0..3 for bound.
        eligible: actions.map(action => Array.from({ length: (maxSharedMarks + 1) * 2 }, (_, index) =>
            action === "phantom_archer_soul_pierce" && index > maxSharedMarks + 1)),
    }),
};

export default defineSkill({ id: "phantom_archer_curse_weaving", ...hooks });
