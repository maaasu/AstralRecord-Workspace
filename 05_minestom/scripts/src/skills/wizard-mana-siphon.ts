import { defineSkill } from "@astralrecord/api";

/** マナサイフォン。数値は解決済みマスター優先。命中・MP加算の決定は既存戦闘側。 */
const declaration = {
    version: 1,
    operation: "singleNeutralMagicProjectile",
    parameters: {
        range: { key: "range", fallback: 14 },
        ratio: { key: "damageRatio", fallback: 1.2 },
        speed: { key: "projectileSpeed", fallback: 1.2 },
        padding: { key: "hitRadius", fallback: 0.35 },
        mana: { key: "manaRecovery", fallback: 20 },
    },
    before: { particle: "snowflake", radius: 0.45 },
    projectile: { trail: "snowflake", contact: "enchanted_hit" },
    afterDamage: {
        result: "reportedDamage",
        resource: "fixedCasterMana",
        sound: "block.enchantment_table.use", volume: 0.55, pitch: 0.80,
    },
} as const;

const hooks = { compileManaSiphon: () => declaration };
export default defineSkill({ id: "wizard_mana_siphon", ...hooks });
