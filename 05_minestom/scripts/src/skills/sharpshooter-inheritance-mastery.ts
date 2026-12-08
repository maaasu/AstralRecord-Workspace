import { defineSkill } from "@astralrecord/api";

type ImpactGate = "liveTarget" | "effectiveLiveTarget";
type InheritanceMasteryPolicy = Readonly<{
    version: 2;
    normalBowDamageMultiplierParameter: "normalAttackDamageMultiplier";
    inheritedSkillDamageMultiplierParameter: "inheritedSkillDamageMultiplier";
    inheritanceRulesParameter: "inheritanceBuffs";
    consumeSourceSkillResourcesByDefault: boolean;
    impactGates: Readonly<Record<string, ImpactGate>>;
    inheritanceOrder: "masterOrder";
}>;

// 値と各継承元は REST マスタが正本。付与・資源・残り時間・矢の起動は Java が扱う。
const policy = Object.freeze({
    version: 2,
    normalBowDamageMultiplierParameter: "normalAttackDamageMultiplier",
    inheritedSkillDamageMultiplierParameter: "inheritedSkillDamageMultiplier",
    inheritanceRulesParameter: "inheritanceBuffs",
    consumeSourceSkillResourcesByDefault: true,
    inheritanceOrder: "masterOrder",
    impactGates: Object.freeze({
        hunter_crash_arrow: "liveTarget",
        sharpshooter_piercing_line: "effectiveLiveTarget",
        sharpshooter_thermal_break: "effectiveLiveTarget",
        sharpshooter_ricochet_arrow: "effectiveLiveTarget",
        sharpshooter_glacial_trap: "effectiveLiveTarget",
    }),
} satisfies InheritanceMasteryPolicy);

const hooks = { compileInheritanceMastery: () => policy };
export default defineSkill({ id: "sharpshooter_inheritance_mastery", ...hooks });
