import { defineSkill } from "@astralrecord/api";
import { phantomMarkArrow } from "../shared/phantom-mark-arrow.ts";

const hooks = phantomMarkArrow("shadowStitch");
export default defineSkill({ id: "phantom_archer_shadow_stitch", ...hooks });
