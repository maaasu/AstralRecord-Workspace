import { defineSkill } from "@astralrecord/api";
import { elementalArrowHooks } from "../shared/elemental-arrow.ts";

const hooks = elementalArrowHooks({
    element: "ICE",
    condition: "FROZEN",
    presentation: "iceArrow",
});

export default defineSkill({ id: "sharpshooter_ice_arrow", ...hooks });
