import { defineSkill } from "@astralrecord/api";
import { elementalArrowHooks } from "../shared/elemental-arrow.ts";

const hooks = elementalArrowHooks({
    element: "FIRE",
    condition: "BURNING",
    presentation: "fireArrow",
});

export default defineSkill({ id: "sharpshooter_fire_arrow", ...hooks });
