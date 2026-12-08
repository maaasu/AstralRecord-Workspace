import { defineSkill } from "@astralrecord/api";
import { phantomMarkArrow } from "../shared/phantom-mark-arrow.ts";

const hooks = phantomMarkArrow("soulPierce");
export default defineSkill({ id: "phantom_archer_soul_pierce", ...hooks });
